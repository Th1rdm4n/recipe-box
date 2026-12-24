# Recipe Box

An Android share-target recipe saver. Share a recipe link from Chrome, TikTok,
YouTube, or Instagram → **Save to Recipe Box** → a clean recipe card in your
library. No blog life stories, no ads, no popups.

## Look

Vintage cookbook UI (v1.3.0, refined v1.7.0): Betty Crocker-style red
cover header with white script title and gold foil edge, cream pages,
serif type (bundled Pacifico + Playfair Display, SIL OFL), binder-tab
filters, table-of-contents library cards with dotted leaders, and
printed-page recipe cards with red-and-gold section rules. One design
system throughout: 52dp primary buttons, 44dp chips, pressed states on
every tappable surface, cookbook-styled dialogs, AA-contrast text.

<!-- Screenshots: add library + recipe card screenshots here -->

## Features

- **Share-target import** — registers as an Android share target
  ("Save to Recipe Box") for text/plain; also paste-a-link and manual entry.
- **Layered web parser** — schema.org Recipe JSON-LD first, then microdata,
  then a heuristic heading/list scrape, then an honest link-only save.
  The link is never lost.
- **Video/social support** — TikTok and YouTube (incl. Shorts) via public
  oEmbed; Instagram Reels/posts and Facebook video via Open Graph tags.
  Caption/description text is mined for ingredients, steps, times, and yield.
  Cards keep the thumbnail, author, platform badge, and a **PLAY VIDEO**
  button that opens the original in its app.
- **Recipe cards** — hero photo, prep/cook/total times, yield, rating,
  ½×/1×/2×/3× ingredient scaler, tap-to-strike ingredient checklist,
  numbered steps, notes, favorites, mark-cooked counter, share as text.
- **Library** — search, All/Favorites/Recent filters, sorting, image cache.
- **Categories (v1.6.0)** — desserts, condiments, breakfast, sides,
  chicken, pork, steak, seafood, sandwich, coffee. A recipe can be in
  several at once (chicken + sandwich). Browse by category from the
  counted chips row in the library (All + each category +
  Uncategorized); tap a card's **✎ Categories** to pick by hand, or tap
  a category chip on the card to browse it. New and existing
  uncategorized recipes are auto-tagged from title/ingredient keywords
  (salmon → seafood, espresso → coffee, cake → desserts, ...); hand
  picks — including picking none — are never overwritten. Categories
  sync with the shared cookbook and ride in backups; old backups
  without them auto-tag on restore.
- **Keep screen on (v1.8.2)** — a ☀ toggle at the top-right of a
  recipe card (across from ‹ Library; card pages only, never the
  library) keeps the screen awake while cooking. Filled cream =
  on; tap again or go back to the library and normal sleep resumes.
- **Fridge Hub button** — the header's filled **⌂ FRIDGE HUB** button
  (library and recipe card) launches the companion
  [Fridge Hub](https://github.com/Th1rdm4n/fridge-hub) app, so a fridge
  tablet pulled down for cooking gets back to its calendar in one tap.
  If Fridge Hub isn't installed on the device, it says so plainly.
  Not to be confused with the outlined **Fridge list** button beside it,
  which opens the dinner-menu/shopping-list viewer below.
- **Fridge Sheet connection (optional)** — if you run the companion
  Fridge Hub tablet, paste the same
  Apps Script `/exec` URL + token from its Settings into Recipe Box
  (⚙ Settings → Fridge Sheet connection; view the list via the library
  header's **Fridge list** button). Then a recipe card gets
  **ADD TO SHOPPING LIST** (checklist of the ingredients at the current
  ½×/1×/2×/3× scale; items already on the shared list are skipped) and
  **PLAN DINNER** (pick Mon–Sun; a day can hold several dishes — if the
  day already has entries you choose **ADD TO DAY** or **REPLACE ALL**,
  and linked dishes tap straight to their cards from the fridge). The
  **Fridge list** viewer edits any day directly (**✎ EDIT** per day: add a
  plain-text dish, delete an entry, clear the day) and keeps per-day
  cooking notes (**📝 NOTES** per day, shown under the day's dishes —
  e.g. instructions for whoever's cooking; a tinted NOTES pill means a
  note exists). Days are persistent Mon–Sun slots with no date attached:
  menus stay until replaced or cleared — **CLEAR WEEK** (with confirm)
  wipes dishes and notes for all seven days; clearing a day's dishes
  leaves its note, and vice versa. Multi-dish days and notes need the
  current Fridge Hub `Code.gs` redeployed; single-dish planning keeps
  working against the old script. URL/token live only in the phone's
  app preferences.
- **QR setup sharing (v1.8.0)** — connect a new family phone/tablet
  in one scan instead of typing the long Apps Script URL. On a
  connected device, ⚙ Settings → **SHARE SETUP** shows a QR code
  (plus the same setup code as copyable text); on the new device,
  Settings → **IMPORT SETUP** → **SCAN QR** (Camera2 preview + ZXing
  decode) or paste the code. Import fills in the Sheet URL + token,
  saves, runs the connection test, and prompts for **Your name** if
  unset. The code is password-equivalent — the app says so before
  showing it, and it is never logged. Same setup-code format as
  Fridge Hub, so either app can share to the other. Full walkthrough
  (template Sheet → deploy → share QR): [SETUP.md](SETUP.md).
- **Shared cookbook sync (v1.5.0, optional)** — with the Fridge Sheet
  connected and **Your name** set in ⚙ Settings, every recipe syncs to a
  `Recipes` tab in the same shared Sheet, so all phones and the fridge
  tablet see one cookbook. Favorites, notes and cooked counts are shared;
  anyone can edit a card, but only the person who added it can delete it
  (enforced in the app and in the Apps Script). Sync runs on launch,
  after changes, and from **↻ Sync**; offline changes queue and retry.
  Requires the current Fridge Hub `Code.gs` redeployed as a new version.
- **Backup / restore** (⚙ Settings → BACKUP) — **BACK UP TO DRIVE** writes
  every card (notes, favorites, cooked counts, tags) to a versioned JSON
  file via Android's file picker; pick your Google Drive folder and the
  backup lives in Drive. **RESTORE FROM BACKUP** validates the file, then
  offers MERGE (adds cards you don't have, keeps what's on the phone) or
  REPLACE ALL. No OAuth or account needed — Drive is just a folder you
  pick. The Fridge Sheet URL/token are never in the backup; reconnect that
  in Settings after restoring on a new phone.
- Local storage (`recipes.json` in app files) with optional shared sync
  through your own Google Sheet (above). No account, no AI API —
  summaries are extraction-based. Backups happen when you tap the button,
  not automatically.

## Honest limits

- **No video transcription.** The app cannot hear audio; video recipes are
  extracted from caption/description text only and flagged
  "extracted from caption — double-check quantities". If the caption has no
  recipe text, you get a video card with a play button, and you can add
  ingredients/steps yourself via Edit.
- Private or login-walled posts may yield link-only cards.
- Paywalled / bot-blocked / JS-only recipe sites may fail to parse →
  link-only card with the original one tap away. Fetching retries with
  browser-like headers, alternate user agents, and AMP/print variants for
  Dotdash Meredith domains (Simply Recipes / Allrecipes / Serious Eats);
  link-only cards keep the shared title, show the HTTP status, and offer
  RETRY FETCH. Some sites will still block every attempt.
- Scaler scales leading quantities only ("juice of 1 lemon" won't scale).
- Fridge Sheet adds are one request per ingredient, so a big recipe takes a
  few seconds (progress is shown, partial failures are reported, and a retry
  skips what already landed). Duplicate detection is exact-match only
  (case-insensitive, trimmed) — "1 cup flour" and "2 cups flour" both land.

## Build

Framework-only Java, programmatic views, no AndroidX, no Gradle.
Manual pipeline: aapt → javac → d8 → zipalign → apksigner. The one
bundled library is ZXing core 3.5.4 (`libs/core-3.5.4.jar`, QR
setup sharing; Apache-2.0, see `third-party/ZXing-LICENSE.txt`),
fetched from Maven Central. Note: build-tools 34's bundled d8
(R8 8.2.2) crashes on the ZXing jar, so `build.sh` prefers the
cmdline-tools `r8.jar` for the dex step.

```
./build.sh
```

Requires JDK + Android SDK build-tools 34 / platform android-34, with
`JAVA_HOME`/`ANDROID_HOME` set (the script sources
`~/workspace/tools/android-env.sh` — adjust for your machine) and a debug
keystore at `~/.android/debug.keystore`. minSdk 26, targetSdk 34.

Desktop tests run on a plain JVM with an org.json jar (333 checks):
`tests/TestParser.java` (42), `tests/TestVideo.java` (25),
`tests/TestFridge.java` (95 — Fridge Sheet URL encoding, dedupe, response
and dinner-entries parsing, add/replace/dedupe), `tests/TestBackup.java`
(36 — backup round-trip, secret exclusion, wrong-app/corrupt rejection,
merge dedupe), `tests/TestSync.java` (37),
`tests/TestCategories.java` (62 — keyword auto-suggest, manual override,
filter/counts, category JSON/backup round-trip), and
`tests/TestSetup.java` (36 — setup-code wire format/round-trip, every
rejection path, ZXing QR encode→pixels/YUV→decode round-trip; needs
`libs/core-3.5.4.jar` on the classpath too).

## License

MIT — see [LICENSE](LICENSE). Bundled ZXing core 3.5.4 is Apache
License 2.0 — see [third-party/ZXing-LICENSE.txt](third-party/ZXing-LICENSE.txt)
(also in the app: Settings → OPEN SOURCE LICENSES).
