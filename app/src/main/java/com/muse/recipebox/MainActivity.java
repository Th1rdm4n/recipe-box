package com.muse.recipebox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {
    static final int CREAM = 0xFFFBF3E4, INK = 0xFF3B2A20, ORANGE = 0xFFE2703A,
            AVOCADO = 0xFF7A8B3D, GOLD = 0xFFE9B44C, CARD = 0xFFFFFFFF, MUTED = 0xFF8A7663;
    Store store;
    Handler ui = new Handler(Looper.getMainLooper());
    String filter = "All", query = "", sort = "Recent";
    String openId = null;
    double scaleFactor = 1.0;
    Set<Integer> checkedIng = new HashSet<Integer>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        handleIntent(getIntent());
        if (openId == null) showLibrary();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    void handleIntent(Intent i) {
        if (i == null) return;
        String action = i.getAction();
        String text = null;
        String subject = i.getStringExtra(Intent.EXTRA_SUBJECT);
        if (Intent.ACTION_SEND.equals(action)) text = i.getStringExtra(Intent.EXTRA_TEXT);
        else if (Intent.ACTION_VIEW.equals(action) && i.getData() != null) text = i.getData().toString();
        if (text == null) return;
        String url = RecipeParser.extractUrl(text);
        if (!url.isEmpty()) importUrl(url, true, text, subject);
        else if (Intent.ACTION_SEND.equals(action) && text.trim().length() > 20) {
            // Shared plain text (e.g. copied recipe) -> manual card
            Recipe r = new Recipe();
            String[] lines = text.trim().split("\\n");
            r.title = lines[0].length() > 80 ? "Shared recipe" : lines[0];
            r.parseNote = "Saved from shared text — edit to tidy up.";
            r.notes = text.trim();
            store.addOrUpdate(r);
            openId = r.id;
            showDetail(r.id);
            toast("Saved to Recipe Box");
        }
    }

    void importUrl(final String url, final boolean openAfter, final String sharedText) {
        importUrl(url, openAfter, sharedText, null);
    }

    void importUrl(final String url, final boolean openAfter, final String sharedText, final String sharedSubject) {
        final String platform = VideoImport.detectPlatform(url);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(platform.isEmpty() ? "Saving recipe…" : "Saving " + platform + " video…")
                .setMessage(url).setCancelable(false).show();
        new Thread(new Runnable() { public void run() {
            final Recipe r;
            final boolean existed;
            if (!platform.isEmpty()) {
                String oembed = "", ogHtml = "";
                String oe = VideoImport.oembedUrl(platform, url);
                if (!oe.isEmpty()) oembed = Fetcher.fetch(oe);
                if (oembed.isEmpty() || platform.equals("Instagram") || platform.equals("Facebook"))
                    ogHtml = Fetcher.fetchMobile(url);
                r = VideoImport.build(url, platform, oembed, ogHtml, sharedText);
                Fetcher.log("video import " + platform + " oembed=" + oembed.length()
                        + " og=" + ogHtml.length() + " shared=" + (sharedText == null ? 0 : sharedText.length()));
            } else {
                String html = Fetcher.fetchRecipePage(url);
                String sharedTitle = RecipeParser.sharedTitle(sharedSubject, sharedText, url);
                if (html.isEmpty()) {
                    Recipe linkOnly = new Recipe();
                    linkOnly.sourceName = RecipeParser.hostOf(url);
                    linkOnly.title = sharedTitle.isEmpty() ? linkOnly.sourceName : sharedTitle;
                    linkOnly.sourceUrl = url;
                    int st = Fetcher.lastStatus;
                    linkOnly.parseNote = "Couldn't fetch this page"
                        + (st > 0 ? " (HTTP " + st + (st == 403 || st == 401 || st == 429
                            ? " — the site blocks automated fetching" : "") + ")" : "")
                        + " — link saved. Tap RETRY FETCH to try again, or open the original.";
                    r = linkOnly;
                } else {
                    r = RecipeParser.parse(html, url);
                    if (!sharedTitle.isEmpty()
                            && (r.title.isEmpty() || r.title.equalsIgnoreCase(r.sourceName)))
                        r.title = sharedTitle;
                }
            }
            Recipe before = null;
            for (Recipe e : store.recipes) if (e.sourceUrl.equals(url)) before = e;
            existed = before != null;
            final Recipe saved = store.addOrUpdate(r);
            Fetcher.log("import " + url + " title=" + saved.title + " ing=" + saved.ingredients.size()
                    + " steps=" + saved.instructions.size() + " existed=" + existed);
            ui.post(new Runnable() { public void run() {
                dlg.dismiss();
                toast(existed ? "Updated existing recipe" :
                        !saved.platform.isEmpty() ? saved.platform + " video saved" :
                        (saved.ingredients.isEmpty() ? "Link saved (couldn't parse)" : "Recipe saved"));
                if (openAfter) { openId = saved.id; scaleFactor = 1.0; checkedIng.clear(); showDetail(saved.id); }
                else showLibrary();
            }});
        }}).start();
    }

    // ---------- Library ----------
    void showLibrary() {
        openId = null;
        LinearLayout root = col();
        root.setBackgroundColor(CREAM);
        root.addView(header("RECIPE BOX", true));
        LinearLayout pad = col(); pad.setPadding(dp(16), dp(8), dp(16), dp(16));

        EditText search = new EditText(this);
        search.setHint("Search recipes, ingredients…");
        search.setText(query);
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) { query = e.toString(); refreshList(); }
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
        });
        pad.addView(search);

        LinearLayout chips = row();
        for (final String f : new String[]{"All", "Favorites", "Recent"}) {
            Button c = chip(f, f.equals(filter));
            c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { filter = f; showLibrary(); } });
            chips.addView(c);
        }
        Button sortBtn = chip("Sort: " + sort, false);
        sortBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            sort = sort.equals("Recent") ? "A-Z" : sort.equals("A-Z") ? "Most cooked" : "Recent";
            showLibrary();
        }});
        chips.addView(sortBtn);
        pad.addView(chips);

        LinearLayout addRow = row();
        Button addUrl = bigBtn("+ Paste link", ORANGE);
        addUrl.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pasteLinkDialog(); } });
        Button addManual = bigBtn("+ Manual recipe", AVOCADO);
        addManual.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { manualDialog(null); } });
        addRow.addView(addUrl, weight()); addRow.addView(addManual, weight());
        pad.addView(addRow);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = col();
        list.setTag("list");
        sv.addView(list);
        pad.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(pad, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        refreshList();
    }

    void refreshList() {
        View v = getWindow().getDecorView().findViewWithTag("list");
        if (!(v instanceof LinearLayout)) return;
        LinearLayout list = (LinearLayout) v;
        list.removeAllViews();
        List<Recipe> items = new ArrayList<Recipe>();
        String q = query.toLowerCase(Locale.US).trim();
        for (Recipe r : store.recipes) {
            if (filter.equals("Favorites") && !r.favorite) continue;
            if (!q.isEmpty()) {
                String hay = (r.title + " " + r.platform + " " + r.author + " " + r.keywords + " " + r.category + " " + r.cuisine + " "
                        + join(r.ingredients)).toLowerCase(Locale.US);
                if (!hay.contains(q)) continue;
            }
            items.add(r);
        }
        if (filter.equals("Recent") || sort.equals("Recent"))
            Collections.sort(items, new Comparator<Recipe>() { public int compare(Recipe a, Recipe b) {
                return Long.compare(b.savedDate, a.savedDate); }});
        if (sort.equals("A-Z"))
            Collections.sort(items, new Comparator<Recipe>() { public int compare(Recipe a, Recipe b) {
                return a.title.compareToIgnoreCase(b.title); }});
        if (sort.equals("Most cooked"))
            Collections.sort(items, new Comparator<Recipe>() { public int compare(Recipe a, Recipe b) {
                return b.cookedCount - a.cookedCount; }});
        if (items.isEmpty()) {
            TextView t = text(store.recipes.isEmpty()
                    ? "No recipes yet.\n\nShare a recipe link from Chrome, TikTok, YouTube or Instagram\n→ Save to Recipe Box, or tap + Paste link."
                    : "Nothing matches.", 16, MUTED);
            t.setPadding(dp(8), dp(24), dp(8), dp(24));
            list.addView(t);
            return;
        }
        for (final Recipe r : items) list.addView(recipeCard(r));
    }

    View recipeCard(final Recipe r) {
        LinearLayout card = row();
        card.setBackground(round(CARD, 14));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(6), 0, dp(6));
        card.setLayoutParams(lp);
        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(84)));
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        loadImage(iv, r);
        card.addView(iv);
        LinearLayout txt = col();
        txt.setPadding(dp(12), 0, 0, 0);
        txt.addView(text((r.favorite ? "★ " : "") + r.title, 18, INK, true));
        String meta = r.metaLine();
        if (!meta.isEmpty()) txt.addView(text(meta, 14, MUTED));
        if (!r.summary.isEmpty()) {
            TextView s = text(r.summary, 14, INK);
            s.setMaxLines(2);
            txt.addView(s);
        }
        String sub = (r.platform.isEmpty() ? r.sourceName : "▶ " + r.platform
                + (r.author.isEmpty() ? "" : " · " + r.author))
                + (r.cookedCount > 0 ? " · cooked " + r.cookedCount + "×" : "");
        if (!sub.trim().isEmpty()) txt.addView(text(sub, 13, MUTED));
        card.addView(txt, weight());
        card.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            openId = r.id; scaleFactor = 1.0; checkedIng.clear(); showDetail(r.id);
        }});
        return card;
    }

    // ---------- Detail ----------
    void showDetail(String id) {
        final Recipe r = store.byId(id);
        if (r == null) { showLibrary(); return; }
        LinearLayout root = col();
        root.setBackgroundColor(CREAM);
        root.addView(header("RECIPE CARD", false));
        ScrollView sv = new ScrollView(this);
        LinearLayout pad = col();
        pad.setPadding(dp(16), dp(8), dp(16), dp(24));

        FrameLayout heroWrap = new FrameLayout(this);
        heroWrap.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(220)));
        ImageView hero = new ImageView(this);
        hero.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        loadImage(hero, r);
        heroWrap.addView(hero);
        if (!r.platform.isEmpty()) {
            TextView playBadge = text("▶", 44, Color.WHITE, true);
            playBadge.setGravity(Gravity.CENTER);
            playBadge.setBackground(round(0xAA000000, 40));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER);
            playBadge.setLayoutParams(blp);
            heroWrap.addView(playBadge);
            heroWrap.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openUrl(r.sourceUrl); }});
        }
        pad.addView(heroWrap);
        pad.addView(text(r.title, 26, INK, true));
        String by = (r.author.isEmpty() ? "" : "by " + r.author + " · ") + r.sourceName;
        if (!by.trim().isEmpty()) pad.addView(text(by, 14, MUTED));
        if (!r.summary.isEmpty()) pad.addView(text(r.summary, 16, INK));
        String meta = r.metaLine();
        if (!meta.isEmpty()) pad.addView(text(meta, 15, ORANGE, true));
        String times = "";
        if (!r.prepTime.isEmpty()) times += "Prep " + RecipeParser.normalizeTimeText(r.prepTime) + "  ";
        if (!r.cookTime.isEmpty()) times += "Cook " + RecipeParser.normalizeTimeText(r.cookTime) + "  ";
        if (!r.totalTime.isEmpty()) times += "Total " + RecipeParser.normalizeTimeText(r.totalTime);
        if (!times.isEmpty()) pad.addView(text(times.trim(), 15, INK));
        if (!r.category.isEmpty() || !r.cuisine.isEmpty())
            pad.addView(text((r.category + " " + r.cuisine).trim(), 14, MUTED));
        if (!r.nutrition.isEmpty()) pad.addView(text(r.nutrition, 14, MUTED));
        if (!r.parseNote.isEmpty()) pad.addView(text("⚠ " + r.parseNote, 14, ORANGE));
        if (r.platform.isEmpty() && !r.sourceUrl.isEmpty()
                && r.ingredients.isEmpty() && r.instructions.isEmpty()) {
            Button retry = bigBtn("↻  RETRY FETCH", ORANGE);
            retry.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                importUrl(r.sourceUrl, true, r.title, r.title);
            }});
            pad.addView(retry);
        }
        if (!r.platform.isEmpty() && !r.sourceUrl.isEmpty()) {
            Button play = bigBtn("▶  PLAY VIDEO on " + r.platform, ORANGE);
            play.setTextSize(18);
            play.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openUrl(r.sourceUrl); }});
            pad.addView(play);
        }

        LinearLayout actions = row();
        Button fav = chip(r.favorite ? "★ Favorite" : "☆ Favorite", r.favorite);
        fav.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            r.favorite = !r.favorite; store.save(); showDetail(r.id); }});
        Button cooked = chip("✓ Mark cooked" + (r.cookedCount > 0 ? " (" + r.cookedCount + ")" : ""), false);
        cooked.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            r.cookedCount++; r.lastCooked = System.currentTimeMillis(); store.save();
            toast("Cooked " + r.cookedCount + "× — nice"); showDetail(r.id); }});
        actions.addView(fav); actions.addView(cooked);
        pad.addView(actions);

        pad.addView(section("INGREDIENTS"));
        LinearLayout scaler = row();
        scaler.addView(text("Scale: ", 15, INK, true));
        final double[] factors = {0.5, 1, 2, 3};
        final String[] labels = {"½×", "1×", "2×", "3×"};
        for (int i = 0; i < factors.length; i++) {
            final double f = factors[i];
            Button b = chip(labels[i], scaleFactor == f);
            b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                scaleFactor = f; showDetail(r.id); }});
            scaler.addView(b);
        }
        pad.addView(scaler);
        if (r.ingredients.isEmpty()) pad.addView(text("No ingredients parsed.", 15, MUTED));
        for (int i = 0; i < r.ingredients.size(); i++) {
            final int idx = i;
            final TextView t = text((checkedIng.contains(idx) ? "☑ " : "☐ ")
                    + Scaler.scale(RecipeParser.cleanLine(r.ingredients.get(i)), scaleFactor), 16, INK);
            t.setPadding(dp(4), dp(7), dp(4), dp(7));
            if (checkedIng.contains(idx)) t.setTextColor(MUTED);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (checkedIng.contains(idx)) checkedIng.remove(idx); else checkedIng.add(idx);
                showDetail(r.id);
            }});
            pad.addView(t);
        }

        // Fridge Sheet actions (optional connection; see fridgeSettingsDialog)
        if (r.ingredients.isEmpty()) {
            Button shopOff = bigBtn("ADD TO SHOPPING LIST", 0xFFB9A88F);
            shopOff.setEnabled(false);
            pad.addView(shopOff);
            pad.addView(text("No ingredients on this card, so there's nothing to add — "
                    + "add ingredients via Edit below and this button turns on.", 14, MUTED));
        } else {
            Button shop = bigBtn("ADD TO SHOPPING LIST", AVOCADO);
            shop.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { addToShoppingDialog(r); }});
            pad.addView(shop);
        }
        Button plan = bigBtn("PLAN DINNER", ORANGE);
        plan.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { planDinnerDialog(r); }});
        pad.addView(plan);

        pad.addView(section("INSTRUCTIONS"));
        if (r.instructions.isEmpty()) pad.addView(text("No instructions parsed.", 15, MUTED));
        int step = 1;
        for (String s : r.instructions) {
            if (s.startsWith("—")) {
                pad.addView(text(s, 16, ORANGE, true));
            } else {
                TextView t = text(step + ".  " + RecipeParser.cleanStep(s), 16, INK);
                t.setPadding(dp(4), dp(6), dp(4), dp(6));
                pad.addView(t);
                step++;
            }
        }

        pad.addView(section("NOTES"));
        final EditText notes = new EditText(this);
        notes.setText(r.notes);
        notes.setHint("Your tweaks, substitutions, verdict…");
        notes.setMinLines(2);
        pad.addView(notes);
        Button saveNotes = bigBtn("Save notes", AVOCADO);
        saveNotes.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            r.notes = notes.getText().toString(); store.save(); toast("Notes saved"); }});
        pad.addView(saveNotes);

        LinearLayout row2 = row();
        if (!r.sourceUrl.isEmpty()) {
            Button open = bigBtn(r.platform.isEmpty() ? "Open original" : "Open in " + r.platform, ORANGE);
            open.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openUrl(r.sourceUrl); }});
            row2.addView(open, weight());
        }
        Button share = bigBtn("Share card", GOLD);
        share.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, r.title);
            i.putExtra(Intent.EXTRA_TEXT, r.formattedText());
            startActivity(Intent.createChooser(i, "Share recipe"));
        }});
        row2.addView(share, weight());
        pad.addView(row2);

        LinearLayout row3 = row();
        Button edit = chip("Edit", false);
        edit.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { manualDialog(r); }});
        Button del = chip("Delete", false);
        del.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            new AlertDialog.Builder(MainActivity.this).setTitle("Delete recipe?")
                .setMessage(r.title)
                .setPositiveButton("Delete", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        store.delete(r.id); showLibrary(); toast("Deleted"); }})
                .setNegativeButton("Cancel", null).show();
        }});
        row3.addView(edit); row3.addView(del);
        pad.addView(row3);
        if (r.lastCooked > 0)
            pad.addView(text("Last cooked " + new SimpleDateFormat("MMM d, yyyy", Locale.US).format(new Date(r.lastCooked)), 13, MUTED));

        sv.addView(pad);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    @Override public void onBackPressed() {
        if (openId != null) showLibrary();
        else super.onBackPressed();
    }

    void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { toast("Couldn't open link"); }
    }

    // ---------- Fridge Sheet (optional shopping/dinner connection) ----------
    // Same Apps Script /exec URL + token as Fridge Hub Settings, stored in
    // SharedPreferences on this phone only. Never logged or hardcoded.
    SharedPreferences fridgePrefs() { return getSharedPreferences("recipebox", MODE_PRIVATE); }
    String fridgeUrl() { return fridgePrefs().getString("fridge_url", ""); }
    String fridgeToken() { return fridgePrefs().getString("fridge_token", ""); }
    boolean fridgeConfigured() { return FridgeSheet.isConfigured(fridgeUrl(), fridgeToken()); }

    AlertDialog progressDialog(String title, String msg) {
        return new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                .setCancelable(false).show();
    }

    void resultDialog(String title, String msg) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                .setPositiveButton("OK", null).show();
    }

    void notConfiguredDialog(final String what) {
        new AlertDialog.Builder(this)
                .setTitle("Fridge Sheet not connected")
                .setMessage(what + " needs the optional Fridge Sheet connection — the same "
                        + "Apps Script URL and token you entered in Fridge Hub Settings on "
                        + "the fridge tablet.\n\nRecipe Box works fully without it; connect "
                        + "once here and ingredients/dinners go straight to the shared list "
                        + "everyone with the Sheet sees.")
                .setPositiveButton("Open Fridge settings", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { fridgeSettingsDialog(); }})
                .setNegativeButton("Not now", null).show();
    }

    void fridgeSettingsDialog() {
        LinearLayout form = col();
        form.setPadding(dp(16), dp(8), dp(16), dp(8));
        form.addView(text("Optional. Paste the same Apps Script /exec URL and token you "
                + "put in Fridge Hub Settings on the fridge tablet. Then a recipe card can "
                + "send its ingredients to the shared shopping list and put itself on the "
                + "dinner plan. Recipe Box works fully without this.", 15, INK));
        form.addView(text("Apps Script URL", 14, MUTED, true));
        final EditText urlIn = new EditText(this);
        urlIn.setHint("https://script.google.com/macros/s/…/exec");
        urlIn.setSingleLine(true);
        urlIn.setText(fridgeUrl());
        form.addView(urlIn);
        form.addView(text("Token (same secret word as Fridge Hub)", 14, MUTED, true));
        final EditText tokenIn = new EditText(this);
        tokenIn.setHint("your secret word");
        tokenIn.setSingleLine(true);
        tokenIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenIn.setText(fridgeToken());
        form.addView(tokenIn);
        final TextView status = text(fridgeConfigured()
                ? "Connected settings are saved on this phone. TEST CONNECTION re-checks them."
                : "Not connected yet.", 14, MUTED);
        form.addView(status);

        LinearLayout row = row();
        Button test = bigBtn("TEST CONNECTION", ORANGE);
        Button save = bigBtn("SAVE", AVOCADO);
        row.addView(test, weight()); row.addView(save, weight());
        form.addView(row);
        if (fridgeConfigured() || !fridgeUrl().isEmpty()) {
            Button clear = chip("Disconnect (forget URL + token)", false);
            clear.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                fridgePrefs().edit().remove("fridge_url").remove("fridge_token").apply();
                urlIn.setText(""); tokenIn.setText("");
                status.setText("Disconnected. The fridge tablet and Sheet are untouched.");
                status.setTextColor(MUTED);
            }});
            form.addView(clear);
        }

        test.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            final String url;
            final String token = tokenIn.getText().toString().trim();
            try {
                url = FridgeSheet.normalizeUrl(urlIn.getText().toString());
                if (token.isEmpty()) throw new Exception("Enter the token too — the same secret word as in Fridge Hub Settings");
            } catch (Exception e) {
                status.setText(e.getMessage()); status.setTextColor(ORANGE); return;
            }
            status.setText("Testing connection…"); status.setTextColor(MUTED);
            new Thread(new Runnable() { public void run() {
                try {
                    final FridgeSheet.Data data = FridgeSheet.getData(url, token);
                    Fetcher.log("fridge test ok shopping=" + data.shopping.size()
                            + " dinnerDays=" + data.dinnerDaysSet());
                    ui.post(new Runnable() { public void run() {
                        if (isFinishing()) return;
                        // A passing test saves, so there's no test-works-but-
                        // forgot-to-save trap.
                        fridgePrefs().edit().putString("fridge_url", url)
                                .putString("fridge_token", token).apply();
                        urlIn.setText(url);
                        status.setText("Connected ✓ — " + data.shopping.size()
                                + " shopping item(s) on the list (" + data.uncheckedCount()
                                + " still to buy), dinner planned for " + data.dinnerDaysSet()
                                + " of 7 days. Settings saved.");
                        status.setTextColor(AVOCADO);
                    }});
                } catch (final Exception e) {
                    ui.post(new Runnable() { public void run() {
                        if (isFinishing()) return;
                        status.setText("Couldn't connect: " + e.getMessage()
                                + "\nNothing was saved — fix it and test again, or tap SAVE "
                                + "to keep what you typed.");
                        status.setTextColor(ORANGE);
                    }});
                }
            }}).start();
        }});

        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            String rawUrl = urlIn.getText().toString().trim();
            String token = tokenIn.getText().toString().trim();
            if (rawUrl.isEmpty() && token.isEmpty()) {
                fridgePrefs().edit().remove("fridge_url").remove("fridge_token").apply();
                status.setText("Connection cleared."); status.setTextColor(MUTED);
                toast("Fridge Sheet connection cleared");
                return;
            }
            try {
                String url = FridgeSheet.normalizeUrl(rawUrl);
                if (token.isEmpty()) throw new Exception("Enter the token too — the same secret word as in Fridge Hub Settings");
                fridgePrefs().edit().putString("fridge_url", url)
                        .putString("fridge_token", token).apply();
                urlIn.setText(url);
                status.setText("Saved. Tap TEST CONNECTION to verify it reaches the Sheet.");
                status.setTextColor(AVOCADO);
                toast("Fridge settings saved");
            } catch (Exception e) {
                status.setText(e.getMessage()); status.setTextColor(ORANGE);
            }
        }});

        ScrollView sv = new ScrollView(this); sv.addView(form);
        new AlertDialog.Builder(this).setTitle("Fridge Sheet connection").setView(sv)
                .setNegativeButton("Close", null).show();
    }

    String scaleLabel() {
        if (scaleFactor == 0.5) return "½×";
        if (scaleFactor == 2) return "2×";
        if (scaleFactor == 3) return "3×";
        return "1×";
    }

    void addToShoppingDialog(final Recipe r) {
        if (!fridgeConfigured()) { notConfiguredDialog("Adding ingredients to the shopping list"); return; }
        final List<String> scaled = new ArrayList<String>();
        for (String ing : r.ingredients) {
            String s = Scaler.scale(ing, scaleFactor).trim();
            if (!s.isEmpty()) scaled.add(s);
        }
        if (scaled.isEmpty()) { toast("No ingredients on this card"); return; }
        final CharSequence[] items = scaled.toArray(new CharSequence[0]);
        final boolean[] checked = new boolean[scaled.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = true;
        new AlertDialog.Builder(this)
                .setTitle("Add to shopping list" + (scaleFactor == 1.0 ? "" : " (" + scaleLabel() + ")"))
                .setMessage("Uncheck anything you already have. Items already on the "
                        + "fridge list are skipped automatically.")
                .setMultiChoiceItems(items, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    public void onClick(DialogInterface d, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }})
                .setPositiveButton("Add selected", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        List<String> selected = new ArrayList<String>();
                        for (int i = 0; i < scaled.size(); i++)
                            if (checked[i]) selected.add(scaled.get(i));
                        if (selected.isEmpty()) toast("Nothing selected — nothing added");
                        else runAddToShopping(selected);
                    }})
                .setNegativeButton("Cancel", null).show();
    }

    void runAddToShopping(final List<String> selected) {
        final String url = fridgeUrl(), token = fridgeToken();
        final AlertDialog prog = progressDialog("Adding to shopping list…",
                "Checking what's already on the fridge list…");
        new Thread(new Runnable() { public void run() {
            final FridgeSheet.Partition part;
            try {
                FridgeSheet.Data data = FridgeSheet.getData(url, token);
                part = FridgeSheet.partition(selected, data.uncheckedTitles());
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    prog.dismiss();
                    resultDialog("Shopping list", "Nothing was added — couldn't check the "
                            + "current list first.\n\n" + e.getMessage());
                }});
                return;
            }
            int added = 0;
            String failure = null;
            for (int i = 0; i < part.toAdd.size(); i++) {
                final int n = i + 1, total = part.toAdd.size();
                ui.post(new Runnable() { public void run() {
                    if (!isFinishing()) prog.setMessage("Adding " + n + " of " + total + "…");
                }});
                try {
                    FridgeSheet.addItem(url, token, part.toAdd.get(i), "Recipe Box");
                    added++;
                } catch (Exception e) {
                    // Stop at the first failure: if the connection or token
                    // is broken, retrying every remaining item just stacks
                    // up timeouts. What's already added stays added.
                    failure = e.getMessage();
                    break;
                }
            }
            final int fAdded = added;
            final String fFailure = failure;
            Fetcher.log("fridge add selected=" + selected.size() + " added=" + fAdded
                    + " skipped=" + part.skipped.size() + " failed=" + (fFailure != null));
            ui.post(new Runnable() { public void run() {
                prog.dismiss();
                StringBuilder msg = new StringBuilder();
                if (fFailure == null) {
                    msg.append("Added ").append(fAdded).append(" item(s) to the fridge shopping list");
                    if (!part.skipped.isEmpty())
                        msg.append(", skipped ").append(part.skipped.size()).append(" already on list");
                    msg.append(".");
                    if (fAdded == 0 && !part.skipped.isEmpty())
                        msg.append("\n\nEverything selected was already there.");
                } else {
                    msg.append("Added ").append(fAdded).append(" of ").append(part.toAdd.size())
                            .append(" item(s), then hit a problem:\n\n").append(fFailure)
                            .append("\n\nThe remaining ").append(part.toAdd.size() - fAdded)
                            .append(" weren't tried. Tap ADD TO SHOPPING LIST again to retry — "
                                    + "items that made it will be skipped as already on list.");
                    if (!part.skipped.isEmpty())
                        msg.append("\n(Skipped ").append(part.skipped.size())
                                .append(" that were already on list.)");
                }
                resultDialog("Shopping list", msg.toString());
            }});
        }}).start();
    }

    void planDinnerDialog(final Recipe r) {
        if (!fridgeConfigured()) { notConfiguredDialog("Planning dinner"); return; }
        if (r.title == null || r.title.trim().isEmpty()) { toast("This card has no title to plan"); return; }
        new AlertDialog.Builder(this)
                .setTitle("Plan dinner — which day?")
                .setItems(FridgeSheet.DAY_NAMES, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        fetchAndPlanDinner(r, which);
                    }})
                .setNegativeButton("Cancel", null).show();
    }

    void fetchAndPlanDinner(final Recipe r, final int dayIdx) {
        final String url = fridgeUrl(), token = fridgeToken();
        final String title = r.title.trim();
        final AlertDialog prog = progressDialog("Checking the dinner plan…",
                "Seeing what's on the fridge for " + FridgeSheet.DAY_NAMES[dayIdx] + "…");
        new Thread(new Runnable() { public void run() {
            try {
                final FridgeSheet.Data data = FridgeSheet.getData(url, token);
                ui.post(new Runnable() { public void run() {
                    prog.dismiss();
                    if (isFinishing()) return;
                    String existing = data.dinner[dayIdx];
                    if (existing.equalsIgnoreCase(title)) {
                        resultDialog("Dinner plan", "\"" + title + "\" is already planned for "
                                + FridgeSheet.DAY_NAMES[dayIdx] + ". Nothing changed.");
                    } else if (!existing.isEmpty()) {
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle(FridgeSheet.DAY_NAMES[dayIdx] + " already planned")
                                .setMessage("\"" + existing + "\" is on the fridge for "
                                        + FridgeSheet.DAY_NAMES[dayIdx] + ".\n\nReplace it with \""
                                        + title + "\"?")
                                .setPositiveButton("Replace", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) {
                                        doSetDinner(r, dayIdx);
                                    }})
                                .setNegativeButton("Keep existing", null).show();
                    } else {
                        doSetDinner(r, dayIdx);
                    }
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    prog.dismiss();
                    resultDialog("Dinner plan", "Couldn't check the current dinner plan, so "
                            + "nothing was changed.\n\n" + e.getMessage());
                }});
            }
        }}).start();
    }

    void doSetDinner(final Recipe r, final int dayIdx) {
        final String url = fridgeUrl(), token = fridgeToken();
        final String title = r.title.trim();
        final AlertDialog prog = progressDialog("Setting dinner…",
                FridgeSheet.DAY_NAMES[dayIdx] + ": " + title);
        new Thread(new Runnable() { public void run() {
            try {
                FridgeSheet.setDinner(url, token, dayIdx, title);
                Fetcher.log("fridge dinner set day=" + FridgeSheet.DAYS[dayIdx]);
                ui.post(new Runnable() { public void run() {
                    prog.dismiss();
                    resultDialog("Dinner plan", "✓ " + FridgeSheet.DAY_NAMES[dayIdx]
                            + " dinner set to \"" + title + "\" — it'll show on the fridge.");
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    prog.dismiss();
                    resultDialog("Dinner plan", "Couldn't set " + FridgeSheet.DAY_NAMES[dayIdx]
                            + " dinner — nothing was changed.\n\n" + e.getMessage());
                }});
            }
        }}).start();
    }

    // ---------- dialogs ----------
    void pasteLinkDialog() {
        final EditText in = new EditText(this);
        in.setHint("https://…");
        new AlertDialog.Builder(this).setTitle("Save recipe from link").setView(in)
            .setPositiveButton("Save", new android.content.DialogInterface.OnClickListener() {
                public void onClick(android.content.DialogInterface d, int w) {
                    String url = RecipeParser.extractUrl(in.getText().toString());
                    if (url.isEmpty()) toast("That doesn't look like a link");
                    else importUrl(url, true, "");
                }})
            .setNegativeButton("Cancel", null).show();
    }

    void manualDialog(final Recipe existing) {
        LinearLayout form = col();
        form.setPadding(dp(16), dp(8), dp(16), dp(8));
        final EditText title = field(form, "Title", existing == null ? "" : existing.title);
        final EditText ing = field(form, "Ingredients (one per line)",
                existing == null ? "" : joinLines(existing.ingredients));
        ing.setMinLines(5);
        final EditText ins = field(form, "Instructions (one step per line)",
                existing == null ? "" : joinLines(existing.instructions));
        ins.setMinLines(5);
        final EditText src = field(form, "Source link (optional)",
                existing == null ? "" : existing.sourceUrl);
        ScrollView sv = new ScrollView(this); sv.addView(form);
        new AlertDialog.Builder(this)
            .setTitle(existing == null ? "Manual recipe" : "Edit recipe").setView(sv)
            .setPositiveButton("Save", new android.content.DialogInterface.OnClickListener() {
                public void onClick(android.content.DialogInterface d, int w) {
                    Recipe r = existing == null ? new Recipe() : existing;
                    r.title = title.getText().toString().trim();
                    if (r.title.isEmpty()) r.title = "Untitled recipe";
                    r.ingredients = splitLines(ing.getText().toString());
                    r.instructions = splitLines(ins.getText().toString());
                    r.sourceUrl = src.getText().toString().trim();
                    String plat = VideoImport.detectPlatform(r.sourceUrl);
                    if (!plat.isEmpty()) r.platform = plat;
                    r.sourceName = r.platform.isEmpty() ? RecipeParser.hostOf(r.sourceUrl) : r.platform;
                    r.summary = RecipeParser.summarize(r);
                    store.addOrUpdate(r);
                    openId = r.id; showDetail(r.id);
                }})
            .setNegativeButton("Cancel", null).show();
    }

    EditText field(LinearLayout parent, String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setText(value);
        parent.addView(e);
        return e;
    }

    // ---------- images ----------
    void loadImage(final ImageView iv, final Recipe r) {
        iv.setBackgroundColor(0xFFF3DFC2);
        if (r.imageUrl == null || r.imageUrl.isEmpty()) return;
        final File cache = new File(getCacheDir(), "img_" + md5(r.imageUrl) + ".bin");
        new Thread(new Runnable() { public void run() {
            Bitmap bmp = null;
            try {
                if (cache.exists()) bmp = BitmapFactory.decodeFile(cache.getAbsolutePath());
                if (bmp == null) {
                    byte[] data = Fetcher.fetchBytes(r.imageUrl);
                    if (data != null) {
                        FileOutputStream o = new FileOutputStream(cache);
                        o.write(data); o.close();
                        bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                    }
                }
            } catch (Exception ignored) {}
            final Bitmap fb = bmp;
            if (fb != null) ui.post(new Runnable() { public void run() { iv.setImageBitmap(fb); }});
        }}).start();
    }

    static String md5(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) { return String.valueOf(s.hashCode()); }
    }

    // ---------- ui helpers ----------
    LinearLayout header(String title, boolean library) {
        LinearLayout h = row();
        h.setBackgroundColor(INK);
        h.setPadding(dp(16), dp(14), dp(16), dp(14));
        h.setGravity(Gravity.CENTER_VERTICAL);
        if (!library) {
            Button back = new Button(this);
            back.setText("‹ Library");
            back.setTextColor(Color.WHITE);
            back.setBackgroundColor(0x00000000);
            back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLibrary(); }});
            h.addView(back);
        }
        TextView t = text(title, 20, GOLD, true);
        h.addView(t, weight());
        if (library) {
            Button fridge = new Button(this);
            fridge.setText("Fridge");
            fridge.setTextColor(Color.WHITE);
            fridge.setBackgroundColor(0x00000000);
            fridge.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { fridgeSettingsDialog(); }});
            h.addView(fridge);
            Button log = new Button(this);
            log.setText("Log");
            log.setTextColor(Color.WHITE);
            log.setBackgroundColor(0x00000000);
            log.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { exportLog(); }});
            h.addView(log);
        }
        return h;
    }

    void exportLog() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Recipe Box log");
        i.putExtra(Intent.EXTRA_TEXT, Fetcher.LOG.toString());
        startActivity(Intent.createChooser(i, "Export log"));
    }

    TextView section(String s) {
        TextView t = text(s, 15, ORANGE, true);
        t.setPadding(0, dp(18), 0, dp(6));
        return t;
    }

    Button chip(String label, boolean active) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(active ? Color.WHITE : INK);
        b.setBackground(round(active ? ORANGE : 0xFFF3DFC2, 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(3), dp(6), dp(3), dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    Button bigBtn(String label, int color) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(color, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(3), dp(6), dp(3), dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); return l; }
    LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }

    TextView text(String s, int sp, int color) { return text(s, sp, color, false); }
    TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    static String join(List<String> l) { StringBuilder b = new StringBuilder(); for (String s : l) b.append(s).append(" "); return b.toString(); }
    static String joinLines(List<String> l) { StringBuilder b = new StringBuilder(); for (String s : l) b.append(s).append("\n"); return b.toString().trim(); }
    static List<String> splitLines(String s) {
        List<String> out = new ArrayList<String>();
        for (String p : s.split("\\n")) { p = RecipeParser.cleanLine(p); if (!p.isEmpty()) out.add(p); }
        return out;
    }
}
