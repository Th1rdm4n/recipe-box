package com.muse.recipebox;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Full-screen QR scanner for IMPORT SETUP (v1.8.0). Camera2 preview +
 * ZXing decode of the Y plane, framework-only. Returns the scanned
 * setup code in EXTRA_CODE with RESULT_OK; a camera failure returns
 * RESULT_CANCELED with EXTRA_ERROR (plain language, paste fallback);
 * a plain cancel returns RESULT_CANCELED with no extras.
 *
 * MainActivity asks for the CAMERA permission before launching this;
 * the check is repeated here so a revoked permission degrades to the
 * paste fallback instead of a crash. The scanned text is never logged
 * (it is password-equivalent).
 */
public class QrScanActivity extends Activity {
    public static final String EXTRA_CODE = "setup_code";
    public static final String EXTRA_ERROR = "scan_error";

    TextureView preview;
    TextView hint;
    Button torchBtn;
    HandlerThread bgThread;
    Handler bg;
    CameraDevice camera;
    CameraCaptureSession session;
    ImageReader reader;
    Surface previewSurface; // session output; reused for every request
    String cameraId;
    Size frameSize;
    int sensorOrientation = 90;
    boolean flashAvailable = false;
    boolean torchOn = false;
    boolean decoding = false;
    boolean finished = false;
    long lastWrongQrHintAt = 0;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        preview = new TextureView(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setBackgroundColor(0xCC2B2118);
        top.setPadding(dp(20), dp(16), dp(20), dp(16));
        TextView title = new TextView(this);
        title.setText("Scan setup QR");
        title.setTextColor(0xFFFFF8E7);
        title.setTextSize(20);
        top.addView(title);
        hint = new TextView(this);
        hint.setText("Point the camera at the QR code on the connected "
                + "device (Settings → SHARE SETUP).");
        hint.setTextColor(0xFFFFE9B8);
        hint.setTextSize(15);
        hint.setPadding(0, dp(4), 0, 0);
        top.addView(hint);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(dp(16), dp(12), dp(16), dp(20));
        Button cancel = scanBtn("CANCEL");
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        bottom.addView(cancel, new LinearLayout.LayoutParams(0, dp(52), 1));
        torchBtn = scanBtn("TORCH");
        torchBtn.setVisibility(View.GONE); // shown once we know there's a flash
        torchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                torchOn = !torchOn;
                torchBtn.setText(torchOn ? "TORCH OFF" : "TORCH");
                startPreview();
            }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(52), 1);
        tlp.setMargins(dp(12), 0, 0, 0);
        bottom.addView(torchBtn, tlp);
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        setContentView(root);
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { maybeStart(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { fitPreview(); }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
    }

    Button scanBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFF8E7);
        b.setTextSize(15);
        b.setBackgroundColor(0xFF8F1D22);
        return b;
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onResume() {
        super.onResume();
        bgThread = new HandlerThread("qr-scan");
        bgThread.start();
        bg = new Handler(bgThread.getLooper());
        if (preview.isAvailable()) maybeStart();
    }

    @Override protected void onPause() {
        closeCamera();
        if (bgThread != null) {
            bgThread.quitSafely();
            bgThread = null;
            bg = null;
        }
        super.onPause();
    }

    void maybeStart() {
        if (finished || camera != null || bg == null || !preview.isAvailable()) return;
        if (checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            fail("Camera permission is off, so scanning can't start. "
                    + "Paste the setup code instead — it does the same thing.");
            return;
        }
        try {
            openCamera();
        } catch (Exception e) {
            Fetcher.log("qr scan open error: " + e.getClass().getSimpleName());
            fail("Couldn't open the camera. Paste the setup code instead — "
                    + "it does the same thing.");
        }
    }

    void openCamera() throws CameraAccessException {
        CameraManager mgr = (CameraManager) getSystemService(CAMERA_SERVICE);
        String chosen = null;
        CameraCharacteristics chosenChars = null;
        for (String id : mgr.getCameraIdList()) {
            CameraCharacteristics c = mgr.getCameraCharacteristics(id);
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            if (chosen == null
                    || (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK)) {
                chosen = id;
                chosenChars = c;
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
            }
        }
        if (chosen == null || chosenChars == null) {
            fail("This device doesn't report a camera. Paste the setup code instead.");
            return;
        }
        cameraId = chosen;
        Integer so = chosenChars.get(CameraCharacteristics.SENSOR_ORIENTATION);
        sensorOrientation = so == null ? 90 : so;
        Boolean flash = chosenChars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
        flashAvailable = flash != null && flash;
        StreamConfigurationMap map = chosenChars.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        frameSize = chooseSize(map == null ? null
                : map.getOutputSizes(ImageFormat.YUV_420_888));
        if (frameSize == null) {
            fail("The camera doesn't offer a usable preview size. "
                    + "Paste the setup code instead.");
            return;
        }
        runOnUiThread(new Runnable() { public void run() {
            if (flashAvailable) torchBtn.setVisibility(View.VISIBLE);
            fitPreview();
        }});
        mgr.openCamera(cameraId, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice dev) {
                camera = dev;
                createSession();
            }
            @Override public void onDisconnected(CameraDevice dev) {
                dev.close();
                if (camera == dev) camera = null;
                fail("The camera disconnected. Paste the setup code instead.");
            }
            @Override public void onError(CameraDevice dev, int error) {
                dev.close();
                if (camera == dev) camera = null;
                Fetcher.log("qr scan camera error code=" + error);
                fail("The camera reported an error. Paste the setup code instead — "
                        + "it does the same thing.");
            }
        }, bg);
    }

    /** ~720p is plenty for QR decode and keeps per-frame decode fast. */
    Size chooseSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return null;
        Size best = null;
        long bestScore = Long.MAX_VALUE;
        for (Size s : sizes) {
            if (s.getWidth() > 1920 || s.getHeight() > 1920) continue;
            long area = (long) s.getWidth() * s.getHeight();
            long score = Math.abs(area - 1280L * 720L);
            if (score < bestScore) { bestScore = score; best = s; }
        }
        return best == null ? sizes[0] : best;
    }

    /** Cover the screen with the preview, preserving aspect (the buffer
     *  is landscape on most phones; in portrait the SurfaceTexture
     *  transform displays it swapped/upright). Sized from the display
     *  metrics, NOT the preview's current size — measuring the already
     *  enlarged view would grow it again on every size change. */
    void fitPreview() {
        if (frameSize == null) return;
        boolean swapped = sensorOrientation == 90 || sensorOrientation == 270;
        int dispW = swapped ? frameSize.getHeight() : frameSize.getWidth();
        int dispH = swapped ? frameSize.getWidth() : frameSize.getHeight();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        float scale = Math.max((float) screenW / dispW, (float) screenH / dispH);
        int w = Math.round(dispW * scale), h = Math.round(dispH * scale);
        FrameLayout.LayoutParams cur =
                (FrameLayout.LayoutParams) preview.getLayoutParams();
        if (cur != null && cur.width == w && cur.height == h) return;
        preview.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
    }

    void createSession() {
        try {
            reader = ImageReader.newInstance(frameSize.getWidth(),
                    frameSize.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                public void onImageAvailable(ImageReader r) { onFrame(r); }
            }, bg);
            SurfaceTexture tex = preview.getSurfaceTexture();
            if (tex == null) {
                fail("The camera preview couldn't start. Paste the setup code instead.");
                return;
            }
            tex.setDefaultBufferSize(frameSize.getWidth(), frameSize.getHeight());
            previewSurface = new Surface(tex);
            camera.createCaptureSession(
                    Arrays.asList(previewSurface, reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            startPreview();
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            fail("The camera preview couldn't start. "
                                    + "Paste the setup code instead.");
                        }
                    }, bg);
        } catch (Exception e) {
            Fetcher.log("qr scan session error: " + e.getClass().getSimpleName());
            fail("The camera preview couldn't start. Paste the setup code instead.");
        }
    }

    void startPreview() {
        if (camera == null || session == null || reader == null) return;
        try {
            CaptureRequest.Builder req =
                    camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            // Targets must be the session's outputs — reuse the exact
            // Surface objects from createSession (a fresh Surface over
            // the same texture is a different output and throws).
            if (previewSurface != null) req.addTarget(previewSurface);
            req.addTarget(reader.getSurface());
            req.set(CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            req.set(CaptureRequest.FLASH_MODE, torchOn && flashAvailable
                    ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            session.setRepeatingRequest(req.build(), null, bg);
        } catch (Exception e) {
            Fetcher.log("qr scan preview error: " + e.getClass().getSimpleName());
        }
    }

    /** Runs on the background thread. Decodes at most one frame at a
     *  time; ImageReader drops the rest (acquireLatestImage). */
    void onFrame(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            if (finished || decoding) return;
            decoding = true;
            Image.Plane yPlane = img.getPlanes()[0];
            int w = img.getWidth(), h = img.getHeight();
            byte[] y = copyPlane(yPlane, w, h);
            img.close();
            img = null;
            String text = QrCodes.decodeYuv(y, w, h);
            if (text != null && SetupCode.looksLikeSetupCode(text)) {
                succeed(text.trim());
            } else if (text != null) {
                long now = System.currentTimeMillis();
                if (now - lastWrongQrHintAt > 3000) {
                    lastWrongQrHintAt = now;
                    runOnUiThread(new Runnable() { public void run() {
                        hint.setText("That's a QR code, but not a setup code. "
                                + "Scan the one from Settings → SHARE SETUP.");
                    }});
                }
            }
        } catch (Exception e) {
            // A dropped frame is not an error worth surfacing; the
            // next frame gets another try.
        } finally {
            decoding = false;
            if (img != null) img.close();
        }
    }

    /** Y plane -> tightly packed bytes, honoring row/pixel stride. */
    static byte[] copyPlane(Image.Plane plane, int w, int h) {
        ByteBuffer buf = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        byte[] out = new byte[w * h];
        if (pixelStride == 1 && rowStride == w) {
            buf.get(out, 0, Math.min(out.length, buf.remaining()));
            return out;
        }
        byte[] row = new byte[rowStride];
        for (int yy = 0; yy < h; yy++) {
            int pos = yy * rowStride;
            if (pos >= buf.capacity()) break;
            buf.position(pos);
            int n = Math.min(rowStride, buf.remaining());
            buf.get(row, 0, n);
            if (pixelStride == 1) {
                System.arraycopy(row, 0, out, yy * w, Math.min(w, n));
            } else {
                for (int xx = 0; xx < w; xx++) {
                    int idx = xx * pixelStride;
                    if (idx < n) out[yy * w + xx] = row[idx];
                }
            }
        }
        return out;
    }

    void succeed(final String code) {
        if (finished) return;
        finished = true;
        runOnUiThread(new Runnable() { public void run() {
            Intent data = new Intent();
            data.putExtra(EXTRA_CODE, code);
            setResult(RESULT_OK, data);
            finish();
        }});
    }

    void fail(final String msg) {
        if (finished) return;
        finished = true;
        runOnUiThread(new Runnable() { public void run() {
            Intent data = new Intent();
            data.putExtra(EXTRA_ERROR, msg);
            setResult(RESULT_CANCELED, data);
            finish();
        }});
    }

    void closeCamera() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        session = null;
        try { if (camera != null) camera.close(); } catch (Exception ignored) {}
        camera = null;
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        reader = null;
        try { if (previewSurface != null) previewSurface.release(); }
        catch (Exception ignored) {}
        previewSurface = null;
    }
}
