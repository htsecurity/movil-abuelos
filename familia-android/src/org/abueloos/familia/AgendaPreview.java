package org.abueloos.familia;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The editor's line under «Avisarle»: which notices her phone will give (docs/AGENDA.md §7). Only
 * notices whose card is still to come or still up count: one already over is never promised, one
 * whose time passed while its card is up is given at her phone's next sync (as the phone does),
 * unless the saved version already had it at that wall time (her phone gave it then, not again).
 */
final class AgendaPreview {
    static final String NONE_TEXT = "Sin aviso: solo lo verá si pregunta por su agenda o toca el reloj.";
    static final String OVER_TEXT = "Sus avisos ya pasaron: solo lo verá si pregunta por su agenda o toca el reloj.";

    private AgendaPreview() {}

    /**
     * «Su móvil le avisará el mié 16 dic a las 20:00 y el jue 17 dic a las 9:00, …» from now on.
     * saved: the schedule her phone has for this event (null for a new one).
     */
    static String text(AgendaRules.Sched s, AgendaRules.Sched saved, LocalDateTime now) {
        if (!s.dayBefore && !s.sameDay) return NONE_TEXT;
        List<AgendaRules.Notice> ahead = ahead(s, saved, now);
        if (ahead.isEmpty()) return OVER_TEXT;
        LocalDate today = now.toLocalDate();
        StringBuilder sb = new StringBuilder("Su móvil le avisará ");
        for (int i = 0; i < ahead.size(); i++) {
            if (i > 0) sb.append(" y ");
            AgendaRules.Notice n = ahead.get(i);
            if (!n.fire.isAfter(now)) {
                sb.append("en cuanto se conecte");
                continue;
            }
            sb.append("el ").append(AgendaRules.dayLabel(n.fire.toLocalDate(), today).toLowerCase(Locale.ROOT))
                    .append(" a las ").append(AgendaRules.hm(n.fire.toLocalTime()));
        }
        sb.append(", con una tarjeta y en voz alta");
        if (!AgendaRules.REPEAT_NONE.equals(s.repeat)) sb.append(", y así ").append(
                AgendaRules.REPEAT_WEEKLY.equals(s.repeat) ? "cada semana" : "cada año");
        return sb.append(". De 22:00 a 07:00 no le habla.").toString();
    }

    /**
     * The notices of the first occurrence that still has one whose card has not ended (a repeating
     * event moves on to the next occurrence); empty when none is left.
     */
    private static List<AgendaRules.Notice> ahead(AgendaRules.Sched s, AgendaRules.Sched saved, LocalDateTime now) {
        // The day-before notice of tomorrow's occurrence is today: start the search from today.
        LocalDate occ = AgendaRules.occurrenceOnOrAfter(s, now.toLocalDate());
        for (int tries = 0; occ != null && tries < 2; tries++) {
            List<AgendaRules.Notice> out = new ArrayList<>();
            for (AgendaRules.Notice n : AgendaRules.notices(s, occ)) {
                if (!n.cardUntil.isAfter(now)) continue;
                if (!n.fire.isAfter(now) && given(saved, s, occ, n)) continue;
                out.add(n);
            }
            if (!out.isEmpty()) return out;
            occ = AgendaRules.occurrenceOnOrAfter(s, occ.plusDays(1));
        }
        return new ArrayList<>();
    }

    /**
     * The saved schedule has the same notice (occurrence, kind, wall time; for the evening one also
     * the same event time, which it told her): her phone already gave it. A new time makes her phone
     * give the evening notice again while its card is up (docs/AGENDA.md §6.4).
     */
    private static boolean given(AgendaRules.Sched saved, AgendaRules.Sched s, LocalDate occ, AgendaRules.Notice n) {
        if (saved == null || !AgendaRules.isOccurrence(saved, occ)) return false;
        if (n.kind == AgendaRules.DAY_BEFORE && !Objects.equals(saved.time, s.time)) return false;
        for (AgendaRules.Notice old : AgendaRules.notices(saved, occ)) {
            if (old.kind == n.kind && old.fire.equals(n.fire)) return true;
        }
        return false;
    }
}
