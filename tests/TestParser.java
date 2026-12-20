import com.muse.recipebox.*;
import java.nio.file.*;

public class TestParser {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " — " + detail);
        if (ok) pass++; else fail++;
    }
    public static void main(String[] args) throws Exception {
        String allrecipes = "<html><head><title>Best Chocolate Chip Cookies</title>"
            + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@graph\":["
            + "{\"@type\":\"WebPage\",\"name\":\"x\"},"
            + "{\"@type\":\"Recipe\",\"name\":\"Best Chocolate Chip Cookies\","
            + "\"description\":\"Crisp edges, chewy centers. These cookies disappear fast at bake sales. Extra fluff sentence here.\","
            + "\"image\":[{\"@type\":\"ImageObject\",\"url\":\"https://example.com/cookies.jpg\"}],"
            + "\"author\":{\"@type\":\"Person\",\"name\":\"Jane Baker\"},"
            + "\"prepTime\":\"PT15M\",\"cookTime\":\"PT10M\",\"totalTime\":\"PT25M\","
            + "\"recipeYield\":\"24 cookies\",\"recipeCategory\":\"Dessert\",\"recipeCuisine\":\"American\","
            + "\"recipeIngredient\":[\"1 cup butter, softened\",\"&frac34; cup sugar\",\"2 large eggs\",\"2 1/4 cups flour\",\"1 tsp baking soda\",\"2 cups chocolate chips\"],"
            + "\"recipeInstructions\":[{\"@type\":\"HowToStep\",\"text\":\"Heat oven to 375&deg;F.\"},"
            + "{\"@type\":\"HowToStep\",\"text\":\"Cream butter and sugar.\"},"
            + "{\"@type\":\"HowToSection\",\"name\":\"Bake\",\"itemListElement\":[{\"@type\":\"HowToStep\",\"text\":\"Scoop and bake 10 minutes.\"}]}],"
            + "\"nutrition\":{\"@type\":\"NutritionInformation\",\"calories\":\"210 calories\",\"proteinContent\":\"2 g\"},"
            + "\"aggregateRating\":{\"@type\":\"AggregateRating\",\"ratingValue\":\"4.8\",\"ratingCount\":\"1234\"}}"
            + "]}</script></head><body>story fluff</body></html>";
        Recipe r = RecipeParser.parse(allrecipes, "https://www.allrecipes.com/recipe/123/cookies/");
        check("jsonld title", r.title.equals("Best Chocolate Chip Cookies"), r.title);
        check("jsonld ingredients", r.ingredients.size() == 6, r.ingredients.toString());
        check("entity frac", r.ingredients.get(1).contains("¾"), r.ingredients.get(1));
        check("instructions+section", r.instructions.size() == 4, r.instructions.toString());
        check("times", r.totalTime.equals("25 min") && r.prepTime.equals("15 min"), r.totalTime);
        check("yield/rating/nutrition", r.yieldText.contains("24") && r.rating.contains("4.8") && r.nutrition.contains("210"),
                r.yieldText + " | " + r.rating + " | " + r.nutrition);
        check("summary", r.summary.startsWith("Crisp edges") && r.summary.contains("Easy"), r.summary);
        check("image/author", r.imageUrl.contains("cookies.jpg") && r.author.equals("Jane Baker"), r.imageUrl);

        String blog = "<html><head><title>Weeknight Chili - My Blog</title>"
            + "<meta property=\"og:description\" content=\"A cozy one-pot chili for busy nights.\">"
            + "<meta property=\"og:image\" content=\"https://example.com/chili.jpg\"></head><body>"
            + "<h2>Ingredients</h2><ul><li>1 lb ground beef</li><li>1 onion, diced</li><li>2 cans beans</li></ul>"
            + "<h2>Instructions</h2><ol><li>Brown the beef.</li><li>Add onion and beans; simmer 30 minutes.</li></ol>"
            + "</body></html>";
        Recipe b = RecipeParser.parse(blog, "https://myblog.example.com/chili");
        check("heuristic ingredients", b.ingredients.size() == 3, b.ingredients.toString());
        check("heuristic instructions", b.instructions.size() == 2, b.instructions.toString());
        check("heuristic note", b.parseNote.contains("double-check"), b.parseNote);
        check("og fallback", b.description.contains("one-pot") && b.imageUrl.contains("chili"), b.description);

        String micro = "<html><body><div itemscope itemtype=\"https://schema.org/Recipe\">"
            + "<h1 itemprop=\"name\">Micro Soup</h1>"
            + "<span itemprop=\"recipeIngredient\">4 cups stock</span>"
            + "<span itemprop=\"recipeIngredient\">1 carrot</span>"
            + "<p itemprop=\"recipeInstructions\">Simmer everything.</p>"
            + "<meta itemprop=\"totalTime\" content=\"PT45M\">"
            + "</div></body></html>";
        Recipe m = RecipeParser.parse(micro, "https://example.com/soup");
        check("microdata", m.title.equals("Micro Soup") && m.ingredients.size() == 2 && m.totalTime.equals("45 min"),
                m.title + " " + m.ingredients + " " + m.totalTime);

        Recipe none = RecipeParser.parse("<html><head><title>Paywall Page</title></head><body>subscribe</body></html>",
                "https://example.com/paywall");
        check("link-only fallback", none.parseNote.contains("Couldn't parse") && none.title.equals("Paywall Page"), none.parseNote);

        // Heuristic page whose ingredient text carries its own checkbox
        // glyphs (Love and Lemons chimichurri, on-device Dec 19 2026):
        // UI adds its own checkbox, so scraped glyphs must be stripped.
        String chimi = "<html><head><title>Chimichurri Sauce Recipe - Love and Lemons</title></head><body>"
            + "<h2>Ingredients</h2><ul>"
            + "<li>\u2610 \u2153 cup extra-virgin olive oil</li>"
            + "<li>\u2610 2 tablespoons white wine vinegar</li>"
            + "<li>\u2610 1 garlic clove , minced</li>"
            + "<li>\u2022 \u00bd teaspoon sea salt</li>"
            + "<li>- \u00bd cup chopped parsley</li></ul>"
            + "<h2>Instructions</h2><ol>"
            + "<li>\u2610 Whisk oil and vinegar together.</li>"
            + "<li>2. Stir in garlic , salt and parsley.</li></ol>"
            + "</body></html>";
        Recipe ch = RecipeParser.parse(chimi, "https://www.loveandlemons.com/chimichurri/");
        check("checkbox glyph stripped", ch.ingredients.get(0).equals("\u2153 cup extra-virgin olive oil"), ch.ingredients.toString());
        check("bullet/dash glyphs stripped", ch.ingredients.get(3).startsWith("\u00bd teaspoon") && ch.ingredients.get(4).startsWith("\u00bd cup"), ch.ingredients.toString());
        check("space-before-comma normalized", ch.ingredients.get(2).equals("1 garlic clove, minced"), ch.ingredients.get(2));
        check("step glyph+number stripped", ch.instructions.get(0).startsWith("Whisk") && ch.instructions.get(1).equals("Stir in garlic, salt and parsley."), ch.instructions.toString());
        check("cleanLine direct", RecipeParser.cleanLine("  \u2611  2 cups flour , sifted ").equals("2 cups flour, sifted"),
                RecipeParser.cleanLine("  \u2611  2 cups flour , sifted "));
        check("section header preserved", RecipeParser.cleanStep("\u2014 Bake \u2014").equals("\u2014 Bake \u2014"),
                RecipeParser.cleanStep("\u2014 Bake \u2014"));

        check("sharedTitle subject", RecipeParser.sharedTitle("Best Chili Recipe", "https://example.com/chili", "https://example.com/chili").equals("Best Chili Recipe"), "");
        check("sharedTitle from text", RecipeParser.sharedTitle("", "Grandma's Soup\nhttps://example.com/soup", "https://example.com/soup").equals("Grandma's Soup"), "");
        check("sharedTitle none", RecipeParser.sharedTitle("", "https://example.com/soup", "https://example.com/soup").isEmpty(), "");
        check("dotdash variants", Fetcher.variantUrls("https://www.simplyrecipes.com/recipes/chili/").size() >= 4
                && Fetcher.variantUrls("https://www.simplyrecipes.com/recipes/chili/").toString().contains("output=1")
                && Fetcher.variantUrls("https://www.simplyrecipes.com/recipes/chili/").toString().contains("/amp"),
                Fetcher.variantUrls("https://www.simplyrecipes.com/recipes/chili/").toString());
        check("non-dotdash no variants", Fetcher.variantUrls("https://myblog.example.com/chili").isEmpty(), "");
        check("blocked page unusable", !Fetcher.usable("<html>" + new String(new char[600]).replace('\0', 'x') + "Access Denied captcha</html>"), "");

        check("scaler mixed", Scaler.scale("1 1/2 cups flour", 2).equals("3 cups flour"), Scaler.scale("1 1/2 cups flour", 2));
        check("scaler frac", Scaler.scale("3/4 cup sugar", 2).equals("1 ½ cup sugar"), Scaler.scale("3/4 cup sugar", 2));
        check("scaler unicode", Scaler.scale("½ tsp salt", 0.5).equals("¼ tsp salt"), Scaler.scale("½ tsp salt", 0.5));
        check("scaler glued", Scaler.scale("200g butter", 3).equals("600g butter"), Scaler.scale("200g butter", 3));
        check("scaler range", Scaler.scale("2-3 cloves garlic", 2).equals("4-6 cloves garlic"), Scaler.scale("2-3 cloves garlic", 2));
        check("scaler plain", Scaler.scale("2 large eggs", 0.5).equals("1 large eggs"), Scaler.scale("2 large eggs", 0.5));
        check("scaler untouched", Scaler.scale("Salt to taste", 2).equals("Salt to taste"), Scaler.scale("Salt to taste", 2));
        check("extractUrl", RecipeParser.extractUrl("Check this https://example.com/r?a=1. yum").equals("https://example.com/r?a=1"),
                RecipeParser.extractUrl("Check this https://example.com/r?a=1. yum"));

        if (args.length > 0) {
            String html = new String(Files.readAllBytes(Paths.get(args[0])), "UTF-8");
            Recipe real = RecipeParser.parse(html, args[1]);
            System.out.println("REAL: title=" + real.title + " ing=" + real.ingredients.size()
                    + " steps=" + real.instructions.size() + " total=" + real.totalTime
                    + " yield=" + real.yieldText + " note=" + real.parseNote);
            if (!real.ingredients.isEmpty()) System.out.println("  first ingredient: " + real.ingredients.get(0));
            if (!real.instructions.isEmpty()) System.out.println("  first step: " + real.instructions.get(0));
        }
        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
