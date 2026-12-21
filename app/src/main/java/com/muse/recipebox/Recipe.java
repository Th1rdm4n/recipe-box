package com.muse.recipebox;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class Recipe {
    public String id = "";
    public String title = "";
    public String description = "";
    public String summary = "";
    public String imageUrl = "";
    public String author = "";
    public String sourceUrl = "";
    public String sourceName = "";
    public String prepTime = "";
    public String cookTime = "";
    public String totalTime = "";
    public String yieldText = "";
    public String category = "";
    public String cuisine = "";
    public String keywords = "";
    public String nutrition = "";
    public String rating = "";
    public String parseNote = "";
    public String platform = ""; // TikTok/YouTube/Instagram/Facebook or ""
    public String notes = "";
    public boolean favorite = false;
    // Shared sync (v1.5.0): owner = who first added/synced the card (only
    // they may delete it; anyone may edit, favorites/notes/cooked shared).
    // updatedAt = epoch ms of last change, last-write-wins across devices.
    // deleted = tombstone (kept in the store, hidden in the UI, synced so
    // the card can't resurrect). dirty = local change not yet pushed.
    public String owner = "";
    public long updatedAt = 0;
    public boolean deleted = false;
    public boolean dirty = false;
    public long savedDate = 0;
    public int cookedCount = 0;
    public long lastCooked = 0;
    public List<String> ingredients = new ArrayList<String>();
    public List<String> instructions = new ArrayList<String>();
    public List<String> tags = new ArrayList<String>();
    // Categories (v1.6.0): multi-select from Categories.IDS. Rides in the
    // card JSON, so it syncs and backs up with everything else; old
    // cards/backups without the fields read empty + auto-suggest.
    // categoriesManual = user picked them (even "none"); auto-suggest
    // then never touches this card again.
    public List<String> categories = new ArrayList<String>();
    public boolean categoriesManual = false;

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id); o.put("title", title); o.put("description", description);
            o.put("summary", summary); o.put("imageUrl", imageUrl); o.put("author", author);
            o.put("sourceUrl", sourceUrl); o.put("sourceName", sourceName);
            o.put("prepTime", prepTime); o.put("cookTime", cookTime); o.put("totalTime", totalTime);
            o.put("yieldText", yieldText); o.put("category", category); o.put("cuisine", cuisine);
            o.put("keywords", keywords); o.put("nutrition", nutrition); o.put("rating", rating);
            o.put("parseNote", parseNote); o.put("platform", platform); o.put("notes", notes); o.put("favorite", favorite);
            o.put("owner", owner); o.put("updatedAt", updatedAt);
            o.put("deleted", deleted); o.put("dirty", dirty);
            o.put("savedDate", savedDate); o.put("cookedCount", cookedCount); o.put("lastCooked", lastCooked);
            o.put("ingredients", new JSONArray(ingredients));
            o.put("instructions", new JSONArray(instructions));
            o.put("tags", new JSONArray(tags));
            o.put("categories", new JSONArray(Categories.normalize(categories)));
            o.put("categoriesManual", categoriesManual);
        } catch (Exception ignored) {}
        return o;
    }

    public static Recipe fromJson(JSONObject o) {
        Recipe r = new Recipe();
        r.id = o.optString("id"); r.title = o.optString("title");
        r.description = o.optString("description"); r.summary = o.optString("summary");
        r.imageUrl = o.optString("imageUrl"); r.author = o.optString("author");
        r.sourceUrl = o.optString("sourceUrl"); r.sourceName = o.optString("sourceName");
        r.prepTime = o.optString("prepTime"); r.cookTime = o.optString("cookTime");
        r.totalTime = o.optString("totalTime"); r.yieldText = o.optString("yieldText");
        r.category = o.optString("category"); r.cuisine = o.optString("cuisine");
        r.keywords = o.optString("keywords"); r.nutrition = o.optString("nutrition");
        r.rating = o.optString("rating"); r.parseNote = o.optString("parseNote"); r.platform = o.optString("platform");
        r.notes = o.optString("notes"); r.favorite = o.optBoolean("favorite");
        r.owner = o.optString("owner"); r.updatedAt = o.optLong("updatedAt");
        r.deleted = o.optBoolean("deleted"); r.dirty = o.optBoolean("dirty");
        r.savedDate = o.optLong("savedDate"); r.cookedCount = o.optInt("cookedCount");
        r.lastCooked = o.optLong("lastCooked");
        r.ingredients = toList(o.optJSONArray("ingredients"), false);
        r.instructions = toList(o.optJSONArray("instructions"), true);
        r.tags = toList(o.optJSONArray("tags"));
        // Unknown ids dropped, canonical order; missing field (old
        // backup / pre-v1.6 card) -> empty, auto-suggested on load.
        List<String> rawCats = new ArrayList<String>();
        JSONArray ca = o.optJSONArray("categories");
        if (ca != null) for (int i = 0; i < ca.length(); i++)
            rawCats.add(ca.optString(i, ""));
        r.categories = Categories.normalize(rawCats);
        r.categoriesManual = o.optBoolean("categoriesManual");
        return r;
    }

    static List<String> toList(JSONArray a) { return toList(a, false); }

    static List<String> toList(JSONArray a, boolean steps) {
        List<String> l = new ArrayList<String>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            // Clean on load so cards saved before a parser fix (e.g. scraped
            // "☐" checkbox glyphs) render correctly without re-sharing.
            String s = steps ? RecipeParser.cleanStep(a.optString(i, ""))
                             : RecipeParser.cleanLine(a.optString(i, ""));
            if (!s.isEmpty()) l.add(s);
        }
        return l;
    }

    /** Card JSON for the shared Sheet: everything except the local-only
     *  dirty flag. Owner/updatedAt/deleted ride inside the JSON as well as
     *  in their own Sheet columns, so a card is self-describing. */
    public JSONObject syncJson() {
        JSONObject o = toJson();
        o.remove("dirty");
        return o;
    }

    public String syncJsonText() { return syncJson().toString(); }

    /** Deep copy via JSON round-trip (lists included). */
    public Recipe copy() { return fromJson(toJson()); }

    public boolean isVisible() { return !deleted; }

    public String formattedText() {
        StringBuilder b = new StringBuilder();
        b.append(title).append("\n");
        if (!summary.isEmpty()) b.append(summary).append("\n");
        String meta = metaLine();
        if (!meta.isEmpty()) b.append(meta).append("\n");
        if (categories != null && !categories.isEmpty()) {
            b.append("Categories: ");
            for (int i = 0; i < categories.size(); i++) {
                if (i > 0) b.append(", ");
                b.append(categories.get(i));
            }
            b.append("\n");
        }
        b.append("\nINGREDIENTS\n");
        for (String i : ingredients) b.append("• ").append(i).append("\n");
        b.append("\nINSTRUCTIONS\n");
        for (int i = 0; i < instructions.size(); i++)
            b.append(i + 1).append(". ").append(instructions.get(i)).append("\n");
        if (!notes.isEmpty()) b.append("\nNOTES\n").append(notes).append("\n");
        if (!sourceUrl.isEmpty()) b.append("\n").append(platform.isEmpty() ? "Source: " : "Watch on " + platform + ": ").append(sourceUrl).append("\n");
        return b.toString();
    }

    public String metaLine() {
        StringBuilder b = new StringBuilder();
        if (!totalTime.isEmpty()) b.append("Total ").append(RecipeParser.normalizeTimeText(totalTime));
        else {
            if (!prepTime.isEmpty()) b.append("Prep ").append(RecipeParser.normalizeTimeText(prepTime));
            if (!cookTime.isEmpty()) { if (b.length() > 0) b.append(" · "); b.append("Cook ").append(RecipeParser.normalizeTimeText(cookTime)); }
        }
        if (!yieldText.isEmpty()) { if (b.length() > 0) b.append(" · "); b.append(yieldText); }
        if (!rating.isEmpty()) { if (b.length() > 0) b.append(" · "); b.append("★ ").append(rating); }
        return b.toString();
    }
}
