# Recipe Box — build notes

v1.3.0 (versionCode 6), minSdk 26 / targetSdk 34, framework-only Java, programmatic views.
Manual pipeline `./build.sh` (aapt → javac → d8 → zipalign → apksigner, debug key).
No Gradle (Java networking blocked on this VM).
Published: https://github.com/Th1rdm4n/recipe-box (public, MIT).
STANDING INSTRUCTION (Matthew, Dec 19 2026): keep the GitHub repo updated on
every revision without asking — push source + release APK each version, scrub
any personal data, never commit secrets/tokens.

## Share flow
- Registers as share target: ACTION_SEND text/plain, label "Save to Recipe Box".
  In Chrome: ⋮ → Share → Save to Recipe Box. Extracts first URL from shared text,
  fetches page (desktop UA, mobile UA fallback, redirects, gzip), parses, saves,
  opens the card. Dedupe by source URL (re-sharing updates, keeps favorite/notes/cooked).
- Shared plain text with no URL saves as a manual card with the text in notes.
- Also: + Paste link, + Manual recipe in the library.

## Parser layers (RecipeParser.java)
1. schema.org Recipe JSON-LD (handles @graph, arrays, HowToStep/HowToSection,
   ISO8601 durations, yield, nutrition, aggregateRating).
2. Microdata itemprop fallback.
3. Heuristic: lists after Ingredients/Instructions headings + og tags
   (card flagged "double-check quantities").
4. Link-only save with "couldn't parse" note — never loses the link.

## "Summarize" — honest note
No AI API / no key. Summary is extraction-based: first 1–2 sentences of the
recipe description + difficulty guess (Easy/Moderate/Project from step/ingredient
counts). The real win is structured data only — blog story/ads never enter the card.

## Storage / UI
- recipes.json in filesDir (atomic tmp+rename). Fields incl. favorite, notes,
  cookedCount, lastCooked, tags, parseNote.
- Library: search, All/Favorites/Recent chips, sort Recent/A-Z/Most cooked,
  image download+cache (cacheDir) with placeholder.
- Card: hero image, scaler ½×/1×/2×/3× (numbers, fractions, mixed, unicode
  fractions, ranges, glued units like 200g), ingredient tap-to-strike checklist,
  numbered steps with section headers, notes, favorite, mark cooked,
  open original, share formatted text, edit, delete.
- Log export from library header (fetch/parse diagnostics).

## Fridge Sheet connection (v1.2, FridgeSheet.java) — optional
Connects to the Fridge Hub shared shopping/dinner Google Sheet through the
same Apps Script web app the fridge tablet uses. No server changes.
- Setup: library header "Fridge" button (or tap a card's fridge buttons
  unconfigured -> routed there). Paste the same /exec URL + token as Fridge
  Hub Settings; stored in SharedPreferences ("recipebox": fridge_url /
  fridge_token) on the phone only. Never hardcoded/logged/committed — log
  lines carry action + counts only, and network exception messages (which
  can embed the URL+token) are replaced with plain language. TEST CONNECTION
  does action=get and reports shopping/dinner counts; a passing test also
  saves. Disconnect forgets URL+token. App works fully without it.
- API contract (all GET, token-gated, JSON, 302 redirect followed by hand,
  12s connect / 20s read timeouts, all params URLEncoder UTF-8):
    ?token=T&action=get                    -> {ok, shopping:[{row,item,done,by}], dinner:[{day,menu}]}
    ?token=T&action=add&item=X&by=Y        -> {ok, row, item}
    ?token=T&action=dinner&day=Mon&menu=X  -> {ok, day, menu}
  Errors {ok:false,error:"..."} surface verbatim; non-JSON body (sign-in
  page) gets the Execute-as-Me/Anyone hint. Same normalizeUrl rules as
  Fridge Hub (https, /exec, query stripped, /dev rejected).
- ADD TO SHOPPING LIST (card, under ingredients): checklist of ingredients
  AS CURRENTLY SCALED (½×/1×/2×/3× selection), all checked, uncheck what
  you have. Confirm: action=get first, skip exact-match (case-insensitive,
  trimmed) items already on the list UNCHECKED (checked-off items don't
  block re-adding; duplicate lines within the recipe also skip), then one
  action=add per remaining item, sequentially, by="Recipe Box", with
  progress. Report is honest: "Added N, skipped M already on list"; a
  mid-batch failure stops the batch (no timeout pile-up) and reports
  "Added X of Y" + error + retry note (retry dedupes what landed).
- PLAN DINNER (card): Mon-Sun picker, action=get first; if that day has a
  menu, confirm overwrite showing the existing text (same title = no-op
  message); sets menu to the recipe title via action=dinner.
- No-ingredient cards (video/link-only): shopping button disabled with the
  reason shown; PLAN DINNER still works.
- Also in v1.2 (already in the source tree, not in the v1.1 APK or
  published v1.1 source): parser leading-glyph cleanup (cleanLine/cleanStep
  strips scraped ☐/bullets/step numbers; Recipe.fromJson cleans on load).
- Limits: one add call per ingredient, so a big recipe takes a few seconds
  (progress shown). Dedupe is exact-match only — "1 cup flour" vs
  "2 cups flour" both land. v1.2 connection NOT yet tested against the
  live Sheet (v1.1 on-device verified by Matthew Dec 19 2026 — Love and Lemons chimichurri heuristic parse; v1.2 connection itself untested); logic covered
  by tests/TestFridge.java.

## v1.2.1 — checkbox glyph cleanup
Matthew's on-device screenshot (Dec 19 2026, Love and Lemons chimichurri)
showed ingredients rendering "☐ ☐ ⅓ cup..." — the scraped text carried its
own checkbox glyph and the UI adds another. RecipeParser.cleanLine/cleanStep
now strip leading checkbox/bullet glyphs (☐ ☑ □ ▪ • - * etc.) and normalize
punctuation spacing ("1 garlic clove , minced" -> "1 garlic clove, minced")
across all parser layers, caption extraction, manual/edit entry, and on
load from recipes.json (already-saved cards fix themselves). HowToSection
headers ("— Bake —") are preserved. Fixture tests in TestParser/TestVideo.


Fetch resilience (v1.2.1): recipe-page fetch sends fuller browser-like
headers (Accept/Accept-Language/Referer/Sec-Fetch-*), retries desktop ->
mobile -> Firefox UA, then AMP/print variants (?output=1, /amp,
?outputType=amp, ?print=1) for Dotdash Meredith domains (Simply Recipes /
Allrecipes / Serious Eats et al. — on-device Dec 19 2026 a SimplyRecipes
link saved link-only, bot-blocked as predicted). Blocked/captcha pages are
detected and not parsed as recipes. Link-only cards use the shared title
(EXTRA_SUBJECT / shared text) instead of the bare domain, carry the HTTP
status in the parse note, and get a RETRY FETCH button. Every attempt's
HTTP status is logged for the export. Honest limit: some sites will still
block every variant — link-only + open-original remains the fallback.

## Limits
- Paywalled / bot-blocked / JS-only sites may fail to fetch or parse → link-only card.
  From this VM, Allrecipes/Simply Recipes/Budget Bytes bot-blocked the fetch;
  King Arthur Baking parsed fully (16 ingredients, 22 steps). Phone fetches use
  the same UA approach; results may vary by site.
- Video/social links (v1.1, VideoImport.java): TikTok/YouTube via public
  oEmbed (title=caption, author, thumbnail); Instagram/Facebook via og: tags
  with mobile UA (Instagram oEmbed needs a token). Caption/description/shared
  text is mined for ingredient lines (quantity+unit, bullets/emoji, section
  headings, inline comma lists), numbered/verb-led steps, times, yield.
  Extracted cards flagged "extracted from caption — double-check"; otherwise a
  video card (thumbnail, author, platform badge, PLAY VIDEO opens original).
  LIMIT: no video transcription — audio is never heard, caption text only.
  Private/login-walled posts may yield link-only. Re-sharing a video keeps
  manually added ingredients if extraction comes back empty.
- Scaler only scales a leading quantity; "juice of 1 lemon" won't scale.
- Image hotlinking may fail on some CDNs → placeholder.

## v1.2.2 (Dec 20 2026, from Matthew's screenshots)
- Simply Recipes Classic Roast Beef parsed fully on-device (fetch resilience
  confirmed). Love and Lemons chimichurri still showed double checkbox: the
  saved glyph was a variant outside v1.2.1's explicit strip set. cleanLine
  now strips whole symbol blocks (U+2190–U+2BFF, private-use U+E000–U+F8FF
  icon fonts, zero-width) repeatedly, decodes double-encoded entities, and
  runs at parse, on load, AND at render (MainActivity ingredient/step rows).
- Times normalize: PT308M and stored "308 min" display "5 hr 8 min";
  "180 min" -> "3 hr" (duration() carry + normalizeTimeText at display in
  metaLine/card times, so already-saved cards fix themselves).

## Tests
tests/TestParser.java — 42 desktop JVM checks (JSON-LD @graph fixture,
heuristic blog, microdata, link-only, scaler cases, URL extraction), all pass.
tests/TestVideo.java — 25 checks (platform detection, 4 caption fixtures,
oEmbed/og shapes), all pass. Live oEmbed verified from VM Dec 19 2026 for
both YouTube and TikTok (public endpoints returned JSON).
tests/TestFridge.java — 33 checks (URL building/encoding incl. fractions/&/+,
normalizeUrl accept/reject, dedupe partition, get-response parsing, server
error surfacing), all pass. No network in tests.
Run: javac with org.json jar + Recipe/RecipeParser/Scaler (TestVideo adds
VideoImport; TestFridge adds Fetcher/FridgeSheet), optional real HTML file arg.

## v1.3.0 vintage cookbook redesign (Dec 20, 2026)
Matthew asked for a vintage cookbook UI after a Betty Crocker's Cookbook
photo (red cover, white script + bold COOKBOOK, photo grid). Pure visual
redesign — share target, parser, video import, scaler, checklist, Fridge
Sheet flows unchanged (all 25 click listeners + dialogs traced in code).
- Palette: cover red #C1272D / dark red #8F1D22, cream page #FFF8E7 /
  #FFFCF2, brown-black ink, gold #C99700 + tan accents.
- Library header = red cover band: white script "Recipe Box" (Pacifico)
  over letterspaced condensed "C O O K B O O K"; Fridge/Log as outlined
  cream buttons. Detail header same band with script "Recipe Card".
- Fonts bundled as assets (build.sh now passes -A assets): Pacifico
  (script) + Playfair Display (display serif), both SIL OFL 1.1 with
  license files in assets/fonts/. Framework serif body, sans-serif-
  condensed buttons/section headers. Asset-load failure falls back to
  framework cursive/serif.
- Filter/sort/favorite/scaler chips = binder tabs (active red, inactive
  tan index card, top corners rounded).
- Library cards = table of contents: Playfair title, dotted leader to
  total time in red, thumbnail in red cover-photo frame, cream page card
  with tan border.
- Recipe detail = printed cookbook page: bordered cream page, hero in red
  frame, Playfair title over red+gold double rule, red letterspaced
  INGREDIENTS/INSTRUCTIONS/NOTES headers with rules, italic source footer
  ("— source · from the Recipe Box Cookbook —").
- Buttons: red primary (Paste link, ADD TO SHOPPING LIST, PLAY VIDEO,
  RETRY FETCH, TEST CONNECTION), cream outlined-red secondary (Manual
  recipe, PLAN DINNER, Save notes, Open original, Share card, SAVE).
  Dialogs get red accent theme (DialogTheme). Status/nav bars dark red.
- Launcher icon: red cover, cream page with red spine + gold lines.
- Tests: 100/100 desktop (TestParser 42, TestVideo 25, TestFridge 33).
  No emulator on this VM — on-device visual check is Matthew's screenshot.

## v1.4.0 (Dec 20, 2026, from Matthew's live Fridge test)
Live test 12:54 AM: TEST CONNECTION ok (shopping=0 dinnerDays=1), PLAN
DINNER Tue set ok, but ADD TO SHOPPING LIST added 6 when he meant 2.
Root cause: v1.2/v1.3 picker was AlertDialog multi-choice defaulting
ALL ingredients checked with small stock checkboxes + "uncheck what you
have" message; tapping the 2 he wanted unchecked them, adding the rest.
- Picker rebuilt custom: big ☑/☐ rows rendered from one boolean[],
  tap flips + re-renders row, live "N of M checked" count, Select
  all/none, "Add checked" sends exactly FridgeSheet.selectedItems()
  (desktop-tested). Log line "fridge add picker checked=N of M".
- Gear ⚙ top-right of library = Settings dialog: Fridge Sheet
  connection + Export log moved there (Log button gone from header).
- Fridge button now opens a viewer: dinner Mon–Sun + shopping list
  (☐ to buy / ☑ done, added-by shown) from the Sheet GET, REFRESH
  button, tap item toggles done via Code.gs toggle action (row + item
  title verified server-side), then reloads. Not-configured state
  routes to connection settings.
- Launcher label fixed: activity android:label="Recipe Box" (was
  "Save to Recipe Box", showed wrong in app drawer); share target
  intent-filter label stays "Save to Recipe Box". Badging confirms
  launchable-activity label 'Recipe Box'.
- Tests: 107/107 desktop (TestParser 42, TestVideo 25, TestFridge 40
  incl. 7 new selection/toggle checks). No emulator — new dialogs
  traced in code, on-device tap test is Matthew's.

## v1.4.1 (Dec 20, 2026)
Settings gains VIEW ON GITHUB (opens github.com/Th1rdm4n/recipe-box);
version footer now reads the installed versionName instead of hardcoded.

## v1.4.2 (Dec 20, 2026, from Matthew's live log)
Live log 1:04-1:06 AM confirmed v1.4.1: Fridge viewer (shopping=6
dinnerDays=2), toggles done=true, picker checked=2 of 8 -> added=2
exact, re-add selected=4 added=2 skipped=2 (dedupe works). Only issue:
checked-off items stayed visible in the Fridge viewer after refresh.
- Fridge viewer hides done items by default; "N checked off — tap to
  show" reveals them struck-through/muted (HIDE CHECKED to re-hide,
  local re-render, no refetch). Every viewer open resets to hidden;
  checking an item off reloads and it disappears. All-done state:
  "All N item(s) checked off."
- CLEAR CHECKED (N) button with confirm dialog: deletes checked rows
  from the shared Sheet via Code.gs action=clear — already present in
  his live deployment, NO redeploy needed. Server rewrites unchecked
  rows in place (row numbers change), so viewer reloads after; log
  "fridge clear removed=N", toast reports count. Confirm text warns
  fridge/Kelly see them gone too.
- FridgeSheet.Data.doneCount()/visibleShopping(showChecked) +
  clearChecked() desktop-tested. Tests: 112/112 (TestParser 42,
  TestVideo 25, TestFridge 45 incl. 5 new hide/clear checks).
  No emulator — dialogs traced in code, on-device tap test is Matthew's.

## v1.4.3 (Dec 20, 2026) — backup / restore via file picker (Drive)
Matthew asked for backup so saved data won't get lost. Framework-only SAF,
no OAuth / Play Services / new permissions:
- Settings (⚙) gains a BACKUP section: BACK UP TO DRIVE ->
  ACTION_CREATE_DOCUMENT (application/json, suggested
  recipe-box-backup-YYYYMMDD.json), hint "Pick your Google Drive folder";
  RESTORE FROM BACKUP -> ACTION_OPEN_DOCUMENT. Drive is just a folder the
  user picks; system grants one-file access. Picker cancel = toast,
  nothing changed. Last-backup timestamp stored (prefs last_backup_at) and
  shown in Settings, updated in place after a successful write.
- Envelope (Backup.java, pure logic): {app:"recipe-box", version:1,
  exportedAt, appVersion, data:{recipes:[full cards incl. notes/favorites/
  cookedCount/lastCooked/tags], settings:{sort}}}. EXCLUDED: Fridge Sheet
  URL + token — sanitizeSettings strips fridge_url/fridge_token and any
  token/secret/password/fridge key on export AND import; UI says reconnect
  the Fridge connection after restoring on a new phone.
- Restore validates before touching the store (empty / corrupt JSON /
  wrong app / newer format / missing data / damaged entry all rejected
  with plain-language dialog, cookbook untouched, 25 MB cap). Then
  MERGE vs REPLACE ALL dialog (counts + backup date); REPLACE ALL gets a
  second confirm. Merge keeps existing cards exactly, adds non-duplicates
  (dedupe by id, else sourceUrl+title normalized; duplicates inside the
  backup collapse; id-less/duplicate ids re-minted). Library refreshes,
  toast + log report added/skipped or replaced counts, real errors logged.
- Store.replaceAll() persists merge/replace atomically via existing save().
- Tests: tests/TestBackup.java 36 checks (round-trip all fields, secret
  exclusion export+import, wrong-app/corrupt/empty/newer-version/missing
  rejected, merge dedupe by id and url+title, existing-notes-win).
  Suite total 148/148 (TestParser 42, TestVideo 25, TestFridge 45,
  TestBackup 36). No emulator — SAF picker + dialogs traced in code,
  on-device tap test is Matthew's.

## v1.4.4 (Dec 20, 2026) — FRIDGE HUB launcher button
Kelly may pull the Duet off the (magnetic) fridge to cook with Recipe Box;
she needs one tap back to the Fridge Hub calendar.
- Header gains a second row under the script title (readable on phone
  portrait and Duet landscape alike): outlined "Fridge list" (the existing
  Sheet dinner/shopping viewer, renamed from "Fridge" for clarity; dialog
  title renamed to match) beside a filled-cream "⌂ FRIDGE HUB" button.
  Recipe-card header gets FRIDGE HUB too — that's the cooking screen.
  Gear/Settings stays top-right of the library header.
- launchFridgeHub(): getLaunchIntentForPackage("com.muse.fridgehub") +
  FLAG_ACTIVITY_NEW_TASK (brings Fridge Hub's existing task forward),
  try/catch, attempt/result logged ("fridge hub launch ..."). Not
  installed -> dialog "Fridge Hub isn't installed on this device..." —
  expected on a phone without Fridge Hub, not an error.
- Manifest <queries><package android:name="com.muse.fridgehub"/></queries>
  is REQUIRED: targeting SDK 34, Android 11+ package visibility otherwise
  makes getLaunchIntentForPackage return null even when Fridge Hub is
  installed. Verified present in the compiled APK manifest (aapt xmltree).
- No other flow changed; version footer already reads versionName.
- Backup of previous build: Recipe-Box-v1.4.3-code10-backup.apk.
- Tests: 148/148 desktop (TestParser 42, TestVideo 25, TestFridge 45,
  TestBackup 36). No emulator — button/dialog traced in code, on-device
  tap test is Matthew's (phone: not-installed dialog if no Fridge Hub;
  Duet: launches Fridge Hub calendar).

## v1.4.5 (Dec 20, 2026) — shopping picker opt-in (root cause)
Matthew again: "added ALL instead of checked." Root cause was NOT a
regression in selectedItems() — payload always equaled the checked set.
The picker still OPENED with every ingredient checked (v1.4.1 enlarged
rows/count but kept the all-checked default), so tapping wanted items
unchecked them. His v1.4.1 log success meant he had un-tapped the rest.
- Picker opens with NOTHING checked; tap exactly what to add.
- ADD button label = "ADD N TO SHOPPING LIST", disabled at 0.
- Select all/none kept; live "N of M checked"; rows render from the one
  boolean[] (FridgeSheet.newSelection/toggleSelection/setAllSelection/
  addButtonText/canAdd, desktop-tested incl. his tap-wanted flow).
- Log: picker checked=N sent=N; add checked/sent/added/skipped.
- Backup: Recipe-Box-v1.4.4-code11-backup.apk.
- Tests: 156/156 (TestParser 42, TestVideo 25, TestFridge 53 incl. 8 new
  picker checks, TestBackup 36). No emulator — tap test is Matthew's.

## v1.5.0 (Dec 20, 2026) — shared cookbook sync via the Fridge Sheet
Matthew/Kelly/fridge Duet share one cookbook through the same Apps Script
Sheet (canonical backend: fridge-hub/apps-script/Code.gs, Recipes tab).
Decisions: delete only by the person who added it; favorites/notes/cooked
shared; a dinner day can link to a recipe.
- REQUIRES the new Code.gs pasted + redeployed as a NEW VERSION (same
  /exec URL, same TOKEN). Old deployment answers "Unknown action" and the
  app turns that into redeploy instructions; shopping/dinner keep working.
- Model: stable UUID, owner (first to sync a card claims it), updatedAt
  (epoch ms, last-write-wins), deleted tombstone (kept in store, hidden,
  synced), dirty flag = offline push queue persisted in recipes.json.
  Pre-sync cards migrate on load (UUID/updatedAt backfilled, dirty).
- Settings "Your name" (Matthew/Kelly/Fridge presets or free text);
  first sync with no name prompts. Name is identity for delete rights.
- Sync engine (SyncMerge.java pure + MainActivity): launch, manual
  (library ↻ Sync / Settings SYNC NOW), debounced 2.5s after changes
  (import/manual/edit/favorite/cooked/notes/delete/restore). Pull
  recipesList -> merge LWW (equal-ts dirty local bumps past tie; clean
  adopts server) -> push dirty via POST recipeUpsert/recipeDelete
  (form body, 302 followed by GET; JSON too big for GET URL). Status line
  in library + Settings. Failure keeps dirty queue, retries 1-5 min
  backoff while open, next launch/manual otherwise. Ownerless duplicate
  of a synced card (same sourceUrl+title, both phones pre-sync) folds
  into the remote id merging favorite/notes/cooked.
- Delete UI owner-only: non-owner gets disabled Delete + "Only <owner>
  can delete this recipe — <owner> added it..." (dynamic). Server
  enforces too (payload owner vs stored owner; upsert preserves stored
  owner, anyone may edit; delete/resurrect owner-only).
- PLAN DINNER sends dinnerSet day+menu+recipeId (syncs the card first so
  the fridge tap can find it); already-planned check compares recipeId.
  Fridge viewer marks linked days "📖 tap for recipe".
- Deep link: intent extra "recipe_id" (aliases recipeId,
  com.muse.recipebox.RECIPE_ID) or recipebox://recipe/<uuid>; opens the
  card, syncing first if missing on this device.
- Backup/restore merge by id still, now LWW: newer same-id copy (incl.
  tombstone) updates, older skipped; added/updated marked dirty for next
  sync; your_name in envelope settings, restored only if device has none.
  Fridge URL/token still never in backups.
- Code.gs: Recipes tab auto-create id/owner/updatedAt/deleted/json;
  json >45k stripped (prose, line caps, list tails, _truncated flag) to
  fit the 50k Sheets cell cap; Dinner gains column C recipeId
  (absent param preserves link, "" unlinks; get returns recipeId);
  dinnerSet alias; shopping/shifts backward compatible.
- Tests: desktop 193/193 (TestParser 42, TestVideo 25, TestFridge 53,
  TestBackup 36, TestSync 37 new: merge/tombstone/owner/dinner/
  first-claim/conflict/backup-LWW) + fridge-hub tests/TestCodeGs.js
  28/28 Node mock-Sheets (owner/stale/tombstone/45k/dinner compat) +
  node --check on Code.gs. No emulator — on-device tap test is
  Matthew/Kelly's (name prompt, sync status, non-owner delete, dinner
  link tap from fridge).
- Backup: Recipe-Box-v1.4.5-code12-backup.apk.

## v1.6.0 (Dec 20, 2026) — scroll fix, categories, multi-dish dinner days
Matthew: "When u click on check boxes in a recipe card, the screen
resets to the top" + categories + multiple recipes per dinner day.
- SCROLL FIX root cause: ingredient row click toggled checkedIng then
  called showDetail(), rebuilding the whole screen in a fresh
  ScrollView at scrollY=0. Now renderIngredientRow() restyles the one
  row in place (☑/☐, muted + strikethrough); no re-render. Same-card
  rebuilds that remain (scaler/favorite/cooked/category save) capture
  and restore the detail ScrollView scrollY (detailSv/detailId).
- Categories (Categories.java): exact set desserts, condiments,
  breakfast, sides, chicken, pork, steak, seafood, sandwich, coffee;
  multi per recipe. Card JSON gains "categories" array +
  "categoriesManual" (syncs + backs up, no format bump; old
  cards/backups read empty). Library counted chips row (All + ten +
  Uncategorized, sideways scroll) filters browse; card shows category
  chips (tap = browse that category) + ✎ Categories picker (toggle
  chips, Use auto-suggestions, Save). Auto-suggest: title/schema
  keywords full map, ingredients distinctive mains only, word
  boundaries (hamburger≠ham, eggplant≠egg), broth/stock + fish-sauce
  blanking, coffee cake→desserts, ham steak→pork, steak sauce→
  condiments. applyAuto fills ONLY empty + non-manual (manual "none"
  sticks). First-launch migration in Store.load auto-tags existing
  uncategorized, dirty for sync, updatedAt NOT bumped (newer manual
  edit elsewhere still wins LWW). Import/manual save auto-tag;
  re-import preserves hand picks. Backup.parse auto-tags old backups.
- Dinner entries (shared spec with Fridge Hub + Code.gs): day = list
  of {name, recipeId?}; Sheet B menu = names joined " + ", C = JSON
  entries (authoritative); get returns entries + recipeId=first
  linked (old-client compat). Client parse: entries if present (array
  or JSON string; empty = cleared even if menu lingers), else legacy
  menu+recipeId single entry, empty menu = none. Write =
  dinnerEntries POST form (day + entries JSON string); against a
  pre-redeploy script, 0-1 entry days fall back to legacy dinnerSet,
  multi-entry throws the redeploy instruction and changes nothing.
  REQUIRES new Code.gs redeployed as NEW VERSION for multi-dish days.
- PLAN DINNER: fetch day first; empty sets directly; planned day
  dialog lists entries (📖 = linked) with ADD TO DAY / REPLACE ALL /
  CANCEL. ADD dedupes same recipeId (toast "already planned") and
  upgrades a same-name unlinked entry in place. Card syncs first as
  before so fridge taps resolve.
- Fridge list viewer: per-day EDIT -> staged editor (delete entry,
  add manual text entry, CLEAR DAY, SAVE writes dinnerEntries +
  reloads; CANCEL touches nothing; typed-but-unadded dish counts on
  SAVE). Entries listed per day, 📖 linked entries tap to the card.
- Tests: 280/280 desktop (TestParser 42, TestVideo 25, TestFridge 78
  incl. 25 new dinner-entry checks, TestBackup 36, TestSync 37,
  TestCategories 62 new). No emulator — dialogs traced in code,
  on-device tap test is Matthew's.
- Backup: Recipe-Box-v1.5.0-code13-backup.apk.

## v1.6.1 (Dec 20 2026) — pretty EDIT/NOTES pills, per-day notes, clear week
Matthew's screenshot: Fridge list DINNER THIS WEEK with big beige EDIT
blocks per day. Asked prettier Edit buttons, a NOTES button beside it
(Kelly cooking instructions), and whether day menus overwrite weekly.
- WEEK BEHAVIOR (verified in code): Mon-Sun are persistent slots keyed
  only by day name (FridgeSheet.DAYS / Sheet Dinner rows). No date or
  week key anywhere in the client, no Calendar/LocalDate dinner logic,
  no auto-clear/rollover. A menu stays until replaced (PLAN DINNER
  REPLACE ALL / day editor SAVE) or cleared (CLEAR DAY / CLEAR WEEK).
  The viewer now says so in one line above CLEAR WEEK.
- Day rows: compact pill buttons (pillBtn: cream PAGE bg, red outline,
  red condensed small-caps, 12sp, 10x4dp padding, min sizes zeroed,
  fully rounded) — "✎ EDIT" + "📝 NOTES" beside the day name (name
  takes leftover width, pills wrap labels, entries + note below full
  width, so no phone-width overflow). NOTES pill is red-tinted filled
  when the day already has a note.
- Notes (shared spec with Fridge Hub/Code.gs): Sheet Dinner column D;
  get rows carry notes; write = GET action=dinnerNotes&day=Mon&notes=X
  (token like others; empty notes clears D only). Entry writes never
  touch notes; CLEAR DAY clears entries only (editor text says so);
  notes clear only in the notes dialog or CLEAR WEEK. Note shows
  under the day's entries, italic, "📝 " prefix. NOTES opens a
  multiline editor (prefilled, SAVE / CLEAR NOTE / CANCEL, plain
  LinearLayout+ScrollView, try/catch+toast); save reloads the viewer.
  Pre-v1.6.1 script ("Unknown action") -> redeploy instruction, Sheet
  unchanged, editor reopens with the typed text so nothing typed is
  lost. Note text never logged (day + char count only).
- CLEAR WEEK button in the dinner section with confirm: GET
  action=dinnerClearWeek clears entries+notes all 7 days server-side;
  shopping untouched. Old script -> same redeploy message.
- Parse hardening: notes absent (legacy row) / JSON null / "" -> no
  note; string trimmed at ends, internal line breaks kept; object
  form {text|value|note} unwrapped instead of printing raw JSON.
- Tests: 297/297 desktop (TestParser 42, TestVideo 25, TestFridge 95
  incl. 17 new notes/clear-week checks, TestBackup 36, TestSync 37,
  TestCategories 62). No emulator — dialogs traced in code, on-device
  tap test is Matthew's. REQUIRES new Code.gs redeployed as NEW
  VERSION for notes/clear-week writes (viewer + dishes keep working
  against the old script; notes just read as absent).
- Backup: Recipe-Box-v1.6.0-code14-backup.apk.

## v1.7.0 (Dec 20 2026) — commercial-grade UI polish pass
Matthew: "Looks for any flaws in the UI and really polish it up overall.
I want this looking like an expensive paid commercial app." Pure visual/
interaction polish — no functional changes; every button/dialog path
traced (56 click listeners, 22 dialogs, all now through one styling
wrapper). Design system documented at the palette in MainActivity:
type scale 28/18/16/14/13, 8dp spacing grid, primary = filled red
52dp, secondary = cream/red-outline, destructive = dark-red outline,
binder-tab chips 44dp, dialog typography (Playfair title, serif
message, condensed buttons; destructive positive + neutral choices in
dark red). Contrast audited: MUTED darkened #7A6A58 -> #6E5D49
(5.1:1 -> 6.2:1 on page, 4.2:1 -> 5.1:1 on tan); every text color
now clears WCAG AA on every surface it sits on; gold/tan are
decorative-only. Pressed states on every tappable surface.
Flaws found & fixed, by surface:
- Header: subtitle double-spaced ("C O O K B O O K" + letterspacing);
  gear/back/Fridge buttons under 44dp; no pressed feedback; added gold
  foil edge rule; button pair edges now flush with the band padding.
- Library: search field stock-styled vs the rest; chips could clip
  (default Button min-width); category row gave no scroll hint (fading
  edge added); sync line unaligned with its button; no recipe count;
  empty states were a plain left-aligned paragraph (now ornament +
  display headline + body, distinct empty vs no-match).
- Cards: "Total …" printed twice (dotted leader + meta line); square
  photo corners poked past the frame; 3dp corners vs everything else;
  no elevation/pressed state; meta/category/source lines could wrap
  ragged (now single-line ellipsis); 🏷 emoji -> small-caps red text.
- Detail: Total duplicated again (meta + times line — second line now
  only the Prep/Cook split); parse warning was plain red text (now a
  tinted callout); play badge glyph off-center; scaler chips uneven
  widths; ingredient rows ~34dp with no separators (now 48dp +
  hairlines + pressed tint); disabled shopping button white-on-tan
  2.3:1 (now muted-on-tanlight); Edit/Delete were small chips, Delete
  indistinguishable and alpha-washed when disabled (now full secondary
  + destructive pair, proper disabled style); step numbers same ink as
  body (now dark-red bold); summary/byline spacing ragged.
- Dialogs (all 22): stock Material title/message/buttons inside a
  vintage app; form padding 16/8 inconsistent; paste-link field was a
  bare EditText touching the dialog edges; manual/edit fields had no
  labels; plan-dinner used stock list rows (now styled day buttons,
  same callback); category dialog title embedded the full recipe title
  (now "Categories" + subtitle); name-preset chips never moved their
  highlight on tap; Settings had three competing red primaries and
  plain-text section heads (now section rules, one primary: SYNC NOW);
  fridge-settings status was bare text (now callout), Disconnect was a
  chip (now destructive); shopping-picker unchecked rows were muted =
  looked disabled (now full ink, selection in checkbox/fill/border);
  fridge viewer: leading-space indents, 📖/📝/🎉 emoji, no day
  separators, note was plain italic (now callout), CLEAR WEEK/CHECKED
  read as secondary (now destructive), loading/error states plain;
  day editor ✕ Delete chip -> pill, manual field unstyled; notes title
  carried 📝; name prompt didn't scroll (landscape risk).
- Glyphs: color emoji (🏷 📖 📝 🎉) removed everywhere; one text-glyph
  set remains (★ ☆ ✓ ✎ › ⚠ ▶ ↻ ⌂ ⚙-header-only ✕ ● ✦). Linked dinner
  entries are dark-red + › with a legend in the day editor.
- Toasts: everything was LENGTH_LONG; confirmations now SHORT, errors
  and long explanations stay LONG.
- Theme XML: text/hint colors on-palette so stock surfaces match.
Tests: 297/297 desktop unchanged (no logic touched; TestParser 42,
TestVideo 25, TestFridge 95, TestBackup 36, TestSync 37,
TestCategories 62). Backup: Recipe-Box-v1.6.1-code15-backup.apk.
No emulator — visual confirmation is Matthew's screenshot; dialog
title/message styling relies on framework ids (guarded lookups, theme
fallback if absent).

## v1.8.0 (Dec 20 2026) — QR setup sharing (shared spec with Fridge Hub)
Matthew approved. Connect a new family device by scanning a QR instead
of typing the /exec URL + token.
- PAYLOAD SPEC (must match Fridge Hub exactly): setup code =
  "fridgehub-setup-v1:" + Base64URL(no padding) of UTF-8 JSON
  {"v":1,"url":"<sheet /exec URL>","token":"<token>"}. Optional fields
  allowed/ignored. QR encodes the full setup-code string.
  SetupCode.java (pure, desktop-tested): hand-built JSON for exact
  field order, JSONObject.quote escaping; decode tolerates paste
  whitespace, rejects bad prefix/base64/JSON/missing-or-wrong-type
  url/token/v!=1 with plain sentences that never echo the code.
- SHARE SETUP (Settings, under CONNECTION): QR bitmap (ZXing encode,
  EC level M, 720px) + copyable code text (tap code or COPY CODE) +
  password-equivalent/family-only warning. Not connected -> explains
  and offers Fridge Sheet connection / IMPORT SETUP instead.
- IMPORT SETUP: paste field (clipboard code auto-prefilled) + IMPORT
  CODE, and SCAN QR -> QrScanActivity (Camera2 TextureView preview,
  back camera ~720p, Y-plane ZXing decode on bg thread, torch toggle,
  wrong-QR hint, portrait). CAMERA runtime permission asked on tap;
  denial -> paste-fallback message in the dialog. Camera feature
  required=false so camera-less devices still install.
- After import (scan or paste): decode + normalizeUrl, save URL/token,
  open Fridge Sheet connection dialog with fields filled and TEST
  CONNECTION auto-run; result reported plainly (failure: imported
  settings stay saved, fix + retest or Disconnect). Your name prompt
  fires if unset (via maybeSync on success, explicit on failure).
- ZXing core 3.5.4 jar bundled at libs/core-3.5.4.jar (curl from
  Maven Central, sha1 verified; Apache-2.0, third-party/ZXing-LICENSE.txt
  in repo + assets copy in APK + Settings OPEN SOURCE LICENSES dialog).
  QrCodes.java pure wrapper (encode BitMatrix; decodeYuv/decodePixels,
  fast pass then TRY_HARDER).
- BUILD GOTCHA: build-tools 34 d8 (R8 8.2.2) NPE-crashes on the ZXing
  jar (pdf417 DecodedBitStreamParser$Mode) — same as Tiles jars.
  build.sh now prefers $ANDROID_HOME/cmdline-tools/latest/lib/r8.jar
  (8.2.33, verified) for dex, then libs/r8.jar, then build-tools d8.
  APK 386KB -> ~665KB (whole ZXing core dexed, single classes.dex).
- No logging of code/URL/token anywhere in the new flows (log lines:
  "setup share shown" / "setup import saved" / camera error class).
- Docs: SETUP.md (template Sheet copy with bound script -> set TOKEN
  -> deploy web app -> connect first device -> SHARE/IMPORT QR steps,
  security + troubleshooting); README feature/build/license sections.
- Tests: 333/333 desktop (297 prior + TestSetup 36: exact wire bytes,
  round-trips incl. unicode/escapes, optional fields, all rejections,
  QR pixels + YUV + rotated round-trips, wrong-QR, blank frame).
  Backup: Recipe-Box-v1.7.0-code16-backup.apk.
- NOT device-tested: camera scan (preview orientation/aspect, decode
  off a real screen, permission flow) — Matthew's tap test: Settings
  SHARE SETUP on connected phone; on second device IMPORT SETUP ->
  SCAN QR (allow camera) -> fields fill, test runs, name prompt if
  unset; deny camera once to see paste fallback; paste path too.

## v1.8.1 (Dec 21 2026) — dialog title overlap fix + generic household copy
Matthew's Dec 21 12:15 AM screenshot: Settings dialog title printed
over the first content line, content scrolling under the title.
- dialogShell(title, content): fixed Playfair header + red rule in our
  own layout above the scrolling content; ALL 14 setView dialogs route
  through it instead of Builder.setTitle (Settings, Fridge Sheet
  connection, Share/Import setup, Categories, Add to shopping list,
  Plan dinner, Save from link, Manual/Edit recipe, Fridge list, Edit
  dinner, Day notes, Your name, Licenses). Message-only dialogs keep
  stock title. Header area reserved; content cannot scroll under it.
- Genericized hardcoded family names in UI copy: sync paragraph now
  "everyone in your household"; clear-week/clear-checked/clear-dinner
  messages likewise; name hint/toast generic. Name chips via
  namePresets(): saved name leads (existing devices keep their chip),
  then Person 1 / Person 2 / Fridge (max 3, Fridge always offered).
  Saved names/ownership untouched.
- Fridge Hub audited: same setTitle+setView pattern but no post-show
  title restyle and no overlap reported; not changed this round.
- Tests: 333/333 desktop unchanged. Backup:
  Recipe-Box-v1.8.0-code17-backup.apk. No emulator — visual check is
  Matthew's: open Settings, scroll; title stays put, nothing under it.

## v1.8.2 (Dec 23 2026) — keep-awake toggle on recipe cards
Matthew's Dec 23 7:57 PM screenshot ask: small icon to keep the
screen on, right side across from Library, card pages only.
- Sun toggle top-right of card header (library keeps gear instead).
  Tap on: FLAG_KEEP_SCREEN_ON, filled-cream sun, toast "Screen will
  stay on". Tap off / back to Library: flag cleared, outline sun,
  toast "Screen can sleep again". Persists across card rebuilds
  (scaler/favorite/cooked) via keepAwake field + applyKeepAwake()
  re-assert in showDetail; showLibrary resets it. No wake-lock
  permission needed for the window flag.
- Nothing else changed; delete-only-by-addee/shared favorites
  untouched. Tests 333/333 desktop. Backup:
  Recipe-Box-v1.8.1-code18-backup.apk.
- NOT device-tested: Matthew's tap test — open a card, tap sun
  (fills cream), screen stays on past timeout; tap again / Library,
  normal sleep resumes; library has no sun.
