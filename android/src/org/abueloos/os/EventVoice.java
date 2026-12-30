package org.abueloos.os;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The voice of her agenda's cards (docs/AGENDA.md §8). For each card still on her screens and not
 * opened, at its time: no voice between 22:00 and 07:00 unless the notice is itself a night one
 * (then it waits for 07:00 and wakes the screen); while she is busy (a call, its countdown and its end card,
 * another voice, a medicine reminder, the Aviso screen, the microphone) it looks again in 2 min,
 * which never counts; in church, at the doctor's or in the 1 h silence it vibrates once, lights the
 * screen and looks again every 10 min. Otherwise the screen wakes, a soft chime, and one sentence for
 * every card due («Aviso para hoy, a las diez…: Médico. Toca la tarjeta amarilla.») on the alarm
 * stream; at most three are said in it, the others are said on their own 3 min later. The plan
 * itself is EventVoicePlan (pure Java, replayed by tools/EventRulesSelfTest). A sentence
 * cut short is tried again 3 min later (at most MAX_CUT times); a timed notice on its day still
 * unopened is said once more 10 min later, before it starts. Nothing is ever said after the card ends.
 */
final class EventVoice {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long[] VIBRATION = {0, 500, 300, 500};
    private static final long WAKE_MS = 15_000L;

    /** The voice turn (VoiceSpeaker.speakingTurn) of the last sentence said here. */
    private static volatile long toldTurn = -1L;

    private EventVoice() {}

    /** True while her appointments are being told aloud. */
    static boolean isTelling() {
        long turn = VoiceSpeaker.speakingTurn();
        return turn >= 0 && turn == toldTurn;
    }

    static void runSoon(Context c) {
        Context app = c.getApplicationContext();
        MAIN.post(() -> {
            try {
                run(app);
            } catch (RuntimeException e) {
                Log.w(EventScheduler.TAG, "agenda voice failed", e);
            }
        });
    }

    /** The earliest time the voice wants to look again (0 = none). */
    static long nextLookMs(Context c) {
        long best = 0L;
        for (EventStore.Card k : EventStore.cards(c).values()) {
            if (k.nextVoiceMs > 0 && (best == 0 || k.nextVoiceMs < best)) best = k.nextVoiceMs;
        }
        return best;
    }

    private static synchronized void run(Context app) {
        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        long nowMs = now.toInstant().toEpochMilli();
        Set<String> unseen = new HashSet<>();
        for (NoticeCenter.NoticeItem it : NoticeCenter.eventItems(app)) if (it.seenAtMs == 0) unseen.add(it.id);
        EventVoicePlan.Plan plan = EventVoicePlan.plan(EventStore.cards(app).values(), now, unseen, busy(app), quiet(app));
        Set<String> saidIds = new HashSet<>();
        for (EventStore.Card k : plan.said) saidIds.add(k.id);
        List<String> written = new ArrayList<>();
        Set<String> kept = new HashSet<>();
        for (EventVoicePlan.Save save : plan.saves) {
            EventStore.Card k = EventStore.updateCard(app, save.read.id, cur -> EventVoicePlan.apply(cur, save));
            if (k == null) continue; // changed meanwhile (opened, edited, delivered again): that change wins
            kept.add(k.id);
            if (saidIds.contains(k.id)) written.add(k.id);
        }
        List<EventStore.Card> due = new ArrayList<>();
        for (EventStore.Card k : plan.due) if (kept.contains(k.id)) due.add(k);
        if (plan.wakeSilently) wakeScreen(app);
        if (plan.vibrate) vibrate(app);
        if (!written.isEmpty()) speak(app, due, written, now, nowMs);
        if (!plan.saves.isEmpty()) EventScheduler.rearm(app);
    }

    /**
     * One sentence for every card due now, earliest start first (EventSayings.together says at most
     * MAX_TOGETHER of them); ids: the cards in it, now waiting for its end.
     */
    private static void speak(Context app, List<EventStore.Card> due, List<String> ids, ZonedDateTime now,
                              long nowMs) {
        List<String> parts = new ArrayList<>();
        for (EventStore.Card k : due) parts.add(EventSayings.arrival(k.kind, k.title, k.place, k.occ, k.time, now));
        wakeScreen(app);
        Ui.softChime(app);
        VoiceSpeaker.speakThenOnAlarm(app, EventSayings.together(parts), () -> spokenToTheEnd(app, ids, nowMs));
        toldTurn = VoiceSpeaker.speakingTurn();
        Log.i(EventScheduler.TAG, "agenda voice: " + ids.size() + " notice(s)");
    }

    /** The sentence reached its end: spoken once more for these cards, the ack, and the repeat if any. */
    private static void spokenToTheEnd(Context app, List<String> ids, long startedMs) {
        Map<String, String> versions = EventStore.versions(app);
        long doneMs = System.currentTimeMillis();
        for (String id : ids) {
            EventStore.Card k = EventStore.updateCard(app, id, cur -> EventVoicePlan.spokenToTheEnd(cur, startedMs, doneMs));
            if (k == null) continue;
            for (String twin : k.twins) {
                EventStore.ack(app, twin, k.occ, EventStore.SPOKEN_AT, doneMs, versions.get(twin), null);
            }
        }
        EventScheduler.rearm(app);
    }

    /** A call, its countdown and its end card, another voice, a medicine reminder, the Aviso screen, the microphone. */
    private static boolean busy(Context app) {
        return StatusCenter.callScreenBusy(app) || VoiceSpeaker.hasWaitingAmbient() || ReminderActivity.isShowing()
                || NoticeActivity.isShowing() || MicBusy.now();
    }

    /** Church, the doctor's (geofences) or the 1 h silence: the ringer is not normal. */
    private static boolean quiet(Context app) {
        AudioManager am = app.getSystemService(AudioManager.class);
        boolean ringerQuiet = am != null && am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
        return ringerQuiet || AbueloStore.isTemporaryQuietActive(app);
    }

    private static void vibrate(Context app) {
        try {
            Vibrator v = app.getSystemService(Vibrator.class);
            if (v == null || !v.hasVibrator()) return;
            v.vibrate(VibrationEffect.createWaveform(VIBRATION, -1),
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        } catch (RuntimeException e) {
            Log.w(EventScheduler.TAG, "vibration unavailable", e);
        }
    }

    /** The voice of a notice is never said to a dark screen: it lights up for WAKE_MS. */
    @SuppressWarnings("deprecation")
    private static void wakeScreen(Context app) {
        try {
            PowerManager pm = app.getSystemService(PowerManager.class);
            if (pm == null || pm.isInteractive()) return;
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | PowerManager.ACQUIRE_CAUSES_WAKEUP, "abuelo:agenda");
            wl.acquire(WAKE_MS);
        } catch (RuntimeException e) {
            Log.w(EventScheduler.TAG, "could not wake the screen for the agenda", e);
        }
    }
}
