package org.abueloos.os;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What the frames of the page on screen did (WebShield), pure Java with no android.* so its order
 * rules run in the JVM self-test (web_rules_selftest.sh). Marks (bank frame, refused frame) carry
 * the number current when they are made and are never cleared; the page on screen has a number,
 * and only marks at or after it count. One WebPageMarks per WebView (a new one with each WebView).
 *
 * <p>Numbers are claimed by counting, never by address: WebView asks shouldInterceptRequest only
 * about a request's first hop, so the address a page commits at cannot say which request it came
 * from (a redirect, or two navigations to one address).
 * <ul>
 * <li>Read in Chromium's AwWebContentsObserver (upstream source, not her phone's WebView):
 * onPageCommitVisible comes at most once per committed cross-document main-frame navigation, from
 * a callback inserted after the commit (so never before it, possibly late: it waits for a drawn
 * frame), and never for same-document navigations (fragments, pushState).</li>
 * <li>Assumed, not checked on a phone: every web main-frame request that loads reaches
 * shouldInterceptRequest (network thread) before it is sent, pages commit in the order they were
 * requested (a newer main-frame navigation cancels the older ones still pending), and a page's
 * frames, images and scripts are asked for only after its onPageStarted (posted at its commit)
 * reached the main thread.</li>
 * <li>Each such request takes the next number (1, 2, 3…); a page's frames, images and scripts are
 * asked for only after its document arrived, so its marks are never older than its number. The
 * k-th web commit callback claims number k: k commits are of k different requests in request
 * order, so the page on screen's own number is at least k and none of its marks is lost. A late
 * callback (the old page painted after the next request was sent) is still one commit.</li>
 * <li>A navigation that never commits (a 204, a download, a cancelled tap, a request made again)
 * leaves its number unclaimed: from then on each page claims an older number than its own, so it
 * also counts the marks the page before it made after that request (an extra page taken away in
 * a call at worst), until the next WebView.</li>
 * <li>about:blank and other non-web commits claim nothing; nor does a web commit when every seen
 * request is claimed (a page whose request WebView never showed the app).</li>
 * <li>A page whose main-frame request WebView never showed the app (possibly one a service worker
 * answers) may commit while a seen request is unclaimed. Each web onPageStarted caps the claims
 * at the request count it found (startedCap): a page's own request was sent before its commit,
 * so the cap is never below the page's own number, and a late callback of that unseen page, or of
 * the page before it, can no longer take a newer page's number. A web onPageStarted also gives
 * the new document its own refused-frame card.</li>
 * <li>An error page gets no onPageStarted, so it may take the number of a seen request still
 * pending, and the next page then claims one number older than its own (fail-safe lag, as with
 * a navigation that never commits). onReceivedError does not raise the cap: it comes before the
 * error page commits, while the page on screen's late callback may still be pending, and raising
 * it there let that callback take a newer number again (model-checked).</li>
 * <li>Not covered: a page restored from the back-forward cache (no new request, old marks) under
 * a page that had none. WebView leaves that cache off by default; this app never turns it on.</li>
 * </ul>
 * The network thread writes the request count and the marks; the main thread claims and reads.
 */
final class WebPageMarks {
    private static final long NO_NAV = -1;

    /** Web main-frame requests seen (the newest number given out). */
    private final AtomicLong navSeq = new AtomicLong();
    /** The number the page on screen claimed (0 before any). Written on the main thread only. */
    private volatile long shownNav;
    /** The newest number at which a bank or payment site loaded in a frame with no call. */
    private final AtomicLong bankFrameNav = new AtomicLong(NO_NAV);
    /** The newest number at which a refused frame put its card up. */
    private final AtomicLong refusedNav = new AtomicLong(NO_NAV);
    /** The request count when the newest web onPageStarted reached the main thread (no claim goes past it). */
    private volatile long startedCap = Long.MAX_VALUE;

    /** Only http and https main-frame loads take or claim a number (about:blank never does). */
    static boolean isWeb(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("https:") || u.startsWith("http:");
    }

    /** A main-frame request is about to load (network thread): a web one takes the next number. */
    void mainRequestLoads(String url) {
        if (isWeb(url)) navSeq.incrementAndGet();
    }

    /**
     * A web page started (onPageStarted, main thread, posted at its commit): no later claim goes
     * past the requests seen by now, and the new document's first refused frame gets its card.
     */
    void pageStarting(String url) {
        if (!isWeb(url)) return;
        startedCap = navSeq.get();
        refusedNav.set(NO_NAV);
    }

    /**
     * A page committed and is on screen (onPageCommitVisible, main thread). Returns the number it
     * claimed, or -1 when it claimed none (a non-web page, every seen request is claimed, or the
     * next number was requested after the newest onPageStarted, so it is a newer page's).
     */
    long pageCommitted(String url) {
        long next = shownNav + 1;
        if (!isWeb(url) || next > Math.min(navSeq.get(), startedCap)) {
            refusedNav.set(NO_NAV); // a page whose request was never seen: its refused frames show a card
            return NO_NAV;
        }
        shownNav = next;
        return next;
    }

    /** Requests seen but not yet claimed by a commit (navigations pending or that never committed). */
    long unclaimed() {
        return navSeq.get() - shownNav;
    }

    /** A bank or payment site loaded in a frame of the page with no call then. */
    void markBankFrame() {
        bankFrameNav.accumulateAndGet(navSeq.get(), Math::max);
    }

    /** A bank or payment site is loaded in a frame of the page on screen (a call takes the page away). */
    boolean hasBankFrame() {
        return bankFrameNav.get() >= shownNav;
    }

    /** A frame was refused: true only for the first one since the newest request (its card is built once). */
    boolean firstRefusal() {
        long nav = navSeq.get();
        return refusedNav.getAndAccumulate(nav, Math::max) < nav;
    }
}
