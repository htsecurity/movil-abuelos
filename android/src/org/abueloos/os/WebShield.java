package org.abueloos.os;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.http.SslError;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.webkit.ClientCertRequest;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SafeBrowsingResponse;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The browser's WebView and its clients (InternetActivity). Every address goes through
 * WebRules.judge before it loads: links, redirects, forms and the requests of the page itself
 * (shouldInterceptRequest, which also sees what shouldOverrideUrlLoading never does); the documents
 * of frames inside the page go through WebRules.frameVerdict (look-alikes, banks in a call), and every
 * request inside the page through WebRules.refererVerdict (a frame redirected to a look-alike, or to a
 * bank in a call). Nothing a page asks for leaves this screen: no other app, no download, no camera,
 * microphone or place, no dialog, no new window, no file. A crashed page only loses this WebView, never the launcher.
 * No JavaScript bridge: the page never reaches our code.
 */
final class WebShield {
    static final String TAG = "WebShield";
    private static final int TEXT_ZOOM_PERCENT = 150;
    private static final int HTTP_NO_CONTENT = 204;
    /** More upgrades than this in one navigation is an http/https redirect loop: refused. */
    private static final int MAX_UPGRADES = 3;
    private static final String SEARCH_HOST = "html.duckduckgo.com";
    private static final String HIDE_SEARCH_FILTERS_JS = "document.querySelectorAll('.frm__select')"
            + ".forEach(function(e){e.style.setProperty('display','none','important');});";
    /**
     * A link to a file on the phone (file:, content:) is dropped by the page engine itself, before
     * any callback, so nothing would tell her why it did nothing. A tap on one goes instead to an
     * intent: address, which judge() refuses with the usual «ESTE ENLACE / NO SE ABRE» card; nothing
     * opens and the page stays as it was. (javascript: links are the page's own buttons: they run.)
     * Plain links, image-map areas and links in SVG drawings; links inside frames are not seen (the
     * engine still drops them, silently). The «already added» mark has a name drawn at random, so a
     * page cannot set it first to keep the script out.
     */
    private static final String LOCAL_LINKS_FLAG = "__w" + Long.toHexString(new SecureRandom().nextLong() >>> 1);
    private static final String LOCAL_LINKS_JS = "(function(){var k='" + LOCAL_LINKS_FLAG + "';"
            + "if(window[k])return;window[k]=true;document.addEventListener('click',function(e){"
            + "try{var t=e.target;if(t&&t.nodeType!==1)t=t.parentElement;"
            + "var a=t&&t.closest?t.closest('a,area'):null;if(!a)return;"
            + "var h=a.href;if(h&&typeof h==='object')h=h.baseVal;"
            + "if(!h)h=a.getAttribute('href')||a.getAttribute('xlink:href')||'';"
            + "var p=new URL(String(h),document.baseURI).protocol.toLowerCase();"
            + "if(p!=='file:'&&p!=='content:')return;"
            + "e.preventDefault();e.stopPropagation();location.href='intent:#Intent;end';}catch(x){}},true);})();";

    /** What the screen does with the shield's findings (main thread unless said otherwise). */
    interface Host {
        /** Thread-safe (called from the network thread too): in a call, just after one, or neither. */
        WebRules.Call callState();

        /** Thread-safe: a development build (http to the emulator host is allowed). */
        boolean devBuild();

        /** The address was refused: show its card. The WebView has stopped. */
        void onRefused(WebRules.Verdict verdict, String url);

        /**
         * A frame of the page was refused (a look-alike, or a bank in a call): the page that embeds
         * it is not to be trusted either and goes, then the card shows. The WebView has stopped.
         */
        void onFrameRefused(WebRules.Verdict verdict, String url);

        /**
         * A WhatsApp link: handed to WhatsApp only for a one-person chat with a number among her
         * contacts, and only when she asked for it (a tap on the page, her own search, a link from
         * another app); a page that redirects into WhatsApp by itself is refused.
         */
        void onWhatsApp(String url, boolean herTap);

        /** Safe Browsing stopped a page (the WebView went back by itself). */
        void onDangerous();

        void onLoading(String url);

        void onLoaded(String url);

        /** The main page could not load (no internet, server down). */
        void onOffline();

        /** The page's renderer died: this WebView is unusable and must be destroyed. */
        void onRendererGone(WebView dead);
    }

    private static volatile Set<String> blocked = Collections.emptySet();
    private static volatile String cleanCss = "";
    private static volatile String consentJs = "";
    private static volatile boolean resourcesLoaded = false;

    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** The https address made from an http one, so its failure reads as «not secure». */
    private volatile String upgradedUrl;
    private int upgrades;
    /**
     * The WebView this shield serves now. One that was dropped (a new link, the tile, a crash)
     * may still answer late, e.g. a refusal posted from the network thread: those answers are
     * ignored, so they never put a card or an old address over the fresh page.
     */
    private volatile WebView live;
    /**
     * What the frames of the page on screen did, by navigation number (WebPageMarks: the order
     * relied on). A new one with each WebView (build), kept by that WebView's Client too, so nothing
     * of a dropped WebView's pages counts.
     */
    private volatile WebPageMarks marks = new WebPageMarks();
    /**
     * The last Referer origin checked and its pure verdicts (no call state, no page state): most
     * requests come from the page itself. Never cleared: the same origin always gets the same answer.
     */
    private volatile RefererMemo refererMemo;

    private static final class RefererMemo {
        final String origin;
        /** refererVerdict with no call: the look-alike verdict. */
        final WebRules.Verdict verdict;
        /** A real bank or payment site: the call decides (refererNeedsCall). */
        final boolean needsCall;

        RefererMemo(String origin, WebRules.Verdict verdict, boolean needsCall) {
            this.origin = origin;
            this.verdict = verdict;
            this.needsCall = needsCall;
        }
    }

    WebShield(Host host) {
        this.host = host;
    }

    /** The block list, the CSS and the consent script, read once per process. */
    static synchronized void loadResources(Context c) {
        if (resourcesLoaded) return;
        blocked = WebRules.parseBlockList(readRaw(c, R.raw.web_block_hosts));
        cleanCss = readRaw(c, R.raw.web_clean);
        consentJs = readRaw(c, R.raw.web_consent);
        resourcesLoaded = true;
        Log.i(TAG, "block list: " + blocked.size() + " hosts");
    }

    static Set<String> blockedHosts() {
        return blocked;
    }

    private static String readRaw(Context c, int res) {
        try (InputStream in = c.getResources().openRawResource(res);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "cannot read a raw resource: " + e.getClass().getSimpleName());
            return "";
        }
    }

    /**
     * Service workers fetch outside any WebView's client: the block list applies there too. The
     * controller is process-wide, so the family's web buttons get the same blocking.
     */
    static void guardServiceWorkers() {
        try {
            ServiceWorkerController swc = ServiceWorkerController.getInstance();
            swc.getServiceWorkerWebSettings().setAllowContentAccess(false);
            swc.getServiceWorkerWebSettings().setAllowFileAccess(false);
            swc.setServiceWorkerClient(new ServiceWorkerClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                    String url = request.getUrl() == null ? "" : request.getUrl().toString();
                    return WebRules.blocksResource(url, blocked) ? empty() : null;
                }
            });
        } catch (RuntimeException e) {
            Log.w(TAG, "service workers not guarded: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Starts Safe Browsing before the first page, so that page is checked too, and logs whether
     * this phone has it (it needs Google Play services). Call only after the user unlocked the phone.
     */
    static void startSafeBrowsing(Context c) {
        try {
            WebView.startSafeBrowsing(c.getApplicationContext(),
                    ok -> Log.i(TAG, "safe browsing " + (ok ? "on" : "NOT available on this phone")));
        } catch (RuntimeException e) {
            Log.w(TAG, "safe browsing not started: " + e.getClass().getSimpleName());
        }
    }

    /** A new, locked-down WebView (text at 150 %). Call only after the user unlocked the phone. */
    @SuppressLint("SetJavaScriptEnabled")
    WebView build(Context c) {
        WebView w = new WebView(c);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true); // most sites need it; there is no bridge to our code
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setTextZoom(TEXT_ZOOM_PERCENT);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) s.setSafeBrowsingEnabled(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false);
        // A page crash or low memory must not take the launcher with it, and the page she reads
        // is the last thing the system should kill.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true);
        }
        // Saved cards and passwords are never offered on a page (it may be a fake).
        w.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        // A long press selects text as usual; the toolbar it opens keeps only Copiar, Cortar,
        // Pegar and Seleccionar todo (WebToolbarGuard and the activity strip the rest).
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebPageMarks m = new WebPageMarks();
        w.setWebViewClient(new Client(m));
        w.setWebChromeClient(new Chrome());
        w.setDownloadListener((url, userAgent, disposition, mime, length) -> main.post(() -> {
            if (w == live) host.onRefused(WebRules.Verdict.DOWNLOAD, url);
        }));
        marks = m;
        live = w;
        return w;
    }

    /** Before the screen destroys a WebView: its late answers are no longer the screen's. */
    void retire(WebView w) {
        if (live == w) live = null;
    }

    /**
     * Loads what she asked for (or a link from another app), through the same verdict as every link.
     * The page marks stay: a refused address leaves the page on screen (WebPageMarks).
     */
    void open(WebView w, String url) {
        upgrades = 0;
        upgradedUrl = null;
        go(w, url, true);
    }

    /** A bank or payment site is loaded in a frame of this WebView's page (InternetActivity's call check). */
    boolean hasBankFrame(WebView w) {
        return w != null && w == live && marks.hasBankFrame();
    }

    /** herTap: she asked for this address herself (only then may a WhatsApp chat open). */
    private void go(WebView w, String url, boolean herTap) {
        if (w != live) return;
        WebRules.Verdict v = WebRules.judge(url, host.callState(), blocked, host.devBuild());
        switch (v) {
            case LOAD:
                w.loadUrl(url);
                return;
            case UPGRADE:
                if (++upgrades > MAX_UPGRADES) {
                    host.onRefused(WebRules.Verdict.NOT_SECURE, url);
                    return;
                }
                upgradedUrl = WebRules.toHttps(url);
                go(w, upgradedUrl, herTap);
                return;
            case WHATSAPP:
                host.onWhatsApp(url, herTap);
                return;
            default:
                host.onRefused(v, url);
        }
    }

    /**
     * A frame of the page is a look-alike, or a bank during a call or just after one: the page that
     * embeds it is not to be trusted either. The whole page stops and shows the card a main-page
     * address with that verdict gets (main thread; once per page; late answers of a dropped
     * WebView are ignored). The verdict is not judged again here, so nothing the frame asked for
     * is ever loaded as the main page.
     */
    private void refuseFrame(WebView view, WebPageMarks m, WebRules.Verdict v, String url, boolean byReferer) {
        // m is that WebView's own marks: a dropped WebView's refusal can never use up a newer one's card.
        if (view != live || !m.firstRefusal()) return; // this page's card is already up
        main.post(() -> {
            if (view != live) return;
            Log.i(TAG, "refused frame " + v + " " + WebRules.host(url) + (byReferer ? " (by Referer)" : ""));
            view.stopLoading();
            host.onFrameRefused(v, url);
        });
    }

    /**
     * The verdict for a request that is not the main page (call state asked only for bank hosts).
     * A bank frame is marked in that WebView's own marks, and only while it is the live one.
     */
    private WebRules.Verdict frameVerdict(WebView view, WebPageMarks m, String url, boolean isDocument) {
        boolean bank = WebRules.frameNeedsCall(url, isDocument);
        WebRules.Call call = bank ? host.callState() : WebRules.Call.NONE;
        WebRules.Verdict v = WebRules.frameVerdict(url, isDocument, call, blocked);
        if (bank && v == WebRules.Verdict.LOAD && view == live) m.markBankFrame();
        return v;
    }

    /**
     * The Referer's verdict (WebRules.refererVerdict). Its pure part is remembered for the last
     * origin seen; the call is asked only for a Referer on a real bank or payment site, the bank
     * page's own requests included (no page-state exemption: one could go stale). Outside a call
     * they load; a bank main page is never on screen in a call (judge, InternetActivity.dropBankPage).
     * With no call, such a Referer marks a bank frame (in that WebView's own marks, only while it is
     * the live one), so a later call takes the page away.
     */
    private WebRules.Verdict refererVerdict(WebView view, WebPageMarks m, Map<String, String> headers) {
        String referer = WebRules.header(headers, "Referer");
        String h = WebRules.host(referer);
        if (h == null) return WebRules.Verdict.LOAD;
        String origin = WebRules.scheme(referer) + "://" + h;
        RefererMemo memo = refererMemo;
        if (memo == null || !memo.origin.equals(origin)) {
            memo = new RefererMemo(origin, WebRules.refererVerdict(referer, WebRules.Call.NONE),
                    WebRules.refererNeedsCall(referer));
            refererMemo = memo;
        }
        if (!memo.needsCall) return memo.verdict;
        WebRules.Verdict v = WebRules.refererVerdict(referer, host.callState());
        if (v == WebRules.Verdict.LOAD && view == live) m.markBankFrame();
        return v;
    }

    /** The empty answer a blocked request gets (204, no body). */
    private static WebResourceResponse empty() {
        return new WebResourceResponse("text/plain", "utf-8", HTTP_NO_CONTENT, "No Content",
                new HashMap<>(), new ByteArrayInputStream(new byte[0]));
    }

    /** Ad leftovers hidden, then a «no» to cookies through the platform's own interface. */
    private static void inject(WebView view, String url, boolean withConsent) {
        String css = cleanCss;
        // DuckDuckGo's region and date lists open Android's own scrolling list: not for her. Its
        // page forbids added <style> elements (CSP), so the lists are hidden one by one.
        if (SEARCH_HOST.equals(WebRules.host(url))) view.evaluateJavascript(HIDE_SEARCH_FILTERS_JS, null);
        view.evaluateJavascript(LOCAL_LINKS_JS, null);
        if (!css.isEmpty()) {
            String js = "(function(){if(document.getElementById('web-clean-style'))return;"
                    + "var s=document.createElement('style');s.id='web-clean-style';s.textContent="
                    + org.json.JSONObject.quote(css)
                    + ";(document.head||document.documentElement).appendChild(s);})();";
            view.evaluateJavascript(js, null);
        }
        if (withConsent && !consentJs.isEmpty()) view.evaluateJavascript(consentJs, null);
    }

    private final class Client extends WebViewClient {
        /**
         * This WebView's own marks, fixed when it is built: a request of a dropped WebView can
         * never reach a newer WebView's marks, whatever build() does meanwhile.
         */
        private final WebPageMarks pageMarks;

        Client(WebPageMarks pageMarks) {
            this.pageMarks = pageMarks;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (view != live) return true; // a dropped page goes nowhere
            String url = request.getUrl() == null ? "" : request.getUrl().toString();
            if (!request.isForMainFrame()) {
                // A frame inside the page: the web only, and never another app. Its https pages are
                // documents with the main page's look-alike and call verdicts (today's WebView does
                // not ask here for http/https/about frames; shouldInterceptRequest judges those).
                if (!WebRules.frameMayNavigate(url)) return true;
                WebRules.Verdict v = frameVerdict(view, pageMarks, url, true);
                if (!WebRules.refusesPage(v)) return false;
                refuseFrame(view, pageMarks, v, url, false);
                return true;
            }
            if (!request.isRedirect()) {
                upgrades = 0;
                upgradedUrl = null;
            }
            WebRules.Verdict v = WebRules.judge(url, host.callState(), blocked, host.devBuild());
            if (v == WebRules.Verdict.LOAD) return false;
            go(view, url, request.hasGesture() && !request.isRedirect());
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            // Network thread. Sees loads the link callback never does (redirects, forms, scripts).
            String url = request.getUrl() == null ? "" : request.getUrl().toString();
            if (!request.isForMainFrame()) {
                // Asked for by a look-alike page, or a bank in a call (a frame that redirected to
                // one): the whole page goes.
                // Ads and .apk files: an empty answer. A frame's document (an iframe, a frame's own
                // navigation) also gets the look-alike and call verdicts; images, scripts and styles
                // only the block list.
                Map<String, String> headers = request.getRequestHeaders();
                WebRules.Verdict byPage = refererVerdict(view, pageMarks, headers);
                if (WebRules.refusesPage(byPage)) {
                    refuseFrame(view, pageMarks, byPage, WebRules.header(headers, "Referer"), true);
                    return empty();
                }
                boolean document = WebRules.isDocumentRequest(headers);
                WebRules.Verdict v = frameVerdict(view, pageMarks, url, document);
                if (v == WebRules.Verdict.LOAD) return null;
                if (WebRules.refusesPage(v)) refuseFrame(view, pageMarks, v, url, false);
                return empty();
            }
            WebRules.Verdict v = WebRules.judge(url, host.callState(), blocked, host.devBuild());
            if (v == WebRules.Verdict.LOAD) {
                if (view == live) pageMarks.mainRequestLoads(url);
                return null;
            }
            main.post(() -> {
                if (view != live) return;
                view.stopLoading();
                go(view, url, false);
            });
            return empty();
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            if (view != live) return;
            // No later commit callback claims a number requested after this one (WebPageMarks; the
            // cap only ever lowers claims), and the new document's first refused frame gets its card.
            pageMarks.pageStarting(url);
            // Last line: whatever address the page ended up at is judged once more.
            WebRules.Verdict v = WebRules.judge(url, host.callState(), blocked, host.devBuild());
            if (v != WebRules.Verdict.LOAD) {
                view.stopLoading();
                go(view, url, false);
                return;
            }
            host.onLoading(url);
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            // Once per commit, never before it (onPageStarted comes at commit too, earlier): the page
            // claims the next request number by counting (WebPageMarks), never newer than its own.
            if (view == live) {
                long nav = pageMarks.pageCommitted(url);
                Log.i(TAG, "page shown nav " + nav + " unclaimed " + pageMarks.unclaimed());
            }
            inject(view, url, false);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (view != live) return;
            inject(view, url, true);
            host.onLoaded(url);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame() || view != live) return;
            String url = request.getUrl() == null ? "" : request.getUrl().toString();
            if (url.equals(upgradedUrl)) {
                host.onRefused(WebRules.Verdict.NOT_SECURE, url); // the site has no https
            } else {
                host.onOffline();
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel(); // never past a certificate error
            if (view != live) return;
            host.onRefused(WebRules.Verdict.NOT_SECURE, error == null ? "" : error.getUrl());
        }

        @Override
        public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler, String h, String realm) {
            handler.cancel();
        }

        @Override
        public void onReceivedClientCertRequest(WebView view, ClientCertRequest request) {
            request.cancel();
        }

        @Override
        public void onSafeBrowsingHit(WebView view, WebResourceRequest request, int threatType,
                                      SafeBrowsingResponse callback) {
            callback.backToSafety(false);
            if (view == live) host.onDangerous();
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // Returning true keeps the launcher's process alive; this WebView is dead now.
            Log.w(TAG, "page renderer gone (crash " + (detail != null && detail.didCrash()) + ")");
            host.onRendererGone(view);
            return true;
        }
    }

    private static final class Chrome extends WebChromeClient {
        @Override
        public void onPermissionRequest(PermissionRequest request) {
            request.deny(); // camera and microphone: never for a page
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            callback.invoke(origin, false, false);
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            result.cancel(); // scam pages loop alerts; she never sees one
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                  JsPromptResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
            // No «leave this page?» dialog either; she may always leave (staying would trap her).
            result.confirm();
            return true;
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message msg) {
            return false;
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<android.net.Uri[]> callback,
                                         FileChooserParams params) {
            callback.onReceiveValue(null);
            return true;
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            callback.onCustomViewHidden(); // no full screen: the keys stay
        }
    }
}
