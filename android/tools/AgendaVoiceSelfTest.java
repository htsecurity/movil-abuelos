package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Replays the agenda's voice minute by minute with the real EventVoicePlan and EventStore.Card
 * (docs/AGENDA.md §8): a sentence that reaches its end, one cut short, a voice that never starts,
 * five notices due together, and the notice items' card end. android.jar stubs on the classpath.
 */
public final class AgendaVoiceSelfTest {
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static int checks;
    private static int failed;

    public static void main(String[] args) {
        oneSentenceToTheEnd();
        cutShortIsRetriedEveryThreeMinutes();
        voiceThatNeverStartsStopsAfterMaxCut();
        onlyThreeAreSpokenTogether();
        quietLightsTheScreen();
        someoneElsesChangeWins();
        noticeItemsKeepTheirEnd();
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** A tiny store: the cards, the saves as EventVoice writes them, the sentences said. */
    private static final class Phone {
        final Map<String, EventStore.Card> cards = new LinkedHashMap<>();
        final List<List<String>> sentences = new ArrayList<>();
        final List<Long> startedAt = new ArrayList<>();
        boolean vibrated;
        boolean woke;

        /** One EventVoice.run at now: returns the ids in the sentence (each waiting for its end). */
        List<String> run(ZonedDateTime now, boolean busy, boolean quiet) {
            Set<String> unseen = new HashSet<>(cards.keySet());
            EventVoicePlan.Plan plan = EventVoicePlan.plan(new ArrayList<>(cards.values()), now, unseen, busy, quiet);
            Set<String> said = new HashSet<>();
            for (EventStore.Card k : plan.said) said.add(k.id);
            List<String> written = new ArrayList<>();
            for (EventVoicePlan.Save s : plan.saves) {
                EventStore.Card next = EventVoicePlan.apply(cards.get(s.read.id), s);
                if (next == null) continue;
                cards.put(next.id, next);
                if (said.contains(next.id)) written.add(next.id);
            }
            vibrated |= plan.vibrate;
            woke |= plan.wakeSilently;
            if (!written.isEmpty()) {
                sentences.add(written);
                startedAt.add(now.toInstant().toEpochMilli());
            }
            return written;
        }

        void ended(List<String> ids, long startedMs, long doneMs) {
            for (String id : ids) {
                EventStore.Card next = EventVoicePlan.spokenToTheEnd(cards.get(id), startedMs, doneMs);
                if (next != null) cards.put(id, next);
            }
        }
    }

    private static EventStore.Card card(String id, ZonedDateTime deliveredAt, ZonedDateTime start) {
        long now = deliveredAt.toInstant().toEpochMilli();
        long until = start.plusMinutes(EventRules.TIMED_CARD_AFTER_START_MIN).toInstant().toEpochMilli();
        return new EventStore.Card(id, Collections.singletonList(id), start.toLocalDate(), start.toLocalTime(),
                EventRules.Kind.SAME_DAY, "Médico", "Centro de salud", until, start.toInstant().toEpochMilli(), false,
                0, 0, now, 0L, false, 0L);
    }

    private static ZonedDateTime at(int h, int m) {
        return ZonedDateTime.of(LocalDate.of(2026, 12, 17).atTime(LocalTime.of(h, m)), MADRID);
    }

    /** Said at 09:00, ends 20 s later, said once more at 09:10, and never again (T1). */
    private static void oneSentenceToTheEnd() {
        Phone p = new Phone();
        p.cards.put("a", card("a", at(9, 0), at(10, 0)));
        for (int minute = 0; minute <= 60; minute++) {
            ZonedDateTime now = at(9, 0).plusMinutes(minute);
            List<String> said = p.run(now, false, false);
            if (!said.isEmpty()) p.ended(said, now.toInstant().toEpochMilli(), now.plusSeconds(20).toInstant().toEpochMilli());
        }
        eq("said twice in the hour (first, then 10 min later)", 2, p.sentences.size());
        eq("first at 09:00", at(9, 0).toInstant().toEpochMilli(), p.startedAt.get(0));
        long gap = p.startedAt.size() > 1 ? p.startedAt.get(1) - p.startedAt.get(0) : -1;
        check("again 10 min after its end (looked at each minute): " + gap, gap >= 10 * 60_000L && gap <= 11 * 60_000L);
        eq("counted twice", 2, p.cards.get("a").spoken);
        eq("no more voice planned", 0L, p.cards.get("a").nextVoiceMs);
    }

    /** Cut once (a call), retried 3 min later, not every second, and the cut is remembered (T1). */
    private static void cutShortIsRetriedEveryThreeMinutes() {
        Phone p = new Phone();
        p.cards.put("a", card("a", at(9, 0), at(10, 0)));
        int runs = 0;
        // Every 10 s for 5 minutes, as screen-on, syncs and alarms would call it.
        for (int s = 0; s <= 300; s += 10) {
            ZonedDateTime now = at(9, 0).plusSeconds(s);
            List<String> said = p.run(now, false, false);
            runs++;
            boolean firstSentence = p.sentences.size() == 1 && !said.isEmpty();
            if (!said.isEmpty() && !firstSentence) {
                p.ended(said, now.toInstant().toEpochMilli(), now.plusSeconds(20).toInstant().toEpochMilli());
            }
        }
        eq("runs", 31, runs);
        eq("said twice in 5 min (cut at 09:00, again at 09:03)", 2, p.sentences.size());
        eq("retry 3 min after the cut", at(9, 3).toInstant().toEpochMilli(),
                p.startedAt.size() > 1 ? p.startedAt.get(1) : null);
        eq("the cut is remembered", 1, p.cards.get("a").cut);
        eq("spoken once (the cut sentence does not count)", 1, p.cards.get("a").spoken);
    }

    /** TTS that never starts: tried 1 + MAX_CUT times, 3 min apart, then silent (T1). */
    private static void voiceThatNeverStartsStopsAfterMaxCut() {
        Phone p = new Phone();
        p.cards.put("a", card("a", at(9, 0), at(11, 0)));
        for (int s = 0; s <= 60 * 60; s += 1) p.run(at(9, 0).plusSeconds(s), false, false);
        eq("said 1 + MAX_CUT times", 1 + EventRules.MAX_CUT, p.sentences.size());
        for (int i = 1; i < p.sentences.size(); i++) {
            eq("3 min apart #" + i, 3 * 60_000L, p.startedAt.get(i) - p.startedAt.get(i - 1));
        }
        eq("then no voice", 0L, p.cards.get("a").nextVoiceMs);
        eq("never counted as spoken", 0, p.cards.get("a").spoken);
    }

    /** Five notices due at once: three in the sentence; the other two are said on their own later (T7). */
    private static void onlyThreeAreSpokenTogether() {
        Phone p = new Phone();
        for (int i = 0; i < 5; i++) {
            String id = "e" + i;
            p.cards.put(id, card(id, at(9, 0), at(10, i)));
        }
        List<String> said = p.run(at(9, 0), false, false);
        eq("three in the first sentence", 3, said.size());
        long started = at(9, 0).toInstant().toEpochMilli();
        p.ended(said, started, started + 30_000L);
        int spoken = 0;
        for (EventStore.Card k : p.cards.values()) spoken += k.spoken;
        eq("only three counted as spoken", 3, spoken);
        eq("the fourth is not waiting for an end", 0L, p.cards.get("e3").speakingSinceMs);
        List<String> later = p.run(at(9, 3), false, false);
        eq("the other two at 09:03", 2, later.size());
    }

    /** In church: vibrates once and lights the screen, no sentence (T9). */
    private static void quietLightsTheScreen() {
        Phone p = new Phone();
        p.cards.put("a", card("a", at(9, 0), at(10, 0)));
        p.run(at(9, 0), false, true);
        eq("no sentence", 0, p.sentences.size());
        check("vibrated", p.vibrated);
        check("screen lit", p.woke);
        eq("looks again in 10 min", at(9, 10).toInstant().toEpochMilli(), p.cards.get("a").nextVoiceMs);
    }

    /** She opened the card between the read and the write: the voice does not overwrite it. */
    private static void someoneElsesChangeWins() {
        EventStore.Card read = card("a", at(9, 0), at(10, 0));
        EventVoicePlan.Plan plan = EventVoicePlan.plan(Collections.singletonList(read), at(9, 0),
                Collections.singleton("a"), false, false);
        EventStore.Card opened = read.withSeen(at(9, 0).toInstant().toEpochMilli());
        check("the opened card wins", EventVoicePlan.apply(opened, plan.saves.get(0)) == null);
        check("the card as read takes the save", EventVoicePlan.apply(read, plan.saves.get(0)) != null);
    }

    /** withSeen and withExpired keep the card's end (T8). */
    private static void noticeItemsKeepTheirEnd() {
        long until = at(12, 0).toInstant().toEpochMilli();
        NoticeCenter.NoticeItem it = new NoticeCenter.NoticeItem("event:a:2026-12-17", NoticeCenter.KIND_EVENT,
                "Médico", "", "Centro de salud", 1L, 1L, 1, true, 0L, 0L, "2026-12-17", "10:00", until);
        eq("withSeen keeps untilMs", until, it.withSeen(5L).untilMs);
        eq("withExpired keeps untilMs", until, it.withExpired(6L).untilMs);
        eq("withSeen keeps the date", "2026-12-17", it.withSeen(5L).eventDate);
        eq("withExpired keeps the time", "10:00", it.withExpired(6L).eventTime);
    }

    private static void eq(String name, Object want, Object got) {
        checks++;
        if (want == null ? got != null : !want.equals(got)) {
            failed++;
            System.out.println("FAIL " + name + ": want <" + want + "> got <" + got + ">");
        }
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + name);
        }
    }
}
