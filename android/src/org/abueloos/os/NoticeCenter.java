package org.abueloos.os;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.CallLog;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Answering-machine style notice store (zero scroll, no notification shade):
 * - Nothing shows when there is no notice; a missed call or a legitimate SMS becomes one card.
 * - SMS with web links from unknown senders are dropped silently (smishing shield).
 * - Repeated missed calls from one person collapse into one card, cleared when she calls back.
 * - Notices expire (D13): a missed call from a contact after 24 h, an SMS after 48 h, anything
 *   from an unknown number after 12 h, and any notice 2 h after she has opened it. Expired
 *   notices leave her screens but stay in a 7-day history for the family (D27).
 * - On arrival: a soft chime, the screen wakes and the voice says who it is (held during a call).
 * - A WhatsApp (KIND_WHATSAPP, WhatsAppListener) is a card with who wrote, never the text. It ends
 *   when she reads the chat, and it never reaches the history or the family's cloud.
 * - Her agenda's notices (KIND_EVENT, docs/AGENDA.md) are cards here too, posted by EventScheduler,
 *   which also speaks them (EventVoice). They end with their card (never in the history) and are
 *   never cut by the MAX_NOTICES cap.
 */
public final class NoticeCenter {
    private static final String TAG = "AbueloNotices";
    private static final String PREFS = "abuelo_notices_v1";
    private static final String KEY_ITEMS = "items_json";
    private static final String KEY_HISTORY = "history_json";
    private static final String KEY_WATERMARK = "call_log_watermark_ms";
    private static final int MAX_NOTICES = 15;
    /** WhatsApp chats have their own cap, so a busy day of them never pushes out a missed call. */
    private static final int MAX_WHATSAPP = 8;
    private static final int MAX_HISTORY = 60;

    private static final long HOUR_MS = 3_600_000L;
    /** D13 lifetimes. */
    public static final long KNOWN_CALL_LIFETIME_MS = 24 * HOUR_MS;
    public static final long KNOWN_SMS_LIFETIME_MS = 48 * HOUR_MS;
    public static final long UNKNOWN_LIFETIME_MS = 12 * HOUR_MS;
    public static final long SEEN_LIFETIME_MS = 2 * HOUR_MS;
    /** D27: expired notices are kept this long after they expired. */
    public static final long HISTORY_KEEP_MS = 7 * 24 * HOUR_MS;

    /** A repeated disconnect of the same missed call within this window is not a new call. */
    private static final long SAME_CALL_WINDOW_MS = 20_000L;
    /** The CallLog row of a call already recorded live is written a moment later: skip it. */
    private static final long CALL_LOG_SKEW_MS = 3_000L;
    private static final long FIRST_SYNC_LOOKBACK_MS = 5 * 60_000L;
    /** The screen stays lit this long after a notice arrives. */
    private static final long WAKE_MS = 10_000L;
    /** Expiry is re-checked at the next expiry, and at least this often while notices are pending. */
    private static final long EXPIRY_CHECK_MAX_MS = 30 * 60_000L;
    private static final long EXPIRY_CHECK_MIN_MS = 1_000L;
    private static final int MIN_CALLABLE_DIGITS = 3;
    private static final int MIN_SMS_NUMBER_DIGITS = 6;
    /**
     * Stored as senderName when there is no number or sender, for readers of the raw field (the old
     * home banner, the assistant). The screens use senderLabel, which turns them into «NÚMERO OCULTO».
     */
    static final String HIDDEN_NAME = "Número oculto";
    static final String NO_SENDER_NAME = "Aviso";

    public static final String ACTION_NOTICES_CHANGED = "org.abueloos.os.NOTICES_CHANGED";

    public static final int KIND_MISSED_CALL = 1;
    public static final int KIND_SMS = 2;
    /** A notice of her agenda: senderName = title, body = place, id = EventRules card id. */
    public static final int KIND_EVENT = 3;
    /** A WhatsApp from one person / in a group: senderName = the chat, body always empty. */
    public static final int KIND_WHATSAPP = 4;
    public static final int KIND_WHATSAPP_GROUP = 5;
    private static final String WHATSAPP_ID = "wa_";

    /** Matches URLs / shortlinks commonly used in Spanish smishing campaigns (bank/parcel/traffic scams). */
    private static final Pattern SUSPICIOUS_URL = Pattern.compile(
            "(?i)(https?://|www\\.|[a-z0-9-]+\\.(com|es|net|org|info|xyz|top|ly|me|io|click|link|online|site)(/|\\b))");

    /** Created on first use, so the pure rules (expiryOf, pruneHistory) also load on a plain JVM. */
    private static Handler main;
    private static Context expiryContext;
    private static final Runnable EXPIRY_CHECK = () -> {
        Context c = expiryContext;
        if (c != null) pendingNotices(c);
    };

    public static final class NoticeItem {
        public final String id;
        public final int kind;
        /** Name of the contact, or the number / sender text as it arrived. Prefer NoticeCenter.senderLabel. */
        public final String senderName;
        public final String phone;
        public final String body;
        /** When the call or message happened (network time): shown and spoken. */
        public final long timestampMs;
        /**
         * When this phone received it (or the last new call of a merged card). The D13 lifetime
         * counts from here, so a message delayed by the network does not expire on arrival.
         */
        public final long arrivedAtMs;
        public final int count;
        /** The sender was one of her contacts when the notice arrived. */
        public final boolean known;
        /** When she first saw it in NoticeActivity (0 = never). */
        public final long seenAtMs;
        /** When it expired (history entries only, 0 otherwise). */
        public final long expiredAtMs;
        /** KIND_EVENT only: the occurrence (yyyy-MM-dd), its time (HH:MM, "" = all day), the card's end. */
        public final String eventDate;
        public final String eventTime;
        public final long untilMs;

        /** Arrival time = timestampMs (items stored before arrivedAtMs existed). */
        public NoticeItem(String id, int kind, String senderName, String phone, String body,
                          long timestampMs, int count, boolean known, long seenAtMs, long expiredAtMs) {
            this(id, kind, senderName, phone, body, timestampMs, timestampMs, count, known, seenAtMs, expiredAtMs);
        }

        public NoticeItem(String id, int kind, String senderName, String phone, String body, long timestampMs,
                          long arrivedAtMs, int count, boolean known, long seenAtMs, long expiredAtMs) {
            this(id, kind, senderName, phone, body, timestampMs, arrivedAtMs, count, known, seenAtMs, expiredAtMs,
                    "", "", 0L);
        }

        public NoticeItem(String id, int kind, String senderName, String phone, String body, long timestampMs,
                          long arrivedAtMs, int count, boolean known, long seenAtMs, long expiredAtMs,
                          String eventDate, String eventTime, long untilMs) {
            this.id = id == null ? "" : id;
            this.kind = kind;
            this.senderName = senderName == null ? "" : senderName;
            this.phone = phone == null ? "" : phone;
            this.body = body == null ? "" : body;
            this.timestampMs = timestampMs;
            this.arrivedAtMs = Math.max(timestampMs, arrivedAtMs);
            this.count = Math.max(1, count);
            this.known = known;
            this.seenAtMs = Math.max(0L, seenAtMs);
            this.expiredAtMs = Math.max(0L, expiredAtMs);
            this.eventDate = eventDate == null ? "" : eventDate;
            this.eventTime = eventTime == null ? "" : eventTime;
            this.untilMs = untilMs;
        }

        public boolean isEvent() {
            return kind == KIND_EVENT;
        }

        public boolean isMissedCall() {
            return kind == KIND_MISSED_CALL;
        }

        /** Only an SMS has its text here. */
        public boolean isSms() {
            return kind == KIND_SMS;
        }

        public boolean isWhatsApp() {
            return kind == KIND_WHATSAPP || kind == KIND_WHATSAPP_GROUP;
        }

        public boolean isWhatsAppGroup() {
            return kind == KIND_WHATSAPP_GROUP;
        }

        /** The app the message is in: WhatsApp, or WhatsApp Business when that one posted it. */
        String whatsAppPackage() {
            return id.contains("|" + WhatsAppRules.BUSINESS + "|") ? WhatsAppRules.BUSINESS : WhatsAppRules.PERSONAL;
        }

        /** The stored number has enough digits to be dialled (whether she may be offered it is canCallBack). */
        public boolean isCallable() {
            return digitCount(phone) >= MIN_CALLABLE_DIGITS;
        }

        /** Only her contacts get a call-back key; unknown numbers never do (anti-wangiri). */
        public boolean canCallBack() {
            return known && isCallable();
        }

        public long expiresAtMs() {
            if (isEvent()) return EventRules.cardEndMs(untilMs, seenAtMs);
            return expiryOf(kind, known, arrivedAtMs, seenAtMs);
        }

        public String timeHm() {
            return new SimpleDateFormat("HH:mm", new Locale("es", "ES")).format(new Date(timestampMs));
        }

        NoticeItem withSeen(long seenAt) {
            return new NoticeItem(id, kind, senderName, phone, body, timestampMs, arrivedAtMs, count, known,
                    seenAt, expiredAtMs, eventDate, eventTime, untilMs);
        }

        NoticeItem withExpired(long expiredAt) {
            return new NoticeItem(id, kind, senderName, phone, body, timestampMs, arrivedAtMs, count, known,
                    seenAtMs, expiredAt, eventDate, eventTime, untilMs);
        }
    }

    private NoticeCenter() {}

    /**
     * D13 in one place (pure, no Context): the lifetime from when the phone received it, by kind
     * and sender, cut to SEEN_LIFETIME_MS after she first saw it.
     */
    static long expiryOf(int kind, boolean known, long arrivedAtMs, long seenAtMs) {
        long lifetime = !known ? UNKNOWN_LIFETIME_MS
                : (kind == KIND_MISSED_CALL ? KNOWN_CALL_LIFETIME_MS : KNOWN_SMS_LIFETIME_MS);
        long expires = arrivedAtMs + lifetime;
        if (seenAtMs > 0L) expires = Math.min(expires, seenAtMs + SEEN_LIFETIME_MS);
        return expires;
    }

    private static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // --- reading --------------------------------------------------------------------------------

    /** The notices she should see now, newest first. Expired ones move to the history here. */
    public static List<NoticeItem> pendingNotices(Context c) {
        syncFromCallLog(c);
        boolean changed;
        List<NoticeItem> live = new ArrayList<>();
        synchronized (NoticeCenter.class) {
            long now = System.currentTimeMillis();
            List<NoticeItem> expired = new ArrayList<>();
            boolean eventGone = false;
            for (NoticeItem it : loadList(c, KEY_ITEMS)) {
                if (now >= it.expiresAtMs() && !keepsHistory(it)) {
                    eventGone = true; // an agenda card just ends: the family sees it in the agenda acks
                } else if (now >= it.expiresAtMs()) {
                    expired.add(it.withExpired(now));
                } else {
                    live.add(it);
                }
            }
            changed = !expired.isEmpty() || eventGone;
            if (changed) {
                saveList(c, KEY_ITEMS, live);
                if (!expired.isEmpty()) addToHistory(c, expired, now);
                Log.i(TAG, expired.size() + " notice(s) expired" + (eventGone ? ", agenda or WhatsApp card ended" : ""));
            }
        }
        scheduleExpiryCheck(c, live);
        if (changed) notifyChanged(c);
        return live;
    }

    /** Expired (and overflowed) notices from the last 7 days, newest first, for the family (D27). */
    public static List<NoticeItem> expiredHistory(Context c) {
        synchronized (NoticeCenter.class) {
            long now = System.currentTimeMillis();
            List<NoticeItem> all = loadList(c, KEY_HISTORY);
            List<NoticeItem> kept = pruneHistory(all, now);
            if (kept.size() != all.size()) saveList(c, KEY_HISTORY, kept);
            return kept;
        }
    }

    public static String summaryKey(Context c) {
        List<NoticeItem> list = pendingNotices(c);
        if (list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (NoticeItem n : list) {
            sb.append(n.id).append(':').append(n.count).append(':').append(n.timestampMs).append(';');
        }
        return sb.toString();
    }

    /** What the screens show as the sender: the contact's first name, the number 3-3-3, or the SMS sender text. */
    public static String senderLabel(Context c, NoticeItem item) {
        if (item.isEvent()) return item.senderName; // the title, exactly as the family signed it
        AbueloStore.ContactItem contact = AbueloStore.findContactByNumber(c, item.phone);
        if (contact != null) return titleCase(shortFamilyName(contact.name));
        String label = labelWithoutContact(item);
        // A stranger chose this name («Hijo»): it is shown as what they claim, never as who it is.
        return item.isWhatsApp() && !item.known && !item.isCallable() && !label.isEmpty()
                ? c.getString(R.string.notice_whatsapp_claims, label) : label;
    }

    /**
     * The label when no contact matches (pure): the stored name of a former contact, the number
     * 3-3-3, or the sender as it came (a short code «22123», «CentroSalud»); "" for a hidden number.
     */
    static String labelWithoutContact(NoticeItem item) {
        String stored = item.senderName.trim();
        if (item.isWhatsApp() && item.known) return stored; // a chat's name as WhatsApp shows it
        if (item.known && !stored.isEmpty()) return titleCase(stored);
        if (item.isCallable()) return PhoneFormat.display(item.phone);
        if (stored.isEmpty() || stored.equals(HIDDEN_NAME) || stored.equals(NO_SENDER_NAME)) return "";
        return stored;
    }

    /** True when the sender is not one of her contacts now (a contact added later counts as known). */
    public static boolean isUnknownSender(Context c, NoticeItem item) {
        if (item.isEvent()) return false;
        return AbueloStore.findContactByNumber(c, item.phone) == null && !item.known;
    }

    // --- writing --------------------------------------------------------------------------------

    /** Ingests any new missed calls from Android's CallLog once, advancing a persistent watermark. */
    public static void syncFromCallLog(Context c) {
        if (c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        long watermark = p.getLong(KEY_WATERMARK, -1L);
        if (watermark < 0L) {
            watermark = now - FIRST_SYNC_LOOKBACK_MS;
            p.edit().putLong(KEY_WATERMARK, watermark).apply();
        }

        long newestSeen = watermark;
        List<String> numbers = new ArrayList<>();
        List<Long> dates = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE},
                CallLog.Calls.TYPE + " = ? AND " + CallLog.Calls.DATE + " > ?",
                new String[]{String.valueOf(CallLog.Calls.MISSED_TYPE), String.valueOf(watermark)},
                CallLog.Calls.DATE + " ASC")) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    String num = cur.getString(0);
                    long dateMs = cur.getLong(1);
                    if (dateMs > newestSeen) newestSeen = dateMs;
                    numbers.add(num == null ? "" : num);
                    dates.add(dateMs);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "CallLog query skipped", e);
            return;
        }

        if (newestSeen > watermark) {
            p.edit().putLong(KEY_WATERMARK, newestSeen).apply();
            boolean stored = false;
            for (int i = 0; i < numbers.size(); i++) {
                stored |= recordMissedCallInternal(c, numbers.get(i), dates.get(i), false);
            }
            // Calls found only in the CallLog (every hidden number) must still reach Home and the bars.
            if (stored) {
                notifyChanged(c);
                chimeForCallLog(c);
            }
        }
    }

    /** A call she did not answer, reported live by the in-call service: stored and announced. */
    public static void recordMissedCall(Context c, String rawPhone, long whenMs) {
        // Advance the watermark so the same call written to the CallLog a moment later is not counted twice
        SharedPreferences p = prefs(c);
        long prev = p.getLong(KEY_WATERMARK, 0L);
        if (whenMs + CALL_LOG_SKEW_MS > prev) {
            p.edit().putLong(KEY_WATERMARK, whenMs + CALL_LOG_SKEW_MS).apply();
        }
        recordMissedCallInternal(c, rawPhone, whenMs, true);
    }

    /** Stores (or merges) a missed call; false when it was not stored (unknown caller, firewall on). */
    private static boolean recordMissedCallInternal(Context c, String rawPhone, long whenMs, boolean live) {
        String cleanPhone = rawPhone == null ? "" : rawPhone.trim();
        AbueloStore.ContactItem contact = AbueloStore.findContactByNumber(c, cleanPhone);

        // If the family enabled unknown-caller blocking, never display 1-ring unknown spam missed calls
        if (contact == null && AbueloStore.blockUnknownCallers(c)) {
            Log.i(TAG, "Ignored missed call from unknown number while firewall active");
            return false;
        }
        boolean known = contact != null;
        String name = known ? shortFamilyName(contact.name) : PhoneFormat.display(cleanPhone);
        if (name.isEmpty()) name = HIDDEN_NAME;
        long when = clampToNow(whenMs);
        long arrived = System.currentTimeMillis();
        String norm = normalize9(cleanPhone);

        NoticeItem stored;
        boolean isNew;
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            // Collapse multiple missed calls from the same caller into one single card
            int existingIdx = -1;
            for (int i = 0; i < list.size(); i++) {
                NoticeItem it = list.get(i);
                if (it.kind != KIND_MISSED_CALL) continue;
                boolean samePhone = !norm.isEmpty() && norm.equals(normalize9(it.phone));
                boolean hiddenAgain = norm.isEmpty() && it.phone.isEmpty();
                if (samePhone || hiddenAgain) {
                    existingIdx = i;
                    break;
                }
            }
            if (existingIdx >= 0) {
                NoticeItem old = list.remove(existingIdx);
                isNew = Math.abs(when - old.timestampMs) >= SAME_CALL_WINDOW_MS;
                // A new call is news: the count grows and the 2 h "seen" clock starts again.
                stored = new NoticeItem(old.id, KIND_MISSED_CALL, name,
                        cleanPhone.isEmpty() ? old.phone : cleanPhone, "", Math.max(when, old.timestampMs),
                        isNew ? arrived : old.arrivedAtMs, isNew ? old.count + 1 : old.count, known,
                        isNew ? 0L : old.seenAtMs, 0L);
            } else {
                isNew = true;
                stored = new NoticeItem("call_" + UUID.randomUUID(), KIND_MISSED_CALL, name, cleanPhone,
                        "", when, arrived, 1, known, 0L, 0L);
            }
            list.add(0, stored);
            trimAndSave(c, list);
        }
        if (!live) return true;
        notifyChanged(c);
        if (isNew) announceArrival(c, stored);
        return true;
    }

    /** Filters incoming SMS against phishing links and stores legitimate family/clinic messages. */
    public static void onIncomingSms(Context c, String rawSender, String rawBody, long whenMs) {
        if (rawBody == null || rawBody.trim().isEmpty()) return;
        String sender = rawSender == null ? "" : rawSender.trim();
        String body = rawBody.trim();

        boolean isNumber = digitCount(sender) >= MIN_SMS_NUMBER_DIGITS && !hasLetters(sender);
        AbueloStore.ContactItem contact = isNumber ? AbueloStore.findContactByNumber(c, sender) : null;

        // Anti-Smishing Shield: unknown sender + any link = dropped silently before the elder ever sees it
        if (contact == null && SUSPICIOUS_URL.matcher(body).find()) {
            Log.i(TAG, "Blocked suspicious SMS containing link from non-contact sender");
            return;
        }

        // Strip raw URLs even from known contacts so the voice never spells out "https://..."
        String safeBody = SUSPICIOUS_URL.matcher(body).replaceAll("").replaceAll("\\s{2,}", " ").trim();
        if (safeBody.isEmpty()) return;

        boolean known = contact != null;
        String name;
        String phone = "";
        if (known) {
            name = shortFamilyName(contact.name);
            phone = contact.phone;
        } else if (isNumber) {
            name = PhoneFormat.display(sender);
            phone = sender;
        } else {
            name = sender.isEmpty() ? NO_SENDER_NAME : sender;
        }

        // Shown with the network time; the lifetime counts from now (a delayed SMS must not expire on arrival).
        NoticeItem stored = new NoticeItem("sms_" + UUID.randomUUID(), KIND_SMS, name, phone, safeBody,
                clampToNow(whenMs), System.currentTimeMillis(), 1, known, 0L, 0L);
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            list.add(0, stored);
            trimAndSave(c, list);
        }
        notifyChanged(c);
        announceArrival(c, stored);
    }

    static String whatsAppId(String notificationKey) {
        return WHATSAPP_ID + notificationKey;
    }

    /**
     * A WhatsApp arrived (WhatsAppListener): one card per chat, the next messages only add to its
     * count. Someone WhatsApp shows as a bare number or «~Nombre» is unknown unless the number is
     * one of her contacts (chatPhone: the one in the chat's id, "" when there is none). With tell
     * false the card is stored in silence, and one she already has keeps its place.
     */
    static void onWhatsApp(Context c, String notificationKey, String title, boolean group, String chatPhone,
                           long whenMs, boolean tell) {
        String name = WhatsAppRules.displayName(title);
        String phone = group ? "" : WhatsAppRules.phoneIn(name);
        if (phone.isEmpty() && !group) phone = chatPhone;
        AbueloStore.ContactItem contact = phone.isEmpty() ? null : AbueloStore.findContactByNumber(c, phone);
        boolean known = contact != null || group || !WhatsAppRules.isStranger(title, name);
        if (group && name.isEmpty()) name = c.getString(R.string.notice_whatsapp_group_no_name);

        String id = whatsAppId(notificationKey);
        NoticeItem stored;
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            int count = 1;
            int place = 0;
            for (int i = 0; i < list.size(); i++) {
                if (!list.get(i).id.equals(id)) continue;
                count = list.get(i).count + 1;
                if (!tell) place = i;
            }
            list.removeIf(it -> it.id.equals(id));
            stored = new NoticeItem(id, group ? KIND_WHATSAPP_GROUP : KIND_WHATSAPP, name, phone, "",
                    clampToNow(whenMs), System.currentTimeMillis(), count, known, 0L, 0L);
            list.add(place, stored);
            trimAndSave(c, list);
        }
        notifyChanged(c);
        if (tell) announceArrival(c, stored);
    }

    /**
     * She has seen this notice on the Aviso screen: from now on it expires within SEEN_LIFETIME_MS
     * (an agenda card within EventRules.SEEN_CARD_MIN, and its voice stops).
     */
    public static void markSeen(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        List<NoticeItem> live;
        boolean event = false;
        long now = System.currentTimeMillis();
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            boolean changed = false;
            for (int i = 0; i < list.size(); i++) {
                NoticeItem it = list.get(i);
                if (id.equals(it.id) && it.seenAtMs == 0L) {
                    list.set(i, it.withSeen(now));
                    changed = true;
                    event |= it.isEvent();
                }
            }
            if (changed) saveList(c, KEY_ITEMS, list);
            live = list;
        }
        if (event) EventStore.noteSeen(c, id, now);
        scheduleExpiryCheck(c, live);
    }

    // --- her agenda's cards (EventScheduler) --------------------------------------------------

    /** Puts an agenda card on her screens, or replaces the one of the same occurrence (unseen again). */
    static void postEvent(Context c, NoticeItem item) {
        List<NoticeItem> live;
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            list.removeIf(it -> it.id.equals(item.id));
            list.add(0, item);
            trimAndSave(c, list);
            live = loadList(c, KEY_ITEMS);
        }
        scheduleExpiryCheck(c, live);
        notifyChanged(c);
    }

    /** New title, place, time or end of agenda cards already shown (the family edited the event). */
    static void updateEvents(Context c, List<NoticeItem> changed) {
        if (changed.isEmpty()) return;
        List<NoticeItem> live;
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            for (NoticeItem n : changed) {
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).id.equals(n.id)) list.set(i, n);
                }
            }
            saveList(c, KEY_ITEMS, list);
            live = list;
        }
        scheduleExpiryCheck(c, live);
        notifyChanged(c);
    }

    /** Removes these agenda cards (event deleted, moved or no longer verified). */
    static void removeEvents(Context c, java.util.Collection<String> ids) {
        if (ids.isEmpty()) return;
        boolean removed;
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            removed = list.removeIf(it -> it.isEvent() && ids.contains(it.id));
            if (removed) saveList(c, KEY_ITEMS, list);
        }
        if (removed) notifyChanged(c);
    }

    /** The agenda cards stored now (ended ones included until pendingNotices drops them). */
    static List<NoticeItem> eventItems(Context c) {
        List<NoticeItem> out = new ArrayList<>();
        synchronized (NoticeCenter.class) {
            for (NoticeItem it : loadList(c, KEY_ITEMS)) if (it.isEvent()) out.add(it);
        }
        return out;
    }

    /** Automatically clears missed-call notices when the elder calls that person back or talks to them. */
    public static void clearMissedCallsForNumber(Context c, String rawPhone) {
        String norm = normalize9(rawPhone);
        if (norm.isEmpty()) return;
        boolean removed;
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            removed = list.removeIf(it -> it.kind == KIND_MISSED_CALL && norm.equals(normalize9(it.phone)));
            if (removed) saveList(c, KEY_ITEMS, list);
        }
        if (removed) notifyChanged(c);
    }

    public static void dismissNotice(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        boolean removed;
        synchronized (NoticeCenter.class) {
            List<NoticeItem> list = loadList(c, KEY_ITEMS);
            removed = list.removeIf(it -> id.equals(it.id));
            if (removed) saveList(c, KEY_ITEMS, list);
        }
        if (removed) notifyChanged(c);
    }

    // --- arrival: chime, wake, voice --------------------------------------------------------------

    /**
     * A new notice: the screen wakes, a soft chime, and «Tienes un mensaje de Pilar. Toca la tarjeta
     * amarilla.» The voice waits for the end of a call (speakAmbient) and the chime is skipped during
     * one. With the ringer silenced (church, doctor, the 1 h silence) nothing is heard. On the Aviso
     * screen itself only the chime plays: the voice may be reading the notice she has open.
     */
    private static void announceArrival(Context c, NoticeItem item) {
        Context app = c.getApplicationContext();
        boolean inCall = StatusCenter.isInCall(app);
        wakeScreen(app);
        if (!ringerAllowsSound(app)) return;
        if (!inCall) Ui.softChime(app);
        if (NoticeActivity.isShowing()) return;
        // The many WhatsApps of a day never cut a medicine reminder, an appointment or an answer to her.
        if (item.isWhatsApp() && (VoiceSpeaker.isSpeaking() || ReminderActivity.isShowing())) return;
        VoiceSpeaker.speakAmbient(app, arrivalSentence(app, item));
    }

    /**
     * Calls found only in the CallLog (hidden numbers, or the app was stopped) get one soft chime
     * per sync, never a sentence: the TitleBar swap no longer chimes for NOTICE.
     */
    private static void chimeForCallLog(Context c) {
        Context app = c.getApplicationContext();
        if (StatusCenter.isInCall(app) || !ringerAllowsSound(app)) return;
        Ui.softChime(app);
    }

    static String arrivalSentence(Context c, NoticeItem item) {
        if (isUnknownSender(c, item)) return c.getString(R.string.notice_arrival_unknown);
        String who = senderLabel(c, item);
        if (item.isWhatsAppGroup()) return c.getString(R.string.notice_arrival_whatsapp_group, who);
        if (item.isWhatsApp()) return c.getString(R.string.notice_arrival_whatsapp, who);
        return item.isMissedCall()
                ? c.getString(R.string.notice_arrival_call, who)
                : c.getString(R.string.notice_arrival_sms, who);
    }

    @SuppressWarnings("deprecation")
    private static void wakeScreen(Context app) {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm == null || pm.isInteractive()) return;
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | PowerManager.ACQUIRE_CAUSES_WAKEUP, "abuelo:notice");
            wl.acquire(WAKE_MS);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not wake the screen for a notice", e);
        }
    }

    private static boolean ringerAllowsSound(Context app) {
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        return am == null || am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL;
    }

    // --- expiry timer -----------------------------------------------------------------------------

    /** Re-reads the list when the next notice expires, so Home and the title bars drop it in time. */
    private static void scheduleExpiryCheck(Context c, List<NoticeItem> live) {
        Handler h = mainHandler();
        h.removeCallbacks(EXPIRY_CHECK);
        if (live.isEmpty()) return;
        long next = Long.MAX_VALUE;
        for (NoticeItem it : live) next = Math.min(next, it.expiresAtMs());
        long delay = next - System.currentTimeMillis() + EXPIRY_CHECK_MIN_MS;
        delay = Math.max(EXPIRY_CHECK_MIN_MS, Math.min(delay, EXPIRY_CHECK_MAX_MS));
        expiryContext = c.getApplicationContext();
        h.postDelayed(EXPIRY_CHECK, delay);
    }

    private static synchronized Handler mainHandler() {
        if (main == null) main = new Handler(Looper.getMainLooper());
        return main;
    }

    // --- storage ----------------------------------------------------------------------------------

    private static List<NoticeItem> loadList(Context c, String key) {
        String raw = prefs(c).getString(key, "");
        List<NoticeItem> out = new ArrayList<>();
        if (raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String phone = o.optString("phone", "");
                // Notices stored before the "known" flag existed: a contact's number is known.
                boolean known = o.has("known") ? o.optBoolean("known", false)
                        : AbueloStore.findContactByNumber(c, phone) != null;
                long timestamp = o.optLong("timestampMs", 0L);
                out.add(new NoticeItem(
                        o.optString("id", ""),
                        o.optInt("kind", KIND_MISSED_CALL),
                        o.optString("senderName", ""),
                        phone,
                        o.optString("body", ""),
                        timestamp,
                        o.optLong("arrivedAtMs", timestamp),
                        o.optInt("count", 1),
                        known,
                        o.optLong("seenAtMs", 0L),
                        o.optLong("expiredAtMs", 0L),
                        o.optString("eventDate", ""),
                        o.optString("eventTime", ""),
                        o.optLong("untilMs", 0L)));
            }
        } catch (JSONException e) {
            Log.w(TAG, "notice list unreadable, starting empty", e);
        }
        return out;
    }

    private static void saveList(Context c, String key, List<NoticeItem> list) {
        JSONArray arr = new JSONArray();
        for (NoticeItem it : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("kind", it.kind);
                o.put("senderName", it.senderName);
                o.put("phone", it.phone);
                o.put("body", it.body);
                o.put("timestampMs", it.timestampMs);
                o.put("arrivedAtMs", it.arrivedAtMs);
                o.put("count", it.count);
                o.put("known", it.known);
                o.put("seenAtMs", it.seenAtMs);
                o.put("expiredAtMs", it.expiredAtMs);
                if (it.isEvent()) {
                    o.put("eventDate", it.eventDate);
                    o.put("eventTime", it.eventTime);
                    o.put("untilMs", it.untilMs);
                }
                arr.put(o);
            } catch (JSONException e) {
                Log.w(TAG, "notice not saved", e);
            }
        }
        prefs(c).edit().putString(key, arr.toString()).apply();
    }

    /**
     * Keeps the newest MAX_NOTICES calls and messages; any older one goes to the history instead of
     * being lost. Agenda cards are not counted: they end on their own within hours.
     */
    private static void trimAndSave(Context c, List<NoticeItem> list) {
        List<NoticeItem> kept = new ArrayList<>();
        List<NoticeItem> overflow = new ArrayList<>();
        long now = System.currentTimeMillis();
        int others = 0;
        int chats = 0;
        for (NoticeItem it : list) {
            if (it.isEvent() || (it.isWhatsApp() ? chats++ < MAX_WHATSAPP : others++ < MAX_NOTICES)) {
                kept.add(it);
            } else {
                overflow.add(it.withExpired(now));
            }
        }
        if (!overflow.isEmpty()) addToHistory(c, overflow, now);
        saveList(c, KEY_ITEMS, kept);
    }

    /** The history goes to the family's cloud: agenda cards have their own way, WhatsApp never leaves the phone. */
    private static boolean keepsHistory(NoticeItem it) {
        return !it.isEvent() && !it.isWhatsApp();
    }

    private static void addToHistory(Context c, List<NoticeItem> expired, long now) {
        List<NoticeItem> history = new ArrayList<>();
        for (NoticeItem it : expired) if (keepsHistory(it)) history.add(it);
        history.addAll(loadList(c, KEY_HISTORY));
        saveList(c, KEY_HISTORY, pruneHistory(history, now));
    }

    /** Drops entries that expired more than HISTORY_KEEP_MS ago and keeps at most MAX_HISTORY. */
    static List<NoticeItem> pruneHistory(List<NoticeItem> history, long now) {
        List<NoticeItem> kept = new ArrayList<>();
        for (NoticeItem it : history) {
            if (now - it.expiredAtMs <= HISTORY_KEEP_MS && kept.size() < MAX_HISTORY) kept.add(it);
        }
        return kept;
    }

    private static void notifyChanged(Context c) {
        c.sendBroadcast(new Intent(ACTION_NOTICES_CHANGED).setPackage(c.getPackageName()));
    }

    // --- text helpers -----------------------------------------------------------------------------

    private static long clampToNow(long whenMs) {
        long now = System.currentTimeMillis();
        return whenMs <= 0L || whenMs > now ? now : whenMs;
    }

    private static int digitCount(String s) {
        if (s == null) return 0;
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isDigit(s.charAt(i))) n++;
        }
        return n;
    }

    static boolean hasLetters(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) return true;
        }
        return false;
    }

    static String normalize9(String raw) {
        if (raw == null) return "";
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() > 9) digits = digits.substring(digits.length() - 9);
        return digits;
    }

    static String shortFamilyName(String full) {
        if (full == null) return "";
        return full.trim().replaceFirst("(?i)^(hija|hijo|nieto|nieta|abuelo|abuela|tío|tía)\\s+", "");
    }

    /** «PACO» or «paco» → «Paco» (people's names are shown in Title case). */
    static String titleCase(String s) {
        if (s == null) return "";
        Locale es = new Locale("es", "ES");
        StringBuilder out = new StringBuilder(s.length());
        boolean start = true;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetter(ch)) {
                out.append(start ? String.valueOf(ch).toUpperCase(es) : String.valueOf(ch).toLowerCase(es));
                start = false;
            } else {
                out.append(ch);
                start = Character.isWhitespace(ch) || ch == '-';
            }
        }
        return out.toString().trim();
    }
}
