import com.muse.recipebox.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Desktop tests for shared sync (v1.5.0): SyncMerge LWW/tombstones/
 *  first-claim/conflicts, owner delete rules, FridgeSheet sync + dinner
 *  wire format, Backup merge-by-id. No Android, no network. */
public class TestSync {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " — " + detail);
        if (ok) pass++; else fail++;
    }

    static Recipe card(String id, String owner, long updatedAt, String title) {
        Recipe r = new Recipe();
        r.id = id; r.owner = owner; r.updatedAt = updatedAt; r.title = title;
        r.savedDate = 500;
        r.ingredients = new ArrayList<String>(Arrays.asList("1 cup flour"));
        r.instructions = new ArrayList<String>(Arrays.asList("Mix."));
        return r;
    }
    static Recipe byId(List<Recipe> list, String id) {
        for (Recipe r : list) if (r.id.equals(id)) return r;
        return null;
    }

    public static void main(String[] args) throws Exception {
        // --- remote-only + local-only first claim ---
        Recipe remoteOnly = card("r1", "Kelly", 1000, "Kelly soup");
        Recipe localOnly = card("l1", "", 900, "Matthew tacos");
        localOnly.dirty = true;
        SyncMerge.Result m = SyncMerge.merge(
                Arrays.asList(localOnly), Arrays.asList(remoteOnly),
                "Matthew", 5000);
        check("remote-only adopted clean", byId(m.merged, "r1") != null
                && !byId(m.merged, "r1").dirty
                && byId(m.merged, "r1").owner.equals("Kelly"), "");
        check("first claim: ownerless local claimed by yourName",
                byId(m.merged, "l1").owner.equals("Matthew")
                && m.claimed == 1, byId(m.merged, "l1").owner);
        check("first claim queued for push", m.toPush.size() == 1
                && m.toPush.get(0).id.equals("l1"), "" + m.toPush.size());

        // --- LWW: remote newer wins (shared favorite/notes/cooked) ---
        Recipe localOld = card("a", "Matthew", 1000, "Stew");
        localOld.notes = "old notes"; localOld.dirty = true;
        Recipe remoteNew = card("a", "Matthew", 2000, "Stew");
        remoteNew.favorite = true; remoteNew.notes = "Kelly: extra thyme";
        remoteNew.cookedCount = 3;
        m = SyncMerge.merge(Arrays.asList(localOld), Arrays.asList(remoteNew),
                "Matthew", 5000);
        Recipe a = byId(m.merged, "a");
        check("remote newer wins, shared fields arrive", a.favorite
                && a.notes.contains("extra thyme") && a.cookedCount == 3
                && !a.dirty && m.toPush.isEmpty(), a.notes);
        check("dirty-but-older local counted as conflict", m.conflicts == 1,
                "" + m.conflicts);

        // --- LWW: local newer wins, owner forced to stored owner ---
        Recipe localNew = card("a", "Kelly", 3000, "Stew v2"); // wrong owner claim
        localNew.dirty = true;
        m = SyncMerge.merge(Arrays.asList(localNew), Arrays.asList(remoteNew),
                "Kelly", 5000);
        a = byId(m.merged, "a");
        check("local newer kept + pushed, owner preserved from server",
                a.title.equals("Stew v2") && a.owner.equals("Matthew")
                && m.toPush.size() == 1, a.owner);

        // --- conflict: equal updatedAt ---
        Recipe tieLocal = card("t", "Matthew", 2000, "Tie local");
        tieLocal.dirty = true;
        Recipe tieRemote = card("t", "Matthew", 2000, "Tie remote");
        m = SyncMerge.merge(Arrays.asList(tieLocal), Arrays.asList(tieRemote),
                "Matthew", 5000);
        check("equal ts + dirty local bumps past tie and pushes",
                byId(m.merged, "t").title.equals("Tie local")
                && byId(m.merged, "t").updatedAt > 2000
                && m.toPush.size() == 1, "" + byId(m.merged, "t").updatedAt);
        tieLocal.dirty = false;
        m = SyncMerge.merge(Arrays.asList(tieLocal), Arrays.asList(tieRemote),
                "Matthew", 5000);
        check("equal ts + clean local adopts remote (first writer)",
                byId(m.merged, "t").title.equals("Tie remote")
                && m.toPush.isEmpty(), "");
        m = SyncMerge.merge(Arrays.asList(tieRemote.copy()),
                Arrays.asList(tieRemote), "Matthew", 5000);
        check("identical cards merge clean, nothing to push",
                m.toPush.isEmpty() && !byId(m.merged, "t").dirty, "");

        // --- tombstones both directions ---
        Recipe aliveLocal = card("d", "Kelly", 1000, "Doomed pie");
        Recipe tombRemote = card("d", "Kelly", 2000, "Doomed pie");
        tombRemote.deleted = true;
        m = SyncMerge.merge(Arrays.asList(aliveLocal),
                Arrays.asList(tombRemote), "Matthew", 5000);
        check("remote tombstone deletes locally, kept as tombstone",
                byId(m.merged, "d").deleted && m.tombstones == 1
                && m.toPush.isEmpty(), "");
        Recipe tombLocal = card("d", "Matthew", 3000, "Doomed pie");
        tombLocal.deleted = true; tombLocal.dirty = true;
        Recipe aliveRemote = card("d", "Matthew", 2000, "Doomed pie");
        m = SyncMerge.merge(Arrays.asList(tombLocal),
                Arrays.asList(aliveRemote), "Matthew", 5000);
        check("local tombstone newer: pushed as delete",
                byId(m.merged, "d").deleted && m.toPush.size() == 1
                && m.toPush.get(0).deleted, "");
        m = SyncMerge.merge(new ArrayList<Recipe>(),
                Arrays.asList(tombRemote), "Matthew", 5000);
        check("remote-only tombstone adopted (no resurrection)",
                byId(m.merged, "d") != null && byId(m.merged, "d").deleted, "");

        // --- first-claim duplicate adoption (same link, two phones) ---
        Recipe kellySynced = card("k1", "Kelly", 2000, "Shared pancakes");
        kellySynced.sourceUrl = "https://example.com/pancakes";
        kellySynced.notes = "Kelly notes";
        Recipe matthewLocal = card("m1", "", 1500, "Shared pancakes");
        matthewLocal.sourceUrl = "https://example.com/pancakes";
        matthewLocal.favorite = true;
        matthewLocal.notes = "Matthew notes";
        matthewLocal.cookedCount = 2;
        m = SyncMerge.merge(Arrays.asList(matthewLocal),
                Arrays.asList(kellySynced), "Matthew", 5000);
        check("ownerless duplicate folds into remote id, no duplicate card",
                m.merged.size() == 1 && byId(m.merged, "k1") != null
                && m.adopted == 1, "" + m.merged.size());
        Recipe folded = byId(m.merged, "k1");
        check("fold merges favorite/notes/cooked, owner stays Kelly",
                folded.favorite && folded.cookedCount == 2
                && folded.notes.contains("Kelly notes")
                && folded.notes.contains("Matthew notes")
                && folded.owner.equals("Kelly")
                && folded.dirty && m.toPush.size() == 1, folded.notes);

        // --- owner delete rules + dynamic message ---
        Recipe kellys = card("x", "Kelly", 1000, "Kelly cake");
        check("owner can delete", SyncMerge.canDelete(kellys, "Kelly"), "");
        check("owner match case-insensitive",
                SyncMerge.canDelete(kellys, " kelly "), "");
        check("non-owner cannot delete",
                !SyncMerge.canDelete(kellys, "Matthew"), "");
        check("unset name cannot delete owned card",
                !SyncMerge.canDelete(kellys, ""), "");
        check("ownerless card deletable",
                SyncMerge.canDelete(card("y", "", 1, "Mine"), "Matthew"), "");
        check("blocked message names owner dynamically",
                SyncMerge.deleteBlockedMessage(kellys, "Matthew")
                        .startsWith("Only Kelly can delete this recipe")
                && SyncMerge.deleteBlockedMessage(
                        card("z", "Fridge", 1, "F"), "Kelly")
                        .startsWith("Only Fridge can delete"), "");

        // --- push result folding ---
        Recipe pushed = card("p", "Matthew", 2000, "Pushed");
        pushed.dirty = true;
        Recipe serverRow = card("p", "Matthew", 2000, "Pushed");
        Recipe kept = SyncMerge.applyPushResult(pushed.copy(), pushed,
                true, serverRow);
        check("applied push goes clean", !kept.dirty, "");
        Recipe editedDuring = card("p", "Matthew", 2500, "Edited again");
        editedDuring.dirty = true;
        kept = SyncMerge.applyPushResult(editedDuring, pushed, true, serverRow);
        check("edit during push kept dirty, not clobbered",
                kept.title.equals("Edited again") && kept.dirty, kept.title);
        Recipe staleRow = card("p", "Kelly", 3000, "Server newer");
        kept = SyncMerge.applyPushResult(pushed.copy(), pushed, false, staleRow);
        check("rejected push adopts stored row clean",
                kept.title.equals("Server newer") && !kept.dirty
                && kept.owner.equals("Kelly"), kept.title);

        // --- FridgeSheet wire format: dinner recipeId ---
        String[][] dp = FridgeSheet.dinnerParams(4, "Tacos", "id-1");
        check("dinnerParams carries day/menu/recipeId",
                dp[0][1].equals("Fri") && dp[1][1].equals("Tacos")
                && dp[2][0].equals("recipeId") && dp[2][1].equals("id-1"), "");
        check("dinnerParams null recipeId unlinks explicitly",
                FridgeSheet.dinnerParams(0, "Soup", null)[2][1].equals(""), "");
        FridgeSheet.Data data = FridgeSheet.parseData(FridgeSheet.parseResponse(
                "{\"ok\":true,\"shopping\":[],\"dinner\":["
                + "{\"day\":\"Mon\",\"menu\":\"Tacos\",\"recipeId\":\"id-1\"},"
                + "{\"day\":\"Tue\",\"menu\":\"Soup\"}]}", 200));
        check("parseData reads recipeId, absent = unlinked",
                data.dinnerRecipeIds[0].equals("id-1")
                && data.dinnerRecipeIds[1].equals(""), "");

        // --- FridgeSheet wire format: recipes ---
        Recipe wire = card("w1", "Matthew", 1234, "Wire stew");
        wire.dirty = true; wire.favorite = true;
        String[][] up = FridgeSheet.upsertParams(wire);
        check("upsertParams id/owner/updatedAt/deleted",
                up[0][1].equals("w1") && up[1][1].equals("Matthew")
                && up[2][1].equals("1234") && up[3][1].equals("FALSE"), "");
        check("upsert json strips local dirty, keeps shared favorite",
                !up[4][1].contains("\"dirty\"")
                && up[4][1].contains("\"favorite\":true"), up[4][1]);
        String[][] del = FridgeSheet.deleteParams(kellys, "Matthew");
        check("deleteParams sends stored owner",
                del[1][1].equals("Kelly"), del[1][1]);
        String form = FridgeSheet.buildFormBody("tok en", "recipeUpsert", up);
        check("form body encodes token/action/json",
                form.startsWith("token=tok+en&action=recipeUpsert")
                && form.contains("json=%7B"), form.substring(0, 60));

        List<Recipe> listed = FridgeSheet.parseRecipesList(
                FridgeSheet.parseResponse(
                "{\"ok\":true,\"recipes\":[{\"id\":\"w1\",\"owner\":\"Kelly\","
                + "\"updatedAt\":2000,\"deleted\":true,\"title\":\"Wire stew\","
                + "\"json\":\"{\\\"id\\\":\\\"w1\\\",\\\"title\\\":\\\"Wire stew\\\","
                + "\\\"owner\\\":\\\"Matthew\\\",\\\"updatedAt\\\":1000,"
                + "\\\"favorite\\\":true}\"}]}", 200));
        check("recipesList parse: columns win over json, dirty false",
                listed.size() == 1 && listed.get(0).owner.equals("Kelly")
                && listed.get(0).updatedAt == 2000 && listed.get(0).deleted
                && listed.get(0).favorite && !listed.get(0).dirty, "");
        FridgeSheet.PushResult pr = FridgeSheet.parsePushResult(
                FridgeSheet.parseResponse(
                "{\"ok\":true,\"applied\":false,\"reason\":\"owner_mismatch\","
                + "\"error\":\"Only Kelly can delete this recipe\","
                + "\"recipe\":{\"id\":\"w1\",\"owner\":\"Kelly\","
                + "\"updatedAt\":2000,\"deleted\":false,\"json\":\"{}\"}}", 200));
        check("push result parse: rejection carries stored row",
                !pr.applied && pr.reason.equals("owner_mismatch")
                && pr.serverRow != null
                && pr.serverRow.owner.equals("Kelly"), pr.error);

        // --- Recipe JSON round-trip of sync fields ---
        Recipe rt = Recipe.fromJson(wire.toJson());
        check("sync fields round-trip", rt.owner.equals("Matthew")
                && rt.updatedAt == 1234 && rt.dirty && !rt.deleted, "");

        // --- Backup merge by id: LWW + tombstone, still dedupes ---
        Recipe existing = card("b1", "Matthew", 2000, "Backup stew");
        existing.notes = "current notes";
        Recipe olderBackup = card("b1", "Matthew", 1000, "Backup stew");
        olderBackup.notes = "old notes";
        Backup.MergeResult bm = Backup.merge(Arrays.asList(existing),
                Arrays.asList(olderBackup));
        check("backup merge: older same-id skipped, current kept",
                bm.skipped == 1 && bm.updated == 0
                && bm.merged.get(0).notes.equals("current notes"), "");
        Recipe newerBackup = card("b1", "Matthew", 3000, "Backup stew");
        newerBackup.notes = "newer notes";
        bm = Backup.merge(Arrays.asList(existing), Arrays.asList(newerBackup));
        check("backup merge: newer same-id updates + dirty for sync",
                bm.updated == 1 && bm.merged.size() == 1
                && bm.merged.get(0).notes.equals("newer notes")
                && bm.merged.get(0).dirty, "");
        Recipe tombBackup = card("b1", "Matthew", 4000, "Backup stew");
        tombBackup.deleted = true;
        bm = Backup.merge(Arrays.asList(existing), Arrays.asList(tombBackup));
        check("backup merge: newer tombstone deletes",
                bm.updated == 1 && bm.merged.get(0).deleted, "");
        Recipe newCard = card("b2", "Kelly", 1000, "New from backup");
        bm = Backup.merge(Arrays.asList(existing), Arrays.asList(newCard));
        check("backup merge: new id added dirty",
                bm.added == 1 && bm.merged.size() == 2
                && byId(bm.merged, "b2").dirty, "");

        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
