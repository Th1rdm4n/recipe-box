package com.muse.recipebox;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Backup envelope + restore logic (v1.4.3). Pure JSON/List code, no Android
 * imports, so tests/TestBackup.java covers it on a desktop JVM.
 *
 * Envelope: {app:"recipe-box", version:1, exportedAt:<epoch ms>,
 *            appVersion:"1.4.3", data:{recipes:[full Recipe cards],
 *            settings:{non-secret only}}}
 *
 * The Fridge Sheet URL + token are NEVER in a backup: sanitizeSettings()
 * strips them (and any token/secret/password-ish key) on export AND on
 * import, so even a hand-edited backup file can't smuggle credentials in.
 * After restoring on a new phone the Fridge connection is reconnected by
 * hand in Settings.
 */
public class Backup {
    public static final String APP_ID = "recipe-box";
    public static final int FORMAT_VERSION = 1;

    public static class Parsed {
        public List<Recipe> recipes = new ArrayList<Recipe>();
        public JSONObject settings = new JSONObject();
        public long exportedAt = 0;
        public int version = 0;
        public String appVersion = "";
    }

    public static class MergeResult {
        public List<Recipe> merged = new ArrayList<Recipe>();
        public int added = 0;
        public int skipped = 0;
        public int updated = 0; // same id, backup copy newer (v1.5.0)
    }

    /** Suggested file name for the create-document picker. */
    public static String suggestedFileName(long whenMs) {
        java.text.SimpleDateFormat f =
                new java.text.SimpleDateFormat("yyyyMMdd", Locale.US);
        return "recipe-box-backup-" + f.format(new java.util.Date(whenMs)) + ".json";
    }

    /**
     * Copy of a settings object with every secret-ish key removed.
     * Explicitly drops the Fridge Sheet URL/token; also drops any key whose
     * name mentions token/secret/password/fridge, so a future pref can't
     * leak into a backup by accident.
     */
    public static JSONObject sanitizeSettings(JSONObject in) {
        JSONObject out = new JSONObject();
        if (in == null) return out;
        Iterator<String> keys = in.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            String lk = k.toLowerCase(Locale.US);
            if (lk.equals("fridge_url") || lk.equals("fridge_token")
                    || lk.contains("token") || lk.contains("secret")
                    || lk.contains("password") || lk.contains("fridge")) continue;
            try { out.put(k, in.opt(k)); } catch (Exception ignored) {}
        }
        return out;
    }

    public static JSONObject buildEnvelope(List<Recipe> recipes, JSONObject settings,
                                           long exportedAt, String appVersion) throws Exception {
        JSONArray arr = new JSONArray();
        if (recipes != null) for (Recipe r : recipes) arr.put(r.toJson());
        JSONObject data = new JSONObject();
        data.put("recipes", arr);
        data.put("settings", sanitizeSettings(settings));
        JSONObject env = new JSONObject();
        env.put("app", APP_ID);
        env.put("version", FORMAT_VERSION);
        env.put("exportedAt", exportedAt);
        if (appVersion != null && !appVersion.isEmpty()) env.put("appVersion", appVersion);
        env.put("data", data);
        return env;
    }

    public static String buildJson(List<Recipe> recipes, JSONObject settings,
                                   long exportedAt, String appVersion) throws Exception {
        return buildEnvelope(recipes, settings, exportedAt, appVersion).toString(2);
    }

    /**
     * Validate + parse a backup file's text. Throws with a plain-language
     * message for: empty file, not JSON (corrupt/truncated), wrong app,
     * newer format version, missing data/recipes, non-object recipe entry.
     * Nothing is mutated here — the caller only touches the store after
     * this returns cleanly.
     */
    public static Parsed parse(String text) throws Exception {
        if (text == null || text.trim().isEmpty())
            throw new Exception("That file is empty — it isn't a Recipe Box backup.");
        JSONObject env;
        try {
            env = new JSONObject(text.trim());
        } catch (Exception e) {
            throw new Exception("That file isn't readable JSON — it may be corrupt, "
                    + "truncated, or not a backup at all. (" + e.getMessage() + ")");
        }
        String app = env.optString("app", "");
        if (!APP_ID.equals(app))
            throw new Exception("That backup is for \"" + (app.isEmpty() ? "another app" : app)
                    + "\", not Recipe Box — nothing was restored.");
        if (!env.has("version"))
            throw new Exception("That backup has no format version — nothing was restored.");
        int version = env.optInt("version", -1);
        if (version < 1)
            throw new Exception("That backup's format version is unreadable — nothing was restored.");
        if (version > FORMAT_VERSION)
            throw new Exception("That backup was made by a newer Recipe Box (format v"
                    + version + "). Update the app first — nothing was restored.");
        JSONObject data = env.optJSONObject("data");
        if (data == null)
            throw new Exception("That backup has no data section — nothing was restored.");
        JSONArray arr = data.optJSONArray("recipes");
        if (arr == null)
            throw new Exception("That backup has no recipe list — nothing was restored.");
        Parsed p = new Parsed();
        p.version = version;
        p.exportedAt = env.optLong("exportedAt", 0);
        p.appVersion = env.optString("appVersion", "");
        p.settings = sanitizeSettings(data.optJSONObject("settings"));
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null)
                throw new Exception("Recipe #" + (i + 1) + " in that backup is damaged — "
                        + "nothing was restored.");
            Recipe r = Recipe.fromJson(o);
            // Old backups have no categories field: auto-suggest from
            // title/ingredients (manual picks in newer backups, incl.
            // manual "none", are never overwritten).
            Categories.applyAuto(r);
            p.recipes.add(r);
        }
        ensureIds(p.recipes);
        return p;
    }

    /** Every card needs a unique non-empty id (detail view looks up by id). */
    public static void ensureIds(List<Recipe> recipes) {
        Set<String> seen = new HashSet<String>();
        for (Recipe r : recipes) {
            if (r.id == null || r.id.trim().isEmpty() || seen.contains(r.id))
                r.id = UUID.randomUUID().toString();
            seen.add(r.id);
        }
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }

    /**
     * Is `incoming` already in `pool`? Same id (both non-empty) counts;
     * otherwise same source URL + title (both normalized). A card with no
     * URL and no title match is never a duplicate.
     */
    public static boolean isDuplicate(Recipe incoming, List<Recipe> pool) {
        for (Recipe e : pool) {
            if (!norm(incoming.id).isEmpty() && incoming.id.equals(e.id)) return true;
            if (!norm(incoming.sourceUrl).isEmpty()
                    && norm(incoming.sourceUrl).equals(norm(e.sourceUrl))
                    && norm(incoming.title).equals(norm(e.title))) return true;
        }
        return false;
    }

    /**
     * Merge by id first (v1.5.0 shared sync): a backup card with the same
     * UUID as a card here replaces it only when its updatedAt is newer
     * (last-write-wins, tombstones included — restoring a newer backup
     * can't resurrect a card deleted after the backup, and a newer
     * tombstone in the backup deletes here). Same id older/equal: the
     * card here wins untouched. Different id but same sourceUrl+title:
     * duplicate, skipped. Anything added/updated is marked dirty so the
     * next shared sync pushes it; the server's own LWW still guards
     * against overwriting a newer shared copy.
     */
    public static MergeResult merge(List<Recipe> existing, List<Recipe> incoming) {
        MergeResult res = new MergeResult();
        if (existing != null) res.merged.addAll(existing);
        if (incoming != null) for (Recipe r : incoming) {
            Recipe sameId = null;
            if (!norm(r.id).isEmpty())
                for (Recipe e : res.merged)
                    if (r.id.equals(e.id)) { sameId = e; break; }
            if (sameId != null) {
                if (r.updatedAt > sameId.updatedAt) {
                    r.dirty = true;
                    res.merged.set(res.merged.indexOf(sameId), r);
                    res.updated++;
                } else {
                    res.skipped++;
                }
            } else if (isDuplicate(r, res.merged)) {
                res.skipped++;
            } else {
                r.dirty = true;
                res.merged.add(r);
                res.added++;
            }
        }
        ensureIds(res.merged);
        return res;
    }
}
