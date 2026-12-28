package org.abueloos.os;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tells her that a WhatsApp has arrived. The kiosk shield silences every notification of the phone
 * (Android turns their sound off while the status bar is disabled), so without this a WhatsApp only
 * shows when she opens the app (issue #14). The message becomes a card and a sentence, like an SMS.
 *
 * It looks only at WhatsApp and only at who wrote and when: the text is never read, stored or sent.
 * Android gives this access from its own settings screen, or over USB when the phone is prepared.
 */
public final class WhatsAppListener extends NotificationListenerService {
    private static final String TAG = "AbueloWhatsApp";
    private static final int MAX_CHATS = 64;

    /** Newest message time already handled per chat: WhatsApp posts the same message more than once. */
    private final Map<String, Long> newest = bounded();
    /** When each chat was last said aloud (elapsedRealtime). */
    private final Map<String, Long> spoken = bounded();

    private static Map<String, Long> bounded() {
        return new LinkedHashMap<String, Long>() {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                return size() > MAX_CHATS;
            }
        };
    }

    static ComponentName component(Context c) {
        return new ComponentName(c.getApplicationContext(), WhatsAppListener.class);
    }

    static boolean hasAccess(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        try {
            return nm != null && nm.isNotificationListenerAccessGranted(component(c));
        } catch (RuntimeException e) {
            return false; // Android Go phones have no notification access at all
        }
    }

    /** Android's own screen where the family allows it (this app's page from Android 11). */
    static Intent settingsIntent(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(c).flattenToString());
        }
        return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
    }

    /** Messages that came while this was not running (an update, a restart) get their card; one is said. */
    @Override
    public void onListenerConnected() {
        StatusBarNotification[] active;
        try {
            active = getActiveNotifications();
        } catch (RuntimeException e) {
            Log.w(TAG, "active notifications unreadable: " + e.getClass().getSimpleName());
            return;
        }
        long since = AbueloStore.whatsAppHandledUntil(this);
        StatusBarNotification last = null;
        if (active != null) {
            for (StatusBarNotification n : active) {
                if (!isMessage(n)) continue;
                boolean missed = since > 0L && n.getPostTime() > since;
                if (!missed) {
                    newest.put(n.getKey(), messageTime(n));
                } else if (last == null || n.getPostTime() > last.getPostTime()) {
                    if (last != null) handle(last, false);
                    last = n;
                } else {
                    handle(n, false);
                }
            }
        }
        if (last != null) handle(last, true);
        AbueloStore.setWhatsAppHandledUntil(this, System.currentTimeMillis());
    }

    @Override
    public void onNotificationPosted(StatusBarNotification n) {
        if (n == null || !isMessage(n)) return;
        handle(n, true);
        AbueloStore.setWhatsAppHandledUntil(this, n.getPostTime());
    }

    /** She read it (here or on another device): WhatsApp takes its notification away, the card goes too. */
    @Override
    public void onNotificationRemoved(StatusBarNotification n, RankingMap ranking, int reason) {
        if (n == null || !WhatsAppRules.isWhatsApp(n.getPackageName())) return;
        if (reason != REASON_APP_CANCEL && reason != REASON_APP_CANCEL_ALL && reason != REASON_CLICK) return;
        spoken.remove(n.getKey()); // the chat is read: the next message is news again, even a minute later
        NoticeCenter.dismissNotice(this, NoticeCenter.whatsAppId(n.getKey()));
    }

    private boolean isMessage(StatusBarNotification n) {
        if (!WhatsAppRules.isWhatsApp(n.getPackageName())) return false; // nothing else is looked at
        Notification x = n.getNotification();
        if (x == null) return false;
        return WhatsAppRules.isChatMessage(n.getPackageName(), x.category,
                x.extras != null && x.extras.containsKey(Notification.EXTRA_MESSAGES),
                (x.flags & Notification.FLAG_GROUP_SUMMARY) != 0, n.isOngoing(), importanceOf(n));
    }

    private int importanceOf(StatusBarNotification n) {
        Ranking r = new Ranking();
        RankingMap all = getCurrentRanking();
        return all != null && all.getRanking(n.getKey(), r) ? r.getImportance() : NotificationManager.IMPORTANCE_DEFAULT;
    }

    private void handle(StatusBarNotification n, boolean mayTell) {
        String key = n.getKey();
        long when = messageTime(n);
        Long before = newest.get(key);
        if (before != null && when <= before) return;
        newest.put(key, when);
        if (!AbueloStore.whatsAppNotices(this)) return;

        Bundle extras = n.getNotification().extras;
        CharSequence chat = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
        boolean group = chat != null && chat.length() > 0
                || extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false);
        CharSequence title = chat != null && chat.length() > 0 ? chat : extras.getCharSequence(Notification.EXTRA_TITLE);

        long now = SystemClock.elapsedRealtime();
        Long said = spoken.get(key);
        boolean tell = mayTell && WhatsAppRules.speaksAgain(said == null ? 0L : said, now);
        if (tell) spoken.put(key, now);
        NoticeCenter.onWhatsApp(this, key, title == null ? "" : title.toString(), group, when, tell);
    }

    /** When the newest message of the chat was written; the notification's own time on an old WhatsApp. */
    private static long messageTime(StatusBarNotification n) {
        long newest = 0L;
        Parcelable[] messages = n.getNotification().extras == null ? null
                : n.getNotification().extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null) {
            for (Parcelable m : messages) {
                if (m instanceof Bundle) newest = Math.max(newest, ((Bundle) m).getLong("time", 0L));
            }
        }
        if (newest > 0L) return newest;
        return n.getNotification().when > 0L ? n.getNotification().when : n.getPostTime();
    }
}
