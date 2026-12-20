# Recipe Box — build notes

v1.1 (versionCode 2), minSdk 26 / targetSdk 34, framework-only Java, programmatic views.
Manual pipeline `./build.sh` (aapt → javac → d8 → zipalign → apksigner, debug key).
No Gradle (Java networking blocked on this VM).
Published: https://github.com/Th1rdm4n/recipe-box (public, MIT).
STANDING INSTRUCTION (Dec 19 2026): keep the GitHub repo updated on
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

## Tests
tests/TestParser.java — 22 desktop JVM checks (JSON-LD @graph fixture,
heuristic blog, microdata, link-only, scaler cases, URL extraction), all pass.
tests/TestVideo.java — 24 checks (platform detection, 4 caption fixtures,
oEmbed/og shapes), all pass. Live oEmbed verified from VM Dec 19 2026 for
both YouTube and TikTok (public endpoints returned JSON).
Run: javac with org.json jar + Recipe/RecipeParser/Scaler, optional real HTML file arg.
