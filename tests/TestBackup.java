import com.muse.recipebox.*;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Desktop tests for Backup envelope/validation/merge (v1.4.3). No Android, no network. */
public class TestBackup {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " — " + detail);
        if (ok) pass++; else fail++;
    }
    static boolean throwsWith(String needle, RunnableEx r) {
        try { r.run(); return false; }
        catch (Exception e) { return e.getMessage() != null && e.getMessage().contains(needle); }
    }
    interface RunnableEx { void run() throws Exception; }

    static Recipe card(String id, String title, String url) {
        Recipe r = new Recipe();
        r.id = id; r.title = title; r.sourceUrl = url;
        return r;
    }

    public static void main(String[] args) throws Exception {
        // --- fixture cards with every user-data field set ---
        Recipe a = card("id-a", "Chimichurri", "https://example.com/chimi");
        a.description = "Green sauce"; a.summary = "Herby.";
        a.imageUrl = "https://example.com/i.jpg"; a.author = "Cook";
        a.sourceName = "example.com"; a.prepTime = "10 min"; a.cookTime = "0 min";
        a.totalTime = "10 min"; a.yieldText = "1 cup"; a.category = "Sauce";
        a.cuisine = "Argentine"; a.keywords = "herb"; a.nutrition = "90 kcal";
        a.rating = "4.8"; a.parseNote = "double-check"; a.platform = "";
        a.notes = "extra garlic next time"; a.favorite = true;
        a.savedDate = 1734000000000L; a.cookedCount = 3; a.lastCooked = 1734500000000L;
        a.ingredients = new ArrayList<String>(Arrays.asList("1 cup parsley", "3 garlic cloves"));
        a.instructions = new ArrayList<String>(Arrays.asList("Chop.", "Stir."));
        a.tags = new ArrayList<String>(Arrays.asList("sauce", "grill"));
        Recipe b = card("id-b", "Roast Beef", "https://example.com/roast");
        b.platform = "YouTube"; b.notes = "rare"; b.cookedCount = 1;

        JSONObject settings = new JSONObject();
        settings.put("sort", "A-Z");
        settings.put("fridge_url", "https://script.google.com/macros/s/SECRET/exec");
        settings.put("fridge_token", "hunter2secret");
        settings.put("api_token", "also-secret");

        // --- envelope shape + secret exclusion ---
        String json = Backup.buildJson(Arrays.asList(a, b), settings, 1734600000000L, "1.4.3");
        JSONObject env = new JSONObject(json);
        check("envelope app", "recipe-box".equals(env.optString("app")), env.optString("app"));
        check("envelope version", env.optInt("version") == 1, "" + env.optInt("version"));
        check("envelope exportedAt", env.optLong("exportedAt") == 1734600000000L, "");
        check("envelope recipes count",
                env.getJSONObject("data").getJSONArray("recipes").length() == 2, "");
        check("secret fridge url absent", !json.contains("SECRET"), "");
        check("secret fridge token absent", !json.contains("hunter2secret"), "");
        check("secret token-ish key absent", !json.contains("also-secret"), "");
        check("non-secret setting kept",
                "A-Z".equals(env.getJSONObject("data").getJSONObject("settings").optString("sort")), "");
        check("suggested name", Backup.suggestedFileName(1734600000000L)
                .matches("recipe-box-backup-\\d{8}\\.json"), Backup.suggestedFileName(1734600000000L));

        // --- round-trip: every field survives ---
        Backup.Parsed p = Backup.parse(json);
        check("roundtrip count", p.recipes.size() == 2, "" + p.recipes.size());
        Recipe ra = p.recipes.get(0);
        check("roundtrip title/notes/favorite",
                ra.title.equals("Chimichurri") && ra.notes.equals("extra garlic next time") && ra.favorite, "");
        check("roundtrip cooked", ra.cookedCount == 3 && ra.lastCooked == 1734500000000L
                && ra.savedDate == 1734000000000L, "");
        check("roundtrip ingredients/instructions/tags",
                ra.ingredients.size() == 2 && ra.instructions.size() == 2
                && ra.tags.equals(Arrays.asList("sauce", "grill")), ra.tags.toString());
        check("roundtrip meta", ra.rating.equals("4.8") && ra.yieldText.equals("1 cup")
                && ra.cuisine.equals("Argentine") && ra.parseNote.equals("double-check"), "");
        check("roundtrip platform", p.recipes.get(1).platform.equals("YouTube"), "");
        check("roundtrip settings sort", "A-Z".equals(p.settings.optString("sort")), "");
        check("roundtrip exportedAt", p.exportedAt == 1734600000000L, "");

        // empty cookbook still backs up + restores
        Backup.Parsed empty = Backup.parse(Backup.buildJson(
                new ArrayList<Recipe>(), null, 1L, "1.4.3"));
        check("empty backup roundtrip", empty.recipes.isEmpty(), "");

        // hand-edited backup smuggling fridge keys: stripped on import too
        String smuggled = "{\"app\":\"recipe-box\",\"version\":1,\"exportedAt\":5,"
                + "\"data\":{\"recipes\":[],\"settings\":{\"sort\":\"Recent\","
                + "\"fridge_url\":\"https://x/exec\",\"fridge_token\":\"nope\"}}}";
        Backup.Parsed sp = Backup.parse(smuggled);
        check("import strips fridge keys", !sp.settings.has("fridge_url")
                && !sp.settings.has("fridge_token") && "Recent".equals(sp.settings.optString("sort")), "");

        // --- rejection cases ---
        check("wrong app rejected", throwsWith("not Recipe Box", () -> Backup.parse(
                "{\"app\":\"fridge-hub\",\"version\":1,\"data\":{\"recipes\":[]}}")), "");
        check("missing app rejected", throwsWith("not Recipe Box", () -> Backup.parse(
                "{\"version\":1,\"data\":{\"recipes\":[]}}")), "");
        check("corrupt rejected", throwsWith("isn't readable JSON", () -> Backup.parse(
                "{\"app\":\"recipe-box\",\"version\":1,\"data\":{\"recipes\":[")), "");
        check("plain text rejected", throwsWith("isn't readable JSON",
                () -> Backup.parse("hello world")), "");
        check("empty rejected", throwsWith("empty", () -> Backup.parse("  ")), "");
        check("newer version rejected", throwsWith("newer Recipe Box", () -> Backup.parse(
                "{\"app\":\"recipe-box\",\"version\":99,\"data\":{\"recipes\":[]}}")), "");
        check("missing data rejected", throwsWith("no data section", () -> Backup.parse(
                "{\"app\":\"recipe-box\",\"version\":1}")), "");
        check("missing recipes rejected", throwsWith("no recipe list", () -> Backup.parse(
                "{\"app\":\"recipe-box\",\"version\":1,\"data\":{}}")), "");
        check("damaged recipe rejected", throwsWith("damaged", () -> Backup.parse(
                "{\"app\":\"recipe-box\",\"version\":1,\"data\":{\"recipes\":[42]}}")), "");

        // --- merge dedupe: by id, else url+title; existing kept ---
        Recipe existingA = card("id-a", "Chimichurri", "https://example.com/chimi");
        existingA.notes = "phone notes win";
        Recipe existingC = card("id-c", "Pancakes", "https://example.com/pancakes");
        List<Recipe> existing = new ArrayList<Recipe>(Arrays.asList(existingA, existingC));

        Recipe dupById = card("id-a", "Chimichurri (backup copy)", "https://other.example/x");
        dupById.notes = "backup notes lose";
        Recipe dupByUrlTitle = card("id-new", " pancakes ", "HTTPS://EXAMPLE.COM/PANCAKES");
        Recipe fresh = card("id-d", "Soup", "https://example.com/soup");
        Recipe freshDupInBackup = card("id-d", "Soup", "https://example.com/soup");
        Recipe noUrl = card("", "Grandma's card", "");
        Backup.MergeResult m = Backup.merge(existing,
                Arrays.asList(dupById, dupByUrlTitle, fresh, freshDupInBackup, noUrl));
        check("merge added", m.added == 2, "added=" + m.added);
        check("merge skipped", m.skipped == 3, "skipped=" + m.skipped);
        check("merge total", m.merged.size() == 4, "" + m.merged.size());
        check("merge keeps existing notes", m.merged.get(0).notes.equals("phone notes win"), "");
        check("merge assigns id to id-less card",
                m.merged.get(3).id != null && !m.merged.get(3).id.isEmpty(), m.merged.get(3).id);

        // same URL but different title = different card, both kept
        Backup.MergeResult m2 = Backup.merge(existing, Arrays.asList(
                card("id-e", "Pancakes deluxe", "https://example.com/pancakes")));
        check("same url diff title kept", m2.added == 1 && m2.skipped == 0, "");

        // merge into empty (new phone) adds everything
        Backup.MergeResult m3 = Backup.merge(new ArrayList<Recipe>(), p.recipes);
        check("merge into empty", m3.added == 2 && m3.skipped == 0 && m3.merged.size() == 2, "");

        // duplicate ids inside one backup get unique ids on parse
        String dupIds = "{\"app\":\"recipe-box\",\"version\":1,\"data\":{\"recipes\":["
                + "{\"id\":\"x\",\"title\":\"One\"},{\"id\":\"x\",\"title\":\"Two\"},"
                + "{\"title\":\"Three\"}]}}";
        Backup.Parsed dp = Backup.parse(dupIds);
        check("parse uniquifies ids", dp.recipes.size() == 3
                && !dp.recipes.get(0).id.equals(dp.recipes.get(1).id)
                && !dp.recipes.get(2).id.isEmpty(), "");

        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
