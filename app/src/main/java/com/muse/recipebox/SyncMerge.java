package com.muse.recipebox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shared-cookbook merge logic (v1.5.0). Pure Java, no Android/network, so
 * tests/TestSync.java covers it on a desktop JVM.
 *
 * Model: every card has a stable UUID, an owner (who first added/synced
 * it — only they may delete it; anyone may edit), updatedAt (epoch ms,
 * last-write-wins), deleted (tombstone), and dirty (local change not yet
 * pushed). Favorites/notes/cooked live in the card JSON, so they are
 * shared like everything else.
 *
 * merge(local, remote, yourName, now):
 *   - remote-only card        -> adopt as-is, clean (tombstones too, so a
 *                                delete learned here can't resurrect).
 *   - both, remote newer      -> remote wins, clean. A dirty-but-older
 *                                local edit loses (counted as conflict).
 *   - both, local newer       -> local kept, owner forced to the stored
 *                                (remote) owner, pushed if dirty or if it
 *                                differs from remote.
 *   - both, equal updatedAt   -> identical: clean. Different + local dirty:
 *                                local edit is unsynced, so it wins by
 *                                bumping updatedAt past the tie and
 *                                pushing. Different + local clean: remote
 *                                wins (server kept the first writer).
 *   - local-only card         -> first claim: ownerless cards are claimed
 *                                by yourName, marked dirty, pushed.
 *   - local-only ownerless card whose sourceUrl+title matches a remote
 *     card under a different id (both phones saved the same link before
 *     sync existed) -> adopt the remote identity instead of duplicating:
 *     favorite ORs, notes merge, cookedCount/lastCooked take the max,
 *     and if that changed anything the merged card is stamped + pushed
 *     under the remote id/owner.
 * The result's toPush list is exactly the merged cards that still need a
 * recipeUpsert/recipeDelete after the pull.
 */
public class SyncMerge {

    public static class Result {
        public List<Recipe> merged = new ArrayList<Recipe>();
        public List<Recipe> toPush = new ArrayList<Recipe>();
        public int pulled = 0;    // remote cards adopted/updated locally
        public int claimed = 0;   // ownerless local cards claimed by yourName
        public int adopted = 0;   // ownerless duplicates folded into remote id
        public int conflicts = 0; // dirty local edits that lost to newer remote
        public int tombstones = 0; // deleted cards in the merged set
    }

    public static String normName(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }

    public static boolean sameOwner(String a, String b) {
        return normName(a).equals(normName(b)) && !normName(a).isEmpty();
    }

    /** May `yourName` delete this card? Ownerless (never synced) yes;
     *  otherwise only the owner. Unset name + owned card = no. */
    public static boolean canDelete(Recipe r, String yourName) {
        if (r == null) return false;
        if (r.owner == null || r.owner.trim().isEmpty()) return true;
        return sameOwner(r.owner, yourName);
    }

    /** Dynamic non-owner message, e.g. "Only Kelly can delete this recipe
     *  — Kelly added it. You can still edit it." */
    public static String deleteBlockedMessage(Recipe r, String yourName) {
        String owner = (r == null || r.owner == null) ? "" : r.owner.trim();
        if (owner.isEmpty()) return "";
        if (yourName == null || yourName.trim().isEmpty())
            return "Only " + owner + " can delete this recipe — " + owner
                    + " added it. Set your name in Settings; if that's you, "
                    + "delete turns on. You can still edit it either way.";
        return "Only " + owner + " can delete this recipe — " + owner
                + " added it. You can still edit it; ask " + owner
                + " to delete it.";
    }

    static boolean sameCard(Recipe a, Recipe b) {
        return a.syncJsonText().equals(b.syncJsonText());
    }

    static String dupKey(Recipe r) {
        String url = r.sourceUrl == null ? "" : r.sourceUrl.trim().toLowerCase(Locale.US);
        String title = r.title == null ? "" : r.title.trim().toLowerCase(Locale.US);
        if (url.isEmpty() || title.isEmpty()) return "";
        return url + "\n" + title;
    }

    public static Result merge(List<Recipe> local, List<Recipe> remote,
                               String yourName, long now) {
        Result res = new Result();
        String me = yourName == null ? "" : yourName.trim();
        Map<String, Recipe> remoteById = new HashMap<String, Recipe>();
        Map<String, Recipe> remoteByDup = new HashMap<String, Recipe>();
        if (remote != null) for (Recipe r : remote) {
            if (r.id == null || r.id.isEmpty()) continue;
            remoteById.put(r.id, r);
            String k = dupKey(r);
            if (!k.isEmpty() && !r.deleted && !remoteByDup.containsKey(k))
                remoteByDup.put(k, r);
        }
        Map<String, Recipe> mergedById = new HashMap<String, Recipe>();

        if (local != null) for (Recipe l : local) {
            if (l.id == null || l.id.isEmpty()) continue;
            Recipe r = remoteById.get(l.id);
            if (r == null) {
                // Local-only. Ownerless duplicate of a remote card (same
                // link saved on both phones pre-sync)? Fold into remote.
                boolean ownerless = l.owner == null || l.owner.trim().isEmpty();
                Recipe dup = ownerless ? remoteByDup.get(dupKey(l)) : null;
                if (dup != null && !mergedById.containsKey(dup.id)) {
                    Recipe m = dup.copy();
                    boolean changed = false;
                    if (l.favorite && !m.favorite) { m.favorite = true; changed = true; }
                    if (l.notes != null && !l.notes.trim().isEmpty()
                            && !l.notes.trim().equals(m.notes == null ? "" : m.notes.trim())) {
                        m.notes = (m.notes == null || m.notes.trim().isEmpty())
                                ? l.notes
                                : m.notes + "\n" + l.notes;
                        changed = true;
                    }
                    if (l.cookedCount > m.cookedCount) {
                        m.cookedCount = l.cookedCount; changed = true;
                    }
                    if (l.lastCooked > m.lastCooked) {
                        m.lastCooked = l.lastCooked; changed = true;
                    }
                    if (changed) {
                        m.updatedAt = Math.max(now, dup.updatedAt + 1);
                        m.dirty = true;
                        res.toPush.add(m);
                    } else {
                        m.dirty = false;
                    }
                    res.merged.add(m);
                    mergedById.put(m.id, m);
                    res.adopted++;
                    res.pulled++;
                    continue;
                }
                if (dup != null) {
                    // Remote identity already merged from another local
                    // card; this ownerless duplicate just goes away.
                    res.adopted++;
                    continue;
                }
                // First claim / not yet pushed.
                Recipe m = l.copy();
                if ((m.owner == null || m.owner.trim().isEmpty())
                        && !me.isEmpty()) {
                    m.owner = me;
                    res.claimed++;
                }
                if (m.updatedAt <= 0)
                    m.updatedAt = m.savedDate > 0 ? m.savedDate : now;
                m.dirty = true; // server has never seen this id
                res.merged.add(m);
                mergedById.put(m.id, m);
                res.toPush.add(m);
                continue;
            }

            // Both sides have this id.
            if (r.updatedAt > l.updatedAt) {
                Recipe m = r.copy();
                m.dirty = false;
                if (l.dirty && !sameCard(l, r)) res.conflicts++;
                res.merged.add(m);
                mergedById.put(m.id, m);
                res.pulled++;
            } else if (l.updatedAt > r.updatedAt) {
                Recipe m = l.copy();
                m.owner = r.owner; // stored owner always wins
                m.dirty = l.dirty || !sameCard(m, r);
                res.merged.add(m);
                mergedById.put(m.id, m);
                if (m.dirty) res.toPush.add(m);
            } else { // equal updatedAt
                if (sameCard(l, r)) {
                    Recipe m = r.copy();
                    m.dirty = false;
                    res.merged.add(m);
                    mergedById.put(m.id, m);
                } else if (l.dirty) {
                    // Unsynced local edit at the same millisecond: bump
                    // past the tie so last-write-wins carries it.
                    Recipe m = l.copy();
                    m.owner = r.owner;
                    m.updatedAt = Math.max(now, r.updatedAt + 1);
                    m.dirty = true;
                    res.merged.add(m);
                    mergedById.put(m.id, m);
                    res.toPush.add(m);
                    res.conflicts++;
                } else {
                    Recipe m = r.copy();
                    m.dirty = false;
                    res.merged.add(m);
                    mergedById.put(m.id, m);
                    res.pulled++;
                }
            }
        }

        // Remote-only cards (including tombstones) join the library.
        if (remote != null) for (Recipe r : remote) {
            if (r.id == null || r.id.isEmpty()) continue;
            if (mergedById.containsKey(r.id)) continue;
            Recipe m = r.copy();
            m.dirty = false;
            res.merged.add(m);
            mergedById.put(m.id, m);
            res.pulled++;
        }

        for (Recipe m : res.merged) if (m.deleted) res.tombstones++;
        return res;
    }

    /**
     * After a push attempt for `pushed`, fold the server's answer back:
     * applied -> clean, adopting the server's owner/json (owner preserved
     * server-side, json possibly stripped to fit a cell). Not applied
     * (stale / owner_mismatch) -> adopt the stored row wholesale, clean.
     * Returns the card to keep in the store (same id). If the local card
     * changed again while the push was in flight (updatedAt moved), the
     * newer local edit is kept dirty instead of being clobbered.
     */
    public static Recipe applyPushResult(Recipe localNow, Recipe pushed,
                                         boolean applied, Recipe serverRow) {
        if (localNow != null && pushed != null
                && localNow.updatedAt != pushed.updatedAt) {
            return localNow; // edited during push; stays dirty, next sync
        }
        if (serverRow == null) {
            Recipe m = (localNow != null ? localNow : pushed).copy();
            if (applied) m.dirty = false;
            return m;
        }
        Recipe m = serverRow.copy();
        m.dirty = false;
        return m;
    }
}
