package com.muse.recipebox;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Optional connection to the Fridge Hub shared shopping/dinner Sheet,
 * through the same Google Apps Script web app the fridge tablet uses
 * (fridge-hub/apps-script/Code.gs). All actions are token-gated GETs
 * answered with JSON after a 302 redirect:
 *   ?token=T&action=get                    -> {ok, shopping:[{row,item,done,by}],
 *                                              dinner:[{day,menu,recipeId,
 *                                              entries:[{name,recipeId?}],
 *                                              notes}]}
 *   action=dinnerEntries (POST form)       -> {ok, day, menu, recipeId,
 *                                              entries:[...]}  (v1.6.0)
 *   ?token=T&action=dinnerNotes&day=Mon&notes=X -> {ok, day, notes} (v1.6.1)
 *   ?token=T&action=dinnerClearWeek        -> clears entries+notes, all
 *                                              7 days (v1.6.1)
 * Dinner day = list of entries {name, recipeId?} (v1.6.0 shared spec):
 * Sheet column B menu = names joined " + ", column C = JSON array of
 * entries (authoritative when present), column D = per-day notes
 * (v1.6.1, cooking instructions). get's recipeId = first linked
 * entry, for old clients. Old dinner/dinnerSet single writes still
 * work server-side; dinnerEntries is POST form like recipeUpsert so a
 * long entry list never risks GET URL length. Entry writes never touch
 * notes; dinnerNotes (empty notes clears column D only) never touches
 * entries; only dinnerClearWeek clears both, for all seven days.
 * Days are persistent Mon..Sun slots: no date/week key anywhere, and
 * nothing auto-clears — a menu stays until replaced or cleared.
 *   ?token=T&action=add&item=X&by=Y        -> {ok, row, item}
 *   ?token=T&action=dinnerSet&day=Mon&menu=X&recipeId=<uuid or "">
 *                                          -> {ok, day, menu, recipeId}
 *   action=recipesList                     -> {ok, recipes:[{id,owner,updatedAt,
 *                                              deleted,title,json(string)}]}
 *   action=recipeUpsert (POST form)        -> {ok, applied, recipe:{...row}}
 *   action=recipeDelete (POST form)        -> {ok, applied, recipe:{...row}}
 * Recipe upsert/delete are POST form fields (a full card JSON is too big
 * for a safe GET URL); the 302 is followed with a GET for the result.
 * Owner rules are enforced server-side: anyone may edit, only the stored
 * owner may delete/resurrect, upserts preserve the stored owner.
 * Errors come back as {ok:false, error:"..."} and are thrown verbatim.
 *
 * Pure Java + org.json (no Android types) so the URL building, response
 * parsing, and dedupe logic run in desktop tests. URL/token storage is
 * the caller's job (SharedPreferences in MainActivity). The token is
 * never logged: log lines carry the action and counts only, and network
 * exception messages (which can embed the full URL) are not surfaced.
 * All network methods block: call off the UI thread.
 */
public class FridgeSheet {
    /** Plain-language failure safe to show (and log) as-is. */
    public static class FridgeException extends Exception {
        public FridgeException(String msg) { super(msg); }
    }

    public static final String[] DAYS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
    public static final String[] DAY_NAMES =
            {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};

    public static class Item {
        public String title = "";
        public boolean done;
        public String by = "";
        public int row;
    }

    /** One dish on a dinner day (v1.6.0): a name, optionally linked to
     *  a Recipe Box card by UUID (recipeId "" = plain text entry). */
    public static class DinnerEntry {
        public String name = "";
        public String recipeId = "";
        public DinnerEntry() {}
        public DinnerEntry(String name, String recipeId) {
            this.name = name == null ? "" : name.trim();
            this.recipeId = recipeId == null ? "" : recipeId.trim();
        }
        public boolean linked() { return recipeId != null && !recipeId.trim().isEmpty(); }
        public DinnerEntry copy() { return new DinnerEntry(name, recipeId); }
    }

    public static class Data {
        public final List<Item> shopping = new ArrayList<Item>();
        public final String[] dinner = new String[7]; // Mon..Sun, "" = blank
        /** Recipe Box UUID linked to each day, "" = plain menu text.
         *  v1.6.0: first linked entry's id (old-client compat). */
        public final String[] dinnerRecipeIds = new String[7];
        /** v1.6.0: the day's entries, Mon..Sun. Authoritative; dinner[]
         *  menu text is their names joined " + ". */
        @SuppressWarnings("unchecked")
        public final List<DinnerEntry>[] dinnerEntries = new List[7];
        /** v1.6.1: per-day cooking notes (Sheet column D), Mon..Sun,
         *  "" = no note. Independent of entries: clearing a day's
         *  dishes leaves its note, and vice versa. */
        public final String[] dinnerNotes = new String[7];

        Data() {
            for (int i = 0; i < 7; i++) {
                dinner[i] = ""; dinnerRecipeIds[i] = ""; dinnerNotes[i] = "";
                dinnerEntries[i] = new ArrayList<DinnerEntry>();
            }
        }

        public boolean hasNote(int dayIdx) {
            return dayIdx >= 0 && dayIdx < 7
                    && dinnerNotes[dayIdx] != null
                    && !dinnerNotes[dayIdx].trim().isEmpty();
        }

        public int dinnerNotesSet() {
            int n = 0;
            for (int i = 0; i < 7; i++) if (hasNote(i)) n++;
            return n;
        }

        /** Titles of unchecked shopping items — the dedupe set. */
        public List<String> uncheckedTitles() {
            List<String> out = new ArrayList<String>();
            for (Item it : shopping) if (!it.done) out.add(it.title);
            return out;
        }

        public int uncheckedCount() {
            int n = 0;
            for (Item it : shopping) if (!it.done) n++;
            return n;
        }

        public int doneCount() {
            int n = 0;
            for (Item it : shopping) if (it.done) n++;
            return n;
        }

        /** Items the Fridge viewer shows: checked-off items stay hidden
         *  unless showChecked (Matthew, Dec 20 2026: checking an item off
         *  and refreshing should make it go away). Order preserved. */
        public List<Item> visibleShopping(boolean showChecked) {
            List<Item> out = new ArrayList<Item>();
            for (Item it : shopping) if (showChecked || !it.done) out.add(it);
            return out;
        }

        public int dinnerDaysSet() {
            int n = 0;
            for (int i = 0; i < 7; i++)
                if (!dinnerEntries[i].isEmpty() || !dinner[i].trim().isEmpty()) n++;
            return n;
        }
    }

    /** Result of splitting selected ingredients against the current list. */
    public static class Partition {
        public final List<String> toAdd = new ArrayList<String>();
        public final List<String> skipped = new ArrayList<String>();
    }

    public static boolean isConfigured(String url, String token) {
        return url != null && !url.trim().isEmpty()
                && token != null && !token.trim().isEmpty();
    }

    /**
     * Normalize a pasted Apps Script Web App URL, or throw with a
     * plain-English reason. Same rules as Fridge Hub: https, ends /exec,
     * stray query text stripped, /dev test URL rejected.
     */
    public static String normalizeUrl(String raw) throws Exception {
        String v = raw == null ? "" : raw.trim();
        if (v.isEmpty()) throw new Exception("Paste the Apps Script URL first");
        int q = v.indexOf('?');
        if (q >= 0) v = v.substring(0, q);
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        if (!v.startsWith("https://"))
            throw new Exception("URL must start with https:// — copy the full deployment URL");
        if (v.endsWith("/dev"))
            throw new Exception("That's the /dev test URL, which needs a Google sign-in. "
                    + "Use the deployment URL ending in /exec");
        if (!v.endsWith("/exec"))
            throw new Exception("URL should end in /exec — copy it from Deploy > Manage deployments");
        return v;
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; } // UTF-8 always exists
    }

    /** Build the full request URL with every parameter URL-encoded. */
    public static String buildUrl(String base, String token, String action, String[][] params) {
        StringBuilder u = new StringBuilder(base.trim());
        u.append("?token=").append(enc(token.trim()));
        u.append("&action=").append(enc(action));
        if (params != null)
            for (String[] kv : params)
                u.append('&').append(enc(kv[0])).append('=').append(enc(kv[1]));
        return u.toString();
    }

    /** Dedupe key: exact match, case-insensitive, trimmed. Nothing fuzzier. */
    public static String normItem(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }

    /**
     * Split selected ingredients into to-add vs skipped. An ingredient is
     * skipped when an unchecked item already on the list matches it
     * exactly (case-insensitive, trimmed), or when the same line was
     * already selected earlier in this batch. Checked-off items do not
     * block re-adding — if it's ticked, you presumably still need it.
     */
    public static Partition partition(List<String> selected, List<String> uncheckedOnList) {
        Set<String> seen = new HashSet<String>();
        for (String t : uncheckedOnList) seen.add(normItem(t));
        Partition p = new Partition();
        for (String s : selected) {
            String item = s == null ? "" : s.trim();
            if (item.isEmpty()) continue;
            if (seen.contains(normItem(item))) p.skipped.add(item);
            else { p.toAdd.add(item); seen.add(normItem(item)); }
        }
        return p;
    }

    // ---------- response parsing (pure, desktop-testable) ----------

    /** Parse a response body; throws the server's error text on ok:false. */
    public static JSONObject parseResponse(String body, int httpCode) throws Exception {
        String b = body == null ? "" : body.trim();
        if (!b.startsWith("{"))
            throw new FridgeException("Got a web page instead of data (HTTP " + httpCode
                    + "). Check the deployment is Execute as Me / Who has access: "
                    + "Anyone, and the URL ends in /exec");
        JSONObject j;
        try { j = new JSONObject(b); }
        catch (Exception e) { throw new FridgeException("The Fridge Sheet sent back unreadable data."); }
        if (!j.optBoolean("ok"))
            throw new FridgeException(j.optString("error", "The Fridge Sheet returned an error"));
        return j;
    }

    public static Data parseData(JSONObject j) {
        Data d = new Data();
        JSONArray shop = j.optJSONArray("shopping");
        if (shop != null) {
            for (int i = 0; i < shop.length(); i++) {
                JSONObject o = shop.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.title = o.optString("item").trim();
                if (it.title.isEmpty()) continue;
                it.done = o.optBoolean("done");
                it.by = o.optString("by").trim();
                it.row = o.optInt("row", 0);
                d.shopping.add(it);
            }
        }
        JSONArray din = j.optJSONArray("dinner");
        if (din != null) {
            for (int i = 0; i < din.length(); i++) {
                JSONObject o = din.optJSONObject(i);
                if (o == null) continue;
                String day = o.optString("day").trim();
                for (int k = 0; k < 7; k++)
                    if (DAYS[k].equalsIgnoreCase(day)) {
                        String menu = o.optString("menu").trim();
                        String recipeId = o.optString("recipeId").trim();
                        // v1.6.0 shared spec: entries authoritative
                        // when present; else legacy menu+recipeId is a
                        // single entry; empty menu = no entries.
                        List<DinnerEntry> entries = parseEntriesField(o);
                        if (entries == null) {
                            entries = new ArrayList<DinnerEntry>();
                            if (!menu.isEmpty())
                                entries.add(new DinnerEntry(menu, recipeId));
                        }
                        d.dinnerEntries[k] = entries;
                        d.dinnerNotes[k] = parseNotesField(o);
                        d.dinner[k] = entries.isEmpty() ? ""
                                : (!menu.isEmpty() ? menu : menuText(entries));
                        d.dinnerRecipeIds[k] = firstRecipeId(entries);
                        if (d.dinnerRecipeIds[k].isEmpty() && entries.isEmpty())
                            d.dinnerRecipeIds[k] = "";
                    }
            }
        }
        return d;
    }


    // ---------- dinner entries (v1.6.0, pure / desktop-tested) ----------

    /** Entries field from a get-response day object: a JSON array of
     *  {name, recipeId?} (a JSON string of the same is also accepted,
     *  mirroring the Sheet's column C). Null when the field is absent
     *  (legacy response); an empty list when present-but-empty, which
     *  is authoritative — the day is cleared even if menu text lingers. */
    public static List<DinnerEntry> parseEntriesField(JSONObject dayObj) {
        if (dayObj == null || !dayObj.has("entries")
                || dayObj.isNull("entries")) return null;
        Object v = dayObj.opt("entries");
        JSONArray arr = null;
        if (v instanceof JSONArray) arr = (JSONArray) v;
        else if (v instanceof String) {
            String t = ((String) v).trim();
            if (t.isEmpty()) return new ArrayList<DinnerEntry>();
            try { arr = new JSONArray(t); }
            catch (Exception e) { return null; } // unreadable -> legacy
        }
        if (arr == null) return null;
        List<DinnerEntry> out = new ArrayList<DinnerEntry>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                String name = arr.optString(i, "").trim();
                if (!name.isEmpty()) out.add(new DinnerEntry(name, ""));
                continue;
            }
            String name = o.optString("name").trim();
            if (name.isEmpty()) continue;
            out.add(new DinnerEntry(name, o.optString("recipeId").trim()));
        }
        return out;
    }

    public static List<DinnerEntry> copyEntries(List<DinnerEntry> in) {
        List<DinnerEntry> out = new ArrayList<DinnerEntry>();
        if (in != null) for (DinnerEntry e : in)
            if (e != null && !e.name.trim().isEmpty()) out.add(e.copy());
        return out;
    }

    /** Sheet column B text: entry names joined " + ". */
    public static String menuText(List<DinnerEntry> entries) {
        StringBuilder b = new StringBuilder();
        if (entries != null) for (DinnerEntry e : entries) {
            if (e == null || e.name.trim().isEmpty()) continue;
            if (b.length() > 0) b.append(" + ");
            b.append(e.name.trim());
        }
        return b.toString();
    }

    /** First linked recipeId (old-client compat field), "" if none. */
    public static String firstRecipeId(List<DinnerEntry> entries) {
        if (entries != null) for (DinnerEntry e : entries)
            if (e != null && e.linked()) return e.recipeId.trim();
        return "";
    }

    public static boolean containsRecipe(List<DinnerEntry> entries, String recipeId) {
        if (entries == null || recipeId == null || recipeId.trim().isEmpty())
            return false;
        for (DinnerEntry e : entries)
            if (e != null && recipeId.trim().equals(e.recipeId.trim()))
                return true;
        return false;
    }

    /**
     * ADD TO DAY: append entry to a copy of existing. Returns null when
     * the same recipeId is already on the day (caller toasts "already
     * planned"). A same-name unlinked entry is upgraded in place to the
     * linked entry instead of duplicating the dish.
     */
    public static List<DinnerEntry> addEntry(List<DinnerEntry> existing,
                                             DinnerEntry entry) {
        if (entry == null || entry.name.trim().isEmpty())
            return copyEntries(existing);
        if (entry.linked() && containsRecipe(existing, entry.recipeId))
            return null;
        List<DinnerEntry> out = copyEntries(existing);
        for (int i = 0; i < out.size(); i++) {
            DinnerEntry e = out.get(i);
            if (!e.linked() && e.name.trim().equalsIgnoreCase(entry.name.trim())) {
                out.set(i, entry.copy());
                return out;
            }
        }
        out.add(entry.copy());
        return out;
    }

    /** REPLACE ALL: the day becomes just this entry. */
    public static List<DinnerEntry> replaceEntries(DinnerEntry entry) {
        List<DinnerEntry> out = new ArrayList<DinnerEntry>();
        if (entry != null && !entry.name.trim().isEmpty()) out.add(entry.copy());
        return out;
    }

    /** Edit-dialog manual entry: append plain text; false = blank or an
     *  exact (case-insensitive) duplicate already on the day. */
    public static boolean addManualEntry(List<DinnerEntry> entries, String name) {
        String n = name == null ? "" : name.trim();
        if (entries == null || n.isEmpty()) return false;
        for (DinnerEntry e : entries)
            if (e.name.trim().equalsIgnoreCase(n)) return false;
        entries.add(new DinnerEntry(n, ""));
        return true;
    }

    /** JSON array string for the dinnerEntries write / Sheet column C.
     *  recipeId included only when linked ({name, recipeId?} spec). */
    public static String entriesJson(List<DinnerEntry> entries) {
        JSONArray arr = new JSONArray();
        if (entries != null) for (DinnerEntry e : entries) {
            if (e == null || e.name.trim().isEmpty()) continue;
            JSONObject o = new JSONObject();
            try {
                o.put("name", e.name.trim());
                if (e.linked()) o.put("recipeId", e.recipeId.trim());
            } catch (Exception ignored) {}
            arr.put(o);
        }
        return arr.toString();
    }

    public static String[][] dinnerEntriesParams(int dayIdx,
                                                 List<DinnerEntry> entries) {
        return new String[][]{{"day", DAYS[dayIdx]},
                {"entries", entriesJson(entries)}};
    }

    /** Pre-redeploy fallback: a day of 0-1 entries can still be written
     *  through the old dinnerSet action, so PLAN DINNER keeps working
     *  until the new Code.gs is deployed. Multi-entry days cannot. */
    public static boolean canLegacyFallback(List<DinnerEntry> entries) {
        return entries == null || copyEntries(entries).size() <= 1;
    }

    // ---------- dinner notes + clear week (v1.6.1, pure / desktop-tested) ----------

    /** Notes field from a get-response day object (Sheet column D).
     *  Absent (legacy script/row) or JSON null -> "". A plain string is
     *  trimmed at the ends only — internal line breaks are cooking
     *  instructions and stay. An object form ({text|value|note}) is
     *  unwrapped rather than printed as raw JSON; anything else -> "". */
    public static String parseNotesField(JSONObject dayObj) {
        if (dayObj == null || !dayObj.has("notes")
                || dayObj.isNull("notes")) return "";
        Object v = dayObj.opt("notes");
        if (v instanceof String) return ((String) v).trim();
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            String t = o.optString("text", "");
            if (t.trim().isEmpty()) t = o.optString("value", "");
            if (t.trim().isEmpty()) t = o.optString("note", "");
            return t.trim();
        }
        if (v instanceof Number || v instanceof Boolean)
            return String.valueOf(v).trim();
        return "";
    }

    /** dinnerNotes write params: empty notes clears column D only. */
    public static String[][] dinnerNotesParams(int dayIdx, String notes) {
        return new String[][]{{"day", DAYS[dayIdx]},
                {"notes", notes == null ? "" : notes.trim()}};
    }

    /** True when the deployed script predates an action (its answer is
     *  "Unknown action", or a sign-in page instead of JSON). */
    public static boolean isUnknownAction(Exception e) {
        String m = (e == null || e.getMessage() == null) ? "" : e.getMessage();
        return m.contains("Unknown action")
                || m.contains("web page instead of data");
    }

    /** Redeploy instruction for a pre-v1.6.1 script. Nothing was written
     *  server-side when this is thrown, so no menu/note data is lost. */
    public static FridgeException redeployException(String feature) {
        return new FridgeException(feature + " needs the new Fridge Sheet "
                + "script. Paste the new Code.gs in Apps Script and redeploy "
                + "as a NEW VERSION (same /exec URL, same token), then try "
                + "again. Nothing was changed.");
    }

    // ---------- network (blocking; off the UI thread) ----------

    public static Data getData(String base, String token) throws Exception {
        return parseData(call(base, token, "get", null));
    }

    public static void addItem(String base, String token, String item, String by) throws Exception {
        call(base, token, "add", new String[][]{{"item", item}, {"by", by}});
    }

    /** Menu-only write kept for compatibility: sends recipeId="" so the
     *  day is explicitly unlinked (absent would preserve a stale link). */
    public static void setDinner(String base, String token, int dayIdx, String menu) throws Exception {
        setDinner(base, token, dayIdx, menu, "");
    }

    /** Plan a day, optionally linked to a Recipe Box card by UUID.
     *  recipeId "" = plain menu text, no link. */
    public static void setDinner(String base, String token, int dayIdx, String menu,
                                 String recipeId) throws Exception {
        call(base, token, "dinnerSet", dinnerParams(dayIdx, menu, recipeId));
    }

    public static String[][] dinnerParams(int dayIdx, String menu, String recipeId) {
        return new String[][]{{"day", DAYS[dayIdx]}, {"menu", menu == null ? "" : menu},
                {"recipeId", recipeId == null ? "" : recipeId.trim()}};
    }

    /**
     * Write a whole dinner day as entries (v1.6.0, POST form). Needs
     * the new Code.gs; if the deployment predates dinnerEntries and
     * the day fits the old single-menu shape (0-1 entries), falls back
     * to dinnerSet so planning keeps working before the redeploy.
     * Multi-entry days against an old deployment throw with the
     * redeploy instruction and change nothing.
     */
    public static void setDinnerEntries(String base, String token, int dayIdx,
                                        List<DinnerEntry> entries) throws Exception {
        List<DinnerEntry> clean = copyEntries(entries);
        try {
            callPost(base, token, "dinnerEntries",
                    dinnerEntriesParams(dayIdx, clean));
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            boolean oldScript = m.contains("Unknown action")
                    || m.contains("web page instead of data");
            if (!oldScript) throw e;
            if (!canLegacyFallback(clean))
                throw new FridgeException("Multiple dishes per day needs the "
                        + "new Fridge Sheet script. Paste the new Code.gs in "
                        + "Apps Script and redeploy as a NEW VERSION (same "
                        + "/exec URL, same token), then try again. Nothing "
                        + "was changed.");
            Fetcher.log("fridge dinnerEntries unsupported, legacy fallback day="
                    + DAYS[dayIdx] + " entries=" + clean.size());
            setDinner(base, token, dayIdx, menuText(clean),
                    firstRecipeId(clean));
        }
    }

    /**
     * Write one day's cooking notes (v1.6.1, GET like the other simple
     * actions). Empty notes clears Sheet column D only — entries are
     * never touched. A pre-v1.6.1 deployment answers "Unknown action";
     * that becomes the redeploy instruction and nothing was changed.
     * Note text is never logged (length only, by the caller).
     */
    public static void setDinnerNotes(String base, String token, int dayIdx,
                                      String notes) throws Exception {
        try {
            call(base, token, "dinnerNotes", dinnerNotesParams(dayIdx, notes));
        } catch (Exception e) {
            if (isUnknownAction(e))
                throw redeployException("Dinner notes");
            throw e;
        }
    }

    /**
     * Clear the whole week (v1.6.1): entries AND notes for all seven
     * Mon..Sun slots, server-side in one action. This is the only
     * notes-clearing path besides the per-day notes dialog, and the
     * only week-wide clear — there is no automatic weekly rollover.
     * Old deployment -> redeploy instruction, nothing changed.
     */
    public static void clearDinnerWeek(String base, String token) throws Exception {
        try {
            call(base, token, "dinnerClearWeek", null);
        } catch (Exception e) {
            if (isUnknownAction(e))
                throw redeployException("Clear week");
            throw e;
        }
    }

    // ---------- shared cookbook sync (v1.5.0) ----------

    /** Server's answer to an upsert/delete. applied=false carries the
     *  stored row (stale / owner_mismatch) so the caller can adopt it. */
    public static class PushResult {
        public boolean applied;
        public boolean claimed;
        public boolean truncated;
        public String reason = "";
        public String error = "";
        public Recipe serverRow; // null if the server sent no row
    }

    public static String[][] upsertParams(Recipe r) {
        return new String[][]{
                {"id", r.id},
                {"owner", r.owner == null ? "" : r.owner.trim()},
                {"updatedAt", String.valueOf(r.updatedAt)},
                {"deleted", r.deleted ? "TRUE" : "FALSE"},
                {"json", r.syncJsonText()}};
    }

    public static String[][] deleteParams(Recipe r, String yourName) {
        String owner = (r.owner != null && !r.owner.trim().isEmpty())
                ? r.owner.trim()
                : (yourName == null ? "" : yourName.trim());
        return new String[][]{
                {"id", r.id},
                {"owner", owner},
                {"updatedAt", String.valueOf(r.updatedAt)},
                {"title", r.title == null ? "" : r.title}};
    }

    /** One Recipes-tab row -> Recipe. Column values win over the JSON's
     *  copies; dirty is always false for a card that came from the server. */
    public static Recipe parseRecipeRow(JSONObject o) {
        Recipe r;
        String json = o.optString("json", "");
        try {
            r = json.trim().isEmpty() ? new Recipe() : Recipe.fromJson(new JSONObject(json));
        } catch (Exception e) {
            r = new Recipe();
        }
        if (!o.optString("id").trim().isEmpty()) r.id = o.optString("id").trim();
        if (!o.optString("owner").trim().isEmpty()) r.owner = o.optString("owner").trim();
        if (o.optLong("updatedAt") > 0) r.updatedAt = o.optLong("updatedAt");
        if (o.has("deleted")) r.deleted = o.optBoolean("deleted");
        if (r.title == null || r.title.isEmpty()) r.title = o.optString("title");
        r.dirty = false;
        return r;
    }

    public static List<Recipe> parseRecipesList(JSONObject j) {
        List<Recipe> out = new ArrayList<Recipe>();
        JSONArray arr = j.optJSONArray("recipes");
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Recipe r = parseRecipeRow(o);
            if (r.id != null && !r.id.isEmpty()) out.add(r);
        }
        return out;
    }

    public static PushResult parsePushResult(JSONObject j) {
        PushResult pr = new PushResult();
        pr.applied = j.optBoolean("applied");
        pr.claimed = j.optBoolean("claimed");
        pr.truncated = j.optBoolean("truncated");
        pr.reason = j.optString("reason", "");
        pr.error = j.optString("error", "");
        JSONObject row = j.optJSONObject("recipe");
        if (row != null) pr.serverRow = parseRecipeRow(row);
        return pr;
    }

    public static List<Recipe> recipesList(String base, String token) throws Exception {
        return parseRecipesList(call(base, token, "recipesList", null));
    }

    public static PushResult recipeUpsert(String base, String token, Recipe r) throws Exception {
        return parsePushResult(callPost(base, token, "recipeUpsert", upsertParams(r)));
    }

    public static PushResult recipeDelete(String base, String token, Recipe r,
                                          String yourName) throws Exception {
        return parsePushResult(callPost(base, token, "recipeDelete",
                deleteParams(r, yourName)));
    }

    /** Toggle a shopping item done/undone. Row + item title are both sent;
     *  Code.gs verifies the title still sits on that row before writing,
     *  so a list edited elsewhere can't check off the wrong item. */
    public static void toggleItem(String base, String token, int row, boolean done, String item)
            throws Exception {
        call(base, token, "toggle", new String[][]{{"row", String.valueOf(row)},
                {"done", done ? "TRUE" : "FALSE"}, {"item", item == null ? "" : item}});
    }

    /** Delete every checked-off row from the Sheet (Code.gs action=clear,
     *  already in his live deployment — no redeploy needed). Returns how
     *  many rows the server removed. Unchecked rows are rewritten in
     *  place server-side, so their row numbers change: reload after. */
    public static int clearChecked(String base, String token) throws Exception {
        JSONObject j = call(base, token, "clear", null);
        return j.optInt("removed", 0);
    }

    /**
     * Exactly the checked entries, in order. Selection state lives in one
     * boolean[] the dialog rows toggle directly; this is the single place
     * that turns it into the add list (desktop-tested), so what the rows
     * show checked is what gets sent.
     */
    public static List<String> selectedItems(List<String> items, boolean[] checked) {
        List<String> out = new ArrayList<String>();
        if (items == null) return out;
        for (int i = 0; i < items.size(); i++) {
            if (checked != null && i < checked.length && checked[i]) {
                String t = items.get(i) == null ? "" : items.get(i).trim();
                if (!t.isEmpty()) out.add(t);
            }
        }
        return out;
    }

    /** Fresh picker selection: NOTHING checked (v1.4.5). The picker used
     *  to open all-checked; tapping wanted items unchecked them and the
     *  rest were added (twice: Dec 20 12:54 AM and again that evening).
     *  Opt-in only: the user taps exactly what to add. */
    public static boolean[] newSelection(int size) {
        return new boolean[Math.max(0, size)];
    }

    public static void toggleSelection(boolean[] checked, int idx) {
        if (checked != null && idx >= 0 && idx < checked.length)
            checked[idx] = !checked[idx];
    }

    public static void setAllSelection(boolean[] checked, boolean on) {
        if (checked != null)
            for (int i = 0; i < checked.length; i++) checked[i] = on;
    }

    /** ADD button label carries the exact count; disabled at zero. */
    public static String addButtonText(boolean[] checked) {
        int n = countChecked(checked);
        return n == 0 ? "ADD TO SHOPPING LIST"
                : "ADD " + n + " TO SHOPPING LIST";
    }

    public static boolean canAdd(boolean[] checked) {
        return countChecked(checked) > 0;
    }

    public static int countChecked(boolean[] checked) {
        int n = 0;
        if (checked != null) for (boolean b : checked) if (b) n++;
        return n;
    }

    private static JSONObject call(String base, String token, String action, String[][] params)
            throws Exception {
        return call(base, token, action, params, false);
    }

    private static JSONObject callPost(String base, String token, String action,
                                       String[][] params) throws Exception {
        return call(base, token, action, params, true);
    }

    /** Form body for POST actions (token + action + params, URL-encoded). */
    public static String buildFormBody(String token, String action, String[][] params) {
        StringBuilder b = new StringBuilder();
        b.append("token=").append(enc(token.trim()));
        b.append("&action=").append(enc(action));
        if (params != null)
            for (String[] kv : params)
                b.append('&').append(enc(kv[0])).append('=').append(enc(kv[1]));
        return b.toString();
    }

    private static JSONObject call(String base, String token, String action,
                                   String[][] params, boolean post) throws Exception {
        // POST keeps big recipe JSON out of the URL; GET is the original
        // shopping/dinner route. Either way Apps Script 302-redirects and
        // the redirect is followed with a plain GET for the JSON result.
        String url = post ? base.trim() : buildUrl(base, token, action, params);
        byte[] bodyBytes = post
                ? buildFormBody(token, action, params).getBytes("UTF-8") : null;
        HttpURLConnection c = null;
        try {
            String current = url;
            boolean sendBody = post;
            for (int hop = 0; hop < 6; hop++) {
                c = (HttpURLConnection) new URL(current).openConnection();
                c.setRequestProperty("User-Agent", "RecipeBox/1.6.1 (Android)");
                c.setRequestProperty("Accept", "application/json");
                c.setRequestProperty("Accept-Encoding", "gzip");
                c.setConnectTimeout(12000);
                c.setReadTimeout(30000);
                if (sendBody) {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type",
                            "application/x-www-form-urlencoded; charset=UTF-8");
                    c.setFixedLengthStreamingMode(bodyBytes.length);
                    java.io.OutputStream os = c.getOutputStream();
                    os.write(bodyBytes);
                    os.close();
                    sendBody = false; // redirect hops are GETs
                }
                // Apps Script answers /exec with a 302 to
                // googleusercontent.com; follow it by hand so the hop
                // limit and error handling stay ours.
                c.setInstanceFollowRedirects(false);
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect(); c = null;
                    if (loc == null || loc.isEmpty())
                        throw new FridgeException("The Fridge Sheet redirected without a destination.");
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                String body = "";
                if (in != null) {
                    if ("gzip".equalsIgnoreCase(c.getContentEncoding()))
                        in = new GZIPInputStream(in);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        if (out.size() > 12_000_000) break; // recipesList can be big
                    }
                    in.close();
                    body = new String(out.toByteArray(), "UTF-8");
                }
                Fetcher.log("fridge " + action + " -> HTTP " + code);
                return parseResponse(body, code);
            }
            throw new FridgeException("The Fridge Sheet redirected too many times.");
        } catch (FridgeException e) {
            throw e; // server/plain-language error, safe as-is
        } catch (Exception e) {
            // Network failure: its message may embed the URL (and with it
            // the token), so replace it wholesale.
            Fetcher.log("fridge " + action + " network error: " + e.getClass().getSimpleName());
            throw new FridgeException("Couldn't reach the Fridge Sheet — check the phone's "
                    + "connection and that the URL is the /exec deployment URL.");
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
