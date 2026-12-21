package com.muse.recipebox;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Recipe categories (v1.6.0). Matthew's exact set, in his order; the id
 * is the label (lowercase). A recipe can carry several at once
 * (chicken + sandwich, desserts + coffee, ...). Categories ride in the
 * card JSON ("categories" array + "categoriesManual" flag), so they
 * sync through the shared Sheet and round-trip in backups with no
 * format change; old backups/cards without the fields read as empty
 * and get auto-suggested.
 *
 * Auto-suggest is keyword based and deliberately conservative:
 *  - Title (+ the schema.org category/keywords text a page supplied)
 *    is scanned with the full keyword map.
 *  - Ingredients are scanned only for distinctive mains (chicken,
 *    bacon, salmon, espresso, ...), so "1 tsp sugar" doesn't make a
 *    stew a dessert and "soy sauce" doesn't make stir-fry a condiment.
 *  - Word-boundary matching: "ham" does not fire inside "hamburger",
 *    "egg" not inside "eggplant". Broth/stock phrases ("chicken
 *    broth", "beef stock", "fish sauce") are blanked before the
 *    ingredient scan so a side dish made with chicken broth isn't
 *    filed under chicken. "Coffee cake" is a dessert, not coffee.
 * Auto-suggest only ever fills an EMPTY, non-manual category list
 * (applyAuto). Once the user picks categories in the picker — even
 * picking none — categoriesManual is set and auto never touches the
 * card again. Pure Java, desktop-tested in tests/TestCategories.java.
 */
public class Categories {
    public static final String[] IDS = {
            "desserts", "condiments", "breakfast", "sides", "chicken",
            "pork", "steak", "seafood", "sandwich", "coffee"};

    public static final String ALL = "all";
    public static final String UNCATEGORIZED = "uncategorized";

    public static boolean isValid(String id) {
        if (id == null) return false;
        for (String c : IDS) if (c.equals(id)) return true;
        return false;
    }

    /** Keep only known ids, deduped, in canonical IDS order. */
    public static List<String> normalize(List<String> in) {
        Set<String> seen = new LinkedHashSet<String>();
        if (in != null) for (String s : in) {
            String id = s == null ? "" : s.trim().toLowerCase(Locale.US);
            if (isValid(id)) seen.add(id);
        }
        List<String> out = new ArrayList<String>();
        for (String id : IDS) if (seen.contains(id)) out.add(id);
        return out;
    }

    // Title keyword map, parallel to IDS. Phrases match as whole words.
    private static final String[][] TITLE_KEYS = {
        // desserts
        {"dessert", "desserts", "cake", "cakes", "cupcake", "cupcakes",
         "cookie", "cookies", "brownie", "brownies", "blondie", "blondies",
         "cheesecake", "pudding", "custard", "mousse", "tiramisu",
         "ice cream", "sorbet", "gelato", "fudge", "donut", "donuts",
         "doughnut", "doughnuts", "cobbler", "shortcake", "sundae",
         "apple pie", "pumpkin pie", "pecan pie", "key lime pie",
         "chocolate pie", "lemon meringue", "fruit tart", "trifle",
         "panna cotta", "creme brulee", "milkshake", "sweet treat"},
        // condiments
        {"condiment", "condiments", "sauce", "dressing", "salsa",
         "guacamole", "hummus", "dip", "aioli", "vinaigrette",
         "marinade", "pesto", "chimichurri", "tzatziki", "ketchup",
         "mayonnaise", "mayo", "relish", "chutney", "spread",
         "ranch dressing", "bbq sauce", "barbecue sauce", "hot sauce"},
        // breakfast
        {"breakfast", "pancake", "pancakes", "waffle", "waffles",
         "omelette", "omelet", "frittata", "quiche", "scrambled egg",
         "scrambled eggs", "eggs benedict", "french toast", "oatmeal",
         "granola", "hash brown", "hash browns", "cinnamon roll",
         "cinnamon rolls", "muffin", "muffins", "scone", "scones",
         "crepe", "crepes", "egg", "eggs"},
        // sides
        {"side dish", "side dishes", "salad", "fries", "french fries",
         "coleslaw", "slaw", "mashed potato", "mashed potatoes",
         "roasted potato", "roasted potatoes", "potato salad",
         "mac and cheese", "macaroni and cheese", "rice pilaf",
         "stuffing", "green bean", "green beans", "corn on the cob",
         "baked bean", "baked beans", "potato wedges", "tater tots",
         "onion rings", "garlic bread", "dinner roll", "dinner rolls",
         "cornbread", "brussels sprouts"},
        // chicken
        {"chicken", "chicken wings", "buffalo wings", "poultry"},
        // pork
        {"pork", "bacon", "ham", "sausage", "sausages", "pepperoni",
         "prosciutto", "pancetta", "chorizo", "bratwurst", "carnitas",
         "pulled pork", "pork ribs", "spare ribs", "ham steak"},
        // steak
        {"steak", "steaks", "beef", "ribeye", "sirloin", "filet mignon",
         "brisket", "prime rib", "roast beef", "meatloaf"},
        // seafood
        {"seafood", "salmon", "shrimp", "fish", "tuna", "crab",
         "lobster", "scallop", "scallops", "clam", "clams", "mussel",
         "mussels", "oyster", "oysters", "cod", "halibut", "tilapia",
         "trout", "mahi", "swordfish", "calamari", "squid", "octopus",
         "anchovy", "anchovies"},
        // sandwich
        {"sandwich", "sandwiches", "burger", "burgers", "hamburger",
         "hamburgers", "cheeseburger",
         "cheeseburgers", "blt", "panini", "hoagie", "grilled cheese",
         "club sandwich", "po boy", "poboy", "gyro", "melt"},
        // coffee
        {"coffee", "espresso", "latte", "cappuccino", "mocha",
         "cold brew", "macchiato", "americano", "affogato",
         "frappuccino"},
    };

    // Ingredient keyword map, parallel to IDS: distinctive mains only.
    private static final String[][] ING_KEYS = {
        {"cake mix", "brownie mix", "ice cream"},                    // desserts
        {"chimichurri", "salsa verde"},                              // condiments
        {"pancake mix", "waffle mix"},                               // breakfast
        {},                                                          // sides
        {"chicken"},                                                 // chicken
        {"pork", "bacon", "ham", "sausage", "sausages", "pepperoni",
         "prosciutto", "pancetta", "chorizo"},                       // pork
        {"steak", "steaks", "beef", "ribeye", "sirloin", "brisket"}, // steak
        {"salmon", "shrimp", "tuna", "crab", "lobster", "scallop",
         "scallops", "clam", "clams", "mussel", "mussels", "cod",
         "halibut", "tilapia", "trout", "mahi", "swordfish",
         "calamari", "anchovy", "anchovies", "fish fillet",
         "fish fillets"},                                            // seafood
        {},                                                          // sandwich
        {"coffee", "espresso"},                                      // coffee
    };

    /** Lowercase, punctuation -> space, padded so " word " tests work. */
    static String normText(String s) {
        if (s == null) return "  ";
        String t = s.toLowerCase(Locale.US)
                .replaceAll("[^a-z0-9]+", " ").trim();
        return " " + t + " ";
    }

    private static boolean hasKey(String padded, String[] keys) {
        for (String k : keys)
            if (padded.contains(" " + k + " ")) return true;
        return false;
    }

    /**
     * Suggested categories for a title + ingredient list, canonical
     * order. extraText carries schema category/keywords when present.
     */
    public static List<String> suggest(String title, String extraText,
                                       List<String> ingredients) {
        String titleText = normText((title == null ? "" : title) + " "
                + (extraText == null ? "" : extraText));
        // "Coffee cake" is cake, not a coffee drink; a ham steak is
        // pork and steak sauce is a condiment, neither is steak.
        titleText = titleText.replace(" ham steak ", " ham ")
                .replace(" steak sauce ", " sauce ");
        String coffeeTitle = titleText.replace(" coffee cake ", " cake ");
        StringBuilder ing = new StringBuilder();
        if (ingredients != null) for (String i : ingredients)
            ing.append(i == null ? "" : i).append('\n');
        String ingText = normText(ing.toString());
        // Broths/stocks/sauces named for a protein aren't that protein.
        String[] blank = {"chicken broth", "chicken stock", "chicken base",
                "chicken bouillon", "beef broth", "beef stock", "beef base",
                "beef bouillon", "fish sauce", "oyster sauce",
                "shrimp paste", "ham hock broth"};
        for (String b : blank) ingText = ingText.replace(" " + b + " ", " ");

        List<String> out = new ArrayList<String>();
        for (int i = 0; i < IDS.length; i++) {
            String t = IDS[i].equals("coffee") ? coffeeTitle : titleText;
            if (hasKey(t, TITLE_KEYS[i]) || hasKey(ingText, ING_KEYS[i]))
                out.add(IDS[i]);
        }
        return out;
    }

    public static List<String> suggest(Recipe r) {
        if (r == null) return new ArrayList<String>();
        return suggest(r.title,
                (r.category == null ? "" : r.category) + " "
                        + (r.keywords == null ? "" : r.keywords),
                r.ingredients);
    }

    /**
     * Fill categories from keywords iff the card has none and the user
     * has never set them by hand. Returns true when it changed the
     * card (caller marks dirty / saves). Never overwrites manual picks,
     * including a manual "none".
     */
    public static boolean applyAuto(Recipe r) {
        if (r == null || r.deleted || r.categoriesManual) return false;
        if (r.categories != null && !r.categories.isEmpty()) return false;
        List<String> s = suggest(r);
        if (s.isEmpty()) return false;
        r.categories = s;
        return true;
    }

    /** Library filter test: ALL / UNCATEGORIZED / one category id. */
    public static boolean matches(Recipe r, String categoryFilter) {
        if (r == null) return false;
        if (categoryFilter == null || ALL.equals(categoryFilter)) return true;
        List<String> cats = r.categories == null
                ? new ArrayList<String>() : r.categories;
        if (UNCATEGORIZED.equals(categoryFilter)) return cats.isEmpty();
        return cats.contains(categoryFilter);
    }

    /** Visible-card counts per filter value, parallel to filterValues(). */
    public static String[] filterValues() {
        String[] v = new String[IDS.length + 2];
        v[0] = ALL;
        System.arraycopy(IDS, 0, v, 1, IDS.length);
        v[v.length - 1] = UNCATEGORIZED;
        return v;
    }

    public static int countFor(List<Recipe> recipes, String categoryFilter) {
        int n = 0;
        if (recipes != null) for (Recipe r : recipes)
            if (!r.deleted && matches(r, categoryFilter)) n++;
        return n;
    }
}
