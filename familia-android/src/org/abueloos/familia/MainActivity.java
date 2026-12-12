package org.abueloos.familia;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;

/**
 * The only activity: top bar (title + cloud button), grandparent chips, the content of the
 * selected tab, bottom tab bar and toasts. Screens are rebuilt from FamilyStore on every change.
 * A toast has its own window, added again for each toast, so it shows above whatever is open:
 * a full-screen sheet (Ui.Sheet) or a dialog lives in a window over this one.
 */
public final class MainActivity extends Activity implements FamilyStore.Listener, FamilyStore.ToastSink {
    static final int TAB_STATUS = 0;
    static final int TAB_CONTACTS = 1;
    static final int TAB_REMINDERS = 2;
    static final int TAB_AGENDA = 3;
    static final int TAB_PHONE = 4;

    private static final String[] TAB_TITLES = {"Estado", "Contactos", "Medicinas", "Agenda", "Su móvil"};
    private static final int[] TAB_ICONS = {R.drawable.ic_heart, R.drawable.ic_group, R.drawable.ic_pill,
            R.drawable.ic_agenda, R.drawable.ic_smartphone};
    /** Tab labels shrink from 12 sp down to this so five fit at 360 dp with large text (font scale 1.3). */
    private static final int TAB_LABEL_MIN_SP = 9;
    private static final int TAB_LABEL_SP = 12;
    private static final long AUTO_REFRESH_MS = 60_000;
    private static final int REQ_PICK_IMAGE = 41;
    private static final int REQ_PICK_IMAGES = 42;
    /** Even with no new data, redraw now and then so "hace 5 minutos" and late medicines stay true. */
    private static final long MAX_CONTENT_AGE_MS = 60_000;
    /** A rebuild waits this long after the last touch or scroll, so it never cuts a gesture short. */
    private static final long IDLE_MS = 400;
    /** Room around a toast inside its window, for its shadow. */
    private static final int TOAST_PAD_DP = 12;
    /** How long a toast stays readable, counted from its first drawn frame. */
    private static final long TOAST_READ_MS = 4500;
    /** Upper bound for the first frame to arrive before the toast is dropped anyway. */
    private static final long TOAST_FIRST_FRAME_GRACE_MS = 10_000;

    /** Receives a picked photo (already scaled to at most 1440 px), or nothing if cancelled. */
    interface ImageCallback {
        void onImage(Bitmap image);
    }

    /** Receives the picked photos (at most the asked number), or nothing if cancelled. */
    interface UrisCallback {
        void onUris(java.util.List<Uri> uris);
    }

    private FamilyStore store;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int tab = TAB_STATUS;
    private String builtForElderId;
    private int builtForTab = -1;
    private int builtForRevision = -1;
    private boolean builtWhileRefreshing;
    private long builtAt;
    private int chipsRevision = -1;
    private String chipsForElderId;
    private boolean touching;
    private long lastInteractionAt;
    private float builtForFontScale;
    private int builtForDensity;
    private boolean pendingRebuild;
    private boolean resumed;
    private ImageCallback pendingImage;
    private UrisCallback pendingUris;
    private int pendingUrisMax;

    private TextView titleView;
    private LinearLayout cloudButton;
    private ProgressBar refreshSpinner;
    private HorizontalScrollView chipScroll;
    private LinearLayout chipRow;
    private FrameLayout contentHost;
    private View content;
    private LinearLayout tabBar;
    private LinearLayout toastView;
    /** toastView plus room for its shadow; the content of the toast window. */
    private FrameLayout toastFrame;
    private final Runnable hideToast = this::hideToastNow;
    private final Runnable idleRebuild = () -> {
        if (pendingRebuild) onStoreChanged();
    };

    private final Runnable autoRefresh = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            store.refresh();
            handler.postDelayed(this, AUTO_REFRESH_MS);
        }
    };

    // ==========================================================================================
    // Lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = FamilyStore.get(this);
        if (savedInstanceState != null) tab = savedInstanceState.getInt("tab", TAB_STATUS);
        builtForFontScale = getResources().getConfiguration().fontScale;
        builtForDensity = getResources().getConfiguration().densityDpi;
        buildChrome();
        store.addListener(this);
        store.setToastSink(this);
        rebuild();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        store.setToastSink(this);
        handler.removeCallbacks(autoRefresh);
        handler.post(autoRefresh);
        RemoteSection.resumeSheets();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        handler.removeCallbacks(autoRefresh);
        RemoteSection.pauseSheets();
        // The process may be killed in the background: write what was just saved right now.
        store.flush();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.fontScale != builtForFontScale || newConfig.densityDpi != builtForDensity) {
            // Text size or display size changed: every dp and sp of the chrome must be redone.
            builtForFontScale = newConfig.fontScale;
            builtForDensity = newConfig.densityDpi;
            content = null;
            builtForElderId = null;
            chipsRevision = -1;
            buildChrome();
            rebuild();
            return;
        }
        if (!hasFocusedTextField()) rebuild();
    }

    @Override
    protected void onDestroy() {
        // An editor left open would keep its "already open" guard set and this activity alive.
        ContactsScreen.closeEditor();
        RemindersScreen.closeEditor();
        AgendaScreen.closeEditor();
        AlbumSheet.close();
        RemoteSection.closeSheets();
        store.removeListener(this);
        store.setToastSink(null);
        removeToastWindow();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ==========================================================================================
    // Public API for screens

    FamilyStore store() {
        return store;
    }

    /** Opens "Conexión con los móviles". */
    void openCloudSettings() {
        CloudSettingsDialog.show(this);
    }

    /** Pulls from the cloud now (the spinner in the top bar shows while it runs). */
    void refreshNow() {
        store.refresh();
        // Shows "Actualizando…" on the button that was tapped; redrawn again when it ends.
        if (!hasFocusedTextField()) rebuildContent();
    }

    int currentTab() {
        return tab;
    }

    void selectTab(int newTab) {
        if (newTab == tab) return;
        tab = newTab;
        rebuild();
    }

    /** Rebuilds the top bar, the chips and the current screen right away (keeps the scroll position). */
    void rebuild() {
        pendingRebuild = false;
        updateChrome();
        rebuildContent();
    }

    /** Opens another app (dialer, maps, browser); shows a warning toast when none can handle it. */
    void startExternal(Intent intent, String failMessage) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            onToast(failMessage != null ? failMessage : "No hay ninguna app en este móvil para abrir esto.",
                    FamilyStore.TOAST_WARNING);
        }
    }

    /** Lets the user pick a photo from the gallery (no permission needed). cb runs on the main thread. */
    void pickImage(ImageCallback cb) {
        pendingImage = cb;
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
        } else {
            i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
        }
        try {
            startActivityForResult(i, REQ_PICK_IMAGE);
        } catch (ActivityNotFoundException e) {
            pendingImage = null;
            onToast("No hay ninguna galería de fotos en este móvil.", FamilyStore.TOAST_WARNING);
        }
    }

    /** Lets the user pick up to max photos from the gallery (no permission needed). Main thread. */
    void pickImages(int max, UrisCallback cb) {
        pendingUris = cb;
        pendingUrisMax = Math.max(1, max);
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            int limit = Math.min(pendingUrisMax, MediaStore.getPickImagesMaxLimit());
            if (limit > 1) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, limit);
        } else {
            i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        try {
            startActivityForResult(i, REQ_PICK_IMAGES);
        } catch (ActivityNotFoundException e) {
            pendingUris = null;
            onToast("No hay ninguna galería de fotos en este móvil.", FamilyStore.TOAST_WARNING);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGES) {
            UrisCallback cb = pendingUris;
            pendingUris = null;
            if (cb == null || resultCode != RESULT_OK || data == null) return;
            java.util.List<Uri> uris = new java.util.ArrayList<>();
            android.content.ClipData clip = data.getClipData();
            if (clip != null) {
                for (int k = 0; k < clip.getItemCount() && uris.size() < pendingUrisMax; k++) {
                    Uri u = clip.getItemAt(k).getUri();
                    if (u != null) uris.add(u);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (!uris.isEmpty()) cb.onUris(uris);
            return;
        }
        if (requestCode != REQ_PICK_IMAGE) return;
        ImageCallback cb = pendingImage;
        pendingImage = null;
        if (cb == null || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            Bitmap b = decodeImage(uri, 1440);
            handler.post(() -> {
                if (b != null) cb.onImage(b);
                else onToast("No se pudo abrir esa foto.", FamilyStore.TOAST_WARNING);
            });
        }, "familia-image").start();
    }

    private Bitmap decodeImage(Uri uri, int maxSide) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                android.graphics.ImageDecoder.Source src = android.graphics.ImageDecoder.createSource(getContentResolver(), uri);
                return android.graphics.ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    int longest = Math.max(w, h);
                    if (longest > maxSide) {
                        float f = maxSide / (float) longest;
                        decoder.setTargetSize(Math.max(1, Math.round(w * f)), Math.max(1, Math.round(h * f)));
                    }
                    decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(is, null, o);
            }
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                Bitmap b = BitmapFactory.decodeStream(is, null, o2);
                return b == null ? null : PhotoEncoder.rotateForExif(getContentResolver(), uri, FamilyStore.scaleToFit(b, maxSide));
            }
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    // ==========================================================================================
    // Store events

    @Override
    public void onStoreChanged() {
        updateChrome();
        if (!store.selectedElderId().equals(builtForElderId)) {
            // Another grandparent: the page on screen belongs to the previous one, so it goes now,
            // even while typing (its fields must never keep writing after the switch).
            dropTextFocus();
            rebuildContent();
            return;
        }
        boolean needed = pendingRebuild
                || store.revision() != builtForRevision
                || (builtWhileRefreshing && !store.isRefreshing())
                || System.currentTimeMillis() - builtAt >= MAX_CONTENT_AGE_MS;
        if (!needed) return;
        if (hasFocusedTextField()) {
            if (!keyboardVisible()) {
                // The keyboard was closed but the field kept focus: nobody is typing.
                dropTextFocus();
            } else {
                // Rebuilding now would take the keyboard away while the family is typing.
                pendingRebuild = true;
                return;
            }
        }
        long sinceTouch = System.currentTimeMillis() - lastInteractionAt;
        if (touching || sinceTouch < IDLE_MS) {
            // A scroll, long press or switch drag is under way: redraw once the finger is up.
            pendingRebuild = true;
            handler.removeCallbacks(idleRebuild);
            handler.postDelayed(idleRebuild, IDLE_MS);
            return;
        }
        rebuildContent();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        touching = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL;
        lastInteractionAt = System.currentTimeMillis();
        if (!touching && pendingRebuild) {
            handler.removeCallbacks(idleRebuild);
            handler.postDelayed(idleRebuild, IDLE_MS);
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Takes the focus and the keyboard away from a text field of the content. */
    private void dropTextFocus() {
        View f = getCurrentFocus();
        if (f == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
        f.clearFocus();
    }

    /**
     * Whether the family may be typing: the on-screen keyboard is up, or a hardware keyboard is
     * attached. Only known on Android 11+; before, assume they may.
     */
    private boolean keyboardVisible() {
        if (Build.VERSION.SDK_INT < 30) return true;
        if (getResources().getConfiguration().hardKeyboardHidden
                == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO) return true;
        WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
        return insets == null || insets.isVisible(WindowInsets.Type.ime());
    }

    private boolean hasFocusedTextField() {
        View f = getCurrentFocus();
        return f instanceof EditText && content != null && isDescendant(f, content);
    }

    private static boolean isDescendant(View v, View ancestor) {
        Object p = v;
        while (p instanceof View) {
            if (p == ancestor) return true;
            p = ((View) p).getParent();
        }
        return false;
    }

    // ==========================================================================================
    // Chrome

    private void buildChrome() {
        FrameLayout rootFrame = new FrameLayout(this);
        LinearLayout column = Ui.vertical(this);
        column.setBackgroundColor(Ui.CARD_BG);
        rootFrame.addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Top bar
        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 2));
        top.setMinimumHeight(Ui.dp(this, 52));
        titleView = Ui.largeTitle(this, "");
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(titleView, Ui.weight1());
        refreshSpinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        refreshSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT_TERTIARY));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        sp.rightMargin = Ui.dp(this, 8);
        top.addView(refreshSpinner, sp);
        cloudButton = Ui.row(this);
        cloudButton.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        cloudButton.setClickable(true);
        cloudButton.setFocusable(true);
        cloudButton.setOnClickListener(v -> openCloudSettings());
        top.addView(cloudButton, Ui.wrap());
        column.addView(top, Ui.matchWrap());

        // Grandparent chips
        chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipRow = Ui.row(this);
        chipRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 10));
        chipScroll.addView(chipRow);
        column.addView(chipScroll, Ui.matchWrap());
        column.addView(Ui.divider(this, 0));

        // Content + toast overlay
        contentHost = new FrameLayout(this);
        contentHost.setBackgroundColor(Ui.PAGE_BG);
        column.addView(contentHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        removeToastWindow();
        toastView = Ui.row(this);
        toastView.setVisibility(View.GONE);
        toastFrame = new FrameLayout(this);
        int pad = Ui.dp(this, TOAST_PAD_DP);
        toastFrame.setPadding(Ui.dp(this, 12), pad, Ui.dp(this, 12), pad);
        toastFrame.setClipToPadding(false);
        toastFrame.addView(toastView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // Tab bar
        column.addView(Ui.divider(this, 0));
        tabBar = Ui.row(this);
        tabBar.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        column.addView(tabBar, Ui.matchWrap());

        Ui.edgeToEdge(getWindow());
        Ui.applySystemBarInsets(column, true, true);
        setContentView(rootFrame);

        // Rebuild what was deferred while typing as soon as the text field loses focus.
        rootFrame.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
            if (pendingRebuild && !(newFocus instanceof EditText)) {
                handler.post(() -> {
                    if (pendingRebuild && !hasFocusedTextField()) rebuild();
                });
            }
        });
        // ...or as soon as the keyboard is closed (the field keeps its focus then).
        rootFrame.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (pendingRebuild && hasFocusedTextField() && !keyboardVisible()) {
                handler.post(() -> {
                    if (pendingRebuild && hasFocusedTextField() && !keyboardVisible()) onStoreChanged();
                });
            }
        });
    }

    private void updateChrome() {
        titleView.setText(TAB_TITLES[tab]);
        refreshSpinner.setVisibility(store.isRefreshing() ? View.VISIBLE : View.INVISIBLE);
        updateCloudButton();
        if (store.revision() != chipsRevision || !store.selectedElderId().equals(chipsForElderId)) {
            chipsRevision = store.revision();
            chipsForElderId = store.selectedElderId();
            updateChips();
        }
        updateTabs();
    }

    private void updateCloudButton() {
        cloudButton.removeAllViews();
        int icon, color;
        String label;
        switch (store.cloudState()) {
            case FamilyStore.CLOUD_OK:
                icon = R.drawable.ic_cloud; color = Ui.CALL_GREEN; label = "Nube conectada"; break;
            case FamilyStore.CLOUD_FAILED:
                icon = R.drawable.ic_warning; color = Ui.DANGER; label = "Fallo de la nube"; break;
            case FamilyStore.CLOUD_UNTESTED:
                icon = R.drawable.ic_cloud; color = Ui.TEXT_SECONDARY; label = "Nube sin comprobar"; break;
            default:
                icon = R.drawable.ic_cloud_off; color = Ui.ORANGE; label = "Sin nube"; break;
        }
        ImageView iv = Ui.icon(this, icon, color, 18);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        lp.rightMargin = Ui.dp(this, 6);
        cloudButton.addView(iv, lp);
        TextView labelView = Ui.text(this, label, 14, color, true);
        labelView.setSingleLine(true);
        labelView.setEllipsize(TextUtils.TruncateAt.END);
        labelView.setMaxWidth(Ui.dp(this, 150));
        cloudButton.addView(labelView);
        cloudButton.setContentDescription(label + ". Abre la conexión con los móviles");
        cloudButton.setBackground(Ui.pressable(Ui.withAlpha(color, 0.10f), Ui.dp(this, 18)));
    }

    private void updateChips() {
        chipRow.removeAllViews();
        String selected = store.selectedElderId();
        View selectedChip = null;
        for (Models.Elder e : store.elders()) {
            boolean isSel = e.id.equals(selected);
            boolean noData = store.hasLiveData() && !store.isLive(e);
            View chip = elderChip(e, isSel, noData);
            LinearLayout.LayoutParams lp = Ui.wrap();
            lp.rightMargin = Ui.dp(this, 8);
            chipRow.addView(chip, lp);
            if (isSel) selectedChip = chip;
        }
        final View target = selectedChip;
        if (target != null) {
            chipScroll.post(() -> {
                int left = target.getLeft() - Ui.dp(this, 24);
                int right = target.getRight() + Ui.dp(this, 24);
                int x = chipScroll.getScrollX(), w = chipScroll.getWidth();
                if (left < x) chipScroll.smoothScrollTo(Math.max(0, left), 0);
                else if (right > x + w) chipScroll.smoothScrollTo(right - w, 0);
            });
        }
    }

    private View elderChip(Models.Elder e, boolean selected, boolean noData) {
        LinearLayout chip = Ui.row(this);
        chip.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6));
        int tint = e.tint();
        chip.setBackground(selected
                ? Ui.roundedStroke(Ui.withAlpha(tint, 0.14f), tint, Ui.dp(this, 2), Ui.dp(this, 26))
                : Ui.rounded(Ui.FILL, Ui.dp(this, 26)));

        FrameLayout avatarBox = new FrameLayout(this);
        View avatar = Ui.avatar(this, e.name, tint, null, 38);
        avatarBox.addView(avatar, new FrameLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38)));
        View dot = new View(this);
        int dotColor = noData ? 0xFF9CA3AF : (e.morningCheckinDone() ? Ui.CALL_GREEN : Ui.ORANGE);
        android.graphics.drawable.GradientDrawable dd = Ui.oval(dotColor);
        dd.setStroke(Ui.dp(this, 2), Color.WHITE);
        dot.setBackground(dd);
        avatarBox.addView(dot, new FrameLayout.LayoutParams(Ui.dp(this, 13), Ui.dp(this, 13), Gravity.BOTTOM | Gravity.END));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        alp.rightMargin = Ui.dp(this, 10);
        chip.addView(avatarBox, alp);

        LinearLayout col = Ui.vertical(this);
        TextView name = Ui.text(this, e.name, 15, Ui.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setMaxWidth(Ui.dp(this, 140));
        col.addView(name);
        LinearLayout info = Ui.row(this);
        if (noData) {
            info.addView(Ui.text(this, "Sin datos", 12, Ui.TEXT_SECONDARY, false));
        } else {
            int bt = Ui.batteryTint(e.batteryPercent, e.isCharging);
            info.addView(Ui.icon(this, R.drawable.ic_battery, bt, 13));
            info.addView(Ui.text(this, " " + e.batteryPercent + " %", 12, Ui.TEXT_SECONDARY, false));
            if (e.inQuietMode) {
                ImageView bell = Ui.icon(this, R.drawable.ic_bell_off, Ui.QUIET, 13);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(this, 13), Ui.dp(this, 13));
                blp.leftMargin = Ui.dp(this, 6);
                info.addView(bell, blp);
            }
        }
        col.addView(info);
        chip.addView(col);

        String desc = e.name + (noData ? ", sin datos" : ", batería " + e.batteryPercent + " por ciento"
                + (e.inQuietMode ? ", en silencio" : "")) + (selected ? ", seleccionado" : "");
        chip.setContentDescription(desc);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setForeground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x1A000000), null, Ui.rounded(Color.WHITE, Ui.dp(this, 26))));
        chip.setOnClickListener(v -> store.selectElder(e.id));
        return chip;
    }

    private void updateTabs() {
        tabBar.removeAllViews();
        for (int i = 0; i < TAB_TITLES.length; i++) {
            final int index = i;
            boolean sel = i == tab;
            int color = sel ? Ui.ACCENT : 0xFF8E8E93;
            LinearLayout item = Ui.vertical(this);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            ImageView iv = Ui.icon(this, TAB_ICONS[i], color, 24);
            item.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
            TextView t = Ui.text(this, TAB_TITLES[i], TAB_LABEL_SP, color, sel);
            t.setPadding(Ui.dp(this, 1), Ui.dp(this, 2), Ui.dp(this, 1), 0);
            // maxLines, not setSingleLine: single-line mode scrolls sideways and autosize then never shrinks.
            t.setMaxLines(1);
            // At the smallest size a long label (large system font) ends in «…» instead of being cut.
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER_HORIZONTAL);
            t.setAutoSizeTextTypeUniformWithConfiguration(TAB_LABEL_MIN_SP, TAB_LABEL_SP, 1, TypedValue.COMPLEX_UNIT_SP);
            // Autosize needs a fixed box: the width of the tab, and the height of one 12 sp line.
            int lineH = (int) Math.ceil(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TAB_LABEL_SP,
                    getResources().getDisplayMetrics()) * 1.4f) + t.getPaddingTop();
            item.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, lineH));
            item.setBackground(Ui.pressable(Color.TRANSPARENT, Ui.dp(this, 12)));
            item.setClickable(true);
            item.setFocusable(true);
            item.setContentDescription(TAB_TITLES[i] + (sel ? ", seleccionado" : ""));
            item.setOnClickListener(v -> selectTab(index));
            tabBar.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    // ==========================================================================================
    // Content

    private void rebuildContent() {
        pendingRebuild = false;
        String elderId = store.selectedElderId();
        boolean sameView = elderId.equals(builtForElderId) && tab == builtForTab;
        int scrollY = 0;
        if (sameView && content != null) {
            ScrollView old = findScroll(content);
            if (old != null) scrollY = old.getScrollY();
        }
        View next;
        try {
            next = buildScreen(tab);
        } catch (RuntimeException ex) {
            next = errorScreen(ex);
        }
        if (content != null) contentHost.removeView(content);
        content = next;
        contentHost.addView(content, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        builtForElderId = elderId;
        builtForTab = tab;
        builtForRevision = store.revision();
        builtWhileRefreshing = store.isRefreshing();
        builtAt = System.currentTimeMillis();
        handler.removeCallbacks(idleRebuild);
        ScrollView moving = findScroll(content);
        if (moving != null) {
            // A fling goes on after the finger is up: count it as interaction too.
            moving.setOnScrollChangeListener((v, x, y, ox, oy) -> lastInteractionAt = System.currentTimeMillis());
        }
        if (scrollY > 0) {
            ScrollView sv = findScroll(content);
            final int y = scrollY;
            if (sv != null) {
                sv.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        sv.getViewTreeObserver().removeOnPreDrawListener(this);
                        sv.scrollTo(0, y);
                        return true;
                    }
                });
            }
        }
    }

    private View buildScreen(int which) {
        switch (which) {
            case TAB_CONTACTS: return ContactsScreen.build(this);
            case TAB_REMINDERS: return RemindersScreen.build(this);
            case TAB_AGENDA: return AgendaScreen.build(this);
            case TAB_PHONE: return PhoneScreen.build(this);
            default: return StatusScreen.build(this);
        }
    }

    private View errorScreen(RuntimeException ex) {
        LinearLayout page = Ui.page(this);
        LinearLayout card = Ui.card(this);
        card.addView(Ui.cardHeader(this, "Algo ha fallado al dibujar esta pantalla",
                "Prueba otra pestaña o vuelve a abrir la app. (" + ex.getClass().getSimpleName() + ")",
                R.drawable.ic_warning, Ui.DANGER));
        page.addView(card);
        return Ui.scroll(this, page);
    }

    private static ScrollView findScroll(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView s = findScroll(g.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }

    // ==========================================================================================
    // Toasts

    @Override
    public void onToast(String text, int kind) {
        int icon, tint;
        switch (kind) {
            case FamilyStore.TOAST_WARNING: icon = R.drawable.ic_warning; tint = Ui.DANGER; break;
            case FamilyStore.TOAST_INFO: icon = R.drawable.ic_cloud_off; tint = Ui.ORANGE; break;
            default: icon = R.drawable.ic_check; tint = Ui.CALL_GREEN; break;
        }
        toastView.removeAllViews();
        toastView.setGravity(Gravity.TOP);
        toastView.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        toastView.setBackground(Ui.roundedStroke(Color.WHITE, Ui.withAlpha(tint, 0.35f), Ui.dp(this, 1), Ui.dp(this, 16)));
        toastView.setElevation(Ui.dp(this, 8));
        ImageView iv = Ui.icon(this, icon, tint, 22);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
        lp.rightMargin = Ui.dp(this, 10);
        toastView.addView(iv, lp);
        TextView t = Ui.text(this, text, 15, Ui.TEXT, false);
        t.setLineSpacing(0, 1.1f);
        toastView.addView(t, Ui.weight1());
        toastView.setOnClickListener(v -> hideToastNow());
        toastView.setContentDescription(text);
        toastView.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideToast);
        if (!showToastWindow()) return;
        // Fully opaque from its first frame: on a busy phone the fresh window's first frame can
        // come seconds late, and a fade-in from 0 left it on screen but invisible. Only a short
        // slide is animated.
        toastView.setAlpha(1f);
        toastView.setTranslationY(-Ui.dp(this, 16));
        toastView.animate().translationY(0).setDuration(220).start();
        toastView.announceForAccessibility(text);
        startHideTimerOnFirstDraw();
    }

    /** The 4.5 s reading time counts from the first frame the toast is really drawn. */
    private void startHideTimerOnFirstDraw() {
        View shown = toastView;
        shown.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (shown.getViewTreeObserver().isAlive()) {
                    shown.getViewTreeObserver().removeOnPreDrawListener(this);
                }
                handler.removeCallbacks(hideToast);
                handler.postDelayed(hideToast, TOAST_READ_MS);
                return true;
            }
        });
        // Fallback if no frame ever comes (window refused late): never leave it up for ever.
        handler.postDelayed(hideToast, TOAST_READ_MS + TOAST_FIRST_FRAME_GRACE_MS);
    }

    private void hideToastNow() {
        handler.removeCallbacks(hideToast);
        if (toastView.getVisibility() != View.VISIBLE) return;
        View shown = toastView;
        shown.animate().alpha(0f).translationY(-Ui.dp(this, 16)).setDuration(180)
                .withEndAction(() -> {
                    shown.setVisibility(View.GONE);
                    if (shown == toastView) removeToastWindow();
                }).start();
    }

    /**
     * (Re)adds the toast window on top of this activity's windows, just under the top bar of
     * whatever is in front: the newest open sheet, or else this screen's content. It never takes
     * the focus or the keyboard, and touches outside the toast go to the window below.
     * False when the window cannot be added (the activity is going away).
     */
    private boolean showToastWindow() {
        removeToastWindow();
        if (isFinishing() || isDestroyed()) return false;
        View sheet = Ui.Sheet.topContent(this);
        int[] at = new int[2];
        (sheet != null ? sheet : contentHost).getLocationInWindow(at);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        // The toast keeps its old place: 8 dp under the top of the content (the frame adds TOAST_PAD_DP).
        lp.y = Math.max(0, at[1] + Ui.dp(this, 8) - Ui.dp(this, TOAST_PAD_DP));
        lp.windowAnimations = 0;
        lp.setTitle("Familia toast");
        if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
        try {
            getWindowManager().addView(toastFrame, lp);
            return true;
        } catch (WindowManager.BadTokenException | IllegalStateException e) {
            return false;
        }
    }

    private void removeToastWindow() {
        if (toastFrame == null || toastFrame.getParent() == null) return;
        try {
            getWindowManager().removeViewImmediate(toastFrame);
        } catch (IllegalArgumentException e) {
            // already gone with the activity's windows
        }
    }
}
