package org.abueloos.os;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.Locale;

/**
 * A web button the family put on the home screen (spec §6.17, §6.20): the standard title bar with
 * the family's label, the page in a white framed box (text at 150 %), and VOLVER AL INICIO.
 * Scrolling inside the family's page is the one accepted exception to law 1. https only, no file
 * access, every link stays inside this screen. Offline, the box shows «ESTA PÁGINA / NO CARGA»
 * with PROBAR OTRA VEZ instead of the browser's error page.
 */
public class WebButtonActivity extends Activity {
    static final String EXTRA_URL = "web_url";
    static final String EXTRA_TITLE = "web_title";
    private static final int TEXT_ZOOM_PERCENT = 150;
    private static final int FRAME_EDGE_DP = 2;
    private static final int MAX_TITLE_CHARS = 10;
    /**
     * Width the title bar keeps for everything but the title (sides, right block, gaps): spec §5.6
     * gives the title 160 dp at 360, so the slot is the usable width minus 200 dp.
     */
    private static final int TITLE_RESERVED_DP = 200;
    /** The label must fit its slot at the 24 sp floor with this much to spare (spec: 5 %). */
    private static final float TITLE_SLACK = 0.95f;
    /** First HTTP status that is an error page rather than the family's page. */
    private static final int HTTP_ERROR_MIN = 400;

    private WebView web;
    private View offline;
    private String url;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        url = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_URL);
        Ui.onBack(this, this::back);
        LinearLayout content = Ui.screen(this, title(), false);
        int gap = Ui.gapPx(this);

        FrameLayout box = new FrameLayout(this);
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(getColor(R.color.surface));
        frame.setStroke(Ui.dp(this, FRAME_EDGE_DP), getColor(R.color.ink));
        frame.setCornerRadius(Ui.dp(this, Ui.RADIUS_PILL_DP));
        box.setBackground(frame);
        int edge = Ui.dp(this, FRAME_EDGE_DP);
        box.setPadding(edge, edge, edge, edge);
        box.setClipToOutline(true);
        content.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        if (!isHttps(url)) {
            box.addView(problem(R.string.web_bad_link_1, R.string.web_bad_link_2, R.string.web_bad_link_s1,
                    R.string.web_bad_link_s2, false), matchParent());
        } else {
            web = buildWebView();
            box.addView(web, matchParent());
            offline = problem(R.string.web_offline_1, R.string.web_offline_2, R.string.web_offline_s1,
                    R.string.web_offline_s2, true);
            offline.setVisibility(View.GONE);
            box.addView(offline, matchParent());
            web.loadUrl(url);
        }

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 80, 72));
        hlp.topMargin = gap;
        content.addView(Ui.buildHomeButton(this), hlp);
    }

    /**
     * The family's label, at most 10 characters (the family apps already limit it, graft A5), cut
     * at a word and only as many words as fit the title slot at 24 sp with 5 % to spare. Emoji and
     * symbols are dropped. Nothing fits (one long word): the default title.
     */
    private String title() {
        String t = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TITLE);
        t = t == null ? "" : t.replaceAll("[^\\p{L}\\p{N} .'-]", " ").replaceAll("\\s+", " ").trim();
        String fallback = getString(R.string.web_default_title);
        if (t.isEmpty()) return fallback;
        t = t.toUpperCase(new Locale("es", "ES"));
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Ui.font(this, Ui.Type.TITLE.weight));
        paint.setTextSize(Ui.textPx(this, Ui.Type.TITLE.floorSp, false));
        float slotPx = Ui.dp(this, Ui.usableSizeDp(this)[0] - TITLE_RESERVED_DP) * TITLE_SLACK;
        String best = "";
        StringBuilder sb = new StringBuilder();
        for (String word : t.split(" ")) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(word);
            String candidate = sb.toString();
            if (candidate.length() > MAX_TITLE_CHARS || paint.measureText(candidate) > slotPx) break;
            best = candidate;
        }
        return best.isEmpty() ? fallback : best;
    }

    private WebView buildWebView() {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setTextZoom(TEXT_ZOOM_PERCENT);
        s.setSupportMultipleWindows(false);
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // https links load here; anything else (tel:, intent:, http:) is ignored.
                return !isHttps(request.getUrl().toString());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showOffline(true);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                // Unhandled, Android would kill the whole launcher process with the page.
                rendererGone(view);
                return true;
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            android.webkit.WebResourceResponse response) {
                // A server error page (404, 500…) would show English text: the same «NO CARGA».
                if (request.isForMainFrame() && response != null
                        && response.getStatusCode() >= HTTP_ERROR_MIN) {
                    showOffline(true);
                }
            }
        });
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
        return w;
    }

    private void showOffline(boolean on) {
        if (offline == null || web == null) return;
        // Both error callbacks can fire for one load: show and say it once.
        if (on == (offline.getVisibility() == View.VISIBLE)) return;
        offline.setVisibility(on ? View.VISIBLE : View.GONE);
        web.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        if (on) {
            Ui.crossfadeIn(offline);
            GuardedRoot.lock(this, Ui.LOCK_AFTER_REBUILD_MS);
            CharSequence spoken = offline.getContentDescription();
            if (spoken != null) VoiceSpeaker.speak(this, spoken.toString());
        }
    }

    private void retry() {
        showOffline(false);
        if (web != null && url != null) web.loadUrl(url);
    }

    /**
     * The page's renderer died (crash, low memory): this WebView is dead. It is destroyed now,
     * even when this screen is not in front, and «ESTA PÁGINA / SE HA CERRADO» offers to open it
     * again in a new one.
     */
    private void rendererGone(WebView dead) {
        android.view.ViewParent parent = dead.getParent();
        FrameLayout box = parent instanceof FrameLayout ? (FrameLayout) parent : null;
        if (box != null) box.removeView(dead);
        try {
            dead.destroy();
        } catch (RuntimeException e) {
            android.util.Log.w("WebButton", "destroy failed: " + e.getClass().getSimpleName());
        }
        if (dead != web || box == null) return;
        web = null;
        if (offline != null) box.removeView(offline);
        offline = null;
        View crashed = problem(R.string.web_crash_1, R.string.web_crash_2, R.string.web_crash_s1,
                R.string.web_crash_s2, false);
        Key again = Ui.key(this, Key.Kind.GO, Key.Size.SLOT_B, R.drawable.ic_refresh, getString(R.string.kit_retry),
                null, () -> reopen(box, crashed));
        ((LinearLayout) crashed).addView(again, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Key.Size.SLOT_B.heightPx(this)));
        box.addView(crashed, matchParent());
        Ui.crossfadeIn(crashed);
        GuardedRoot.lock(this, Ui.LOCK_AFTER_REBUILD_MS);
    }

    /** PROBAR OTRA VEZ after a crash: a new WebView and the family's page again. */
    private void reopen(FrameLayout box, View crashed) {
        box.removeView(crashed);
        web = buildWebView();
        box.addView(web, matchParent());
        offline = problem(R.string.web_offline_1, R.string.web_offline_2, R.string.web_offline_s1,
                R.string.web_offline_s2, true);
        offline.setVisibility(View.GONE);
        box.addView(offline, matchParent());
        if (url != null) web.loadUrl(url);
    }

    /**
     * The error-sheet layout inline (§6.20): two title lines at 30/800, two sentence lines at 24/700,
     * and, offline, a green PROBAR OTRA VEZ.
     */
    private View problem(int title1, int title2, int line1, int line2, boolean withRetry) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setBackgroundColor(getColor(R.color.danger_soft_bg));
        int pad = Ui.dp(this, 16, 12);
        col.setPadding(pad, pad, pad, pad);
        col.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1f));
        int iconPx = Ui.dp(this, 96, 72);
        col.addView(iconView(withRetry ? R.drawable.ic_wifi_off : R.drawable.ic_error),
                new LinearLayout.LayoutParams(iconPx, iconPx));
        col.addView(centred(getString(title1), Ui.Type.TITLE), matchWrap(Ui.dp(this, 12)));
        col.addView(centred(getString(title2), Ui.Type.TITLE), matchWrap(0));
        col.addView(centred(getString(line1), Ui.Type.BODY), matchWrap(Ui.dp(this, 12)));
        col.addView(centred(getString(line2), Ui.Type.BODY), matchWrap(0));
        col.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1f));
        String spoken = sentence(getString(title1) + " " + getString(title2)) + " "
                + getString(line1) + " " + getString(line2);
        col.setContentDescription(spoken);
        Ui.onRakuTap(col, () -> VoiceSpeaker.speak(this, spoken));
        if (withRetry) {
            Key retry = Ui.key(this, Key.Kind.GO, Key.Size.SLOT_B, R.drawable.ic_refresh,
                    getString(R.string.kit_retry), null, this::retry);
            col.addView(retry, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    Key.Size.SLOT_B.heightPx(this)));
        }
        return col;
    }

    private View iconView(int iconRes) {
        android.widget.ImageView img = new android.widget.ImageView(this);
        img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        img.setImageDrawable(Ui.icon(this, iconRes, R.color.danger_soft_ink, 96));
        return img;
    }

    private TextView centred(String text, Ui.Type role) {
        TextView t = Ui.autoText(this, text, role, R.color.danger_soft_ink, 1);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /** «ESTA PÁGINA NO CARGA» → «Esta página no carga.» */
    private static String sentence(String upper) {
        String lower = upper.trim().toLowerCase(new Locale("es", "ES"));
        if (lower.isEmpty()) return lower;
        return lower.substring(0, 1).toUpperCase(new Locale("es", "ES")) + lower.substring(1) + ".";
    }

    private void back() {
        if (web != null && web.getVisibility() == View.VISIBLE && web.canGoBack()) {
            web.goBack();
        } else {
            finish();
        }
    }

    static boolean isHttps(String url) {
        if (url == null) return false;
        Uri u = Uri.parse(url);
        return u.getScheme() != null && "https".equals(u.getScheme().toLowerCase(Locale.ROOT))
                && u.getHost() != null && !u.getHost().isEmpty();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    /** The family's page stops (audio, video, timers) when she leaves with the hardware HOME. */
    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
    }

    private static LinearLayout.LayoutParams matchWrap(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        return lp;
    }
}
