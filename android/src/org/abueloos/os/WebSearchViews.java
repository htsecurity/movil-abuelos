package org.abueloos.os;

import android.app.Activity;
import android.content.Context;
import android.graphics.Paint;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.function.Consumer;

/** The browser's search card and typing field (InternetActivity), and its keyboard inset. */
final class WebSearchViews {
    private static final int ICON_DP = 96;
    private static final int FIELD_TEXT_SP = 30;
    private static final int MESSAGE_LINES = 3;
    /** Android 9 and 10: the visible window shrinking by more than this share is her keyboard. */
    private static final float KEYBOARD_SHARE = 0.15f;
    /** The title bar's clock, battery and edges: the title gets the rest of the width. */
    private static final int TITLE_RESERVED_DP = 200;
    private static final float TITLE_SLACK = 0.95f;

    /** The card and the line that shows what she says while listening. */
    static final class Card {
        final View view;
        final TextView message;

        Card(View view, TextView message) {
            this.view = view;
            this.message = message;
        }
    }

    private WebSearchViews() {}

    /** «¿QUÉ QUIERES / BUSCAR?» with «Toca el botón verde / y dime qué buscas. / O toca ESCRIBIR.» */
    static Card searchCard(Activity a) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        ScreenRules.Search size = Ui.rules(a).search();
        int pad = Ui.dp(a, size.pad);
        col.setPadding(pad, pad, pad, pad);
        col.addView(new Space(a), new LinearLayout.LayoutParams(1, 0, 1f));
        if (size.icon > 0) {
            int iconPx = Ui.dp(a, size.icon);
            ImageView img = new ImageView(a);
            img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            img.setImageDrawable(Ui.icon(a, R.drawable.ic_search, R.color.ink, ICON_DP));
            col.addView(img, new LinearLayout.LayoutParams(iconPx, iconPx));
        }
        col.addView(centred(a, a.getString(R.string.web_ask_1), Ui.Type.TITLE, 1),
                WebCard.wrap(size.icon > 0 ? Ui.dp(a, 12) : 0));
        col.addView(centred(a, a.getString(R.string.web_ask_2), Ui.Type.TITLE, 1), WebCard.wrap(0));
        String hint = a.getString(R.string.web_ask_s1) + "\n" + a.getString(R.string.web_ask_s2) + "\n"
                + a.getString(R.string.web_ask_s3);
        TextView message = centred(a, hint, Ui.Type.BODY, MESSAGE_LINES);
        col.addView(message, WebCard.wrap(Ui.dp(a, size.icon > 0 ? 12 : 6)));
        col.addView(new Space(a), new LinearLayout.LayoutParams(1, 0, 1f));
        String spoken = WebCard.sentence(a.getString(R.string.web_ask_1) + " " + a.getString(R.string.web_ask_2))
                + " " + hint.replace('\n', ' ');
        col.setContentDescription(spoken);
        Ui.onRakuTap(col, () -> VoiceSpeaker.speak(a, spoken));
        return new Card(col, message);
    }

    private static TextView centred(Activity a, String s, Ui.Type role, int maxLines) {
        TextView t = maxLines == 1 ? Ui.autoText(a, s, role, R.color.ink, 1) : Ui.text(a, s, role, R.color.ink);
        if (maxLines > 1) t.setMaxLines(maxLines);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /**
     * The typing field, 30 sp in a white box with the ink edge. Its id says «search» (so it is
     * never taken for a message box); saved data is never offered in it; Enter submits.
     */
    static EditText field(Activity a, Runnable onSubmit) {
        EditText f = new EditText(a);
        f.setId(R.id.web_search_field);
        f.setSingleLine(true);
        f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        f.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        f.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        f.setTypeface(Ui.font(a, Ui.WEIGHT_BOLD));
        f.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(a, FIELD_TEXT_SP, false));
        f.setTextColor(a.getColor(R.color.ink));
        f.setHintTextColor(a.getColor(R.color.ink_soft));
        f.setHint(R.string.web_field_hint);
        f.setIncludeFontPadding(false);
        f.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        int side = Ui.dp(a, 16, 14);
        f.setPadding(side, 0, side, 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(a.getColor(R.color.surface));
        bg.setStroke(Ui.dp(a, Ui.EDGE_DP), a.getColor(R.color.ink));
        bg.setCornerRadius(Ui.dp(a, Ui.RADIUS_KEY_DP));
        f.setBackground(bg);
        f.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                onSubmit.run();
                return true;
            }
            return false;
        });
        return f;
    }

    /**
     * Keeps the keys above her keyboard and tells the screen when the keyboard opens or closes.
     * From Android 15 the window is drawn edge to edge and is no longer resized for the keyboard,
     * so its height joins the bottom inset here; older versions resize the window (adjustResize)
     * and report no keyboard inset. Same insets as Ui.applySafeInsets otherwise.
     */
    static void followKeyboard(View column, Consumer<Boolean> onKeyboard) {
        boolean[] shown = {false};
        Consumer<Boolean> changed = up -> {
            if (up == shown[0]) return;
            shown[0] = up;
            onKeyboard.accept(up);
        };
        // Every keyboard change relayouts this column (resized window or new padding). The window's
        // own insets say whether the keyboard shows; dispatched insets may arrive consumed.
        column.getViewTreeObserver().addOnGlobalLayoutListener(() -> changed.accept(keyboardShown(column)));
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        ScreenRules size = Ui.rules(column.getContext());
        int s = Ui.dp(column.getContext(), size.side);
        int t = Ui.dp(column.getContext(), size.top);
        int b = Ui.dp(column.getContext(), size.bottom);
        column.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsets.Type.ime());
            v.setPadding(s + bars.left, t + bars.top, s + bars.right, b + Math.max(bars.bottom, ime.bottom));
            return WindowInsets.CONSUMED;
        });
    }

    private static boolean keyboardShown(View v) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsets w = v.getRootWindowInsets();
            return w != null && w.isVisible(WindowInsets.Type.ime());
        }
        // Android 9 and 10: the window shrinks for the keyboard; a large drop is the keyboard.
        Rect r = new Rect();
        v.getWindowVisibleDisplayFrame(r);
        int full = v.getRootView().getHeight();
        return full > 0 && full - r.bottom > full * KEYBOARD_SHARE;
    }

    /** A curated site's name when it fits the title slot at 24 sp with 5 % spare; else INTERNET. */
    static String titleFor(Activity a, String url) {
        String fallback = a.getString(R.string.web_default_title);
        String name = url == null ? null : WebRules.siteTitle(WebRules.host(url));
        if (name == null) return fallback;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Ui.font(a, Ui.Type.TITLE.weight));
        paint.setTextSize(Ui.textPx(a, Ui.Type.TITLE.floorSp, false));
        float slotPx = Ui.dp(a, Ui.usableSizeDp(a)[0] - TITLE_RESERVED_DP) * TITLE_SLACK;
        return paint.measureText(name) <= slotPx ? name : fallback;
    }

    // ---- Layout of the browser's key column ----

    static LinearLayout.LayoutParams keyParams(Context c, Key.Size size, int topMargin) {
        ScreenRules.Search rows = Ui.rules(c).search();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(c, size == Key.Size.PRIMARY ? rows.talk : rows.key));
        lp.topMargin = topMargin;
        return lp;
    }

    /** BUSCAR ESTO and VOLVER, whole over her keyboard. */
    static void addTypingKeys(LinearLayout keys, Key search, Key leave) {
        Context c = keys.getContext();
        ScreenRules.Search size = Ui.rules(c).search();
        int height = Ui.dp(c, size.typing);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height);
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height);
        if (!size.typingPair) {
            second.topMargin = Ui.gapPx(c);
            keys.addView(search, first);
            keys.addView(leave, second);
            return;
        }
        LinearLayout row = new LinearLayout(c);
        search.setLabelSize(26f, 16f);
        leave.setLabelSize(26f, 16f);
        first.width = 0;
        first.weight = 1.4f;
        second.width = 0;
        second.weight = 1f;
        second.setMarginStart(Ui.gapPx(c));
        row.addView(search, first);
        row.addView(leave, second);
        keys.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height));
    }

    /** The key column under the page or card: as tall as its keys. */
    static LinearLayout.LayoutParams keysBelowBox(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.gapPx(c);
        return lp;
    }

    /** The key column taking the room the page had (typing: the keys sit right above the keyboard). */
    static LinearLayout.LayoutParams weighted(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = Ui.gapPx(c);
        return lp;
    }

    static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
    }
}
