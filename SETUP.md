# Recipe Box + Fridge Hub — family setup

Recipe Box works on its own with no setup. This guide is for the
optional shared setup: one Google Sheet behind the fridge tablet
(Fridge Hub) and every family phone (Recipe Box), so the shopping
list, dinner plan, and cookbook are the same everywhere.

One person does the Sheet part once (~5 minutes on a computer).
Everyone else just scans a QR code.

## 1. Make your family's Sheet (template copy)

The template is a Google Sheet with the Fridge Hub Apps Script
(`Code.gs`, from the [Fridge Hub repo](https://github.com/Th1rdm4n/fridge-hub/tree/main/apps-script))
bound to it. Either route works:

- **Copy a template Sheet:** if someone shared you the template,
  open it and choose **File → Make a copy**. The bound script copies
  with it — verify under **Extensions → Apps Script** that `Code.gs`
  is there. Name the copy anything (e.g. "Fridge Hub").
- **Or start blank:** create a spreadsheet at
  [sheets.google.com](https://sheets.google.com), open
  **Extensions → Apps Script**, delete the sample code, and paste in
  the entire `Code.gs` from the Fridge Hub repo.

Then, in the Apps Script editor:

1. At the top of `Code.gs`, set your family's token:
   `var TOKEN = 'CHANGE-ME-to-a-secret-word';`
   Replace the words inside the quotes with your own secret word
   (one word, no spaces). This is the password for the lists.
2. Click the save (floppy disk) icon.
3. Back in the Sheet, click **Share** and add each family member as
   **Editor**, so they can also type straight into the Sheet.

The Shopping, Dinner, and Recipes tabs are created automatically on
first connect — don't make them by hand.

## 2. Deploy the script as a web app

1. In Apps Script: **Deploy → New deployment**.
2. Click the gear next to "Select type" and choose **Web app**.
3. Set **Execute as: Me** and **Who has access: Anyone**.
   ("Anyone" sounds scary; the token from step 1 is the actual key —
   requests without it are refused.)
4. Click **Deploy** and authorize: pick your account, and if Google
   warns "Google hasn't verified this app", click
   **Advanced → "Go to … (unsafe)" → Allow**. That warning is normal —
   it's your own script.
5. Copy the **Web app URL**. It ends in `/exec`.

Keep that URL and the token private. Together they are the only key
to the lists: anyone who has both can read and change the shopping
list, dinner plan, and shared cookbook (nothing else — not your
Drive, not your email).

## 3. Connect the first device (by hand, once)

On the fridge tablet (Fridge Hub) or a phone (Recipe Box):

- **Recipe Box:** ⚙ Settings → **FRIDGE SHEET CONNECTION** → paste
  the `/exec` URL, type the token, tap **TEST CONNECTION**. It saves
  on success and reports how many shopping items / dinner days it
  found.
- **Fridge Hub:** Settings → shared Sheet section → paste the same
  URL + token and connect.

Also set **Your name** in Recipe Box Settings (each device its own
name — that's who owns the recipes added from that device; only the
owner can delete them, everyone can edit).

## 4. Connect every other device by QR (no typing)

Once one device is connected, the long URL never gets typed again:

1. On the **connected** device: Settings → **SHARE SETUP**. It shows
   a QR code (and the same setup code as copyable text).
2. On the **new** device: install Recipe Box or Fridge Hub, open
   Settings → **IMPORT SETUP** → **SCAN QR**, allow the camera, and
   point it at the QR code.
3. The URL + token fill in, save, and the connection test runs by
   itself. If **Your name** isn't set on that device yet, it asks —
   set it and shared sync starts.

No camera, or camera permission denied? **IMPORT SETUP** also takes
the pasted setup code: tap **COPY CODE** (or tap the code text) on
the connected device, get it to the new device however you like, and
paste it into the IMPORT SETUP field, then **IMPORT CODE**. Same
result.

> **Treat the QR / setup code like a password — family only.**
> Anyone who scans or copies it can read and change your lists and
> cookbook. Don't post it, send screenshots of it outside the
> family, or leave SHARE SETUP open on screen. Your name is *not* in
> the code; each device sets its own. If a code ever leaks, change
> `TOKEN` in `Code.gs`, redeploy (below), and re-import on each
> device — the old code stops working.

## Troubleshooting

- **"Bad token"** — the token in the app doesn't match `TOKEN` in
  `Code.gs`. Re-import from a connected device, or check spelling.
- **"Got a web page instead of data"** — the deployment access isn't
  **Anyone**, or the URL isn't the `/exec` one. Redo step 2 and copy
  the URL again (Deploy → Manage deployments shows it).
- **"/dev test URL"** — you copied the test URL; use the deployment
  URL ending in `/exec`.
- **"That's a QR code, but not a setup code"** — the scanner saw a
  different QR. Scan the one from Settings → SHARE SETUP.
- **Camera permission denied** — paste the code instead, or allow
  Camera for the app in Android Settings and scan again.
- **Imported but the test couldn't connect** — the imported settings
  stay saved; fix the Sheet/script side, then tap
  **TEST CONNECTION** again. **Disconnect** forgets them.

## Later: updating the script

Editing `Code.gs` alone changes nothing live. After any edit:
**Deploy → Manage deployments → pencil icon → Version: New version →
Deploy.** That keeps the same `/exec` URL, so no device needs
re-importing. (A brand-new deployment gets a new URL — then share a
fresh QR to every device.)

## For developers: setup-code format

Shared by Recipe Box and Fridge Hub; both must match exactly:

```
fridgehub-setup-v1:<Base64URL-no-padding of UTF-8 JSON>
{"v":1,"url":"<sheet /exec URL>","token":"<token>"}
```

The QR code encodes the full setup-code string, prefix included.
Optional extra JSON fields are allowed and ignored by both apps.
QR encode/decode uses ZXing core 3.5.4 (Apache License 2.0; see
`third-party/ZXing-LICENSE.txt`, also in the app under
Settings → OPEN SOURCE LICENSES).
