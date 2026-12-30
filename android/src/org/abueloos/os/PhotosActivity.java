package org.abueloos.os;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fotos (spec §6.9): one photo at a time in a white frame, a two-line caption (who, then when and
 * «foto 3 de 12»), ANTERIOR / VER MÁS without wrap-around, then VOLVER AL INICIO. The family's
 * photos come first, then the ones she took. Photos are decoded off the main thread at the frame's
 * size and turned by their EXIF orientation; near-black, one-colour and broken files are skipped,
 * and the counter only changes together with the picture.
 * EXTRA_SLIDESHOW: the charger slideshow (family photos only, 8 s each, any tap stops it). It
 * never starts or swallows a tap during a call, and it ends on unplugging and at night.
 */
public final class PhotosActivity extends Activity {
    public static final String EXTRA_SLIDESHOW = "slideshow";

    /** Prefix of the photos taken with this phone's camera (the older builds used the second one). */
    static final String OWN_PREFIX = "ABUELOOS_";
    static final String LEGACY_OWN_PREFIX = "ABUELOOS_";
    /** API 28 only: where the camera keeps her photos (MediaStore needs a storage permission there). */
    static final String OWN_PHOTOS_DIR = "own_photos";
    static final String FAMILY_PHOTOS_DIR = "family_photos";
    /** The phone's own camera folder: her photos taken with the stock camera app are hers too. */
    static final String CAMERA_RELATIVE_PATH = "DCIM/Camera/";

    /** Skip rule shared with the camera: mean luminance under this (0-255)... */
    static final double BLANK_MEAN_MAX = 12.0;
    /** ...or a standard deviation under this means near-black or one colour. */
    static final double BLANK_SD_MAX = 6.0;
    private static final int BLANK_SAMPLE_PX = 48;

    private static final int MAX_PHOTOS = 99;
    /** The slideshow belongs to the day: same window as the charger trigger in PowerWatcher. */
    private static final int SLIDESHOW_FIRST_HOUR = 9;
    private static final int SLIDESHOW_END_HOUR = 22;
    private static final String TAG = "AbueloPhotos";

    /** One album entry: where it is, whether she took it, and a fallback date. */
    static final class Photo {
        final Uri uri;
        final boolean own;
        final long fallbackMs;

        Photo(Uri uri, boolean own, long fallbackMs) {
            this.uri = uri;
            this.own = own;
            this.fallbackMs = fallbackMs;
        }
    }

    /** A decoded, upright picture and the day it was taken. */
    static final class Decoded {
        final Bitmap bitmap;
        final long takenMs;

        Decoded(Bitmap bitmap, long takenMs) {
            this.bitmap = bitmap;
            this.takenMs = takenMs;
        }
    }

    /** Opens the same image again (bounds, EXIF and pixels each need their own stream). */
    interface Source {
        InputStream open() throws IOException;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final List<Photo> photos = new ArrayList<>();
    private FrameLayout frame;
    private ImageView imageView;
    private LinearLayout captionBox;
    private TextView captionWho;
    private TextView captionWhen;
    private PagerBar pager;
    private Photo shown;
    private String shownDay = "";
    private int generation = 0;
    private boolean slideshow = false;
    private boolean swallowGesture = false;
    private boolean destroyed = false;
    private boolean powerWatchOn = false;
    /** A call took the screen from the slideshow: when Fotos comes back, the album stays. */
    private boolean callInterrupted = false;

    private final Runnable nextSlide = new Runnable() {
        @Override
        public void run() {
            // One photo: nothing to change (redrawing it would blink every 8 s).
            if (!slideshow || photos.size() < 2) return;
            int at = shown == null ? -1 : photos.indexOf(shown);
            showAt((at + 1) % photos.size(), +1, true);
        }
    };

    /** 22:00: the frame goes back to the album so the screen can go off for the night. */
    private final Runnable nightStop = () -> {
        if (slideshow) stopSlideshow();
    };

    /** Unplugged: the frame ends, or the screen would stay on until the battery is empty. */
    private final BroadcastReceiver powerWatch = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (slideshow && Intent.ACTION_POWER_DISCONNECTED.equals(intent.getAction())) stopSlideshow();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        slideshow = getIntent() != null && getIntent().getBooleanExtra(EXTRA_SLIDESHOW, false);
        if (slideshow && StatusCenter.callOnItsWay(this)) {
            // Never put a photo frame over a ringing or active call, or one about to be placed.
            finish();
            return;
        }
        // Outside its hours, unplugged or with a notice waiting: the plain album, and no frame sentence.
        if (slideshow && !slideshowAllowed()) slideshow = false;
        LinearLayout content = Ui.screen(this, R.string.photos_title, false);
        buildContent(content);
        Ui.onBack(this, () -> Ui.goHome(this));

        photos.addAll(collectPhotos(this, !slideshow));
        if (slideshow && photos.isEmpty()) {
            // No family photos yet: no frame to show on the charger, so leave quietly.
            finish();
            return;
        }
        if (slideshow) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            TitleBar bar = TitleBar.find(this);
            if (bar != null) bar.setSubtitle(getString(R.string.photos_charging));
            pager.setVisibility(View.INVISIBLE);
            VoiceSpeaker.speakAmbient(this, getString(R.string.photos_slideshow_spoken));
        }
        // Decode at the frame's real size, so wait for the first layout.
        frame.post(() -> {
            if (photos.isEmpty()) {
                showEmpty();
            } else {
                showAt(0, +1, false);
            }
        });
    }

    private void buildContent(LinearLayout content) {
        int gap = Ui.gapPx(this);
        frame = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.surface));
        bg.setCornerRadius(Ui.dp(this, Ui.RADIUS_PILL_DP));
        bg.setStroke(Ui.dp(this, 2), getColor(R.color.ink));
        frame.setBackground(bg);
        frame.setClipToOutline(true);
        int inset = Ui.dp(this, 4);
        frame.setPadding(inset, inset, inset, inset);
        imageView = new ImageView(this);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        frame.addView(imageView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout caption = new LinearLayout(this);
        captionBox = caption;
        caption.setOrientation(LinearLayout.VERTICAL);
        caption.setGravity(android.view.Gravity.CENTER_VERTICAL);
        caption.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        captionWho = Ui.autoText(this, "", Ui.Type.CAPTION, R.color.ink, 1);
        captionWhen = Ui.autoText(this, "", Ui.Type.CAPTION, R.color.ink_soft, 1);
        caption.addView(captionWho, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        caption.addView(captionWhen, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 68, 64));
        clp.topMargin = gap;
        content.addView(caption, clp);

        pager = new PagerBar(this, false, target -> {
            int at = shown == null ? 0 : photos.indexOf(shown);
            showAt(target, target >= at ? +1 : -1, false);
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                PagerBar.heightPx(this, false));
        plp.topMargin = gap;
        content.addView(pager, plp);

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 80, 72));
        hlp.topMargin = gap;
        content.addView(Ui.buildHomeButton(this), hlp);
    }

    // --- showing --------------------------------------------------------------------------------

    /**
     * Decodes photos[target] off the main thread, then shows it with its caption and count. A file
     * that fails or looks blank is dropped and the next one in the same direction is tried.
     */
    private void showAt(int target, int direction, boolean fromSlideshow) {
        if (photos.isEmpty()) {
            showEmpty();
            return;
        }
        final int gen = ++generation;
        final Photo photo = photos.get(Math.max(0, Math.min(target, photos.size() - 1)));
        final int w = sizeOr(imageView.getWidth(), getResources().getDisplayMetrics().widthPixels);
        final int h = sizeOr(imageView.getHeight(), getResources().getDisplayMetrics().heightPixels / 2);
        final ContentResolver resolver = getContentResolver();
        // A frame.post can still run after onDestroy, when the decoder no longer takes work.
        if (destroyed) return;
        decoder.execute(() -> {
            Decoded d = decodeOriented(() -> resolver.openInputStream(photo.uri), w, h);
            if (d != null && looksBlank(d.bitmap)) {
                d.bitmap.recycle();
                d = null;
            }
            final Decoded result = d;
            main.post(() -> onDecoded(gen, photo, result, direction, fromSlideshow));
        });
    }

    private void onDecoded(int gen, Photo photo, Decoded d, int direction, boolean fromSlideshow) {
        if (destroyed || gen != generation) {
            if (d != null) d.bitmap.recycle();
            return;
        }
        if (d == null) {
            skip(photo, direction, fromSlideshow);
            return;
        }
        shown = photo;
        imageView.setImageBitmap(d.bitmap);
        Ui.crossfadeIn(imageView);
        int index = photos.indexOf(photo);
        String who = photo.own ? getString(R.string.photos_own) : FamilyPhotos.caption(this, photo.uri);
        String day = new SimpleDateFormat("EEEE d", Language.locale()).format(new Date(d.takenMs > 0 ? d.takenMs : photo.fallbackMs));
        String when = getString(R.string.photos_when_count, day, index + 1, photos.size());
        shownDay = day;
        captionWho.setText(who);
        captionWhen.setText(when);
        imageView.setContentDescription(who + ". " + when);
        pager.setPage(index, photos.size());
        if (slideshow) {
            main.removeCallbacks(nextSlide);
            main.postDelayed(nextSlide, Ui.SLIDESHOW_STEP_MS);
        }
    }

    /** Drops an unreadable photo and moves on; never leaves the old picture with a new position. */
    private void skip(Photo bad, int direction, boolean fromSlideshow) {
        int badAt = photos.indexOf(bad);
        photos.remove(bad);
        if (photos.isEmpty()) {
            showEmpty();
            return;
        }
        int next = direction >= 0 ? badAt : badAt - 1;
        if (fromSlideshow && next >= photos.size()) next = 0;
        if (next >= 0 && next < photos.size() && photos.get(next) != shown) {
            showAt(next, direction, fromSlideshow);
            return;
        }
        if (shown == null || !photos.contains(shown)) {
            showAt(0, +1, fromSlideshow);
            return;
        }
        // Nothing left that way: keep the picture, show its true position and say so.
        int at = photos.indexOf(shown);
        captionWhen.setText(getString(R.string.photos_when_count, shownDay, at + 1, photos.size()));
        pager.setPage(at, photos.size());
        if (fromSlideshow) {
            if (slideshow) main.postDelayed(nextSlide, Ui.SLIDESHOW_STEP_MS);
        } else {
            VoiceSpeaker.speak(this, getString(direction >= 0 ? R.string.photos_no_more_spoken
                    : R.string.kit_first_page_spoken));
        }
    }

    private void showEmpty() {
        shown = null;
        imageView.setImageResource(R.drawable.nb_tile_photos);
        captionWho.setText(R.string.photos_empty_title);
        captionWhen.setText(R.string.photos_empty_sentence);
        // A full sentence, not a count: on a narrow screen it may take a second line, and the
        // caption grows into the frame for it instead of cutting the end off.
        captionWhen.setMaxLines(2);
        ViewGroup.LayoutParams lp = captionBox.getLayoutParams();
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        captionBox.setLayoutParams(lp);
        imageView.setContentDescription(null);
        pager.setVisibility(View.INVISIBLE);
    }

    // --- slideshow ------------------------------------------------------------------------------

    /**
     * In the slideshow any tap only stops it and never reaches a key, except during a call: then
     * the tap goes through, so VOLVER A LA LLAMADA always works.
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (slideshow && action == MotionEvent.ACTION_DOWN) {
            stopSlideshow();
            swallowGesture = !StatusCenter.isInCall(this);
        }
        if (swallowGesture) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) swallowGesture = false;
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Back to the album: her own photos join after the family's, so the current position holds. */
    private void stopSlideshow() {
        slideshow = false;
        main.removeCallbacks(nextSlide);
        main.removeCallbacks(nightStop);
        stopPowerWatch();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        TitleBar bar = TitleBar.find(this);
        if (bar != null) bar.setSubtitle(null);
        List<Photo> all = collectPhotos(this, true);
        Uri keep = shown == null ? null : shown.uri;
        photos.clear();
        photos.addAll(all);
        shown = null;
        int at = 0;
        for (int i = 0; keep != null && i < photos.size(); i++) {
            if (photos.get(i).uri.equals(keep)) at = i;
        }
        if (photos.isEmpty()) {
            showEmpty();
            return;
        }
        pager.setVisibility(View.VISIBLE);
        showAt(at, +1, false);
    }

    @Override
    protected void onPause() {
        if (slideshow && StatusCenter.isInCall(this)) callInterrupted = true;
        main.removeCallbacks(nextSlide);
        main.removeCallbacks(nightStop);
        stopPowerWatch();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!slideshow) return;
        // After a call, or with a missed call or message waiting, she gets the album and its keys.
        if (callInterrupted || !slideshowAllowed()) {
            stopSlideshow();
            return;
        }
        startPowerWatch();
        main.postDelayed(nightStop, msUntilHour(Calendar.getInstance(), SLIDESHOW_END_HOUR));
        if (shown != null) main.postDelayed(nextSlide, Ui.SLIDESHOW_STEP_MS);
    }

    /** The frame runs only by day, on the charger, with no call and nothing waiting for her. */
    private boolean slideshowAllowed() {
        return !StatusCenter.callOnItsWay(this) && !StatusCenter.hasPendingNotice(this) && isPluggedIn()
                && isSlideshowHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
    }

    static boolean isSlideshowHour(int hour) {
        return hour >= SLIDESHOW_FIRST_HOUR && hour < SLIDESHOW_END_HOUR;
    }

    /** Milliseconds from now until hour:00 today (0 if that time has passed). */
    static long msUntilHour(Calendar now, int hour) {
        Calendar end = (Calendar) now.clone();
        end.set(Calendar.HOUR_OF_DAY, hour);
        end.set(Calendar.MINUTE, 0);
        end.set(Calendar.SECOND, 0);
        end.set(Calendar.MILLISECOND, 0);
        return Math.max(0L, end.getTimeInMillis() - now.getTimeInMillis());
    }

    /** The sticky battery state; if it cannot be read, assume plugged so the frame is not cut short. */
    private boolean isPluggedIn() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return battery == null || battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) != 0;
    }

    private void startPowerWatch() {
        if (powerWatchOn) return;
        IntentFilter f = new IntentFilter(Intent.ACTION_POWER_DISCONNECTED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(powerWatch, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(powerWatch, f);
        }
        powerWatchOn = true;
    }

    private void stopPowerWatch() {
        if (!powerWatchOn) return;
        powerWatchOn = false;
        try {
            unregisterReceiver(powerWatch);
        } catch (RuntimeException e) {
            Log.w(TAG, "power watch already gone", e);
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        decoder.shutdownNow();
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

    // --- sources --------------------------------------------------------------------------------

    /**
     * The family's photos (newest first), then, if asked, the ones she took (newest first): this
     * phone's ABUELOOS_ photos and her stock camera's DCIM/Camera, at most MAX_PHOTOS. WhatsApp
     * and Pictures are not read: WhatsApp images appear only from chats the family approves, and
     * that approval does not exist yet.
     */
    static List<Photo> collectPhotos(Context c, boolean includeOwn) {
        List<Photo> family = new ArrayList<>();
        List<Photo> own = new ArrayList<>();
        for (File f : imageFiles(c.getExternalFilesDir(FAMILY_PHOTOS_DIR))) {
            // Older builds saved her own photos here when the camera folder was not writable.
            (isOwnName(f.getName()) ? own : family).add(new Photo(Uri.fromFile(f), isOwnName(f.getName()), f.lastModified()));
        }
        List<Photo> out = new ArrayList<>(family);
        if (includeOwn) {
            for (File f : imageFiles(c.getExternalFilesDir(OWN_PHOTOS_DIR))) {
                own.add(new Photo(Uri.fromFile(f), true, f.lastModified()));
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                own.addAll(cameraFolderFiles());
            } else {
                own.addAll(ownFromMediaStore(c));
            }
            own.sort((a, b) -> Long.compare(b.fallbackMs, a.fallbackMs));
            out.addAll(own);
        }
        return out.size() > MAX_PHOTOS ? new ArrayList<>(out.subList(0, MAX_PHOTOS)) : out;
    }

    static boolean isOwnName(String name) {
        return name != null && (name.startsWith(OWN_PREFIX) || name.startsWith(LEGACY_OWN_PREFIX));
    }

    /** A MediaStore row she took: saved by this phone's camera screen, or in the stock camera folder. */
    static boolean isOwnPhoto(String name, String relativePath) {
        return isOwnName(name) || CAMERA_RELATIVE_PATH.equals(relativePath);
    }

    /** API 28: her stock camera's folder, read as files (READ_EXTERNAL_STORAGE is granted there). */
    @SuppressWarnings("deprecation")
    private static List<Photo> cameraFolderFiles() {
        List<Photo> out = new ArrayList<>();
        File dir = new File(Environment.getExternalStorageDirectory(), CAMERA_RELATIVE_PATH);
        for (File f : imageFiles(dir)) {
            if (out.size() >= MAX_PHOTOS) break;
            out.add(new Photo(Uri.fromFile(f), true, f.lastModified()));
        }
        return out;
    }

    private static List<File> imageFiles(File dir) {
        List<File> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] files = dir.listFiles(f -> {
            String n = f.getName().toLowerCase(Locale.ROOT);
            return f.isFile() && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png"));
        });
        if (files == null) return out;
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        out.addAll(Arrays.asList(files));
        return out;
    }

    /**
     * Her photos through MediaStore (API 29+): the ones this phone's camera screen saved, and with
     * the media permission (granted by the Device Owner) the stock camera's DCIM/Camera. Without
     * that permission only this app's own rows come back, which is still right.
     */
    private static List<Photo> ownFromMediaStore(Context c) {
        List<Photo> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return out;
        Uri table = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        String[] cols = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH};
        String name = MediaStore.Images.Media.DISPLAY_NAME;
        // «_» is a LIKE wildcard, so it is escaped; rows are checked again in Java below.
        String where = name + " LIKE ? ESCAPE '\\' OR " + name + " LIKE ? ESCAPE '\\' OR "
                + MediaStore.Images.Media.RELATIVE_PATH + " = ?";
        String[] args = {likePrefix(OWN_PREFIX), likePrefix(LEGACY_OWN_PREFIX), CAMERA_RELATIVE_PATH};
        try (Cursor cur = c.getContentResolver().query(table, cols, where, args,
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            while (cur != null && cur.moveToNext() && out.size() < MAX_PHOTOS) {
                if (!isOwnPhoto(cur.getString(2), cur.getString(3))) continue;
                out.add(new Photo(ContentUris.withAppendedId(table, cur.getLong(0)), true, cur.getLong(1) * 1000L));
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "own photos unavailable", e);
        }
        return out;
    }

    /** «ABUELOOS_» as a LIKE prefix with its underscores escaped: «ABUELOOS\_%». */
    static String likePrefix(String prefix) {
        return prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    // --- decoding (shared with the camera) ------------------------------------------------------

    /**
     * Decodes at about the requested size (never smaller), upright by EXIF, with the EXIF date.
     * Null if the file cannot be read. Call off the main thread.
     */
    static Decoded decodeOriented(Source src, int reqW, int reqH) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = src.open()) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            long taken = 0L;
            try (InputStream in = src.open()) {
                ExifInterface exif = new ExifInterface(in);
                orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                taken = exifDate(exif);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "no EXIF", e);
            }
            boolean turned = orientation == ExifInterface.ORIENTATION_ROTATE_90
                    || orientation == ExifInterface.ORIENTATION_ROTATE_270
                    || orientation == ExifInterface.ORIENTATION_TRANSPOSE
                    || orientation == ExifInterface.ORIENTATION_TRANSVERSE;
            int srcW = turned ? bounds.outHeight : bounds.outWidth;
            int srcH = turned ? bounds.outWidth : bounds.outHeight;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize(srcW, srcH, reqW, reqH);
            Bitmap bmp;
            try (InputStream in = src.open()) {
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;
            return new Decoded(upright(bmp, orientation), taken);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "photo unreadable", e);
            return null;
        }
    }

    /** A view's size, or the fallback before its first layout (never decode for a 0 px box). */
    static int sizeOr(int px, int fallback) {
        return px > 0 ? px : Math.max(1, fallback);
    }

    /** Largest power of two that keeps the image at least the requested size. */
    static int sampleSize(int srcW, int srcH, int reqW, int reqH) {
        int sample = 1;
        while (srcW / (sample * 2) >= Math.max(1, reqW) && srcH / (sample * 2) >= Math.max(1, reqH)) {
            sample *= 2;
        }
        return sample;
    }

    private static Bitmap upright(Bitmap bmp, int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: m.postRotate(90); m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: m.postRotate(270); m.postScale(-1, 1); break;
            default: return bmp;
        }
        Bitmap out = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
        if (out != bmp) bmp.recycle();
        return out;
    }

    private static long exifDate(ExifInterface exif) {
        String s = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
        if (s == null) s = exif.getAttribute(ExifInterface.TAG_DATETIME);
        if (s == null) return 0L;
        try {
            Date d = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.ROOT).parse(s.trim());
            return d == null ? 0L : d.getTime();
        } catch (ParseException e) {
            return 0L;
        }
    }

    /** Near-black or one colour (a covered lens, a blank upload): same rule for Fotos and Cámara. */
    static boolean looksBlank(Bitmap bmp) {
        Bitmap small = Bitmap.createScaledBitmap(bmp, BLANK_SAMPLE_PX, BLANK_SAMPLE_PX, true);
        int[] px = new int[BLANK_SAMPLE_PX * BLANK_SAMPLE_PX];
        small.getPixels(px, 0, BLANK_SAMPLE_PX, 0, 0, BLANK_SAMPLE_PX, BLANK_SAMPLE_PX);
        if (small != bmp) small.recycle();
        return looksBlank(px);
    }

    /** Mean luminance under BLANK_MEAN_MAX or standard deviation under BLANK_SD_MAX (0-255 scale). */
    static boolean looksBlank(int[] argb) {
        if (argb.length == 0) return true;
        double sum = 0;
        double sumSq = 0;
        for (int p : argb) {
            double y = 0.299 * ((p >> 16) & 0xFF) + 0.587 * ((p >> 8) & 0xFF) + 0.114 * (p & 0xFF);
            sum += y;
            sumSq += y * y;
        }
        double mean = sum / argb.length;
        double sd = Math.sqrt(Math.max(0, sumSq / argb.length - mean * mean));
        return mean < BLANK_MEAN_MAX || sd < BLANK_SD_MAX;
    }
}
