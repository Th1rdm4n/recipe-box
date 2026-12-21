import com.muse.recipebox.*;
import com.google.zxing.common.BitMatrix;
import org.json.JSONObject;
import java.util.Base64;

/** Desktop tests for the v1.8.0 family setup code (shared spec with
 *  Fridge Hub) and the ZXing QR encode/decode round-trip. No network,
 *  no camera. Run with the org.json + ZXing jars on the classpath. */
public class TestSetup {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " — " + detail);
        if (ok) pass++; else fail++;
    }
    interface RunnableEx { void run() throws Exception; }
    static String errorOf(RunnableEx r) {
        try { r.run(); return ""; }
        catch (Exception e) { return e.getMessage() == null ? "" : e.getMessage(); }
    }
    static String b64url(String json) throws Exception {
        return SetupCode.PREFIX + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes("UTF-8"));
    }

    public static void main(String[] args) throws Exception {
        String url = "https://script.google.com/macros/s/AKfycEXAMPLE123/exec";
        String token = "purple-fridge-42";

        // --- encode: exact shared wire format ---
        String code = SetupCode.encode(url, token);
        check("prefix", code.startsWith("fridgehub-setup-v1:"), code.substring(0, 19));
        String body = code.substring(SetupCode.PREFIX.length());
        check("base64url no padding", !body.contains("=") && !body.contains("+")
                && !body.contains("/"), body);
        String json = new String(Base64.getUrlDecoder().decode(body), "UTF-8");
        check("json exact shape", json.equals(
                "{\"v\":1,\"url\":\"" + url + "\",\"token\":\"" + token + "\"}"), json);
        JSONObject o = new JSONObject(json);
        check("json fields", o.getInt("v") == 1 && o.getString("url").equals(url)
                && o.getString("token").equals(token) && o.length() == 3, json);

        // --- round-trip ---
        SetupCode.Payload p = SetupCode.decode(code);
        check("round-trip", p.url.equals(url) && p.token.equals(token), p.url);
        SetupCode.Payload uni = SetupCode.decode(
                SetupCode.encode(url, "tökén-½-🔑 \"quoted\" \\ slash"));
        check("round-trip unicode/escapes", uni.token.equals("tökén-½-🔑 \"quoted\" \\ slash"),
                uni.token);
        SetupCode.Payload ws = SetupCode.decode("  " + code.substring(0, 30)
                + "\n " + code.substring(30) + "  \n");
        check("paste whitespace tolerated", ws.url.equals(url) && ws.token.equals(token), "");
        SetupCode.Payload opt = SetupCode.decode(b64url(
                "{\"v\":1,\"url\":\"" + url + "\",\"token\":\"" + token
                        + "\",\"name\":\"Fridge\",\"future\":[1,2]}"));
        check("optional fields ignored", opt.url.equals(url) && opt.token.equals(token), "");
        check("looksLike", SetupCode.looksLikeSetupCode(code)
                && !SetupCode.looksLikeSetupCode("https://example.com")
                && !SetupCode.looksLikeSetupCode(null), "");

        // --- encode rejects ---
        check("encode empty url", errorOf(() -> SetupCode.encode("", token))
                .contains("connect"), "");
        check("encode empty token", errorOf(() -> SetupCode.encode(url, "  "))
                .contains("connect"), "");
        check("encode nulls", errorOf(() -> SetupCode.encode(null, null))
                .contains("connect"), "");

        // --- decode rejects (and never echoes the secret) ---
        check("bad prefix", errorOf(() -> SetupCode.decode(
                "fridgehub-setup-v2:" + body)).contains("doesn't look like"), "");
        check("no prefix", errorOf(() -> SetupCode.decode(body))
                .contains("doesn't look like"), "");
        check("empty code", errorOf(() -> SetupCode.decode("  "))
                .contains("Paste a setup code"), "");
        check("prefix only", errorOf(() -> SetupCode.decode(SetupCode.PREFIX))
                .contains("cut off"), "");
        check("bad base64", errorOf(() -> SetupCode.decode(
                SetupCode.PREFIX + "!!!not-base64!!!")).contains("Base64"), "");
        check("bad base64 length", errorOf(() -> SetupCode.decode(
                SetupCode.PREFIX + "A")).contains("Base64"), "");
        check("bad json", errorOf(() -> SetupCode.decode(b64url("not json at all")))
                .contains("damaged"), "");
        check("json array not object", errorOf(() -> SetupCode.decode(b64url("[1,2]")))
                .contains("damaged"), "");
        check("missing url", errorOf(() -> SetupCode.decode(b64url(
                "{\"v\":1,\"token\":\"" + token + "\"}"))).contains("missing the Sheet URL"), "");
        check("missing token", errorOf(() -> SetupCode.decode(b64url(
                "{\"v\":1,\"url\":\"" + url + "\"}"))).contains("missing the token"), "");
        check("empty url field", errorOf(() -> SetupCode.decode(b64url(
                "{\"v\":1,\"url\":\"  \",\"token\":\"" + token + "\"}")))
                .contains("missing the Sheet URL"), "");
        check("url wrong type", errorOf(() -> SetupCode.decode(b64url(
                "{\"v\":1,\"url\":42,\"token\":\"" + token + "\"}")))
                .contains("missing the Sheet URL"), "");
        check("token wrong type", errorOf(() -> SetupCode.decode(b64url(
                "{\"v\":1,\"url\":\"" + url + "\",\"token\":{\"x\":1}}")))
                .contains("missing the token"), "");
        check("v=2 rejected", errorOf(() -> SetupCode.decode(b64url(
                "{\"v\":2,\"url\":\"" + url + "\",\"token\":\"" + token + "\"}")))
                .contains("newer version"), "");
        check("v missing rejected", errorOf(() -> SetupCode.decode(b64url(
                "{\"url\":\"" + url + "\",\"token\":\"" + token + "\"}")))
                .contains("newer version"), "");
        String leak = errorOf(() -> SetupCode.decode(b64url(
                "{\"v\":1,\"token\":\"" + token + "\"}")));
        check("errors never echo token", !leak.contains(token) && !leak.contains(body), leak);

        // --- QR encode -> pixels -> decode round-trip ---
        BitMatrix m = QrCodes.encode(code, 720);
        check("qr matrix size", m.getWidth() >= 100 && m.getHeight() == m.getWidth(),
                m.getWidth() + "x" + m.getHeight());
        int scale = 4, border = 16;
        int w = m.getWidth() * scale + border * 2;
        int[] argb = new int[w * w];
        byte[] yuv = new byte[w * w];
        for (int y = 0; y < w; y++) {
            for (int x = 0; x < w; x++) {
                int mx = (x - border) / scale, my = (y - border) / scale;
                boolean black = mx >= 0 && my >= 0 && mx < m.getWidth()
                        && my < m.getHeight() && m.get(mx, my);
                argb[y * w + x] = black ? 0xFF000000 : 0xFFFFFFFF;
                yuv[y * w + x] = (byte) (black ? 0 : 255);
            }
        }
        String scanned = QrCodes.decodePixels(argb, w, w);
        check("qr pixels round-trip", code.equals(scanned),
                scanned == null ? "null" : "len=" + scanned.length());
        String scannedYuv = QrCodes.decodeYuv(yuv, w, w);
        check("qr yuv round-trip (camera plane)", code.equals(scannedYuv),
                scannedYuv == null ? "null" : "len=" + scannedYuv.length());
        SetupCode.Payload fromQr = SetupCode.decode(scannedYuv);
        check("qr payload decodes", fromQr.url.equals(url) && fromQr.token.equals(token), "");

        // Rotated 90 degrees (phone held sideways) still decodes.
        byte[] rot = new byte[w * w];
        for (int y = 0; y < w; y++)
            for (int x = 0; x < w; x++)
                rot[x * w + (w - 1 - y)] = yuv[y * w + x];
        check("qr rotated round-trip", code.equals(QrCodes.decodeYuv(rot, w, w)), "");

        // A non-setup QR decodes as text but is not a setup code.
        BitMatrix other = QrCodes.encode("https://example.com/menu", 360);
        int ow = other.getWidth() * scale + border * 2;
        byte[] oy = new byte[ow * ow];
        for (int y = 0; y < ow; y++)
            for (int x = 0; x < ow; x++) {
                int mx = (x - border) / scale, my = (y - border) / scale;
                boolean black = mx >= 0 && my >= 0 && mx < other.getWidth()
                        && my < other.getHeight() && other.get(mx, my);
                oy[y * ow + x] = (byte) (black ? 0 : 255);
            }
        String otherText = QrCodes.decodeYuv(oy, ow, ow);
        check("wrong qr recognized as not-setup",
                "https://example.com/menu".equals(otherText)
                        && !SetupCode.looksLikeSetupCode(otherText), String.valueOf(otherText));

        // Blank frame -> null, no exception (scanner keeps looking).
        byte[] blank = new byte[320 * 240];
        java.util.Arrays.fill(blank, (byte) 255);
        check("blank frame null", QrCodes.decodeYuv(blank, 320, 240) == null, "");
        check("null frame null", QrCodes.decodeYuv(null, 0, 0) == null, "");

        System.out.println("\n" + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
