package org.abueloos.familia;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Her agenda as the family app sees it (docs/AGENDA.md), pure JDK so tools/AgendaRulesSelfTest.java
 * runs it on a plain JVM: the signed text and its signature (§3), the text rule (§5, a copy of the
 * phone's EventText), the notice times (§7, a copy of the phone's EventRules), the status pill, the
 * list sections and the cloud answers. There is no shared module between the apps: drift is caught
 * by the shared vectors, samples and time cases in the self-tests.
 */
final class AgendaRules {
    private AgendaRules() {}

    // ==========================================================================================
    // One event as stored in elder_events (immutable)

    static final String REPEAT_NONE = "none";
    static final String REPEAT_WEEKLY = "weekly";
    static final String REPEAT_YEARLY = "yearly";
    static final int[] LEADS = {15, 30, 60, 120, 180};
    static final int DEFAULT_LEAD = 60;
    /** Same caps as migration 014. */
    static final int MAX_ACTIVE = 300;

    static final class Row {
        final String id;
        final String elderId;
        final String title;
        final String place;
        /** yyyy-MM-dd, her wall-clock date. */
        final String date;
        /** HH:MM, or "" for all day. */
        final String time;
        final String repeat;
        final boolean dayBefore;
        final boolean sameDay;
        final int lead;
        final String sig;
        final long signedAt;

        Row(String id, String elderId, String title, String place, String date, String time, String repeat,
            boolean dayBefore, boolean sameDay, int lead, String sig, long signedAt) {
            this.id = id == null ? "" : id;
            this.elderId = elderId == null ? "" : elderId;
            this.title = title == null ? "" : title;
            this.place = place == null ? "" : place;
            this.date = date == null ? "" : date;
            this.time = timeText(time);
            this.repeat = repeat == null ? REPEAT_NONE : repeat;
            this.dayBefore = dayBefore;
            this.sameDay = sameDay;
            this.lead = lead;
            this.sig = sig == null ? "" : sig;
            this.signedAt = signedAt;
        }

        boolean allDay() {
            return time.isEmpty();
        }

        String canonical() {
            return AgendaRules.canonical(elderId, id, title, place, date, time, repeat, dayBefore, sameDay, lead, signedAt);
        }

        /** The same row signed now with the pairing code (null when the code is not valid). */
        Row signed(String code, long signedAtMs) {
            Row unsigned = new Row(id, elderId, title, place, date, time, repeat, dayBefore, sameDay, lead, "", signedAtMs);
            String s = sign(code, unsigned.canonical());
            if (s == null) return null;
            return new Row(id, elderId, title, place, date, time, repeat, dayBefore, sameDay, lead, s, signedAtMs);
        }

        /**
         * The same fields and sig with no signed_at: how a change the cloud did not take is kept on its
         * row (its sig still tells an answer lost on the way, its signed_at must never count again).
         */
        Row withoutSignedAt() {
            return new Row(id, elderId, title, place, date, time, repeat, dayBefore, sameDay, lead, sig, 0L);
        }

        /** Same signed fields (sig and signed_at aside). */
        boolean sameContent(Row o) {
            return o != null && id.equals(o.id) && elderId.equals(o.elderId) && title.equals(o.title)
                    && place.equals(o.place) && date.equals(o.date) && time.equals(o.time) && repeat.equals(o.repeat)
                    && dayBefore == o.dayBefore && sameDay == o.sameDay && lead == o.lead;
        }

        /** The schedule part, or null when the date or time cannot be read. */
        Sched sched() {
            try {
                LocalDate d = LocalDate.parse(date);
                LocalTime t = time.isEmpty() ? null : LocalTime.parse(time);
                return new Sched(d, t, repeat, dayBefore, sameDay, lead);
            } catch (DateTimeParseException e) {
                return null;
            }
        }
    }

    /**
     * Columns of the signed fields that differ from base (elder_events names), in a fixed order. A
     * PATCH sends only these plus sig and signed_at (docs/AGENDA.md §4).
     */
    static List<String> changedColumns(Row base, Row now) {
        List<String> out = new ArrayList<>();
        if (!base.title.equals(now.title)) out.add("title");
        if (!base.place.equals(now.place)) out.add("place");
        if (!base.date.equals(now.date)) out.add("event_date");
        if (!base.time.equals(now.time)) out.add("event_time");
        if (!base.repeat.equals(now.repeat)) out.add("repeat");
        if (base.dayBefore != now.dayBefore) out.add("remind_day_before");
        if (base.sameDay != now.sameDay) out.add("remind_same_day");
        if (base.lead != now.lead) out.add("lead_minutes");
        return out;
    }

    // ==========================================================================================
    // Signature (docs/AGENDA.md §3; the same HMAC-SHA256 as docs/REMOTE_ORDERS.md §2)

    static final String MAGIC = "agenda-v1";

    /** HH:MM from what the cloud or a form gives («10:00:00», «10:00», «9:05»); "" for none or unreadable. */
    static String timeText(String t) {
        if (t == null) return "";
        String s = t.trim();
        if (s.isEmpty() || "null".equals(s)) return "";
        try {
            LocalTime lt = LocalTime.parse(s.length() == 4 ? "0" + s : s);
            return String.format(Locale.ROOT, "%02d:%02d", lt.getHour(), lt.getMinute());
        } catch (DateTimeParseException e) {
            return "";
        }
    }

    static String canonical(String elderId, String id, String title, String place, String date, String time,
                            String repeat, boolean dayBefore, boolean sameDay, int lead, long signedAt) {
        return MAGIC + "\n" + elderId + "\n" + id + "\n" + title + "\n" + place + "\n" + date + "\n"
                + timeText(time) + "\n" + repeat + "\n" + dayBefore + "\n" + sameDay + "\n" + lead + "\n" + signedAt;
    }

    /** Base64 (standard, padded) HMAC-SHA256 with the normalized pairing code; null if the code is not valid. */
    static String sign(String code, String canonical) {
        String norm = RemoteSigning.normalizeCode(code);
        if (norm == null) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(norm.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return java.util.Base64.getEncoder().encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            return null;
        }
    }

    /**
     * signed_at of a new version: max(now, the highest signed_at known + 1), because her phone and 014
     * refuse a version older than one they took, and another relative's clock may run ahead of this
     * one (even by more than a day, if this phone's clock is behind). 014 keeps every signed_at in the
     * cloud within a day of its clock, so the +1 cannot overflow; it saturates anyway.
     */
    static long nextSignedAt(long nowMs, long previous) {
        long after = previous == Long.MAX_VALUE ? Long.MAX_VALUE : previous + 1;
        return Math.max(nowMs, after);
    }

    /**
     * signed_at for a save, from the versions that reached the cloud or may still reach it: the cloud
     * row, the change still waiting to go (it may have landed with its answer lost) and the last
     * record verified here, an active version or a deletion (null when there is none). A change the cloud refused or that met a
     * conflict is never one of them: its signed_at (a clock ahead, 22023) would push every later save
     * ahead too, so it is not even kept (Row.withoutSignedAt).
     */
    static long signedAtForSave(long nowMs, Row cloud, Row waiting, Row lastVerified) {
        long previous = 0;
        for (Row r : new Row[]{cloud, waiting, lastVerified}) if (r != null) previous = Math.max(previous, r.signedAt);
        return nextSignedAt(nowMs, previous);
    }

    /** The row verifies with this code: its sig is the HMAC of its canonical text. */
    static boolean verifies(Row r, String code) {
        if (r == null || code == null) return false;
        String s = sign(code, r.canonical());
        return s != null && s.equals(r.sig);
    }

    /** The same row to the byte: every signed field, the sig and signed_at. */
    static boolean identical(Row a, Row b) {
        return a != null && b != null && a.sameContent(b) && a.sig.equals(b.sig) && a.signedAt == b.signedAt;
    }

    /** The cloud row verifies with the pairing code of now (docs/AGENDA.md §4.3). */
    static final int TRUST_OK = 0;
    /** It does not, but it is exactly the last version verified here: signed before a new pairing. */
    static final int TRUST_OLD_CODE = 1;
    /** Changed outside the app, or an older version put back: never shown as the family's, never signed. */
    static final int TRUST_TAMPERED = 2;
    /** Not paired here: nothing can be checked, nothing is labelled. */
    static final int TRUST_UNKNOWN = 3;
    /** It verifies, but this app verified a newer version of it: a genuine older one put back (B3). */
    static final int TRUST_OLDER = 4;
    /** It verifies, but this app verified a newer deletion of it: it came back after being deleted. */
    static final int TRUST_CAME_BACK = 5;

    /**
     * How far the family app trusts an active cloud row (docs/AGENDA.md §4.3, F3). lastVerified: the
     * newest active version of this event this app saw verify; lastDeletion: the newest deletion it
     * saw verify (at most one of the two is set, the newer one). A row that verifies is never
     * TAMPERED: an older one is OLDER, or CAME_BACK after a newer deletion.
     */
    static int trust(Row cloud, Row lastVerified, Row lastDeletion, String code) {
        if (code == null || RemoteSigning.normalizeCode(code) == null) return TRUST_UNKNOWN;
        if (verifies(cloud, code)) {
            if (lastDeletion != null && lastDeletion.signedAt > cloud.signedAt) return TRUST_CAME_BACK;
            if (lastVerified != null && lastVerified.signedAt > cloud.signedAt) return TRUST_OLDER;
            return TRUST_OK;
        }
        if (identical(cloud, lastVerified)) return TRUST_OLD_CODE;
        return TRUST_TAMPERED;
    }

    static int trust(Row cloud, Row lastVerified, String code) {
        return trust(cloud, lastVerified, null, code);
    }

    // ---- deletions (docs/AGENDA.md §3, «Firma de un borrado») and ids (§3, «Identificador de una cita») ----

    static final String DELETE_MAGIC = "agenda-delete-v1";

    /** The signed text of a deletion: magic, elder, id, signed_at (a tombstone's content is not signed). */
    static String deletionCanonical(String elderId, String id, long signedAt) {
        return DELETE_MAGIC + "\n" + elderId + "\n" + id + "\n" + signedAt;
    }

    static String signDeletion(String code, String elderId, String id, long signedAt) {
        return sign(code, deletionCanonical(elderId, id, signedAt));
    }

    static boolean verifiesDeletion(String code, String elderId, String id, long signedAt, String sig) {
        if (code == null || sig == null || sig.isEmpty()) return false;
        String s = signDeletion(code, elderId, id, signedAt);
        return s != null && s.equals(sig);
    }

    /**
     * An event id bound to its elder (014's elder_events_id_ok): the first 16 hex digits of sha256(elder
     * + "/" + the id's last 17 characters), then the id's last 18 characters. Idempotent.
     */
    static String bindId(String elderId, String uuid) {
        String x = uuid == null ? "" : uuid.toLowerCase(Locale.ROOT);
        if (x.length() != 36) return x;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((elderId + "/" + x.substring(19)).getBytes(StandardCharsets.UTF_8));
            StringBuilder h = new StringBuilder();
            for (int i = 0; i < 8; i++) h.append(String.format(Locale.ROOT, "%02x", d[i] & 0xff));
            return h.substring(0, 8) + "-" + h.substring(8, 12) + "-" + h.substring(12, 16) + x.substring(18);
        } catch (java.security.NoSuchAlgorithmException e) {
            return x;
        }
    }

    /** A tombstone as this app lists it (F2): hidden, or one of the states with «Borrar». */
    static final int TOMB_HIDDEN = 0;
    static final int TOMB_STALE_DELETION = 1;
    static final int TOMB_DELETED = 2;
    static final int TOMB_DELETION_REFUSED = 3;
    static final int TOMB_UNCONFIRMED = 4;

    /**
     * F2, first match wins. tomb: the inactive row (its sig and signed_at are the deletion's);
     * lastVerified: this app's last verified active version (null = none); refusal: her phone's.
     */
    static int tombstoneState(Row tomb, Row lastVerified, String code, String[] refusal) {
        if (code == null || RemoteSigning.normalizeCode(code) == null) return TOMB_HIDDEN;
        boolean ver = verifiesDeletion(code, tomb.elderId, tomb.id, tomb.signedAt, tomb.sig);
        return tombstoneState(tomb, ver, lastVerified, false, refusal);
    }

    /**
     * F2 with the deletion already checked (AgendaStore caches it: N-10, review L2). remembered: this
     * app keeps a verified deletion of this id (F5), so it «remembers the id» even with no active
     * version left (review L6: a deletion verified here, then signed again with junk, is listed).
     * The caller checks that a pairing code is set here.
     */
    static int tombstoneState(Row tomb, boolean deletionVerifies, Row lastVerified, boolean remembered,
                              String[] refusal) {
        boolean ref = refusalCounts(refusal, tomb.sig);
        if (deletionVerifies && lastVerified != null && lastVerified.signedAt > tomb.signedAt) return TOMB_STALE_DELETION;
        if (deletionVerifies) return ref ? TOMB_DELETION_REFUSED : TOMB_DELETED;
        if (lastVerified != null || remembered || ref) return TOMB_UNCONFIRMED;
        return TOMB_HIDDEN;
    }

    static boolean tombListed(int state) {
        return state != TOMB_HIDDEN && state != TOMB_DELETED;
    }

    /** Where an active row goes (F7): hidden, its usual section, or «Para revisar». */
    static final int LIST_HIDDEN = 0;
    static final int LIST_NORMAL = 1;
    static final int LIST_REVIEW = 2;

    /**
     * F7: a row dated within the sections stays there with its pill; a past or unreadable one is hidden
     * only when this app trusts it (or cannot check it) and her phone did not refuse it, else it goes
     * to «Para revisar». section: AgendaRules.section of its occurrence (< 0: past), or < 0 when unreadable.
     */
    static int listing(int trust, boolean refusalCounts, int section) {
        if (section >= 0) return LIST_NORMAL;
        boolean trusted = trust == TRUST_OK || trust == TRUST_OLD_CODE || trust == TRUST_UNKNOWN;
        return trusted && !refusalCounts ? LIST_HIDDEN : LIST_REVIEW;
    }

    /**
     * F4/N2: a delete landed only when exactly one row came back, inactive, with the sig this app sent.
     * activeFlags/sigs: the rows of the answer.
     */
    static boolean deleteLanded(int rows, boolean active, String sig, String sentSig) {
        return rows == 1 && !active && sentSig != null && !sentSig.isEmpty() && sentSig.equals(sig);
    }

    /**
     * F5/N7: the record of a deletion this app verified: the deletion's sig and signed_at on the last
     * active version verified here (its date and repeat prune it), else on today's date, no repeat.
     */
    static Row deletionRecord(Row tomb, Row lastVerified, LocalDate today) {
        Row base = lastVerified != null ? lastVerified
                : new Row(tomb.id, tomb.elderId, tomb.title, tomb.place, today.toString(), "", REPEAT_NONE, true, true,
                DEFAULT_LEAD, "", 0);
        return new Row(base.id, base.elderId, base.title, base.place, base.date, base.time, base.repeat, base.dayBefore,
                base.sameDay, base.lead, tomb.sig, tomb.signedAt);
    }

    /**
     * A change held after another relative's (F1 of the review): the columns I changed from the
     * version I started on (base), applied on top of theirs; theirs stays for every other column.
     */
    static Row mergeOnto(Row base, Row mine, Row theirs) {
        List<String> cols = changedColumns(base, mine);
        return new Row(theirs.id, theirs.elderId,
                cols.contains("title") ? mine.title : theirs.title,
                cols.contains("place") ? mine.place : theirs.place,
                cols.contains("event_date") ? mine.date : theirs.date,
                cols.contains("event_time") ? mine.time : theirs.time,
                cols.contains("repeat") ? mine.repeat : theirs.repeat,
                cols.contains("remind_day_before") ? mine.dayBefore : theirs.dayBefore,
                cols.contains("remind_same_day") ? mine.sameDay : theirs.sameDay,
                cols.contains("lead_minutes") ? mine.lead : theirs.lead, "", 0);
    }

    /** Columns both relatives changed from base, to different values: mine wins there, and the family is told. */
    static List<String> changedByBoth(Row base, Row mine, Row theirs) {
        List<String> out = new ArrayList<>();
        List<String> other = changedColumns(base, theirs);
        for (String c : changedColumns(base, mine)) {
            if (other.contains(c) && changedColumns(mine, theirs).contains(c)) out.add(c);
        }
        return out;
    }

    /** «la hora», «el día y el sitio»: the columns as the family says them. */
    static String columnsText(List<String> cols) {
        List<String> words = new ArrayList<>();
        for (String c : cols) {
            switch (c) {
                case "title": words.add("qué es"); break;
                case "place": words.add("el sitio"); break;
                case "event_date": words.add("el día"); break;
                case "event_time": words.add("la hora"); break;
                case "repeat": words.add("si se repite"); break;
                default: if (!words.contains("los avisos")) words.add("los avisos"); break;
            }
        }
        if (words.isEmpty()) return "";
        if (words.size() == 1) return words.get(0);
        return String.join(", ", words.subList(0, words.size() - 1)) + " y " + words.get(words.size() - 1);
    }

    // ==========================================================================================
    // Text rule (docs/AGENDA.md §5): a copy of the phone's EventText and of agenda_text_ok in 014

    static final int TITLE_MAX = 40;
    static final int PLACE_MAX = 40;

    static final String TOO_LONG = "too long";
    static final String EMPTY = "empty";
    static final String ODD_CHAR = "invisible";
    static final String LINK = "link";
    static final String NUMBER = "number";

    private static final Pattern ODD = Pattern.compile(
            "[\\p{Cntrl}\\u0080-\\u009F\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180E\\u200B-\\u200F"
            + "\\u2028\\u2029\\u202A-\\u202E\\u2060-\\u206F\\u2800\\u3164\\uFEFF\\uFFA0\\uFFF9-\\uFFFB"
            + "\\x{E0000}-\\x{E007F}\\u00B2\\u00B3\\u00B9\\u0660-\\u0669\\u06F0-\\u06F9\\u0966-\\u096F"
            + "\\u2070-\\u2079\\u2080-\\u2089\\u2460-\\u249B\\u24EA-\\u24FF\\u2776-\\u2793\\uFF10-\\uFF19"
            + "\\x{1D7CE}-\\x{1D7FF}]");
    /** A gap between the digits of one number: anything but a digit or a Latin letter (º and ª count as letters). */
    private static final String GAP = "[^0-9A-Za-z\\u00AA\\u00BA\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u024F]";
    /** The dot of a domain, also full-width and ideographic. */
    private static final String DOT = "[.\\u3002\\uFF0E\\uFF61]";
    private static final String SPACE = "[ \\u00A0\\u202F]";
    /** Endings that are never Spanish words: a link even with spaces around the dot («caixabank. com»). */
    private static final String STRONG_ENDINGS = "com|net|org|xyz|io|eu|gd|tk|ws|biz|icu|buzz|ru|cn|uk|ly|cf|gq|support"
            + "|help|shop|store|click|bank|secure|services";
    /** Every known ending: a link glued after the dot, or with spaces after it at the end of the text («bbva. es»). */
    private static final String ENDINGS = "com|net|org|es|info|xyz|top|ly|me|io|eu|gd|co|cc|tk|ws|biz|pro|click|link"
            + "|online|site|app|shop|store|live|vip|bank|cat|gal|eus|fr|pt|uk|de|it|ru|cn|us|tv|to|be|ch|nl|ml|ga|cf|gq"
            + "|buzz|icu|fun|club|bit|lat|mx|ar|cl|support|help|page|web|tech|center|services|secure|pay|cash|email|mobi"
            + "|digital|cloud|news|today|space|website";
    /** A scheme, www., a domain with a path, a known ending (docs/AGENDA.md §5). ASCII case-insensitive. */
    private static final Pattern LINK_RX = Pattern.compile("(?i)([a-z]{2,10}://|www" + SPACE + "{0,2}" + DOT
            + "|[a-z0-9-]" + DOT + "[a-z]{2,}/"
            + "|[a-z0-9-]" + SPACE + "{0,2}" + DOT + SPACE + "{0,2}(" + STRONG_ENDINGS + ")(?![a-z0-9])"
            + "|[a-z0-9-]" + SPACE + "{0,2}" + DOT + "(" + ENDINGS + ")(?![a-z0-9])"
            + "|[a-z0-9-]" + SPACE + "{0,2}" + DOT + SPACE + "{1,2}(" + ENDINGS + ")(?![a-z0-9 \\u00A0\\u202F]))");
    /** A date that is not glued to more digits (taken out before the phone check). */
    private static final Pattern DATE = Pattern.compile("(?<![0-9])(?<![0-9]" + GAP + "{1,3})("
            + "(19|20)[0-9]{2}[./-](0?[1-9]|1[0-2])[./-](0?[1-9]|[12][0-9]|3[01])"
            + "|(0?[1-9]|[12][0-9]|3[01])[./-](0?[1-9]|1[0-2])[./-]((19|20)[0-9]{2}|[0-9]{2})"
            + "|(0?[1-9]|[12][0-9]|3[01])/(0?[1-9]|1[0-2]))(?![0-9])(?!" + GAP + "{1,3}[0-9]{3})");
    /** A time (10:30, 10.30, 10h30) that is not glued to more digits. */
    private static final Pattern TIME = Pattern.compile("(?<![0-9])(?<![0-9]" + GAP + "{1,3})"
            + "([01]?[0-9]|2[0-3])[.:hH][0-5][0-9](?![0-9])(?!" + GAP + "{1,3}[0-9]{3})");
    /** 9 or more digits joined by anything but letters (spaces, dots, commas, dashes, brackets, emoji...). */
    private static final Pattern PHONE = Pattern.compile("[0-9](?:" + GAP + "*[0-9]){8,}");

    static boolean hasPhone(String t) {
        String s = DATE.matcher(oneUnitPerCharacter(t)).replaceAll(" # ");
        s = TIME.matcher(s).replaceAll(" # ");
        return PHONE.matcher(s).find();
    }

    /**
     * Postgres counts an emoji as one character, Java as two: the gaps of the phone check
     * ({1,3}) count characters, so each character above U+FFFF becomes one «#» (it is a gap
     * either way: not a digit, not a Latin letter).
     */
    private static String oneUnitPerCharacter(String t) {
        StringBuilder out = new StringBuilder(t.length());
        t.codePoints().forEach(cp -> {
            if (Character.isSupplementaryCodePoint(cp)) out.append('#');
            else out.append((char) cp);
        });
        return out.toString();
    }

    /** null when the text passes (agenda_text_ok(t, min, max)), else TOO_LONG, EMPTY, ODD_CHAR, LINK or NUMBER. */
    static String problem(String t, int min, int max) {
        if (t == null || t.codePointCount(0, t.length()) > max) return TOO_LONG;
        String trimmed = trimSpaces(t);
        if (trimmed.codePointCount(0, trimmed.length()) < min) return EMPTY;
        if (ODD.matcher(t).find()) return ODD_CHAR;
        if (LINK_RX.matcher(t).find()) return LINK;
        if (hasPhone(t)) return NUMBER;
        return null;
    }

    /** Where the rule failed: "title" or "place", plus the problem; null when both pass. */
    static String[] eventProblem(String title, String place) {
        String p = problem(title, 1, TITLE_MAX);
        if (p != null) return new String[]{"title", p};
        String pl = place == null ? "" : place;
        p = problem(pl, 0, PLACE_MAX);
        if (p != null) return new String[]{"place", p};
        return hasPhone(title + " " + pl) ? new String[]{"place", NUMBER} : null;
    }

    /** What the family reads for a problem of eventProblem (docs/AGENDA.md §5 and design §7). */
    static String problemText(String[] problem) {
        if (problem == null) return null;
        boolean place = "place".equals(problem[0]);
        switch (problem[1]) {
            case TOO_LONG:
            case EMPTY:
                return place ? "Escribe dónde en 40 letras como mucho." : "Escribe qué es (hasta 40 letras).";
            case LINK:
                return "Quita la dirección web: su móvil no lee enlaces. Si es un punto sin espacio, pon un espacio detrás.";
            case NUMBER:
                return "Quita el número de teléfono: su móvil no lee números largos.";
            default:
                return "Hay un carácter raro; escríbelo de nuevo.";
        }
    }

    /**
     * What is stored and signed from a form field: any run of whitespace (a pasted line break too)
     * becomes one space, and the ends are trimmed. The phone shows exactly the signed text.
     */
    static String cleanInput(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    private static String trimSpaces(String t) {
        int a = 0;
        int b = t.length();
        while (a < b && t.charAt(a) == ' ') a++;
        while (b > a && t.charAt(b - 1) == ' ') b--;
        return t.substring(a, b);
    }

    // ==========================================================================================
    // Notice times (docs/AGENDA.md §7): the same numbers as the phone's EventRules

    static final LocalTime EVENING = LocalTime.of(20, 0);
    static final LocalTime EVENING_CARD_END = LocalTime.of(22, 0);
    static final LocalTime ALL_DAY_NOTICE = LocalTime.of(10, 0);
    static final LocalTime ALL_DAY_CARD_END = LocalTime.of(13, 0);
    static final LocalTime NIGHT_START = LocalTime.of(22, 0);
    static final LocalTime NIGHT_END = LocalTime.of(7, 0);
    static final long SHIFTED_MIN_LEAD_MIN = 5;
    static final long TIMED_CARD_AFTER_START_MIN = 60;
    static final long NIGHT_MAX_LEAD_MIN = 60;

    static final class Sched {
        final LocalDate date;
        /** null = all day. */
        final LocalTime time;
        final String repeat;
        final boolean dayBefore;
        final boolean sameDay;
        final int lead;

        Sched(LocalDate date, LocalTime time, String repeat, boolean dayBefore, boolean sameDay, int lead) {
            this.date = date;
            this.time = time;
            this.repeat = repeat;
            this.dayBefore = dayBefore;
            this.sameDay = sameDay;
            this.lead = lead;
        }
    }

    static boolean inNight(LocalTime t) {
        return !t.isBefore(NIGHT_START) || t.isBefore(NIGHT_END);
    }

    /** First occurrence on or after from; null when a one-off is already past. 29 Feb → 28 Feb. */
    static LocalDate occurrenceOnOrAfter(Sched s, LocalDate from) {
        if (!s.date.isBefore(from)) return s.date;
        if (REPEAT_WEEKLY.equals(s.repeat)) {
            long days = ChronoUnit.DAYS.between(s.date, from);
            return s.date.plusWeeks((days + 6) / 7);
        }
        if (REPEAT_YEARLY.equals(s.repeat)) {
            MonthDay md = MonthDay.from(s.date);
            LocalDate d = md.atYear(from.getYear());
            return d.isBefore(from) ? md.atYear(from.getYear() + 1) : d;
        }
        return null;
    }

    static boolean isOccurrence(Sched s, LocalDate day) {
        return day.equals(occurrenceOnOrAfter(s, day));
    }

    static final int DAY_BEFORE = 0;
    static final int SAME_DAY = 1;

    /** One notice of one occurrence, in her wall-clock time. */
    static final class Notice {
        final int kind;
        final LocalDateTime fire;
        final LocalDateTime cardUntil;
        /** The start, and minutes before it on the real clock (-1: the notice is at a wall time). */
        final LocalDateTime start;
        final long leadBeforeStart;

        Notice(int kind, LocalDateTime fire, LocalDateTime cardUntil) {
            this(kind, fire, cardUntil, null, -1);
        }

        Notice(int kind, LocalDateTime fire, LocalDateTime cardUntil, LocalDateTime start, long leadBeforeStart) {
            this.kind = kind;
            this.fire = fire;
            this.cardUntil = cardUntil;
            this.start = start;
            this.leadBeforeStart = leadBeforeStart;
        }

        /**
         * When her phone gives it, in zone: as the phone's EventRules, a lead is counted on the real
         * clock from the start (03:30 on the spring-forward night, 1 h before: 01:30, not 03:30).
         */
        long fireMs(ZoneId zone) {
            if (start != null && leadBeforeStart >= 0) {
                return ZonedDateTime.of(start, zone).minusMinutes(leadBeforeStart).toInstant().toEpochMilli();
            }
            return ZonedDateTime.of(fire, zone).toInstant().toEpochMilli();
        }
    }

    /** The notices of occurrence occ (evening first), exactly as her phone computes them. */
    static List<Notice> notices(Sched s, LocalDate occ) {
        LocalDateTime startLocal = s.time == null ? occ.atStartOfDay() : occ.atTime(s.time);
        LocalDateTime sameFire;
        LocalDateTime sameUntil;
        long leadBeforeStart = -1;
        if (s.time == null) {
            sameFire = occ.atTime(ALL_DAY_NOTICE);
            sameUntil = occ.atTime(ALL_DAY_CARD_END);
        } else {
            sameFire = startLocal.minusMinutes(s.lead);
            leadBeforeStart = s.lead;
            if (inNight(sameFire.toLocalTime())) {
                if (inNight(s.time)) {
                    leadBeforeStart = Math.min(s.lead, NIGHT_MAX_LEAD_MIN);
                    sameFire = startLocal.minusMinutes(leadBeforeStart);
                } else {
                    leadBeforeStart = -1;
                    LocalDateTime morning = occ.atTime(NIGHT_END);
                    LocalDateTime latest = startLocal.minusMinutes(SHIFTED_MIN_LEAD_MIN);
                    sameFire = morning.isBefore(latest) ? morning : latest;
                }
            }
            sameUntil = startLocal.plusMinutes(TIMED_CARD_AFTER_START_MIN);
        }
        List<Notice> out = new ArrayList<>();
        if (s.dayBefore) {
            LocalDateTime fire = occ.minusDays(1).atTime(EVENING);
            LocalDateTime until = occ.minusDays(1).atTime(EVENING_CARD_END);
            if (s.sameDay && sameFire.isBefore(until)) until = sameFire;
            if (until.isAfter(fire)) out.add(new Notice(DAY_BEFORE, fire, until));
        }
        if (s.sameDay) out.add(new Notice(SAME_DAY, sameFire, sameUntil, startLocal, leadBeforeStart));
        return out;
    }

    // ==========================================================================================
    // The list: which day a row stands for, its section and its words

    static final int SEC_TODAY = 0;
    static final int SEC_TOMORROW = 1;
    static final int SEC_WEEK = 2;
    static final int SEC_LATER = 3;
    static final int SEC_PAST = 4;
    /** F7: rows this app cannot vouch for whose date is past or unreadable, and listed tombstones. */
    static final int SEC_REVIEW = 5;
    static final String[] SECTION_TITLES = {"Hoy", "Mañana", "Esta semana", "Más adelante", "Pasadas (7 días)",
            "Para revisar"};
    /** The order the tab shows the sections in: «Para revisar» first. */
    static final int[] SECTION_ORDER = {SEC_REVIEW, SEC_TODAY, SEC_TOMORROW, SEC_WEEK, SEC_LATER, SEC_PAST};
    static final int PAST_DAYS = 7;

    /** The day a row is about: a one-off's own date, else its next occurrence from today. */
    static LocalDate shownOccurrence(Sched s, LocalDate today) {
        LocalDate d = occurrenceOnOrAfter(s, today);
        return d != null ? d : s.date;
    }

    /** SEC_*, or -1 when it is older than the 7 past days shown. */
    static int section(LocalDate occ, LocalDate today) {
        if (occ.isBefore(today)) return occ.isBefore(today.minusDays(PAST_DAYS)) ? -1 : SEC_PAST;
        if (occ.equals(today)) return SEC_TODAY;
        if (occ.equals(today.plusDays(1))) return SEC_TOMORROW;
        return occ.isAfter(today.plusDays(6)) ? SEC_LATER : SEC_WEEK;
    }

    private static final String[] DAYS = {"Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"};
    private static final String[] MONTHS = {"ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct",
            "nov", "dic"};

    /** «Jue 17 dic», with the year when it is not this year («Jue 17 dic 2027»). */
    static String dayLabel(LocalDate d, LocalDate today) {
        String s = DAYS[d.getDayOfWeek().getValue() - 1] + " " + d.getDayOfMonth() + " " + MONTHS[d.getMonthValue() - 1];
        return d.getYear() == today.getYear() ? s : s + " " + d.getYear();
    }

    /** «Jue 17 dic · 10:00 · Médico de cabecera» (all day: no time). */
    static String rowTitle(Row r, LocalDate occ, LocalDate today) {
        return dayLabel(occ, today) + (r.allDay() ? "" : " · " + r.time) + " · " + r.title;
    }

    /**
     * The first line of a listed item. In «Para revisar» only the title (or «Sin título»): its date line
     * says which date it is and whose word that is (F7), so no day is put in front of it (verify bug 2: a
     * tombstone showed today's day with the cloud's time).
     */
    static String itemTitle(Row r, LocalDate occ, int section, LocalDate today) {
        if (section != SEC_REVIEW) return rowTitle(r, occ, today);
        String t = r.title == null ? "" : r.title.trim();
        return t.isEmpty() ? "Sin título" : t;
    }

    static String repeatLabel(String repeat) {
        if (REPEAT_WEEKLY.equals(repeat)) return "Cada semana";
        if (REPEAT_YEARLY.equals(repeat)) return "Cada año";
        return "";
    }

    /** «Centro de salud · Cada año»; "" when there is neither. */
    static String rowSubtitle(Row r) {
        String rep = repeatLabel(r.repeat);
        if (r.place.isEmpty()) return rep;
        return rep.isEmpty() ? r.place : r.place + " · " + rep;
    }

    static String leadLabel(int lead) {
        switch (lead) {
            case 15: return "15 min antes";
            case 30: return "30 min antes";
            case 60: return "1 hora antes";
            case 120: return "2 horas antes";
            default: return lead == 180 ? "3 horas antes" : lead + " min antes";
        }
    }

    // ==========================================================================================
    // Status pill (design §5), first match wins

    static final int TONE_GOOD = 0;
    static final int TONE_INFO = 1;
    static final int TONE_MUTED = 2;
    static final int TONE_WARN = 3;
    static final int TONE_BAD = 4;

    static final class Pill {
        final String text;
        final int tone;

        Pill(String text, int tone) {
            this.text = text;
            this.tone = tone;
        }
    }

    /** What her phone wrote for one occurrence (epoch ms, 0 = not yet). */
    static final class Ack {
        final long dayBeforeAt;
        final long sameDayAt;
        final long spokenAt;
        final long seenAt;
        /** Her phone's zone (IANA id), "" when unknown. */
        final String zone;

        Ack(long dayBeforeAt, long sameDayAt, long spokenAt, long seenAt, String zone) {
            this.dayBeforeAt = dayBeforeAt;
            this.sameDayAt = sameDayAt;
            this.spokenAt = spokenAt;
            this.seenAt = seenAt;
            this.zone = zone == null ? "" : zone;
        }
    }

    /** A late notice is «No le llegó» only after this, so a slow sync or Canarias never shows it. */
    static final long NOT_ARRIVED_AFTER_MS = 2 * 60 * 60_000L;

    static final String PENDING_TEXT = "Pendiente de subir";
    static final String CONFLICT_TEXT = "Cambió en la nube antes que tu cambio. Toca para revisarlo.";
    static final String REFUSED_SIGNATURE_TEXT = "Su móvil no lo aceptó (firma no válida). Vuelve a guardarla.";
    /** A row whose signature this app does not recognize (docs/AGENDA.md §4.3): only deleted, or saved again. */
    static final String TAMPERED_TEXT = "Con una firma que esta app no reconoce";
    /**
     * The editor of such a row, when this app has its last verified version. Only what this app can
     * verify: the signature is not one it recognizes; who wrote it, it cannot tell.
     */
    static final String TAMPERED_EDIT_TEXT = "Esta app no reconoce la firma de lo que hay en la nube: pudo escribirlo"
            + " alguien sin la app de la familia, o un familiar con un código de vinculación que esta app no tiene."
            + " Debajo tienes la última versión que conoce esta app: guárdala para ponerla otra vez, o bórrala.";
    /** F3 OLDER: a genuine version older than the last one this app verified. */
    static final String OLDER_TEXT = "Versión anterior a la última que conoce esta app";
    static final String OLDER_EDIT_TEXT = "Esta app conoce una versión más nueva de esta cita. Si esta es la buena,"
            + " vuelve a guardarla; si no, bórrala.";
    /** F3 CAME_BACK: verifies, but this app saw a newer deletion of it. */
    static final String CAME_BACK_TEXT = "Ha vuelto a la nube después de que esta app la viera borrada. Bórrala otra vez.";
    static final String CAME_BACK_EDIT_TEXT = "Esta app la vio borrada, pero ha vuelto a la nube con una versión"
            + " anterior. Si su móvil la tiene, puede seguir recordándosela: bórrala otra vez.";
    /** F7: the date line of an active row in «Para revisar». */
    static final String CLOUD_DATE_PREFIX = "Fecha en la nube: ";
    /** F2 pills and the tombstone sheet (docs/AGENDA.md §4.3). */
    static final String UNCONFIRMED_TEXT = "Quitada sin una firma que esta app reconozca";
    static final String UNCONFIRMED_TITLE = "Esta app no puede confirmar quién la quitó";
    static final String UNCONFIRMED_REFUSED_SHEET = "Su móvil no aceptó que se quitara: la tiene todavía y se la"
            + " seguirá recordando hasta que se borre desde una app de la familia vinculada con su móvil. Bórrala desde"
            + " aquí.";
    static final String UNCONFIRMED_SHEET = "Si su móvil la tenía, se la seguirá recordando hasta que se borre desde"
            + " una app de la familia vinculada con su móvil. Bórrala desde aquí.";
    static final String TOMB_FROZEN_SHEET = "Una cita quitada ya no se puede cambiar: si hace falta, bórrala y apúntala"
            + " otra vez.";
    static final String DELETION_REFUSED_TEXT = "Su móvil no aceptó el borrado";
    static final String DELETION_REFUSED_SHEET = "Bórrala otra vez. Si sigue sin aceptarlo, comprueba la fecha y la hora"
            + " de este móvil y vuelve a vincular esta app con su móvil.";
    static final String STALE_DELETION_TEXT = "Quitada con un borrado más antiguo que la última versión que conoce esta"
            + " app";
    static final String STALE_DELETION_SHEET = "La nube tiene un borrado de esta cita más antiguo que la última versión"
            + " que conoce esta app. Puede que su móvil ya no se la recuerde. Si quieres que se la recuerde, apúntala"
            + " otra vez como cita nueva; si no, bórrala para estar seguros.";
    static final String INCOMPLETE_TEXT = "La nube tiene más citas de las que esta app puede leer";

    /** The pill of a listed tombstone (F2). */
    static Pill tombPill(int state) {
        if (state == TOMB_STALE_DELETION) return new Pill(STALE_DELETION_TEXT, TONE_WARN);
        if (state == TOMB_DELETION_REFUSED) return new Pill(DELETION_REFUSED_TEXT, TONE_BAD);
        return new Pill(UNCONFIRMED_TEXT, TONE_BAD);
    }

    /** {title or "", text} of a tombstone's sheet (F2/F6). refusedThis: her 'deletion' refusal of this sig. */
    static String[] tombSheet(int state, boolean refusedThis) {
        String text;
        String title = "";
        if (state == TOMB_STALE_DELETION) {
            text = STALE_DELETION_SHEET;
        } else if (state == TOMB_DELETION_REFUSED) {
            title = DELETION_REFUSED_TEXT;
            text = DELETION_REFUSED_SHEET;
        } else {
            title = UNCONFIRMED_TITLE;
            text = refusedThis ? UNCONFIRMED_REFUSED_SHEET : UNCONFIRMED_SHEET;
        }
        return new String[]{title, text + " " + TOMB_FROZEN_SHEET};
    }

    /** «La última versión que conoce esta app: «Médico», Jue 17 dic · 10:00.» */
    static String lastKnown(Row r, LocalDate today) {
        return "La última versión que conoce esta app: " + said(r, today);
    }

    /** «Fecha en la nube: Jue 17 dic · 10:00» (F7, an active row in «Para revisar»). */
    static String cloudDate(Row r, LocalDate today) {
        return CLOUD_DATE_PREFIX + whenText(r, today);
    }
    /**
     * The editor of such a row when this app never verified a version of it. Only what this app knows:
     * another relative (or this app before a reinstall) may have saved it, and her phone may use it.
     */
    static final String NO_VERSION_TITLE = "Esta app no tiene ninguna versión de la familia";
    static final String NO_VERSION_TEXT = "Por eso no puede comprobar quién la escribió: pudo ser otro familiar con un"
            + " código de vinculación más nuevo, o alguien sin la app de la familia. Antes de borrarla, pregunta a los"
            + " demás familiares o vuelve a vincular esta app con su móvil.";
    /** Her phone refused a row this app verifies (a 'signature' refusal): this app's code may be the old one. */
    static final String OLD_CODE_HERE_TITLE = "Puede que esta app tenga un código antiguo";
    static final String OLD_CODE_HERE_TEXT = "Su móvil no aceptó otra cita que esta app da por buena: puede que su"
            + " móvil tenga ya otro código de vinculación. Vuelve a vincular esta app con su móvil antes de cambiar o"
            + " borrar esta cita; con el código bueno la verás como es.";

    /**
     * Her phone refused, for its signature, the very version of a row this app verifies: either her
     * phone holds a newer version of it or, more likely when it keeps happening, this app's code is old.
     */
    static boolean oldCodeHint(int trust, String[] refusal, String sig) {
        return verifiesHere(trust) && refusalCounts(refusal, sig) && "signature".equals(refusal[1]);
    }

    /** The row's signature verifies with this app's code (OK, OLDER or CAME_BACK: never TAMPERED, F3). */
    static boolean verifiesHere(int trust) {
        return trust == TRUST_OK || trust == TRUST_OLDER || trust == TRUST_CAME_BACK;
    }

    /**
     * {title, text} of the editor's warning for a row changed outside the app (docs/AGENDA.md §4.3).
     * familyVersionKnown: this app verified a version of it (the form starts from it). oldCodeHere: a
     * row of the same elder that this app verifies was refused for its signature (oldCodeHint). cloud:
     * the row as the cloud has it, said read-only when the form starts empty (null: not said).
     */
    static String[] tamperedEditorWords(boolean familyVersionKnown, boolean oldCodeHere, Row cloud, LocalDate today) {
        String seen = familyVersionKnown || cloud == null ? "" : " " + cloudSaid(cloud, today);
        if (oldCodeHere) return new String[]{OLD_CODE_HERE_TITLE, OLD_CODE_HERE_TEXT + seen};
        if (familyVersionKnown) return new String[]{TAMPERED_TEXT, TAMPERED_EDIT_TEXT};
        return new String[]{NO_VERSION_TITLE, NO_VERSION_TEXT + seen};
    }

    /** «En la nube pone: «Visita del técnico», Jue 18 dic · 10:00.» (the title cut at TITLE_MAX). */
    static String cloudSaid(Row cloud, LocalDate today) {
        return "En la nube pone: " + said(cloud, today);
    }

    /** «Jue 17 dic · 10:00» (the date as written when it cannot be read). */
    private static String whenText(Row r, LocalDate today) {
        String when;
        try {
            when = dayLabel(LocalDate.parse(r.date), today);
        } catch (RuntimeException e) {
            when = cut(r.date, 10);
        }
        String time = timeText(r.time);
        return time.isEmpty() ? when : when + " · " + time;
    }

    /** «Médico», Jue 17 dic · 10:00. (the title cut at TITLE_MAX) */
    private static String said(Row r, LocalDate today) {
        String title = cut(r.title.trim(), TITLE_MAX);
        return "«" + (title.isEmpty() ? "sin título" : title) + "», " + whenText(r, today) + ".";
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    /**
     * «¿Borrar «Médico» de su agenda?»: the form's title, else (a form that starts empty) the cloud's,
     * cut at TITLE_MAX; «¿Borrar esta cita de su agenda?» when neither has one.
     */
    static String deleteQuestion(String formTitle, String cloudTitle) {
        String t = formTitle == null ? "" : formTitle.trim();
        if (t.isEmpty()) t = cloudTitle == null ? "" : cut(cloudTitle.trim(), TITLE_MAX);
        return t.isEmpty() ? "¿Borrar esta cita de su agenda?" : "¿Borrar «" + t + "» de su agenda?";
    }

    /** Exactly as a relative saved it, but before this app was paired again: her phone will not take it. */
    static final String OLD_CODE_TEXT = "Firmada con un código anterior. Vuelve a guardarla.";
    /**
     * Her phone refused a row this app verifies: most often her phone holds a newer version of it
     * (it saw the event leave the cloud), which saving again fixes; else her phone has another code.
     */
    static final String PAIR_AGAIN_TEXT =
            "Su móvil no lo aceptó. Vuelve a guardarla; si sigue sin aceptarlo, vuelve a vincular esta app con su móvil.";

    /**
     * Her phone's refusal counts only for the very version it refused: same sig as the cloud row of
     * now. Her phone clears it (sig '') when it accepts that event later, and a new save has another
     * sig, so neither shows «Su móvil no lo aceptó» any more. refusal: {sig, reason, …} or null.
     */
    static boolean refusalCounts(String[] refusal, String sig) {
        return refusal != null && refusal.length > 0 && refusal[0] != null && !refusal[0].isEmpty()
                && refusal[0].equals(sig);
    }

    /** The family's words for elder_event_refusals.reason (docs/AGENDA.md §2). */
    static String refusalText(String reason) {
        if ("unpaired".equals(reason)) return "Su móvil no está vinculado. Vincúlalo y vuelve a guardarla.";
        if ("invalid".equals(reason)) return "Su móvil no pudo leerla. Vuelve a guardarla.";
        if ("older".equals(reason)) {
            return "Su móvil ya vio una versión más nueva y no aceptó esta. Si esta es la buena, vuelve a guardarla;"
                    + " si no, bórrala.";
        }
        if ("deleted".equals(reason)) {
            return "Su móvil no la aceptó porque ya la tenía borrada. Bórrala de aquí, o guárdala otra vez si quieres"
                    + " que se la recuerde.";
        }
        if ("deletion".equals(reason)) return "Su móvil no aceptó el borrado.";
        return REFUSED_SIGNATURE_TEXT;
    }

    /**
     * The pill of a row signed with an older code, refused by her phone or changed outside the app;
     * null for the normal one (from the acks). refusal: {sig, reason} of her phone's refusal, or null.
     * Her phone's refusal of this very sig wins over the TAMPERED pill (owner decision B).
     */
    static Pill trustPill(int trust, String[] refusal, String sig) {
        if (trust == TRUST_OLD_CODE) return new Pill(OLD_CODE_TEXT, TONE_WARN);
        if (refusalCounts(refusal, sig)) {
            // A signature this app verifies, refused: her phone has another code.
            boolean pairAgain = "signature".equals(refusal[1]) && verifiesHere(trust);
            int tone = "deleted".equals(refusal[1]) ? TONE_WARN : TONE_BAD;
            return new Pill(pairAgain ? PAIR_AGAIN_TEXT : refusalText(refusal[1]), tone);
        }
        if (trust == TRUST_TAMPERED) return new Pill(TAMPERED_TEXT, TONE_BAD);
        if (trust == TRUST_OLDER) return new Pill(OLDER_TEXT, TONE_WARN);
        if (trust == TRUST_CAME_BACK) return new Pill(CAME_BACK_TEXT, TONE_BAD);
        return null;
    }

    /**
     * The pill of occurrence occ from the acks and the clock. zone: her phone's zone (the ack's, else
     * the family's own). phoneSeenMs: her phone's last report (0 = never). scheduledSinceMs: when
     * the date, time or repeat last changed (schedule_changed_at): an earlier notice is never given.
     */
    static Pill status(Sched s, LocalDate occ, Ack ack, long nowMs, ZoneId zone, long phoneSeenMs, long scheduledSinceMs) {
        return status(s, occ, ack, nowMs, zone, true, phoneSeenMs, scheduledSinceMs);
    }

    /**
     * Her phone's zone may be unknown (no ack carried it yet): zone is then this phone's own, and
     * «No le llegó» waits ZONE_UNKNOWN_MARGIN_MS more, as her notice may be due up to that much later.
     */
    static final long ZONE_UNKNOWN_MARGIN_MS = 14 * 60 * 60_000L;

    static Pill status(Sched s, LocalDate occ, Ack ack, long nowMs, ZoneId zone, boolean zoneKnown, long phoneSeenMs,
                       long scheduledSinceMs) {
        ZonedDateTime now = Instant.ofEpochMilli(nowMs).atZone(zone);
        if (ack != null && ack.seenAt > 0) return new Pill("Visto " + when(ack.seenAt, now, false), TONE_GOOD);
        if (ack != null && ack.sameDayAt > 0) {
            return new Pill((ack.spokenAt > 0 ? "Avisado con voz " : "Avisado en silencio ")
                    + when(ack.sameDayAt, now, false) + " · sin ver", TONE_INFO);
        }
        List<Notice> ns = notices(s, occ);
        // The evening one was given: «Avisado» only until the day-of notice is due; then the day-of
        // notice is what counts (a missed one must show, not hide behind last night's).
        boolean eveningGiven = ack != null && ack.dayBeforeAt > 0;
        if (eveningGiven) {
            Notice day = null;
            for (Notice n : ns) if (n.kind == SAME_DAY) day = n;
            long dayDue = day == null ? Long.MAX_VALUE : Math.max(day.fireMs(zone), scheduledSinceMs);
            if (day == null || nowMs < dayDue) return new Pill("Avisado " + when(ack.dayBeforeAt, now, false), TONE_INFO);
        }
        if (ns.isEmpty()) return new Pill("Sin aviso", TONE_MUTED);
        Long lastPassed = null;
        for (Notice n : ns) {
            if (eveningGiven && n.kind == DAY_BEFORE) continue;
            long until = ZonedDateTime.of(n.cardUntil, zone).toInstant().toEpochMilli();
            if (until <= scheduledSinceMs) continue; // its card was over before this version: never given
            // Saved while its card would be up: her phone catches it up, from then on.
            long due = Math.max(n.fireMs(zone), scheduledSinceMs);
            if (due > nowMs) return new Pill("Le avisará " + when(due, now, true), TONE_MUTED);
            lastPassed = due;
        }
        if (lastPassed == null && eveningGiven) return new Pill("Avisado " + when(ack.dayBeforeAt, now, false), TONE_INFO);
        if (lastPassed == null) return new Pill("Sin aviso", TONE_MUTED);
        if (phoneSeenMs < lastPassed) {
            return new Pill(phoneSeenMs <= 0 ? "Esperando a su móvil: aún no se ha conectado"
                    : "Esperando a su móvil: no se conecta desde " + whenShort(phoneSeenMs, now), TONE_WARN);
        }
        long margin = NOT_ARRIVED_AFTER_MS + (zoneKnown ? 0 : ZONE_UNKNOWN_MARGIN_MS);
        if (nowMs - lastPassed > margin) return new Pill("No le llegó: revisa su móvil", TONE_BAD);
        return new Pill("Aviso de las " + hm(Instant.ofEpochMilli(lastPassed).atZone(zone).toLocalTime())
                + ": esperando a su móvil", TONE_MUTED);
    }

    /** «a las 9:12» / «ayer a las 20:05» / «mañana a las 20:00» / «el jue 17 a las 9:00»; sayToday adds «hoy». */
    static String when(long ms, ZonedDateTime now, boolean sayToday) {
        ZonedDateTime t = Instant.ofEpochMilli(ms).atZone(now.getZone());
        long days = ChronoUnit.DAYS.between(now.toLocalDate(), t.toLocalDate());
        String at = "a las " + hm(t.toLocalTime());
        if (days == 0) return sayToday ? "hoy " + at : at;
        if (days == -1) return "ayer " + at;
        if (days == 1) return "mañana " + at;
        String day = "el " + DAYS[t.getDayOfWeek().getValue() - 1].toLowerCase(Locale.ROOT) + " " + t.getDayOfMonth();
        // Beyond a week the day of the week alone is ambiguous: add the month.
        if (Math.abs(days) > 6) day += " " + MONTHS[t.getMonthValue() - 1];
        return day + " " + at;
    }

    /** «las 8:10», «ayer a las 8:10» or «el lun 14». */
    private static String whenShort(long ms, ZonedDateTime now) {
        ZonedDateTime t = Instant.ofEpochMilli(ms).atZone(now.getZone());
        long days = ChronoUnit.DAYS.between(t.toLocalDate(), now.toLocalDate());
        if (days == 0) return "las " + hm(t.toLocalTime());
        if (days == 1) return "ayer a las " + hm(t.toLocalTime());
        return "el " + DAYS[t.getDayOfWeek().getValue() - 1].toLowerCase(Locale.ROOT) + " " + t.getDayOfMonth();
    }

    /** «9:05», «20:00». */
    static String hm(LocalTime t) {
        return t.getHour() + ":" + String.format(Locale.ROOT, "%02d", t.getMinute());
    }

    /** Her phone's zone from an IANA id, else fallback. */
    static ZoneId zoneOr(String id, ZoneId fallback) {
        if (id == null || id.isEmpty()) return fallback;
        try {
            return ZoneId.of(id);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    // ---- the last version verified per event (docs/AGENDA.md §4.3) ----

    /** A one-off event's last verified version is kept this long after its date (014 removes it then). */
    static final int VERIFIED_PAST_DAYS = 60;
    /** At most this many remembered versions (the latest dates stay). */
    static final int VERIFIED_MAX = 2000;

    /**
     * What this app keeps of the last records it verified (active versions, and deletions with the date
     * of the last active version, N7). An event that left the download (deleted,
     * or a one-off now in the past) stays remembered, so an older copy put back in the cloud is OLDER
     * or CAME_BACK, not the family's newest: until VERIFIED_PAST_DAYS after a one-off's date,
     * and at most VERIFIED_MAX (repeating events and the latest dates first). A new map.
     */
    static Map<String, Row> keepVerified(Map<String, Row> verified, LocalDate today) {
        String oldest = today.minusDays(VERIFIED_PAST_DAYS).toString();
        List<Map.Entry<String, Row>> kept = new ArrayList<>();
        for (Map.Entry<String, Row> en : verified.entrySet()) {
            Row r = en.getValue();
            if (REPEAT_NONE.equals(r.repeat) && r.date.compareTo(oldest) < 0) continue;
            kept.add(en);
        }
        kept.sort((a, b) -> {
            boolean ra = !REPEAT_NONE.equals(a.getValue().repeat);
            boolean rb = !REPEAT_NONE.equals(b.getValue().repeat);
            if (ra != rb) return ra ? -1 : 1;
            return b.getValue().date.compareTo(a.getValue().date);
        });
        Map<String, Row> out = new LinkedHashMap<>();
        for (int i = 0; i < kept.size() && i < VERIFIED_MAX; i++) out.put(kept.get(i).getKey(), kept.get(i).getValue());
        return out;
    }

    /**
     * Whether saving draft over base must send something. Not when nothing changed, the signature
     * still matches her current pairing code and her phone has not refused it; otherwise yes, so
     * «Vuelve a guardarla» re-signs the same content (a new sig and signed_at alone).
     */
    static boolean needsSend(Row base, Row draft, String code, boolean phoneRefusedBase) {
        if (!base.sameContent(draft) || phoneRefusedBase) return true;
        String expected = sign(code, base.canonical());
        return expected == null || !expected.equals(base.sig);
    }

    // ==========================================================================================
    // The cloud (docs/AGENDA.md §4)

    /** The write landed. */
    static final int SENT = 0;
    /** The write did not land and will be sent again (no network, 401, 408, 429, 5xx...). */
    static final int RETRY = 1;
    /** The cloud judged this write and refused it: sending it again would fail the same way. */
    static final int REFUSED = 2;
    /** Migration 014 is not in this cloud (404 PGRST205 / 42P01): kept and sent once it is. */
    static final int MISSING = 3;

    /** What an answer to an elder_events write means. code: PostgREST's SQLSTATE or PGRST code ("" if none). */
    static int classify(boolean answered, int status, String code) {
        if (!answered) return RETRY;
        if (status >= 200 && status < 300) return SENT;
        String c = code == null ? "" : code;
        if (status == 404 && ("PGRST205".equals(c) || "42P01".equals(c))) return MISSING;
        // Judged by the SQLSTATE first: PostgREST's table sends 54000 (too many events) as 500 and an
        // anon 42501 (another elder) as 401 (from its docs; not yet seen against a live stack).
        if ("54000".equals(c) || "42501".equals(c) || c.startsWith("22") || c.startsWith("23")) return REFUSED;
        if (status == 400 || status == 403 || status == 409 || status == 422) return REFUSED;
        return RETRY;
    }

    /** Spanish reason for a REFUSED write, ending with a period. */
    static String refusedWhy(int status, String code) {
        return refusedWhy(status, code, "");
    }

    /** The clock of this phone is more than a day ahead of the cloud's: saving again fails the same way. */
    static final String CLOCK_TEXT = "la hora de este móvil va adelantada. Ponla en hora automática y vuelve a guardarla.";

    /** The same for a signed deletion (review L4): saving is not what fixes it. */
    static final String CLOCK_DELETE_TEXT = "la hora de este móvil va adelantada. Ponla en hora automática y vuelve a"
            + " borrarla.";

    /** message: PostgREST's «message» (014's exception text), which tells 014's 22023 cases apart. */
    static String refusedWhy(int status, String code, String message) {
        return refusedWhy(status, code, message, false);
    }

    /** deleting: the refused write was a signed deletion, so the advice is to delete again, not to save. */
    static String refusedWhy(int status, String code, String message, boolean deleting) {
        String c = code == null ? "" : code;
        String m = message == null ? "" : message;
        if ("54000".equals(c)) return "su agenda está llena (300 cosas). Borra alguna.";
        if ("23514".equals(c)) return "la nube no acepta ese texto: quita enlaces y números de teléfono.";
        if ("22023".equals(c) && m.contains("ahead of the clock")) return deleting ? CLOCK_DELETE_TEXT : CLOCK_TEXT;
        if ("22023".equals(c) && deleting) return "la nube pide firmar el borrado otra vez. Vuelve a borrarla.";
        if ("22023".equals(c)) return "la nube pide firmarla otra vez. Vuelve a guardarla.";
        if ("23503".equals(c)) return "la nube no encuentra a esta persona.";
        if ("42501".equals(c)) return "no se puede pasar a otra persona.";
        if (status == 403) return "sin permiso (HTTP 403).";
        return "la nube no la aceptó (HTTP " + status + (c.isEmpty() ? "" : ", " + c) + ").";
    }

    /** elder_events?id=eq.<id>&updated_at=eq.<the raw updated_at, «+» as %2B>. */
    static String conditionalPath(String id, String updatedAtRaw) {
        return "elder_events?id=eq." + enc(id) + "&updated_at=eq." + enc(updatedAtRaw);
    }

    static String enc(String v) {
        try {
            return URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return v;
        }
    }

    /** "yyyy-MM-dd" n days before day. */
    static String daysBefore(LocalDate day, int n) {
        return day.minusDays(n).toString();
    }
}
