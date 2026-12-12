package org.abueloos.os;

import android.app.Activity;
import android.view.View;
import android.webkit.WebView;
import android.widget.LinearLayout;

import java.util.function.Supplier;

/**
 * The page state's keys in the browser (spec §6.21): SUBIR / BAJAR, ATRÁS / BUSCAR and VOLVER AL
 * INICIO. SUBIR / BAJAR move the page one screen (law 1: she never has to swipe). A page whose
 * body is locked or that scrolls inside an inner box (WebView cannot page it) gets the same move
 * from a small script. As in PagerBar (§5.9) a key at an end is dashed and says why, but only once
 * neither way moved; any later move of the page makes it live again.
 * Under a card the paging row is hidden (INVISIBLE, so nothing else moves). While her keyboard is
 * up inside a page, both half rows give their room to the page and VOLVER AL INICIO stays.
 */
final class WebPageKeys {
    /** Share of the box's height one script step moves, as pageDown moves the page. */
    private static final double STEP = 0.85;
    /** How long WebView gets to show a native page move before the script tries instead. */
    private static final long NATIVE_SETTLE_MS = 250L;

    private final Activity a;
    private final Supplier<WebView> web;
    private Key up;
    private Key down;
    private View pagingRow;
    private View navRow;
    private boolean cardShown;
    private boolean keyboardUp;
    private boolean busy;

    WebPageKeys(Activity a, Supplier<WebView> web) {
        this.a = a;
        this.web = web;
    }

    /** Adds the three rows (half, half, home) to the key column, replacing any earlier rows. */
    void addTo(LinearLayout keys, Runnable back, Runnable search) {
        busy = false;
        // Like PagerBar: the icons only where label and icon fit (not at 360).
        boolean icons = !Ui.isCompact(a);
        up = Ui.key(a, Key.Kind.NEUTRAL, Key.Size.HALF, icons ? R.drawable.ic_arrow_upward : 0,
                a.getString(R.string.web_up), null, () -> page(true));
        down = Ui.key(a, Key.Kind.NEUTRAL, Key.Size.HALF, icons ? R.drawable.ic_arrow_downward : 0,
                a.getString(R.string.web_down), null, () -> page(false));
        pagingRow = halfRow(up, down);
        keys.addView(pagingRow, rowParams(Key.Size.HALF.heightPx(a), 0));
        navRow = halfRow(
                Ui.key(a, Key.Kind.NEUTRAL, Key.Size.HALF, icons ? R.drawable.ic_arrow_back : 0,
                        a.getString(R.string.web_back), null, back),
                Ui.key(a, Key.Kind.OPEN, Key.Size.HALF, icons ? R.drawable.ic_search : 0,
                        a.getString(R.string.web_search), null, search));
        keys.addView(navRow, rowParams(Key.Size.HALF.heightPx(a), Ui.gapPx(a)));
        keys.addView(Ui.buildHomeButton(a), rowParams(Ui.dp(a, 80, 72), Ui.gapPx(a)));
        apply();
    }

    /** A card took the page's place (true) or the page is back (false). */
    void setCardShown(boolean shown) {
        cardShown = shown;
        apply();
    }

    /** Her keyboard opened or closed over a page (a search box, a form). */
    void setKeyboardUp(boolean shown) {
        keyboardUp = shown;
        apply();
    }

    /** A new page is showing: at its top SUBIR is dashed, BAJAR is live. */
    void onNewPage() {
        busy = false;
        WebView w = web.get();
        if (up == null || w == null) return;
        down.setAvailable();
        if (w.canScrollVertically(-1)) {
            up.setAvailable();
        } else {
            up.setUnavailable(a.getString(R.string.web_up_spoken));
        }
    }

    /** The page moved (a key or her finger): an end it moved away from is live again. */
    void onScrolled() {
        WebView w = web.get();
        if (up == null || w == null) return;
        if (w.canScrollVertically(-1)) up.setAvailable();
        if (w.canScrollVertically(1)) down.setAvailable();
    }

    private void apply() {
        if (pagingRow == null) return;
        pagingRow.setVisibility(keyboardUp ? View.GONE : cardShown ? View.INVISIBLE : View.VISIBLE);
        navRow.setVisibility(keyboardUp ? View.GONE : View.VISIBLE);
    }

    private void page(boolean toTop) {
        WebView w = web.get();
        if (w == null || cardShown || busy) return;
        int before = w.getScrollY();
        if (!(toTop ? w.pageUp(false) : w.pageDown(false))) {
            pageByScript(w, toTop);
            return;
        }
        // WebView may say yes and still not move (the page refuses it: a locked body); look again.
        busy = true;
        w.postDelayed(() -> {
            busy = false;
            if (w != web.get()) return;
            if (w.getScrollY() != before) {
                (toTop ? down : up).setAvailable();
            } else {
                pageByScript(w, toTop);
            }
        }, NATIVE_SETTLE_MS);
    }

    private void pageByScript(WebView w, boolean toTop) {
        busy = true;
        w.evaluateJavascript(innerScroll(toTop), result -> {
            busy = false;
            if ("true".equals(result)) {
                (toTop ? down : up).setAvailable();
                return;
            }
            String why = a.getString(toTop ? R.string.web_up_spoken : R.string.web_down_spoken);
            (toTop ? up : down).setUnavailable(why);
            VoiceSpeaker.speak(a, why);
        });
    }

    /**
     * Moves the largest visible box that scrolls (or the page itself when its body is locked) one
     * step; answers true only when something moved.
     */
    private static String innerScroll(boolean toTop) {
        return "(function(){var d=document,vw=innerWidth,vh=innerHeight,best=null,area=0;"
                + "var all=d.querySelectorAll('*');for(var i=0;i<all.length;i++){var e=all[i];"
                + "if(e.scrollHeight<=e.clientHeight+4)continue;var o=getComputedStyle(e).overflowY;"
                + "if(o!=='auto'&&o!=='scroll'&&o!=='overlay')continue;var r=e.getBoundingClientRect();"
                + "var w=Math.min(r.right,vw)-Math.max(r.left,0),h=Math.min(r.bottom,vh)-Math.max(r.top,0);"
                + "if(w>0&&h>0&&w*h>area){area=w*h;best=e;}}"
                + "var t=best||d.scrollingElement;if(!t)return false;var before=t.scrollTop;"
                + "var step=Math.max(40,Math.round((best?best.clientHeight:vh)*" + STEP + "));"
                + "t.scrollTop=before+(" + (toTop ? "-" : "") + "step);return t.scrollTop!==before;})()";
    }

    private LinearLayout halfRow(Key left, Key right) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        rp.setMarginStart(Ui.gapPx(a));
        row.addView(right, rp);
        return row;
    }

    private static LinearLayout.LayoutParams rowParams(int heightPx, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, heightPx);
        lp.topMargin = topMargin;
        return lp;
    }
}
