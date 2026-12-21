import com.muse.recipebox.*;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Desktop tests for categories (v1.6.0): exact id set, keyword
 *  auto-suggest (title + distinctive ingredients, word boundaries,
 *  broth/coffee-cake guards), manual-override wins, migration
 *  fill-empty-only, library filter/counts, JSON sync + backup
 *  round-trip incl. old backups with no categories field. */
public class TestCategories {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " — " + detail);
        if (ok) pass++; else fail++;
    }
    static Recipe card(String title, String... ings) {
        Recipe r = new Recipe();
        r.id = "id-" + title.hashCode();
        r.title = title;
        r.ingredients = new ArrayList<String>(Arrays.asList(ings));
        return r;
    }
    static List<String> suggest(String title, String... ings) {
        return Categories.suggest(card(title, ings));
    }

    public static void main(String[] args) throws Exception {
        // --- exact set, Matthew's order ---
        check("exact ids", Arrays.equals(Categories.IDS, new String[]{
                "desserts", "condiments", "breakfast", "sides", "chicken",
                "pork", "steak", "seafood", "sandwich", "coffee"}),
                Arrays.toString(Categories.IDS));
        check("normalize dedupes/orders/drops unknown",
                Categories.normalize(Arrays.asList(
                        "coffee", "chicken", "chicken", "brunch", "Desserts"))
                        .equals(Arrays.asList("desserts", "chicken", "coffee")),
                "" + Categories.normalize(Arrays.asList("coffee", "chicken")));
        check("normalize null", Categories.normalize(null).isEmpty(), "");

        // --- title keyword map, one per category ---
        check("cake -> desserts", suggest("Chocolate Cake").contains("desserts"), "");
        check("cookie -> desserts", suggest("Choc Chip Cookies").contains("desserts"), "");
        check("sauce -> condiments", suggest("Secret Burger Sauce").contains("condiments"), "");
        check("dressing -> condiments", suggest("Ranch Dressing").contains("condiments"), "");
        check("chimichurri -> condiments", suggest("Chimichurri").contains("condiments"), "");
        check("pancakes -> breakfast", suggest("Buttermilk Pancakes").contains("breakfast"), "");
        check("eggs -> breakfast", suggest("Scrambled Eggs").contains("breakfast"), "");
        check("salad -> sides", suggest("Caesar Salad").contains("sides"), "");
        check("fries -> sides", suggest("Garlic Fries").contains("sides"), "");
        check("chicken -> chicken", suggest("Roast Chicken").contains("chicken"), "");
        check("pork -> pork", suggest("Pulled Pork").contains("pork"), "");
        check("bacon -> pork", suggest("Bacon Jam").contains("pork"), "");
        check("ham -> pork", suggest("Glazed Ham").contains("pork"), "");
        check("steak -> steak", suggest("Ribeye Steak").contains("steak"), "");
        check("beef -> steak", suggest("Beef Stew").contains("steak"), "");
        check("salmon -> seafood", suggest("Grilled Salmon").contains("seafood"), "");
        check("shrimp -> seafood", suggest("Garlic Shrimp").contains("seafood"), "");
        check("sandwich -> sandwich", suggest("Club Sandwich").contains("sandwich"), "");
        check("burger -> sandwich", suggest("Smash Burger").contains("sandwich"), "");
        check("coffee -> coffee", suggest("Iced Coffee").contains("coffee"), "");
        check("espresso -> coffee", suggest("Espresso Martini").contains("coffee"), "");

        // --- multi-category ---
        check("chicken sandwich = chicken+sandwich",
                suggest("Crispy Chicken Sandwich")
                        .equals(Arrays.asList("chicken", "sandwich")),
                "" + suggest("Crispy Chicken Sandwich"));
        check("salmon burger = seafood+sandwich",
                suggest("Salmon Burger")
                        .equals(Arrays.asList("seafood", "sandwich")),
                "" + suggest("Salmon Burger"));
        check("affogato = desserts+coffee or coffee",
                suggest("Affogato").contains("coffee"), "" + suggest("Affogato"));

        // --- word boundaries + guards ---
        check("hamburger is not ham/pork",
                !suggest("Hamburger").contains("pork")
                        && suggest("Hamburger").contains("sandwich"),
                "" + suggest("Hamburger"));
        check("eggplant is not eggs/breakfast",
                !suggest("Eggplant Parmesan").contains("breakfast"),
                "" + suggest("Eggplant Parmesan"));
        check("coffee cake is desserts not coffee",
                suggest("Coffee Cake").contains("desserts")
                        && !suggest("Coffee Cake").contains("coffee"),
                "" + suggest("Coffee Cake"));
        check("ham steak is pork not steak",
                suggest("Ham Steak").contains("pork")
                        && !suggest("Ham Steak").contains("steak"),
                "" + suggest("Ham Steak"));
        check("steak sauce is condiments not steak",
                suggest("Steak Sauce").contains("condiments")
                        && !suggest("Steak Sauce").contains("steak"),
                "" + suggest("Steak Sauce"));

        // --- ingredient scan: distinctive mains only ---
        check("ingredient chicken", suggest("Grandma's Special",
                "2 lbs chicken thighs", "1 tsp salt").contains("chicken"), "");
        check("ingredient salmon", suggest("Weeknight Dinner",
                "4 salmon fillets").contains("seafood"), "");
        check("ingredient espresso", suggest("Morning Drink",
                "2 shots espresso", "milk").contains("coffee"), "");
        check("sugar does not make dessert", !suggest("Beef Stew",
                "1 tsp sugar", "2 lbs beef").contains("desserts"),
                "" + suggest("Beef Stew", "1 tsp sugar", "2 lbs beef"));
        check("soy sauce does not make condiment",
                !suggest("Chicken Stir Fry", "3 tbsp soy sauce",
                        "1 lb chicken").contains("condiments"),
                "" + suggest("Chicken Stir Fry", "3 tbsp soy sauce"));
        check("chicken broth does not make chicken",
                !suggest("Mashed Potatoes", "1 cup chicken broth")
                        .contains("chicken"),
                "" + suggest("Mashed Potatoes", "1 cup chicken broth"));
        check("fish sauce does not make seafood",
                !suggest("Chicken Wings", "2 tbsp fish sauce")
                        .contains("seafood"), "");
        check("no match stays empty", suggest("Mystery Meal",
                "water", "salt").isEmpty(), "");

        // --- applyAuto: fill empty only, manual wins ---
        Recipe auto = card("Roast Chicken");
        check("applyAuto fills empty", Categories.applyAuto(auto)
                && auto.categories.equals(Arrays.asList("chicken")), "");
        check("applyAuto second pass no-op", !Categories.applyAuto(auto), "");
        Recipe manual = card("Roast Chicken");
        manual.categories = new ArrayList<String>(Arrays.asList("sides"));
        manual.categoriesManual = true;
        check("manual categories never overwritten",
                !Categories.applyAuto(manual)
                        && manual.categories.equals(Arrays.asList("sides")), "");
        Recipe manualNone = card("Roast Chicken");
        manualNone.categoriesManual = true; // user cleared all
        check("manual none stays none", !Categories.applyAuto(manualNone)
                && manualNone.categories.isEmpty(), "");
        Recipe tomb = card("Roast Chicken");
        tomb.deleted = true;
        check("tombstone not auto-tagged", !Categories.applyAuto(tomb), "");
        Recipe noMatch = card("Mystery Meal", "water");
        check("no-match migration leaves empty",
                !Categories.applyAuto(noMatch) && noMatch.categories.isEmpty(), "");

        // --- library filter + counts ---
        Recipe a = card("A"); a.categories = Arrays.asList("chicken", "sandwich");
        Recipe b = card("B"); b.categories = Arrays.asList("chicken");
        Recipe c = card("C"); // uncategorized
        Recipe d = card("D"); d.categories = Arrays.asList("coffee");
        d.deleted = true;
        List<Recipe> lib = Arrays.asList(a, b, c, d);
        check("filter all", Categories.countFor(lib, Categories.ALL) == 3, "");
        check("filter chicken counts multi", Categories.countFor(lib, "chicken") == 2, "");
        check("filter sandwich", Categories.countFor(lib, "sandwich") == 1, "");
        check("filter uncategorized", Categories.countFor(lib, Categories.UNCATEGORIZED) == 1, "");
        check("filter excludes tombstone", Categories.countFor(lib, "coffee") == 0, "");
        check("matches all/null", Categories.matches(c, Categories.ALL)
                && Categories.matches(c, null), "");
        check("filter values shape", Categories.filterValues().length == 12
                && Categories.filterValues()[0].equals("all")
                && Categories.filterValues()[11].equals("uncategorized"), "");

        // --- JSON round-trip (sync payload + store) ---
        Recipe r = card("Chicken Sandwich", "chicken breast", "bun");
        r.categories = Arrays.asList("sandwich", "chicken"); // unordered in
        r.categoriesManual = true;
        JSONObject sync = r.syncJson();
        check("sync json carries categories ordered",
                sync.getJSONArray("categories").toString()
                        .equals("[\"chicken\",\"sandwich\"]"),
                sync.getJSONArray("categories").toString());
        Recipe back = Recipe.fromJson(new JSONObject(sync.toString()));
        check("json round-trip categories+manual",
                back.categories.equals(Arrays.asList("chicken", "sandwich"))
                        && back.categoriesManual, "" + back.categories);
        check("sync json still strips dirty", !sync.has("dirty"), "");

        // old card JSON: no categories field at all
        Recipe old = Recipe.fromJson(new JSONObject(
                "{\"id\":\"x\",\"title\":\"Pancakes\",\"ingredients\":[]}"));
        check("old json reads empty+not manual",
                old.categories.isEmpty() && !old.categoriesManual, "");
        check("old json auto-tags on migration",
                Categories.applyAuto(old)
                        && old.categories.equals(Arrays.asList("breakfast")), "");
        // unknown ids in JSON dropped
        Recipe weird = Recipe.fromJson(new JSONObject(
                "{\"id\":\"y\",\"title\":\"Soup\","
                + "\"categories\":[\"brunch\",\"sides\",\"sides\"]}"));
        check("json drops unknown/dup categories",
                weird.categories.equals(Arrays.asList("sides")),
                "" + weird.categories);

        // --- backup round-trip + old backup auto-tag ---
        Recipe bk = card("Iced Latte", "espresso", "milk");
        bk.categories = Arrays.asList("coffee");
        bk.categoriesManual = true;
        String json = Backup.buildJson(Arrays.asList(bk),
                new JSONObject(), 1234L, "1.6.0");
        Backup.Parsed p = Backup.parse(json);
        check("backup round-trip categories",
                p.recipes.get(0).categories.equals(Arrays.asList("coffee"))
                        && p.recipes.get(0).categoriesManual, "");
        String oldBackup = "{\"app\":\"recipe-box\",\"version\":1,"
                + "\"data\":{\"recipes\":[{\"id\":\"o1\","
                + "\"title\":\"Garlic Shrimp\",\"ingredients\":[\"shrimp\"]},"
                + "{\"id\":\"o2\",\"title\":\"Roast Chicken\","
                + "\"categories\":[],\"categoriesManual\":true}]}}";
        Backup.Parsed op = Backup.parse(oldBackup);
        check("old backup auto-tags empty",
                op.recipes.get(0).categories.equals(Arrays.asList("seafood")),
                "" + op.recipes.get(0).categories);
        check("backup manual none preserved",
                op.recipes.get(1).categories.isEmpty()
                        && op.recipes.get(1).categoriesManual, "");

        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
