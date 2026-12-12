package org.abueloos.os;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Her phone's hold-or-drop rule (docs/AGENDA.md §6.3), pure Java, so the JVM self-test replays the
 * exhaustive search of the design model against this very class (tools/EventHoldReplaySelfTest).
 *
 * The cloud row's own columns are written with a key everybody in the family has, so nothing the
 * cloud says about an event can make her phone drop, skip or change a version it verified. Her phone
 * judges everything on the version it HOLDS:
 * - a row whose signature verifies with her code and is not older than what she holds or remembers
 *   replaces it (and may take it out of use: the family's own aged one-off);
 * - anything else is refused (elder_event_refusals: signature, older, deleted, ...) and she keeps
 *   what she holds while its OWN date is in use;
 * - a held event missing from a complete active download is fetched by id: a tombstone whose
 *   deletion («agenda-delete-v1») verifies with her code and is newer than what she holds drops it;
 *   any other tombstone is refused ('deletion') and she keeps it; a row that vanished is not a
 *   deleted row: she keeps it and puts the signed row she holds back (re-publish);
 * - an id that is not decided (by-id budget, a failed GET, an incomplete download) is kept.
 * EventSync does the I/O; EventStore stores what apply() returns.
 */
final class EventHold {
    /** Ids per by-id GET, and at most this many ids per sync (two GETs). */
    static final int BY_ID_CHUNK = 50;
    static final int BY_ID_MAX = 100;
    /** Re-publish POSTs per sync, and how often one id is tried (also after a failure). */
    static final int REPUBLISH_MAX = 5;
    static final long REPUBLISH_EVERY_MS = 10 * 60_000L;
    /** 42501: the elder is no longer in the pilot family; nothing is re-published for this long. */
    static final long REPUBLISH_NOT_PILOT_MS = 60 * 60_000L;

    private EventHold() {}

    /** One elder_events row as PostgREST sent it (raw strings; time null = all day). */
    static final class Row {
        final String id;
        final String title;
        final String place;
        final String date;
        final String time;
        final String repeat;
        final boolean dayBefore;
        final boolean sameDay;
        final int lead;
        final String version;
        final String sig;
        final long signedAt;
        final boolean active;

        Row(String id, String title, String place, String date, String time, String repeat, boolean dayBefore,
            boolean sameDay, int lead, String version, String sig, long signedAt, boolean active) {
            this.id = id == null ? "" : id;
            this.title = title;
            this.place = place;
            this.date = date;
            this.time = time;
            this.repeat = repeat;
            this.dayBefore = dayBefore;
            this.sameDay = sameDay;
            this.lead = lead;
            this.version = version;
            this.sig = sig == null ? "" : sig;
            this.signedAt = signedAt;
            this.active = active;
        }
    }

    /** The by-id GET for one id: not answered (failed), answered with no row (vanished), or its row. */
    static final class ById {
        static final ById FAILED = new ById(false, null);
        static final ById NO_ROW = new ById(true, null);
        final boolean answered;
        final Row row;

        private ById(boolean answered, Row row) {
            this.answered = answered;
            this.row = row;
        }

        static ById of(Row row) {
            return row == null ? NO_ROW : new ById(true, row);
        }
    }

    /** What one sync decided. */
    static final class Result {
        /** False: no pairing code. Only refused is meaningful; the stored agenda stays as it is. */
        final boolean paired;
        /** Her agenda after this sync, complete (EventStore stores exactly this). */
        final List<EventRules.Event> held;
        final Map<String, EventRules.Seen> memory;
        /** Refusals to note: {event id, refused sig, reason}. */
        final List<String[]> refused;
        /** Ids whose refusal note becomes a clear: a version or a deletion verified now. */
        final List<String> accepted;
        /** Ids whose note is forgotten: the row vanished, and its refusal row with it (FK cascade). */
        final List<String> forgotten;
        /** Held versions whose row vanished, to put back as they were signed (re-publish). */
        final List<EventRules.Event> republish;
        /** Per id, a sig her phone verified: active versions, deletions now, deletions remembered. */
        final Map<String, String> verifiedSigs;
        /** Ids whose event row exists in the cloud now (downloaded or read by id). */
        final Set<String> withRow;
        /** The active download held every active row (at most MAX_EVENTS): only then may an absence decide. */
        final boolean complete;

        Result(boolean paired, List<EventRules.Event> held, Map<String, EventRules.Seen> memory, List<String[]> refused,
               List<String> accepted, List<String> forgotten, List<EventRules.Event> republish,
               Map<String, String> verifiedSigs, Set<String> withRow, boolean complete) {
            this.paired = paired;
            this.complete = complete;
            this.held = Collections.unmodifiableList(held);
            this.memory = Collections.unmodifiableMap(memory);
            this.refused = Collections.unmodifiableList(refused);
            this.accepted = Collections.unmodifiableList(accepted);
            this.forgotten = Collections.unmodifiableList(forgotten);
            this.republish = Collections.unmodifiableList(republish);
            this.verifiedSigs = Collections.unmodifiableMap(verifiedSigs);
            this.withRow = Collections.unmodifiableSet(withRow);
        }
    }

    static boolean inUse(EventRules.Event e, LocalDate today) {
        return EventRules.inUseWindow(e.repeatText(), e.date.toString(), today);
    }

    static boolean inUse(Row r, LocalDate today) {
        return EventRules.inUseWindow(r.repeat, r.date, today);
    }

    private static boolean verifies(String elderId, String code, EventRules.Event e) {
        return code != null && !code.isEmpty() && EventSigning.verifies(code, e.canonical(elderId), e.sig);
    }

    /**
     * The held events in use that a complete active download did not bring (to read by id). With an
     * incomplete download (more rows than the cap) nothing counts as missing.
     */
    static List<String> missing(Collection<EventRules.Event> held, Collection<String> downloadIds, boolean complete,
                                LocalDate today) {
        List<String> out = new ArrayList<>();
        if (!complete) return out;
        Set<String> there = new HashSet<>(downloadIds);
        for (EventRules.Event e : held) if (inUse(e, today) && !there.contains(e.id)) out.add(e.id);
        return out;
    }

    /**
     * The missing ids to read by id this sync, at most BY_ID_MAX: those missing since this sync first
     * (never asked since they were last downloaded), then those asked longest ago.
     */
    static List<String> byIdBatch(List<String> missing, Map<String, EventRules.Seen> memory) {
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(missing));
        ids.sort(Comparator.comparingLong((String id) -> {
            EventRules.Seen s = memory.get(id);
            return s == null ? 0L : s.checkedMs;
        }).thenComparing(id -> id));
        return ids.size() > BY_ID_MAX ? new ArrayList<>(ids.subList(0, BY_ID_MAX)) : ids;
    }

    /** ids in GETs of at most BY_ID_CHUNK. */
    static List<List<String>> chunks(List<String> ids) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += BY_ID_CHUNK) {
            out.add(new ArrayList<>(ids.subList(i, Math.min(ids.size(), i + BY_ID_CHUNK))));
        }
        return out;
    }

    /** Mutable working state of one apply(). */
    private static final class Work {
        final String elderId;
        final String code;
        final LocalDate today;
        final long nowMs;
        final Map<String, EventRules.Event> before;
        final Map<String, EventRules.Event> next;
        final Map<String, EventRules.Seen> memory;
        final List<String[]> refused = new ArrayList<>();
        final List<String> accepted = new ArrayList<>();
        final List<String> forgotten = new ArrayList<>();
        final List<String> vanished = new ArrayList<>();
        final Map<String, String> verifiedSigs = new LinkedHashMap<>();
        final Set<String> withRow = new LinkedHashSet<>();

        Work(String elderId, String code, List<EventRules.Event> held, Map<String, EventRules.Seen> memory,
             LocalDate today, long nowMs) {
            this.elderId = elderId;
            this.code = code;
            this.today = today;
            this.nowMs = nowMs;
            this.before = new LinkedHashMap<>();
            for (EventRules.Event e : held) before.put(e.id, e);
            this.next = new LinkedHashMap<>(before);  // an id nothing decides about is kept
            this.memory = new HashMap<>(memory);
        }
    }

    /**
     * One sync. held: her agenda now; memory: EventRules.Seen per id; download: the active rows in
     * the order read (at most MAX_EVENTS are looked at); complete: the download held every active
     * row; byId: the answer of the by-id GET per id asked (an id missing from it was not asked).
     */
    static Result apply(String elderId, String code, List<EventRules.Event> held, Map<String, EventRules.Seen> memory,
                        List<Row> download, boolean complete, Map<String, ById> byId, LocalDate today, long nowMs) {
        Work w = new Work(elderId, code, held, memory, today, nowMs);
        boolean paired = code != null && !code.isEmpty();
        List<String> downloaded = new ArrayList<>();
        for (int i = 0; i < Math.min(download.size(), EventRules.MAX_EVENTS); i++) {
            Row r = download.get(i);
            if (!EventRules.isUuid(r.id)) continue;
            downloaded.add(r.id);
            w.withRow.add(r.id);
            EventRules.Seen m = w.memory.get(r.id);
            if (m != null && m.checkedMs != 0) w.memory.put(r.id, m.checkedAt(0L)); // back in the download
            activeRow(w, r);
        }
        if (!paired) {
            // Not linked: the refusals ('unpaired') go to the family, the stored agenda stays as it is.
            return new Result(false, new ArrayList<>(held), new HashMap<>(memory), w.refused, new ArrayList<>(),
                    new ArrayList<>(), new ArrayList<>(), new LinkedHashMap<>(), w.withRow, complete);
        }
        for (String id : missing(w.before.values(), downloaded, complete, today)) {
            ById a = byId.get(id);
            if (a == null || !a.answered) continue; // not asked this sync, or the GET failed: kept as it is
            EventRules.Seen m = w.memory.get(id);
            if (m != null) w.memory.put(id, m.checkedAt(nowMs));
            if (a.row == null) {
                // Vanished (the 30-day purge, the 600 cap, an owner delete): not a deletion. Its refusal
                // row went with it, so the note is forgotten, and the signed row she holds goes back.
                w.forgotten.add(id);
                w.vanished.add(id);
            } else if (!id.equals(a.row.id)) {
                continue; // not the row asked for: decides nothing
            } else if (a.row.active) {
                w.withRow.add(id);
                activeRow(w, a.row);
            } else {
                w.withRow.add(id);
                tombstone(w, a.row);
            }
        }
        return finish(w, complete);
    }

    /** One active row: accepted (PH3) or refused while the row or what she holds is in use (PH4). */
    private static void activeRow(Work w, Row r) {
        EventRules.Event h = w.before.get(r.id);
        EventRules.Checked ch = EventRules.check(w.elderId, w.code, w.memory.get(r.id), h, r.id, r.title, r.place,
                r.date, r.time, r.repeat, r.dayBefore, r.sameDay, r.lead, r.version, r.sig, r.signedAt);
        if (ch.event != null) {
            EventRules.Seen m = w.memory.get(r.id);
            w.memory.put(r.id, new EventRules.Seen(r.signedAt, false, "", w.nowMs, m == null ? 0L : m.checkedMs));
            w.accepted.add(r.id);
            w.verifiedSigs.put(r.id, r.sig);
            if (inUse(ch.event, w.today)) {
                w.next.put(r.id, ch.event);
            } else {
                w.next.remove(r.id); // a verified version may take it out of use (the family's aged one-off)
            }
            return;
        }
        if (inUse(r, w.today) || (h != null && inUse(h, w.today))) w.refused.add(new String[]{r.id, r.sig, ch.refused});
    }

    /** A tombstone of an event she holds (PH7): dropped only by a verified deletion newer than it. */
    private static void tombstone(Work w, Row r) {
        EventRules.Event h = w.before.get(r.id);
        EventRules.Seen m = w.memory.get(r.id);
        long newerThan = Math.max(h == null ? 0L : h.signedAt, m == null ? 0L : m.signedAt);
        boolean verified = EventSigning.verifiesDeletion(w.code, w.elderId, r.id, r.signedAt, r.sig);
        if (verified && r.signedAt > newerThan) {
            w.next.remove(r.id);
            w.memory.put(r.id, new EventRules.Seen(r.signedAt, true, r.sig, w.nowMs, w.nowMs));
            w.accepted.add(r.id);
            w.verifiedSigs.put(r.id, r.sig);
            return;
        }
        w.refused.add(new String[]{r.id, r.sig, EventRules.REFUSED_DELETION});
    }

    /** What she keeps leaves when its own date is out of use or it no longer verifies with her code. */
    private static Result finish(Work w, boolean complete) {
        List<EventRules.Event> held = new ArrayList<>();
        for (EventRules.Event e : w.next.values()) {
            if (inUse(e, w.today) && verifies(w.elderId, w.code, e)) held.add(e);
        }
        Set<String> heldIds = new HashSet<>();
        for (EventRules.Event e : held) {
            heldIds.add(e.id);
            EventRules.Seen m = w.memory.get(e.id);
            // Never evicted while held, and never below what she holds (an evicted entry comes back).
            w.memory.put(e.id, m == null ? new EventRules.Seen(e.signedAt, false, "", w.nowMs, 0L) : m.seenAt(w.nowMs));
        }
        List<EventRules.Event> republish = new ArrayList<>();
        for (String id : w.vanished) {
            EventRules.Event e = w.next.get(id);
            if (e != null && heldIds.contains(id)) republish.add(e);
        }
        for (Map.Entry<String, EventRules.Seen> en : w.memory.entrySet()) {
            EventRules.Seen m = en.getValue();
            if (m.deleted && !m.delSig.isEmpty()) w.verifiedSigs.putIfAbsent(en.getKey(), m.delSig);
        }
        return new Result(true, held, EventRules.trimMemory(w.memory, w.nowMs), w.refused, w.accepted, w.forgotten,
                republish, w.verifiedSigs, w.withRow, complete);
    }

    /**
     * The refusal notes the cloud lost or changed (PH16): a note that stands (not a clear, already
     * sent) for an id whose event row exists, while the cloud has no refusal row for it or one with
     * another sig or reason. cloud: {event_id, sig, reason} as read. Queued again now, not in 24 h.
     */
    static List<String> requeueLost(Map<String, EventRefusals.Note> notes, List<String[]> cloud, Set<String> withRow) {
        Map<String, String[]> byId = new HashMap<>();
        for (String[] row : cloud) if (row != null && row.length >= 3 && row[0] != null) byId.put(row[0], row);
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, EventRefusals.Note> en : notes.entrySet()) {
            EventRefusals.Note n = en.getValue();
            if (n == null || n.isClear() || n.pending || !withRow.contains(en.getKey())) continue;
            String[] row = byId.get(en.getKey());
            if (row == null || !n.sig.equals(row[1]) || !n.reason.equals(row[2])) out.add(en.getKey());
        }
        return out;
    }

    /**
     * The ids a refusal of hers may stand for after this sync: the events she holds and the rows she
     * refused in it. null when nothing may be decided from an absence (not paired, or the active
     * download was incomplete, so some rows were never looked at).
     */
    static Set<String> standing(Result res) {
        if (!res.paired || !res.complete) return null;
        Set<String> out = new HashSet<>();
        for (EventRules.Event e : res.held) out.add(e.id);
        for (String[] r : res.refused) out.add(r[0]);
        return out;
    }

    /**
     * PH16 (round 4 verify bug 3): a refusal says her phone keeps the event and did not take that row.
     * For an id she neither holds nor refused in this sync that is no longer true (a new pairing code
     * dropped it, its own date left the window, the junk row she refused was deactivated): the cloud's
     * refusal rows of such ids, with a sig, are cleared. cloud: {event_id, sig, reason} as read;
     * standing: standing(res) (null: nothing is cleared). Returns {event_id, reason}, a reason 014 takes.
     */
    static List<String[]> noLongerRefused(List<String[]> cloud, Set<String> standing) {
        List<String[]> out = new ArrayList<>();
        if (standing == null) return out;
        for (String[] row : cloud) {
            if (row == null || row.length < 3 || row[0] == null || row[1] == null || row[1].isEmpty()) continue;
            if (standing.contains(row[0])) continue;
            out.add(new String[]{row[0], EventRefusals.reasonOrSignature(row[2])});
        }
        return out;
    }

    /**
     * Her refusal notes that are no longer true (noLongerRefused) and have no cloud row to clear: they
     * are forgotten, so they are never sent, never queued again and never fill the note cap.
     */
    static List<String> notesNoLongerTrue(Map<String, EventRefusals.Note> notes, List<String[]> cloud,
                                          Set<String> standing) {
        List<String> out = new ArrayList<>();
        if (standing == null) return out;
        Set<String> inCloud = new HashSet<>();
        for (String[] row : cloud) {
            if (row != null && row.length >= 2 && row[0] != null && row[1] != null && !row[1].isEmpty()) inCloud.add(row[0]);
        }
        for (Map.Entry<String, EventRefusals.Note> en : notes.entrySet()) {
            EventRefusals.Note n = en.getValue();
            if (n == null || n.isClear() || standing.contains(en.getKey()) || inCloud.contains(en.getKey())) continue;
            out.add(en.getKey());
        }
        return out;
    }

    /** The refusals GET is needed when a note stands, a row verified, or a deletion is remembered. */
    static boolean refusalsReadNeeded(Map<String, EventRefusals.Note> notes, Map<String, String> verifiedSigs) {
        if (!verifiedSigs.isEmpty()) return true;
        for (EventRefusals.Note n : notes.values()) if (n != null && !n.isClear()) return true;
        return false;
    }

    /**
     * The re-publishes to try now: none while the elder is out of the pilot family (blockedUntil),
     * else at most REPUBLISH_MAX whose next try (nextTry, by id) has come.
     */
    static List<EventRules.Event> republishBatch(List<EventRules.Event> candidates, Map<String, Long> nextTry,
                                                 long blockedUntil, long nowMs) {
        List<EventRules.Event> out = new ArrayList<>();
        if (nowMs < blockedUntil) return out;
        for (EventRules.Event e : candidates) {
            Long at = nextTry.get(e.id);
            if (at != null && at > nowMs) continue;
            out.add(e);
            if (out.size() == REPUBLISH_MAX) break;
        }
        return out;
    }
}
