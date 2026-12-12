package org.abueloos.os;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentSender;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.util.Log;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * INTERNET, the simple browser (spec, browser section): her own searches by voice or typing,
 * the curated sites by name and the links the family sends. Three states, each fixed to the
 * screen height (law 1): BUSCAR (a card, TOCA Y HABLA, ESCRIBIR), ESCRIBIR (the field, BUSCAR
 * ESTO, VOLVER) and the page (the page, SUBIR / BAJAR, ATRÁS / BUSCAR, VOLVER AL INICIO).
 * The page can also be swiped, as in the family's web buttons, but never needs it.
 * Every address goes through WebRules (WebShield). Nothing starts another app except a chat with
 * one of her contacts in WhatsApp; WebToolbarGuard's toolbar filter is the first gate, the start
 * overrides below the second. During a call and for 2 minutes after it, links from other apps and
 * bank sites stay closed and an open bank page is taken away (also while hidden). One instance
 * (singleTask): every link or tile tap arrives in onNewIntent and starts clean.
 */
public final class InternetActivity extends Activity implements WebShield.Host {
    /** DEV_LOCAL build only: text fed to the same path as speech (tests without a microphone). */
    static final String EXTRA_DEV_TEXT = "web_text";
    /** DEV_LOCAL build only: «now» or «after» shows that call card (FitCheck without a real call). */
    static final String EXTRA_DEV_CALL_CARD = "web_call_card";
    /** Kept when Android re-creates this screen (a density, font-size or theme change). */
    private static final String STATE_PAGE = "web_page";
    private static final String STATE_FROM_APP = "web_from_app";
    private static final String STATE_CALL_CARD = "web_call_card_shown";
    private static final int FIELD_DP = 96;
    private static final int FRAME_EDGE_DP = 2;
    private static final int PARTIAL_MAX_CHARS = 60;

    /** Instances between onStart and onStop: the page may be on screen. */
    private static final AtomicInteger ON_SCREEN = new AtomicInteger();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WebShield shield = new WebShield(this);
    private WebRules.Screen mode = WebRules.Screen.SEARCH;
    private LinearLayout content;
    private FrameLayout box;
    private LinearLayout keys;
    private WebView web;
    private View card;
    private TextView searchMessage;
    private EditText field;
    private Key talkKey;
    private AskListener listener;
    private String pageUrl;
    private boolean fromOtherApp;
    private boolean handingOff;
    private boolean devBuild;
    private boolean loading;
    /** Between onResume and onPause: only then may a card be read aloud. */
    private boolean resumed;
    /** A card shown while this screen was not in front: read aloud when she comes back to it. */
    private String pendingSpoken;
    /** The call card on screen (NOW or JUST_ENDED), or null for any other card or none. */
    private WebRules.Call callCard;
    /**
     * The page taken away (a bank page in a call, a page embedding a refused frame): its address may
     * still show, or its stopped load still «finish», until about:blank commits.
     */
    private String droppedUrl;
    private boolean keyboardUp;
    private final WebPageKeys pageKeys = new WebPageKeys(this, () -> web);
    private final WebCallWatch callWatch = new WebCallWatch(this, this::checkCall);

    /** For the screen helper's safety rules: the browser may be on screen now. Fails closed. */
    static boolean isOnScreen() {
        return ON_SCREEN.get() > 0;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        devBuild = CloudConfigReceiver.isDevLocalBuild(this);
        if (WebOwnTask.moveIfMisplaced(this, getIntent(), getCallingActivity() != null, devBuild)) return;
        Ui.onBack(this, this::back);
        content = Ui.screen(this, getString(R.string.web_search), false);
        WebSearchViews.followKeyboard((View) content.getParent(), this::onKeyboard);
        WebShield.loadResources(this);
        box = new WebToolbarGuard(this);
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(getColor(R.color.surface));
        frame.setStroke(Ui.dp(this, FRAME_EDGE_DP), getColor(R.color.ink));
        frame.setCornerRadius(Ui.dp(this, Ui.RADIUS_PILL_DP));
        box.setBackground(frame);
        int edge = Ui.dp(this, FRAME_EDGE_DP);
        box.setPadding(edge, edge, edge, edge);
        box.setClipToOutline(true);
        content.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        keys = new LinearLayout(this);
        keys.setOrientation(LinearLayout.VERTICAL);
        content.addView(keys, WebSearchViews.keysBelowBox(this));
        listener = new AskListener(this, new Heard());

        if (!isUnlocked()) {
            // Before the first unlock WebView cannot run (its data is locked): never create one.
            showLocked();
            return;
        }
        WebShield.guardServiceWorkers();
        WebShield.startSafeBrowsing(this);
        callWatch.start();
        if (state != null && state.containsKey(STATE_FROM_APP)) {
            restore(state);
        } else {
            handleIntent(getIntent(), true);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (WebOwnTask.moveIfMisplaced(this, intent, false, devBuild)) return;
        setIntent(intent);
        if (isUnlocked()) handleIntent(intent, false);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_PAGE, pageUrl);
        out.putBoolean(STATE_FROM_APP, fromOtherApp);
        out.putBoolean(STATE_CALL_CARD, callCard != null);
    }

    /**
     * Re-created by Android (not a new link): the page she had is opened again, judged again, and
     * the link that first opened the screen is not run a second time.
     */
    private void restore(Bundle state) {
        fromOtherApp = state.getBoolean(STATE_FROM_APP);
        String page = state.getString(STATE_PAGE);
        WebRules.Call call = page != null || !state.getBoolean(STATE_CALL_CARD) ? WebRules.Call.NONE : callState();
        if (page != null) {
            open(page);
        } else if (call != WebRules.Call.NONE) {
            showBrowse();
            showCallCard(call);
        } else {
            showSearch();
        }
    }

    private boolean isUnlocked() {
        UserManager um = getSystemService(UserManager.class);
        return um == null || um.isUserUnlocked();
    }

    /**
     * A link from another app, the dev text, or the INTERNET tile (the search card). Each one
     * starts clean (first: the screen was just created): the page and its history go, so ATRÁS
     * leads back to whoever sent the link and never to an older page.
     */
    private void handleIntent(Intent i, boolean first) {
        if (!first) startClean();
        Uri data = i == null ? null : i.getData();
        if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && data != null) {
            fromOtherApp = true;
            String url = data.toString();
            WebRules.Call call = callState();
            if (call != WebRules.Call.NONE) {
                Log.i(WebShield.TAG, "link from another app during or just after a call: not opened");
                showBrowse();
                showCallCard(call);
                return;
            }
            WebHandOff.maybeSayWayBack(this);
            showBrowse();
            open(url);
            return;
        }
        fromOtherApp = false;
        String dev = i == null ? null : i.getStringExtra(EXTRA_DEV_TEXT);
        if (dev != null && !dev.trim().isEmpty() && devBuild) {
            i.removeExtra(EXTRA_DEV_TEXT);
            submit(dev.trim());
            return;
        }
        String devCard = i == null || !devBuild ? null : i.getStringExtra(EXTRA_DEV_CALL_CARD);
        if (devCard != null) {
            showBrowse();
            showCallCard("now".equals(devCard) ? WebRules.Call.NOW : WebRules.Call.JUST_ENDED);
            return;
        }
        showSearch();
    }

    /** Drops the page, its history, any card and any half-typed text. */
    private void startClean() {
        listener.destroy();
        clearCard();
        destroyWeb(web);
        web = null;
        pageUrl = null;
        droppedUrl = null;
        loading = false;
        fromOtherApp = false;
        if (field != null) field.setText("");
    }

    // =============================================================================================
    // States
    // =============================================================================================

    /** The search card: TOCA Y HABLA, ESCRIBIR, and back to the page (or home). */
    private void showSearch() {
        listener.destroy();
        hideKeyboard();
        mode = WebRules.Screen.SEARCH;
        setTitle(getString(R.string.web_search), null);
        clearCard();
        if (web != null) web.setVisibility(View.INVISIBLE);
        if (field != null) ((View) field.getParent()).setVisibility(View.GONE);
        keys.setLayoutParams(WebSearchViews.keysBelowBox(this));
        box.setVisibility(View.VISIBLE);
        WebSearchViews.Card sc = WebSearchViews.searchCard(this);
        card = sc.view;
        searchMessage = sc.message;
        box.addView(card, WebSearchViews.matchParent());
        keys.removeAllViews();
        talkKey = Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY, R.drawable.ic_mic, getString(R.string.ask_talk), null,
                this::onTalk);
        keys.addView(talkKey, WebSearchViews.keyParams(this, Key.Size.PRIMARY, 0));
        keys.addView(Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY, R.drawable.ic_keyboard,
                getString(R.string.web_type), null, this::showTyping),
                WebSearchViews.keyParams(this, Key.Size.SECONDARY, Ui.gapPx(this)));
        addBottomKey();
        changed();
    }

    /** VOLVER A LA PÁGINA when a page is open, else VOLVER AL INICIO. */
    private void addBottomKey() {
        if (pageUrl != null && web != null) {
            Key back = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY, R.drawable.ic_arrow_back,
                    getString(R.string.web_back_to_page), null, this::showBrowse);
            keys.addView(back, WebSearchViews.keyParams(this, Key.Size.SECONDARY, Ui.gapPx(this)));
        } else {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, 80, 72));
            lp.topMargin = Ui.gapPx(this);
            keys.addView(Ui.buildHomeButton(this), lp);
        }
    }

    /** The field, BUSCAR ESTO and VOLVER, above her keyboard. */
    private void showTyping() {
        listener.destroy();
        mode = WebRules.Screen.TYPING;
        setTitle(getString(R.string.web_type), null);
        box.setVisibility(View.GONE);
        if (field == null) {
            field = WebSearchViews.field(this, this::submitTyped);
            FrameLayout guard = new WebToolbarGuard(this);
            guard.addView(field, WebSearchViews.matchParent());
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, FIELD_DP));
            content.addView(guard, 0, flp);
        }
        field.setVisibility(View.VISIBLE);
        ((View) field.getParent()).setVisibility(View.VISIBLE);
        keys.removeAllViews();
        keys.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1f));
        keys.addView(Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY, R.drawable.ic_search,
                getString(R.string.web_search_this), null, this::submitTyped),
                WebSearchViews.keyParams(this, Key.Size.PRIMARY, 0));
        keys.addView(Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY, R.drawable.ic_arrow_back,
                getString(R.string.web_leave_typing), null, this::showSearch),
                WebSearchViews.keyParams(this, Key.Size.SECONDARY, Ui.gapPx(this)));
        // The keys take the room the page had: they sit right above the keyboard.
        keys.setLayoutParams(WebSearchViews.weighted(this));
        field.requestFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) handler.post(() -> imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT));
        changed();
    }

    /** The page, SUBIR / BAJAR, ATRÁS / BUSCAR and VOLVER AL INICIO. */
    private void showBrowse() {
        listener.destroy();
        hideKeyboard();
        mode = WebRules.Screen.BROWSE;
        if (field != null) ((View) field.getParent()).setVisibility(View.GONE);
        keys.setLayoutParams(WebSearchViews.keysBelowBox(this));
        box.setVisibility(View.VISIBLE);
        clearCard();
        ensureWeb();
        web.setVisibility(View.VISIBLE);
        setTitle(WebSearchViews.titleFor(this, pageUrl), loading ? getString(R.string.web_loading) : null);
        keys.removeAllViews();
        pageKeys.setKeyboardUp(keyboardUp);
        pageKeys.addTo(keys, this::back, this::showSearch);
        pageKeys.onNewPage();
        changed();
    }

    /** Her keyboard over a page (a search box, a form): the half rows give the page their room. */
    private void onKeyboard(boolean shown) {
        keyboardUp = shown;
        if (mode == WebRules.Screen.BROWSE) pageKeys.setKeyboardUp(shown);
    }

    /** Before the first unlock: the offline card and the home key only. */
    private void showLocked() {
        mode = WebRules.Screen.BROWSE;
        setTitle(getString(R.string.web_default_title), null);
        card = WebCard.build(this, new WebCard.Text(R.drawable.ic_wifi_off, R.string.web_offline_1,
                R.string.web_offline_2, R.string.web_offline_s1, R.string.web_offline_s2), () -> {
                    if (isUnlocked()) recreate();
                });
        box.addView(card, WebSearchViews.matchParent());
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 80, 72));
        keys.addView(Ui.buildHomeButton(this), hlp);
    }

    private void changed() {
        GuardedRoot.lock(this, Ui.LOCK_AFTER_REBUILD_MS);
    }

    // =============================================================================================
    // The page
    // =============================================================================================

    private void ensureWeb() {
        if (web != null) return;
        web = shield.build(this);
        web.setOnScrollChangeListener((v, x, y, oldX, oldY) -> pageKeys.onScrolled());
        box.addView(web, 0, WebSearchViews.matchParent());
    }

    /** Opens an address through the one verdict (WebShield.open). */
    private void open(String url) {
        ensureWeb();
        if (mode != WebRules.Screen.BROWSE) showBrowse();
        shield.open(web, url);
    }

    /** ATRÁS (WebRules.back): page history, then the sending app for a link, else the search card. */
    private void back() {
        boolean hasWeb = web != null;
        switch (WebRules.back(mode, card != null, hasWeb, pageUrl != null, hasWeb && web.canGoBack(), fromOtherApp)) {
            case TO_SEARCH:
                showSearch();
                return;
            case TO_PAGE:
                showBrowse();
                return;
            case CLOSE:
                finish();
                return;
            case UNCOVER_PAGE:
                clearCard();
                web.setVisibility(View.VISIBLE);
                setTitle(WebSearchViews.titleFor(this, pageUrl), null);
                return;
            case HISTORY:
                web.goBack();
                return;
        }
    }

    @Override
    public void onLoading(String url) {
        loading = true;
        if (mode == WebRules.Screen.BROWSE && card == null) {
            setTitle(WebSearchViews.titleFor(this, url), getString(R.string.web_loading));
        }
    }

    @Override
    public void onLoaded(String url) {
        loading = false;
        // The blank page that replaced a bank page is in: the next bank page is a new one to watch.
        if (url != null && url.startsWith("about:")) droppedUrl = null;
        // A refused address also «finishes» (stopped): it never becomes the page to go back to.
        boolean real = url != null && !url.startsWith("about:") && !url.equals(droppedUrl)
                && WebRules.judge(url, WebRules.Call.NONE, WebShield.blockedHosts(), devBuild) == WebRules.Verdict.LOAD;
        if (real) pageUrl = url;
        if (mode == WebRules.Screen.BROWSE && card == null) {
            setTitle(WebSearchViews.titleFor(this, url), null);
            pageKeys.onNewPage();
        }
    }

    @Override
    public void onOffline() {
        loading = false;
        showCardText(new WebCard.Text(R.drawable.ic_wifi_off, R.string.web_offline_1, R.string.web_offline_2,
                R.string.web_offline_s1, R.string.web_offline_s2), this::retry);
    }

    @Override
    public void onDangerous() {
        loading = false;
        showCardText(new WebCard.Text(R.drawable.ic_warning, R.string.web_danger_1, R.string.web_danger_2,
                R.string.web_danger_s1, R.string.web_danger_s2), null);
    }

    @Override
    public void onRefused(WebRules.Verdict verdict, String url) {
        loading = false;
        Log.i(WebShield.TAG, "refused " + verdict + " " + WebRules.host(url));
        if (web != null) web.stopLoading();
        showCard(verdict, url);
    }

    /**
     * A frame of the page was refused: the page that embeds it goes like a bank page in a call
     * (about:blank, no page to uncover or reopen), so ATRÁS never brings it back; then its card.
     */
    @Override
    public void onFrameRefused(WebRules.Verdict verdict, String url) {
        pageUrl = null;
        onRefused(verdict, url); // stops the page and shows the card
        if (web == null) return;
        droppedUrl = web.getUrl();
        web.loadUrl("about:blank"); // after the stop, which would cancel it
    }

    /** The page's renderer died (crash or memory): drop this WebView, offer to open it again. */
    @Override
    public void onRendererGone(WebView dead) {
        if (dead != web) {
            destroyWeb(dead);
            return;
        }
        destroyWeb(web);
        web = null;
        loading = false;
        if (mode != WebRules.Screen.BROWSE) return;
        showCardText(new WebCard.Text(R.drawable.ic_error, R.string.web_crash_1, R.string.web_crash_2,
                R.string.web_crash_s1, R.string.web_crash_s2), this::retry);
    }

    private void retry() {
        clearCard();
        ensureWeb();
        web.setVisibility(View.VISIBLE);
        if (pageUrl != null) shield.open(web, pageUrl);
        else showSearch();
    }

    private void destroyWeb(WebView w) {
        if (w == null) return;
        shield.retire(w);
        if (w.getParent() instanceof FrameLayout) ((FrameLayout) w.getParent()).removeView(w);
        try {
            w.stopLoading();
            w.destroy();
        } catch (RuntimeException e) {
            Log.w(WebShield.TAG, "destroy failed: " + e.getClass().getSimpleName());
        }
    }

    // =============================================================================================
    // Cards
    // =============================================================================================

    private void showCard(WebRules.Verdict v, String url) {
        if (v == WebRules.Verdict.IN_CALL || v == WebRules.Verdict.AFTER_CALL) {
            showCallCard(v == WebRules.Verdict.IN_CALL ? WebRules.Call.NOW : WebRules.Call.JUST_ENDED);
            return;
        }
        showCardText(WebCard.refused(v), null);
    }

    /** The call card for the call now or just ended (WebCard.call). */
    private void showCallCard(WebRules.Call call) {
        showCardText(WebCard.call(call == WebRules.Call.NOW), null);
        callCard = call;
    }

    private void showCardText(WebCard.Text text, Runnable retry) {
        if (mode != WebRules.Screen.BROWSE) showBrowse();
        clearCard();
        card = WebCard.build(this, text, retry);
        box.addView(card, WebSearchViews.matchParent());
        pageKeys.setCardShown(true);
        if (web != null) web.setVisibility(View.INVISIBLE);
        setTitle(getString(R.string.web_default_title), null);
        Ui.crossfadeIn(card);
        GuardedRoot.lock(this, Ui.LOCK_AFTER_REBUILD_MS);
        CharSequence spoken = card.getContentDescription();
        if (spoken != null) speakCard(spoken.toString());
    }

    /**
     * Reads a card aloud only while this screen is in front: from behind (a page that crashed or
     * redirected while she was elsewhere) it waits until she comes back. Never into a call: the
     * other side would hear it, and she would not.
     */
    private void speakCard(String spoken) {
        pendingSpoken = null;
        if (!resumed) {
            pendingSpoken = spoken;
            return;
        }
        if (!WebCalls.now(this)) VoiceSpeaker.speak(this, spoken);
    }

    private void clearCard() {
        if (card != null) box.removeView(card);
        card = null;
        callCard = null;
        pendingSpoken = null;
        searchMessage = null;
        pageKeys.setCardShown(false);
    }

    private void say(String text) {
        if (searchMessage != null) searchMessage.setText(text);
        VoiceSpeaker.speak(this, text);
    }

    // =============================================================================================
    // Speaking and typing
    // =============================================================================================

    private void onTalk() {
        if (listener.isListening()) {
            listener.finish();
            return;
        }
        VoiceSpeaker.stop(); // never listen to ourselves
        if (!listener.start()) {
            say(getString(R.string.web_no_mic));
            return;
        }
        if (talkKey != null) talkKey.setSelected(true);
        if (searchMessage != null) searchMessage.setText(R.string.ask_listening);
    }

    private final class Heard implements AskListener.Callback {
        @Override
        public void onPartial(String text) {
            if (searchMessage == null) return;
            String t = text.length() > PARTIAL_MAX_CHARS ? "…" + text.substring(text.length() - PARTIAL_MAX_CHARS) : text;
            searchMessage.setText("«" + t + "»");
        }

        @Override
        public void onHeard(List<String> guesses) {
            if (talkKey != null) talkKey.setSelected(false);
            // A guess that names a curated site wins; otherwise the best guess is searched.
            for (String g : guesses) {
                if (WebRules.addressFor(g) != null) {
                    submit(g);
                    return;
                }
            }
            submit(guesses.get(0));
        }

        @Override
        public void onNotHeard() {
            if (talkKey != null) talkKey.setSelected(false);
            say(getString(R.string.ask_not_heard));
        }

        @Override
        public void onUnavailable() {
            if (talkKey != null) talkKey.setSelected(false);
            say(getString(R.string.web_no_mic));
        }
    }

    private void submitTyped() {
        String text = field == null ? "" : field.getText().toString().trim();
        if (text.isEmpty()) {
            VoiceSpeaker.speak(this, getString(R.string.web_field_hint));
            return;
        }
        field.setText("");
        submit(text);
    }

    /** A curated site she named opens; anything else is searched. */
    private void submit(String said) {
        String address = WebRules.addressFor(said);
        open(address != null ? address : WebRules.searchUrl(said));
    }

    private void hideKeyboard() {
        if (field == null) return;
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
        field.clearFocus();
    }

    // =============================================================================================
    // Title
    // =============================================================================================

    private void setTitle(String title, String subtitle) {
        TitleBar bar = TitleBar.find(this);
        if (bar == null) return;
        bar.setTitle(title);
        bar.setSubtitle(subtitle);
        bar.refresh(null); // its spoken «Estás en …» follows the new title
    }

    // =============================================================================================
    // Calls
    // =============================================================================================

    /** In a call, less than 2 minutes after one, or neither (thread-safe). */
    @Override
    public WebRules.Call callState() {
        return WebCalls.state(this);
    }

    @Override
    public boolean devBuild() {
        return devBuild;
    }

    /**
     * During a call or in the 2 minutes after it a bank page goes away (also on coming back, and while
     * hidden if a call is seen then). A call card follows the call both ways (WebRules.callCardChange).
     */
    private void checkCall() {
        WebRules.Call call = WebCalls.state(this);
        if (call != WebRules.Call.NONE) dropBankPage(call);
        WebRules.Call change = WebRules.callCardChange(callCard, call);
        if (change != null) showCallCard(change);
    }

    private void dropBankPage(WebRules.Call call) {
        String url = web == null ? null : web.getUrl();
        String host = url == null || url.equals(droppedUrl) ? null : WebRules.host(url);
        // A bank page, or any page with a bank or payment site in a frame (WebShield.hasBankFrame).
        if (host == null || !(WebRules.isBankOrPayment(host) || shield.hasBankFrame(web))) return;
        // The page goes, not just under the card: ATRÁS never brings it back in the window (going
        // back in history is judged again by WebShield).
        droppedUrl = url;
        web.stopLoading();
        web.loadUrl("about:blank");
        pageUrl = null;
        if (mode == WebRules.Screen.BROWSE) {
            showCallCard(call);
        } else if (mode == WebRules.Screen.SEARCH) {
            showSearch(); // its bottom key no longer offers the page
        }
    }

    // =============================================================================================
    // Leaving this screen: only WhatsApp for her contacts, and our own screens
    // =============================================================================================

    @Override
    public void onWhatsApp(String url, boolean herTap) {
        if (!herTap) {
            // A page sending her into WhatsApp by itself: nothing opens.
            Log.i(WebShield.TAG, "WhatsApp link without her tap: not opened");
            showCard(WebRules.Verdict.OTHER_APP, url);
            return;
        }
        String number = WebHandOff.contactNumber(this, url);
        if (number == null) {
            showCardText(new WebCard.Text(R.drawable.ic_person, R.string.web_contact_1, R.string.web_contact_2,
                    R.string.web_no_open), null);
            return;
        }
        Intent i = WebHandOff.chat(number);
        handingOff = true;
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(WebShield.TAG, "WhatsApp did not open: " + e.getClass().getSimpleName());
            showCard(WebRules.Verdict.OTHER_APP, url);
        } finally {
            handingOff = false;
        }
    }

    /**
     * The activity-level gate for starts from this screen, ours or the page's: only our own screens
     * and the WhatsApp hand-off pass. A view can start screens around it (a text field's text
     * actions, smart-selection actions), so WebToolbarGuard's toolbar filter is the first gate.
     */
    @Override
    public void startActivityForResult(Intent intent, int requestCode, Bundle options) {
        if (!mayLaunch(intent)) {
            refuseLaunch(intent == null ? "null" : intent.getAction());
            return;
        }
        super.startActivityForResult(intent, requestCode, options);
    }

    @Override
    public boolean startActivityIfNeeded(Intent intent, int requestCode, Bundle options) {
        if (!mayLaunch(intent)) {
            refuseLaunch(intent == null ? "null" : intent.getAction());
            return false;
        }
        return super.startActivityIfNeeded(intent, requestCode, options);
    }

    @Override
    public void startActivities(Intent[] intents, Bundle options) {
        refuseLaunch("several screens");
    }

    /** Pending intents (smart-selection actions and the like) name another app's screen: never. */
    @Override
    public void startIntentSenderForResult(IntentSender intent, int requestCode, Intent fillInIntent,
                                           int flagsMask, int flagsValues, int extraFlags, Bundle options) {
        refuseLaunch("pending intent");
    }

    private void refuseLaunch(String what) {
        Log.w(WebShield.TAG, "launch refused: " + what);
        handler.post(() -> showCard(WebRules.Verdict.OTHER_APP, null));
    }

    private boolean mayLaunch(Intent intent) {
        if (intent == null) return false;
        ComponentName c = intent.getComponent();
        if (c != null && getPackageName().equals(c.getPackageName())) return true;
        return handingOff && WebHandOff.WHATSAPP.equals(intent.getPackage()) && c == null;
    }

    @Override
    public void onActionModeStarted(ActionMode mode) {
        WebToolbarGuard.strip(mode.getMenu());
        super.onActionModeStarted(mode);
    }

    // =============================================================================================
    // Lifecycle
    // =============================================================================================

    @Override
    protected void onStart() {
        super.onStart();
        ON_SCREEN.incrementAndGet();
        // Coming back: a bank page left open is checked against the call window first.
        callWatch.setPolling(true);
    }

    @Override
    protected void onStop() {
        callWatch.setPolling(false);
        ON_SCREEN.decrementAndGet();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (web != null) web.onResume();
        String spoken = pendingSpoken;
        pendingSpoken = null;
        if (spoken != null && card != null && !WebCalls.now(this)) VoiceSpeaker.speak(this, spoken);
    }

    /** Leaving (HOME, a call): the page's sound stops and her voice turn ends. */
    @Override
    protected void onPause() {
        resumed = false;
        listener.destroy();
        if (talkKey != null) talkKey.setSelected(false);
        hideKeyboard();
        if (web != null) {
            web.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause();});", null);
            web.onPause();
        }
        if (!StatusCenter.isInCall(this) || !VoiceSpeaker.isSpeaking()) VoiceSpeaker.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        callWatch.stop();
        handler.removeCallbacksAndMessages(null);
        if (listener != null) listener.destroy();
        destroyWeb(web);
        web = null;
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }
}
