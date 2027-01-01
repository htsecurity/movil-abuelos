package org.abueloos.os;

import android.app.Activity;
import android.content.Context;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The kit key (built by Ui.key). One meaning per colour: GO green, STOP red, OPEN blue,
 * NEUTRAL white, ATTENTION amber, ENERGY orange. Heights include the 6 dp lip.
 * The label is sized by measuring (largest size from the role size down to its floor that fits
 * with 5 % slack); if even the floor does not fit, the icon is dropped, then the label goes on two lines
 * where it may (allowTwoLines), then the fallback label is used, then the two fallback lines.
 * States: pressed (only after 55 ms), selected (sunk, 5 dp green edge, stateDescription),
 * unavailable (dashed, no lip, speaks why), hidden (INVISIBLE, never GONE).
 */
public final class Key extends LinearLayout {
    public enum Kind { GO, OPEN, STOP, NEUTRAL, ATTENTION, ENERGY }

    /** Total heights (lip included) regular | compact, and the label sizes. */
    public enum Size {
        PRIMARY(104, 96, 30, 24, false, false),
        PRIMARY_2LINE(112, 104, 30, 24, true, false),
        SECONDARY(80, 72, 26, 22, false, false),
        SECONDARY_2LINE(96, 88, 26, 22, true, false),
        HALF(80, 72, 26, 22, false, false),
        HALF_2LINE(96, 88, 26, 22, true, false),
        SLOT_A(152, 124, 26, 22, false, true),
        SLOT_B(96, 88, 26, 22, false, false),
        /** The in-card pager keys (Preguntar answer card, SMS card). */
        CARD(64, 64, 24, 22, false, false);

        public final int regularDp;
        public final int compactDp;
        public final float labelSp;
        public final float floorSp;
        public final boolean twoLine;
        public final boolean iconAbove;

        Size(int regularDp, int compactDp, float labelSp, float floorSp, boolean twoLine, boolean iconAbove) {
            this.regularDp = regularDp;
            this.compactDp = compactDp;
            this.labelSp = labelSp;
            this.floorSp = floorSp;
            this.twoLine = twoLine;
            this.iconAbove = iconAbove;
        }

        public int heightPx(Context c) {
            return Ui.dp(c, regularDp, compactDp);
        }

        boolean isHalf() {
            return this == HALF || this == HALF_2LINE || this == CARD;
        }
    }

    private static final float SLACK = 0.95f;
    private static final float SUBLABEL_SP = 22f;
    private static final float SUBLABEL_FLOOR_SP = 20f;
    private static final int ICON_DP = 32;
    private static final int ICON_GAP_DP = 10;
    private static final int TWO_LINES_PAD_DP = 4;
    private static final float TWO_LINES_FLOOR_SP = 16f;

    private final Kind kind;
    private final Size size;
    private final ImageView icon;
    private final LinearLayout texts;
    private final TextView label;
    private final TextView sublabel;
    private int iconRes;
    private CharSequence labelText;
    private CharSequence fallbackLabel;
    private CharSequence sublabelText = "";
    private CharSequence[] fallbackLines;
    /** Over 0: both lines shrink down to this, in width and in height, before anything is cut. */
    private float linesFloorSp;
    private boolean twoLinesAllowed;
    private CharSequence unavailableWhy;
    private Runnable onPress;
    private Boolean nightOverride;
    private boolean iconAtEnd;
    private float labelMaxSp;
    private float labelFloorSp;

    Key(Activity a, Kind kind, Size size, int iconRes, CharSequence label, CharSequence sublabel, Runnable onPress) {
        super(a);
        this.kind = kind;
        this.size = size;
        this.iconRes = iconRes;
        this.onPress = onPress;
        this.labelText = label == null ? "" : label;
        this.labelMaxSp = size.labelSp;
        this.labelFloorSp = size.floorSp;
        setOrientation(size.iconAbove ? VERTICAL : HORIZONTAL);
        setGravity(Gravity.CENTER);
        setMinimumHeight(size.heightPx(a));

        icon = new ImageView(a);
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);

        texts = new LinearLayout(a);
        texts.setOrientation(VERTICAL);
        texts.setGravity(Gravity.CENTER);
        this.label = makeText(a, Ui.WEIGHT_HEAVY);
        this.sublabel = makeText(a, Ui.WEIGHT_BOLD);
        this.label.setText(labelText);
        texts.addView(this.label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        texts.addView(this.sublabel, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        setSublabel(sublabel);
        arrangeChildren();

        int side = sidePx(a, size);
        int vert = size.twoLine ? Ui.dp(a, 8, 6) : Ui.dp(a, 12, 10);
        if (size == Size.CARD || size.iconAbove) vert = Ui.dp(a, 4);
        setPadding(side, vert, side, vert + Ui.dp(a, Ui.LIP_DP));
        refreshIcon();
        refreshDescription();
        Ui.bindPress(this, drawable(false), drawable(true), 0f, this::fire);
    }

    private static int sidePx(Context c, Size size) {
        return Ui.dp(c, size.isHalf() ? 10 : 16, size.isHalf() ? 10 : 14);
    }

    /** The widest line a key this wide takes without its icon, as fitLabels counts it. */
    static float textWidthPx(Context c, Size size, int widthPx) {
        return (widthPx - 2 * sidePx(c, size)) * SLACK;
    }

    private TextView makeText(Context c, int weight) {
        TextView t = new TextView(c);
        t.setTypeface(Ui.font(c, weight));
        t.setIncludeFontPadding(false);
        t.setMaxLines(1);
        t.setGravity(Gravity.CENTER);
        t.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    private void arrangeChildren() {
        removeAllViews();
        int px = Ui.dp(getContext(), ICON_DP);
        LayoutParams ilp = new LayoutParams(px, px);
        if (size.iconAbove) {
            ilp.bottomMargin = Ui.dp(getContext(), 6);
            addView(icon, ilp);
            addView(texts, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            return;
        }
        int gap = Ui.dp(getContext(), ICON_GAP_DP);
        if (iconAtEnd) {
            ilp.setMarginStart(gap);
            addView(texts, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            addView(icon, ilp);
        } else {
            ilp.setMarginEnd(gap);
            addView(icon, ilp);
            addView(texts, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }
    }

    // --- public API -----------------------------------------------------------------------------

    public Kind kind() {
        return kind;
    }

    public Size size() {
        return size;
    }

    public void setLabel(CharSequence text) {
        labelText = text == null ? "" : text;
        label.setText(labelText);
        refreshDescription();
        requestLayout();
    }

    public CharSequence getLabel() {
        return labelText;
    }

    /**
     * A label that does not fit on one line takes two («LLAMAR A MARÍA / DEL CARMEN») before any
     * fallback: what the key does is never left out.
     */
    void allowTwoLines() {
        twoLinesAllowed = true;
        int vert = Ui.dp(getContext(), TWO_LINES_PAD_DP);
        setPadding(getPaddingLeft(), vert, getPaddingRight(), vert + Ui.dp(getContext(), Ui.LIP_DP));
        requestLayout();
    }

    /** Moves the label up on a key lower than its line of text. */
    void liftLabel(int px) {
        label.setTranslationY(-px);
    }

    /** Used instead of the label when the label does not fit at its floor («ABRIR WHATSAPP» → «ABRIR»). */
    public void setFallbackLabel(CharSequence verbAlone) {
        fallbackLabel = verbAlone;
        requestLayout();
    }

    /** Used when not even the fallback label fits: two lines instead of the label and the sublabel. */
    public void setFallbackLines(CharSequence first, CharSequence second) {
        fallbackLines = new CharSequence[]{first, second};
        requestLayout();
    }

    /** For keys she tells apart only by their words: both lines may be this small (sp) rather than cut. */
    public void setLinesFloor(float sp) {
        linesFloorSp = sp;
        requestLayout();
    }

    public void setSublabel(CharSequence text) {
        sublabelText = text == null ? "" : text;
        showSublabel(sublabelText);
        refreshDescription();
        requestLayout();
    }

    private void showSublabel(CharSequence text) {
        if (!text.toString().contentEquals(sublabel.getText())) sublabel.setText(text);
        int visible = text.length() > 0 ? VISIBLE : GONE;
        if (sublabel.getVisibility() != visible) sublabel.setVisibility(visible);
    }

    public void setIcon(int drawableRes) {
        iconRes = drawableRes;
        refreshIcon();
        requestLayout();
    }

    /** Puts the icon after the label (VER MÁS arrow). */
    public void setIconAtEnd(boolean atEnd) {
        if (iconAtEnd == atEnd) return;
        iconAtEnd = atEnd;
        arrangeChildren();
    }

    /** Overrides the label's maximum size and floor (sp). */
    public void setLabelSize(float maxSp, float floorSp) {
        labelMaxSp = maxSp;
        labelFloorSp = floorSp;
        requestLayout();
    }

    public void setOnPress(Runnable r) {
        onPress = r;
    }

    /** A shorter repeat guard for keys pressed many times in a row (keypad digits, BORRAR). */
    public void setRepeatGuardMs(long ms) {
        Ui.setRepeatGuardMs(this, ms);
    }

    /** A key typed in a row (keypad digits, BORRAR): none is lost while the phone is stuck. */
    public void setTyped() {
        Ui.setTyped(this);
    }

    /** Selected toggle: stays sunk with a 5 dp green edge; the label never changes. */
    @Override
    public void setSelected(boolean selected) {
        boolean changed = selected != isSelected();
        super.setSelected(selected);
        if (label == null) return; // called by the View constructor
        if (changed) refreshLook();
        Ui.setState(this, getContext().getString(selected ? R.string.kit_state_on : R.string.kit_state_off));
    }

    /** Disabled: dashed edge, no lip. A tap still clicks, vibrates and speaks why. */
    public void setUnavailable(CharSequence whySpoken) {
        unavailableWhy = whySpoken == null ? "" : whySpoken;
        refreshLook();
    }

    public void setAvailable() {
        unavailableWhy = null;
        refreshLook();
    }

    public boolean isUnavailable() {
        return unavailableWhy != null;
    }

    /** Forces the on-night or light look; by default it follows the enclosing GuardedRoot. */
    public void setOnNight(boolean night) {
        nightOverride = night;
        refreshLook();
    }

    // --- internals ------------------------------------------------------------------------------

    private void fire() {
        if (unavailableWhy != null) {
            if (unavailableWhy.length() > 0) VoiceSpeaker.speak(getContext(), unavailableWhy.toString());
            return;
        }
        if (onPress != null) onPress.run();
    }

    private boolean night() {
        if (nightOverride != null) return nightOverride;
        GuardedRoot root = GuardedRoot.enclosing(this);
        return root != null && root.isNight();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshLook();
    }

    private void refreshLook() {
        boolean available = unavailableWhy == null;
        Ui.updatePressLook(this, drawable(isSelected()), drawable(true),
                isSelected() && available ? Ui.pressedTravelPx(getContext()) : 0f, available);
        int text = getContext().getColor(textColorRes());
        label.setTextColor(text);
        sublabel.setTextColor(text);
        refreshIcon();
    }

    private void refreshIcon() {
        if (iconRes == 0) {
            icon.setImageDrawable(null);
            icon.setVisibility(GONE);
            return;
        }
        icon.setImageDrawable(Ui.icon(getContext(), iconRes, textColorRes(), ICON_DP));
        icon.setVisibility(VISIBLE);
    }

    private void refreshDescription() {
        String d = labelText.toString() + (sublabelText != null && sublabelText.length() > 0 ? ", " + sublabelText : "");
        Ui.setDescription(this, d);
    }

    private int textColorRes() {
        if (unavailableWhy != null) return R.color.disabled_text;
        switch (kind) {
            case NEUTRAL: return R.color.ink;
            case ATTENTION: return R.color.attention_ink;
            case ENERGY: return R.color.ink;
            default: return R.color.on_action;
        }
    }

    private Drawable drawable(boolean pressed) {
        Context c = getContext();
        if (unavailableWhy != null) {
            return Ui.keyDrawable(c, c.getColor(R.color.disabled_face), c.getColor(R.color.disabled_edge),
                    Ui.EDGE_DP, 0, Ui.RADIUS_KEY_DP, false, true);
        }
        boolean night = isAttachedToWindow() && night();
        int face;
        int edge;
        int lip;
        switch (kind) {
            case GO:
                face = R.color.action_go;
                lip = R.color.action_go_lip;
                edge = night ? R.color.ring_go_on_night : R.color.action_go_lip;
                break;
            case OPEN:
                face = R.color.action_open;
                lip = R.color.action_open_lip;
                edge = night ? R.color.ring_on_night : R.color.action_open_lip;
                break;
            case STOP:
                face = R.color.action_stop;
                lip = R.color.action_stop_lip;
                edge = night ? R.color.ring_stop_on_night : R.color.action_stop_lip;
                break;
            case ATTENTION:
                face = R.color.attention_bg;
                lip = R.color.attention_edge;
                edge = R.color.attention_edge;
                break;
            case ENERGY:
                face = R.color.energy_bg;
                lip = R.color.energy_edge;
                edge = R.color.energy_edge;
                break;
            default:
                face = R.color.surface;
                edge = R.color.ink;
                lip = night ? R.color.lip_neutral_on_night : R.color.ink;
                break;
        }
        boolean selected = isSelected();
        return Ui.keyDrawable(c, c.getColor(face), c.getColor(selected ? R.color.selected_edge : edge),
                selected ? Ui.SELECTED_EDGE_DP : Ui.EDGE_DP, c.getColor(lip), Ui.RADIUS_KEY_DP, pressed, false);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        if (hMode != MeasureSpec.EXACTLY) {
            heightMeasureSpec = MeasureSpec.makeMeasureSpec(size.heightPx(getContext()), MeasureSpec.EXACTLY);
        }
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            fitLabels(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec));
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Picks the label size, drops the icon, or falls back to two lines of its own, the verb alone and the fallback lines, in that order. */
    private void fitLabels(int widthPx, int heightPx) {
        Context c = getContext();
        int inner = widthPx - getPaddingLeft() - getPaddingRight();
        boolean scaled = !size.twoLine;
        float shrink = linesFloorSp > 0 ? twoLinesShare(heightPx) : 1f;
        float maxPx = Ui.textPx(c, labelMaxSp, scaled) * (sublabelText.length() > 0 ? shrink : 1f);
        float floorPx = Math.min(maxPx, Ui.textPx(c, labelFloorSp, false));
        boolean wantIcon = iconRes != 0;
        int iconSpace = (wantIcon && !size.iconAbove)
                ? Ui.dp(c, ICON_DP) + Ui.dp(c, ICON_GAP_DP) : 0;

        CharSequence text = labelText;
        CharSequence under = sublabelText;
        float chosen = largestFitting(text, maxPx, floorPx, inner - iconSpace);
        if (chosen < 0 && iconSpace > 0) {
            iconSpace = 0;
            chosen = largestFitting(text, maxPx, floorPx, inner);
        }
        boolean twoLines = chosen < 0 && twoLinesAllowed;
        if (twoLines) {
            text = ScreenRules.inTwoLines(text.toString(), label.getPaint()::measureText);
            int room = heightPx - getPaddingTop() - getPaddingBottom();
            // The handset beside it only while the letters stay as large as on one line.
            iconSpace = wantIcon && !size.iconAbove ? Ui.dp(c, ICON_DP) + Ui.dp(c, ICON_GAP_DP) : 0;
            chosen = largestTwoLines(text.toString(), maxPx, floorPx, inner - iconSpace, room);
            if (chosen < 0) {
                iconSpace = 0;
                chosen = largestTwoLines(text.toString(), maxPx, Ui.textPx(c, TWO_LINES_FLOOR_SP, false), inner, room);
                if (chosen < 0) chosen = Ui.textPx(c, TWO_LINES_FLOOR_SP, false);
            }
        }
        if (label.getMaxLines() != (twoLines ? 2 : 1)) {
            label.setMaxLines(twoLines ? 2 : 1);
            label.setEllipsize(twoLines ? android.text.TextUtils.TruncateAt.END : null);
        }
        if (chosen < 0 && fallbackLabel != null) {
            text = fallbackLabel;
            chosen = largestFitting(text, maxPx, floorPx, inner - iconSpace);
            if (chosen < 0 && iconSpace > 0) {
                iconSpace = 0;
                chosen = largestFitting(text, maxPx, floorPx, inner);
            }
        }
        if (chosen < 0 && fallbackLines != null) {
            text = fallbackLines[0];
            under = fallbackLines[1];
            iconSpace = 0;
            maxPx = Ui.textPx(c, labelMaxSp, scaled) * (under.length() > 0 ? shrink : 1f);
            floorPx = Math.min(maxPx, Ui.textPx(c, linesFloorSp > 0 ? linesFloorSp : labelFloorSp, false));
            chosen = largestFitting(text, maxPx, floorPx, inner);
        }
        if (chosen < 0) chosen = floorPx; // still too long: the fit checker reports it
        boolean showIcon = wantIcon && (size.iconAbove || iconSpace > 0);
        icon.setVisibility(showIcon ? VISIBLE : GONE);
        if (!text.toString().contentEquals(label.getText())) label.setText(text);
        if (label.getTextSize() != chosen) label.setTextSize(TypedValue.COMPLEX_UNIT_PX, chosen);
        setMaxWidthIfChanged(label, Math.max(0, inner - iconSpace));

        showSublabel(under);
        if (sublabel.getVisibility() == VISIBLE) {
            float subMax = Ui.textPx(c, SUBLABEL_SP, false) * shrink;
            float subFloor = Math.min(subMax, Ui.textPx(c, linesFloorSp > 0 ? linesFloorSp : SUBLABEL_FLOOR_SP, false));
            float sub = largestFitting(sublabel.getText(), subMax, subFloor, inner - iconSpace);
            float subPx = sub < 0 ? subFloor : sub;
            if (sublabel.getTextSize() != subPx) sublabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, subPx);
            setMaxWidthIfChanged(sublabel, Math.max(0, inner - iconSpace));
        }
    }

    /** How much both lines must shrink (1 = nothing) to fit one over the other in this height. */
    private float twoLinesShare(int heightPx) {
        Paint.FontMetrics m = label.getPaint().getFontMetrics();
        float perPx = (m.descent - m.ascent) / label.getTextSize();
        float needed = Ui.textPx(getContext(), labelMaxSp + SUBLABEL_SP, false) * perPx;
        return Math.min(1f, (heightPx - getPaddingTop() - getPaddingBottom()) / needed);
    }

    private static void setMaxWidthIfChanged(TextView t, int px) {
        if (t.getMaxWidth() != px) t.setMaxWidth(px);
    }

    /** largestFitting for the two lines of ScreenRules.inTwoLines, that must also fit the height. */
    private float largestTwoLines(String text, float maxPx, float floorPx, int avail, int room) {
        float px = maxPx;
        for (String line : text.split("\n")) px = Math.min(px, largestFitting(line, px, floorPx, avail));
        Paint p = new Paint(label.getPaint());
        while (px >= floorPx - 0.01f) {
            p.setTextSize(px);
            if (2 * p.getFontMetricsInt(null) <= room) return px;
            px -= 1f;
        }
        return -1f;
    }

    /** Largest size in [floor, max] (1 px steps) whose width fits avail with 5 % slack, or -1. */
    private float largestFitting(CharSequence text, float maxPx, float floorPx, int avail) {
        if (avail <= 0) return -1f;
        Paint p = new Paint(label.getPaint());
        String s = text.toString();
        for (float px = maxPx; px >= floorPx - 0.01f; px -= 1f) {
            p.setTextSize(px);
            if (p.measureText(s) <= avail * SLACK) return px;
        }
        return -1f;
    }

    /** Hides the key without moving the layout (never GONE). */
    public void hide() {
        setVisibility(View.INVISIBLE);
    }
}
