package org.abueloos.os;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * What the agenda's voice does with its cards (docs/AGENDA.md §8), without Android: EventVoice reads
 * the cards, asks this class, then writes each Save only if the card is still as it was read. Pure
 * Java, so tools/EventRulesSelfTest replays it.
 */
final class EventVoicePlan {

    /** Write next over read, if the card is still read when written (someone else's change wins). */
    static final class Save {
        final EventStore.Card read;
        final EventStore.Card next;

        Save(EventStore.Card read, EventStore.Card next) {
            this.read = read;
            this.next = next;
        }
    }

    static final class Plan {
        final List<Save> saves;
        /** The cards in the sentence (each as read), earliest start first; at most MAX_TOGETHER. */
        final List<EventStore.Card> said;
        /** Every card due to be said, for the one sentence («Tienes cuatro avisos…»). */
        final List<EventStore.Card> due;
        final boolean vibrate;
        /** In church or at the doctor's the screen still lights up with the card, silently. */
        final boolean wakeSilently;

        Plan(List<Save> saves, List<EventStore.Card> said, List<EventStore.Card> due, boolean vibrate,
             boolean wakeSilently) {
            this.saves = Collections.unmodifiableList(saves);
            this.said = Collections.unmodifiableList(said);
            this.due = Collections.unmodifiableList(due);
            this.vibrate = vibrate;
            this.wakeSilently = wakeSilently;
        }
    }

    private EventVoicePlan() {}

    /** unseen: ids of event cards still on her screens and not opened. */
    static Plan plan(Collection<EventStore.Card> cards, ZonedDateTime now, Set<String> unseen, boolean busy,
                     boolean quiet) {
        long nowMs = now.toInstant().toEpochMilli();
        List<Save> saves = new ArrayList<>();
        List<EventStore.Card> due = new ArrayList<>();
        List<Integer> dueCuts = new ArrayList<>();
        boolean vibrate = false;
        for (EventStore.Card k : cards) {
            if (k.nextVoiceMs == 0 || k.nextVoiceMs > nowMs) continue;
            int cut = k.speakingSinceMs > 0 ? k.cut + 1 : k.cut; // the last sentence never reached its end
            if (cut > EventRules.MAX_CUT || k.spoken >= EventRules.MAX_SPOKEN) {
                saves.add(new Save(k, k.withVoice(k.spoken, cut, 0L, 0L, k.vibrated)));
                continue;
            }
            EventRules.Voice v = EventRules.voiceNow(now, k.endMs(), k.speaksAtNight, unseen.contains(k.id), busy, quiet);
            switch (v) {
                case SPEAK:
                    due.add(k);
                    dueCuts.add(cut);
                    break;
                case QUIET:
                    vibrate |= !k.vibrated;
                    saves.add(new Save(k, k.withVoice(k.spoken, cut, EventRules.retryAt(v, false, now, k.endMs()), 0L,
                            true)));
                    break;
                case WAIT_NIGHT:
                case WAIT_BUSY:
                    saves.add(new Save(k, k.withVoice(k.spoken, cut, EventRules.retryAt(v, false, now, k.endMs()), 0L,
                            k.vibrated)));
                    break;
                default:
                    saves.add(new Save(k, k.withVoice(k.spoken, cut, 0L, 0L, k.vibrated)));
                    break;
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < due.size(); i++) order.add(i);
        order.sort((a, b) -> Long.compare(due.get(a).startMs, due.get(b).startMs));
        List<EventStore.Card> sortedDue = new ArrayList<>();
        List<EventStore.Card> said = new ArrayList<>();
        for (int i : order) {
            EventStore.Card k = due.get(i);
            int cut = dueCuts.get(i);
            sortedDue.add(k);
            // Until the sentence ends: if it never does (cut short), look again in RETRY_CUT_MIN.
            long retry = EventRules.retryAt(EventRules.Voice.SPEAK, true, now, k.endMs());
            if (said.size() < EventSayings.MAX_TOGETHER) {
                said.add(k);
                saves.add(new Save(k, k.withVoice(k.spoken, cut, retry, nowMs, k.vibrated)));
            } else {
                // Not in this sentence («Y uno más en las tarjetas»): not spoken, said on its own later.
                saves.add(new Save(k, k.withVoice(k.spoken, cut, retry, 0L, k.vibrated)));
            }
        }
        return new Plan(saves, said, sortedDue, vibrate, vibrate);
    }

    /** The card after its sentence reached the end, or null when that sentence is not its last one. */
    static EventStore.Card spokenToTheEnd(EventStore.Card now, long startedMs, long doneMs) {
        if (now.speakingSinceMs != startedMs) return null; // replaced or retried since
        int spoken = now.spoken + 1;
        long next = spoken < EventRules.MAX_SPOKEN
                ? EventRules.secondVoiceAt(now.timedSameDay(), doneMs, now.startMs, now.endMs()) : 0L;
        return now.withVoice(spoken, now.cut, next, 0L, now.vibrated);
    }

    /** The card to keep when save is written over current: save.next, or null (current wins). */
    static EventStore.Card apply(EventStore.Card current, Save save) {
        return current != null && sameVersion(current, save.read) ? save.next : null;
    }

    static boolean sameVersion(EventStore.Card a, EventStore.Card b) {
        return a.kind == b.kind && a.seenMs == b.seenMs && a.untilMs == b.untilMs && a.spoken == b.spoken
                && a.cut == b.cut && a.speakingSinceMs == b.speakingSinceMs && a.nextVoiceMs == b.nextVoiceMs;
    }
}
