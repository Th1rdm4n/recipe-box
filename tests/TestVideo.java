import com.muse.recipebox.*;

public class TestVideo {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " — " + detail);
        if (ok) pass++; else fail++;
    }
    public static void main(String[] args) {
        // platform detection
        check("detect tiktok", VideoImport.detectPlatform("https://www.tiktok.com/@chef/video/123").equals("TikTok"), "");
        check("detect vm tiktok", VideoImport.detectPlatform("https://vm.tiktok.com/ZMabc/").equals("TikTok"), "");
        check("detect shorts", VideoImport.detectPlatform("https://www.youtube.com/shorts/abc123").equals("YouTube"), "");
        check("detect youtu.be", VideoImport.detectPlatform("https://youtu.be/abc123").equals("YouTube"), "");
        check("detect ig reel", VideoImport.detectPlatform("https://www.instagram.com/reel/XYZ/").equals("Instagram"), "");
        check("detect fb watch", VideoImport.detectPlatform("https://fb.watch/abc/").equals("Facebook"), "");
        check("detect blog none", VideoImport.detectPlatform("https://www.allrecipes.com/recipe/1").equals(""), "");

        // Caption 1: classic TikTok with sections
        String cap1 = "Creamy Tuscan Chicken 🍗 full recipe below 👇\n"
            + "Ingredients:\n"
            + "• 2 chicken breasts\n• 1 tbsp olive oil\n• 3 cloves garlic, minced\n"
            + "• 1 cup heavy cream\n• 1/2 cup parmesan\n• 2 cups spinach\n"
            + "Instructions:\n"
            + "1. Season chicken and sear 6 minutes per side.\n"
            + "2. Sauté garlic, pour in cream and simmer.\n"
            + "3. Stir in parmesan and spinach until wilted.\n"
            + "Serves 4 #dinner #easyrecipes #fyp";
        Recipe r1 = VideoImport.build("https://www.tiktok.com/@chef/video/1", "TikTok",
            "{\"title\":\"" + cap1.replace("\n", "\\n").replace("\"", "'") + "\",\"author_name\":\"chef\",\"thumbnail_url\":\"https://example.com/t.jpg\"}",
            "", "");
        check("cap1 ingredients", r1.ingredients.size() == 6, r1.ingredients.toString());
        check("cap1 steps", r1.instructions.size() == 3, r1.instructions.toString());
        check("cap1 title", r1.title.startsWith("Creamy Tuscan Chicken"), r1.title);
        check("cap1 author/thumb", r1.author.equals("chef") && r1.imageUrl.endsWith("t.jpg"), r1.author + " " + r1.imageUrl);
        check("cap1 yield", r1.yieldText.equals("Serves 4"), r1.yieldText);
        check("cap1 flag", r1.parseNote.contains("double-check"), r1.parseNote);

        // Caption 2: no headings, emoji bullets + verb lines, shared text mining
        String shared2 = "Check out this video! 15 minute garlic butter shrimp 🍤\n"
            + "🧈 4 tbsp butter\n🍤 1 lb shrimp, peeled\n🧄 4 cloves garlic\n🍋 juice of 1 lemon\n"
            + "Melt butter in a hot pan and add garlic.\n"
            + "Cook shrimp 2 minutes per side until pink.\n"
            + "Squeeze lemon over top and serve over rice.\n"
            + "https://vm.tiktok.com/ZMabc/";
        Recipe r2 = VideoImport.build("https://vm.tiktok.com/ZMabc/", "TikTok", "", "", shared2);
        check("cap2 ingredients", r2.ingredients.size() >= 3, r2.ingredients.toString());
        check("cap2 steps", r2.instructions.size() >= 2, r2.instructions.toString());
        check("cap2 total time", r2.totalTime.equals("15 min"), r2.totalTime);

        // Caption 3: inline comma ingredients + bake temp (temp must not become ingredient)
        String cap3 = "Small batch brownies!\n"
            + "Ingredients: 1/2 cup butter, 1 cup sugar, 2 eggs, 1/3 cup cocoa, 1/2 cup flour\n"
            + "Bake at 350 degrees for 25 minutes. Cool before slicing.";
        Recipe r3 = VideoImport.build("https://www.youtube.com/shorts/xyz", "YouTube",
            "{\"title\":\"Small batch brownies\",\"author_name\":\"Baker\",\"thumbnail_url\":\"https://i.ytimg.com/vi/xyz/hqdefault.jpg\"}",
            "", cap3);
        check("cap3 inline ingredients", r3.ingredients.size() == 5, r3.ingredients.toString());
        check("cap3 no temp ingredient", !r3.ingredients.toString().contains("350"), r3.ingredients.toString());
        check("cap3 bake step", r3.instructions.size() >= 1, r3.instructions.toString());

        // Caption 4: no recipe text at all -> video card
        Recipe r4 = VideoImport.build("https://www.instagram.com/reel/ABC/", "Instagram", "",
            "<meta property=\"og:title\" content=\"Maria Cooks on Instagram: &quot;wait for the cheese pull 😍 #foodie&quot;\">"
            + "<meta property=\"og:image\" content=\"https://example.com/ig.jpg\">"
            + "<meta property=\"og:description\" content=\"1,234 likes, 56 comments - mariacooks\">", "");
        check("cap4 video card", r4.ingredients.isEmpty() && r4.platform.equals("Instagram"), r4.title);
        check("cap4 author from og", r4.author.equals("Maria Cooks"), r4.author);
        check("cap4 thumb", r4.imageUrl.endsWith("ig.jpg"), r4.imageUrl);
        check("cap4 honest note", r4.parseNote.contains("can't hear"), r4.parseNote);

        // YouTube oEmbed shape (live-verified fields)
        Recipe r5 = VideoImport.build("https://www.youtube.com/watch?v=abc", "YouTube",
            "{\"title\":\"Perfect Roast Potatoes\",\"author_name\":\"Chef Channel\",\"thumbnail_url\":\"https://i.ytimg.com/vi/abc/hqdefault.jpg\"}",
            "", "");
        check("yt oembed card", r5.title.equals("Perfect Roast Potatoes") && r5.author.equals("Chef Channel"), r5.title);

        // Caption 6: checkbox-glyph ingredient lines (scraped/copied lists)
        String cap6 = "Chimichurri in 5 minutes\nIngredients:\n"
            + "\u2610 1/3 cup olive oil\n\u2610 2 tbsp white wine vinegar\n\u2610 1 garlic clove , minced\n"
            + "Whisk everything together and rest 10 minutes.";
        Recipe r6 = VideoImport.build("https://www.tiktok.com/@chef/video/6", "TikTok", "", "", cap6);
        check("cap6 checkbox stripped", r6.ingredients.size() == 3
                && r6.ingredients.get(0).equals("1/3 cup olive oil")
                && r6.ingredients.get(2).equals("1 garlic clove, minced"), r6.ingredients.toString());

        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
