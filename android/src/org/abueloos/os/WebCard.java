package org.abueloos.os;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.Locale;

/**
 * A card that takes the place of the page in the browser (spec §6.20 error-sheet layout, inline):
 * an icon, two title lines at 30/800 and up to three sentence lines at 24/700, each written to fit
 * the 308 dp card with 5 % to spare, and optionally a green PROBAR OTRA VEZ. Tapping the card
 * reads it again.
 */
final class WebCard {
    /** What a card says: two title lines and one to three sentence lines (string ids). */
    static final class Text {
        final int icon;
        final int title1;
        final int title2;
        final int[] lines;

        Text(int icon, int title1, int title2, int... lines) {
            this.icon = icon;
            this.title1 = title1;
            this.title2 = title2;
            this.lines = lines;
        }
    }

    private static final int ICON_DP = 96;
    private static final int ICON_COMPACT_DP = 72;
    private static final Locale ES = new Locale("es", "ES");

    private WebCard() {}

    /** The card for a refused address (not the call cards: InternetActivity picks those by the call). */
    static Text refused(WebRules.Verdict v) {
        switch (v) {
            case LOOKALIKE_BANK:
                return new Text(R.drawable.ic_shield, R.string.web_fake_bank_1, R.string.web_fake_bank_2,
                        R.string.web_fake_bank_s1, R.string.web_fake_bank_s2);
            case LOOKALIKE_OTHER:
                return new Text(R.drawable.ic_warning, R.string.web_fake_1, R.string.web_fake_2,
                        R.string.web_fake_s1, R.string.web_fake_s2);
            case DOWNLOAD:
                return new Text(R.drawable.ic_error, R.string.web_download_1, R.string.web_download_2,
                        R.string.web_download_s1, R.string.web_download_s2);
            case AD:
                return new Text(R.drawable.ic_error, R.string.web_ad_1, R.string.web_ad_2, R.string.web_no_open);
            case OTHER_APP:
            case WHATSAPP:
                return new Text(R.drawable.ic_error, R.string.web_bad_link_1, R.string.web_bad_link_2,
                        R.string.web_app_s1, R.string.web_app_s2);
            case NOT_SECURE:
            default:
                return new Text(R.drawable.ic_lock, R.string.web_unsafe_1, R.string.web_unsafe_2,
                        R.string.web_unsafe_s1, R.string.web_unsafe_s2);
        }
    }

    /**
     * «ESTÁS EN / UNA LLAMADA» during a call, «ACABAS DE / COLGAR» in the 2 minutes after it: the
     * same sentences, never «cuelga primero».
     */
    static Text call(boolean now) {
        return new Text(R.drawable.ic_shield, now ? R.string.web_call_1 : R.string.web_after_call_1,
                now ? R.string.web_call_2 : R.string.web_after_call_2,
                R.string.web_call_s1, R.string.web_call_s2, R.string.web_call_s3);
    }

    /** A warning card (danger_soft colours); retry null: no key. */
    static LinearLayout build(Activity a, Text text, Runnable retry) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setBackgroundColor(a.getColor(R.color.danger_soft_bg));
        int pad = Ui.dp(a, 16, 12);
        col.setPadding(pad, pad, pad, pad);
        col.addView(new Space(a), new LinearLayout.LayoutParams(1, 0, 1f));
        int iconPx = Ui.dp(a, ICON_DP, ICON_COMPACT_DP);
        ImageView img = new ImageView(a);
        img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        img.setImageDrawable(Ui.icon(a, text.icon, R.color.danger_soft_ink, ICON_DP));
        col.addView(img, new LinearLayout.LayoutParams(iconPx, iconPx));
        StringBuilder spoken = new StringBuilder(sentence(a.getString(text.title1) + " " + a.getString(text.title2)));
        col.addView(line(a, a.getString(text.title1), Ui.Type.TITLE), wrap(Ui.dp(a, 12)));
        col.addView(line(a, a.getString(text.title2), Ui.Type.TITLE), wrap(0));
        for (int i = 0; i < text.lines.length; i++) {
            String s = a.getString(text.lines[i]);
            spoken.append(' ').append(s);
            col.addView(line(a, s, Ui.Type.BODY), wrap(i == 0 ? Ui.dp(a, 12) : 0));
        }
        col.addView(new Space(a), new LinearLayout.LayoutParams(1, 0, 1f));
        String said = spoken.toString();
        col.setContentDescription(said);
        Ui.onRakuTap(col, () -> VoiceSpeaker.speak(a, said));
        if (retry != null) {
            Key k = Ui.key(a, Key.Kind.GO, Key.Size.SLOT_B, R.drawable.ic_refresh, a.getString(R.string.kit_retry),
                    null, retry);
            col.addView(k, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    Key.Size.SLOT_B.heightPx(a)));
        }
        return col;
    }

    private static TextView line(Activity a, String s, Ui.Type role) {
        TextView t = Ui.autoText(a, s, role, R.color.danger_soft_ink, 1);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    static LinearLayout.LayoutParams wrap(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        return lp;
    }

    /** «ESTA PÁGINA NO ES SEGURA» → «Esta página no es segura.» */
    static String sentence(String upper) {
        String lower = upper.trim().toLowerCase(ES);
        if (lower.isEmpty()) return lower;
        String end = lower.endsWith("?") || lower.endsWith(".") ? "" : ".";
        return lower.substring(0, 1).toUpperCase(ES) + lower.substring(1) + end;
    }
}
