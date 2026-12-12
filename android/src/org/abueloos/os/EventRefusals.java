package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * What her phone remembers about telling the family that it would not show an event
 * (elder_event_refusals, docs/AGENDA.md §2 and §6.4). Pure Java: EventStore keeps one Note per event
 * as JSON and asks here what changes.
 *
 * A refusal is sent once per (event, signature), and again a day after it was sent while the row
 * stays refused. When her phone accepts the event later (a new family save, or a pairing that makes
 * the same row verify), it sends a CLEAR: the same row with an empty sig, which never matches an
 * event's signature, so the family apps stop showing the refusal. 014 lets the key insert and update
 * refusals but never delete them; the clear needs nothing more.
 *
 * Her phone also reads the cloud's refusals on every sync and clears any row that still holds the
 * sig of an event it verified in that download (staleInCloud): a refusal it has no note of (written
 * by someone else with the key, or its note lost with a reinstall) never stays on the family's row.
 * The sigs it verified include the deletions it verified (now and remembered), so a refusal of a
 * tombstone it accepted is cleared too. After a complete download it also clears the rows, and
 * forgets the notes, of every event it neither holds nor refused in that sync (EventHold.noLongerRefused):
 * a refusal says she keeps the event, which is no longer true once she dropped it. A note whose cloud
 * row went missing or changed (sig or reason) is queued again at once (EventHold.requeueLost), not a
 * day later.
 */
final class EventRefusals {
    private EventRefusals() {}

    /** The sig of a clear: an event's sig is 44 characters, so this never matches one. */
    static final String CLEARED_SIG = "";
    /** A refusal already sent goes again this long after, while the cloud still has the row refused. */
    static final long RESEND_MS = 24 * 60 * 60_000L;
    /** 014 keeps at most this many characters of a refused sig. */
    static final int MAX_SIG = 64;

    /** One event's line: the refused sig (CLEARED_SIG for a clear), the reason, and whether it waits to go. */
    static final class Note {
        final String sig;
        final String reason;
        final boolean pending;
        final long atMs;
        /** When the cloud took it; 0 when never. */
        final long sentMs;

        Note(String sig, String reason, boolean pending, long atMs, long sentMs) {
            this.sig = sig == null ? "" : sig;
            this.reason = reason == null ? "" : reason;
            this.pending = pending;
            this.atMs = atMs;
            this.sentMs = sentMs;
        }

        boolean isClear() {
            return sig.isEmpty();
        }

        private Note withPending(boolean p, long sent) {
            return new Note(sig, reason, p, atMs, sent);
        }
    }

    /**
     * Her phone refused this sig now. Returns the note to keep: old itself when nothing changes, old
     * queued again when it was sent more than RESEND_MS ago, or a new pending note.
     */
    static Note refused(Note old, String sig, String reason, long nowMs) {
        String s = sig == null ? "" : cutSig(sig);
        if (old != null && !old.isClear() && s.equals(old.sig) && old.reason.equals(reason)) {
            long sent = old.sentMs > 0 ? old.sentMs : old.atMs;
            if (old.pending || nowMs - sent < RESEND_MS) return old;
            return old.withPending(true, old.sentMs);
        }
        return new Note(s, reason, true, nowMs, 0L);
    }

    /** True when refused() made a refusal the family has not been told about yet (not a re-send). */
    static boolean isNew(Note old, Note now) {
        return now != old && (old == null || old.isClear() || !old.sig.equals(now.sig) || !old.reason.equals(now.reason));
    }

    /**
     * Her phone accepted the event now. A refusal it kept (sent or not) becomes a pending clear; a
     * clear stays; no note stays none.
     */
    static Note accepted(Note old, long nowMs) {
        if (old == null || old.isClear()) return old;
        return new Note(CLEARED_SIG, old.reason, true, nowMs, 0L);
    }

    /** The reasons 014 takes; a clear keeps the cloud row's own one. */
    private static final List<String> REASONS = Arrays.asList(EventRules.REFUSED_SIGNATURE,
            EventRules.REFUSED_UNPAIRED, EventRules.REFUSED_INVALID, EventRules.REFUSED_OLDER,
            EventRules.REFUSED_DELETION, EventRules.REFUSED_DELETED);

    /**
     * The refusal rows of the cloud her phone must clear now: a non-empty sig equal to the sig of an
     * event it verified in that same download. cloud: {event_id, sig, reason} as read; verifiedSigs:
     * event id to the sig it verified. Returns {event_id, reason}, with a reason 014 takes. A cleared
     * row (sig '') never matches, so a clear is never sent twice for the same row.
     */
    static List<String[]> staleInCloud(Map<String, String> verifiedSigs, List<String[]> cloud) {
        List<String[]> out = new ArrayList<>();
        for (String[] row : cloud) {
            if (row == null || row.length < 3 || row[0] == null || row[1] == null || row[1].isEmpty()) continue;
            String verified = verifiedSigs.get(row[0]);
            if (verified == null || !cutSig(verified).equals(row[1])) continue;
            out.add(new String[]{row[0], reasonOrSignature(row[2])});
        }
        return out;
    }

    /** A cloud row's reason when 014 takes it, else 'signature' (the reason a clear is sent with). */
    static String reasonOrSignature(String reason) {
        return REASONS.contains(reason) ? reason : EventRules.REFUSED_SIGNATURE;
    }

    /**
     * A refusal already sent that the cloud lost or changed (EventHold.requeueLost): the same note,
     * queued again now rather than a day later.
     */
    static Note requeued(Note old) {
        return old.withPending(true, old.sentMs);
    }

    /** A clear for a stale cloud row (staleInCloud): one already waiting to go stays as it is. */
    static Note clearFor(Note old, String reason, long nowMs) {
        if (old != null && old.isClear() && old.pending) return old;
        return new Note(CLEARED_SIG, reason, true, nowMs, 0L);
    }

    /** A sig as 014 keeps it (at most MAX_SIG characters). */
    private static String cutSig(String sig) {
        return sig.length() > MAX_SIG ? sig.substring(0, MAX_SIG) : sig;
    }

    /**
     * The cloud took the row (sentSig, sentReason). Returns the note to keep: null for a clear that
     * went (nothing left to say), old marked sent for a refusal, and old untouched when it is not
     * the row that was sent (a newer refusal or clear came meanwhile and must still go).
     */
    static Note settled(Note old, String sentSig, String sentReason, long nowMs) {
        if (old == null) return null;
        if (!old.sig.equals(sentSig == null ? "" : sentSig) || !old.reason.equals(sentReason)) return old;
        if (old.isClear()) return null;
        return old.withPending(false, nowMs);
    }
}
