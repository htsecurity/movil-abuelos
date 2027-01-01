package org.abueloos.os;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.List;

/**
 * Aviso (§6.10): one notice at a time on a fixed screen, zero scroll.
 * Title «AVISO» with «1 DE 3» under it; one amber card (missed call or SMS); then «LLAMAR A PACO»,
 * «YA LO HE VISTO» and «VOLVER AL INICIO». The SMS text is cut into pages that fit the card and
 * read aloud page by page (ANTERIOR / VER MÁS inside the card). Unknown senders get a shield, the
 * number 3-3-3 and a warning, and never a key that calls them: an unknown SMS offers a call to
 * family face 1 instead, an unknown missed call no call key at all. Opening a notice stamps it as
 * seen (it then expires within 2 h, D13). YA LO HE VISTO shows «AVISO QUITADO» for 800 ms with
 * touches locked, then the next notice. Its own reading waits for the voice to finish (up to 3 s),
 * and stops when she leaves the screen or a call starts (D22).
 * A WhatsApp shows who wrote, never the text, and its key opens WhatsApp (from someone she does not
 * know: no such key, a call to family face 1 like an unknown SMS).
 * A card of her agenda (docs/AGENDA.md) shows when, what and where, has no call key, and is read
 * aloud when opened; opening it stops its own voice and ends it within 30 min.
 */
public final class NoticeActivity extends Activity {
    private static final int ICON_DP = ScreenRules.EVENT_ICON;
    private static final int SPEAKER_DP = 32;
    /**
     * «el 30 de septiembre de 2025, a las cuatro menos veinticuatro de la madrugada» (a message the
     * network delivered days late) needs three lines at 360 even at the 20 sp floor.
     */
    private static final int WHEN_MAX_LINES = 3;
    private static final int TINY_CARD_SIDE_DP = 4;
    private static final int CARD_PAD_DP = 16;
    private static final int CARD_PAD_TIGHT_DP = 12;
    // The row of the shield on the tight card: icon, warning, page count.
    private static final int KICKER_GAP_DP = 4;
    private static final float KICKER_FLOOR_SP = 16f;
    private static final int PAGE_COUNT_DP = 58;
    /** An agenda title may take this many lines of the hero type. */
    private static final int EVENT_TITLE_LINES = 3;
    private static final int EVENT_PLACE_LINES = 2;
    private static final float NUMBER_SP = 36f;
    private static final float NUMBER_COMPACT_SP = 32f;
    private static final float NUMBER_FLOOR_SP = 24f;
    private static final float NUMBER_TIGHT_FLOOR_SP = 16f;
    /** The notice's own reading waits this long at most for another sentence («Aviso quitado.») to end. */
    private static final long QUIET_WAIT_MAX_MS = 3_000L;
    private static final long QUIET_POLL_MS = 250L;
    /** After AVISO QUITADO, while a call rings and its screen is not up yet, check again this often. */
    private static final long RINGING_RETRY_MS = 300L;

    private static volatile int resumedCount = 0;
    /** The notice in front is an appointment (read by the family's orders on their own thread). */
    private static volatile boolean eventInFront = false;

    private String currentId = "";
    private String readId = "";
    private NoticeCenter.NoticeItem item;
    private boolean unknown;
    private String who = "";
    private boolean receiverOn = false;
    private boolean resumed = false;
    /** The voice is reading this screen's notice (not a sheet's sentence, not a call). */
    private boolean ownSpeech = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable waitingSpeech;
    /**
     * Closes AVISO QUITADO: only a screen still in front may show, stamp as seen and read the next
     * notice. A ringing call whose screen is not up yet will cover this one: wait for it (onResume
     * draws the next notice when she comes back) or for the ringing to end.
     */
    private final Runnable renderAfterSheet = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(this);
            if (!resumed || isFinishing()) return;
            if (callRinging()) {
                handler.postDelayed(this, RINGING_RETRY_MS);
                return;
            }
            render();
        }
    };

    /** The keys and the card of a text message for this screen. */
    private ScreenRules.Sms size;

    // SMS paging
    private TextView body;
    private TextView pageCaption;
    private TextView warning;
    private PagerBar pager;
    private String bodyText = "";
    /** null until the text is laid out, and when it has no room: then all of it is only read. */
    private SmsPages pages;
    private int pagedWidth = -1;
    private int pagedHeight = -1;

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            onNoticesChanged();
        }
    };

    /** True while the Aviso screen is in front (arrival then only chimes, the voice may be reading). */
    static boolean isShowing() {
        return resumedCount > 0;
    }

    /** True while this screen reads her an appointment aloud. */
    static boolean isTellingEvent() {
        return isShowing() && eventInFront && VoiceSpeaker.isSpeaking();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.onBack(this, this::finish);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumedCount++;
        resumed = true;
        if (!receiverOn) {
            IntentFilter f = new IntentFilter(NoticeCenter.ACTION_NOTICES_CHANGED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(changes, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(changes, f);
            }
            receiverOn = true;
        }
        if (Sheet.showing(this) == null) render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumedCount = Math.max(0, resumedCount - 1);
        resumed = false;
        if (waitingSpeech != null) readId = ""; // not read yet: read it when she comes back
        cancelWaitingSpeech();
        handler.removeCallbacks(renderAfterSheet);
        if (pager != null) pager.stopReading();
        // stopReading does not cut the current sentence: never read on over a call or after she left (D22).
        if (ownSpeech && (isFinishing() || (StatusCenter.isInCall(this) && !callSpokeOverUs(this)))) {
            VoiceSpeaker.stop();
            ownSpeech = false;
        }
        if (receiverOn) {
            try {
                unregisterReceiver(changes);
            } catch (RuntimeException ignored) {
                // already gone with the activity
            }
            receiverOn = false;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }

    /**
     * The ringing call's own sentence («Llamada de Paco. Conectando en manos libres.», auto-answer
     * contacts) was spoken just before this pause and already cut the reading: stopping now would
     * cut that sentence instead.
     */
    private static boolean callSpokeOverUs(Context c) {
        android.telecom.Call call = AbueloInCallService.currentCall();
        if (call == null || call.getState() != android.telecom.Call.STATE_RINGING) return false;
        AbueloStore.ContactItem contact = AbueloStore.findContactByNumber(c, AbueloInCallService.callerNumber(call));
        return contact != null && contact.autoAnswer;
    }

    /** Asks the phone state too: it knows of a ringing call before the in-call service is bound and told. */
    @SuppressWarnings({"MissingPermission", "deprecation"})
    private boolean callRinging() {
        android.telecom.Call call = AbueloInCallService.currentCall();
        if (call != null && call.getState() == android.telecom.Call.STATE_RINGING) return true;
        try {
            TelephonyManager tel = getSystemService(TelephonyManager.class);
            if (tel == null) return false;
            int state = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? tel.getCallStateForSubscription() : tel.getCallState();
            return state == TelephonyManager.CALL_STATE_RINGING;
        } catch (RuntimeException e) {
            return false; // no phone permission: the in-call service's view is all there is
        }
    }

    // --- which notice -----------------------------------------------------------------------------

    /** Shows the notice already open if it is still pending, else the newest one; none left: closes. */
    private void render() {
        List<NoticeCenter.NoticeItem> list = NoticeCenter.pendingNotices(this);
        if (list.isEmpty()) {
            finish();
            return;
        }
        int pos = indexOf(list, currentId);
        if (pos < 0) pos = 0;
        item = list.get(pos);
        eventInFront = item.isEvent();
        currentId = item.id;
        NoticeCenter.markSeen(this, item.id);
        unknown = NoticeCenter.isUnknownSender(this, item);
        who = NoticeCenter.senderLabel(this, item);
        build();
        updateCount(list);
    }

    /** A new notice arrived or one went away: keep the open one in place, only the count changes. */
    private void onNoticesChanged() {
        if (Sheet.showing(this) != null) return;
        List<NoticeCenter.NoticeItem> list = NoticeCenter.pendingNotices(this);
        if (indexOf(list, currentId) < 0) {
            render();
        } else {
            updateCount(list);
        }
    }

    private void updateCount(List<NoticeCenter.NoticeItem> list) {
        TitleBar bar = TitleBar.find(this);
        if (bar == null) return;
        int pos = indexOf(list, currentId);
        bar.setSubtitle(list.size() > 1 && pos >= 0 ? getString(R.string.kit_count_of, pos + 1, list.size()) : null);
    }

    private static int indexOf(List<NoticeCenter.NoticeItem> list, String id) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    // --- screen -----------------------------------------------------------------------------------

    private void build() {
        body = null;
        pageCaption = null;
        warning = null;
        pager = null;
        pages = null;
        pagedWidth = -1;
        pagedHeight = -1;

        LinearLayout content = Ui.screen(this, getString(R.string.notice_title), false);
        ScreenRules rules = Ui.rules(this);
        size = rules.sms(unknown);
        boolean sms = item.isSms();
        int gap = Ui.dp(this, sms ? size.gap : rules.gap);
        int key = Ui.dp(this, sms ? size.key : rules.navKey());

        content.addView(buildCard(), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        // An agenda card never offers a call: its card takes the key's place instead of a blank gap.
        if (!item.isEvent()) content.addView(buildCallKey(), keyParams(Ui.dp(this, sms ? size.call : rules.hangUpKey()), gap));
        Key seen = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY, R.drawable.ic_check,
                getString(R.string.notice_seen), null, this::dismissCurrent);
        content.addView(seen, keyParams(key, gap));
        content.addView(Ui.buildHomeButton(this), keyParams(key, gap));

        if (item.isMissedCall()) readOnce(callSentence());
        if (item.isWhatsApp()) readOnce(whatsAppSentence());
        if (item.isEvent()) readOnce(eventSentence());
    }

    private LinearLayout.LayoutParams keyParams(int height, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height);
        lp.topMargin = topMargin;
        return lp;
    }

    private boolean compactSms() {
        return item.isSms() && size.tight;
    }

    private LinearLayout buildCard() {
        if (item.isEvent()) return buildEventCard();
        LinearLayout card = cardShell();
        int pad = Ui.dp(this, CARD_PAD_DP, CARD_PAD_TIGHT_DP);
        boolean shortCard = compactSms();
        boolean shortNumber = compactNumber();
        int inner = shortCard || shortNumber ? Ui.dp(this, ScreenRules.SMS_INNER) : Ui.dp(this, 8, 6);
        if (shortCard || shortNumber) card.setPadding(pad, Ui.dp(this, ScreenRules.SMS_PAD), pad, Ui.dp(this, ScreenRules.SMS_PAD));
        // On the tight SMS card every row has the height ScreenRules counts with.
        boolean kicker = !shortCard || size.kicker;
        if (kicker) card.addView(buildKickerRow(), shortCard ? row(ScreenRules.SMS_KICKER, 0) : matchWrap(0));
        if (!shortNumber) {
            card.addView(buildHero(), shortCard ? row(ScreenRules.SMS_NAME, kicker ? inner : 0) : matchWrap(inner));
        }

        if (shortCard || shortNumber) {
            // For an unfamiliar number, put the page by the shield and the time by the number.
            java.util.Calendar date = java.util.Calendar.getInstance();
            date.setTimeInMillis(item.timestampMs);
            String day = SpokenTime.relativeDay(date, java.util.Calendar.getInstance());
            if (day.length() > 6) day = new java.text.SimpleDateFormat("dd/MM/yy", Language.locale()).format(date.getTime());
            LinearLayout stamp = new LinearLayout(this);
            stamp.setGravity(Gravity.CENTER_VERTICAL);
            TextView when = Ui.autoText(this, day + " " + item.timeHm(), Ui.Type.MICRO, R.color.attention_ink, 1, 16);
            if (shortNumber) {
                when.setGravity(Gravity.END);
                stamp.addView(buildHero(), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.45f));
                stamp.addView(when, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                stamp.addView(when, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                pageCaption = Ui.autoText(this, "", Ui.Type.MICRO, R.color.attention_ink, 1, 16);
                pageCaption.setGravity(Gravity.END);
                stamp.addView(pageCaption, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            card.addView(stamp, shortCard
                    ? row(shortNumber ? ScreenRules.SMS_NAME : ScreenRules.SMS_STAMP, inner) : matchWrap(inner));
        } else {
            TextView when = Ui.autoText(this, SpokenTime.whenPhrase(item.timestampMs), Ui.Type.CAPTION,
                    R.color.attention_ink, WHEN_MAX_LINES);
            card.addView(when, matchWrap(inner));
        }

        if (item.isSms()) {
            body = Ui.text(this, "", shortCard ? Ui.Type.CAPTION : Ui.Type.BODY, R.color.ink);
            body.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
            body.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
            body.setGravity(Gravity.TOP | Gravity.START);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            blp.topMargin = inner;
            card.addView(body, blp);
            bodyText = item.body;
            body.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.post(this::paginate));
        } else {
            card.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1f));
        }

        if (unknown) {
            warning = Ui.autoText(this, warningText(), Ui.Type.CAPTION, R.color.attention_ink, 3);
            card.addView(warning, matchWrap(inner));
        }

        if (item.isSms()) {
            if (!shortCard) {
                pageCaption = Ui.text(this, "", Ui.Type.CAPTION, R.color.attention_ink);
                pageCaption.setMaxLines(1);
                card.addView(pageCaption, matchWrap(inner));
            }
            pageCaption.setVisibility(View.INVISIBLE);
            pager = new PagerBar(this, true, this::showPage);
            pager.setVisibility(View.INVISIBLE);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, size.pager));
            plp.topMargin = inner;
            if (Ui.isTiny(this)) {
                // «ANTERIOR» does not fit a half key inside the card's side padding: the keys reach
                // TINY_CARD_SIDE_DP from the card's edge, the text keeps its padding.
                int out = Math.max(0, pad - Ui.dp(this, TINY_CARD_SIDE_DP));
                plp.leftMargin = -out;
                plp.rightMargin = -out;
                card.setClipToPadding(false);
            }
            card.addView(pager, plp);
        }

        Ui.onRakuTap(card, this::repeatAloud);
        Ui.setDescription(card, item.isMissedCall() ? callSentence()
                : item.isWhatsApp() ? whatsAppSentence() : wholeSmsSpoken());
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return card;
    }

    /** The amber card itself (attention colours, edge, rounded, padded). */
    private LinearLayout cardShell() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.attention_bg));
        bg.setStroke(Ui.dp(this, Ui.EDGE_DP), getColor(R.color.attention_edge));
        bg.setCornerRadius(Ui.dp(this, Ui.RADIUS_KEY_DP));
        card.setBackground(bg);
        int pad = Ui.dp(this, CARD_PAD_DP, CARD_PAD_TIGHT_DP);
        card.setPadding(pad, pad, pad, pad);
        return card;
    }

    /** Her agenda: when («MAÑANA 10:00»), what (up to 3 lines), where. Tapping it reads it again. */
    private LinearLayout buildEventCard() {
        LinearLayout card = cardShell();
        int inner = Ui.dp(this, 8, 6);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, ICON_DP));
        row.addView(iconView(R.drawable.ic_event, ICON_DP), new LinearLayout.LayoutParams(Ui.dp(this, ICON_DP), Ui.dp(this, ICON_DP)));
        String kicker = EventSayings.kickerOf(item.eventDate, item.eventTime, java.time.ZonedDateTime.now());
        TextView k = Ui.autoText(this, kicker, Ui.Type.BODY, R.color.attention_ink, 2, Ui.Type.CAPTION.regularSp);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        klp.setMarginStart(Ui.dp(this, 12));
        row.addView(k, klp);
        if (!Ui.isTiny(this)) {
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, SPEAKER_DP), Ui.dp(this, SPEAKER_DP));
            slp.setMarginStart(Ui.dp(this, 8));
            row.addView(iconView(R.drawable.ic_volume_up, SPEAKER_DP), slp);
        }
        card.addView(row, matchWrap(0));
        TextView what = Ui.text(this, item.senderName, Ui.Type.HERO, R.color.ink);
        what.setMaxLines(EVENT_TITLE_LINES);
        int most = Math.round(Ui.textPx(this, Ui.rules(this).eventTitleSp(), false));
        int least = Math.round(Ui.textPx(this, Ui.Type.HERO.floorSp, false));
        what.setTextSize(TypedValue.COMPLEX_UNIT_PX, most);
        if (least < most) what.setAutoSizeTextTypeUniformWithConfiguration(least, most, 1, TypedValue.COMPLEX_UNIT_PX);
        what.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(what, matchWrap(inner));
        if (!item.body.trim().isEmpty()) {
            card.addView(Ui.autoText(this, getString(R.string.agenda_place, item.body), Ui.Type.BODY, R.color.ink,
                    EVENT_PLACE_LINES), matchWrap(inner));
        }
        card.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1f));
        Ui.onRakuTap(card, this::repeatAloud);
        Ui.setDescription(card, eventSentence());
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return card;
    }

    private String eventSentence() {
        return EventSayings.sayingOf(item.senderName, item.body, item.eventDate, item.eventTime,
                java.time.ZonedDateTime.now());
    }

    private boolean compactNumber() {
        return unknown && (item.isSms() || item.isMissedCall()) && Ui.isTiny(this);
    }

    private LinearLayout buildKickerRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int iconDp = compactSms() || compactNumber() ? 28 : ICON_DP;
        row.setMinimumHeight(Ui.dp(this, iconDp));
        int iconRes = unknown ? R.drawable.ic_shield
                : (item.isMissedCall() ? R.drawable.ic_call_missed : R.drawable.ic_sms);
        row.addView(iconView(iconRes, iconDp), new LinearLayout.LayoutParams(Ui.dp(this, iconDp), Ui.dp(this, iconDp)));

        String kicker;
        if (unknown) {
            kicker = getString(R.string.notice_kicker_unknown);
        } else if (item.isMissedCall()) {
            kicker = item.count > 1 ? getString(R.string.notice_kicker_call_times, item.count)
                    : getString(R.string.notice_kicker_call);
        } else if (item.isWhatsAppGroup()) {
            kicker = getString(R.string.notice_kicker_whatsapp_group);
        } else if (item.isWhatsApp()) {
            kicker = getString(R.string.notice_kicker_whatsapp);
        } else {
            kicker = getString(R.string.notice_kicker_sms);
        }
        TextView k = compactSms() || compactNumber()
                ? Ui.autoText(this, kicker, Ui.Type.CAPTION, R.color.attention_ink, 1, KICKER_FLOOR_SP)
                : Ui.autoText(this, kicker, Ui.Type.BODY, R.color.attention_ink, 2, Ui.Type.CAPTION.regularSp);
        if (compactSms() && unknown && !kickerFits(kicker, k, iconDp)) k.setText(R.string.home_notice_unknown);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        klp.setMarginStart(Ui.dp(this, compactNumber() ? KICKER_GAP_DP : 12));
        row.addView(k, klp);
        if (compactSms() && unknown) {
            pageCaption = Ui.autoText(this, "", Ui.Type.MICRO, R.color.attention_ink, 1, 16);
            pageCaption.setGravity(Gravity.END);
            row.addView(pageCaption, new LinearLayout.LayoutParams(Ui.dp(this, PAGE_COUNT_DP), LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        // Tiny mode: no speaker hint, so «NO LO CONOCES» keeps one line and the message keeps room
        // (tapping the card still reads it).
        if (!item.isMissedCall() && !Ui.isTiny(this)) {
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, SPEAKER_DP), Ui.dp(this, SPEAKER_DP));
            slp.setMarginStart(Ui.dp(this, 8));
            row.addView(iconView(R.drawable.ic_volume_up, SPEAKER_DP), slp);
        }
        return row;
    }

    /** «NUMERO SCONOSCIUTO» beside the page count, whole at its smallest size? Never «NUMERO» alone. */
    private boolean kickerFits(String kicker, TextView view, int iconDp) {
        ScreenRules rules = Ui.rules(this);
        TextPaint paint = new TextPaint(view.getPaint());
        paint.setTextSize(Ui.textPx(this, KICKER_FLOOR_SP, false));
        int room = rules.width - 2 * rules.side - 2 * CARD_PAD_TIGHT_DP - iconDp - KICKER_GAP_DP - PAGE_COUNT_DP - 2;
        return paint.measureText(kicker) <= Ui.dp(this, room);
    }

    private TextView buildHero() {
        if (compactSms() || compactNumber()) {
            String sender = who.isEmpty() ? getString(R.string.notice_hidden_number) : who;
            if (!unknown) return Ui.nameText(this, sender, Ui.Type.LABEL, nameWidth(), ScreenRules.SMS_NAME);
            return endsWithEllipsis(Ui.autoText(this, sender, Ui.Type.LABEL, R.color.ink, 1, NUMBER_TIGHT_FLOOR_SP));
        }
        if (!unknown) {
            String name = who.isEmpty() ? getString(R.string.notice_hidden_number) : who;
            // A chat has no message text here: a long group name may take the free line.
            if (item.isWhatsApp()) return endsWithEllipsis(Ui.autoText(this, name, Ui.Type.HERO, R.color.ink, Ui.isTiny(this) ? 1 : 2));
            // Nor has a missed call. The name of a message keeps to its line (the text needs the rest), and
            // so does every name on a small phone.
            float line = Ui.Type.HERO.sp(this) * ScreenRules.LINE;
            return Ui.nameText(this, name, Ui.Type.HERO, nameWidth(), item.isSms() || Ui.isTiny(this) ? line : 2 * line);
        }
        String shown = who.isEmpty() ? getString(R.string.notice_hidden_number) : who;
        TextView t = Ui.text(this, shown, Ui.Type.HERO, R.color.ink);
        t.setMaxLines(1);
        float max = Ui.textPx(this, Ui.isCompact(this) ? NUMBER_COMPACT_SP : NUMBER_SP, false);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, max);
        t.setAutoSizeTextTypeUniformWithConfiguration(Math.round(Ui.textPx(this, NUMBER_FLOOR_SP, false)),
                Math.round(max), 1, TypedValue.COMPLEX_UNIT_PX);
        return endsWithEllipsis(t);
    }

    /** The width inside the card. */
    private int nameWidth() {
        ScreenRules rules = Ui.rules(this);
        return rules.width - 2 * rules.side - 2 * (rules.compact ? CARD_PAD_TIGHT_DP : CARD_PAD_DP);
    }

    /** A sender that does not fit says so: never cut clean, as if it were another one. */
    private static TextView endsWithEllipsis(TextView sender) {
        sender.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return sender;
    }

    private ImageView iconView(int res, int sizeDp) {
        ImageView img = new ImageView(this);
        img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        img.setImageDrawable(Ui.icon(this, res, R.color.attention_ink, sizeDp));
        return img;
    }

    /**
     * Her contacts: «LLAMAR A PACO» calls them back. An unknown SMS: «LLAMAR A PACO» calls family
     * face 1 so she can check the story. An unknown missed call: no call key at all (hidden, the
     * layout does not move).
     */
    private Key buildCallKey() {
        if (item.isWhatsApp() && !unknown) {
            Key open = Ui.key(this, Key.Kind.GO, Key.Size.SLOT_B, R.drawable.ic_sms,
                    getString(R.string.notice_open_whatsapp), null, this::openWhatsApp);
            open.setFallbackLabel(getString(R.string.notice_open_verb));
            return open;
        }
        String target = null;
        String number = null;
        boolean dismissOnCall = false;
        if (!unknown && item.isCallable()) {
            target = who;
            number = item.phone;
            dismissOnCall = true;
        } else if (unknown && !item.isMissedCall()) {
            AbueloStore.ContactItem face = familyFaceOne();
            if (face != null) {
                target = NoticeCenter.titleCase(NoticeCenter.shortFamilyName(face.name));
                number = face.phone;
            }
        }
        final String dial = number;
        final boolean dismiss = dismissOnCall;
        String label = target == null ? getString(R.string.notice_call_verb)
                : getString(R.string.notice_call_to, target.toUpperCase(Language.locale()));
        Key call = Ui.key(this, Key.Kind.GO, Key.Size.SLOT_B, R.drawable.ic_call, label, null,
                () -> callNow(dial, dismiss));
        call.allowTwoLines(); // a long name takes two lines: the key always says who it calls
        if (dial == null || target == null || target.isEmpty()) call.hide();
        return call;
    }

    /** Opens the app on its chats, with the same flags as its home button. The card has done its job. */
    private void openWhatsApp() {
        Intent app = getPackageManager().getLaunchIntentForPackage(item.whatsAppPackage());
        if (app == null) {
            Sheet.message(this, getString(R.string.home_app_missing, getString(R.string.home_whatsapp_name)));
            return;
        }
        cancelWaitingSpeech();
        ownSpeech = false;
        VoiceSpeaker.stop();
        try {
            startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            Sheet.message(this, getString(R.string.home_app_missing, getString(R.string.home_whatsapp_name)));
            return;
        }
        NoticeCenter.dismissNotice(this, item.id);
        finish();
    }

    private AbueloStore.ContactItem familyFaceOne() {
        for (AbueloStore.ContactItem c : AbueloStore.contacts(this)) {
            if (c.phone != null && !c.phone.trim().isEmpty()) return c;
        }
        return null;
    }

    private void callNow(String number, boolean dismiss) {
        if (number == null) return;
        if (StatusCenter.isInCall(this)) {
            // Dialling now would put the call she is on hold: say why instead (a direct answer, D22).
            VoiceSpeaker.speak(this, getString(R.string.notice_call_busy));
            return;
        }
        cancelWaitingSpeech();
        if (pager != null) pager.stopReading();
        ownSpeech = false;
        VoiceSpeaker.stop();
        if (dismiss) NoticeCenter.dismissNotice(this, item.id);
        TelecomHelper.placeDirectCall(this, number);
        finish();
    }

    private void dismissCurrent() {
        cancelWaitingSpeech();
        if (pager != null) pager.stopReading();
        ownSpeech = false; // the sheet's «Aviso quitado.» takes over the voice
        NoticeCenter.dismissNotice(this, item.id);
        // The sheet closes itself after 800 ms even if she has left (back, HOME, a call).
        Sheet.confirm(this, R.drawable.ic_check, getString(R.string.notice_dismissed), null,
                Ui.LOCK_AFTER_DISMISS_MS, renderAfterSheet);
    }

    // --- SMS pages --------------------------------------------------------------------------------

    /**
     * Cuts the text into pages of as many lines as the body box holds, with the same line breaks the
     * TextView will use (simple breaking, no hyphens). ScreenRules says which lines go on each page.
     * If fewer than two fit (an unknown SMS on a small screen), the warning moves to the end of the
     * text so the message keeps room. If not even one does, nothing is drawn and all of it is read.
     */
    private void paginate() {
        if (body == null || isFinishing()) return;
        int w = body.getWidth() - body.getPaddingLeft() - body.getPaddingRight();
        int h = body.getHeight() - body.getPaddingTop() - body.getPaddingBottom();
        if (w <= 0 || (w == pagedWidth && h == pagedHeight)) return;
        int lineHeight = body.getLineHeight();
        boolean onCard = warning != null && warning.getVisibility() == View.VISIBLE;
        // A box squeezed to nothing (tiny mode) must also make room: else the message never shows.
        if (onCard && ScreenRules.warningLeavesCard(h, lineHeight)) {
            warning.setVisibility(View.GONE);
            return; // the layout changes again and paginate runs with the larger box
        }
        pagedWidth = w;
        pagedHeight = h;
        pages = null;
        if (ScreenRules.onlyAloud(h, lineHeight)) {
            body.setText("");
            pager.setPage(0, 1);
            pager.setVisibility(View.INVISIBLE);
            pageCaption.setVisibility(View.INVISIBLE);
            startReadingOnce();
            return;
        }

        StaticLayout layout = smsLayout(bodyText, body.getPaint(), w);
        int[] lineEnds = new int[layout.getLineCount()];
        int[] lineStarts = new int[lineEnds.length + 1];
        for (int i = 0; i < lineEnds.length; i++) {
            lineEnds[i] = layout.getLineBottom(i);
            lineStarts[i + 1] = layout.getLineEnd(i);
        }
        String tail = bodyText.substring(layout.getLineStart(lineEnds.length - 1)).trim();
        boolean lonelyTail = !tail.isEmpty() && !tail.contains(" ");
        String caution = warning == null ? "" : warning.getText().toString();
        pages = SmsPages.of(bodyText, lineStarts,
                ScreenRules.smsPages(lineEnds, h, lonelyTail, warning != null && !onCard),
                this::smsIntro, caution, onCard);
        boolean several = pages.count() > 1;
        pager.setVisibility(several ? View.VISIBLE : View.INVISIBLE);
        pageCaption.setVisibility(several ? View.VISIBLE : View.INVISIBLE);
        showPage(pager.index());
        startReadingOnce();
    }

    /** The text as the body draws it, so the lines counted here are the lines she sees. */
    private static StaticLayout smsLayout(CharSequence text, TextPaint paint, int width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setUseLineSpacingFromFallbacks(true)
                .setIncludePad(false)
                .build();
    }

    /** Fit the caution as a unit. Its size must not change the message's page breaks. */
    private CharSequence warningPage(String text, int width, int height) {
        TextPaint paint = new TextPaint(body.getPaint());
        int px = ScreenRules.warningPx(Math.round(paint.getTextSize()), getResources().getDisplayMetrics().density, size -> {
            paint.setTextSize(size);
            return smsLayout(text, paint, width).getHeight() <= height;
        });
        SpannableString page = new SpannableString(text);
        page.setSpan(new AbsoluteSizeSpan(px), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        page.setSpan(new ForegroundColorSpan(getColor(R.color.attention_ink)), 0, text.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return page;
    }

    private void showPage(int index) {
        if (body == null || pages == null || pages.count() == 0) return;
        int i = pages.page(index);
        String text = pages.shown(i);
        body.setText(pages.isWarning(i) ? warningPage(text, pagedWidth, pagedHeight) : text);
        String position = getString(R.string.notice_page, i + 1, pages.count());
        pageCaption.setText(compactNumber() ? (i + 1) + " / " + pages.count() : position);
        if (compactNumber()) pageCaption.setContentDescription(position);
        pager.setPage(i, pages.count());
    }

    /** Page 0 carries who sent it (or the unknown-number warning); later pages are the text alone. */
    private String pageSpoken(int index) {
        if (pages == null || pages.count() == 0) return wholeSmsSpoken();
        return pages.spoken(index);
    }

    /** The whole SMS in one go, the moved warning as its own sentence after the message. */
    private String wholeSmsSpoken() {
        if (warning == null) return smsIntro(item.body);
        return smsIntro(SmsPages.sentence(item.body)) + " " + warning.getText();
    }

    private void startReadingOnce() {
        if (currentId.equals(readId)) return;
        readId = currentId;
        if (StatusCenter.isInCall(this)) {
            // D22: read-aloud waits for the end of the call; then the whole text is read in one go.
            ownSpeech = true;
            VoiceSpeaker.speakAmbient(this, wholeSmsSpoken());
            return;
        }
        final PagerBar reader = pager;
        speakWhenQuiet(() -> {
            if (reader == pager && reader != null) reader.startReading(this::pageSpoken);
        });
    }

    // --- voice ------------------------------------------------------------------------------------

    private void readOnce(String sentence) {
        if (currentId.equals(readId)) return;
        readId = currentId;
        speakWhenQuiet(() -> VoiceSpeaker.speakAmbient(this, sentence));
    }

    /**
     * Runs speakIt once the voice is quiet (at most QUIET_WAIT_MAX_MS), so «Aviso quitado.» or the
     * arrival sentence is not cut. Dropped if she leaves, a sheet opens or another notice is shown.
     */
    private void speakWhenQuiet(Runnable speakIt) {
        cancelWaitingSpeech();
        final String id = currentId;
        final long giveUpAt = SystemClock.uptimeMillis() + QUIET_WAIT_MAX_MS;
        waitingSpeech = new Runnable() {
            @Override
            public void run() {
                waitingSpeech = null;
                if (!resumed || isFinishing() || Sheet.showing(NoticeActivity.this) != null
                        || !id.equals(currentId)) {
                    return;
                }
                if (VoiceSpeaker.isSpeaking() && SystemClock.uptimeMillis() < giveUpAt) {
                    waitingSpeech = this;
                    handler.postDelayed(this, QUIET_POLL_MS);
                    return;
                }
                ownSpeech = true;
                speakIt.run();
            }
        };
        waitingSpeech.run();
    }

    private void cancelWaitingSpeech() {
        if (waitingSpeech != null) handler.removeCallbacks(waitingSpeech);
        waitingSpeech = null;
    }

    /** Tap on the card: the notice again (the current page for an SMS). A direct answer: plain speak. */
    private void repeatAloud() {
        if (item == null) return;
        cancelWaitingSpeech();
        ownSpeech = true;
        if (item.isMissedCall()) {
            VoiceSpeaker.speak(this, callSentence());
        } else if (item.isWhatsApp()) {
            VoiceSpeaker.speak(this, whatsAppSentence());
        } else if (item.isEvent()) {
            VoiceSpeaker.speak(this, eventSentence());
        } else {
            VoiceSpeaker.speak(this, pageSpoken(pager == null ? 0 : pager.index()));
        }
    }

    private String callSentence() {
        String when = SpokenTime.whenPhrase(item.timestampMs);
        if (unknown) {
            return item.isCallable()
                    ? getString(R.string.notice_read_unknown_call, PhoneFormat.forSpeech(item.phone), when)
                    : getString(R.string.notice_read_hidden_call, when);
        }
        return item.count > 1
                ? getString(R.string.notice_read_call_times, who, item.count, when)
                : getString(R.string.notice_read_call, who, when);
    }

    private String whatsAppSentence() {
        if (unknown) return getString(R.string.notice_read_unknown_whatsapp);
        String when = SpokenTime.whenPhrase(item.timestampMs);
        return getString(item.isWhatsAppGroup() ? R.string.notice_read_whatsapp_group : R.string.notice_read_whatsapp, who, when);
    }

    private String smsIntro(String text) {
        if (unknown) return getString(R.string.notice_read_unknown_sms, text);
        return getString(item.isOnlyLink(this) ? R.string.notice_read_only_link : R.string.notice_read_sms, who, SpokenTime.whenPhrase(item.timestampMs), text);
    }

    private String warningText() {
        AbueloStore.ContactItem face = familyFaceOne();
        if (face == null) return getString(item.isSms()
                ? R.string.notice_sms_warning_family : R.string.notice_unknown_warning_family);
        return getString(item.isSms() ? R.string.notice_sms_warning : R.string.notice_unknown_warning,
                NoticeCenter.titleCase(NoticeCenter.shortFamilyName(face.name)));
    }

    private LinearLayout.LayoutParams row(int heightDp, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, heightDp));
        lp.topMargin = topMargin;
        return lp;
    }

    private static LinearLayout.LayoutParams matchWrap(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        return lp;
    }
}
