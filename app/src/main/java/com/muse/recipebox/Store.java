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
    public List<Recipe> recipes = new ArrayList<Recipe>();

    public Store(Context ctx) {
        file = new File(ctx.getFilesDir(), "recipes.json");
        load();
    }

    public synchronized void load() {
        recipes = new ArrayList<Recipe>();
        try {
            if (!file.exists()) return;
            byte[] buf = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int off = 0, n;
            while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
            in.close();
            JSONArray a = new JSONObject(new String(buf, "UTF-8")).optJSONArray("recipes");
            if (a != null) for (int i = 0; i < a.length(); i++) recipes.add(Recipe.fromJson(a.getJSONObject(i)));
        } catch (Exception ignored) {}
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

    /** Returns existing recipe if same sourceUrl, else adds. Caller checks identity for dedupe toast. */
    public synchronized Recipe addOrUpdate(Recipe r) {
        if (!r.sourceUrl.isEmpty()) {
            for (Recipe e : recipes) {
                if (e.sourceUrl.equals(r.sourceUrl)) {
                    r.id = e.id; r.favorite = e.favorite; r.notes = e.notes;
                    if (!r.platform.isEmpty() && r.ingredients.isEmpty() && !e.ingredients.isEmpty()) {
                        r.ingredients = e.ingredients; r.instructions = e.instructions;
                    }
                    r.cookedCount = e.cookedCount; r.lastCooked = e.lastCooked;
                    r.savedDate = e.savedDate;
                    recipes.remove(e);
                    recipes.add(0, r);
                    save();
                    return r;
                }
            }
        }
        if (r.id.isEmpty()) r.id = UUID.randomUUID().toString();
        if (r.savedDate == 0) r.savedDate = System.currentTimeMillis();
        recipes.add(0, r);
        save();
        return r;
    }

    public synchronized Recipe byId(String id) {
        for (Recipe r : recipes) if (r.id.equals(id)) return r;
        return null;
    }

    /** Restore: swap in a whole new library (merge result or backup) and persist. */
    public synchronized void replaceAll(List<Recipe> newRecipes) {
        recipes = new ArrayList<Recipe>(newRecipes);
        save();
    }

    public synchronized void delete(String id) {
        Recipe r = byId(id);
        if (r != null) { recipes.remove(r); save(); }
    }
}
