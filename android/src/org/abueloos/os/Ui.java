package org.abueloos.os;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Log;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowMetrics;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
/**
 * The shared UI kit: tokens in code (timing, sizes), type, icons, physical keys with the
 * Raku-Raku palm filter, the screen scaffold, back handling and the dev-only fit checker.
 */
public final class Ui {
    public static final int WEIGHT_MEDIUM = 500;
    public static final int WEIGHT_SEMIBOLD = 600;
    public static final int WEIGHT_BOLD = 700;
    public static final int WEIGHT_HEAVY = 800;

    // --- timing (ms) ---
    /** Shorter touches are a brushing palm: nothing happens and nothing is shown. */
    public static final long RAKU_MIN_PRESS_MS = 55L;
    /** A second tap on the same key within this time is a tremor repeat and is ignored. */
    public static final long REPEAT_GUARD_MS = 350L;
    public static final long LOCK_AFTER_REBUILD_MS = 600L;
    public static final long LOCK_AFTER_ANSWER_MS = 1500L;
    public static final long LOCK_AFTER_CALL_STATE_MS = 1000L;
    public static final long LOCK_AFTER_DISMISS_MS = 800L;
    public static final long HOME_LAUNCH_DEBOUNCE_MS = 900L;
    public static final long CONFIRM_SHEET_MS = 2000L;
    public static final long CALL_ENDED_MS = 3000L;
    public static final long CALL_NO_ANSWER_MS = 8000L;
    public static final long COUNTDOWN_STEP_MS = 1000L;
    public static final int COUNTDOWN_STEPS = 3;
    /** The numbers start when the countdown's warning has been spoken, or after this at the latest. */
    public static final long COUNTDOWN_SPEECH_MAX_MS = 10000L;
    public static final long MESSAGE_MIN_MS = 4000L;
    public static final long RADIO_STATUS_RESET_MS = 3000L;
    public static final long REMINDER_REPEAT_MS = 120000L;
    public static final int REMINDER_REPEATS = 5;
    public static final long SLIDESHOW_STEP_MS = 8000L;
    public static final long CROSSFADE_MS = 150L;

    // --- key geometry (dp) ---
    /** Key shadow. 0 = flat with the lip only; 4 = the raised variant for the elder test. */
    public static final float KEY_ELEVATION_DP = 0f;
    public static final float LIP_DP = 4f;
    public static final float LIP_PRESSED_DP = 2f;
    public static final float EDGE_DP = 2f;
    public static final float SELECTED_EDGE_DP = 5f;
    public static final float RADIUS_KEY_DP = 20f;
    public static final float RADIUS_PILL_DP = 16f;
    /** Nothing tappable on an elder screen may be smaller than this (ScreenRules gives the heights). */
    public static final int MIN_TOUCH_DP = ScreenRules.KEY_MIN;
    /** Movement allowed outside a key before the release no longer counts as a tap. */
    public static final int RELEASE_SLOP_DP = 16;

    private static final float FONT_SCALE_MAX = 1.15f;
    private static final String TAG = "AbueloUi";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Ui() {}

    // =============================================================================================
    // Sizes and screen classes
    // =============================================================================================

    public static int dp(Context c, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }

    /** dp for "regular | compact" pairs. */
    public static int dp(Context c, float regular, float compact) {
        return dp(c, isCompact(c) ? compact : regular);
    }

    /** Usable width and height in dp, inside the system bars and cutout. */
    public static int[] usableSizeDp(Context c) {
        float density = c.getResources().getDisplayMetrics().density;
        Activity a = activityOf(c);
        if (a != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Cached on the window, keyed by the configuration: keys measure often, and the
            // window metrics are a call into the window manager.
            Configuration cfg = c.getResources().getConfiguration();
            String key = cfg.screenWidthDp + "x" + cfg.screenHeightDp + "@" + cfg.densityDpi + "/" + cfg.orientation;
            View decor = a.getWindow().getDecorView();
            Object cached = decor.getTag(R.id.kit_usable_size);
            if (cached instanceof Object[] && key.equals(((Object[]) cached)[0])) {
                return ((int[]) ((Object[]) cached)[1]).clone();
            }
            int[] size = windowUsableDp(a, density);
            if (size != null) {
                decor.setTag(R.id.kit_usable_size, new Object[]{key, size});
                return size.clone();
            }
        }
        Configuration cfg = c.getResources().getConfiguration();
        return new int[]{cfg.screenWidthDp, cfg.screenHeightDp};
    }

    private static int[] windowUsableDp(Activity a, float density) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                WindowMetrics wm = a.getWindowManager().getCurrentWindowMetrics();
                Insets in = wm.getWindowInsets().getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Rect b = wm.getBounds();
                return ScreenRules.usableDp(b.width(), b.height(), in.left, in.top, in.right, in.bottom, density);
            } catch (RuntimeException e) {
                Log.w(TAG, "window metrics unavailable", e);
            }
        }
        return null;
    }

    static boolean shortItalianLabels(Context c) {
        return Language.italian() && (usableSizeDp(c)[0] < 385 || fontScale(c) > 1f || isTiny(c));
    }

    /** The sizes of a screen for the room there is now (ScreenRules decides them, in dp). */
    static ScreenRules rules(Context c) {
        int[] s = usableSizeDp(c);
        return new ScreenRules(s[0], s[1]);
    }

    /** The 360x760 class: usable height under 820 dp or width under 400 dp. */
    public static boolean isCompact(Context c) {
        return rules(c).compact;
    }

    /** A small phone, or Display size "Large" on one: width under 340 dp or height under 740 dp. */
    public static boolean isTiny(Context c) {
        return rules(c).tiny;
    }

    /** VOLVER AL INICIO and the other keys of the lower rows. */
    static int navKeyPx(Context c) {
        return dp(c, rules(c).navKey());
    }

    /** Android's font size, honoured up to 1.15x on regular screens only (never on compact ones). */
    public static float fontScale(Context c) {
        if (isCompact(c)) return 1f;
        float f = c.getResources().getConfiguration().fontScale;
        return Math.max(1f, Math.min(FONT_SCALE_MAX, f));
    }

    /** Pixels for a text size in sp; scaled only when asked (single-line key labels, body text). */
    public static float textPx(Context c, float sp, boolean scaled) {
        float density = c.getResources().getDisplayMetrics().density;
        return sp * density * (scaled ? fontScale(c) : 1f);
    }

    // =============================================================================================
    // Type
    // =============================================================================================

    /** Text roles: size regular | compact (sp), weight, autosize floor (0 = none), and whether it scales. */
    public enum Type {
        CLOCK(58, 50, WEIGHT_HEAVY, 0, false),
        GIANT(120, 120, WEIGHT_HEAVY, 96, false),
        HERO(40, 36, WEIGHT_HEAVY, 28, false),
        TITLE(30, 30, WEIGHT_HEAVY, 24, false),
        LABEL(26, 26, WEIGHT_HEAVY, 22, true),
        BODY(24, 24, WEIGHT_BOLD, 0, true),
        CAPTION(22, 22, WEIGHT_BOLD, 20, false),
        MICRO(20, 20, WEIGHT_BOLD, 0, false);

        public final float regularSp;
        public final float compactSp;
        public final int weight;
        public final float floorSp;
        public final boolean scales;

        Type(float regularSp, float compactSp, int weight, float floorSp, boolean scales) {
            this.regularSp = regularSp;
            this.compactSp = compactSp;
            this.weight = weight;
            this.floorSp = floorSp;
            this.scales = scales;
        }

        public float sp(Context c) {
            return isCompact(c) ? compactSp : regularSp;
        }
    }

    private static final SparseArray<Typeface> FONTS = new SparseArray<>();

    /** Atkinson Hyperlegible Next at 500, 700 or 800 (600 maps to 700), cached. */
    public static Typeface font(Context c, int weight) {
        int w = weight >= 750 ? 800 : (weight > 550 ? 700 : 500);
        synchronized (FONTS) {
            Typeface cached = FONTS.get(w);
            if (cached != null) return cached;
            int res = w == 800 ? R.font.atkinson_next_800 : (w == 700 ? R.font.atkinson_next_700 : R.font.atkinson_next_500);
            Typeface tf;
            try {
                tf = c.getResources().getFont(res);
            } catch (RuntimeException e) {
                Log.w(TAG, "font " + w + " unavailable, using the system bold", e);
                tf = Typeface.DEFAULT_BOLD;
            }
            if (tf == null) tf = Typeface.DEFAULT_BOLD;
            FONTS.put(w, tf);
            return tf;
        }
    }

    /** A TextView in the app font at the role's size (font scale applied only to roles that scale). */
    public static TextView text(Context c, CharSequence s, Type role, int colorRes) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTypeface(font(c, role.weight));
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx(c, role.sp(c), role.scales));
        t.setTextColor(c.getColor(colorRes));
        t.setIncludeFontPadding(false);
        t.setLetterSpacing(0f);
        return t;
    }

    /** Like text(), with uniform autosize from the role size down to its floor (floor never scaled). */
    public static TextView autoText(Context c, CharSequence s, Type role, int colorRes, int maxLines) {
        return autoText(c, s, role, colorRes, maxLines, role.floorSp);
    }

    /** autoText with an explicit floor in sp (for example the tile pill's 20 sp in tiny mode). */
    public static TextView autoText(Context c, CharSequence s, Type role, int colorRes, int maxLines, float floorSp) {
        TextView t = text(c, s, role, colorRes);
        t.setMaxLines(maxLines);
        float max = textPx(c, role.sp(c), role.scales);
        float floor = textPx(c, floorSp > 0 ? floorSp : role.sp(c), false);
        if (floor < max) {
            t.setAutoSizeTextTypeUniformWithConfiguration(Math.round(floor), Math.round(max), 1,
                    TypedValue.COMPLEX_UNIT_PX);
        }
        return t;
    }

    /** A person's name for a row of this size in dp (ScreenRules.name): whole, or with an ellipsis at its end. */
    static TextView nameText(Context c, String name, Type role, int rowWidthDp, float rowHeightDp) {
        TextView t = text(c, name, role, R.color.ink);
        ScreenRules.Name fit = nameFit(c, name, role, rowWidthDp, rowHeightDp);
        t.setText(fit.text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit.px);
        t.setMaxLines(fit.lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setContentDescription(name);
        return t;
    }

    /** On one line it would be cut, and it has a space to go on two. */
    static boolean nameNeedsTwoLines(Context c, String name, Type role, int rowWidthDp, float rowHeightDp) {
        return name.indexOf(' ') > 0 && !nameFit(c, name, role, rowWidthDp, rowHeightDp).whole;
    }

    private static ScreenRules.Name nameFit(Context c, String name, Type role, int rowWidthDp, float rowHeightDp) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(font(c, role.weight));
        return ScreenRules.name(name, dp(c, rowWidthDp), dp(c, rowHeightDp), textPx(c, role.sp(c), role.scales),
                textPx(c, ScreenRules.NAME_LEAST_SP, false), (text, px) -> {
                    paint.setTextSize(px);
                    return paint.measureText(text);
                });
    }

    /** A tinted VectorDrawable with its bounds set to sizeDp. */
    public static Drawable icon(Context c, int drawableRes, int colorRes, int sizeDp) {
        Drawable d = c.getDrawable(drawableRes);
        if (d == null) return null;
        d = d.mutate();
        d.setTint(c.getColor(colorRes));
        int px = dp(c, sizeDp);
        d.setBounds(0, 0, px, px);
        return d;
    }

    /**
     * Toggle and status state for TalkBack: stateDescription on API 30+, else appended to the
     * description. Below API 30 the description without the state is kept in a tag, so a
     * description that already holds «, » (a key's sublabel) is never cut.
     */
    public static void setState(View v, CharSequence state) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            v.setStateDescription(state);
            return;
        }
        Object stored = v.getTag(R.id.kit_state_base);
        CharSequence base = stored instanceof CharSequence ? (CharSequence) stored : v.getContentDescription();
        String text = base == null ? "" : base.toString();
        v.setTag(R.id.kit_state_base, text);
        v.setTag(R.id.kit_state, state);
        v.setContentDescription(state == null ? text : text + STATE_SEPARATOR + state);
    }

    /** Sets a view's description and keeps any state set with setState (use instead of setContentDescription). */
    public static void setDescription(View v, CharSequence description) {
        v.setContentDescription(description);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return;
        v.setTag(R.id.kit_state_base, null);
        Object state = v.getTag(R.id.kit_state);
        if (state instanceof CharSequence) setState(v, (CharSequence) state);
    }

    private static final String STATE_SEPARATOR = ", ";

    public static GradientDrawable rounded(Context c, int fillRes, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(c.getColor(fillRes));
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    // =============================================================================================
    // Physical keys
    // =============================================================================================

    /**
     * A key face over its lip. At rest the lip shows LIP_DP under the face. Pressed, the view is
     * drawn TRANSLATION_PRESSED lower (translationY, layout never moves) and only LIP_PRESSED_DP of
     * lip stays visible, so the lip's bottom edge does not move.
     */
    public static Drawable keyDrawable(Context c, int faceColor, int edgeColor, float edgeDp, int lipColor,
                                       float radiusDp, boolean pressed, boolean dashedNoLip) {
        GradientDrawable face = new GradientDrawable();
        face.setColor(faceColor);
        face.setCornerRadius(dp(c, Math.max(0f, radiusDp - 1.5f)));
        if (dashedNoLip) {
            face.setStroke(dp(c, edgeDp), edgeColor, dp(c, 10), dp(c, 6));
            LayerDrawable flat = new LayerDrawable(new Drawable[]{face});
            flat.setLayerInset(0, 0, 0, 0, dp(c, LIP_DP));
            return flat;
        }
        if (edgeDp > 0) face.setStroke(dp(c, edgeDp), edgeColor);
        GradientDrawable lip = new GradientDrawable();
        lip.setColor(lipColor);
        lip.setCornerRadius(dp(c, radiusDp));
        LayerDrawable layers = new LayerDrawable(new Drawable[]{lip, face});
        int travel = dp(c, LIP_DP - LIP_PRESSED_DP);
        layers.setLayerInset(0, 0, 0, 0, pressed ? travel : 0);
        layers.setLayerInset(1, 0, 0, 0, dp(c, LIP_DP));
        return layers;
    }

    /** How far a pressed key is drawn lower (px). */
    public static float pressedTravelPx(Context c) {
        return dp(c, LIP_DP - LIP_PRESSED_DP);
    }

    /**
     * The press machinery behind every key (see Press). rest/pressed are the two backgrounds;
     * restTranslation is the resting translationY (a selected key rests sunk). Call again to change the look.
     */
    public static void bindPress(View v, Drawable rest, Drawable pressed, float restTranslation, Runnable onPress) {
        Press.bind(v, rest, pressed, restTranslation, onPress);
    }

    /** Changes a bound key's resting look (selected, night) without touching its action. */
    public static void updatePressLook(View v, Drawable rest, Drawable pressed, float restTranslation) {
        Press.updateLook(v, rest, pressed, restTranslation, true);
    }

    /** updatePressLook; sinks=false for a key that must not travel when pressed (unavailable). */
    public static void updatePressLook(View v, Drawable rest, Drawable pressed, float restTranslation, boolean sinks) {
        Press.updateLook(v, rest, pressed, restTranslation, sinks);
    }

    /** Lowers (or raises) one key's repeat guard; keypad digits and BORRAR use a shorter one. */
    public static void setRepeatGuardMs(View v, long ms) {
        Press.setRepeatGuardMs(v, ms);
    }

    /** Digits and BORRAR: a busy phone hands over several presses together, and each one counts. */
    public static void setTyped(View v) {
        Press.setTyped(v);
    }

    /** An inert key ignores touches and TalkBack clicks with no click, vibration or pressed look. */
    public static void setInert(View v, boolean inert) {
        Press.setInert(v, inert);
    }

    /**
     * A palm-filtered tap on a plain view (no key look): the title bar's clock, a status line.
     * Same 55 ms filter, repeat guard and lock as the keys.
     */
    public static void onRakuTap(View v, Runnable onTap) {
        Press.onTap(v, onTap);
    }

    /** A short soft chime for slot swaps and title-bar takeovers. */
    public static void softChime(Context c) {
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 35);
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 120);
            MAIN.postDelayed(tone::release, 400L);
        } catch (RuntimeException e) {
            Log.w(TAG, "chime unavailable", e);
        }
    }

    /** Fades a view in over CROSSFADE_MS (slot swaps, status changes, photo changes). */
    public static void crossfadeIn(View v) {
        v.animate().cancel();
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(CROSSFADE_MS).start();
    }

    /** Builds a kit key. See Key for kinds, sizes and states. */
    public static Key key(Activity a, Key.Kind kind, Key.Size size, int iconRes, CharSequence label,
                          CharSequence sublabel, Runnable onPress) {
        return new Key(a, kind, size, iconRes, label, sublabel, onPress);
    }

    // =============================================================================================
    // Home key, screen scaffold, system bars, insets, back
    // =============================================================================================

    /** «VOLVER AL INICIO»: a white key with the house, always the last row. Reorders Home to the front. */
    public static TextView buildHomeButton(Activity activity) {
        String label = activity.getString(R.string.kit_home);
        SpannableString s = new SpannableString("￼" + label);
        s.setSpan(new IconSpan(icon(activity, R.drawable.ic_home, R.color.ink, 32), dp(activity, 10)),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView btn = new TextView(activity);
        btn.setText(s);
        btn.setTypeface(font(activity, WEIGHT_HEAVY));
        btn.setTextColor(activity.getColor(R.color.ink));
        btn.setIncludeFontPadding(false);
        btn.setGravity(Gravity.CENTER);
        btn.setMaxLines(1);
        btn.setContentDescription(label);
        float max = textPx(activity, Type.LABEL.sp(activity), true);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_PX, max);
        btn.setAutoSizeTextTypeUniformWithConfiguration(Math.round(textPx(activity, Type.LABEL.floorSp, false)),
                Math.round(max), 1, TypedValue.COMPLEX_UNIT_PX);
        int side = dp(activity, 16, 14);
        btn.setPadding(side, 0, side, dp(activity, LIP_DP));
        btn.setHeight(dp(activity, 80, 72));
        Runnable goHome = () -> goHome(activity);
        applyNeutralLook(btn, false, goHome);
        btn.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                GuardedRoot root = GuardedRoot.enclosing(v);
                boolean night = root != null ? root.isNight() : onDarkBackground(v);
                if (night) applyNeutralLook(btn, true, goHome);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {}
        });
        return btn;
    }

    /**
     * Brings Home to the front and closes this screen. On Home itself (the kiosk root, which must
     * never finish) it closes the sheet that holds the key, or else runs Home's own back handler.
     */
    static void goHome(Activity activity) {
        if (activity instanceof HomeActivity) {
            if (((HomeActivity) activity).closeSheet()) return;
            Object back = activity.getWindow().getDecorView().getTag(R.id.kit_back);
            if (back instanceof Runnable) ((Runnable) back).run();
            return;
        }
        Intent home = new Intent(activity, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        activity.startActivity(home);
        activity.finish();
    }

    /** For screens built before the kit (no GuardedRoot): is the nearest solid background dark? */
    static boolean onDarkBackground(View v) {
        android.view.ViewParent p = v.getParent();
        while (p instanceof View) {
            Drawable bg = ((View) p).getBackground();
            if (bg instanceof android.graphics.drawable.ColorDrawable) {
                int color = ((android.graphics.drawable.ColorDrawable) bg).getColor();
                return android.graphics.Color.luminance(color) < DARK_LUMINANCE;
            }
            p = p.getParent();
        }
        return false;
    }

    private static final float DARK_LUMINANCE = 0.25f;

    private static void applyNeutralLook(View v, boolean night, Runnable onPress) {
        Context c = v.getContext();
        int face = c.getColor(R.color.surface);
        int edge = c.getColor(R.color.ink);
        int lip = c.getColor(night ? R.color.lip_neutral_on_night : R.color.ink);
        bindPress(v, keyDrawable(c, face, edge, EDGE_DP, lip, RADIUS_KEY_DP, false, false),
                keyDrawable(c, face, edge, EDGE_DP, lip, RADIUS_KEY_DP, true, false), 0f, onPress);
    }

    /**
     * The scaffold of every sub-screen: GuardedRoot, safe insets, TitleBar, then the content column
     * (returned). Sets the content view, the system bar colours and locks touches for 600 ms.
     */
    public static LinearLayout screen(Activity a, int titleRes, boolean dark) {
        return screen(a, a.getString(titleRes), dark);
    }

    public static LinearLayout screen(Activity a, CharSequence title, boolean dark) {
        GuardedRoot root = new GuardedRoot(a);
        root.setNight(dark);
        int bg = a.getColor(dark ? R.color.night : R.color.page);
        root.setBackgroundColor(bg);

        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        ScreenRules size = rules(a);
        applySafeInsets(column, size.side, size.top, size.bottom);

        TitleBar bar = new TitleBar(a, title, dark);
        column.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, TitleBar.heightPx(a)));

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        clp.topMargin = dp(a, size.titleGap);
        column.addView(content, clp);

        View body=column;
        if(usableSizeDp(a)[1]<470){
            android.widget.ScrollView scroll=new android.widget.ScrollView(a);
            scroll.setFillViewport(true);column.setMinimumHeight(dp(a,540));scroll.addView(column);body=scroll;
        }
        root.addView(body, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        a.setContentView(root);
        systemBars(a, dark);
        root.lockFor(LOCK_AFTER_REBUILD_MS);
        debugCheckFits(root);
        return content;
    }

    /** The gap between rows or keys: 10 | 8 dp. */
    public static int gapPx(Context c) {
        return dp(c, rules(c).gap);
    }

    /** The gap between opposite actions: 32 | 24 on the call screen, 16 | 12 elsewhere. */
    public static int oppositeGapPx(Context c, boolean callScreen) {
        return callScreen ? dp(c, 32, 24) : dp(c, 16, 12);
    }

    /** Status and navigation bars take the screen's own background, with matching icon brightness. */
    @SuppressWarnings("deprecation")
    public static void systemBars(Activity a, boolean dark) {
        int bg = a.getColor(dark ? R.color.night : R.color.page);
        a.getWindow().setStatusBarColor(bg);
        a.getWindow().setNavigationBarColor(bg);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController bars = a.getWindow().getInsetsController();
            if (bars != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                bars.setSystemBarsAppearance(dark ? 0 : light, light);
            }
        } else {
            View decor = a.getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(dark ? flags & ~light : flags | light);
        }
    }

    public static void applySafeInsets(View root, int sideDp, int topExtraDp, int bottomExtraDp) {
        Context c = root.getContext();
        int s = dp(c, sideDp);
        int t = dp(c, topExtraDp);
        int b = dp(c, bottomExtraDp);
        root.setPadding(s, t, s, b);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(s + bars.left, t + bars.top, s + bars.right, b + bars.bottom);
                return WindowInsets.CONSUMED;
            });
        }
    }

    /**
     * One back handler per activity. Stored always; on API 33+ also registered as an
     * OnBackInvokedCallback (Android 16 at targetSdk 36 only delivers that). Activities forward
     * onBackPressed to dispatchBack, which older versions still deliver.
     */
    public static void onBack(Activity a, Runnable handler) {
        View decor = a.getWindow().getDecorView();
        decor.setTag(R.id.kit_back, handler);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Object old = decor.getTag(R.id.kit_back_callback);
            if (old instanceof android.window.OnBackInvokedCallback) {
                a.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) old);
            }
            android.window.OnBackInvokedCallback cb = () -> dispatchBack(a);
            a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            decor.setTag(R.id.kit_back_callback, cb);
        }
    }

    /**
     * Runs the back handler: first a showing sheet's (the countdown's back is NO LLAMAR), then the
     * activity's; without either, back closes the screen as usual.
     */
    public static void dispatchBack(Activity a) {
        Sheet sheet = Sheet.showing(a);
        if (sheet != null && sheet.handleBack()) return;
        Object r = a.getWindow().getDecorView().getTag(R.id.kit_back);
        if (r instanceof Runnable) {
            ((Runnable) r).run();
        } else {
            a.finish();
        }
    }

    static Activity activityOf(Context c) {
        Context cur = c;
        while (cur instanceof ContextWrapper) {
            if (cur instanceof Activity) return (Activity) cur;
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return null;
    }

    // =============================================================================================
    // Dev-only fit checker (DEV_LOCAL=1 builds): see FitCheck
    // =============================================================================================

    /** Dev builds only: logs «FIT:» problems of this window after every layout (see FitCheck). */
    public static void debugCheckFits(View root) {
        FitCheck.watch(root);
    }

    // =============================================================================================
    // Avatars and hardware keys
    // =============================================================================================

    /**
     * Renders circular contact portrait:
     * 1) Real family photo if synced,
     * 2) Warm Nano Banana illustrated portrait (Hijos / Nietos / Casa),
     * 3) High-contrast colored initials badge.
     */
    public static Drawable avatarDrawableForName(Context c, String name, String photoPath,
                                                 String initials, int colorHex, int sizeDp) {
        int px = dp(c, sizeDp);
        Bitmap src = null;

        if (photoPath != null && !photoPath.isEmpty()) {
            File f = new File(photoPath);
            if (f.exists()) {
                src = BitmapFactory.decodeFile(f.getAbsolutePath());
            }
        }

        // Fall back to our warm Nano Banana illustrated family portraits
        if (src == null && name != null) {
            String lower = name.toLowerCase();
            int resId = 0;
            if (lower.contains("hij") || (Language.italian() && lower.startsWith("figli"))) {
                resId = R.drawable.nb_avatar_hijos;
            } else if (lower.contains("niet") || (Language.italian() && lower.startsWith("nipot"))) {
                resId = R.drawable.nb_avatar_nietos;
            } else if (lower.contains("casa") || lower.contains("hogar")) {
                resId = R.drawable.nb_avatar_casa;
            }
            if (resId != 0) {
                src = BitmapFactory.decodeResource(c.getResources(), resId);
            }
        }

        Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        if (src != null) {
            Path clip = new Path();
            clip.addCircle(px / 2f, px / 2f, px / 2f, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            Bitmap scaled = Bitmap.createScaledBitmap(src, px, px, true);
            canvas.drawBitmap(scaled, 0, 0, paint);
            canvas.restore();

            // Crisp colored ring around the portrait
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(c, 2.5f));
            ring.setColor(colorHex);
            canvas.drawCircle(px / 2f, px / 2f, px / 2f - dp(c, 1.5f), ring);
        } else {
            paint.setColor(colorHex);
            canvas.drawCircle(px / 2f, px / 2f, px / 2f, paint);
            paint.setColor(c.getColor(R.color.on_action));
            paint.setTypeface(font(c, WEIGHT_HEAVY));
            paint.setTextSize(px * 0.40f);
            paint.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float y = px / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(initials == null ? "?" : initials, px / 2f, y, paint);
        }

        return new BitmapDrawable(c.getResources(), out);
    }

    /**
     * Handles the physical side volume buttons without Android's floating volume slider or
     * mute-bell popup: VOLUME_UP raises what is sounding now (the call, the ringing, the radio),
     * VOLUME_DOWN and MUTE do nothing, so she can never go below the family's minimum
     * (docs/REMOTE_ORDERS.md, set_volume). In quiet mode (vibrate) nothing is raised, since
     * raising the ring would bring the sound back in church or at the doctor.
     */
    public static boolean blockVolumeKeys(Context c, android.view.KeyEvent event) {
        if (event == null) return false;
        int code = event.getKeyCode();
        if (code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                || code == android.view.KeyEvent.KEYCODE_VOLUME_MUTE
                || code == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                AbueloCoreService.enforceSafeState(c, "hardware_vol_key");
                if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP) raiseSoundingVolume(c);
            }
            return true;
        }
        return false;
    }

    /** One step up on the stream Android picks for the side keys now; no on-screen slider. */
    private static void raiseSoundingVolume(Context c) {
        if (AbueloStore.isTemporaryQuietActive(c)) return;
        AudioManager audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null || audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return;
        try {
            audio.adjustSuggestedStreamVolume(AudioManager.ADJUST_RAISE, AudioManager.USE_DEFAULT_STREAM_TYPE, 0);
        } catch (RuntimeException e) {
            Log.w(TAG, "volume up refused: " + e.getClass().getSimpleName());
        }
    }
}
