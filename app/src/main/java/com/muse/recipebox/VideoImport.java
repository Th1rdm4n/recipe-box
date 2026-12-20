package com.muse.recipebox;

import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Video/social link import: TikTok, YouTube, Instagram, Facebook.
 * Metadata from public oEmbed (TikTok/YouTube) or og: tags (Instagram/Facebook),
 * recipe structure mined heuristically from caption/description/shared text.
 * No transcription — we cannot hear the audio; caption text only.
 */
public class VideoImport {

    public static String detectPlatform(String url) {
        String h = RecipeParser.hostOf(url == null ? "" : url).toLowerCase();
        if (h.contains("tiktok.com")) return "TikTok";
        if (h.contains("youtube.com") || h.equals("youtu.be") || h.contains("youtube-nocookie.com")) return "YouTube";
        if (h.contains("instagram.com")) return "Instagram";
        if (h.contains("facebook.com") || h.equals("fb.watch") || h.contains("fb.com")) return "Facebook";
        return "";
    }

    public static String oembedUrl(String platform, String url) {
        try {
            String enc = java.net.URLEncoder.encode(url, "UTF-8");
            if (platform.equals("TikTok")) return "https://www.tiktok.com/oembed?url=" + enc;
            if (platform.equals("YouTube")) return "https://www.youtube.com/oembed?url=" + enc + "&format=json";
        } catch (Exception ignored) {}
        return "";
    }

    /**
     * Build a recipe card from whatever metadata we got. Any of oembedJson /
     * ogHtml / sharedText may be empty. Never returns null; worst case is a
     * video card with title + thumbnail + PLAY link.
     */
    public static Recipe build(String url, String platform, String oembedJson,
                               String ogHtml, String sharedText) {
        Recipe r = new Recipe();
        r.platform = platform;
        r.sourceUrl = url;
        r.sourceName = platform;

        String oTitle = "", oAuthor = "", oThumb = "";
        if (oembedJson != null && oembedJson.trim().startsWith("{")) {
            try {
                JSONObject o = new JSONObject(oembedJson);
                oTitle = o.optString("title").trim();
                oAuthor = o.optString("author_name").trim();
                oThumb = o.optString("thumbnail_url").trim();
            } catch (Exception ignored) {}
        }
        String ogTitle = "", ogDesc = "", ogImage = "";
        if (ogHtml != null && !ogHtml.isEmpty()) {
            ogTitle = RecipeParser.og(ogHtml, "title");
            ogDesc = RecipeParser.og(ogHtml, "description");
            ogImage = RecipeParser.og(ogHtml, "image");
        }

        r.author = oAuthor;
        r.imageUrl = !oThumb.isEmpty() ? oThumb : ogImage;

        // Caption candidates, longest/most useful first for mining.
        String shared = stripUrl(sharedText, url);
        List<String> captions = new ArrayList<String>();
        addUnique(captions, shared);
        addUnique(captions, oTitle);
        if (!ogDesc.matches("(?is)^[\\d,]+ likes.*")) addUnique(captions, ogDesc);
        addUnique(captions, captionFromOgTitle(ogTitle, platform));
        if (r.author.isEmpty()) r.author = authorFromOgTitle(ogTitle, platform);

        StringBuilder mine = new StringBuilder();
        String longest = "";
        for (String c : captions) {
            if (mine.length() > 0) mine.append("\n");
            mine.append(c);
            if (c.length() > longest.length()) longest = c;
        }
        extractCaption(mine.toString(), r);

        // Title: prefer a clean short caption line over platform boilerplate.
        r.title = titleFrom(longest);
        if (r.title.isEmpty()) r.title = titleFrom(oTitle);
        if (r.title.isEmpty()) r.title = cleanOgTitle(ogTitle, platform);
        if (r.title.isEmpty()) r.title = platform + " video recipe";

        r.description = stripHashtags(longest);
        if (r.description.length() > 600) r.description = r.description.substring(0, 597) + "…";

        boolean extracted = !r.ingredients.isEmpty() || !r.instructions.isEmpty();
        if (extracted) {
            r.parseNote = "Extracted from the " + platform + " caption — double-check quantities against the video. Tap PLAY VIDEO to watch.";
        } else {
            r.parseNote = "Video saved — no recipe text in the caption (we can't hear the audio). Tap PLAY VIDEO to watch, or Edit to add ingredients/steps yourself.";
            if (r.description.isEmpty())
                r.description = platform + " video recipe" + (r.author.isEmpty() ? "" : " by " + r.author) + ".";
        }
        RecipeParser.finish(r);
        // finish() recomputes summary from description; for video cards make
        // sure the summary still says what this is.
        if (!extracted && r.summary.isEmpty())
            r.summary = platform + " video — tap to watch.";
        return r;
    }

    static void addUnique(List<String> l, String s) {
        if (s == null) return;
        s = s.trim();
        if (s.length() < 3) return;
        for (String e : l) if (e.contains(s) || s.contains(e)) {
            if (s.length() > e.length()) { l.remove(e); l.add(s); }
            return;
        }
        l.add(s);
    }

    static String stripUrl(String text, String url) {
        if (text == null) return "";
        String t = text.replace(url, " ");
        t = t.replaceAll("https?://\\S+", " ");
        return t.trim();
    }

    // Instagram og:title looks like:  Name on Instagram: "caption..."
    // Facebook og:title is usually just the post title / page name.
    static String captionFromOgTitle(String ogTitle, String platform) {
        if (ogTitle == null) return "";
        Matcher m = Pattern.compile("(?is)on Instagram:\\s*\"?(.*?)\"?$").matcher(ogTitle.trim());
        if (m.find()) return m.group(1).trim();
        return "";
    }

    static String authorFromOgTitle(String ogTitle, String platform) {
        if (ogTitle == null) return "";
        Matcher m = Pattern.compile("(?is)^(.+?) on Instagram:").matcher(ogTitle.trim());
        if (m.find()) return m.group(1).trim();
        return "";
    }

    static String cleanOgTitle(String ogTitle, String platform) {
        if (ogTitle == null) return "";
        String t = ogTitle.trim();
        if (t.equalsIgnoreCase(platform) || t.equalsIgnoreCase("Instagram")
                || t.toLowerCase().startsWith("log in") || t.toLowerCase().startsWith("watch"))
            return "";
        return titleFrom(t);
    }

    static String titleFrom(String caption) {
        if (caption == null) return "";
        for (String line : caption.split("\\n")) {
            String t = stripHashtags(line).trim();
            t = t.replaceAll("^[\\p{So}\\p{Sk}•\\-*\\s]+", "").trim();
            if (t.length() < 4) continue;
            int cut = t.length();
            for (String sep : new String[]{" | ", " - full recipe", " #", " 👇", " ⬇"}) {
                int i = t.toLowerCase().indexOf(sep.toLowerCase());
                if (i > 8 && i < cut) cut = i;
            }
            t = t.substring(0, cut).trim();
            if (t.length() > 72) t = t.substring(0, 69).trim() + "…";
            // Skip boilerplate share lines
            String low = t.toLowerCase();
            if (low.startsWith("check out") || low.startsWith("watch") || low.contains("on tiktok"))
                continue;
            return t;
        }
        return "";
    }

    static String stripHashtags(String s) {
        if (s == null) return "";
        return s.replaceAll("#[A-Za-z0-9_]+", "").replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n").trim();
    }

    // ---------- caption mining ----------
    static final String UNIT =
        "(?:cups?|tbsp|tablespoons?|tsp|teaspoons?|oz|ounces?|lbs?|pounds?|g|grams?|kg|ml|l|liters?|"
        + "cloves?|cans?|packages?|pkgs?|sticks?|slices?|pieces?|pinch(?:es)?|dash(?:es)?|bunch(?:es)?|"
        + "heads?|stalks?|sprigs?|scoops?|drops?|fillets?|breasts?|thighs?|eggs?|yolks?)";
    static final String QTY =
        "(?:\\d+\\s+\\d+/\\d+|\\d+/\\d+|\\d+(?:\\.\\d+)?(?:\\s*[-–]\\s*\\d+(?:\\.\\d+)?)?|[¼½¾⅓⅔⅛])";
    static final Pattern ING_LINE = Pattern.compile(
        "(?i)^" + QTY + "\\s*(?:x\\s*)?(?:" + UNIT + "\\b)?(?:\\s+(?:of\\s+)?.{1,60})?$");
    static final Pattern NOT_ING = Pattern.compile(
        "(?i)^\\d+\\s*(?:°|degrees?|minutes?|mins?|hours?|hrs?|seconds?|servings?|people)\\b");
    static final Pattern ING_HEADING = Pattern.compile(
        "(?i)^(ingredients?|what you(?:'ll)? need|shopping list|you(?:'ll)? need)\\b[:\\-–—]*\\s*(.*)$");
    static final Pattern STEP_HEADING = Pattern.compile(
        "(?i)^(instructions?|directions?|method|steps?|how to(?: make)?|preparation|recipe)\\b[:\\-–—]*\\s*(.*)$");
    static final String VERBS =
        "preheat|heat|mix|stir|whisk|add|pour|bake|cook|fry|sauté|saute|boil|simmer|chop|dice|slice|"
        + "season|marinate|grill|roast|blend|fold|knead|roll|spread|sprinkle|drizzle|cover|chill|"
        + "refrigerate|freeze|melt|brown|sear|toss|combine|place|put|remove|let|serve|garnish|"
        + "air fry|microwave|steam|drain|rinse|peel|grate|beat|cream|sift|grease|line|set|turn|flip|"
        + "reduce|bring|squeeze|rest|cool|slice|top with|finish";
    static final Pattern VERB_START = Pattern.compile("(?i)^(?:" + VERBS + ")\\b");

    /** Mine ingredients/instructions/times/yield from caption text into r. */
    public static void extractCaption(String text, Recipe r) {
        if (text == null || text.trim().isEmpty()) return;
        String t = RecipeParser.decodeEntities(text).replace("\\n", "\n").replace("\r", "");
        String section = "";
        for (String raw : t.split("\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            line = RecipeParser.cleanLine(line.replaceAll("^[\\p{So}]+\\s*", ""));
            if (line.isEmpty() || line.startsWith("#")) continue;

            Matcher ih = ING_HEADING.matcher(line);
            Matcher sh = STEP_HEADING.matcher(line);
            if (ih.matches()) {
                section = "ing";
                String rest = ih.group(2).trim();
                if (!rest.isEmpty()) addIngredientChunks(rest, r);
                continue;
            }
            if (sh.matches() && line.length() < 40) {
                section = "step";
                String rest = sh.group(2).trim();
                if (rest.length() > 12) addStep(rest, r);
                continue;
            }

            // Numbered step: "1. Preheat..." / "Step 2: ..."
            Matcher num = Pattern.compile("(?i)^(?:step\\s*)?\\d{1,2}[.)\\-:]\\s+(.{8,})$").matcher(line);
            if (num.matches() && !ING_LINE.matcher(line).matches()) {
                addStep(num.group(1), r);
                section = "step";
                continue;
            }

            if (section.equals("ing")) {
                if (line.length() <= 90 && !VERB_START.matcher(line).find()) {
                    addIngredientChunks(line, r);
                    continue;
                }
                section = "";
            }
            if (ING_LINE.matcher(line).matches() && !NOT_ING.matcher(line).find() && line.length() <= 90) {
                addIngredientChunks(line, r);
                continue;
            }
            if (section.equals("step") && line.length() >= 12) {
                addStep(line, r);
                continue;
            }
            if (line.length() >= 25 && VERB_START.matcher(line).find()
                    && !line.toLowerCase().contains("follow") && !line.toLowerCase().contains("link in bio")) {
                addStep(line, r);
            }
        }
        // Times / yield / temp mentions
        String low = t.toLowerCase();
        r.prepTime = timeNear(low, "prep");
        r.cookTime = timeNear(low, "(?:cook|bake|air fry)");
        r.totalTime = timeNear(low, "total");
        if (r.totalTime.isEmpty()) {
            Matcher m = Pattern.compile("(\\d+)\\s*(?:min|minutes?)\\s+(?:total|recipe|meal|dinner)").matcher(low);
            if (!m.find()) m = Pattern.compile("(\\d+)[- ](minute|min)\\b").matcher(low);
            if (m.find()) r.totalTime = m.group(1) + " min";
        }
        Matcher y = Pattern.compile("(?i)\\b(?:serves|makes|yield:?|servings:?)\\s*(\\d+)").matcher(t);
        if (y.find()) r.yieldText = "Serves " + y.group(1);
    }

    static String timeNear(String low, String label) {
        Matcher m = Pattern.compile(label + "(?:\\s*time)?[^0-9]{0,12}(\\d+)\\s*(hours?|hrs?|h|min|minutes?)").matcher(low);
        if (m.find()) return m.group(1) + (m.group(2).startsWith("h") ? " hr" : " min");
        m = Pattern.compile("(\\d+)\\s*(hours?|hrs?|min|minutes?)\\s+" + label).matcher(low);
        if (m.find()) return m.group(1) + (m.group(2).startsWith("h") ? " hr" : " min");
        return "";
    }

    static void addIngredientChunks(String line, Recipe r) {
        // Inline comma list: "2 cups flour, 1 tsp salt, 3 eggs"
        if (line.contains(",")) {
            String[] parts = line.split(",");
            int qtyParts = 0;
            for (String p : parts) if (ING_LINE.matcher(p.trim()).matches()) qtyParts++;
            if (parts.length >= 3 && qtyParts >= 2) {
                for (String p : parts) {
                    p = p.trim().replaceAll("^and\\s+", "");
                    if (p.length() > 1 && p.length() <= 80) addUniqueIng(r, p);
                }
                return;
            }
        }
        if (line.length() > 1) addUniqueIng(r, line);
    }

    static void addUniqueIng(Recipe r, String s) {
        s = RecipeParser.cleanLine(stripHashtags(s));
        if (s.isEmpty() || r.ingredients.size() >= 60) return;
        for (String e : r.ingredients) if (e.equalsIgnoreCase(s)) return;
        r.ingredients.add(s);
    }

    static void addStep(String s, Recipe r) {
        s = RecipeParser.cleanStep(stripHashtags(s));
        if (s.length() < 8 || r.instructions.size() >= 40) return;
        String low = s.toLowerCase();
        if (low.contains("follow for") || low.contains("link in bio") || low.contains("full recipe on")
                || low.matches("^(serves|makes|yield|servings)\\b.*")) return;
        for (String e : r.instructions) if (e.equalsIgnoreCase(s)) return;
        r.instructions.add(s);
    }
}
