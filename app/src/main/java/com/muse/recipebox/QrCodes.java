package com.muse.recipebox;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

/**
 * QR encode/decode for the family setup code (v1.8.0), via the bundled
 * ZXing core jar (libs/core-3.5.4.jar, Apache-2.0 — see
 * third-party/ZXing-LICENSE.txt). Pure Java, no Android types, so the
 * encode -> pixels -> decode round-trip runs in desktop tests; the UI
 * turns the BitMatrix into a Bitmap and the camera feeds Y-plane bytes
 * to decodeYuv.
 *
 * Nothing here logs: the QR contents are the password-equivalent setup
 * code.
 */
public class QrCodes {

    /**
     * Encode text as a QR BitMatrix at (at least) size x size modules,
     * quiet zone included. Error correction M: a setup code is ~200
     * chars, and M keeps the modules big enough to scan off a phone
     * screen at arm's length while still tolerating glare.
     */
    public static BitMatrix encode(String text, int size) throws Exception {
        Map<EncodeHintType, Object> hints = new EnumMap<EncodeHintType, Object>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, 2);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        return new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints);
    }

    /**
     * Decode a QR from a camera Y plane (luminance only, one byte per
     * pixel, tightly packed rows — the caller strips row padding).
     * Returns the decoded text, or null when no QR is in frame yet.
     * QR is rotation-invariant in ZXing, so sensor orientation does
     * not matter here.
     */
    public static String decodeYuv(byte[] y, int width, int height) {
        if (y == null || width <= 0 || height <= 0 || y.length < width * height)
            return null;
        return decode(new PlanarYUVLuminanceSource(y, width, height, 0, 0, width, height, false));
    }

    /** Decode a QR from ARGB pixels (desktop tests / rendered bitmaps). */
    public static String decodePixels(int[] argb, int width, int height) {
        if (argb == null || width <= 0 || height <= 0 || argb.length < width * height)
            return null;
        return decode(new RGBLuminanceSource(width, height, argb));
    }

    private static String decode(LuminanceSource source) {
        // Fast pass first (most frames), TRY_HARDER second (glare,
        // angle, small in frame) — camera frames stay cheap.
        String fast = decodeOnce(source, false);
        return fast != null ? fast : decodeOnce(source, true);
    }

    private static String decodeOnce(LuminanceSource source, boolean tryHarder) {
        Map<DecodeHintType, Object> hints = new EnumMap<DecodeHintType, Object>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, EnumSet.of(BarcodeFormat.QR_CODE));
        if (tryHarder) hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        MultiFormatReader reader = new MultiFormatReader();
        try {
            Result r = reader.decode(new BinaryBitmap(new HybridBinarizer(source)), hints);
            return r == null ? null : r.getText();
        } catch (Exception e) {
            // NotFound / Checksum / Format: no readable QR in this
            // frame. The scanner just keeps looking.
            return null;
        } finally {
            reader.reset();
        }
    }
}
