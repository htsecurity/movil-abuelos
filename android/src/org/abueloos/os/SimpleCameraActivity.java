package org.abueloos.os;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Cámara (spec §6.11) and Lupa (§6.12, EXTRA_MODE = "lupa"), both on night.
 * Cámara only takes photos: real stills through ImageReader once exposure and focus have settled,
 * near-black or one-colour frames rejected out loud, the photo shown for 2 s in the viewfinder,
 * then saved through MediaStore as ABUELOOS_yyyyMMdd_HHmmss.jpg.
 * Lupa: opens at ×2 with the light on; MÁS PEQUEÑO / MÁS GRANDE (×2 ×3 ×4 ×6, no wrap) work on the
 * live image and on the still; QUIETA / SEGUIR are fixed keys and the active one is selected.
 * LEER EN VOZ ALTA exists only when a MagnifierReader is registered and available.
 * The camera opens in onResume (once the TextureView is ready) and closes in onPause.
 * Kept as one file on purpose (about 1000 lines, over the 800 soft ceiling): Cámara and Lupa share
 * the whole camera lifecycle, and the screen group owns only this file for them.
 */
public final class SimpleCameraActivity extends Activity {
    public static final String EXTRA_MODE = "mode";
    public static final String MODE_LUPA = "lupa";

    /** Reads a still of the magnifier aloud. Registered by an optional add-on; none in the free build. */
    public interface MagnifierReader {
        /** Checked each time the Lupa opens; false means no LEER EN VOZ ALTA row. */
        boolean isAvailable(Context c);

        /** Called on the main thread with the still on screen; do slow work on another thread. */
        void read(Activity activity, Bitmap still);
    }

    private static volatile MagnifierReader magnifierReader;

    /** Registers (or with null removes) the reader behind LEER EN VOZ ALTA. */
    public static void setMagnifierReader(MagnifierReader r) {
        magnifierReader = r;
    }

    private static final String TAG = "AbueloCamera";
    private static final int[] ZOOM_STEPS = {2, 3, 4, 6};
    /** Capture anyway if exposure and focus have not settled by then (fixed-focus and virtual cameras). */
    private static final long CONVERGE_TIMEOUT_MS = 1500L;
    /** No picture from the camera by then counts as a failed save. */
    private static final long CAPTURE_WATCHDOG_MS = 6000L;
    /** Once the picture is in: checking, saving and decoding it must end by then (slow phones). */
    private static final long SAVE_WATCHDOG_MS = 20000L;
    /**
     * The screen stays on while she uses it (spec), but not forever: after this long without a
     * touch it may time out as usual, and onPause then closes the camera and the Lupa's light.
     * Long enough to read a whole leaflet through the Lupa without touching the screen.
     */
    private static final long IDLE_SCREEN_MS = 10 * 60 * 1000L;
    private static final long MAX_STILL_PIXELS = 12_000_000L;
    /** Preview bounds that camera2 guarantees next to a JPEG stream on every device class. */
    private static final int MAX_PREVIEW_LONG = 1920;
    private static final int MAX_PREVIEW_SHORT = 1080;
    private static final int JPEG_QUALITY = 92;
    private static final int BLANK_CHECK_PX = 96;
    private static final int PERMISSION_REQUEST = 41;

    private boolean lupa;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private HandlerThread cameraThread;
    private Handler cameraHandler;

    // views
    private TextureView textureView;
    private ImageView reviewView;
    private TextView zoomChip;
    private TextView stillChip;
    private TextView savedChip;
    private View blankChip;
    private Key shutter;
    private Key stillKey;
    private Key liveKey;

    // camera
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader stillReader;
    private Surface previewSurface;
    private Rect sensorRect;
    private float maxDigitalZoom = 1f;
    private boolean flashAvailable;
    private boolean afContinuous;
    private int sensorOrientation = 90;
    private Size previewSize = new Size(1280, 960);
    private Size stillSize = new Size(1280, 960);
    /** Bumped on every open and close, so late callbacks of an old camera are ignored. */
    private int cameraGen = 0;
    private boolean opening = false;
    private boolean resumed = false;
    private boolean permissionAsked = false;

    // photo
    private boolean shooting = false;
    private volatile boolean waitingToShoot = false;
    /** Bumped on every tap, watchdog and close: results of an older shot are ignored. */
    private volatile int shotId = 0;
    private static final int NO_SHOT = -1;
    /** The shot whose still request is out; the next JPEG belongs to it (NO_SHOT: none expected). */
    private volatile int pendingShot = NO_SHOT;
    /** The viewfinder size read on main when the shot is taken, for decoding off main. */
    private volatile int shotViewW = 0;
    private volatile int shotViewH = 0;

    // lupa
    private int zoomIndex = 0;
    private boolean frozen = false;
    private float cropZoom = 1f;
    /** The zoom step on screen when QUIETA was pressed. */
    private float frozenZoom = 1f;

    private final Runnable convergeTimeout = this::takeStill;
    private final Runnable captureWatchdog = () -> {
        shotId++;
        onSaveFailed();
    };
    private final Runnable releaseScreen =
            () -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    private final Runnable endReview = this::endReview;
    private final Runnable hideBlank = () -> blankChip.setVisibility(View.GONE);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lupa = getIntent() != null && MODE_LUPA.equals(getIntent().getStringExtra(EXTRA_MODE));
        cameraThread = new HandlerThread("camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());

        LinearLayout content = Ui.screen(this, lupa ? R.string.lupa_title : R.string.camera_title, true);
        content.addView(buildViewfinder(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        if (lupa) {
            buildLupaKeys(content);
        } else {
            shutter = Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY, R.drawable.ic_photo_camera,
                    getString(R.string.camera_shoot), null, this::onShutter);
            addRow(content, shutter, Key.Size.PRIMARY.heightPx(this));
        }
        addRow(content, Ui.buildHomeButton(this), Ui.navKeyPx(this));
        Ui.onBack(this, () -> Ui.goHome(this));

        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                openIfReady();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                applyTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                closeCamera();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });
        if (lupa) VoiceSpeaker.speak(this, getString(R.string.lupa_open_spoken));
    }

    // --- layout ---------------------------------------------------------------------------------

    private View buildViewfinder() {
        FrameLayout finder = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.night));
        bg.setCornerRadius(Ui.dp(this, Ui.RADIUS_PILL_DP));
        finder.setBackground(bg);
        finder.setClipToOutline(true);
        textureView = new TextureView(this);
        textureView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        finder.addView(textureView, matchParent());

        reviewView = new ImageView(this);
        reviewView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        reviewView.setBackgroundColor(getColor(R.color.night));
        reviewView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        reviewView.setVisibility(View.GONE);
        finder.addView(reviewView, matchParent());

        int margin = Ui.dp(this, 10);
        if (lupa) {
            zoomChip = chip(R.color.surface, R.color.ink);
            FrameLayout.LayoutParams zl = wrap(Gravity.TOP | Gravity.START, margin);
            finder.addView(zoomChip, zl);
            stillChip = chip(R.color.surface, R.color.ink);
            stillChip.setText(R.string.lupa_still_chip);
            stillChip.setVisibility(View.GONE);
            finder.addView(stillChip, wrap(Gravity.TOP | Gravity.END, margin));
            showZoomChip();
        } else {
            savedChip = Ui.autoText(this, getString(R.string.camera_saved), Ui.Type.TITLE, R.color.ok_ink, 1);
            savedChip.setGravity(Gravity.CENTER);
            savedChip.setBackground(Ui.rounded(this, R.color.ok_bg, Ui.RADIUS_PILL_DP));
            int pad = Ui.dp(this, 12);
            savedChip.setPadding(pad, pad, pad, pad);
            savedChip.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            savedChip.setVisibility(View.GONE);
            FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            sl.setMargins(margin, margin, margin, margin);
            finder.addView(savedChip, sl);
            blankChip = buildBlankChip();
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            bl.setMargins(margin, margin, margin, margin);
            finder.addView(blankChip, bl);
        }
        return finder;
    }

    private View buildBlankChip() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(Ui.rounded(this, R.color.danger_soft_bg, Ui.RADIUS_PILL_DP));
        int pad = Ui.dp(this, 12);
        box.setPadding(pad, pad, pad, pad);
        box.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView title = Ui.autoText(this, getString(R.string.camera_blank_title), Ui.Type.TITLE,
                R.color.danger_soft_ink, 1);
        title.setGravity(Gravity.CENTER);
        box.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView sentence = Ui.text(this, getString(R.string.camera_blank_sentence), Ui.Type.BODY,
                R.color.danger_soft_ink);
        sentence.setGravity(Gravity.CENTER);
        sentence.setMaxLines(3);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(this, 8);
        box.addView(sentence, slp);
        box.setVisibility(View.GONE);
        return box;
    }

    private void buildLupaKeys(LinearLayout content) {
        LinearLayout zoomRow = new LinearLayout(this);
        zoomRow.setOrientation(LinearLayout.HORIZONTAL);
        Key smaller = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF_2LINE, 0, getString(R.string.lupa_more),
                getString(R.string.lupa_smaller), () -> stepZoom(-1));
        Key bigger = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF_2LINE, 0, getString(R.string.lupa_more),
                getString(R.string.lupa_bigger), () -> stepZoom(+1));
        addPair(zoomRow, smaller, bigger);
        addRow(content, zoomRow, Key.Size.HALF_2LINE.heightPx(this));

        LinearLayout stillRow = new LinearLayout(this);
        stillRow.setOrientation(LinearLayout.HORIZONTAL);
        stillKey = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, 0, getString(R.string.lupa_still), null, this::freeze);
        liveKey = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, 0, getString(R.string.lupa_live), null, this::goLive);
        addPair(stillRow, stillKey, liveKey);
        addRow(content, stillRow, Ui.navKeyPx(this));
        showFrozenState();

        MagnifierReader reader = magnifierReader;
        if (reader != null && reader.isAvailable(this)) {
            Key read = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY, R.drawable.ic_record_voice_over,
                    getString(R.string.lupa_read), null, this::readAloud);
            addRow(content, read, Ui.navKeyPx(this));
        }
    }

    private void addPair(LinearLayout row, View left, View right) {
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rp.setMarginStart(Ui.gapPx(this));
        row.addView(right, rp);
    }

    private void addRow(LinearLayout content, View row, int heightPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx);
        lp.topMargin = Ui.gapPx(this);
        content.addView(row, lp);
    }

    private TextView chip(int bgRes, int textRes) {
        TextView t = Ui.text(this, "", Ui.Type.CAPTION, textRes);
        t.setTypeface(Ui.font(this, Ui.WEIGHT_HEAVY));
        t.setMaxLines(1);
        t.setBackground(Ui.rounded(this, bgRes, Ui.RADIUS_PILL_DP));
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return t;
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static FrameLayout.LayoutParams wrap(int gravity, int margin) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
        lp.setMargins(margin, margin, margin, margin);
        return lp;
    }

    // --- lifecycle ------------------------------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        keepScreenOn();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!permissionAsked) {
                permissionAsked = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, PERMISSION_REQUEST);
            } else {
                showNoCamera();
            }
            return;
        }
        openIfReady();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != PERMISSION_REQUEST || !resumed) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            openIfReady();
        } else {
            showNoCamera();
        }
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        keepScreenOn();
    }

    /** Screen on now, released after IDLE_SCREEN_MS without a touch. */
    private void keepScreenOn() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        main.removeCallbacks(releaseScreen);
        main.postDelayed(releaseScreen, IDLE_SCREEN_MS);
    }

    @Override
    protected void onPause() {
        resumed = false;
        main.removeCallbacks(releaseScreen);
        // closeCamera drops a shot in flight (cancelShot); a JPEG already on the worker is still saved.
        endReview();
        if (blankChip != null) blankChip.setVisibility(View.GONE);
        if (frozen) {
            frozen = false;
            showFrozenState();
        }
        closeCamera();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        worker.shutdown();
        cameraThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }

    // --- opening the camera ---------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private void openIfReady() {
        if (!resumed || device != null || opening || !textureView.isAvailable()) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        String id = cm == null ? null : readRearCamera(cm);
        if (id == null) {
            showNoCamera();
            return;
        }
        opening = true;
        final int gen = ++cameraGen;
        try {
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    main.post(() -> {
                        if (gen != cameraGen || !resumed) {
                            camera.close();
                            return;
                        }
                        opening = false;
                        device = camera;
                        startSession(gen);
                    });
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    main.post(() -> lostCamera(gen));
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    camera.close();
                    Log.w(TAG, "camera error " + error);
                    main.post(() -> lostCamera(gen));
                }
            }, cameraHandler);
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "camera open failed", e);
            opening = false;
            showNoCamera();
        }
    }

    /** Finds the rear camera and reads what the screen needs from it. Null if there is none. */
    private String readRearCamera(CameraManager cm) {
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) continue;
                sensorRect = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                Float maxZoom = cc.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
                maxDigitalZoom = maxZoom == null ? 1f : Math.max(1f, maxZoom);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                flashAvailable = flash != null && flash;
                Integer orientation = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
                sensorOrientation = orientation == null ? 90 : orientation;
                afContinuous = contains(cc.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES),
                        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map != null) {
                    stillSize = pickStillSize(map.getOutputSizes(ImageFormat.JPEG), stillSize);
                    previewSize = pickPreviewSize(map.getOutputSizes(SurfaceTexture.class), stillSize, previewSize);
                }
                return id;
            }
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "camera list failed", e);
        }
        return null;
    }

    private static boolean contains(int[] values, int wanted) {
        if (values == null) return false;
        for (int v : values) if (v == wanted) return true;
        return false;
    }

    /** The largest JPEG size of at most 12 MP (the smallest one if every size is larger). */
    static Size pickStillSize(Size[] sizes, Size fallback) {
        if (sizes == null || sizes.length == 0) return fallback;
        Size best = null;
        Size smallest = sizes[0];
        for (Size s : sizes) {
            long px = (long) s.getWidth() * s.getHeight();
            if (px < (long) smallest.getWidth() * smallest.getHeight()) smallest = s;
            if (px <= MAX_STILL_PIXELS && (best == null || px > (long) best.getWidth() * best.getHeight())) best = s;
        }
        return best != null ? best : smallest;
    }

    /** The largest preview size within 1920x1080 (either way round), with the still's shape if possible. */
    static Size pickPreviewSize(Size[] sizes, Size still, Size fallback) {
        if (sizes == null || sizes.length == 0) return fallback;
        float shape = (float) still.getWidth() / still.getHeight();
        Size sameShape = null;
        Size any = null;
        for (Size s : sizes) {
            long px = (long) s.getWidth() * s.getHeight();
            int longSide = Math.max(s.getWidth(), s.getHeight());
            int shortSide = Math.min(s.getWidth(), s.getHeight());
            if (longSide > MAX_PREVIEW_LONG || shortSide > MAX_PREVIEW_SHORT) continue;
            if (any == null || px > (long) any.getWidth() * any.getHeight()) any = s;
            boolean matches = Math.abs((float) s.getWidth() / s.getHeight() - shape) < 0.02f;
            if (matches && (sameShape == null || px > (long) sameShape.getWidth() * sameShape.getHeight())) {
                sameShape = s;
            }
        }
        if (sameShape != null) return sameShape;
        return any != null ? any : sizes[sizes.length - 1];
    }

    @SuppressWarnings("deprecation")
    private void startSession(int gen) {
        SurfaceTexture st = textureView.getSurfaceTexture();
        if (device == null || st == null) return;
        try {
            st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            previewSurface = new Surface(st);
            List<Surface> targets = new ArrayList<>();
            targets.add(previewSurface);
            if (!lupa) {
                stillReader = ImageReader.newInstance(stillSize.getWidth(), stillSize.getHeight(), ImageFormat.JPEG, 2);
                final ImageReader reader = stillReader;
                reader.setOnImageAvailableListener(r -> onStillImage(r, gen), cameraHandler);
                targets.add(reader.getSurface());
            }
            applyTransform();
            device.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession s) {
                    main.post(() -> {
                        if (gen != cameraGen || !resumed) {
                            s.close();
                            return;
                        }
                        session = s;
                        startPreview();
                    });
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession s) {
                    main.post(() -> lostCamera(gen));
                }
            }, cameraHandler);
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "session failed", e);
            lostCamera(gen);
        }
    }

    private void lostCamera(int gen) {
        if (gen != cameraGen) return;
        closeCamera();
        if (resumed) showNoCamera();
    }

    private void closeCamera() {
        cancelShot();
        cameraGen++;
        opening = false;
        try {
            if (session != null) session.close();
            if (device != null) device.close();
        } catch (RuntimeException e) {
            Log.w(TAG, "camera close failed", e);
        }
        // Closed on the camera thread, after any onStillImage still copying from it.
        final ImageReader reader = stillReader;
        if (reader != null && !cameraHandler.post(reader::close)) reader.close();
        session = null;
        device = null;
        stillReader = null;
        if (previewSurface != null) previewSurface.release();
        previewSurface = null;
    }

    /** Drops a shot in flight (camera lost, screen left): no timer stays armed, the key is free. */
    private void cancelShot() {
        shotId++;
        waitingToShoot = false;
        main.removeCallbacks(convergeTimeout);
        main.removeCallbacks(captureWatchdog);
        releaseShutter();
    }

    private void showNoCamera() {
        if (Sheet.showing(this) != null) return;
        Sheet.error(this, R.drawable.ic_error, getString(R.string.camera_no_camera_title),
                getString(R.string.camera_no_camera_sentence), null, 0, null);
    }

    // --- preview, zoom and light ----------------------------------------------------------------

    /** (Re)starts the live image with the current zoom, the light on in the Lupa. */
    private void startPreview() {
        if (session == null || device == null || previewSurface == null) return;
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(previewSurface);
            if (afContinuous) b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            if (flashAvailable) {
                b.set(CaptureRequest.FLASH_MODE, lupa ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            }
            cropZoom = lupa ? Math.min(currentZoom(), maxDigitalZoom) : 1f;
            Rect crop = cropFor(cropZoom);
            if (crop != null) b.set(CaptureRequest.SCALER_CROP_REGION, crop);
            session.setRepeatingRequest(b.build(), previewWatcher, cameraHandler);
            applyTransform();
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "preview failed", e);
            lostCamera(cameraGen);
        }
    }

    private Rect cropFor(float zoom) {
        if (sensorRect == null) return null;
        int w = Math.round(sensorRect.width() / zoom);
        int h = Math.round(sensorRect.height() / zoom);
        int left = (sensorRect.width() - w) / 2;
        int top = (sensorRect.height() - h) / 2;
        return new Rect(left, top, left + w, top + h);
    }

    private float currentZoom() {
        return ZOOM_STEPS[zoomIndex];
    }

    /**
     * Centre-crops the stream to the viewfinder (no stretching) and adds the part of the zoom the
     * sensor crop cannot give: live, total zoom = crop × view scale. A still gets no new frame, and
     * a TextureView only takes a new setTransform with the next frame, so on a still the zoom is a
     * scale of the view itself around its centre (below the frozen zoom the still gets smaller).
     */
    private void applyTransform() {
        if (frozen) {
            float still = currentZoom() / frozenZoom;
            textureView.setScaleX(still);
            textureView.setScaleY(still);
            return;
        }
        textureView.setScaleX(1f);
        textureView.setScaleY(1f);
        int vw = textureView.getWidth();
        int vh = textureView.getHeight();
        if (vw <= 0 || vh <= 0) return;
        boolean sideways = sensorOrientation == 90 || sensorOrientation == 270;
        float cw = sideways ? previewSize.getHeight() : previewSize.getWidth();
        float ch = sideways ? previewSize.getWidth() : previewSize.getHeight();
        float viewShape = (float) vw / vh;
        float streamShape = cw / ch;
        float sx = 1f;
        float sy = 1f;
        if (viewShape > streamShape) {
            sy = viewShape / streamShape;
        } else {
            sx = streamShape / viewShape;
        }
        float extra = 1f;
        if (lupa) extra = currentZoom() / cropZoom;
        Matrix m = new Matrix();
        m.setScale(sx * extra, sy * extra, vw / 2f, vh / 2f);
        textureView.setTransform(m);
    }

    private void stepZoom(int delta) {
        int target = zoomIndex + delta;
        if (target < 0) {
            VoiceSpeaker.speak(this, getString(R.string.lupa_smallest_spoken));
            return;
        }
        if (target >= ZOOM_STEPS.length) {
            VoiceSpeaker.speak(this, getString(R.string.lupa_biggest_spoken));
            return;
        }
        zoomIndex = target;
        showZoomChip();
        if (frozen) {
            applyTransform();
        } else {
            startPreview();
        }
    }

    private void showZoomChip() {
        int z = ZOOM_STEPS[zoomIndex];
        zoomChip.setText(getString(R.string.lupa_zoom_chip, z));
        zoomChip.setContentDescription(getString(R.string.lupa_zoom_described, z));
    }

    /** QUIETA: the image stops (the last frame stays on the TextureView). */
    private void freeze() {
        if (frozen || session == null) return;
        try {
            session.stopRepeating();
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "freeze failed", e);
            return;
        }
        frozen = true;
        frozenZoom = currentZoom();
        showFrozenState();
        applyTransform();
    }

    /** SEGUIR: back to the live image at the current zoom. */
    private void goLive() {
        if (!frozen) return;
        frozen = false;
        showFrozenState();
        startPreview();
    }

    private void showFrozenState() {
        if (stillKey == null) return;
        if (!frozen) {
            textureView.setScaleX(1f);
            textureView.setScaleY(1f);
        }
        stillKey.setSelected(frozen);
        liveKey.setSelected(!frozen);
        stillChip.setVisibility(frozen ? View.VISIBLE : View.GONE);
    }

    private void readAloud() {
        MagnifierReader reader = magnifierReader;
        if (reader == null || session == null) return;
        freeze();
        Bitmap still = textureView.getBitmap();
        if (still != null) reader.read(this, still);
    }

    // --- taking a photo -------------------------------------------------------------------------

    /** Latest exposure and focus states of the live image, so the still waits until they settle. */
    private final CameraCaptureSession.CaptureCallback previewWatcher = new CameraCaptureSession.CaptureCallback() {
        @Override
        public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest request, TotalCaptureResult result) {
            if (waitingToShoot && settled(result.get(CaptureResult.CONTROL_AE_STATE),
                    result.get(CaptureResult.CONTROL_AF_STATE))) {
                main.post(SimpleCameraActivity.this::takeStill);
            }
        }
    };

    static boolean settled(Integer ae, Integer af) {
        boolean aeOk = ae == null || ae == CaptureResult.CONTROL_AE_STATE_CONVERGED
                || ae == CaptureResult.CONTROL_AE_STATE_LOCKED || ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED;
        boolean afOk = af == null || af == CaptureResult.CONTROL_AF_STATE_INACTIVE
                || af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                || af == CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED
                || af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
                || af == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED;
        return aeOk && afOk;
    }

    /** HACER FOTO: inert from the tap until the photo has been shown (or rejected). */
    private void onShutter() {
        if (shooting || session == null || stillReader == null) return;
        shooting = true;
        shotId++;
        Ui.setInert(shutter, true);
        main.removeCallbacks(hideBlank);
        blankChip.setVisibility(View.GONE);
        waitingToShoot = true;
        main.postDelayed(convergeTimeout, CONVERGE_TIMEOUT_MS);
    }

    private void takeStill() {
        if (!waitingToShoot) return;
        waitingToShoot = false;
        main.removeCallbacks(convergeTimeout);
        if (session == null || device == null || stillReader == null) {
            onSaveFailed();
            return;
        }
        shotViewW = textureView.getWidth();
        shotViewH = textureView.getHeight();
        final int gen = cameraGen;
        final int shot = shotId;
        pendingShot = shot;
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(stillReader.getSurface());
            if (afContinuous) b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            // The screen is portrait only and this is the rear camera: the sensor angle is the photo's angle.
            b.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) JPEG_QUALITY);
            session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureFailed(CameraCaptureSession s, CaptureRequest request, CaptureFailure failure) {
                    Log.w(TAG, "still capture failed, reason " + failure.getReason());
                    main.post(() -> {
                        if (gen != cameraGen || shot != shotId) return;
                        shotId++;
                        onSaveFailed();
                    });
                }
            }, cameraHandler);
            main.postDelayed(captureWatchdog, CAPTURE_WATCHDOG_MS);
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "capture failed", e);
            onSaveFailed();
        }
    }

    /** Camera thread: copies the JPEG out and checks, saves and decodes it on the worker. */
    private void onStillImage(ImageReader reader, int gen) {
        final int shot = pendingShot;
        pendingShot = NO_SHOT;
        byte[] jpeg;
        try (Image image = reader.acquireNextImage()) {
            if (image == null) return;
            ByteBuffer buf = image.getPlanes()[0].getBuffer();
            jpeg = new byte[buf.remaining()];
            buf.get(jpeg);
        } catch (RuntimeException e) {
            Log.w(TAG, "still unreadable", e);
            main.post(() -> {
                if (gen == cameraGen && shot == shotId) onSaveFailed();
            });
            return;
        }
        if (shot == NO_SHOT || shot != shotId) {
            // Too late: the watchdog already said it failed, or she left. Never save it behind her back.
            Log.w(TAG, "stale still dropped");
            return;
        }
        // The picture is in: from here the watchdog times the check and the save, with more room.
        main.post(() -> {
            if (gen != cameraGen || shot != shotId) return;
            main.removeCallbacks(captureWatchdog);
            main.postDelayed(captureWatchdog, SAVE_WATCHDOG_MS);
        });
        final int w = PhotosActivity.sizeOr(shotViewW, getResources().getDisplayMetrics().widthPixels);
        final int h = PhotosActivity.sizeOr(shotViewH, getResources().getDisplayMetrics().heightPixels / 2);
        final Context app = getApplicationContext();
        try {
            worker.execute(() -> checkAndSave(app, jpeg, w, h, gen, shot));
        } catch (RejectedExecutionException e) {
            // The screen was destroyed while the camera was still delivering: nothing to show.
            Log.w(TAG, "late still", e);
        }
    }

    /** Worker: rejects a blank frame, saves the JPEG, decodes it for the review. */
    private void checkAndSave(Context app, byte[] jpeg, int w, int h, int gen, int shot) {
        PhotosActivity.Decoded check = PhotosActivity.decodeOriented(
                () -> new ByteArrayInputStream(jpeg), BLANK_CHECK_PX, BLANK_CHECK_PX);
        if (check == null) {
            postIfCurrent(gen, shot, this::onSaveFailed);
            return;
        }
        boolean blank = PhotosActivity.looksBlank(check.bitmap);
        check.bitmap.recycle();
        if (blank) {
            postIfCurrent(gen, shot, this::onBlank);
            return;
        }
        if (!saveJpeg(app, jpeg)) {
            postIfCurrent(gen, shot, this::onSaveFailed);
            return;
        }
        PhotosActivity.Decoded shown = PhotosActivity.decodeOriented(() -> new ByteArrayInputStream(jpeg), w, h);
        postIfCurrent(gen, shot, () -> onSaved(shown == null ? null : shown.bitmap));
    }

    /** Runs a shot's result on main only if that shot is still the current one on this camera. */
    private void postIfCurrent(int gen, int shot, Runnable result) {
        main.post(() -> {
            if (gen == cameraGen && shot == shotId && resumed) result.run();
        });
    }

    /** MediaStore on API 29+ (DCIM/Camera); the app's own pictures folder on API 28. */
    static boolean saveJpeg(Context c, byte[] jpeg) {
        String name = PhotosActivity.OWN_PREFIX
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            File dir = c.getExternalFilesDir(PhotosActivity.OWN_PHOTOS_DIR);
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) return false;
            try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
                out.write(jpeg);
                return true;
            } catch (IOException e) {
                Log.w(TAG, "photo save failed", e);
                return false;
            }
        }
        ContentResolver resolver = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
        v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/Camera");
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (uri == null) return false;
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) throw new IOException("no output stream");
                out.write(jpeg);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return true;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "photo save failed", e);
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (RuntimeException ignored) {
                    // nothing more to clean up
                }
            }
            return false;
        }
    }

    /** The photo just taken fills the viewfinder for 2 s with «FOTO GUARDADA». */
    private void onSaved(Bitmap photo) {
        main.removeCallbacks(captureWatchdog);
        if (photo != null) {
            reviewView.setImageBitmap(photo);
            reviewView.setVisibility(View.VISIBLE);
        }
        savedChip.setVisibility(View.VISIBLE);
        VoiceSpeaker.speak(this, getString(R.string.camera_saved_spoken));
        main.postDelayed(endReview, Ui.CONFIRM_SHEET_MS);
    }

    private void endReview() {
        main.removeCallbacks(endReview);
        if (reviewView != null) {
            reviewView.setVisibility(View.GONE);
            reviewView.setImageDrawable(null);
        }
        if (savedChip != null) savedChip.setVisibility(View.GONE);
        releaseShutter();
    }

    private void onBlank() {
        main.removeCallbacks(captureWatchdog);
        blankChip.setVisibility(View.VISIBLE);
        VoiceSpeaker.speak(this, getString(R.string.camera_blank_spoken));
        main.postDelayed(hideBlank, Ui.MESSAGE_MIN_MS);
        releaseShutter();
    }

    private void onSaveFailed() {
        main.removeCallbacks(captureWatchdog);
        waitingToShoot = false;
        releaseShutter();
        if (!resumed) return;
        Sheet.error(this, R.drawable.ic_error, getString(R.string.camera_save_failed_title),
                getString(R.string.camera_save_failed_sentence), getString(R.string.kit_retry), R.drawable.ic_refresh, null);
    }

    private void releaseShutter() {
        shooting = false;
        if (shutter != null) Ui.setInert(shutter, false);
    }
}
