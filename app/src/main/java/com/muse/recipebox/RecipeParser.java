package com.muse.recipebox;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Layered recipe extraction: JSON-LD -> microdata -> heuristic -> link-only. Pure Java + org.json. */
public class RecipeParser {

    public static Recipe parse(String html, String url) {
        Recipe r = null;
        try { r = fromJsonLd(html); } catch (Exception ignored) {}
        if (r == null || (r.ingredients.isEmpty() && r.instructions.isEmpty())) {
            try {
                Recipe m = fromMicrodata(html);
                if (m != null && (!m.ingredients.isEmpty() || !m.instructions.isEmpty())) {
                    if (r != null) mergeMissing(m, r);
                    r = m;
                }
            } catch (Exception ignored) {}
        }
        if (r == null || (r.ingredients.isEmpty() && r.instructions.isEmpty())) {
            try {
                Recipe h = fromHeuristic(html);
                if (h != null && (!h.ingredients.isEmpty() || !h.instructions.isEmpty())) {
                    if (r != null) mergeMissing(h, r);
                    r = h;
                }
            } catch (Exception ignored) {}
        }
        if (r == null) r = new Recipe();
        if (r.title.isEmpty()) r.title = clean(firstMatch(html, "(?is)<title[^>]*>(.*?)</title>"));
        if (r.title.isEmpty()) r.title = og(html, "title");
        if (r.description.isEmpty()) r.description = og(html, "description");
        if (r.imageUrl.isEmpty()) r.imageUrl = og(html, "image");
        r.sourceUrl = url;
        r.sourceName = hostOf(url);
        if (r.title.isEmpty()) r.title = r.sourceName.isEmpty() ? "Saved link" : r.sourceName;
        if (r.ingredients.isEmpty() && r.instructions.isEmpty() && r.parseNote.isEmpty())
            r.parseNote = "Couldn't parse this page — link saved. Open the original to view.";
        finish(r);
        return r;
    }

    static void finish(Recipe r) {
        r.title = clean(r.title);
        r.description = clean(r.description);
        r.summary = summarize(r);
        List<String> ing = new ArrayList<String>();
        for (String s : r.ingredients) { s = cleanLine(s); if (!s.isEmpty()) ing.add(s); }
        r.ingredients = ing;
        List<String> ins = new ArrayList<String>();
        for (String s : r.instructions) { s = cleanStep(s); if (!s.isEmpty()) ins.add(s); }
        r.instructions = ins;
    }

    static String summarize(Recipe r) {
        String d = clean(r.description);
        String s = "";
        if (!d.isEmpty()) {
            String[] parts = d.split("(?<=[.!?])\\s+");
            s = parts[0];
            if (parts.length > 1 && s.length() < 110) s += " " + parts[1];
            if (s.length() > 220) s = s.substring(0, 217) + "…";
        }
        String diff = difficulty(r);
        if (!diff.isEmpty()) s = (s.isEmpty() ? "" : s + " ") + "(" + diff + ")";
        return s;
    }

    static String difficulty(Recipe r) {
        int steps = r.instructions.size(), ing = r.ingredients.size();
        if (steps == 0 && ing == 0) return "";
        if (steps <= 5 && ing <= 8) return "Easy";
        if (steps >= 12 || ing >= 16) return "Project";
        return "Moderate";
    }

    // ---------- JSON-LD ----------
    static Recipe fromJsonLd(String html) throws Exception {
        Pattern p = Pattern.compile("(?is)<script[^>]*type\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>");
        Matcher m = p.matcher(html);
        while (m.find()) {
            String body = m.group(1).trim();
            Object parsed;
            try {
                if (body.startsWith("[")) parsed = new JSONArray(body);
                else parsed = new JSONObject(body);
            } catch (Exception e) { continue; }
            JSONObject node = findRecipe(parsed);
            if (node != null) return recipeFromNode(node);
        }
        return null;
    }

    static JSONObject findRecipe(Object o) {
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            Object type = j.opt("@type");
            if (type instanceof String && ((String) type).equalsIgnoreCase("Recipe")) return j;
            if (type instanceof JSONArray) {
                JSONArray t = (JSONArray) type;
                for (int i = 0; i < t.length(); i++)
                    if ("Recipe".equalsIgnoreCase(t.optString(i))) return j;
            }
            JSONArray graph = j.optJSONArray("@graph");
            if (graph != null) { JSONObject f = findRecipe(graph); if (f != null) return f; }
            // search nested objects one level (mainEntity etc.)
            java.util.Iterator<String> keys = j.keys();
            while (keys.hasNext()) {
                Object v = j.opt(keys.next());
                if (v instanceof JSONObject || v instanceof JSONArray) {
                    JSONObject f = findRecipe(v);
                    if (f != null) return f;
                }
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                JSONObject f = findRecipe(a.opt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    static Recipe recipeFromNode(JSONObject j) {
        Recipe r = new Recipe();
        r.title = str(j.opt("name"));
        r.description = str(j.opt("description"));
        r.imageUrl = imageOf(j.opt("image"));
        r.author = authorOf(j.opt("author"));
        r.prepTime = duration(str(j.opt("prepTime")));
        r.cookTime = duration(str(j.opt("cookTime")));
        r.totalTime = duration(str(j.opt("totalTime")));
        r.yieldText = yieldOf(j.opt("recipeYield"));
        r.category = joinStr(j.opt("recipeCategory"));
        r.cuisine = joinStr(j.opt("recipeCuisine"));
        r.keywords = joinStr(j.opt("keywords"));
        r.ingredients = stringList(j.opt("recipeIngredient"));
        if (r.ingredients.isEmpty()) r.ingredients = stringList(j.opt("ingredients"));
        r.instructions = instructionsOf(j.opt("recipeInstructions"));
        JSONObject nut = j.optJSONObject("nutrition");
        if (nut != null) {
            StringBuilder b = new StringBuilder();
            String[] keys = {"calories", "proteinContent", "carbohydrateContent", "fatContent", "fiberContent", "sodiumContent"};
            String[] labels = {"Calories", "Protein", "Carbs", "Fat", "Fiber", "Sodium"};
            for (int i = 0; i < keys.length; i++) {
                String v = str(nut.opt(keys[i]));
                if (!v.isEmpty()) { if (b.length() > 0) b.append(" · "); b.append(labels[i]).append(" ").append(v); }
            }
            r.nutrition = b.toString();
        }
        JSONObject agg = j.optJSONObject("aggregateRating");
        if (agg != null) {
            String v = str(agg.opt("ratingValue"));
            String c = str(agg.opt("ratingCount"));
            if (c.isEmpty()) c = str(agg.opt("reviewCount"));
            if (!v.isEmpty()) r.rating = v + (c.isEmpty() ? "" : " (" + c + ")");
        }
        return r;
    }

    static List<String> instructionsOf(Object o) {
        List<String> out = new ArrayList<String>();
        collectInstructions(o, out);
        return out;
    }

    static void collectInstructions(Object o, List<String> out) {
        if (o == null) return;
        if (o instanceof String) {
            String s = stripTags((String) o);
            for (String part : s.split("\\r?\\n+")) {
                part = cleanStep(part);
                if (!part.isEmpty()) out.add(part);
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) collectInstructions(a.opt(i), out);
        } else if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String type = str(j.opt("@type"));
            if ("HowToSection".equalsIgnoreCase(type)) {
                String name = str(j.opt("name"));
                if (!name.isEmpty()) out.add("— " + name + " —");
                collectInstructions(j.opt("itemListElement"), out);
            } else {
                String text = str(j.opt("text"));
                if (text.isEmpty()) text = str(j.opt("name"));
                if (!text.isEmpty()) out.add(cleanStep(text));
                collectInstructions(j.opt("itemListElement"), out);
            }
        }
    }

    // ---------- Microdata ----------
    static Recipe fromMicrodata(String html) {
        if (!html.contains("itemprop")) return null;
        Recipe r = new Recipe();
        r.title = clean(firstMatch(html, "(?is)itemprop\\s*=\\s*[\"']name[\"'][^>]*>(.*?)<"));
        r.ingredients = allMatches(html, "(?is)itemprop\\s*=\\s*[\"'](?:recipeIngredient|ingredients)[\"'][^>]*>(.*?)<");
        r.instructions = allMatches(html, "(?is)itemprop\\s*=\\s*[\"']recipeInstructions[\"'][^>]*>(.*?)<");
        String img = firstMatch(html, "(?is)itemprop\\s*=\\s*[\"']image[\"'][^>]*(?:src|content)\\s*=\\s*[\"']([^\"']+)[\"']");
        r.imageUrl = img;
        String prep = firstMatch(html, "(?is)itemprop\\s*=\\s*[\"']prepTime[\"'][^>]*content\\s*=\\s*[\"']([^\"']+)[\"']");
        String cook = firstMatch(html, "(?is)itemprop\\s*=\\s*[\"']cookTime[\"'][^>]*content\\s*=\\s*[\"']([^\"']+)[\"']");
        String total = firstMatch(html, "(?is)itemprop\\s*=\\s*[\"']totalTime[\"'][^>]*content\\s*=\\s*[\"']([^\"']+)[\"']");
        r.prepTime = duration(prep); r.cookTime = duration(cook); r.totalTime = duration(total);
        r.yieldText = clean(firstMatch(html, "(?is)itemprop\\s*=\\s*[\"']recipeYield[\"'][^>]*>(.*?)<"));
        if (!r.ingredients.isEmpty() || !r.instructions.isEmpty()) r.parseNote = "";
        return r;
    }

    // ---------- Heuristic ----------
    static Recipe fromHeuristic(String html) {
        Recipe r = new Recipe();
        r.ingredients = listNearHeading(html, "ingredients");
        r.instructions = listNearHeading(html, "(?:instructions|directions|method|steps)");
        if (!r.ingredients.isEmpty() || !r.instructions.isEmpty())
            r.parseNote = "Parsed from page text — double-check quantities against the original.";
        return r;
    }

    static List<String> listNearHeading(String html, String heading) {
        List<String> out = new ArrayList<String>();
        Pattern hp = Pattern.compile("(?is)<h[1-4][^>]*>\\s*(?:<[^>]+>\\s*)*" + heading + "\\b.*?</h[1-4]>");
        Matcher hm = hp.matcher(html);
        if (!hm.find()) return out;
        String rest = html.substring(hm.end(), Math.min(html.length(), hm.end() + 20000));
        Matcher lm = Pattern.compile("(?is)<(?:ul|ol)[^>]*>(.*?)</(?:ul|ol)>").matcher(rest);
        if (!lm.find()) return out;
        Matcher im = Pattern.compile("(?is)<li[^>]*>(.*?)</li>").matcher(lm.group(1));
        while (im.find() && out.size() < 60) {
            String s = cleanLine(im.group(1));
            if (s.length() > 1 && s.length() < 500) out.add(s);
        }
        return out;
    }

    // ---------- helpers ----------
    static void mergeMissing(Recipe into, Recipe from) {
        if (into.title.isEmpty()) into.title = from.title;
        if (into.description.isEmpty()) into.description = from.description;
        if (into.imageUrl.isEmpty()) into.imageUrl = from.imageUrl;
        if (into.author.isEmpty()) into.author = from.author;
        if (into.totalTime.isEmpty()) into.totalTime = from.totalTime;
        if (into.prepTime.isEmpty()) into.prepTime = from.prepTime;
        if (into.cookTime.isEmpty()) into.cookTime = from.cookTime;
        if (into.yieldText.isEmpty()) into.yieldText = from.yieldText;
        if (into.rating.isEmpty()) into.rating = from.rating;
        if (into.nutrition.isEmpty()) into.nutrition = from.nutrition;
    }

    static String str(Object o) {
        if (o == null) return "";
        if (o instanceof String) return ((String) o).trim();
        if (o instanceof Number) {
            double d = ((Number) o).doubleValue();
            if (d == Math.floor(d)) return String.valueOf((long) d);
            return String.valueOf(d);
        }
        return "";
    }

    static String joinStr(Object o) {
        if (o instanceof JSONArray) {
            StringBuilder b = new StringBuilder();
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                String s = str(a.opt(i));
                if (!s.isEmpty()) { if (b.length() > 0) b.append(", "); b.append(s); }
            }
            return b.toString();
        }
        return str(o);
    }

    static List<String> stringList(Object o) {
        List<String> out = new ArrayList<String>();
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                String s = cleanLine(str(a.opt(i)));
                if (!s.isEmpty()) out.add(s);
            }
        } else if (o instanceof String) {
            for (String part : ((String) o).split("\\r?\\n")) {
                String s = cleanLine(part);
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    static String imageOf(Object o) {
        if (o instanceof String) return (String) o;
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                String s = imageOf(a.opt(i));
                if (!s.isEmpty()) return s;
            }
        }
        if (o instanceof JSONObject) {
            String u = str(((JSONObject) o).opt("url"));
            if (!u.isEmpty()) return u;
            return str(((JSONObject) o).opt("contentUrl"));
        }
        return "";
    }

    static String authorOf(Object o) {
        if (o instanceof String) return (String) o;
        if (o instanceof JSONArray && ((JSONArray) o).length() > 0) return authorOf(((JSONArray) o).opt(0));
        if (o instanceof JSONObject) return str(((JSONObject) o).opt("name"));
        return "";
    }

    static String yieldOf(Object o) {
        if (o instanceof JSONArray && ((JSONArray) o).length() > 0) return yieldOf(((JSONArray) o).opt(0));
        String s = str(o);
        if (s.matches("\\d+")) return "Serves " + s;
        return clean(s);
    }

    /** ISO8601 duration PT1H30M -> "1 hr 30 min". Passes through non-ISO. */
    public static String duration(String iso) {
        if (iso == null) return "";
        iso = iso.trim();
        Matcher m = Pattern.compile("(?i)^P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$").matcher(iso);
        if (!m.matches() || !iso.toUpperCase().startsWith("P")) return iso;
        int d = num(m.group(1)), h = num(m.group(2)), min = num(m.group(3));
        // Sites emit PT308M / PT180M; carry minutes into hours.
        h += min / 60; min %= 60; d += h / 24; h %= 24;
        StringBuilder b = new StringBuilder();
        if (d > 0) b.append(d).append(d == 1 ? " day " : " days ");
        if (h > 0) b.append(h).append(" hr ");
        if (min > 0) b.append(min).append(" min");
        String s = b.toString().trim();
        return s.isEmpty() ? iso : s;
    }

    /** 308 -> "5 hr 8 min", 180 -> "3 hr", 45 -> "45 min". */
    public static String formatMinutes(int total) {
        if (total <= 0) return "";
        int h = total / 60, min = total % 60;
        if (h == 0) return min + " min";
        return min == 0 ? h + " hr" : h + " hr " + min + " min";
    }

    /** Normalize a stored/display time string: "308 min" -> "5 hr 8 min",
     *  "1 hr 90 min" -> "2 hr 30 min". Non-matching text passes through. */
    public static String normalizeTimeText(String s) {
        if (s == null) return "";
        s = s.trim();
        Matcher m = Pattern.compile("^(?:(\\d+)\\s*(?:hr|hrs|hour|hours))?\\s*(?:(\\d+)\\s*(?:min|mins|minute|minutes))?$").matcher(s);
        if (!m.matches() || (m.group(1) == null && m.group(2) == null)) return s;
        return formatMinutes(num(m.group(1)) * 60 + num(m.group(2)));
    }

    static int num(String s) { try { return s == null ? 0 : Integer.parseInt(s); } catch (Exception e) { return 0; } }

    static String og(String html, String prop) {
        String v = firstMatch(html, "(?is)<meta[^>]*property\\s*=\\s*[\"']og:" + prop + "[\"'][^>]*content\\s*=\\s*[\"']([^\"']*)[\"']");
        if (v.isEmpty()) v = firstMatch(html, "(?is)<meta[^>]*content\\s*=\\s*[\"']([^\"']*)[\"'][^>]*property\\s*=\\s*[\"']og:" + prop + "[\"']");
        return clean(v);
    }

    static String firstMatch(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? m.group(1).trim() : "";
    }

    static List<String> allMatches(String s, String regex) {
        List<String> out = new ArrayList<String>();
        Matcher m = Pattern.compile(regex).matcher(s);
        while (m.find() && out.size() < 80) {
            String v = cleanLine(m.group(1));
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    public static String stripTags(String s) {
        if (s == null) return "";
        return s.replaceAll("(?is)<br\\s*/?>", "\n").replaceAll("(?is)<[^>]+>", " ");
    }

    public static String clean(String s) {
        if (s == null) return "";
        s = decodeEntities(stripTags(s));
        return s.replaceAll("\\s+", " ").trim();
    }

    // Leading list decoration scraped from pages/captions: checkbox glyphs
    // (Love and Lemons et al. render "☐ ⅓ cup..." in the ingredient text
    // itself), bullets, dashes, asterisks. The UI draws its own checkbox /
    // step number, so any of these left in the text double up on screen.
    // Whole symbol blocks, not single chars: the surviving Love and Lemons
    // glyph (Dec 20 screenshot) was a variant outside the old explicit set
    // (\u25A2/\u2751/icon-font private-use are the usual suspects).
    private static final Pattern LEADING_GLYPHS = Pattern.compile(
        "^[\\s\\u00A0\\u200B-\\u200F\\uFEFF\\uFE0F"
        + "\\u2010-\\u2015\\u2022\\u00B7\\u00BB\\u203A"
        + "\\u2190-\\u2BFF"          // arrows, math ops, misc symbols, dingbats, geometric shapes
        + "\\uE000-\\uF8FF"          // private use (icon fonts: FontAwesome square-o etc.)
        + "\\-\\*\\+>\\|~]+");

    /** Clean one ingredient line: strip leading checkbox/bullet glyphs and
     *  normalize punctuation spacing ("1 garlic clove , minced"). */
    public static String cleanLine(String s) {
        s = clean(s);
        // Double-encoded entities ("&amp;#9744;" -> "&#9744;") survive one
        // decode pass; loop until stable, then glyph-strip below removes them.
        for (int i = 0; i < 3 && s.contains("&#"); i++) s = decodeEntities(s).trim();
        if (s.isEmpty()) return s;
        // Preserve HowToSection headers ("— Bake —") added by the parser.
        if (s.startsWith("—") && s.endsWith("—") && s.length() > 2)
            return normalizePunctuation(s);
        String prev;
        do { prev = s; s = LEADING_GLYPHS.matcher(s).replaceFirst("").trim(); }
        while (!s.equals(prev) && !s.isEmpty());
        return normalizePunctuation(s);
    }

    /** Clean one instruction step: cleanLine plus a leading "1." / "Step 2:"
     *  number, since the UI numbers steps itself. Section headers pass through. */
    public static String cleanStep(String s) {
        s = cleanLine(s);
        if (s.startsWith("—")) return s;
        return s.replaceFirst("(?i)^(?:step\\s*)?\\d{1,2}[.)\\-:]\\s+", "").trim();
    }

    static String normalizePunctuation(String s) {
        s = s.replaceAll("\\s+([,.;:!?%)\\]])", "$1");   // "clove , minced" -> "clove, minced"
        s = s.replaceAll("([(\\[])\\s+", "$1");          // "( minced )" -> "(minced)"
        s = s.replaceAll(",(?=[A-Za-z])", ", ");          // "clove,minced" -> "clove, minced" (keeps 1,000)
        return s.trim();
    }

    public static String decodeEntities(String s) {
        if (s == null) return "";
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
             .replace("&nbsp;", " ").replace("&frac12;", "½").replace("&frac14;", "¼")
             .replace("&frac34;", "¾").replace("&deg;", "°").replace("&rsquo;", "’")
             .replace("&lsquo;", "‘").replace("&ldquo;", "“").replace("&rdquo;", "”")
             .replace("&hellip;", "…").replace("&mdash;", "—").replace("&ndash;", "–");
        Matcher m = Pattern.compile("&#(\\d+);").matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            int code = num(m.group(1));
            m.appendReplacement(b, Matcher.quoteReplacement(code > 0 && code < 0x10000 ? String.valueOf((char) code) : ""));
        }
        m.appendTail(b);
        m = Pattern.compile("&#x([0-9a-fA-F]+);").matcher(b.toString());
        StringBuffer b2 = new StringBuffer();
        while (m.find()) {
            int code = 0;
            try { code = Integer.parseInt(m.group(1), 16); } catch (Exception ignored) {}
            m.appendReplacement(b2, Matcher.quoteReplacement(code > 0 && code < 0x10000 ? String.valueOf((char) code) : ""));
        }
        m.appendTail(b2);
        return b2.toString();
    }

    public static String hostOf(String url) {
        try {
            String h = new java.net.URL(url).getHost();
            return h.startsWith("www.") ? h.substring(4) : h;
        } catch (Exception e) { return ""; }
    }

    /**
     * Best human title from a share: EXTRA_SUBJECT first, else first
     * meaningful line of shared text with the URL removed. "" if none —
     * so link-only cards aren't just the domain name when Chrome shared
     * the page title along with the link.
     */
    public static String sharedTitle(String subject, String sharedText, String url) {
        String t = clean(subject);
        if (isMeaningfulTitle(t, url)) return trimTitle(t);
        if (sharedText != null) {
            String noUrl = sharedText.replace(url == null ? "" : url, " ")
                    .replaceAll("https?://\\S+", " ");
            for (String line : noUrl.split("\\n")) {
                t = clean(line);
                if (isMeaningfulTitle(t, url)) return trimTitle(t);
            }
        }
        return "";
    }

    static boolean isMeaningfulTitle(String t, String url) {
        if (t == null || t.length() < 4) return false;
        String low = t.toLowerCase();
        if (low.startsWith("check out") || low.startsWith("http")) return false;
        String host = hostOf(url == null ? "" : url).toLowerCase();
        return !low.equals(host) && !low.equals("www." + host);
    }

    static String trimTitle(String t) {
        return t.length() > 120 ? t.substring(0, 117).trim() + "…" : t;
    }

    public static String extractUrl(String text) {
        if (text == null) return "";
        Matcher m = Pattern.compile("https?://[^\\s<>\"']+").matcher(text);
        if (m.find()) {
            String u = m.group();
            while (u.length() > 0 && ").,;!?".contains(u.substring(u.length() - 1))) u = u.substring(0, u.length() - 1);
            return u;
        }
        return "";
    }
}
