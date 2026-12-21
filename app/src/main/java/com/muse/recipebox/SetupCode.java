package com.muse.recipebox;

import org.json.JSONObject;
import java.nio.charset.Charset;
import java.util.Base64;

/**
 * Family setup code shared with Fridge Hub (v1.8.0) — the wire format
 * MUST match Fridge Hub exactly:
 *
 *   "fridgehub-setup-v1:" + Base64URL(no padding) of UTF-8 JSON
 *   {"v":1,"url":"<sheet /exec URL>","token":"<token>"}
 *
 * Optional extra JSON fields are allowed and ignored by both apps, so
 * either side can add fields later without breaking the other. The QR
 * code encodes the full setup-code string, prefix included.
 *
 * The code is password-equivalent (URL + token together are the only
 * key to the shared Sheet), so: never log it, never put it (or any
 * part of it) in an error message, and the UI warns before showing it.
 * Pure Java + org.json so the round-trip and every rejection path run
 * in desktop tests (tests/TestSetup.java).
 */
public class SetupCode {
    public static final String PREFIX = "fridgehub-setup-v1:";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    /** Plain-language failure safe to show as-is. Never echoes input. */
    public static class SetupException extends Exception {
        public SetupException(String msg) { super(msg); }
    }

    public static class Payload {
        public final String url;
        public final String token;
        Payload(String url, String token) { this.url = url; this.token = token; }
    }

    /** True if the text at least claims to be a setup code. Used by the
     *  scanner to tell "wrong QR" apart from "no QR yet". */
    public static boolean looksLikeSetupCode(String s) {
        return s != null && s.trim().startsWith(PREFIX);
    }

    /**
     * Build the setup code for a connected Sheet. The JSON is assembled
     * by hand (JSONObject.quote for the values) so the field order and
     * shape are exactly the shared spec, byte for byte.
     */
    public static String encode(String url, String token) throws SetupException {
        String u = url == null ? "" : url.trim();
        String t = token == null ? "" : token.trim();
        if (u.isEmpty())
            throw new SetupException("No Sheet URL saved yet — connect the Fridge Sheet first, then share setup.");
        if (t.isEmpty())
            throw new SetupException("No token saved yet — connect the Fridge Sheet first, then share setup.");
        String json = "{\"v\":1,\"url\":" + JSONObject.quote(u)
                + ",\"token\":" + JSONObject.quote(t) + "}";
        return PREFIX + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(UTF8));
    }

    /**
     * Parse a setup code from a scan or a paste. Whitespace around the
     * code (and line breaks inside a pasted copy) is tolerated. Every
     * rejection is a plain sentence that names the problem without
     * echoing any of the code back.
     */
    public static Payload decode(String code) throws SetupException {
        if (code == null || code.trim().isEmpty())
            throw new SetupException("Paste a setup code first — it starts with " + PREFIX);
        // Pasted codes often pick up line breaks/spaces; the Base64URL
        // alphabet has no whitespace, so stripping it is safe.
        String s = code.replaceAll("\\s+", "");
        if (!s.startsWith(PREFIX))
            throw new SetupException("That doesn't look like a setup code — it should start with "
                    + PREFIX + " Scan the QR from SHARE SETUP on the connected device, "
                    + "or paste the whole code.");
        String b64 = s.substring(PREFIX.length());
        if (b64.isEmpty())
            throw new SetupException("That setup code is cut off — paste or scan the whole thing.");
        byte[] raw;
        try {
            raw = Base64.getUrlDecoder().decode(pad(b64));
        } catch (IllegalArgumentException e) {
            throw new SetupException("That setup code is damaged (it isn't valid Base64) — "
                    + "copy or scan it again, whole.");
        }
        JSONObject o;
        try {
            o = new JSONObject(new String(raw, UTF8));
        } catch (Exception e) {
            throw new SetupException("That setup code is damaged (the contents aren't readable) — "
                    + "copy or scan it again, whole.");
        }
        Object v = o.opt("v");
        if (!(v instanceof Number) || ((Number) v).intValue() != 1)
            throw new SetupException("That setup code is from a newer version of the app — "
                    + "update Recipe Box / Fridge Hub on this device, then import again.");
        String url = optStringField(o, "url");
        String token = optStringField(o, "token");
        if (url.isEmpty())
            throw new SetupException("That setup code is missing the Sheet URL — "
                    + "make a fresh one with SHARE SETUP on the connected device.");
        if (token.isEmpty())
            throw new SetupException("That setup code is missing the token — "
                    + "make a fresh one with SHARE SETUP on the connected device.");
        return new Payload(url, token);
    }

    /** String field or "" — numbers/objects/null all read as missing,
     *  never as their JSON text. */
    private static String optStringField(JSONObject o, String key) {
        Object v = o.opt(key);
        return v instanceof String ? ((String) v).trim() : "";
    }

    /** Base64URL without padding: restore the '=' tail the decoder
     *  wants. A length of 1 mod 4 can never be valid Base64 — the
     *  decoder rejects it, which decode() turns into plain language. */
    private static String pad(String b64) {
        int rem = b64.length() % 4;
        if (rem == 2) return b64 + "==";
        if (rem == 3) return b64 + "=";
        return b64;
    }
}
