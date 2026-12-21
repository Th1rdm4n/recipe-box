package com.muse.recipebox;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class Store {
    private final File file;
    /** All cards including tombstones (deleted=true, hidden in UI). */
    public List<Recipe> recipes = new ArrayList<Recipe>();
    /** "Your name" from Settings; claims ownerless cards on add/sync. */
    public String currentOwner = "";

    public Store(Context ctx) {
        file = new File(ctx.getFilesDir(), "recipes.json");
        load();
    }

    public synchronized void load() {
        recipes = new ArrayList<Recipe>();
        boolean migrated = false;
        try {
            if (!file.exists()) return;
            byte[] buf = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int off = 0, n;
            while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
            in.close();
            JSONArray a = new JSONObject(new String(buf, "UTF-8")).optJSONArray("recipes");
            if (a != null) for (int i = 0; i < a.length(); i++) {
                Recipe r = Recipe.fromJson(a.getJSONObject(i));
                // v1.5.0 migration: stable UUID + updatedAt for pre-sync
                // cards, marked dirty so the first sync claims/pushes them.
                if (r.id == null || r.id.trim().isEmpty()) {
                    r.id = UUID.randomUUID().toString();
                    r.dirty = true;
                    migrated = true;
                }
                if (r.updatedAt <= 0) {
                    r.updatedAt = r.savedDate > 0 ? r.savedDate
                            : System.currentTimeMillis();
                    r.dirty = true;
                    migrated = true;
                }
                if (r.owner == null) r.owner = "";
                // v1.6.0 category migration: auto-tag cards that have
                // no categories and were never hand-categorized (only
                // fills empty lists; manual picks, incl. manual "none",
                // are untouched). Marked dirty for sync but updatedAt
                // is NOT bumped, so a newer manual edit from another
                // device still wins last-write-wins.
                if (Categories.applyAuto(r)) {
                    r.dirty = true;
                    migrated = true;
                }
                recipes.add(r);
            }
        } catch (Exception ignored) {}
        if (migrated) save();
    }

    public synchronized void save() {
        try {
            JSONArray a = new JSONArray();
            for (Recipe r : recipes) a.put(r.toJson());
            JSONObject o = new JSONObject();
            o.put("recipes", a);
            File tmp = new File(file.getParent(), "recipes.json.tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(o.toString().getBytes("UTF-8"));
            out.close();
            tmp.renameTo(file);
        } catch (Exception ignored) {}
    }

    /** Stamp a local change: updatedAt=now, dirty for the next sync, and
     *  claim ownership if the card is still ownerless and a name is set.
     *  Caller saves (or use touchAndSave). */
    public void touch(Recipe r) {
        if (r == null) return;
        if ((r.owner == null || r.owner.trim().isEmpty())
                && currentOwner != null && !currentOwner.trim().isEmpty())
            r.owner = currentOwner.trim();
        r.updatedAt = System.currentTimeMillis();
        r.dirty = true;
    }

    public synchronized void touchAndSave(Recipe r) {
        touch(r);
        save();
    }

    public synchronized List<Recipe> visible() {
        List<Recipe> out = new ArrayList<Recipe>();
        for (Recipe r : recipes) if (!r.deleted) out.add(r);
        return out;
    }

    public synchronized int visibleCount() {
        int n = 0;
        for (Recipe r : recipes) if (!r.deleted) n++;
        return n;
    }

    public synchronized int dirtyCount() {
        int n = 0;
        for (Recipe r : recipes) if (r.dirty) n++;
        return n;
    }

    /**
     * Add or update by stable id first, then by sourceUrl (re-sharing a
     * link updates the existing card, keeping id/owner/favorite/notes/
     * cooked/savedDate, and resurrects a tombstone of the same link).
     * Every path stamps updatedAt + dirty for shared sync.
     */
    public synchronized Recipe addOrUpdate(Recipe r) {
        Recipe existing = null;
        if (r.id != null && !r.id.isEmpty()) existing = byId(r.id);
        if (existing == null && r.sourceUrl != null && !r.sourceUrl.isEmpty()) {
            for (Recipe e : recipes)
                if (e.sourceUrl.equals(r.sourceUrl)) { existing = e; break; }
        }
        if (existing != null && existing != r) {
            r.id = existing.id;
            r.owner = existing.owner;
            r.favorite = existing.favorite;
            r.notes = existing.notes;
            if (!r.platform.isEmpty() && r.ingredients.isEmpty()
                    && !existing.ingredients.isEmpty()) {
                r.ingredients = existing.ingredients;
                r.instructions = existing.instructions;
            }
            // Re-import must not wipe hand-picked categories with the
            // fresh parse's empty list.
            r.categories = existing.categories;
            r.categoriesManual = existing.categoriesManual;
            r.cookedCount = existing.cookedCount;
            r.lastCooked = existing.lastCooked;
            r.savedDate = existing.savedDate;
            r.deleted = false; // re-adding a deleted link brings it back
            recipes.remove(existing);
            recipes.add(0, r);
            Categories.applyAuto(r); // fills only if empty + not manual
            touch(r);
            save();
            return r;
        }
        if (existing == r) {
            // Editing a card already in the store (manual edit): update in
            // place instead of adding a duplicate reference.
            if (r.savedDate == 0) r.savedDate = System.currentTimeMillis();
            Categories.applyAuto(r);
            touch(r);
            save();
            return r;
        }
        if (r.id == null || r.id.isEmpty()) r.id = UUID.randomUUID().toString();
        if (r.savedDate == 0) r.savedDate = System.currentTimeMillis();
        r.deleted = false;
        recipes.add(0, r);
        Categories.applyAuto(r);
        touch(r);
        save();
        return r;
    }

    public synchronized Recipe byId(String id) {
        if (id == null) return null;
        for (Recipe r : recipes) if (id.equals(r.id)) return r;
        return null;
    }

    /** Visible card by id, or null if missing/tombstoned. */
    public synchronized Recipe visibleById(String id) {
        Recipe r = byId(id);
        return (r == null || r.deleted) ? null : r;
    }

    /** Restore/sync: swap in a whole new library and persist. */
    public synchronized void replaceAll(List<Recipe> newRecipes) {
        recipes = new ArrayList<Recipe>(newRecipes);
        save();
    }

    /**
     * Delete = tombstone (v1.5.0): the card stays in the store with
     * deleted=true, stamped + dirty, so sync propagates the delete and an
     * old backup/offline phone can't resurrect it. Owner-only is enforced
     * in the UI and again server-side; this just records the tombstone.
     */
    public synchronized void delete(String id) {
        Recipe r = byId(id);
        if (r != null && !r.deleted) {
            r.deleted = true;
            touch(r);
            save();
        }
    }
}
