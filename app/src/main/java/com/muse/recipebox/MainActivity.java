package com.muse.recipebox;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import org.json.JSONObject;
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
    // ---- Design system (v1.7.0): refined vintage cookbook ----
    // Palette: cover red / dark red, cream page, brown-black ink, gold foil.
    // Contrast (WCAG, on PAGE #FFFCF2): INK 15.3:1, DARKRED 8.6:1,
    // MUTED 6.2:1 (5.1:1 on TANLIGHT), RED 5.7:1, white on RED 5.8:1 —
    // every text color clears AA for small text on every surface it sits
    // on. GOLD/TAN/BORDER/HAIR are decorative only (rules, borders, dots),
    // never text. Type scale: display 28 / card title 18 / body 16 /
    // secondary 14 / caption 13 / section 14 condensed letterspaced.
    // Spacing on an 8dp grid (4dp half-steps); primary buttons 52dp tall,
    // chips and header buttons >=44dp, list rows >=48dp.
    static final int CREAM = 0xFFFFF8E7, PAGE = 0xFFFFFCF2, INK = 0xFF2B2118,
            RED = 0xFFC1272D, DARKRED = 0xFF8F1D22, GOLD = 0xFFC99700,
            TAN = 0xFFD9B36A, TANLIGHT = 0xFFF3E5C8, CARD = 0xFFFFFCF2,
            MUTED = 0xFF6E5D49, BORDER = 0xFFC8A15C, HAIR = 0xFFE7D9BC,
            CREAMGOLD = 0xFFFFE9B8, PILLFILL = 0xFFF6D9D9,
            SUCCESS = 0xFF4E6B2F, PRESSEDPAGE = 0xFFF7ECD2;
    // legacy names kept so flow code below reads the same; both now map to cover red
    static final int ORANGE = RED, AVOCADO = RED;
    boolean fridgeShowChecked = false; // Fridge viewer: done items hidden until asked
    static final int REQ_BACKUP = 4101, REQ_RESTORE = 4102; // SAF picker request codes
    static final int REQ_SCAN = 4103, REQ_CAMERA = 4104; // setup QR scan (v1.8.0)
    TextView lastBackupView; // Settings "Last backup:" line, updated after a backup
    AlertDialog importDialog; // IMPORT SETUP, kept so scan/permission results can update it
    TextView importStatusView;
    Typeface scriptFace, displayFace;
    Typeface script() {
        if (scriptFace == null) {
            try { scriptFace = Typeface.createFromAsset(getAssets(), "fonts/Pacifico-Regular.ttf"); }
            catch (Exception e) { scriptFace = Typeface.create("cursive", Typeface.NORMAL); }
        }
        return scriptFace;
    }
    Typeface display() {
        if (displayFace == null) {
            try { displayFace = Typeface.createFromAsset(getAssets(), "fonts/PlayfairDisplay-Bold.ttf"); }
            catch (Exception e) { displayFace = Typeface.create("serif", Typeface.BOLD); }
        }
        return displayFace;
    }
    static Typeface serif(boolean bold) { return Typeface.create("serif", bold ? Typeface.BOLD : Typeface.NORMAL); }
    static Typeface condensed() { return Typeface.create("sans-serif-condensed", Typeface.BOLD); }
    Store store;
    Handler ui = new Handler(Looper.getMainLooper());
    String filter = "All", query = "", sort = "Recent";
    String categoryFilter = Categories.ALL; // v1.6.0 library browse
    ScrollView detailSv; String detailId = null; // scroll preservation
    String openId = null;
    boolean keepAwake = false; // v1.8.2 card-page screen-on toggle
    double scaleFactor = 1.0;
    // Shared sync (v1.5.0)
    public static final String EXTRA_RECIPE_ID = "recipe_id";
    String syncStatus = "";
    TextView syncStatusView;
    boolean syncing = false;
    boolean syncAgain = false;
    boolean namePromptShown = false;
    int syncFailures = 0;
    String pendingOpenId = null;
    final Runnable debouncedSync = new Runnable() {
        public void run() { maybeSync("change", false); }
    };
    final Runnable retrySync = new Runnable() {
        public void run() { maybeSync("retry", false); }
    };
    Set<Integer> checkedIng = new HashSet<Integer>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        store.currentOwner = yourName();
        handleIntent(getIntent());
        if (openId == null) showLibrary();
        // Launch sync (deep-link handling syncs itself when the card is
        // missing; a second request just coalesces into syncAgain).
        maybeSync("launch", false);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    String yourName() {
        return fridgePrefs().getString("your_name", "").trim();
    }

    void handleIntent(Intent i) {
        if (i == null) return;
        // Deep link from Fridge Hub dinner: extra "recipe_id" (aliases
        // "recipeId" / fully-qualified) or recipebox://recipe/<uuid>.
        String deepId = i.getStringExtra(EXTRA_RECIPE_ID);
        if (deepId == null) deepId = i.getStringExtra("recipeId");
        if (deepId == null)
            deepId = i.getStringExtra("com.muse.recipebox.RECIPE_ID");
        if ((deepId == null || deepId.trim().isEmpty())
                && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null
                && "recipebox".equals(i.getData().getScheme())) {
            deepId = i.getData().getLastPathSegment();
        }
        if (deepId != null && !deepId.trim().isEmpty()) {
            openRecipeById(deepId.trim());
            return;
        }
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
            scheduleSync();
        }
    }

    void importUrl(final String url, final boolean openAfter, final String sharedText) {
        importUrl(url, openAfter, sharedText, null);
    }

    void importUrl(final String url, final boolean openAfter, final String sharedText, final String sharedSubject) {
        final String platform = VideoImport.detectPlatform(url);
        final AlertDialog dlg = showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                .setTitle(platform.isEmpty() ? "Saving recipe…" : "Saving " + platform + " video…")
                .setMessage("Fetching the page and building your card…\n\n" + url)
                .setCancelable(false));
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
            store.currentOwner = yourName();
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
                scheduleSync();
            }});
        }}).start();
    }

    // ---------- Library ----------
    void showLibrary() {
        openId = null;
        // Keep-awake is a card-page cooking aid only: leaving the card
        // releases it, so the library/menu sleeps normally.
        keepAwake = false;
        applyKeepAwake();
        detailSv = null; detailId = null;
        LinearLayout root = col();
        root.setBackgroundColor(CREAM);
        root.addView(header("RECIPE BOX", true));
        LinearLayout pad = col(); pad.setPadding(dp(16), dp(12), dp(16), dp(8));

        EditText search = new EditText(this);
        search.setHint("Search the cookbook…");
        styleField(search);
        search.setBackground(roundStroke(PAGE, 8, BORDER, 1));
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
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
        Button sortBtn = chip("Sort · " + sort, false);
        sortBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            sort = sort.equals("Recent") ? "A-Z" : sort.equals("A-Z") ? "Most cooked" : "Recent";
            showLibrary();
        }});
        chips.addView(sortBtn);
        pad.addView(chips);

        // Category browse (v1.6.0): All + Matthew's ten + Uncategorized,
        // each with its visible-card count, sideways-scrollable.
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.setHorizontalFadingEdgeEnabled(true);
        catScroll.setFadingEdgeLength(dp(28));
        LinearLayout catChips = row();
        for (final String cv : Categories.filterValues()) {
            String label = (Categories.ALL.equals(cv) ? "All"
                    : Categories.UNCATEGORIZED.equals(cv) ? "Uncategorized" : cap(cv))
                    + " (" + Categories.countFor(store.recipes, cv) + ")";
            Button cc = chip(label, cv.equals(categoryFilter));
            cc.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    categoryFilter = cv; showLibrary();
                }});
            catChips.addView(cc);
        }
        catScroll.addView(catChips);
        pad.addView(catScroll);

        LinearLayout addRow = row();
        Button addUrl = bigBtn("+ Paste link", ORANGE);
        addUrl.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pasteLinkDialog(); } });
        Button addManual = outlineBtn("+ Manual recipe");
        addManual.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { manualDialog(null); } });
        addRow.addView(addUrl); addRow.addView(addManual);
        pair(addUrl, addManual);
        pad.addView(addRow);

        LinearLayout syncRow = row();
        syncRow.setGravity(Gravity.CENTER_VERTICAL);
        syncStatusView = text("\u25cf  " + syncStatusText(), 13, MUTED);
        syncStatusView.setMaxLines(2);
        syncStatusView.setEllipsize(TextUtils.TruncateAt.END);
        syncStatusView.setPadding(0, dp(4), dp(8), dp(4));
        syncStatusView.setTag("syncStatus");
        syncRow.addView(syncStatusView, weight());
        Button syncBtn = chip("↻ Sync", false);
        syncBtn.setContentDescription("Sync the shared cookbook now");
        syncBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { maybeSync("manual", true); }});
        syncRow.addView(syncBtn);
        pad.addView(syncRow);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = col();
        list.setTag("list");
        list.setPadding(0, dp(4), 0, dp(16));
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
            if (r.deleted) continue; // tombstone: synced delete, hidden
            if (filter.equals("Favorites") && !r.favorite) continue;
            if (!Categories.matches(r, categoryFilter)) continue;
            if (!q.isEmpty()) {
                String hay = (r.title + " " + r.platform + " " + r.author + " " + r.keywords + " " + r.category + " " + r.cuisine + " "
                        + join(r.categories) + " "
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
            list.addView(store.visibleCount() == 0
                    ? emptyState("The cookbook is empty",
                            "Share a recipe link from Chrome, TikTok, YouTube "
                            + "or Instagram to Save to Recipe Box — or tap "
                            + "+ Paste link above.")
                    : emptyState("Nothing matches",
                            "Try a different search, filter or category."));
            return;
        }
        boolean filtered = !q.isEmpty() || !filter.equals("All")
                || !Categories.ALL.equals(categoryFilter);
        TextView count = text((filtered
                ? items.size() + " of " + store.visibleCount() + " recipes"
                : items.size() + (items.size() == 1 ? " recipe" : " recipes"))
                .toUpperCase(Locale.US), 12, MUTED, true);
        count.setTypeface(condensed());
        count.setLetterSpacing(0.14f);
        count.setPadding(dp(2), dp(4), 0, dp(2));
        list.addView(count);
        for (final Recipe r : items) list.addView(recipeCard(r));
    }

    View recipeCard(final Recipe r) {
        LinearLayout card = row();
        card.setBackground(stateBg(roundStroke(PAGE, 10, BORDER, 1),
                roundStroke(PRESSEDPAGE, 10, BORDER, 1)));
        card.setElevation(dp(2));
        card.setPadding(dp(12), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        card.setLayoutParams(lp);
        card.setContentDescription(r.title);
        // Square thumbnail in a red cover-photo frame, corners clipped
        // to the frame's radius so the photo can't poke past it.
        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(roundStroke(RED, 8, DARKRED, 1));
        frame.setClipToOutline(true);
        frame.setPadding(dp(2), dp(2), dp(2), dp(2));
        frame.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(84)));
        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        loadImage(iv, r);
        frame.addView(iv);
        card.addView(frame);
        LinearLayout txt = col();
        txt.setPadding(dp(14), 0, 0, 0);
        // Table-of-contents line: display-serif title, dotted leader,
        // total time in red. The meta line below carries only yield +
        // rating — the time already sits at the end of the leader, so
        // repeating "Total …" under it was pure duplication.
        LinearLayout toc = row();
        toc.setGravity(Gravity.BOTTOM);
        TextView title = text((r.favorite ? "\u2605 " : "") + r.title, 18, INK, true);
        title.setTypeface(display());
        title.setLineSpacing(0, 1.08f);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        toc.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        String time = !r.totalTime.isEmpty() ? RecipeParser.normalizeTimeText(r.totalTime)
                : !r.cookTime.isEmpty() ? RecipeParser.normalizeTimeText(r.cookTime) : "";
        if (!time.isEmpty()) {
            TextView dots = text(" . . . . . ", 13, TAN);
            dots.setSingleLine(true);
            toc.addView(dots);
            TextView tv = text(time, 14, RED, true);
            tv.setTypeface(condensed());
            tv.setSingleLine(true);
            toc.addView(tv);
        }
        txt.addView(toc);
        String meta = "";
        if (!r.yieldText.isEmpty()) meta = r.yieldText;
        if (!r.rating.isEmpty())
            meta += (meta.isEmpty() ? "" : "  ·  ") + "\u2605 " + r.rating;
        if (!meta.isEmpty()) {
            TextView mv = text(meta, 14, MUTED);
            mv.setMaxLines(1);
            mv.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(mv);
        }
        if (r.categories != null && !r.categories.isEmpty()) {
            TextView cv = text(joinCats(r.categories).toUpperCase(Locale.US),
                    11, RED, true);
            cv.setTypeface(condensed());
            cv.setLetterSpacing(0.12f);
            cv.setMaxLines(1);
            cv.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(cv);
        }
        if (!r.summary.isEmpty()) {
            TextView sm = text(r.summary, 14, INK);
            sm.setMaxLines(2);
            sm.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(sm);
        }
        String sub = (r.platform.isEmpty() ? r.sourceName : "\u25b6 " + r.platform
                + (r.author.isEmpty() ? "" : " · " + r.author))
                + (r.cookedCount > 0 ? " · cooked " + r.cookedCount + "×" : "")
                + (r.owner == null || r.owner.trim().isEmpty() ? ""
                        : " · added by " + r.owner.trim());
        if (!sub.trim().isEmpty()) {
            TextView sv2 = text(sub, 13, MUTED);
            sv2.setMaxLines(1);
            sv2.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(sv2);
        }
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
        openId = id;
        applyKeepAwake(); // re-assert after card rebuilds
        // Rebuilding the same card (scaler, favorite, category edit)
        // must not lose the cook's place; a different card starts top.
        final int restoreScrollY = (detailSv != null && id.equals(detailId))
                ? detailSv.getScrollY() : 0;
        LinearLayout root = col();
        root.setBackgroundColor(CREAM);
        root.addView(header("RECIPE CARD", false));
        ScrollView sv = new ScrollView(this);
        LinearLayout pad = col();
        pad.setBackground(roundStroke(PAGE, 10, BORDER, 1));
        pad.setElevation(dp(2));
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(-1, -2);
        padLp.setMargins(dp(12), dp(12), dp(12), dp(16));
        pad.setLayoutParams(padLp);
        pad.setPadding(dp(18), dp(16), dp(18), dp(20));

        FrameLayout heroWrap = new FrameLayout(this);
        heroWrap.setBackground(roundStroke(RED, 8, DARKRED, 1));
        heroWrap.setClipToOutline(true);
        heroWrap.setPadding(dp(3), dp(3), dp(3), dp(3));
        heroWrap.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(220)));
        ImageView hero = new ImageView(this);
        hero.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        loadImage(hero, r);
        heroWrap.addView(hero);
        if (!r.platform.isEmpty()) {
            TextView playBadge = text("\u25b6", 32, Color.WHITE, true);
            playBadge.setGravity(Gravity.CENTER);
            playBadge.setPadding(dp(5), 0, 0, dp(2)); // optical center for the glyph
            playBadge.setBackground(round(0x99000000, 999));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER);
            playBadge.setLayoutParams(blp);
            heroWrap.addView(playBadge);
            heroWrap.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openUrl(r.sourceUrl); }});
        }
        pad.addView(heroWrap);
        TextView titleV = text(r.title, 28, INK, true);
        titleV.setTypeface(display());
        titleV.setLineSpacing(0, 1.06f);
        titleV.setPadding(0, dp(14), 0, dp(6));
        pad.addView(titleV);
        pad.addView(rule(RED, 3));
        pad.addView(rule(GOLD, 1));
        String by = (r.author.isEmpty() ? "" : "by " + r.author + " · ") + r.sourceName;
        if (!by.trim().isEmpty()) {
            TextView byV = text(by, 14, MUTED);
            byV.setPadding(0, dp(6), 0, dp(2));
            pad.addView(byV);
        }
        if (r.owner != null && !r.owner.trim().isEmpty())
            pad.addView(text("Added by " + r.owner.trim()
                    + " · favorites, notes and cooked counts are shared",
                    13, MUTED));
        if (!r.summary.isEmpty()) {
            TextView sumV = text(r.summary, 16, INK);
            sumV.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            sumV.setPadding(0, dp(4), 0, dp(4));
            pad.addView(sumV);
        }
        // metaLine already carries Total (or Prep+Cook) · yield · rating,
        // so the second line only adds the Prep/Cook split when a Total
        // exists — before, "Total 45 min" printed twice, stacked.
        String meta = r.metaLine();
        if (!meta.isEmpty()) {
            TextView metaV = text(meta, 15, DARKRED, true);
            metaV.setTypeface(condensed());
            metaV.setLetterSpacing(0.03f);
            metaV.setPadding(0, dp(6), 0, dp(2));
            pad.addView(metaV);
        }
        if (!r.totalTime.isEmpty()
                && (!r.prepTime.isEmpty() || !r.cookTime.isEmpty())) {
            String times = "";
            if (!r.prepTime.isEmpty())
                times += "Prep " + RecipeParser.normalizeTimeText(r.prepTime);
            if (!r.cookTime.isEmpty())
                times += (times.isEmpty() ? "" : "  ·  ")
                        + "Cook " + RecipeParser.normalizeTimeText(r.cookTime);
            pad.addView(text(times, 15, INK));
        }
        if (!r.category.isEmpty() || !r.cuisine.isEmpty())
            pad.addView(text((r.category + " " + r.cuisine).trim(), 14, MUTED));
        // Category chips (v1.6.0): tap a chip to browse that category
        // in the library; EDIT opens the multi-select picker.
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.setHorizontalFadingEdgeEnabled(true);
        catScroll.setFadingEdgeLength(dp(28));
        LinearLayout catRow = row();
        catRow.setGravity(Gravity.CENTER_VERTICAL);
        if (r.categories == null || r.categories.isEmpty()) {
            TextView noCats = text("No categories yet", 14, MUTED);
            noCats.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            noCats.setPadding(0, dp(8), dp(10), dp(8));
            catRow.addView(noCats);
        } else {
            for (final String cat : Categories.normalize(r.categories)) {
                Button cc = chip(cap(cat), false);
                cc.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        categoryFilter = cat; showLibrary();
                    }});
                catRow.addView(cc);
            }
        }
        Button editCats = chip("✎ Categories", false);
        editCats.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { categoryPickerDialog(r); }});
        catRow.addView(editCats);
        catScroll.addView(catRow);
        pad.addView(catScroll);
        if (!r.nutrition.isEmpty()) pad.addView(text(r.nutrition, 14, MUTED));
        if (!r.parseNote.isEmpty())
            pad.addView(callout("\u26a0  " + r.parseNote, DARKRED, PILLFILL));
        if (r.platform.isEmpty() && !r.sourceUrl.isEmpty()
                && r.ingredients.isEmpty() && r.instructions.isEmpty()) {
            Button retry = bigBtn("↻  RETRY FETCH", ORANGE);
            retry.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                importUrl(r.sourceUrl, true, r.title, r.title);
            }});
            pad.addView(retry);
        }
        if (!r.platform.isEmpty() && !r.sourceUrl.isEmpty()) {
            Button play = bigBtn("\u25b6  PLAY VIDEO on " + r.platform, ORANGE);
            play.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openUrl(r.sourceUrl); }});
            pad.addView(play);
        }

        LinearLayout actions = row();
        Button fav = chip(r.favorite ? "★ Favorite" : "☆ Favorite", r.favorite);
        fav.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            r.favorite = !r.favorite; store.touchAndSave(r); showDetail(r.id);
            scheduleSync(); }});
        Button cooked = chip("✓ Mark cooked" + (r.cookedCount > 0 ? " (" + r.cookedCount + ")" : ""), false);
        cooked.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            r.cookedCount++; r.lastCooked = System.currentTimeMillis();
            store.touchAndSave(r);
            toast("Cooked " + r.cookedCount + "× — nice"); showDetail(r.id);
            scheduleSync(); }});
        actions.addView(fav); actions.addView(cooked);
        pair(fav, cooked);
        pad.addView(actions);

        pad.addView(section("INGREDIENTS"));
        LinearLayout scaler = row();
        scaler.setGravity(Gravity.CENTER_VERTICAL);
        TextView scaleLabelV = text("SCALE", 13, DARKRED, true);
        scaleLabelV.setTypeface(condensed());
        scaleLabelV.setLetterSpacing(0.14f);
        scaleLabelV.setPadding(0, 0, dp(10), 0);
        scaler.addView(scaleLabelV);
        final double[] factors = {0.5, 1, 2, 3};
        final String[] labels = {"½×", "1×", "2×", "3×"};
        for (int i = 0; i < factors.length; i++) {
            final double f = factors[i];
            Button b = chip(labels[i], scaleFactor == f);
            b.setContentDescription("Scale ingredients " + labels[i]);
            b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                scaleFactor = f; showDetail(r.id); }});
            LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(0, -2, 1);
            blp2.setMargins(0, dp(4), i == factors.length - 1 ? 0 : dp(6), dp(4));
            b.setLayoutParams(blp2);
            scaler.addView(b);
        }
        pad.addView(scaler);
        if (r.ingredients.isEmpty()) {
            TextView none = text("No ingredients parsed.", 15, MUTED);
            none.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            pad.addView(none);
        }
        for (int i = 0; i < r.ingredients.size(); i++) {
            final int idx = i;
            final TextView t = text("", 16, INK);
            t.setMinHeight(dp(48));
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(dp(8), dp(8), dp(8), dp(8));
            t.setBackground(stateBg(round(0x00000000, 6), round(PRESSEDPAGE, 6)));
            renderIngredientRow(t, r, idx);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                // v1.6.0 scroll fix: this used to call showDetail(),
                // rebuilding the whole screen in a fresh ScrollView at
                // scrollY=0 — checking an ingredient mid-recipe threw
                // the cook back to the top. Toggle + restyle this row
                // only; nothing else on screen moves.
                if (checkedIng.contains(idx)) checkedIng.remove(idx);
                else checkedIng.add(idx);
                renderIngredientRow(t, r, idx);
            }});
            pad.addView(t);
            if (i < r.ingredients.size() - 1) {
                View hair = hairline();
                LinearLayout.LayoutParams hlp =
                        (LinearLayout.LayoutParams) hair.getLayoutParams();
                hlp.setMargins(dp(8), 0, 0, 0);
                pad.addView(hair);
            }
        }

        // Fridge Sheet actions (optional connection; see fridgeSettingsDialog)
        if (r.ingredients.isEmpty()) {
            Button shopOff = bigBtn("ADD TO SHOPPING LIST", RED);
            shopOff.setEnabled(false);
            shopOff.setElevation(0);
            shopOff.setTextColor(MUTED);
            shopOff.setBackground(roundStroke(TANLIGHT, 8, TAN, 1));
            pad.addView(shopOff);
            pad.addView(text("No ingredients on this card, so there's nothing to add — "
                    + "add ingredients via Edit below and this button turns on.", 13, MUTED));
        } else {
            Button shop = bigBtn("ADD TO SHOPPING LIST", AVOCADO);
            shop.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { addToShoppingDialog(r); }});
            pad.addView(shop);
        }
        Button plan = outlineBtn("PLAN DINNER");
        plan.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { planDinnerDialog(r); }});
        pad.addView(plan);

        pad.addView(section("INSTRUCTIONS"));
        if (r.instructions.isEmpty()) {
            TextView none2 = text("No instructions parsed.", 15, MUTED);
            none2.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            pad.addView(none2);
        }
        int step = 1;
        for (String s : r.instructions) {
            if (s.startsWith("—")) {
                TextView head = text(s, 15, RED, true);
                head.setTypeface(condensed());
                head.setLetterSpacing(0.1f);
                head.setPadding(0, dp(14), 0, dp(2));
                pad.addView(head);
            } else {
                // Step number in dark-red bold, body in ink — the eye
                // finds its place again after looking away mid-cook.
                String num = step + ".  ";
                SpannableString ss = new SpannableString(
                        num + RecipeParser.cleanStep(s));
                ss.setSpan(new ForegroundColorSpan(DARKRED), 0, num.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new StyleSpan(Typeface.BOLD), 0, num.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                TextView t = text("", 16, INK);
                t.setText(ss);
                t.setPadding(dp(4), dp(7), dp(4), dp(7));
                pad.addView(t);
                step++;
            }
        }

        pad.addView(section("NOTES"));
        final EditText notes = new EditText(this);
        styleField(notes);
        notes.setText(r.notes);
        notes.setHint("Your tweaks, substitutions, verdict…");
        notes.setMinLines(3);
        notes.setGravity(Gravity.TOP);
        notes.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        pad.addView(notes);
        Button saveNotes = outlineBtn("Save notes");
        saveNotes.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            r.notes = notes.getText().toString(); store.touchAndSave(r);
            toast("Notes saved"); scheduleSync(); }});
        pad.addView(saveNotes);

        LinearLayout row2 = row();
        if (!r.sourceUrl.isEmpty()) {
            Button open = outlineBtn(r.platform.isEmpty() ? "Open original" : "Open in " + r.platform);
            open.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openUrl(r.sourceUrl); }});
            row2.addView(open, weight());
        }
        Button share = outlineBtn("Share card");
        share.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, r.title);
            i.putExtra(Intent.EXTRA_TEXT, r.formattedText());
            startActivity(Intent.createChooser(i, "Share recipe"));
        }});
        row2.addView(share, weight());
        if (row2.getChildCount() == 2)
            pair(row2.getChildAt(0), row2.getChildAt(1));
        pad.addView(row2);

        LinearLayout row3 = row();
        Button edit = outlineBtn("\u270e  Edit");
        edit.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { manualDialog(r); }});
        Button del = dangerBtn("Delete");
        // Delete is owner-only (enforced again server-side). Non-owners
        // get a disabled button plus the reason, naming the owner.
        final boolean canDelete = SyncMerge.canDelete(r, yourName());
        del.setEnabled(canDelete);
        if (!canDelete) {
            del.setTextColor(MUTED);
            del.setBackground(roundStroke(TANLIGHT, 8, TAN, 1));
        }
        del.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (!SyncMerge.canDelete(r, yourName())) {
                toastLong(SyncMerge.deleteBlockedMessage(r, yourName()));
                return;
            }
            showDangerDlg(new AlertDialog.Builder(MainActivity.this, R.style.DialogTheme).setTitle("Delete recipe?")
                .setMessage(r.title + "\n\nIt will be deleted from the shared "
                        + "cookbook for everyone.")
                .setPositiveButton("Delete", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        store.delete(r.id); showLibrary(); toast("Deleted");
                        scheduleSync(); }})
                .setNegativeButton("Cancel", null));
        }});
        row3.addView(edit); row3.addView(del);
        pair(edit, del);
        pad.addView(row3);
        if (!canDelete) {
            TextView blocked = text(SyncMerge.deleteBlockedMessage(r, yourName()),
                    13, MUTED);
            blocked.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            pad.addView(blocked);
        }
        if (r.lastCooked > 0)
            pad.addView(text("Last cooked " + new SimpleDateFormat("MMM d, yyyy", Locale.US).format(new Date(r.lastCooked)), 13, MUTED));
        TextView orn = text("\u2726  \u2726  \u2726", 12, GOLD);
        orn.setGravity(Gravity.CENTER);
        orn.setPadding(0, dp(20), 0, dp(8));
        pad.addView(orn);
        pad.addView(rule(BORDER, 1));
        TextView footer = text("— " + (r.sourceName.isEmpty() ? "Recipe Box" : r.sourceName)
                + " · from the Recipe Box Cookbook —", 13, MUTED);
        footer.setTypeface(Typeface.create("serif", Typeface.ITALIC));
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(10), 0, dp(2));
        pad.addView(footer);

        sv.addView(pad);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        detailSv = sv; detailId = id;
        if (restoreScrollY > 0)
            sv.post(new Runnable() { public void run() {
                sv.scrollTo(0, restoreScrollY);
            }});
    }

    /** Ingredient row render, in place (v1.6.0 scroll fix). */
    void renderIngredientRow(TextView t, Recipe r, int idx) {
        boolean checked = checkedIng.contains(idx);
        String line = Scaler.scale(RecipeParser.cleanLine(
                r.ingredients.get(idx)), scaleFactor);
        t.setText((checked ? "\u2611  " : "\u2610  ") + line);
        t.setContentDescription((checked ? "Checked: " : "Unchecked: ") + line);
        t.setTextColor(checked ? MUTED : INK);
        t.setPaintFlags(checked
                ? t.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
                : t.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
    }

    /** Category picker (v1.6.0): toggle chips, multi-select. Saving
     *  marks the card hand-categorized, so auto-suggest never
     *  overwrites the picks — including picking none. */
    void categoryPickerDialog(final Recipe r) {
        try {
            final Set<String> selected = new HashSet<String>(
                    Categories.normalize(r.categories));
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            TextView catSub = text(r.title, 15, INK, true);
            catSub.setTypeface(display());
            catSub.setMaxLines(2);
            catSub.setEllipsize(TextUtils.TruncateAt.END);
            form.addView(catSub);
            form.addView(text("Tap to toggle. A recipe can be in several "
                    + "categories at once. Your picks win over the "
                    + "auto-suggestions.", 14, MUTED));
            LinearLayout grid = col();
            final List<Button> buttons = new ArrayList<Button>();
            LinearLayout gridRow = null;
            for (int i = 0; i < Categories.IDS.length; i++) {
                final String id = Categories.IDS[i];
                if (i % 2 == 0) { gridRow = row(); grid.addView(gridRow); }
                final Button b = chip(id, selected.contains(id));
                styleCategoryChip(b, id, selected.contains(id));
                b.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (selected.contains(id)) selected.remove(id);
                        else selected.add(id);
                        styleCategoryChip(b, id, selected.contains(id));
                    }});
                buttons.add(b);
                LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(0, -2, 1);
                glp.setMargins(0, dp(4), i % 2 == 0 ? dp(6) : 0, dp(4));
                b.setLayoutParams(glp);
                gridRow.addView(b);
            }
            form.addView(grid);
            Button suggest = outlineBtn("Use auto-suggestions");
            suggest.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    selected.clear();
                    selected.addAll(Categories.suggest(r));
                    for (int i = 0; i < buttons.size(); i++)
                        styleCategoryChip(buttons.get(i),
                                Categories.IDS[i],
                                selected.contains(Categories.IDS[i]));
                }});
            form.addView(suggest);
            ScrollView sv = new ScrollView(this); sv.addView(form);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell("Categories", sv))
                    .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            r.categories = Categories.normalize(
                                    new ArrayList<String>(selected));
                            r.categoriesManual = true;
                            store.touchAndSave(r);
                            Fetcher.log("categories set " + r.categories
                                    + " manual=true");
                            toast(r.categories.isEmpty()
                                    ? "Categories cleared"
                                    : "Categories: " + joinCats(r.categories));
                            showDetail(r.id); // scroll preserved
                            scheduleSync();
                        }})
                    .setNegativeButton("Cancel", null));
        } catch (Exception e) {
            Fetcher.log("category picker error: " + e);
            toastLong("Couldn't open categories: " + e.getMessage());
        }
    }

    void styleCategoryChip(Button b, String label, boolean active) {
        b.setText((active ? "\u2611  " : "\u2610  ") + cap(label));
        styleChip(b, active);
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
        return showDlg(new AlertDialog.Builder(this, R.style.DialogTheme).setTitle(title).setMessage(msg)
                .setCancelable(false));
    }

    void resultDialog(String title, String msg) {
        if (isFinishing()) return;
        showDlg(new AlertDialog.Builder(this, R.style.DialogTheme).setTitle(title).setMessage(msg)
                .setPositiveButton("OK", null));
    }

    void notConfiguredDialog(final String what) {
        showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                .setTitle("Fridge Sheet not connected")
                .setMessage(what + " needs the optional Fridge Sheet connection — the same "
                        + "Apps Script URL and token you entered in Fridge Hub Settings on "
                        + "the fridge tablet.\n\nRecipe Box works fully without it; connect "
                        + "once here and ingredients/dinners go straight to the shared list "
                        + "everyone with the Sheet sees.")
                .setPositiveButton("Open Fridge settings", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { fridgeSettingsDialog(); }})
                .setNegativeButton("Not now", null));
    }

    void fridgeSettingsDialog() { fridgeSettingsDialog(null, null, false); }

    /** prefillUrl/prefillToken + imported=true: opened right after a
     *  setup-code import (v1.8.0) with the fields already filled and
     *  saved, and TEST CONNECTION runs by itself so the result is
     *  reported plainly without another tap. */
    void fridgeSettingsDialog(final String prefillUrl, final String prefillToken,
                              final boolean imported) {
        LinearLayout form = col();
        form.setPadding(dp(20), dp(10), dp(20), dp(14));
        form.addView(text("Optional. Paste the same Apps Script /exec URL and token you "
                + "put in Fridge Hub Settings on the fridge tablet. Then a recipe card can "
                + "send its ingredients to the shared shopping list and put itself on the "
                + "dinner plan. Recipe Box works fully without this.", 15, INK));
        form.addView(fieldLabel("Apps Script URL"));
        final EditText urlIn = new EditText(this);
        urlIn.setHint("https://script.google.com/macros/s/…/exec");
        styleField(urlIn);
        urlIn.setSingleLine(true);
        urlIn.setText(prefillUrl != null ? prefillUrl : fridgeUrl());
        form.addView(urlIn);
        form.addView(fieldLabel("Token (same secret word as Fridge Hub)"));
        final EditText tokenIn = new EditText(this);
        tokenIn.setHint("your secret word");
        styleField(tokenIn);
        tokenIn.setSingleLine(true);
        tokenIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenIn.setText(prefillToken != null ? prefillToken : fridgeToken());
        form.addView(tokenIn);
        final TextView status = callout(imported
                ? "Imported ✓ — URL and token filled in from the setup code and saved. "
                        + "Testing the connection…"
                : fridgeConfigured()
                ? "Connected settings are saved on this phone. TEST CONNECTION re-checks them."
                : "Not connected yet.", MUTED, TANLIGHT);
        form.addView(status);

        LinearLayout row = row();
        Button test = bigBtn("TEST CONNECTION", ORANGE);
        Button save = outlineBtn("SAVE");
        row.addView(test); row.addView(save);
        pair(test, save);
        form.addView(row);
        if (fridgeConfigured() || !fridgeUrl().isEmpty()) {
            Button clear = dangerBtn("Disconnect (forget URL + token)");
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
                status.setText(e.getMessage()); status.setTextColor(DARKRED); return;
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
                        status.setText((imported ? "Imported and connected ✓ — " : "Connected ✓ — ")
                                + data.shopping.size()
                                + " shopping item(s) on the list (" + data.uncheckedCount()
                                + " still to buy), dinner planned for " + data.dinnerDaysSet()
                                + " of 7 days. Settings saved."
                                + (imported && yourName().isEmpty()
                                        ? " One more thing: set Your name so shared sync can start."
                                        : ""));
                        status.setTextColor(SUCCESS);
                        // maybeSync prompts for Your name first if unset.
                        maybeSync("connected", true);
                    }});
                } catch (final Exception e) {
                    ui.post(new Runnable() { public void run() {
                        if (isFinishing()) return;
                        status.setText(imported
                                ? "Imported and saved, but the test couldn't connect: "
                                        + e.getMessage()
                                        + "\nThe imported URL + token stay saved above — check the "
                                        + "Sheet/script is deployed, then tap TEST CONNECTION again, "
                                        + "or Disconnect to forget them."
                                : "Couldn't connect: " + e.getMessage()
                                        + "\nNothing was saved — fix it and test again, or tap SAVE "
                                        + "to keep what you typed.");
                        status.setTextColor(DARKRED);
                        if (imported && yourName().isEmpty()) promptNameDialog();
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
                status.setTextColor(SUCCESS);
                toast("Fridge settings saved");
                maybeSync("connected", true);
            } catch (Exception e) {
                status.setText(e.getMessage()); status.setTextColor(DARKRED);
            }
        }});

        ScrollView sv = new ScrollView(this); sv.addView(form);
        showDlg(new AlertDialog.Builder(this, R.style.DialogTheme).setView(dialogShell("Fridge Sheet connection", sv))
                .setNegativeButton("Close", null));
        if (imported) test.performClick();
    }

    // ---------- Setup sharing (v1.8.0, shared spec with Fridge Hub) ----------
    // Setup code = "fridgehub-setup-v1:" + Base64URL(no padding) of
    // {"v":1,"url":...,"token":...}; the QR encodes the whole code.
    // Password-equivalent: never logged, warning shown before display.
    void shareSetupDialog() {
        try {
            if (!fridgeConfigured()) {
                showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                        .setTitle("Share setup")
                        .setMessage("There's nothing to share yet — this device isn't "
                                + "connected to the Fridge Sheet.\n\nConnect it first "
                                + "(Fridge Sheet connection, same /exec URL + token as "
                                + "the fridge tablet), or tap IMPORT SETUP here if "
                                + "another family device is already connected and can "
                                + "show you its QR code.")
                        .setPositiveButton("Fridge Sheet connection",
                                new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                fridgeSettingsDialog(); }})
                        .setNeutralButton("Import setup",
                                new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                importSetupDialog(); }})
                        .setNegativeButton("Close", null));
                return;
            }
            final String code;
            try {
                code = SetupCode.encode(FridgeSheet.normalizeUrl(fridgeUrl()), fridgeToken());
            } catch (Exception e) {
                toastLong("Couldn't make a setup code: " + e.getMessage());
                return;
            }
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            form.addView(text("On the new phone or tablet, open Recipe Box or "
                    + "Fridge Hub → Settings → IMPORT SETUP → SCAN QR, and point "
                    + "it at this code. It fills in the Sheet URL + token and "
                    + "tests the connection — no typing the long URL.", 15, INK));
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(qrBitmap(code));
            qr.setContentDescription("Setup QR code");
            qr.setBackgroundColor(Color.WHITE);
            qr.setPadding(dp(12), dp(12), dp(12), dp(12));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(280), dp(280));
            qlp.gravity = Gravity.CENTER_HORIZONTAL;
            qlp.setMargins(0, dp(10), 0, dp(6));
            qr.setLayoutParams(qlp);
            form.addView(qr);
            form.addView(callout("⚠ Treat this like a password — family only. "
                    + "Anyone who scans or copies it can read and change the shared "
                    + "shopping list, dinner plan and cookbook. Don't post it, "
                    + "screenshot it to anyone outside the family, or leave it on "
                    + "screen. Your name is NOT in the code; each device sets its own.",
                    DARKRED, PILLFILL));
            form.addView(fieldLabel("Setup code (tap to copy)"));
            final TextView codeView = text(code, 12, INK);
            codeView.setTypeface(Typeface.MONOSPACE);
            codeView.setTextIsSelectable(true);
            codeView.setBackground(roundStroke(CREAM, 8, BORDER, 1));
            codeView.setPadding(dp(12), dp(10), dp(12), dp(10));
            codeView.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { copySetupCode(code); }});
            form.addView(codeView);
            Button copy = outlineBtn("COPY CODE");
            copy.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { copySetupCode(code); }});
            form.addView(copy);
            form.addView(text("Copying puts the code on this device's clipboard — "
                    + "paste it only into IMPORT SETUP on a family device.", 14, MUTED));
            ScrollView sv = new ScrollView(this); sv.addView(form);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell("Share setup", sv))
                    .setNegativeButton("Close", null));
            Fetcher.log("setup share shown"); // never the code itself
        } catch (Exception e) {
            Fetcher.log("share setup dialog error: " + e.getClass().getSimpleName());
            toastLong("Couldn't open share setup: " + e.getMessage());
        }
    }

    Bitmap qrBitmap(String code) throws Exception {
        com.google.zxing.common.BitMatrix m = QrCodes.encode(code, 720);
        Bitmap bmp = Bitmap.createBitmap(m.getWidth(), m.getHeight(),
                Bitmap.Config.ARGB_8888);
        for (int y = 0; y < m.getHeight(); y++)
            for (int x = 0; x < m.getWidth(); x++)
                bmp.setPixel(x, y, m.get(x, y) ? Color.BLACK : Color.WHITE);
        return bmp;
    }

    void copySetupCode(String code) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Fridge Hub setup code", code));
            toast("Setup code copied — family only, it's password-equivalent");
        } catch (Exception e) {
            toastLong("Couldn't copy — long-press the code to select it instead.");
        }
    }

    void importSetupDialog() {
        try {
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            form.addView(text("Connect this device to the family Sheet without "
                    + "typing the long URL. On a connected device open Settings → "
                    + "SHARE SETUP, then scan its QR code here — or paste the "
                    + "setup code below. Importing replaces any Sheet connection "
                    + "saved on this device.", 15, INK));
            final TextView status = callout(
                    "The code is password-equivalent — only import one from your own family.",
                    MUTED, TANLIGHT);
            importStatusView = status;
            form.addView(status);
            form.addView(fieldLabel("Setup code"));
            final EditText codeIn = new EditText(this);
            codeIn.setHint(SetupCode.PREFIX + "…");
            styleField(codeIn);
            codeIn.setMinLines(3);
            codeIn.setGravity(Gravity.TOP);
            codeIn.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            form.addView(codeIn);
            // Clipboard convenience: a code copied on this device is
            // ready to import. Only the prefix is checked; the content
            // is never logged.
            try {
                ClipboardManager cm = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = cm == null ? null : cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence t = clip.getItemAt(0).coerceToText(this);
                    if (t != null && SetupCode.looksLikeSetupCode(t.toString())) {
                        codeIn.setText(t.toString().trim());
                        status.setText("Setup code found on the clipboard — "
                                + "tap IMPORT CODE, or scan instead.");
                    }
                }
            } catch (Exception ignored) {}
            LinearLayout row = row();
            Button scan = bigBtn("SCAN QR", ORANGE);
            Button imp = outlineBtn("IMPORT CODE");
            row.addView(scan); row.addView(imp);
            pair(scan, imp);
            form.addView(row);
            scan.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { ensureCameraThenScan(); }});
            imp.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    applyImportedSetup(codeIn.getText().toString(), status);
                }});
            ScrollView sv = new ScrollView(this); sv.addView(form);
            importDialog = showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell("Import setup", sv))
                    .setNegativeButton("Close", null));
        } catch (Exception e) {
            Fetcher.log("import setup dialog error: " + e.getClass().getSimpleName());
            toastLong("Couldn't open import setup: " + e.getMessage());
        }
    }

    void ensureCameraThenScan() {
        if (checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            launchScanner();
        } else {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    void launchScanner() {
        try {
            startActivityForResult(new Intent(this, QrScanActivity.class), REQ_SCAN);
        } catch (Exception e) {
            Fetcher.log("qr scanner launch error: " + e.getClass().getSimpleName());
            importStatus("Couldn't open the scanner. Paste the setup code instead — "
                    + "it does the same thing.", true);
        }
    }

    void importStatus(String msg, boolean error) {
        if (importStatusView != null && importDialog != null && importDialog.isShowing()) {
            importStatusView.setText(msg);
            importStatusView.setTextColor(error ? DARKRED : MUTED);
        } else {
            toastLong(msg);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA) return;
        if (grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            launchScanner();
        } else {
            // Denied: paste fallback, plainly. Scanning stays available
            // later via SCAN QR (or Android Settings → Apps → Recipe Box
            // → Permissions if it was permanently denied).
            importStatus("Camera permission denied, so scanning is off. "
                    + "Paste the setup code above instead — it does the same "
                    + "thing. (To scan later, allow Camera for Recipe Box in "
                    + "Android Settings.)", true);
        }
    }

    /** Decode + validate + save an imported setup code, then open the
     *  connection dialog with the fields filled and the test running.
     *  Errors go to the import dialog's status (or a toast after a
     *  scan) and never echo the code. */
    void applyImportedSetup(String code, TextView status) {
        final String url;
        final String token;
        try {
            SetupCode.Payload p = SetupCode.decode(code);
            url = FridgeSheet.normalizeUrl(p.url);
            token = p.token;
        } catch (Exception e) {
            if (status != null) {
                status.setText(e.getMessage());
                status.setTextColor(DARKRED);
            } else {
                toastLong(e.getMessage());
            }
            return;
        }
        fridgePrefs().edit().putString("fridge_url", url)
                .putString("fridge_token", token).apply();
        Fetcher.log("setup import saved"); // never the code/URL/token
        if (importDialog != null && importDialog.isShowing()) importDialog.dismiss();
        fridgeSettingsDialog(url, token, true);
    }

    String scaleLabel() {
        if (scaleFactor == 0.5) return "½×";
        if (scaleFactor == 2) return "2×";
        if (scaleFactor == 3) return "3×";
        return "1×";
    }

    void addToShoppingDialog(final Recipe r) {
        try { addToShoppingDialogInner(r); }
        catch (Exception e) {
            Fetcher.log("shopping dialog error: " + e);
            toastLong("Couldn't open shopping list picker: " + e.getMessage());
        }
    }

    void addToShoppingDialogInner(final Recipe r) {
        if (!fridgeConfigured()) { notConfiguredDialog("Adding ingredients to the shopping list"); return; }
        final List<String> scaled = new ArrayList<String>();
        for (String ing : r.ingredients) {
            String t = Scaler.scale(RecipeParser.cleanLine(ing), scaleFactor).trim();
            if (!t.isEmpty()) scaled.add(t);
        }
        if (scaled.isEmpty()) { toast("No ingredients on this card"); return; }
        // Selection state: one boolean[]; every row renders straight from it
        // and tapping a row flips it and re-renders that row + count + button.
        // NOTHING starts checked (v1.4.5): the old all-checked default meant
        // tapping the items he wanted UNchecked them and everything else was
        // added — happened Dec 20 12:54 AM and again that evening, because
        // bigger rows (v1.4.1) never changed the inverted default. Opt-in:
        // tap exactly what goes on the list. ADD button shows the count and
        // stays disabled at zero, so an accidental tap adds nothing.
        final boolean[] checked = FridgeSheet.newSelection(scaled.size());
        final AlertDialog[] dlgRef = new AlertDialog[1];

        LinearLayout form = col();
        form.setPadding(dp(20), dp(10), dp(20), dp(14));
        form.addView(text("Tap the ingredients you need — only checked items "
                + "are added. Nothing is selected yet. Items already on the "
                + "fridge list are skipped automatically.", 15, INK));
        final TextView count = text("", 15, DARKRED, true);
        count.setTypeface(condensed());
        count.setLetterSpacing(0.05f);
        form.addView(count);
        LinearLayout selRow = row();
        Button all = chip("Select all", false);
        Button none = chip("Select none", false);
        selRow.addView(all); selRow.addView(none);
        pair(all, none);
        form.addView(selRow);

        final List<TextView> rows = new ArrayList<TextView>();
        final Runnable refresh = new Runnable() { public void run() {
            count.setText(shopCountText(checked, scaled.size()));
            if (dlgRef[0] != null) {
                Button b = dlgRef[0].getButton(DialogInterface.BUTTON_POSITIVE);
                if (b != null) {
                    b.setText(FridgeSheet.addButtonText(checked));
                    b.setEnabled(FridgeSheet.canAdd(checked));
                }
            }
        }};
        for (int i = 0; i < scaled.size(); i++) {
            final int idx = i;
            final TextView rowV = new TextView(this);
            rowV.setTextSize(16);
            rowV.setTypeface(serif(false));
            rowV.setMinHeight(dp(52));
            rowV.setGravity(Gravity.CENTER_VERTICAL);
            rowV.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, dp(3), 0, dp(3));
            rowV.setLayoutParams(lp);
            rowV.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                FridgeSheet.toggleSelection(checked, idx);
                renderShopRow(rowV, scaled.get(idx), checked[idx]);
                refresh.run();
            }});
            rows.add(rowV);
            form.addView(rowV);
            renderShopRow(rowV, scaled.get(i), checked[i]);
        }
        all.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            FridgeSheet.setAllSelection(checked, true);
            for (int i = 0; i < checked.length; i++)
                renderShopRow(rows.get(i), scaled.get(i), true);
            refresh.run();
        }});
        none.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            FridgeSheet.setAllSelection(checked, false);
            for (int i = 0; i < checked.length; i++)
                renderShopRow(rows.get(i), scaled.get(i), false);
            refresh.run();
        }});

        ScrollView sv = new ScrollView(this); sv.addView(form);
        dlgRef[0] = showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                .setView(dialogShell("Add to shopping list" + (scaleFactor == 1.0 ? "" : " (" + scaleLabel() + ")"), sv))
                .setPositiveButton(FridgeSheet.addButtonText(checked),
                        new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        List<String> selected = FridgeSheet.selectedItems(scaled, checked);
                        Fetcher.log("fridge add picker checked=" + selected.size()
                                + " of " + scaled.size() + " sent=" + selected.size());
                        if (selected.isEmpty()) toast("Nothing checked — nothing added");
                        else runAddToShopping(selected);
                    }})
                .setNegativeButton("Cancel", null));
        refresh.run(); // count + ADD 0 disabled from the first frame
    }

    void renderShopRow(TextView rowV, String item, boolean on) {
        // Unchecked stays full ink: muted read as "disabled", which is
        // the opposite of "tap me". Selection shows in the checkbox,
        // the tan fill and the gold border.
        rowV.setText((on ? "\u2611  " : "\u2610  ") + item);
        rowV.setTextColor(INK);
        rowV.setContentDescription((on ? "Checked: " : "Unchecked: ") + item);
        rowV.setBackground(stateBg(
                roundStroke(on ? TANLIGHT : PAGE, 8, on ? GOLD : BORDER, 1),
                roundStroke(PRESSEDPAGE, 8, GOLD, 1)));
    }

    String shopCountText(boolean[] checked, int total) {
        return FridgeSheet.countChecked(checked) + " of " + total + " checked";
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
            Fetcher.log("fridge add checked=" + selected.size() + " sent=" + part.toAdd.size() + " added=" + fAdded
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
        try {
            // Custom day list instead of stock setItems rows: same seven
            // days, same fetchAndPlanDinner path, but cookbook-styled
            // 52dp buttons with the recipe named up top.
            LinearLayout form = col();
            form.setPadding(dp(20), dp(6), dp(20), dp(14));
            TextView sub = text(r.title.trim(), 15, MUTED);
            sub.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            form.addView(sub);
            final AlertDialog[] dlgRef = new AlertDialog[1];
            for (int i = 0; i < FridgeSheet.DAY_NAMES.length; i++) {
                final int dayIdx = i;
                Button day = outlineBtn(FridgeSheet.DAY_NAMES[i]);
                day.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        fetchAndPlanDinner(r, dayIdx);
                    }});
                form.addView(day);
            }
            ScrollView sv = new ScrollView(this); sv.addView(form);
            dlgRef[0] = showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell("Plan dinner — which day?", sv))
                    .setNegativeButton("Cancel", null));
        } catch (Exception e) {
            Fetcher.log("plan dinner dialog error: " + e);
            toastLong("Couldn't open dinner planner: " + e.getMessage());
        }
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
                    // v1.6.0: a day holds a list of entries. Empty day
                    // sets directly; a planned day offers ADD TO DAY /
                    // REPLACE ALL / CANCEL.
                    final List<FridgeSheet.DinnerEntry> existing =
                            FridgeSheet.copyEntries(data.dinnerEntries[dayIdx]);
                    final FridgeSheet.DinnerEntry entry =
                            new FridgeSheet.DinnerEntry(title, r.id);
                    if (existing.isEmpty()) {
                        doWriteDinner(r, dayIdx,
                                FridgeSheet.replaceEntries(entry), null);
                        return;
                    }
                    StringBuilder msg = new StringBuilder();
                    msg.append(FridgeSheet.DAY_NAMES[dayIdx])
                            .append(" already has:\n");
                    for (FridgeSheet.DinnerEntry e : existing)
                        msg.append("• ").append(e.name)
                                .append(e.linked() ? "  \u203a" : "").append("\n");
                    msg.append("\nAdd \"").append(title)
                            .append("\" to the day, or replace everything?");
                    showDlg(new AlertDialog.Builder(MainActivity.this, R.style.DialogTheme)
                            .setTitle(FridgeSheet.DAY_NAMES[dayIdx] + " already planned")
                            .setMessage(msg.toString())
                            .setPositiveButton("ADD TO DAY", new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d, int w) {
                                    List<FridgeSheet.DinnerEntry> next =
                                            FridgeSheet.addEntry(existing, entry);
                                    if (next == null) {
                                        toast("\"" + title + "\" is already planned for "
                                                + FridgeSheet.DAY_NAMES[dayIdx]);
                                        return;
                                    }
                                    doWriteDinner(r, dayIdx, next, null);
                                }})
                            .setNeutralButton("REPLACE ALL", new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d, int w) {
                                    doWriteDinner(r, dayIdx,
                                            FridgeSheet.replaceEntries(entry), null);
                                }})
                            .setNegativeButton("CANCEL", null));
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

    /**
     * Write a whole dinner day's entries via dinnerEntries (v1.6.0;
     * FridgeSheet falls back to legacy dinnerSet for 0-1 entry days
     * against a pre-redeploy script). r is the card being planned, or
     * null from the Fridge-list day editor. onDone runs on the UI
     * thread after success (editor reloads its list); failures show a
     * result dialog and still run onDone so views resync to reality.
     */
    void doWriteDinner(final Recipe r, final int dayIdx,
                       final List<FridgeSheet.DinnerEntry> entries,
                       final Runnable onDone) {
        final String url = fridgeUrl(), token = fridgeToken();
        final String menu = FridgeSheet.menuText(entries);
        final AlertDialog prog = progressDialog("Setting dinner…",
                FridgeSheet.DAY_NAMES[dayIdx] + ": "
                        + (menu.isEmpty() ? "(clearing the day)" : menu));
        new Thread(new Runnable() { public void run() {
            try {
                // Push the card first so the fridge's dinner tap can find
                // it by id; if sync fails the link still lands and the
                // card follows on the next successful sync.
                String syncNote = "";
                if (r != null && (r.dirty || r.owner == null
                        || r.owner.trim().isEmpty())) {
                    try { performSync(); }
                    catch (Exception e) {
                        syncNote = "\n\n(Recipe sync didn't finish — "
                                + e.getMessage() + " The dinner link is set; "
                                + "the card itself will sync when the "
                                + "connection is back.)";
                    }
                }
                FridgeSheet.setDinnerEntries(url, token, dayIdx, entries);
                Fetcher.log("fridge dinner entries set day="
                        + FridgeSheet.DAYS[dayIdx] + " entries="
                        + entries.size() + " menu=" + menu);
                final String note = syncNote;
                ui.post(new Runnable() { public void run() {
                    prog.dismiss();
                    refreshSyncStatusView();
                    if (onDone != null) onDone.run();
                    resultDialog("Dinner plan", entries.isEmpty()
                            ? "✓ " + FridgeSheet.DAY_NAMES[dayIdx]
                                    + " dinner cleared."
                            : "✓ " + FridgeSheet.DAY_NAMES[dayIdx]
                                    + " dinner: \"" + menu + "\" — it'll show "
                                    + "on the fridge"
                                    + (FridgeSheet.firstRecipeId(entries).isEmpty()
                                            ? "." : ", linked recipes tap "
                                                    + "straight to their cards.")
                                    + note);
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    prog.dismiss();
                    if (onDone != null) onDone.run();
                    resultDialog("Dinner plan", "Couldn't set "
                            + FridgeSheet.DAY_NAMES[dayIdx]
                            + " dinner — nothing was changed.\n\n"
                            + e.getMessage());
                }});
            }
        }}).start();
    }

    // ---------- dialogs ----------
    void pasteLinkDialog() {
        try {
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            form.addView(text("Paste a recipe or video link and it becomes "
                    + "a card in the cookbook.", 15, INK));
            final EditText in = new EditText(this);
            in.setHint("https://…");
            styleField(in);
            in.setSingleLine(true);
            in.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_URI);
            form.addView(in);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                .setView(dialogShell("Save recipe from link", form))
                .setPositiveButton("Save", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        String url = RecipeParser.extractUrl(in.getText().toString());
                        if (url.isEmpty()) toast("That doesn't look like a link");
                        else importUrl(url, true, "");
                    }})
                .setNegativeButton("Cancel", null));
        } catch (Exception e) {
            Fetcher.log("paste link dialog error: " + e);
            toastLong("Couldn't open paste-link: " + e.getMessage());
        }
    }

    void manualDialog(final Recipe existing) {
        try {
            LinearLayout form = col();
            form.setPadding(dp(20), dp(6), dp(20), dp(14));
            final EditText title = field(form, "Title", "Recipe title",
                    existing == null ? "" : existing.title);
            title.setSingleLine(true);
            final EditText ing = field(form, "Ingredients", "One per line",
                    existing == null ? "" : joinLines(existing.ingredients));
            ing.setMinLines(5);
            ing.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            final EditText ins = field(form, "Instructions", "One step per line",
                    existing == null ? "" : joinLines(existing.instructions));
            ins.setMinLines(5);
            ins.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            final EditText src = field(form, "Source link (optional)", "https://…",
                    existing == null ? "" : existing.sourceUrl);
            src.setSingleLine(true);
            ScrollView sv = new ScrollView(this); sv.addView(form);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                .setView(dialogShell(existing == null ? "Manual recipe" : "Edit recipe", sv))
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
                        store.currentOwner = yourName();
                        store.addOrUpdate(r);
                        openId = r.id; showDetail(r.id);
                        scheduleSync();
                    }})
                .setNegativeButton("Cancel", null));
        } catch (Exception e) {
            Fetcher.log("manual dialog error: " + e);
            toastLong("Couldn't open recipe editor: " + e.getMessage());
        }
    }

    /** Labelled, styled form field (label above, hint inside). */
    EditText field(LinearLayout parent, String label, String hint, String value) {
        parent.addView(fieldLabel(label));
        EditText e = new EditText(this);
        e.setHint(hint);
        styleField(e);
        e.setText(value);
        e.setGravity(Gravity.TOP);
        e.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        parent.addView(e);
        return e;
    }

    // ---------- images ----------
    void loadImage(final ImageView iv, final Recipe r) {
        iv.setBackgroundColor(TANLIGHT);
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

    // ---------- keep-awake (v1.8.2) ----------
    // FLAG_KEEP_SCREEN_ON while toggled on a recipe card; released on
    // toggle-off and whenever the library shows. No wake-lock
    // permission needed for the window flag.
    void applyKeepAwake() {
        if (keepAwake && openId != null)
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void styleKeepAwake(Button sun) {
        if (keepAwake) {
            sun.setTextColor(DARKRED);
            sun.setBackground(stateBg(roundStroke(CREAM, 8, CREAMGOLD, 1),
                    roundStroke(CREAMGOLD, 8, CREAMGOLD, 1)));
            sun.setContentDescription("Screen stays on — tap to allow sleep");
        } else {
            sun.setTextColor(CREAMGOLD);
            sun.setBackground(stateBg(roundStroke(0x00000000, 8, CREAMGOLD, 1),
                    roundStroke(0x33FFFFFF, 8, CREAMGOLD, 1)));
            sun.setContentDescription("Keep screen on while cooking");
        }
    }

    // ---------- ui helpers ----------
    LinearLayout header(String title, boolean library) {
        // Red cookbook-cover band: white script title + letterspaced
        // condensed subtitle, gold foil rule along the bottom edge.
        // Second row (v1.4.4): "Fridge list" (the Sheet dinner/shopping
        // viewer) and the filled "FRIDGE HUB" button that launches the
        // Fridge Hub app, so Kelly can pull the Duet off the fridge to
        // cook and get back to the calendar in one tap. A second row
        // keeps both labels readable on a phone in portrait as well as
        // the Duet in landscape. The recipe card gets FRIDGE HUB too —
        // that's the screen she's cooking from.
        LinearLayout h = col();
        h.setBackgroundColor(RED);
        h.setPadding(dp(16), dp(14), dp(16), 0);
        LinearLayout top = row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        if (!library) {
            Button back = headerBtn("\u2039 Library");
            back.setContentDescription("Back to the library");
            back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLibrary(); }});
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.setMargins(0, 0, dp(10), 0);
            back.setLayoutParams(blp);
            top.addView(back);
        }
        LinearLayout titles = col();
        TextView script = new TextView(this);
        script.setText(library ? "Recipe Box" : "Recipe Card");
        script.setTextColor(Color.WHITE);
        script.setTextSize(31);
        script.setTypeface(script());
        script.setSingleLine(true);
        script.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(script);
        TextView sub = new TextView(this);
        sub.setText("COOKBOOK");
        sub.setTextColor(CREAMGOLD);
        sub.setTextSize(13);
        sub.setTypeface(condensed());
        sub.setLetterSpacing(0.34f);
        sub.setPadding(dp(2), 0, 0, 0);
        titles.addView(sub);
        top.addView(titles, weight());
        if (library) {
            Button gear = headerBtn("\u2699");
            gear.setTextSize(21);
            gear.setMinWidth(dp(44));
            gear.setContentDescription("Settings");
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
            glp.setMargins(dp(10), 0, 0, 0);
            gear.setLayoutParams(glp);
            gear.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { settingsDialog(); }});
            top.addView(gear);
        } else {
            // v1.8.2: keep-awake toggle, card pages ONLY (Matthew:
            // "right side across from LIBRARY... Only on the actual
            // recipe card pages, not the main menu"). Sun icon;
            // filled cream = screen stays on, outline = normal sleep.
            final Button sun = headerBtn("\u2600");
            sun.setTextSize(21);
            sun.setMinWidth(dp(44));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.setMargins(dp(10), 0, 0, 0);
            sun.setLayoutParams(slp);
            styleKeepAwake(sun);
            sun.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                keepAwake = !keepAwake;
                applyKeepAwake();
                styleKeepAwake(sun);
                toast(keepAwake ? "Screen will stay on" : "Screen can sleep again");
            }});
            top.addView(sun);
        }
        h.addView(top);
        LinearLayout actions = row();
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.setMargins(0, dp(6), 0, dp(8));
        actions.setLayoutParams(alp);
        if (library) {
            Button fridge = headerBtn("Fridge list");
            fridge.setContentDescription("Fridge list — dinner menu and shopping list");
            fridge.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { fridgeViewerDialog(); }});
            actions.addView(fridge, weight());
        }
        Button hub = headerBtn("\u2302  FRIDGE HUB");
        // Filled cream, dark-red text: visually the "leave / go back"
        // button, distinct from the outlined Fridge list beside it.
        hub.setTextColor(DARKRED);
        hub.setBackground(stateBg(roundStroke(CREAM, 8, CREAMGOLD, 1),
                roundStroke(CREAMGOLD, 8, CREAMGOLD, 1)));
        hub.setContentDescription("Open the Fridge Hub app — back to the fridge calendar");
        hub.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { launchFridgeHub(); }});
        actions.addView(hub, weight());
        if (library) pair(actions.getChildAt(0), hub);
        h.addView(actions);
        View foil = new View(this);
        foil.setBackgroundColor(GOLD);
        foil.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(3))));
        // Foil runs edge to edge, past the band's side padding.
        LinearLayout.LayoutParams flp = (LinearLayout.LayoutParams) foil.getLayoutParams();
        flp.setMargins(-dp(16), 0, -dp(16), 0);
        h.addView(foil);
        return h;
    }

    // ---------- Fridge Hub launcher (v1.4.4) ----------
    // Opens the companion Fridge Hub app (com.muse.fridgehub) so the Duet can
    // come off the fridge for cooking and go back to the calendar in one tap.
    // The manifest <queries> entry is what makes the package visible at all
    // on Android 11+ / targetSdk 34. Not installed (e.g. Matthew's phone,
    // where Fridge Hub may not live) -> plain-language dialog, no crash.
    void launchFridgeHub() {
        try {
            Fetcher.log("fridge hub launch attempt");
            Intent i = getPackageManager().getLaunchIntentForPackage("com.muse.fridgehub");
            if (i == null) {
                Fetcher.log("fridge hub launch: not installed on this device");
                showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                        .setTitle("Fridge Hub")
                        .setMessage("Fridge Hub isn't installed on this device. "
                                + "It lives on the fridge tablet — this button takes "
                                + "you back to its calendar when Recipe Box is "
                                + "running there.")
                        .setPositiveButton("OK", null));
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            Fetcher.log("fridge hub launch ok");
        } catch (Exception e) {
            Fetcher.log("fridge hub launch error: " + e);
            toastLong("Couldn't open Fridge Hub: " + e.getMessage());
        }
    }

    Button headerBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(condensed());
        b.setTextSize(14);
        b.setLetterSpacing(0.04f);
        b.setMinHeight(dp(44));
        b.setMinimumHeight(dp(44));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setSingleLine(true);
        b.setBackground(stateBg(roundStroke(0x00000000, 8, CREAMGOLD, 1),
                roundStroke(0x33FFFFFF, 8, CREAMGOLD, 1)));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        return b;
    }

    /** Printed rule. No margins of its own — callers own the spacing,
     *  so stacked red+gold double rules actually touch. */
    View rule(int color, int heightDp) {
        View v = new View(this);
        v.setBackgroundColor(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(heightDp))));
        return v;
    }

    View hairline() { return rule(HAIR, 1); }

    /** Section separator inside dialogs, with breathing room. */
    View spacedRule() {
        View v = rule(BORDER, 1);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
        lp.setMargins(0, dp(14), 0, dp(4));
        return v;
    }

    /** Small-caps field/section label above an input. */
    TextView fieldLabel(String s) {
        TextView t = text(s.toUpperCase(Locale.US), 12, DARKRED, true);
        t.setTypeface(condensed());
        t.setLetterSpacing(0.14f);
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    /** One input style everywhere: cream fill on the page, tan-gold
     *  border, 8dp corners, serif 16sp, 52dp minimum touch height. */
    void styleField(EditText e) {
        e.setTypeface(serif(false));
        e.setTextSize(16);
        e.setTextColor(INK);
        e.setHintTextColor(MUTED);
        e.setBackground(roundStroke(CREAM, 8, BORDER, 1));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setMinHeight(dp(52));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(2), 0, dp(6));
        e.setLayoutParams(lp);
    }

    /** Tinted notice box (warnings, notes, status lines). */
    TextView callout(String s, int textColor, int bg) {
        TextView t = text(s, 14, textColor);
        t.setBackground(roundStroke(bg, 8, BORDER, 1));
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(6), 0, dp(6));
        t.setLayoutParams(lp);
        return t;
    }

    /** Centered empty state: ornament, display-serif headline, body. */
    LinearLayout emptyState(String headline, String body) {
        LinearLayout box = col();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(24), dp(40), dp(24), dp(40));
        TextView orn = text("\u2726", 20, GOLD);
        orn.setGravity(Gravity.CENTER);
        box.addView(orn);
        TextView head = text(headline, 20, INK, true);
        head.setTypeface(display());
        head.setGravity(Gravity.CENTER);
        head.setPadding(0, dp(8), 0, dp(4));
        box.addView(head);
        TextView b = text(body, 15, MUTED);
        b.setGravity(Gravity.CENTER);
        box.addView(b);
        return box;
    }

    static String cap(String s) {
        if (s == null || s.isEmpty()) return s == null ? "" : s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Dialog typography pass (v1.7.0): Playfair dark-red title,
     *  serif message, condensed buttons — positive in cover red,
     *  neutral (the destructive-ish middle choice: REPLACE ALL,
     *  CLEAR NOTE) in dark red, negative muted. Every AlertDialog in
     *  the app goes through showDlg/showDangerDlg so no dialog keeps
     *  stock Material styling. All lookups are guarded: a missing
     *  title/message/button view just keeps the theme styling. */
    AlertDialog showDlg(AlertDialog.Builder b) {
        AlertDialog d = b.show();
        polishDialog(d, false);
        return d;
    }

    /** Same, but the positive button is the destructive action
     *  (Delete / Clear week / Clear checked / Replace all). */
    AlertDialog showDangerDlg(AlertDialog.Builder b) {
        AlertDialog d = b.show();
        polishDialog(d, true);
        return d;
    }

    void polishDialog(AlertDialog d, boolean dangerPositive) {
        try {
            View title = d.findViewById(android.R.id.title);
            if (title instanceof TextView) {
                TextView t = (TextView) title;
                t.setTypeface(display());
                t.setTextColor(DARKRED);
                t.setTextSize(20);
                t.setMaxLines(2);
                t.setEllipsize(TextUtils.TruncateAt.END);
            }
            View msg = d.findViewById(android.R.id.message);
            if (msg instanceof TextView) {
                TextView m = (TextView) msg;
                m.setTypeface(serif(false));
                m.setTextColor(INK);
                m.setTextSize(15);
                m.setLineSpacing(0, 1.2f);
            }
            styleDialogButton(d.getButton(DialogInterface.BUTTON_POSITIVE),
                    dangerPositive ? DARKRED : RED);
            styleDialogButton(d.getButton(DialogInterface.BUTTON_NEUTRAL), DARKRED);
            styleDialogButton(d.getButton(DialogInterface.BUTTON_NEGATIVE), MUTED);
        } catch (Exception ignored) {}
    }

    /** Dialog shell (v1.8.1): fixed title header ABOVE the scrolling
     *  content, in our own layout. AlertDialog's built-in title panel
     *  overlapped the first content line when the custom view was a
     *  tall ScrollView (Matthew's Dec 21 2026 Settings screenshot:
     *  "Settings" printed over the sync paragraph, content scrolling
     *  under the title). Every setView dialog now routes its title
     *  through here instead of Builder.setTitle, so the header area
     *  is reserved and content can never scroll under it. Message-only
     *  dialogs keep the stock title (nothing scrolls). */
    View dialogShell(String title, View content) {
        LinearLayout root = col();
        root.setBackgroundColor(PAGE);
        TextView t = text(title, 20, DARKRED);
        t.setTypeface(display());
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(20), dp(16), dp(20), dp(8));
        root.addView(t);
        root.addView(rule(RED, 1));
        // Wrap height: header measures first, ScrollView gets the
        // remaining dialog height and scrolls inside it.
        root.addView(content, new LinearLayout.LayoutParams(-1, -2));
        return root;
    }

    /** Name-chip presets (v1.8.1): no hardcoded family names. The
     *  saved name (if any) leads so existing devices keep their chip;
     *  generic placeholders fill the rest. Saved names themselves are
     *  untouched — ownership still keys off the stored string. */
    String[] namePresets() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<String>();
        String saved = yourName();
        if (!saved.isEmpty()) out.add(saved);
        out.add("Person 1");
        out.add("Person 2");
        out.add("Fridge");
        java.util.List<String> list = new ArrayList<String>(out);
        if (list.size() > 3) list = list.subList(0, 3);
        // Fridge always offered (shared kitchen tablet is a real case)
        if (!list.contains("Fridge")) list.set(list.size() - 1, "Fridge");
        return list.toArray(new String[0]);
    }

    void styleDialogButton(Button b, int color) {
        if (b == null) return;
        b.setTypeface(condensed());
        b.setTextSize(15);
        b.setLetterSpacing(0.05f);
        b.setTextColor(color);
        b.setMinHeight(dp(48));
    }

    // ---------- Settings (gear, top-right of library) ----------
    void settingsDialog() {
        try {
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            form.addView(section("CONNECTION"));
            Button conn = outlineBtn("FRIDGE SHEET CONNECTION");
            conn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                fridgeSettingsDialog(); }});
            form.addView(conn);
            form.addView(text(fridgeConfigured()
                    ? "Connected — the same shared Sheet as the fridge tablet."
                    : "Not connected. Optional; Recipe Box works fully without it.", 14, MUTED));
            LinearLayout setupRow = row();
            Button shareSetup = outlineBtn("SHARE SETUP");
            shareSetup.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { shareSetupDialog(); }});
            Button importSetup = outlineBtn("IMPORT SETUP");
            importSetup.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { importSetupDialog(); }});
            setupRow.addView(shareSetup); setupRow.addView(importSetup);
            pair(shareSetup, importSetup);
            form.addView(setupRow);
            form.addView(text(fridgeConfigured()
                    ? "SHARE SETUP shows a QR code that connects another family "
                            + "phone/tablet (Recipe Box or Fridge Hub) in one scan — "
                            + "no typing the long URL. Treat it like a password."
                    : "IMPORT SETUP scans the QR code from a connected family "
                            + "device and fills in the Sheet URL + token for you. "
                            + "SHARE SETUP appears once this device is connected.",
                    14, MUTED));
            form.addView(section("SHARED COOKBOOK SYNC"));
            form.addView(text("With the Fridge Sheet connected, every recipe "
                    + "syncs to the shared Sheet so everyone in your "
                    + "household sees the same cookbook — favorites, notes "
                    + "and cooked counts included. Anyone can edit a card; "
                    + "only the person who added it can delete it.", 14, MUTED));
            form.addView(fieldLabel("Your name"));
            final EditText nameIn = new EditText(this);
            nameIn.setHint("e.g. Person 1, Person 2, or Fridge");
            styleField(nameIn);
            nameIn.setSingleLine(true);
            nameIn.setText(yourName());
            form.addView(nameIn);
            LinearLayout nameChips = row();
            final List<Button> presetBtns = new ArrayList<Button>();
            final String[] presets = namePresets();
            for (int pi = 0; pi < presets.length; pi++) {
                final String preset = presets[pi];
                Button pc = chip(preset, preset.equals(yourName()));
                pc.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        nameIn.setText(preset);
                        // Highlight follows the tap — before, the red
                        // chip stayed on whoever was saved last.
                        for (int k = 0; k < presetBtns.size(); k++)
                            styleChip(presetBtns.get(k),
                                    presets[k].equals(preset));
                    }});
                presetBtns.add(pc);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1);
                plp.setMargins(0, dp(4), pi == presets.length - 1 ? 0 : dp(6), dp(4));
                pc.setLayoutParams(plp);
                nameChips.addView(pc);
            }
            form.addView(nameChips);
            final TextView syncLine = text(syncStatusText(), 13, MUTED);
            syncLine.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            syncLine.setPadding(0, dp(4), 0, dp(4));
            settingsSyncView = syncLine;
            Button saveName = outlineBtn("SAVE NAME");
            saveName.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String n = nameIn.getText().toString().trim();
                    fridgePrefs().edit().putString("your_name", n).apply();
                    store.currentOwner = n;
                    toast(n.isEmpty() ? "Name cleared"
                            : "Saved — this device is " + n);
                    syncLine.setText(syncStatusText());
                    if (!n.isEmpty()) maybeSync("name", true);
                }});
            form.addView(saveName);
            Button syncNow = bigBtn("↻  SYNC NOW", ORANGE);
            syncNow.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String n = nameIn.getText().toString().trim();
                    if (!n.equals(yourName())) {
                        fridgePrefs().edit().putString("your_name", n).apply();
                        store.currentOwner = n;
                    }
                    maybeSync("manual", true);
                }});
            form.addView(syncNow);
            form.addView(syncLine);
            form.addView(section("BACKUP"));
            form.addView(text("Save every recipe card — notes, favorites, cooked counts "
                    + "and tags included — to a backup file you keep. Pick your Google "
                    + "Drive folder in the file picker and the backup lives in Drive, "
                    + "ready to restore on a new phone. The Fridge Sheet connection "
                    + "(URL + token) is NOT in the backup — reconnect it here after "
                    + "restoring on a new phone.", 14, MUTED));
            lastBackupView = text(lastBackupText(), 14, MUTED);
            form.addView(lastBackupView);
            Button backup = outlineBtn("BACK UP TO DRIVE");
            backup.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                startBackup(); }});
            form.addView(backup);
            Button restore = outlineBtn("RESTORE FROM BACKUP");
            restore.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                startRestore(); }});
            form.addView(restore);
            form.addView(text("Restore asks first: MERGE adds backup cards you don't "
                    + "have yet and keeps what's on this phone, REPLACE ALL swaps the "
                    + "whole cookbook for the backup's.", 14, MUTED));
            form.addView(section("ABOUT"));
            Button log = outlineBtn("EXPORT LOG");
            log.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { exportLog(); }});
            form.addView(log);
            form.addView(text("Send the log if a link won't parse or the Fridge "
                    + "connection misbehaves — it shows what each attempt did.", 14, MUTED));
            Button github = outlineBtn("VIEW ON GITHUB");
            github.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                openUrl("https://github.com/Th1rdm4n/recipe-box"); }});
            form.addView(github);
            form.addView(text("Source code and releases — github.com/Th1rdm4n/recipe-box", 14, MUTED));
            Button licenses = outlineBtn("OPEN SOURCE LICENSES");
            licenses.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { licensesDialog(); }});
            form.addView(licenses);
            form.addView(text("QR setup codes are encoded/decoded with ZXing core "
                    + "3.5.4 (Apache License 2.0). Recipe Box itself is MIT.", 14, MUTED));
            form.addView(spacedRule());
            String ver = "";
            try {
                ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception ignored) {}
            TextView verV = text("Recipe Box" + (ver.isEmpty() ? "" : " v" + ver)
                    + " — share a recipe or video link "
                    + "to Save to Recipe Box and it becomes a card in the cookbook.", 14, MUTED);
            verV.setGravity(Gravity.CENTER);
            verV.setPadding(0, dp(8), 0, dp(4));
            form.addView(verV);
            ScrollView sv = new ScrollView(this); sv.addView(form);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme).setView(dialogShell("Settings", sv))
                    .setNegativeButton("Close", null));
        } catch (Exception e) {
            Fetcher.log("settings dialog error: " + e);
            toastLong("Couldn't open settings: " + e.getMessage());
        }
    }

    // ---------- Backup / restore (SAF file picker; Drive is just a folder) ----------
    // No OAuth / Play Services: ACTION_CREATE_DOCUMENT / ACTION_OPEN_DOCUMENT
    // let Matthew pick his Google Drive folder (or anywhere) himself, and the
    // system grants one-file access. Envelope/validation/merge live in
    // Backup.java (desktop-tested). Fridge URL + token never enter the file.
    String lastBackupText() {
        long t = fridgePrefs().getLong("last_backup_at", 0);
        if (t <= 0) return "Last backup: never from this phone.";
        return "Last backup: " + new SimpleDateFormat("MMM d, yyyy h:mm a", Locale.US)
                .format(new Date(t)) + " (" + store.visibleCount() + " recipe(s) in the cookbook now).";
    }

    void startBackup() {
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, Backup.suggestedFileName(System.currentTimeMillis()));
            startActivityForResult(i, REQ_BACKUP);
        } catch (Exception e) {
            Fetcher.log("backup picker error: " + e);
            toastLong("Couldn't open the file picker: " + e.getMessage());
        }
    }

    void startRestore() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/json", "text/plain", "application/octet-stream"});
            startActivityForResult(i, REQ_RESTORE);
        } catch (Exception e) {
            Fetcher.log("restore picker error: " + e);
            toastLong("Couldn't open the file picker: " + e.getMessage());
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SCAN) {
            if (resultCode == RESULT_OK && data != null
                    && data.getStringExtra(QrScanActivity.EXTRA_CODE) != null) {
                applyImportedSetup(data.getStringExtra(QrScanActivity.EXTRA_CODE), null);
            } else if (data != null
                    && data.getStringExtra(QrScanActivity.EXTRA_ERROR) != null) {
                importStatus(data.getStringExtra(QrScanActivity.EXTRA_ERROR), true);
            } else {
                importStatus("Scan cancelled — paste the setup code instead, "
                        + "or tap SCAN QR to try again.", false);
            }
            return;
        }
        if (requestCode != REQ_BACKUP && requestCode != REQ_RESTORE) return;
        Uri uri = (data == null) ? null : data.getData();
        if (resultCode != RESULT_OK || uri == null) {
            Fetcher.log((requestCode == REQ_BACKUP ? "backup" : "restore") + " picker cancelled");
            toast("Cancelled — nothing changed.");
            return;
        }
        if (requestCode == REQ_BACKUP) writeBackup(uri);
        else readRestore(uri);
    }

    void writeBackup(final Uri uri) {
        final List<Recipe> snapshot = new ArrayList<Recipe>(store.recipes);
        final long now = System.currentTimeMillis();
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception ignored) {}
        final String appVer = ver;
        new Thread(new Runnable() { public void run() {
            try {
                JSONObject settings = new JSONObject();
                settings.put("sort", sort); // non-secret only; fridge keys excluded in Backup
                if (!yourName().isEmpty()) settings.put("your_name", yourName());
                String json = Backup.buildJson(snapshot, settings, now, appVer);
                OutputStream out = getContentResolver().openOutputStream(uri, "wt");
                if (out == null) throw new Exception("The picker didn't give a writable file.");
                out.write(json.getBytes("UTF-8"));
                out.flush();
                out.close();
                fridgePrefs().edit().putLong("last_backup_at", now).apply();
                Fetcher.log("backup ok recipes=" + visibleIn(snapshot)
                        + " bytes=" + json.length());
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    if (lastBackupView != null) lastBackupView.setText(lastBackupText());
                    toastLong("✓ Backed up " + visibleIn(snapshot) + " recipe(s). "
                            + "Fridge connection not included — reconnect after a restore on a new phone.");
                }});
            } catch (final Exception e) {
                Fetcher.log("backup write error: " + e);
                ui.post(new Runnable() { public void run() {
                    if (!isFinishing()) resultDialog("Backup failed",
                            "Couldn't write the backup file:\n\n" + e.getMessage()
                            + "\n\nYour cookbook on this phone is untouched. Try again "
                            + "and pick your Google Drive folder.");
                }});
            }
        }}).start();
    }

    void readRestore(final Uri uri) {
        new Thread(new Runnable() { public void run() {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new Exception("The picker didn't give a readable file.");
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buf.write(chunk, 0, n);
                    if (buf.size() > 25 * 1024 * 1024)
                        throw new Exception("That file is over 25 MB — too big to be a Recipe Box backup.");
                }
                in.close();
                final Backup.Parsed parsed = Backup.parse(new String(buf.toByteArray(), "UTF-8"));
                Fetcher.log("restore parsed recipes=" + parsed.recipes.size()
                        + " exportedAt=" + parsed.exportedAt);
                ui.post(new Runnable() { public void run() {
                    if (!isFinishing()) restoreChoiceDialog(parsed);
                }});
            } catch (final Exception e) {
                Fetcher.log("restore read error: " + e);
                ui.post(new Runnable() { public void run() {
                    if (!isFinishing()) resultDialog("Restore failed",
                            e.getMessage() + "\n\nYour cookbook on this phone is untouched.");
                }});
            }
        }}).start();
    }

    void restoreChoiceDialog(final Backup.Parsed parsed) {
        try {
            String when = parsed.exportedAt > 0
                    ? " from " + new SimpleDateFormat("MMM d, yyyy h:mm a", Locale.US)
                            .format(new Date(parsed.exportedAt)) : "";
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setTitle("Restore backup?")
                    .setMessage("This backup" + when + " holds " + visibleIn(parsed.recipes)
                            + " recipe(s). This phone has " + store.visibleCount() + " now.\n\n"
                            + "MERGE — add backup cards you don't already have; cards on "
                            + "this phone (notes, favorites, cooked counts) stay as they are.\n\n"
                            + "REPLACE ALL — swap the whole cookbook for the backup's "
                            + parsed.recipes.size() + " card(s). Cards only on this phone are gone.\n\n"
                            + "Either way the Fridge Sheet connection is not in the backup — "
                            + "reconnect it in Settings if this is a new phone.")
                    .setPositiveButton("MERGE", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { applyRestore(parsed, false); }})
                    .setNeutralButton("REPLACE ALL", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { confirmReplace(parsed); }})
                    .setNegativeButton("Cancel", null));
        } catch (Exception e) {
            Fetcher.log("restore dialog error: " + e);
            toastLong("Couldn't open restore options: " + e.getMessage());
        }
    }

    void confirmReplace(final Backup.Parsed parsed) {
        try {
            showDangerDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setTitle("Replace the whole cookbook?")
                    .setMessage("All " + store.visibleCount() + " recipe(s) on this phone "
                            + "will be replaced by the backup's " + parsed.recipes.size()
                            + ". This can't be undone — MERGE is the safe option if "
                            + "you're not sure.")
                    .setPositiveButton("Replace all", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { applyRestore(parsed, true); }})
                    .setNegativeButton("Keep mine", null));
        } catch (Exception e) {
            Fetcher.log("restore replace-confirm error: " + e);
            toastLong("Couldn't open replace confirmation: " + e.getMessage());
        }
    }

    void applyRestore(Backup.Parsed parsed, boolean replace) {
        try {
            String msg;
            if (replace) {
                // Mark restored cards dirty: next sync pull-merges first
                // (server-newer wins), then pushes what is still newer.
                for (Recipe r : parsed.recipes) r.dirty = true;
                store.replaceAll(parsed.recipes);
                Fetcher.log("restore replace recipes=" + parsed.recipes.size());
                msg = "✓ Cookbook replaced with " + parsed.recipes.size() + " recipe(s) from the backup.";
            } else {
                Backup.MergeResult res = Backup.merge(
                        new ArrayList<Recipe>(store.recipes), parsed.recipes);
                store.replaceAll(res.merged);
                Fetcher.log("restore merge added=" + res.added + " updated="
                        + res.updated + " skipped=" + res.skipped
                        + " total=" + res.merged.size());
                msg = "✓ Merged: added " + res.added + " recipe(s)"
                        + (res.updated > 0 ? ", updated " + res.updated
                                + " to the backup's newer copy" : "")
                        + ", skipped " + res.skipped
                        + " already in your cookbook.";
            }
            // Non-secret settings only (Backup already stripped any fridge keys).
            String s = parsed.settings.optString("sort", "");
            if (s.equals("Recent") || s.equals("A-Z") || s.equals("Most cooked")) sort = s;
            // Restore "Your name" only onto a device that has none, so
            // Kelly restoring Matthew's backup doesn't become Matthew.
            String restoredName = parsed.settings.optString("your_name", "").trim();
            if (yourName().isEmpty() && !restoredName.isEmpty()) {
                fridgePrefs().edit().putString("your_name", restoredName).apply();
                store.currentOwner = restoredName;
            }
            filter = "All"; query = ""; categoryFilter = Categories.ALL;
            showLibrary(); // refresh behind any open Settings dialog
            toast(msg + (fridgeConfigured() ? ""
                    : " Fridge not connected — reconnect it in Settings when ready."));
            scheduleSync();
        } catch (Exception e) {
            Fetcher.log("restore apply error: " + e);
            resultDialog("Restore failed", "Couldn't apply that backup:\n\n" + e.getMessage());
        }
    }

    // ---------- Fridge viewer (dinner menu + shopping list) ----------
    void fridgeViewerDialog() {
        try { fridgeViewerInner(); }
        catch (Exception e) {
            Fetcher.log("fridge viewer error: " + e);
            toastLong("Couldn't open Fridge view: " + e.getMessage());
        }
    }

    void fridgeViewerInner() {
        if (!fridgeConfigured()) {
            notConfiguredDialog("Viewing the dinner menu and shopping list");
            return;
        }
        fridgeShowChecked = false; // every open starts with checked items hidden
        LinearLayout form = col();
        form.setPadding(dp(20), dp(10), dp(20), dp(14));
        final LinearLayout body = col();
        form.addView(body);
        Button refresh = outlineBtn("↻  REFRESH");
        form.addView(refresh);
        ScrollView sv = new ScrollView(this); sv.addView(form);
        showDlg(new AlertDialog.Builder(this, R.style.DialogTheme).setView(dialogShell("Fridge list", sv))
                .setNegativeButton("Close", null));
        refresh.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            loadFridgeView(body);
        }});
        loadFridgeView(body);
    }

    void loadFridgeView(final LinearLayout body) {
        body.removeAllViews();
        TextView loading = text("Loading from the shared Sheet…", 15, MUTED);
        loading.setTypeface(Typeface.create("serif", Typeface.ITALIC));
        loading.setGravity(Gravity.CENTER);
        loading.setPadding(0, dp(24), 0, dp(24));
        body.addView(loading);
        final String url = fridgeUrl(), token = fridgeToken();
        new Thread(new Runnable() { public void run() {
            try {
                final FridgeSheet.Data data = FridgeSheet.getData(url, token);
                Fetcher.log("fridge view shopping=" + data.shopping.size()
                        + " dinnerDays=" + data.dinnerDaysSet());
                ui.post(new Runnable() { public void run() {
                    if (!isFinishing()) renderFridgeView(body, data);
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    body.removeAllViews();
                    body.addView(callout("Couldn't load the fridge list.\n\n"
                            + e.getMessage() + "\n\nTap REFRESH to try again, or check "
                            + "the connection under Settings.", DARKRED, PILLFILL));
                }});
            }
        }}).start();
    }

    void renderFridgeView(final LinearLayout body, final FridgeSheet.Data data) {
        body.removeAllViews();
        body.addView(section("DINNER THIS WEEK"));
        for (int i = 0; i < 7; i++) {
            final int dayIdx = i;
            final List<FridgeSheet.DinnerEntry> entries =
                    FridgeSheet.copyEntries(data.dinnerEntries[i]);
            final String notes = data.dinnerNotes[i] == null
                    ? "" : data.dinnerNotes[i];
            // Day name takes the leftover width; the two compact pills
            // wrap their labels, so the row fits a phone-width dialog.
            // Entries and the note render below, full width.
            LinearLayout dayRow = row();
            dayRow.setGravity(Gravity.CENTER_VERTICAL);
            dayRow.setPadding(0, dp(6), 0, dp(2));
            TextView dayLabel = text(FridgeSheet.DAY_NAMES[i], 17,
                    entries.isEmpty() && notes.trim().isEmpty() ? MUTED : INK, true);
            dayLabel.setTypeface(display());
            dayRow.addView(dayLabel, weight());
            Button editDay = pillBtn("✎ EDIT", false);
            editDay.setContentDescription("Edit "
                    + FridgeSheet.DAY_NAMES[i] + " dinner");
            editDay.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    editDinnerDayDialog(body, dayIdx, entries);
                }});
            dayRow.addView(editDay);
            Button notesDay = pillBtn("NOTES", data.hasNote(i));
            notesDay.setContentDescription((data.hasNote(i)
                    ? "Edit notes for " : "Add notes for ")
                    + FridgeSheet.DAY_NAMES[i] + " dinner");
            notesDay.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dinnerNotesDialog(body, dayIdx, notes);
                }});
            dayRow.addView(notesDay);
            body.addView(dayRow);
            if (entries.isEmpty()) {
                TextView none = text("(nothing planned)", 15, MUTED);
                none.setTypeface(Typeface.create("serif", Typeface.ITALIC));
                none.setPadding(dp(16), dp(2), dp(4), dp(6));
                body.addView(none);
            }
            for (final FridgeSheet.DinnerEntry e : entries) {
                // Linked entries are dark red with a chevron — the
                // "tap to open the card" affordance, no emoji needed.
                TextView t = text("•  " + e.name
                        + (e.linked() ? "  \u203a" : ""), 16,
                        e.linked() ? DARKRED : INK);
                t.setPadding(dp(16), dp(6), dp(8), dp(6));
                if (e.linked()) {
                    t.setMinHeight(dp(44));
                    t.setGravity(Gravity.CENTER_VERTICAL);
                    t.setContentDescription("Open recipe " + e.name);
                    t.setBackground(stateBg(round(0x00000000, 6),
                            round(PRESSEDPAGE, 6)));
                    final String linkedId = e.recipeId;
                    t.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            openRecipeById(linkedId);
                        }});
                }
                body.addView(t);
            }
            if (data.hasNote(i)) {
                TextView note = callout(notes.trim(), INK, TANLIGHT);
                note.setTypeface(Typeface.create("serif", Typeface.ITALIC));
                note.setTextSize(15);
                LinearLayout.LayoutParams nlp =
                        (LinearLayout.LayoutParams) note.getLayoutParams();
                nlp.setMargins(dp(16), dp(4), 0, dp(8));
                body.addView(note);
            }
            if (i < 6) {
                View hair = hairline();
                LinearLayout.LayoutParams hlp =
                        (LinearLayout.LayoutParams) hair.getLayoutParams();
                hlp.setMargins(0, dp(6), 0, dp(2));
                body.addView(hair);
            }
        }
        // Menus are persistent Mon-Sun slots with no date attached:
        // they stay put week after week until replaced or cleared.
        body.addView(text("Menus stay until you replace or clear them — "
                + "they don't roll over or clear on their own each week.",
                13, MUTED));
        Button clearWeek = dangerBtn("CLEAR WEEK");
        clearWeek.setContentDescription(
                "Clear all seven dinner days, dishes and notes");
        clearWeek.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmClearWeek(body); }});
        body.addView(clearWeek);
        body.addView(section("SHOPPING LIST"));
        if (data.shopping.isEmpty()) {
            TextView emptyList = text("The list is empty.", 15, MUTED);
            emptyList.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            body.addView(emptyList);
            return;
        }
        final int done = data.doneCount();
        if (data.uncheckedCount() == 0 && !fridgeShowChecked) {
            TextView allDone = text("All " + done + " item(s) checked off.", 15, SUCCESS, true);
            body.addView(allDone);
        } else {
            body.addView(text(data.uncheckedCount() + " still to buy · tap an item "
                    + "to check it off or put it back.", 14, MUTED));
        }
        // Checked-off items hidden by default (Dec 20 2026: checking off +
        // refresh must make them go away); SHOW CHECKED reveals struck-through.
        for (final FridgeSheet.Item it : data.visibleShopping(fridgeShowChecked)) {
            final TextView rowV = new TextView(this);
            rowV.setTextSize(16);
            rowV.setTypeface(serif(false));
            rowV.setMinHeight(dp(52));
            rowV.setGravity(Gravity.CENTER_VERTICAL);
            rowV.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, dp(3), 0, dp(3));
            rowV.setLayoutParams(lp);
            // Shopping semantics: ☐ = still to buy, ☑ = done (muted, struck).
            rowV.setText((it.done ? "\u2611  " : "\u2610  ") + it.title
                    + (it.by.isEmpty() ? "" : "  · " + it.by));
            rowV.setTextColor(it.done ? MUTED : INK);
            rowV.setContentDescription((it.done ? "Checked off: " : "To buy: ")
                    + it.title);
            if (it.done) rowV.setPaintFlags(rowV.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            rowV.setBackground(stateBg(
                    roundStroke(it.done ? PAGE : TANLIGHT, 8,
                            it.done ? TAN : GOLD, 1),
                    roundStroke(PRESSEDPAGE, 8, GOLD, 1)));
            rowV.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                toggleFridgeItem(body, it);
            }});
            body.addView(rowV);
        }
        if (done > 0) {
            Button showBtn = outlineBtn(fridgeShowChecked
                    ? "HIDE CHECKED (" + done + ")"
                    : done + " checked off — tap to show");
            showBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                try {
                    fridgeShowChecked = !fridgeShowChecked;
                    renderFridgeView(body, data); // local re-render, no refetch
                } catch (Exception e) {
                    Fetcher.log("fridge show-checked error: " + e);
                    toastLong("Couldn't toggle checked items: " + e.getMessage());
                }
            }});
            body.addView(showBtn);
            Button clearBtn = dangerBtn("CLEAR CHECKED (" + done + ")");
            clearBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                confirmClearChecked(body, done);
            }});
            body.addView(clearBtn);
            body.addView(text("Clear checked deletes those rows from the shared "
                    + "Sheet for everyone (every connected device sees them gone too).", 13, MUTED));
        }
    }

    /**
     * Edit one dinner day (v1.6.0): staged entry list — delete an
     * entry, add a manual text entry, clear the day — then SAVE writes
     * the whole day via dinnerEntries and reloads the Fridge list.
     * CANCEL changes nothing on the Sheet. Linked entries carry a chevron.
     */
    void editDinnerDayDialog(final LinearLayout body, final int dayIdx,
                             List<FridgeSheet.DinnerEntry> current) {
        try {
            final List<FridgeSheet.DinnerEntry> working =
                    FridgeSheet.copyEntries(current);
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            final LinearLayout entriesBox = col();
            form.addView(entriesBox);
            form.addView(fieldLabel("Add a dish"));
            final EditText manual = new EditText(this);
            manual.setHint("Plain text, e.g. Garlic bread");
            styleField(manual);
            manual.setSingleLine(true);
            form.addView(manual);
            Button addManual = outlineBtn("ADD ENTRY");
            addManual.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String name = manual.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("Type a dish name first");
                        return;
                    }
                    if (!FridgeSheet.addManualEntry(working, name)) {
                        toast("\"" + name + "\" is already on "
                                + FridgeSheet.DAY_NAMES[dayIdx]);
                        return;
                    }
                    manual.setText("");
                    renderEditEntries(entriesBox, working);
                }});
            form.addView(addManual);
            Button clearDay = dangerBtn("CLEAR DAY");
            clearDay.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    working.clear();
                    renderEditEntries(entriesBox, working);
                    toast(FridgeSheet.DAY_NAMES[dayIdx]
                            + " cleared — tap SAVE to write it");
                }});
            form.addView(clearDay);
            form.addView(text("\u203a = linked recipe. Changes write to the "
                    + "shared Sheet on SAVE; CANCEL leaves the day as-is. "
                    + "CLEAR DAY clears dishes only — the day's note "
                    + "stays (clear it from NOTES).",
                    13, MUTED));
            renderEditEntries(entriesBox, working);
            ScrollView sv = new ScrollView(this); sv.addView(form);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell("Edit " + FridgeSheet.DAY_NAMES[dayIdx] + " dinner", sv))
                    .setPositiveButton("SAVE", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            // A typed-but-not-added dish counts too.
                            String pending = manual.getText().toString().trim();
                            if (!pending.isEmpty())
                                FridgeSheet.addManualEntry(working, pending);
                            doWriteDinner(null, dayIdx,
                                    FridgeSheet.copyEntries(working),
                                    new Runnable() { public void run() {
                                        loadFridgeView(body);
                                    }});
                        }})
                    .setNegativeButton("CANCEL", null));
        } catch (Exception e) {
            Fetcher.log("edit dinner day error: " + e);
            toastLong("Couldn't open day editor: " + e.getMessage());
        }
    }

    void renderEditEntries(final LinearLayout box,
                           final List<FridgeSheet.DinnerEntry> working) {
        box.removeAllViews();
        if (working.isEmpty()) {
            TextView none = text("(nothing planned)", 15, MUTED);
            none.setTypeface(Typeface.create("serif", Typeface.ITALIC));
            none.setPadding(0, dp(6), 0, dp(10));
            box.addView(none);
            return;
        }
        for (int i = 0; i < working.size(); i++) {
            final int idx = i;
            FridgeSheet.DinnerEntry e = working.get(i);
            LinearLayout rowL = row();
            rowL.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = text("•  " + e.name + (e.linked() ? "  \u203a" : ""),
                    16, e.linked() ? DARKRED : INK);
            t.setPadding(0, dp(8), dp(8), dp(8));
            rowL.addView(t, weight());
            Button del = pillBtn("\u2715 Remove", false);
            del.setContentDescription("Remove " + e.name);
            del.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (idx < working.size()) working.remove(idx);
                    renderEditEntries(box, working);
                }});
            rowL.addView(del);
            box.addView(rowL);
        }
    }

    /**
     * Per-day cooking notes editor (v1.6.1): multiline, prefilled.
     * SAVE writes via dinnerNotes, CLEAR NOTE sends empty notes
     * (clears Sheet column D only — dishes stay), CANCEL touches
     * nothing. Plain LinearLayout in a ScrollView, try/catch + toast.
     */
    void dinnerNotesDialog(final LinearLayout body, final int dayIdx,
                           final String current) {
        try {
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            form.addView(text("Cooking instructions for "
                    + FridgeSheet.DAY_NAMES[dayIdx]
                    + " — shown under the day on the fridge list.",
                    14, MUTED));
            final EditText input = new EditText(this);
            input.setHint("e.g. Start the rice at 5, sauce on low, "
                    + "chicken rests 10 minutes…");
            styleField(input);
            input.setText(current == null ? "" : current);
            input.setSelection(input.getText().length());
            input.setSingleLine(false);
            input.setMinLines(4);
            input.setGravity(Gravity.TOP);
            input.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            form.addView(input);
            ScrollView sv = new ScrollView(this); sv.addView(form);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell(FridgeSheet.DAY_NAMES[dayIdx] + " notes", sv))
                    .setPositiveButton("SAVE", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            doWriteDinnerNotes(body, dayIdx,
                                    input.getText().toString().trim());
                        }})
                    .setNeutralButton("CLEAR NOTE", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            if (current == null || current.trim().isEmpty()) {
                                toast("No note on "
                                        + FridgeSheet.DAY_NAMES[dayIdx]
                                        + " to clear");
                                return;
                            }
                            doWriteDinnerNotes(body, dayIdx, "");
                        }})
                    .setNegativeButton("CANCEL", null));
        } catch (Exception e) {
            Fetcher.log("dinner notes dialog error: " + e);
            toastLong("Couldn't open notes editor: " + e.getMessage());
        }
    }

    /** Write notes off-thread, then reload the Fridge list. On failure
     *  (e.g. pre-v1.6.1 script) the editor reopens with the typed text
     *  intact, so nothing typed is lost; the Sheet is unchanged. */
    void doWriteDinnerNotes(final LinearLayout body, final int dayIdx,
                            final String notes) {
        final String url = fridgeUrl(), token = fridgeToken();
        new Thread(new Runnable() { public void run() {
            try {
                FridgeSheet.setDinnerNotes(url, token, dayIdx, notes);
                Fetcher.log("fridge dinnerNotes day=" + FridgeSheet.DAYS[dayIdx]
                        + " chars=" + notes.length());
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    toast(notes.isEmpty()
                            ? "✓ " + FridgeSheet.DAY_NAMES[dayIdx] + " note cleared"
                            : "✓ " + FridgeSheet.DAY_NAMES[dayIdx] + " note saved");
                    loadFridgeView(body);
                }});
            } catch (final Exception e) {
                Fetcher.log("fridge dinnerNotes error day="
                        + FridgeSheet.DAYS[dayIdx] + ": " + e.getMessage());
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    toastLong("Couldn't save note: " + e.getMessage());
                    dinnerNotesDialog(body, dayIdx, notes);
                }});
            }
        }}).start();
    }

    void confirmClearWeek(final LinearLayout body) {
        try {
            showDangerDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setTitle("Clear the whole week?")
                    .setMessage("Clear dishes AND notes for all seven "
                            + "days (Mon–Sun)? This removes them from the "
                            + "shared Sheet itself — everyone in your "
                            + "household will see the week empty. The shopping list "
                            + "is not touched.")
                    .setPositiveButton("Clear week", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            clearDinnerWeek(body);
                        }})
                    .setNegativeButton("Keep them", null));
        } catch (Exception e) {
            Fetcher.log("fridge clear week confirm error: " + e);
            toastLong("Couldn't open clear-week confirmation: " + e.getMessage());
        }
    }

    void clearDinnerWeek(final LinearLayout body) {
        final String url = fridgeUrl(), token = fridgeToken();
        new Thread(new Runnable() { public void run() {
            try {
                FridgeSheet.clearDinnerWeek(url, token);
                Fetcher.log("fridge dinnerClearWeek ok");
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    toast("✓ Week cleared — dishes and notes, all seven days");
                    loadFridgeView(body);
                }});
            } catch (final Exception e) {
                Fetcher.log("fridge dinnerClearWeek error: " + e.getMessage());
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    toastLong("Couldn't clear week: " + e.getMessage());
                    loadFridgeView(body); // unchanged server-side; show it
                }});
            }
        }}).start();
    }

    void confirmClearChecked(final LinearLayout body, final int done) {
        try {
            showDangerDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setTitle("Clear checked items?")
                    .setMessage("Delete " + done + " checked-off item(s) from the "
                            + "shared shopping list? This removes them from the "
                            + "Sheet itself — everyone in your household will see them gone.")
                    .setPositiveButton("Clear checked", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { clearChecked(body); }
                    })
                    .setNegativeButton("Keep them", null));
        } catch (Exception e) {
            Fetcher.log("fridge clear confirm error: " + e);
            toastLong("Couldn't open clear confirmation: " + e.getMessage());
        }
    }

    void clearChecked(final LinearLayout body) {
        final String url = fridgeUrl(), token = fridgeToken();
        new Thread(new Runnable() { public void run() {
            try {
                final int removed = FridgeSheet.clearChecked(url, token);
                Fetcher.log("fridge clear removed=" + removed);
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    toast("Cleared " + removed + " checked item(s) from the list");
                    loadFridgeView(body); // row numbers changed server-side
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    toastLong("Couldn't clear checked items: " + e.getMessage());
                    loadFridgeView(body);
                }});
            }
        }}).start();
    }

    void toggleFridgeItem(final LinearLayout body, final FridgeSheet.Item it) {
        final String url = fridgeUrl(), token = fridgeToken();
        final boolean newDone = !it.done;
        new Thread(new Runnable() { public void run() {
            try {
                FridgeSheet.toggleItem(url, token, it.row, newDone, it.title);
                Fetcher.log("fridge toggle row=" + it.row + " done=" + newDone);
                ui.post(new Runnable() { public void run() {
                    if (!isFinishing()) loadFridgeView(body);
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    toast("Couldn't update \"" + it.title + "\": " + e.getMessage());
                    loadFridgeView(body);
                }});
            }
        }}).start();
    }

    // ---------- Shared cookbook sync (v1.5.0) ----------
    // Pull-merge-push against the Recipes tab of the same shared Sheet:
    // recipesList -> SyncMerge (last-write-wins, tombstones, first-claim)
    // -> recipeUpsert/recipeDelete for whatever is still dirty. Runs on
    // launch, manually (library ↻ Sync / Settings SYNC NOW), and debounced
    // ~2.5s after any change. Dirty flags persist in recipes.json, so the
    // offline queue survives the app closing; failures retry with backoff
    // while the app is open and again on next launch/manual sync.
    private final Object syncLock = new Object(); // serializes performSync
    private final Object syncFlagLock = new Object(); // syncing/syncAgain only
    TextView settingsSyncView;

    static int visibleIn(List<Recipe> list) {
        int n = 0;
        if (list != null) for (Recipe r : list) if (!r.deleted) n++;
        return n;
    }

    String syncStatusText() {
        if (syncStatus != null && !syncStatus.isEmpty()) return syncStatus;
        if (!fridgeConfigured())
            return "Shared sync off — connect the Fridge Sheet in Settings "
                    + "to share this cookbook.";
        if (yourName().isEmpty())
            return "Set your name in Settings to start shared sync.";
        long t = fridgePrefs().getLong("last_sync_at", 0);
        int dirty = store == null ? 0 : store.dirtyCount();
        if (t <= 0) return "Not synced yet as " + yourName() + ".";
        return "Synced " + new SimpleDateFormat("MMM d, h:mm a", Locale.US)
                .format(new Date(t)) + " as " + yourName()
                + (dirty > 0 ? " · " + dirty + " change(s) waiting" : "");
    }

    void setSyncStatus(final String s) {
        syncStatus = s;
        Fetcher.log("sync status: " + s);
        ui.post(new Runnable() { public void run() { refreshSyncStatusView(); }});
    }

    void refreshSyncStatusView() {
        try {
            View v = getWindow().getDecorView().findViewWithTag("syncStatus");
            if (v instanceof TextView)
                ((TextView) v).setText("\u25cf  " + syncStatusText());
            if (syncStatusView != null)
                syncStatusView.setText("\u25cf  " + syncStatusText());
            if (settingsSyncView != null)
                settingsSyncView.setText(syncStatusText());
        } catch (Exception ignored) {}
    }

    /** Debounced sync after a change (fav/notes/cooked/edit/delete/...). */
    void scheduleSync() {
        if (!fridgeConfigured()) return;
        ui.removeCallbacks(debouncedSync);
        ui.postDelayed(debouncedSync, 2500);
    }

    void maybeSync(final String reason, final boolean manual) {
        try {
            if (!fridgeConfigured()) {
                setSyncStatus("Shared sync off — connect the Fridge Sheet "
                        + "in Settings to share this cookbook.");
                if (manual) notConfiguredDialog("Shared cookbook sync");
                return;
            }
            if (yourName().isEmpty()) {
                setSyncStatus("Set your name to start shared sync — the "
                        + "first person to sync a recipe owns it.");
                if (manual || !namePromptShown) {
                    namePromptShown = true;
                    promptNameDialog();
                }
                return;
            }
            synchronized (syncFlagLock) {
                if (syncing) { syncAgain = true; return; }
                syncing = true;
            }
            setSyncStatus("Syncing shared cookbook…");
            new Thread(new Runnable() { public void run() {
                String error = null;
                try {
                    performSync();
                    syncFailures = 0;
                    ui.removeCallbacks(retrySync);
                } catch (Exception e) {
                    error = e.getMessage() == null
                            ? "Sync failed." : e.getMessage();
                    syncFailures++;
                    int queued = store.dirtyCount();
                    setSyncStatus("Sync didn't finish — " + error
                            + (queued > 0 ? " " + queued
                                    + " change(s) queued; will retry." : ""));
                    // Offline queue retry with backoff while app is open.
                    ui.removeCallbacks(retrySync);
                    ui.postDelayed(retrySync,
                            Math.min(syncFailures, 5) * 60000L);
                } finally {
                    boolean again;
                    synchronized (syncFlagLock) {
                        syncing = false;
                        again = syncAgain;
                        syncAgain = false;
                    }
                    final String err = error;
                    ui.post(new Runnable() { public void run() {
                        refreshSyncStatusView();
                        if (openId != null && store.visibleById(openId) == null) {
                            toast("That recipe was deleted from the shared cookbook");
                            showLibrary();
                        } else if (openId == null) {
                            refreshList();
                        }
                        if (pendingOpenId != null) {
                            String id = pendingOpenId;
                            pendingOpenId = null;
                            Recipe found = store.visibleById(id);
                            if (found != null) {
                                openId = found.id;
                                scaleFactor = 1.0;
                                checkedIng.clear();
                                showDetail(found.id);
                            } else if (err == null) {
                                resultDialog("Recipe not found",
                                        "That linked recipe isn't in the "
                                                + "shared cookbook — it may "
                                                + "have been deleted by the "
                                                + "person who added it.");
                            }
                        }
                    }});
                    if (again) maybeSync("again", false);
                }
            }}).start();
        } catch (Exception e) {
            Fetcher.log("sync start error: " + e);
            toastLong("Couldn't start sync: " + e.getMessage());
        }
    }

    /**
     * Blocking pull-merge-push. Call off the UI thread. Also called
     * directly by PLAN DINNER so a just-added card is on the Sheet before
     * the dinner link points at it. Throws plain-language errors.
     */
    String performSync() throws Exception {
        synchronized (syncLock) {
            String url = fridgeUrl(), token = fridgeToken();
            String me = yourName();
            if (!FridgeSheet.isConfigured(url, token))
                throw new Exception("Fridge Sheet isn't connected.");
            if (me.isEmpty())
                throw new Exception("Set your name in Settings first.");
            store.currentOwner = me;
            List<Recipe> remote;
            try {
                remote = FridgeSheet.recipesList(url, token);
            } catch (Exception e) {
                throw syncError(e);
            }
            SyncMerge.Result merged = SyncMerge.merge(
                    new ArrayList<Recipe>(store.recipes), remote, me,
                    System.currentTimeMillis());
            store.replaceAll(merged.merged);
            Fetcher.log("sync pull remote=" + remote.size()
                    + " pulled=" + merged.pulled + " claimed=" + merged.claimed
                    + " adopted=" + merged.adopted
                    + " conflicts=" + merged.conflicts
                    + " toPush=" + merged.toPush.size());

            int pushed = 0, rejected = 0, truncated = 0;
            String rejectNote = "";
            for (Recipe r : merged.toPush) {
                Recipe current = store.byId(r.id);
                if (current == null || !current.dirty
                        || current.updatedAt != r.updatedAt) {
                    continue; // edited again mid-sync; next round pushes it
                }
                FridgeSheet.PushResult pr;
                try {
                    pr = r.deleted
                            ? FridgeSheet.recipeDelete(url, token, r, me)
                            : FridgeSheet.recipeUpsert(url, token, r);
                } catch (Exception e) {
                    store.save();
                    throw syncError(e);
                }
                Recipe keep = SyncMerge.applyPushResult(
                        store.byId(r.id), r, pr.applied, pr.serverRow);
                List<Recipe> all = new ArrayList<Recipe>(store.recipes);
                for (int i = 0; i < all.size(); i++)
                    if (all.get(i).id.equals(r.id)) { all.set(i, keep); break; }
                store.replaceAll(all);
                if (pr.applied) {
                    pushed++;
                    if (pr.truncated) truncated++;
                } else {
                    rejected++;
                    if (!pr.error.isEmpty()) rejectNote = pr.error;
                    Fetcher.log("sync push rejected id=" + r.id
                            + " reason=" + pr.reason);
                }
            }
            fridgePrefs().edit()
                    .putLong("last_sync_at", System.currentTimeMillis()).apply();
            String summary = "Synced " + new SimpleDateFormat("h:mm a", Locale.US)
                    .format(new Date()) + " as " + me + " · "
                    + store.visibleCount() + " recipe(s)"
                    + (pushed > 0 ? " · sent " + pushed : "")
                    + (merged.pulled > 0 ? " · received " + merged.pulled : "")
                    + (merged.claimed > 0
                            ? " · claimed " + merged.claimed + " as " + me : "")
                    + (truncated > 0 ? " · " + truncated
                            + " card(s) trimmed to fit the Sheet" : "")
                    + (rejected > 0 ? " · " + rejected + " change(s) not "
                            + "accepted" + (rejectNote.isEmpty() ? ""
                                    : ": " + rejectNote) : "");
            setSyncStatus(summary);
            Fetcher.log("sync done pushed=" + pushed + " rejected=" + rejected);
            return summary;
        }
    }

    /** Old deployment without the recipe actions answers "Unknown action"
     *  — turn that into the redeploy instruction instead of a dead end. */
    Exception syncError(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        if (m.contains("Unknown action"))
            return new Exception("The shared Sheet script is the old version "
                    + "without recipe sync. Paste the new Code.gs in Apps "
                    + "Script and redeploy as a NEW VERSION (same /exec URL, "
                    + "same token), then sync again. Shopping/dinner still work.");
        return e;
    }

    /** Deep link / fridge dinner tap: open the card, syncing first if this
     *  device doesn't have it yet. */
    void openRecipeById(String id) {
        try {
            Recipe r = store.visibleById(id);
            if (r != null) {
                openId = r.id;
                scaleFactor = 1.0;
                checkedIng.clear();
                showDetail(r.id);
                return;
            }
            pendingOpenId = id;
            if (openId == null) showLibrary();
            toast("Syncing to find that recipe…");
            maybeSync("deeplink", true);
        } catch (Exception e) {
            Fetcher.log("deep link error: " + e);
            toastLong("Couldn't open that recipe: " + e.getMessage());
        }
    }

    /** First-sync name prompt: generic presets (namePresets) or any
     *  free-text name. Ownership (delete rights) keys off this name. */
    void promptNameDialog() {
        try {
            LinearLayout form = col();
            form.setPadding(dp(20), dp(10), dp(20), dp(14));
            form.addView(text("This cookbook is shared through the Fridge "
                    + "Sheet. Who is using this device? The first person to "
                    + "sync a recipe owns it — only they can delete it. "
                    + "Everyone can still edit, favorite and add notes.",
                    15, INK));
            form.addView(fieldLabel("Your name"));
            final EditText nameIn = new EditText(this);
            nameIn.setHint("Your name");
            styleField(nameIn);
            nameIn.setSingleLine(true);
            form.addView(nameIn);
            LinearLayout chips = row();
            final List<Button> presetBtns = new ArrayList<Button>();
            final String[] presets = namePresets();
            for (int pi = 0; pi < presets.length; pi++) {
                final String preset = presets[pi];
                Button pc = chip(preset, false);
                pc.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        nameIn.setText(preset);
                        for (int k = 0; k < presetBtns.size(); k++)
                            styleChip(presetBtns.get(k),
                                    presets[k].equals(preset));
                    }});
                presetBtns.add(pc);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1);
                plp.setMargins(0, dp(4), pi == presets.length - 1 ? 0 : dp(6), dp(4));
                pc.setLayoutParams(plp);
                chips.addView(pc);
            }
            form.addView(chips);
            ScrollView nameSv = new ScrollView(this); nameSv.addView(form);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell("Your name", nameSv))
                    .setPositiveButton("Save & sync",
                            new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            String n = nameIn.getText().toString().trim();
                            if (n.isEmpty()) {
                                toast("Type a name first — e.g. Person 1, Person 2, or Fridge");
                                namePromptShown = false;
                                return;
                            }
                            fridgePrefs().edit().putString("your_name", n).apply();
                            store.currentOwner = n;
                            maybeSync("name", true);
                        }})
                    .setNegativeButton("Not now", null));
        } catch (Exception e) {
            Fetcher.log("name prompt error: " + e);
            toastLong("Couldn't open name prompt: " + e.getMessage());
        }
    }

    /** Bundled third-party notices (ZXing, Apache-2.0), read from the
     *  asset shipped in the APK so the notice travels with the app. */
    void licensesDialog() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("Recipe Box — MIT License (see the GitHub repo).\n\n");
            sb.append("ZXing core 3.5.4 — QR encode/decode for setup sharing.\n");
            sb.append("Copyright ZXing authors. Licensed under the Apache "
                    + "License, Version 2.0:\n\n");
            try {
                InputStream in = getAssets().open("third-party/ZXing-LICENSE.txt");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                sb.append(out.toString("UTF-8"));
            } catch (Exception e) {
                sb.append("Apache License 2.0 — http://www.apache.org/licenses/LICENSE-2.0\n"
                        + "(full text in third-party/ZXing-LICENSE.txt in the repo)");
            }
            sb.append("\n\nBundled fonts Pacifico and Playfair Display — "
                    + "SIL Open Font License (notices in the repo assets).");
            TextView t = text(sb.toString(), 12, INK);
            t.setTypeface(Typeface.MONOSPACE);
            t.setPadding(dp(20), dp(10), dp(20), dp(14));
            ScrollView sv = new ScrollView(this); sv.addView(t);
            showDlg(new AlertDialog.Builder(this, R.style.DialogTheme)
                    .setView(dialogShell("Open source licenses", sv))
                    .setNegativeButton("Close", null));
        } catch (Exception e) {
            toastLong("Couldn't open licenses: " + e.getMessage());
        }
    }

    void exportLog() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Recipe Box log");
        i.putExtra(Intent.EXTRA_TEXT, Fetcher.LOG.toString());
        startActivity(Intent.createChooser(i, "Export log"));
    }

    LinearLayout section(String s) {
        // Small-caps red section header over a red+gold double rule,
        // printed cookbook-page style (matches the title rule).
        LinearLayout wrap = col();
        wrap.setPadding(0, dp(16), 0, dp(6));
        TextView t = text(s, 14, RED, true);
        t.setTypeface(condensed());
        t.setLetterSpacing(0.24f);
        t.setPadding(0, 0, 0, dp(4));
        wrap.addView(t);
        wrap.addView(rule(RED, 2));
        wrap.addView(rule(GOLD, 1));
        return wrap;
    }

    /** Pressed-state wrapper: every tappable surface darkens/tints
     *  under the finger instead of sitting inert. */
    StateListDrawable stateBg(GradientDrawable normal, GradientDrawable pressed) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{}, normal);
        return s;
    }

    GradientDrawable tabBg(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        float r = dp(10), r2 = dp(3);
        g.setCornerRadii(new float[]{r, r, r, r, r2, r2, r2, r2});
        g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    void styleChip(Button b, boolean active) {
        b.setTextColor(active ? Color.WHITE : DARKRED);
        b.setBackground(stateBg(
                tabBg(active ? RED : TANLIGHT, active ? DARKRED : BORDER),
                tabBg(active ? DARKRED : PRESSEDPAGE, DARKRED)));
    }

    Button chip(String label, boolean active) {
        // Binder tab: active tab is cover-red, inactive is a tan index
        // card. 44dp tall so every chip is a real touch target.
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTypeface(condensed());
        b.setTextSize(14);
        b.setLetterSpacing(0.03f);
        b.setMinHeight(dp(44));
        b.setMinimumHeight(dp(44));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setSingleLine(true);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        styleChip(b, active);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, dp(4), dp(6), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    /** Compact pill for the Fridge list day rows (v1.6.1): cream page,
     *  red outline, small-caps red label. filled = red-tinted, used to
     *  flag a day that already has a note. Default Button min sizes
     *  are zeroed so the pill hugs its label; 40dp tall keeps it
     *  compact beside the day name without being fiddly. */
    Button pillBtn(String label, boolean filled) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTypeface(condensed());
        b.setLetterSpacing(0.08f);
        b.setTextSize(12);
        b.setTextColor(filled ? DARKRED : RED);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        b.setBackground(stateBg(
                roundStroke(filled ? PILLFILL : PAGE, 999, RED, 1),
                roundStroke(PILLFILL, 999, DARKRED, 1)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(6), dp(2), 0, dp(2));
        b.setLayoutParams(lp);
        return b;
    }

    GradientDrawable primaryBg(boolean pressed) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                pressed ? new int[]{DARKRED, DARKRED}
                        : new int[]{0xFFCE3238, RED});
        g.setCornerRadius(dp(8));
        g.setStroke(Math.max(1, dp(1)), DARKRED);
        return g;
    }

    /** Primary action: filled cover red, white condensed label,
     *  52dp tall, edges flush with the fields/cards around it. */
    Button bigBtn(String label, int color) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(condensed());
        b.setLetterSpacing(0.07f);
        b.setTextSize(15);
        b.setMinHeight(dp(52));
        b.setMinimumHeight(dp(52));
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        if (color == RED) {
            b.setBackground(stateBg(primaryBg(false), primaryBg(true)));
        } else {
            b.setBackground(stateBg(roundStroke(color, 8, DARKRED, 1),
                    roundStroke(DARKRED, 8, DARKRED, 1)));
        }
        b.setElevation(dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        return b;
    }

    /** Secondary action: cream fill, 1dp red outline, dark-red label. */
    Button outlineBtn(String label) {
        Button b = bigBtn(label, PAGE);
        b.setTextColor(DARKRED);
        b.setElevation(0);
        b.setBackground(stateBg(roundStroke(PAGE, 8, RED, 1),
                roundStroke(PILLFILL, 8, DARKRED, 1)));
        return b;
    }

    /** Destructive action: secondary shape, dark-red throughout, so
     *  Delete/Clear never reads as just another button. */
    Button dangerBtn(String label) {
        Button b = outlineBtn(label);
        b.setTextColor(DARKRED);
        b.setBackground(stateBg(roundStroke(PAGE, 8, DARKRED, 1),
                roundStroke(PILLFILL, 8, DARKRED, 1)));
        return b;
    }

    /** Two side-by-side buttons: equal weight, 8dp gutter, outer
     *  edges flush with the column. */
    void pair(View a, View b) {
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(0, -2, 1);
        la.setMargins(0, dp(4), dp(4), dp(4));
        a.setLayoutParams(la);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(0, -2, 1);
        lb.setMargins(dp(4), dp(4), 0, dp(4));
        b.setLayoutParams(lb);
    }

    GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    GradientDrawable roundStroke(int color, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = round(color, radiusDp);
        g.setStroke(Math.max(1, dp(strokeDp)), strokeColor);
        return g;
    }

    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); return l; }
    LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }

    TextView text(String s, int sp, int color) { return text(s, sp, color, false); }
    TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        t.setTypeface(serif(bold));
        t.setLineSpacing(0, 1.18f);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    void toastLong(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    static String join(List<String> l) { StringBuilder b = new StringBuilder(); for (String s : l) b.append(s).append(" "); return b.toString(); }
    static String joinCats(List<String> l) {
        StringBuilder b = new StringBuilder();
        if (l != null) for (String c : l) {
            if (b.length() > 0) b.append(" · ");
            b.append(c);
        }
        return b.toString();
    }
    static String joinLines(List<String> l) { StringBuilder b = new StringBuilder(); for (String s : l) b.append(s).append("\n"); return b.toString().trim(); }
    static List<String> splitLines(String s) {
        List<String> out = new ArrayList<String>();
        for (String p : s.split("\\n")) { p = RecipeParser.cleanLine(p); if (!p.isEmpty()) out.add(p); }
        return out;
    }
}
