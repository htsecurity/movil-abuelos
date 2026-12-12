package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Her agenda (migration 014, docs/AGENDA.md), pure Java (java.time only), so it runs in the JVM
 * self-test. An event is a date and an optional wall-clock time with NO zone: it is read in the
 * phone's own zone, like a paper calendar. Two notices per occurrence: the evening before (20:00,
 * card until 22:00) and the day itself (lead minutes before, card until an hour after the start;
 * all-day events at 10:00, card until 13:00). No voice between 22:00 and 07:00 unless the notice
 * itself falls in the night because the event does.
 */
final class EventRules {
    static final LocalTime EVENING = LocalTime.of(20, 0);
    static final LocalTime EVENING_CARD_END = LocalTime.of(22, 0);
    static final LocalTime ALL_DAY_NOTICE = LocalTime.of(10, 0);
    static final LocalTime ALL_DAY_CARD_END = LocalTime.of(13, 0);
    static final LocalTime NIGHT_START = LocalTime.of(22, 0);
    static final LocalTime NIGHT_END = LocalTime.of(7, 0);
    static final long SHIFTED_MIN_LEAD_MIN = 5;
    static final long TIMED_CARD_AFTER_START_MIN = 60;
    /** Once she has opened it, a card stays at most this long. */
    static final long SEEN_CARD_MIN = 30;
    static final long SECOND_VOICE_AFTER_MIN = 10;
    static final long RETRY_BUSY_MIN = 2;
    static final long RETRY_QUIET_MIN = 10;
    /** A sentence cut short (another voice, medicine) is tried again this much later. */
    static final long RETRY_CUT_MIN = 3;
    /** Spoken to the end at most this often per notice (the first time and one repeat). */
    static final int MAX_SPOKEN = 2;
    /** Cut short at most this often per notice; busy and quiet waits never count. */
    static final int MAX_CUT = 4;
    /** A night event never gets its day-of notice more than 1 h early when it would fall in the night. */
    static final long NIGHT_MAX_LEAD_MIN = 60;
    /** Same as the cap in 014: the phone keeps every active event the cloud may hold. */
    static final int MAX_EVENTS = 300;
    /** Acks older than this are skipped by 014's guard, so the phone stops sending them. */
    static final int ACK_DAYS_BACK = 7;
    static final int[] LEADS = {15, 30, 60, 120, 180};

    /** Why the phone would not show an event (elder_event_refusals.reason). */
    static final String REFUSED_SIGNATURE = "signature";
    static final String REFUSED_UNPAIRED = "unpaired";
    static final String REFUSED_INVALID = "invalid";
    /** A valid signature, but older than the version her phone holds or last accepted. */
    static final String REFUSED_OLDER = "older";
    /** A tombstone of an event she holds whose deletion does not verify or is not newer (kept). */
    static final String REFUSED_DELETION = "deletion";
    /** An active row of an event she saw deleted (verified), not newer than that deletion. */
    static final String REFUSED_DELETED = "deleted";

    enum Repeat { NONE, WEEKLY, YEARLY }

    enum Kind { DAY_BEFORE, SAME_DAY }

    enum Voice { SPEAK, WAIT_NIGHT, WAIT_BUSY, QUIET, DROP }

    private static final Pattern UUID = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final Pattern SIG = Pattern.compile("^[A-Za-z0-9+/]{43}=$");
    private static final LocalDate FIRST_DAY = LocalDate.of(1900, 1, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(2200, 12, 31);

    private EventRules() {}

    static final class Event {
        final String id;
        final String title;
        final String place;
        final LocalDate date;
        /** null = all day. */
        final LocalTime time;
        final Repeat repeat;
        final boolean dayBefore;
        final boolean sameDay;
        final int leadMin;
        /** schedule_changed_at as the cloud sent it, echoed in the acks. */
        final String version;
        final String sig;
        final long signedAt;

        Event(String id, String title, String place, LocalDate date, LocalTime time, Repeat repeat,
              boolean dayBefore, boolean sameDay, int leadMin, String version, String sig, long signedAt) {
            this.id = id;
            this.title = title;
            this.place = place == null ? "" : place;
            this.date = date;
            this.time = time;
            this.repeat = repeat;
            this.dayBefore = dayBefore;
            this.sameDay = sameDay;
            this.leadMin = leadMin;
            this.version = version == null ? "" : version;
            this.sig = sig == null ? "" : sig;
            this.signedAt = signedAt;
        }

        boolean allDay() {
            return time == null;
        }

        String repeatText() {
            return repeat.name().toLowerCase(Locale.ROOT);
        }

        /** The signed text (docs/AGENDA.md §3) for this elder. */
        String canonical(String elderId) {
            return EventSigning.canonical(elderId, id, title, place, date, time, repeatText(), dayBefore, sameDay,
                    leadMin, signedAt);
        }
    }

    // ---- a row from the cloud ----

    /** An event read from the cloud, or the reason it is refused (REFUSED_*). */
    static final class Checked {
        final Event event;
        final String refused;

        private Checked(Event event, String refused) {
            this.event = event;
            this.refused = refused;
        }
    }

    /**
     * Reads one elder_events row (raw strings as PostgREST sent them) and checks it: the shape and
     * the text rule, then the signature with her own pairing code (code empty: not paired), then
     * that it is not older than what this phone holds or remembers (signedFloor: the memory, and the
     * version it holds, so an evicted memory never lowers it). A floor failure is REFUSED_DELETED when
     * the memory is a deletion not older than the row, else REFUSED_OLDER: the signature itself is good.
     * id must already be a well-formed UUID (refusals are keyed by it).
     */
    static Checked check(String elderId, String code, Seen memory, Event held, String id, String title, String place,
                         String date, String time, String repeat, boolean dayBefore, boolean sameDay, int lead,
                         String version, String sig, long signedAt) {
        Event e = parse(id, title, place, date, time, repeat, dayBefore, sameDay, lead, version, sig, signedAt);
        if (e == null) return new Checked(null, REFUSED_INVALID);
        if (code == null || code.isEmpty()) return new Checked(null, REFUSED_UNPAIRED);
        if (!EventSigning.verifies(code, e.canonical(elderId), e.sig)) return new Checked(null, REFUSED_SIGNATURE);
        if (signedAt < signedFloor(memory, held)) {
            boolean deleted = memory != null && memory.deleted && signedAt <= memory.signedAt;
            return new Checked(null, deleted ? REFUSED_DELETED : REFUSED_OLDER);
        }
        return new Checked(e, null);
    }

    // ---- versions this phone accepted (docs/AGENDA.md §6.2) ----

    /** How long the phone remembers an event it accepted after the last time it saw it in the cloud. */
    static final long MEMORY_DAYS = 400;
    /** At most this many remembered events (the oldest seen go first). */
    static final int MEMORY_MAX = 2000;

    /**
     * What her phone knows of one event besides the version it holds: the newest signed_at it
     * accepted (or of the deletion it verified), whether that is a verified deletion (with its sig, to
     * clear a stale refusal of it), when it last saw the event, and when it last asked for it by id
     * (0 = not since it was last in the active download). A row missing from the cloud is NOT a
     * deletion: only a verified deletion sets deleted (docs/AGENDA.md §6.3).
     */
    static final class Seen {
        final long signedAt;
        final boolean deleted;
        final String delSig;
        final long seenMs;
        final long checkedMs;

        Seen(long signedAt, boolean deleted, String delSig, long seenMs, long checkedMs) {
            this.signedAt = signedAt;
            this.deleted = deleted;
            this.delSig = delSig == null ? "" : delSig;
            this.seenMs = seenMs;
            this.checkedMs = checkedMs;
        }

        Seen seenAt(long ms) {
            return new Seen(signedAt, deleted, delSig, ms, checkedMs);
        }

        Seen checkedAt(long ms) {
            return new Seen(signedAt, deleted, delSig, seenMs, ms);
        }
    }

    /**
     * The oldest signed_at this phone accepts for the event: never older than the newest it accepted
     * nor than the version it holds; after a verified deletion, strictly newer than that deletion
     * (the deleted version cannot come back as it was; a family edit always signs a newer one).
     */
    static long signedFloor(Seen s, Event held) {
        long floor = 0L;
        if (s != null) floor = s.deleted && s.signedAt < Long.MAX_VALUE ? s.signedAt + 1 : s.signedAt;
        if (held != null) floor = Math.max(floor, held.signedAt);
        return floor;
    }

    /**
     * The memory as stored: entries unseen for MEMORY_DAYS go, and past MEMORY_MAX the oldest seen go
     * first. The ids she holds are refreshed every sync (EventHold), so they are never the ones to go.
     */
    static Map<String, Seen> trimMemory(Map<String, Seen> memory, long nowMs) {
        Map<String, Seen> out = new HashMap<>(memory);
        long oldest = nowMs - MEMORY_DAYS * 24 * 60 * 60_000L;
        out.values().removeIf(s -> s.seenMs < oldest);
        if (out.size() > MEMORY_MAX) {
            List<Map.Entry<String, Seen>> all = new ArrayList<>(out.entrySet());
            all.sort((a, b) -> Long.compare(b.getValue().seenMs, a.getValue().seenMs));
            Map<String, Seen> newest = new HashMap<>();
            for (int i = 0; i < MEMORY_MAX; i++) newest.put(all.get(i).getKey(), all.get(i).getValue());
            return newest;
        }
        return out;
    }

    static boolean isUuid(String id) {
        return id != null && UUID.matcher(id).matches();
    }

    /** The row as an Event, or null when any field is not what 014 allows. */
    static Event parse(String id, String title, String place, String date, String time, String repeat,
                       boolean dayBefore, boolean sameDay, int lead, String version, String sig, long signedAt) {
        if (!isUuid(id) || sig == null || !SIG.matcher(sig).matches() || signedAt <= 0) return null;
        if (title == null || EventText.eventProblem(title, place == null ? "" : place) != null) return null;
        if (!validLead(lead)) return null;
        Repeat r = repeatOf(repeat);
        if (r == null) return null;
        try {
            LocalDate d = LocalDate.parse(date == null ? "" : date);
            if (d.isBefore(FIRST_DAY) || d.isAfter(LAST_DAY)) return null;
            LocalTime t = null;
            if (time != null && !time.isEmpty()) {
                t = LocalTime.parse(time);
                if (t.getSecond() != 0 || t.getNano() != 0) return null;
            }
            return new Event(id, title, place, d, t, r, dayBefore, sameDay, lead, version, sig, signedAt);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static Repeat repeatOf(String s) {
        if ("none".equals(s)) return Repeat.NONE;
        if ("weekly".equals(s)) return Repeat.WEEKLY;
        if ("yearly".equals(s)) return Repeat.YEARLY;
        return null;
    }

    static boolean validLead(int m) {
        for (int l : LEADS) if (l == m) return true;
        return false;
    }

    // ---- occurrences ----

    static boolean inNight(LocalTime t) {
        return !t.isBefore(NIGHT_START) || t.isBefore(NIGHT_END);
    }

    /** First occurrence on or after from; null when a one-off event is already past. 29 Feb → 28 Feb. */
    static LocalDate occurrenceOnOrAfter(Event e, LocalDate from) {
        if (!e.date.isBefore(from)) return e.date;
        switch (e.repeat) {
            case WEEKLY: {
                long days = ChronoUnit.DAYS.between(e.date, from);
                return e.date.plusWeeks((days + 6) / 7);
            }
            case YEARLY: {
                MonthDay md = MonthDay.from(e.date);
                LocalDate d = md.atYear(from.getYear());
                return d.isBefore(from) ? md.atYear(from.getYear() + 1) : d;
            }
            default:
                return null;
        }
    }

    static LocalDate nextAfter(Event e, LocalDate occ) {
        return e.repeat == Repeat.NONE ? null : occurrenceOnOrAfter(e, occ.plusDays(1));
    }

    static boolean isOccurrence(Event e, LocalDate day) {
        return day.equals(occurrenceOnOrAfter(e, day));
    }

    static List<LocalDate> occurrencesBetween(Event e, LocalDate from, LocalDate to) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = occurrenceOnOrAfter(e, from); d != null && !d.isAfter(to); d = nextAfter(e, d)) out.add(d);
        return out;
    }

    // ---- notices of one occurrence ----

    static final class Notice {
        final Event event;
        final LocalDate occ;
        final Kind kind;
        final LocalDateTime fireLocal;
        final ZonedDateTime fireAt;
        final ZonedDateTime cardUntil;
        final ZonedDateTime startsAt;
        /** Its own time is in the night because the event is (a 05:00 taxi): it speaks then. */
        final boolean speaksAtNight;
        /** Ids of identical events typed twice (itself first): one card, every one gets the acks. */
        List<String> twins;

        Notice(Event event, LocalDate occ, Kind kind, LocalDateTime fireLocal, ZonedDateTime fireAt,
               ZonedDateTime cardUntil, ZonedDateTime startsAt, boolean speaksAtNight) {
            this.event = event;
            this.occ = occ;
            this.kind = kind;
            this.fireLocal = fireLocal;
            this.fireAt = fireAt;
            this.cardUntil = cardUntil;
            this.startsAt = startsAt;
            this.speaksAtNight = speaksAtNight;
            this.twins = Collections.singletonList(event.id);
        }

        /**
         * Wall-clock key: a zone change does not deliver it twice; a new date or notice time does. The
         * evening notice is always at 20:00, so its key also holds the event's time (owner decision
         * E1): it told her «mañana a las 10:00», and a new time makes it a notice not given yet.
         */
        String key() {
            return keyFor(event.id);
        }

        String keyFor(String eventId) {
            String k = eventId + "|" + occ + "|" + kind + "|" + fireLocal;
            return kind == Kind.DAY_BEFORE ? k + "|" + eveningTimeOf(event) : k;
        }

        /** Marked delivered together, so deleting one twin never brings the notice back. */
        List<String> keysWithTwins() {
            List<String> out = new ArrayList<>();
            for (String id : twins) out.add(keyFor(id));
            return out;
        }

        boolean deliveredIn(Set<String> delivered) {
            for (String k : keysWithTwins()) if (delivered.contains(k)) return true;
            return false;
        }

        /** One card per occurrence: the day-of notice replaces the evening one. */
        String cardId() {
            return cardIdOf(event.id, occ);
        }
    }

    /** The event time an evening notice tells her, in its key: «10:00», or «all-day». */
    static String eveningTimeOf(Event e) {
        return e.allDay() ? "all-day" : e.time.toString();
    }

    static String cardIdOf(String eventId, LocalDate occ) {
        return "event:" + eventId + ":" + occ;
    }

    /** The occurrence date in a card id, or null. */
    static LocalDate occOfCard(String cardId) {
        if (cardId == null || !cardId.startsWith("event:")) return null;
        int at = cardId.lastIndexOf(':');
        try {
            return LocalDate.parse(cardId.substring(at + 1));
        } catch (DateTimeParseException | IndexOutOfBoundsException e) {
            return null;
        }
    }

    /** The occurrence date in a delivered key, or null. */
    static LocalDate occOfKey(String key) {
        String[] p = key == null ? new String[0] : key.split("\\|");
        if (p.length < 2) return null;
        try {
            return LocalDate.parse(p[1]);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static List<Notice> notices(Event e, LocalDate occ, ZoneId zone) {
        LocalDateTime startLocal = e.allDay() ? occ.atStartOfDay() : occ.atTime(e.time);
        ZonedDateTime start = ZonedDateTime.of(startLocal, zone); // gap → later, overlap → earlier offset
        LocalDateTime sameFire;
        LocalDateTime sameUntil;
        // Minutes before the start, counted on the real clock, or -1 when the notice is at a wall
        // time (all day, or moved to 07:00): a 03:30 start on the spring-forward night is still
        // told an hour before (01:30), not at 03:30 because 02:30 does not exist.
        long leadBeforeStart = -1;
        if (e.allDay()) {
            sameFire = occ.atTime(ALL_DAY_NOTICE);
            sameUntil = occ.atTime(ALL_DAY_CARD_END);
        } else {
            sameFire = startLocal.minusMinutes(e.leadMin);
            leadBeforeStart = e.leadMin;
            if (inNight(sameFire.toLocalTime())) {
                if (inNight(e.time)) {
                    // A night event (05:00 taxi): never woken more than an hour before it.
                    leadBeforeStart = Math.min(e.leadMin, NIGHT_MAX_LEAD_MIN);
                    sameFire = startLocal.minusMinutes(leadBeforeStart);
                } else {
                    leadBeforeStart = -1;
                    // A day event whose lead reaches into the night: told at 07:00 (or 5 min before).
                    LocalDateTime morning = occ.atTime(NIGHT_END);
                    LocalDateTime latest = startLocal.minusMinutes(SHIFTED_MIN_LEAD_MIN);
                    sameFire = morning.isBefore(latest) ? morning : latest;
                }
            }
            sameUntil = startLocal.plusMinutes(TIMED_CARD_AFTER_START_MIN);
        }
        List<Notice> out = new ArrayList<>();
        if (e.dayBefore) {
            LocalDateTime fire = occ.minusDays(1).atTime(EVENING);
            LocalDateTime until = occ.minusDays(1).atTime(EVENING_CARD_END);
            if (e.sameDay && sameFire.isBefore(until)) until = sameFire;
            if (until.isAfter(fire)) out.add(make(e, occ, Kind.DAY_BEFORE, fire, until, start, false, zone));
        }
        if (e.sameDay) {
            boolean speaks = !e.allDay() && inNight(sameFire.toLocalTime());
            ZonedDateTime fireAt = leadBeforeStart >= 0 ? start.minusMinutes(leadBeforeStart) : ZonedDateTime.of(sameFire, zone);
            out.add(new Notice(e, occ, Kind.SAME_DAY, sameFire, fireAt, ZonedDateTime.of(sameUntil, zone), start, speaks));
        }
        return out;
    }

    private static Notice make(Event e, LocalDate occ, Kind k, LocalDateTime fire, LocalDateTime until,
                               ZonedDateTime start, boolean night, ZoneId zone) {
        return new Notice(e, occ, k, fire, ZonedDateTime.of(fire, zone), ZonedDateTime.of(until, zone), start, night);
    }

    /** When a card she has opened (seenMs > 0) leaves her screens. */
    static long cardEndMs(long untilMs, long seenMs) {
        return seenMs > 0 ? Math.min(untilMs, seenMs + SEEN_CARD_MIN * 60_000L) : untilMs;
    }

    // ---- what is due, what is next ----

    /** Identical events (two relatives typed the same visit): groups, the first of each one stands for it. */
    static List<List<Event>> twinGroups(Collection<Event> events) {
        Map<String, List<Event>> out = new LinkedHashMap<>();
        for (Event e : events) {
            String k = e.title.trim().toLowerCase(Locale.ROOT) + "|" + e.date + "|" + e.time + "|" + e.repeat
                    + "|" + e.dayBefore + "|" + e.sameDay + "|" + e.leadMin;
            out.computeIfAbsent(k, x -> new ArrayList<>()).add(e);
        }
        return new ArrayList<>(out.values());
    }

    private static List<String> ids(List<Event> group) {
        List<String> out = new ArrayList<>();
        for (Event e : group) out.add(e.id);
        return out;
    }

    /**
     * What to deliver now, and what to mark done without delivering: an evening notice whose day-of
     * notice is also due. A skipped notice was never shown, so it never writes an ack.
     */
    static final class Due {
        final List<Notice> deliver = new ArrayList<>();
        final List<String> skip = new ArrayList<>();
    }

    /**
     * Notices whose time has come and whose card would still be on screen, not delivered yet (a twin's
     * delivery counts). Missed ones (phone off) are caught up; when the day-of notice is also due, the
     * evening one is skipped.
     */
    static Due due(Collection<Event> events, ZonedDateTime now, Set<String> delivered) {
        Due d = new Due();
        LocalDate today = now.toLocalDate();
        Map<String, Notice> byCard = new LinkedHashMap<>();
        for (List<Event> group : twinGroups(events)) {
            Event e = group.get(0);
            for (LocalDate occ : occurrencesBetween(e, today.minusDays(1), today.plusDays(2))) {
                for (Notice n : notices(e, occ, now.getZone())) {
                    n.twins = ids(group);
                    if (n.deliveredIn(delivered)) continue;
                    if (n.fireAt.isAfter(now) || !now.isBefore(n.cardUntil)) continue;
                    Notice prev = byCard.get(n.cardId());
                    if (prev == null) {
                        byCard.put(n.cardId(), n);
                        continue;
                    }
                    Notice keep = n.kind == Kind.SAME_DAY ? n : prev;
                    byCard.put(n.cardId(), keep);
                    d.skip.addAll((keep == n ? prev : n).keysWithTwins());
                }
            }
        }
        d.deliver.addAll(byCard.values());
        d.deliver.sort(Comparator.comparing((Notice n) -> n.fireAt).thenComparing(n -> n.startsAt));
        return d;
    }

    /** The next notice time after now not delivered yet, or null. */
    static ZonedDateTime nextFire(Collection<Event> events, ZonedDateTime now, Set<String> delivered) {
        ZonedDateTime best = null;
        for (List<Event> group : twinGroups(events)) {
            Event e = group.get(0);
            LocalDate occ = occurrenceOnOrAfter(e, now.toLocalDate().minusDays(1));
            for (int guard = 0; occ != null && guard < 4; guard++, occ = nextAfter(e, occ)) {
                boolean found = false;
                for (Notice n : notices(e, occ, now.getZone())) {
                    n.twins = ids(group);
                    if (!n.fireAt.isAfter(now) || n.deliveredIn(delivered)) continue;
                    if (best == null || n.fireAt.isBefore(best)) best = n.fireAt;
                    found = true;
                }
                if (found) break;
            }
        }
        return best;
    }

    /** Events with an occurrence on day, by start (all-day first), twins once. */
    static List<Event> eventsOn(Collection<Event> events, LocalDate day) {
        List<Event> out = new ArrayList<>();
        for (List<Event> group : twinGroups(events)) {
            if (isOccurrence(group.get(0), day)) out.add(group.get(0));
        }
        out.sort(Comparator.comparing((Event e) -> e.time == null ? LocalTime.MIN : e.time)
                .thenComparing(e -> e.title));
        return out;
    }

    // ---- part of a day, for PREGUNTAR (docs/AGENDA.md §10) ----

    static final int PART_MORNING = 1;
    static final int PART_AFTERNOON = 2;
    static final int PART_NIGHT = 3;
    /**
     * The morning runs 00:00-13:59 of its date, the afternoon 14:00-20:59, the night 21:00-23:59 and
     * also the small hours of the next date (before SMALL_HOURS_END). The one end of «esta noche» for
     * the card and PREGUNTAR: from 05:31 the voice says the time «de la mañana» («las seis menos
     * veintinueve de la mañana», SpokenTime), so it is no longer the night.
     */
    static final LocalTime SMALL_HOURS_END = LocalTime.of(5, 31);
    static final LocalTime AFTERNOON_FROM = LocalTime.of(14, 0);
    static final LocalTime NIGHT_FROM = LocalTime.of(21, 0);

    /**
     * True when an event of the day asked about falls in that part of it. nextDate: the event is on
     * the following date, where only its small hours (before 06:00) belong to the night asked about
     * («esta noche» and the Misa del Gallo at 00:30; they are also that date's morning, so a 05:00 taxi
     * is never missing from «mañana por la mañana»). All-day events are in every part of their own
     * date. Any other part value: the whole day.
     */
    static boolean inPart(Event e, boolean nextDate, int part) {
        return inPart(e, nextDate, part, null);
    }

    /**
     * inPart, asked at nowToday on the event's own date (null: asked another day). «¿Qué tengo esta
     * noche?» asked in the small hours (before SMALL_HOURS_END) is also the rest of the night she is
     * in: today's events from now until then (the 01:00 taxi asked at 00:30), counted in minutes, so
     * one that starts in the current minute is still there.
     */
    static boolean inPart(Event e, boolean nextDate, int part, LocalTime nowToday) {
        // Minutes only: an event that starts in the current minute has not gone yet (05:30 at 05:30:05).
        LocalTime minute = nowToday == null ? null : nowToday.truncatedTo(ChronoUnit.MINUTES);
        if (!nextDate && part == PART_NIGHT && minute != null && minute.isBefore(SMALL_HOURS_END)
                && e.time != null && !e.time.isBefore(minute) && e.time.isBefore(SMALL_HOURS_END)) {
            return true;
        }
        if (nextDate) return part == PART_NIGHT && e.time != null && e.time.isBefore(SMALL_HOURS_END);
        if (e.time == null) return true;
        switch (part) {
            case PART_MORNING: return e.time.isBefore(AFTERNOON_FROM);
            case PART_AFTERNOON: return !e.time.isBefore(AFTERNOON_FROM) && e.time.isBefore(NIGHT_FROM);
            case PART_NIGHT: return !e.time.isBefore(NIGHT_FROM);
            default: return true;
        }
    }

    // ---- voice ----

    /**
     * What to do now with the voice of a delivered notice. cardPending: the card is still on her
     * screens and unseen. untilMs: when the card goes. speaksAtNight: Notice.speaksAtNight.
     */
    static Voice voiceNow(ZonedDateTime now, long untilMs, boolean speaksAtNight, boolean cardPending,
                          boolean busy, boolean quiet) {
        if (!cardPending || now.toInstant().toEpochMilli() >= untilMs) return Voice.DROP;
        if (inNight(now.toLocalTime()) && !speaksAtNight) return Voice.WAIT_NIGHT;
        if (busy) return Voice.WAIT_BUSY;
        if (quiet) return Voice.QUIET;
        return Voice.SPEAK;
    }

    /** When to look again (epoch ms), or 0 when the card is gone by then. cut: a sentence was cut short. */
    static long retryAt(Voice v, boolean cut, ZonedDateTime now, long untilMs) {
        ZonedDateTime at;
        if (cut) {
            at = now.plusMinutes(RETRY_CUT_MIN);
        } else {
            switch (v) {
                case WAIT_NIGHT: {
                    LocalDate day = now.toLocalTime().isBefore(NIGHT_END) ? now.toLocalDate() : now.toLocalDate().plusDays(1);
                    at = ZonedDateTime.of(day.atTime(NIGHT_END), now.getZone());
                    break;
                }
                case WAIT_BUSY: at = now.plusMinutes(RETRY_BUSY_MIN); break;
                case QUIET: at = now.plusMinutes(RETRY_QUIET_MIN); break;
                default: return 0L;
            }
        }
        long ms = at.toInstant().toEpochMilli();
        return ms < untilMs ? ms : 0L;
    }

    /** One more time, 10 min after the first, for a timed day-of notice still unseen; else 0. */
    static long secondVoiceAt(boolean timedSameDay, long spokeAtMs, long startMs, long untilMs) {
        if (!timedSameDay) return 0L;
        long at = spokeAtMs + SECOND_VOICE_AFTER_MIN * 60_000L;
        return at < startMs && at < untilMs ? at : 0L;
    }

    static Set<String> keys(List<Notice> list) {
        Set<String> s = new HashSet<>();
        for (Notice n : list) s.addAll(n.keysWithTwins());
        return s;
    }

    // ---- acks after a new schedule (docs/AGENDA.md §6) ----

    /**
     * A notice time of an ack still stands under e's new schedule: her phone gave that notice and the
     * new schedule still has it (same occurrence, kind and wall time, and for the evening notice the
     * same event time). A new time drops the old day-of one and the evening one already given; the
     * phone gives the evening one again with the new time if its card would still be up (due()).
     */
    static boolean noticeStands(Event e, LocalDate occ, ZoneId zone, Set<String> delivered, String key) {
        return key != null && delivered.contains(key) && keys(notices(e, occ, zone)).contains(key);
    }

    /**
     * With a notice time still standing, «said» or «seen» at atMs stands only if it came before the
     * first notice the new schedule dropped: from then on it was about that one (Long.MAX_VALUE: none).
     */
    static boolean saidOrSeenStands(long atMs, long firstDroppedMs) {
        return atMs < firstDroppedMs;
    }

    /**
     * One ack row as the phone keeps it: the four times in epoch ms (null = not there; an unreadable
     * notice time is Long.MIN_VALUE, an unreadable «said» or «seen» Long.MAX_VALUE) and the keys of
     * the notices behind the two notice times.
     */
    static final class AckTimes {
        final Long dayBefore;
        final String dayBeforeKey;
        final Long sameDay;
        final String sameDayKey;
        final Long spoken;
        final Long seen;

        AckTimes(Long dayBefore, String dayBeforeKey, Long sameDay, String sameDayKey, Long spoken, Long seen) {
            this.dayBefore = dayBefore;
            this.dayBeforeKey = dayBefore == null ? null : dayBeforeKey;
            this.sameDay = sameDay;
            this.sameDayKey = sameDay == null ? null : sameDayKey;
            this.spoken = spoken;
            this.seen = seen;
        }
    }

    /** What a new schedule leaves of one ack row: the times kept (null: the row goes) and the evening keys no longer given. */
    static final class AckChange {
        final AckTimes kept;
        final List<String> forget;

        AckChange(AckTimes kept, List<String> forget) {
            this.kept = kept;
            this.forget = Collections.unmodifiableList(new ArrayList<>(forget));
        }
    }

    /**
     * One ack row of occurrence occ under e's new schedule (docs/AGENDA.md §6.4): a notice time stays
     * only if it still stands; «said» and «seen» only if a notice stands and they came before the
     * first dropped one. An evening notice that does not stand, also because occ is no longer a day
     * of the event, leaves «given» (forget), so a change back is told again (docs/AGENDA.md §6.4).
     */
    static AckChange reschedule(Event e, LocalDate occ, AckTimes row, ZoneId zone, Set<String> delivered) {
        List<String> forget = new ArrayList<>();
        boolean day = isOccurrence(e, occ);
        boolean keepBefore = day && row.dayBefore != null && noticeStands(e, occ, zone, delivered, row.dayBeforeKey);
        boolean keepSame = day && row.sameDay != null && noticeStands(e, occ, zone, delivered, row.sameDayKey);
        long firstDropped = Long.MAX_VALUE;
        if (row.dayBefore != null && !keepBefore) {
            firstDropped = Math.min(firstDropped, row.dayBefore);
            if (row.dayBeforeKey != null) forget.add(row.dayBeforeKey);
        }
        if (row.sameDay != null && !keepSame) firstDropped = Math.min(firstDropped, row.sameDay);
        if (!keepBefore && !keepSame) return new AckChange(null, forget); // nothing of the new schedule given yet
        Long spoken = row.spoken != null && saidOrSeenStands(row.spoken, firstDropped) ? row.spoken : null;
        Long seen = row.seen != null && saidOrSeenStands(row.seen, firstDropped) ? row.seen : null;
        return new AckChange(new AckTimes(keepBefore ? row.dayBefore : null, row.dayBeforeKey,
                keepSame ? row.sameDay : null, row.sameDayKey, spoken, seen), forget);
    }

    // ---- what the phone downloads (docs/AGENDA.md §6.2) ----

    /**
     * The rows her phone uses and stores: every repeating event, and one-off events from yesterday on.
     * The download itself has no date filter, so a phone whose date is wrong never takes an event it
     * could not see for one that left the cloud. A date it cannot read counts as in (it is refused).
     */
    static boolean inUseWindow(String repeat, String date, LocalDate today) {
        if (!"none".equals(repeat)) return true;
        try {
            return !LocalDate.parse(date == null ? "" : date).isBefore(today.minusDays(1));
        } catch (DateTimeParseException e) {
            return true;
        }
    }

    // ---- uploads ----

    /**
     * After an upload of acks or refusals, one row is settled (sent, or refused for good and dropped)
     * only on 2xx, or on 400/409/422 (the server judged that row) while another row passed. Every
     * other answer (401, 403, 404, 408, 429, 5xx, no network) keeps it for the next sync.
     */
    static boolean rowSettled(int code, boolean anotherRowPassed) {
        if (code >= 200 && code < 300) return true;
        return anotherRowPassed && (code == 400 || code == 409 || code == 422);
    }

    /** A refused batch is retried row by row only when the server judged the rows. */
    static boolean retryRowByRow(int batchCode) {
        return batchCode == 400 || batchCode == 409 || batchCode == 422;
    }
}
