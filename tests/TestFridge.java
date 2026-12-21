import com.muse.recipebox.*;
import java.util.Arrays;
import java.util.List;

/** Desktop tests for FridgeSheet pure logic: URL building/encoding,
 *  URL normalization, dedupe partition, response parsing. No network. */
public class TestFridge {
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

    public static void main(String[] args) throws Exception {
        String base = "https://script.google.com/macros/s/AKfycEXAMPLE/exec";

        // --- URL building / encoding ---
        String u = FridgeSheet.buildUrl(base, "tok en&1", "add",
                new String[][]{{"item", "½ cup sugar & spice + everything"}, {"by", "Recipe Box"}});
        check("url base+action", u.startsWith(base + "?token=") && u.contains("&action=add"), u);
        check("url token encoded", u.contains("token=tok+en%261"), u);
        check("url fraction encoded", u.contains("%C2%BD+cup+sugar"), u);
        check("url ampersand encoded", u.contains("sugar+%26+spice"), u);
        check("url plus encoded", u.contains("%2B+everything"), u);
        check("url by encoded", u.endsWith("&by=Recipe+Box"), u);
        String g = FridgeSheet.buildUrl(base, "t", "get", null);
        check("url get no params", g.equals(base + "?token=t&action=get"), g);
        String dn = FridgeSheet.buildUrl(base, "t", "dinner",
                new String[][]{{"day", "Fri"}, {"menu", "Mac & Cheese"}});
        check("url dinner encoded", dn.contains("day=Fri&menu=Mac+%26+Cheese"), dn);

        // --- normalizeUrl ---
        check("norm plain", FridgeSheet.normalizeUrl("  " + base + "  ").equals(base), "");
        check("norm strips query", FridgeSheet.normalizeUrl(base + "?token=old&action=get").equals(base), "");
        check("norm strips trailing slash", FridgeSheet.normalizeUrl(base + "/").equals(base), "");
        check("norm rejects http", throwsWith("https://",
                () -> FridgeSheet.normalizeUrl("http://script.google.com/macros/s/x/exec")), "");
        check("norm rejects /dev", throwsWith("/dev",
                () -> FridgeSheet.normalizeUrl("https://script.google.com/macros/s/x/dev")), "");
        check("norm rejects non-exec", throwsWith("/exec",
                () -> FridgeSheet.normalizeUrl("https://example.com/sheet")), "");
        check("norm rejects empty", throwsWith("Paste",
                () -> FridgeSheet.normalizeUrl("   ")), "");

        // --- isConfigured ---
        check("configured both", FridgeSheet.isConfigured(base, "t"), "");
        check("configured no token", !FridgeSheet.isConfigured(base, "  "), "");
        check("configured no url", !FridgeSheet.isConfigured("", "t"), "");

        // --- dedupe partition: exact, case-insensitive, trimmed ---
        List<String> onList = Arrays.asList("2 cups flour", "Milk", "  eggs ");
        List<String> selected = Arrays.asList(
                "2 Cups Flour",      // case-insensitive match -> skip
                " milk ",            // trimmed match -> skip
                "Eggs",              // matches padded list entry -> skip
                "1 cup flour",       // different quantity = different item -> add
                "2 cups flour, sifted", // not exact -> add
                "Butter", "butter"); // duplicate within selection -> second skips
        FridgeSheet.Partition p = FridgeSheet.partition(selected, onList);
        check("partition toAdd", p.toAdd.equals(Arrays.asList(
                "1 cup flour", "2 cups flour, sifted", "Butter")), p.toAdd.toString());
        check("partition skipped", p.skipped.size() == 4, p.skipped.toString());
        FridgeSheet.Partition empty = FridgeSheet.partition(
                Arrays.asList("", "  "), onList);
        check("partition blanks ignored", empty.toAdd.isEmpty() && empty.skipped.isEmpty(), "");

        // --- response parsing ---
        String okJson = "{\"ok\":true,"
                + "\"shopping\":[{\"row\":2,\"item\":\"Milk\",\"done\":false,\"by\":\"Sam\"},"
                + "{\"row\":3,\"item\":\"Eggs\",\"done\":true,\"by\":\"Fridge\"},"
                + "{\"row\":4,\"item\":\"  \",\"done\":false,\"by\":\"\"}],"
                + "\"dinner\":[{\"day\":\"Mon\",\"menu\":\"Tacos\"},{\"day\":\"Fri\",\"menu\":\"\"},"
                + "{\"day\":\"Sun\",\"menu\":\"Roast\"}]}";
        FridgeSheet.Data d = FridgeSheet.parseData(FridgeSheet.parseResponse(okJson, 200));
        check("parse shopping count", d.shopping.size() == 2, "" + d.shopping.size());
        check("parse unchecked only Milk", d.uncheckedTitles().equals(Arrays.asList("Milk")),
                d.uncheckedTitles().toString());
        check("parse unchecked count", d.uncheckedCount() == 1, "");
        check("parse dinner Mon", d.dinner[0].equals("Tacos"), d.dinner[0]);
        check("parse dinner Fri blank", d.dinner[4].equals(""), "");
        check("parse dinner Sun", d.dinner[6].equals("Roast"), d.dinner[6]);
        check("parse dinner missing Tue blank", d.dinner[1].equals(""), "");
        check("parse dinner days set", d.dinnerDaysSet() == 2, "" + d.dinnerDaysSet());
        // checked-off item does not block re-adding
        FridgeSheet.Partition reAdd = FridgeSheet.partition(
                Arrays.asList("Eggs"), d.uncheckedTitles());
        check("done item re-addable", reAdd.toAdd.size() == 1 && reAdd.skipped.isEmpty(), "");

        check("parse server error surfaces", throwsWith("Bad token",
                () -> FridgeSheet.parseResponse(
                        "{\"ok\":false,\"error\":\"Bad token — check the token\"}", 200)), "");
        check("parse html rejected", throwsWith("web page",
                () -> FridgeSheet.parseResponse("<html>Sign in</html>", 200)), "");
        check("parse empty rejected", throwsWith("web page",
                () -> FridgeSheet.parseResponse("", 500)), "");

        // --- shopping picker selection: exactly the checked items ---
        List<String> ings = Arrays.asList("oil", "vinegar", "garlic", "salt",
                "oregano", "pepper flakes", "paprika", "parsley");
        boolean[] two = {true, false, true, false, false, false, false, false};
        check("selected exactly checked", FridgeSheet.selectedItems(ings, two)
                .equals(Arrays.asList("oil", "garlic")),
                FridgeSheet.selectedItems(ings, two).toString());
        check("count checked", FridgeSheet.countChecked(two) == 2, "");
        boolean[] all = {true, true, true, true, true, true, true, true};
        check("selected all", FridgeSheet.selectedItems(ings, all).size() == 8, "");
        boolean[] none = new boolean[8];
        check("selected none", FridgeSheet.selectedItems(ings, none).isEmpty(), "");
        check("selected short array safe", FridgeSheet.selectedItems(ings,
                new boolean[]{true}).equals(Arrays.asList("oil")), "");
        check("selected null safe", FridgeSheet.selectedItems(null, all).isEmpty()
                && FridgeSheet.selectedItems(ings, null).isEmpty()
                && FridgeSheet.countChecked(null) == 0, "");

        // --- v1.4.5 picker: opt-in, nothing checked by default ---
        boolean[] fresh = FridgeSheet.newSelection(8);
        check("fresh selection empty", FridgeSheet.countChecked(fresh) == 0
                && FridgeSheet.selectedItems(ings, fresh).isEmpty(), "");
        check("fresh cannot add", !FridgeSheet.canAdd(fresh)
                && FridgeSheet.addButtonText(fresh).equals("ADD TO SHOPPING LIST"), "");
        // Matthew's exact flow: tap the 2 wanted -> exactly those 2 sent
        FridgeSheet.toggleSelection(fresh, 0);
        FridgeSheet.toggleSelection(fresh, 2);
        check("tap wanted sends wanted", FridgeSheet.selectedItems(ings, fresh)
                .equals(Arrays.asList("oil", "garlic"))
                && FridgeSheet.addButtonText(fresh).equals("ADD 2 TO SHOPPING LIST")
                && FridgeSheet.canAdd(fresh), FridgeSheet.selectedItems(ings, fresh).toString());
        FridgeSheet.toggleSelection(fresh, 0); // tap again unchecks
        check("retap unchecks", FridgeSheet.selectedItems(ings, fresh)
                .equals(Arrays.asList("garlic")), "");
        FridgeSheet.setAllSelection(fresh, true);
        check("select all", FridgeSheet.countChecked(fresh) == 8
                && FridgeSheet.addButtonText(fresh).equals("ADD 8 TO SHOPPING LIST"), "");
        FridgeSheet.setAllSelection(fresh, false);
        check("select none", FridgeSheet.countChecked(fresh) == 0
                && !FridgeSheet.canAdd(fresh), "");
        FridgeSheet.toggleSelection(fresh, 99); // out of range: no crash, no change
        FridgeSheet.toggleSelection(null, 0);
        FridgeSheet.setAllSelection(null, true);
        check("selection guards", FridgeSheet.countChecked(fresh) == 0
                && FridgeSheet.newSelection(-3).length == 0, "");
        // re-render preserves checks: selection array is the single source
        boolean[] seq = FridgeSheet.newSelection(8);
        FridgeSheet.toggleSelection(seq, 7);
        FridgeSheet.toggleSelection(seq, 1);
        FridgeSheet.toggleSelection(seq, 7);
        FridgeSheet.toggleSelection(seq, 4);
        check("toggle sequence payload exact", FridgeSheet.selectedItems(ings, seq)
                .equals(Arrays.asList("vinegar", "oregano")), "");

        // --- toggle URL (row + done + item check for Code.gs) ---
        String tg = FridgeSheet.buildUrl(base, "t", "toggle",
                new String[][]{{"row", "3"}, {"done", "TRUE"}, {"item", "Mac & Cheese"}});
        check("url toggle", tg.contains("&action=toggle&row=3&done=TRUE&item=Mac+%26+Cheese"), tg);

        // --- Fridge viewer: checked items hidden by default (v1.4.2) ---
        check("done count", d.doneCount() == 1, "" + d.doneCount());
        check("visible hides done", d.visibleShopping(false).size() == 1
                && d.visibleShopping(false).get(0).title.equals("Milk"), "");
        check("visible shows done on ask", d.visibleShopping(true).size() == 2, "");
        String cl = FridgeSheet.buildUrl(base, "t", "clear", null);
        check("url clear", cl.endsWith("&action=clear"), cl);
        FridgeSheet.Data allDone = FridgeSheet.parseData(FridgeSheet.parseResponse(
                "{\"ok\":true,\"shopping\":[{\"row\":2,\"item\":\"Eggs\",\"done\":true,\"by\":\"\"}],\"dinner\":[]}", 200));
        check("all done hidden", allDone.uncheckedCount() == 0 && allDone.doneCount() == 1
                && allDone.visibleShopping(false).isEmpty()
                && allDone.visibleShopping(true).size() == 1, "");

        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
