package org.abueloos.os;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Base64;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signatures of her agenda's events (docs/AGENDA.md §3), pure Java. The same HMAC-SHA256 with the
 * pairing code as the remote orders (docs/REMOTE_ORDERS.md §2), over a canonical text whose first
 * line «agenda-v1» keeps an event signature from ever passing as an order. A deletion is signed
 * apart (docs/AGENDA.md §3, «Firma de un borrado»): «agenda-delete-v1», the elder, the id and its
 * signed_at, four lines, so an event signature never verifies as a deletion nor the other way round.
 */
final class EventSigning {
    static final String MAGIC = "agenda-v1";
    static final String DELETE_MAGIC = "agenda-delete-v1";
    private static final String HMAC = "HmacSHA256";

    private EventSigning() {}

    /** HH:MM, or "" for an all-day event (never the cloud's «10:00:00»). */
    static String timeText(LocalTime t) {
        return t == null ? "" : String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
    }

    static String canonical(String elderId, String id, String title, String place, LocalDate date, LocalTime time,
                            String repeat, boolean dayBefore, boolean sameDay, int leadMin, long signedAt) {
        return MAGIC + "\n" + elderId + "\n" + id + "\n" + title + "\n" + place + "\n" + date + "\n"
                + timeText(time) + "\n" + repeat + "\n" + dayBefore + "\n" + sameDay + "\n" + leadMin + "\n" + signedAt;
    }

    /** The signed text of a deletion: magic, elder, id, signed_at (no content: a tombstone keeps it unsigned). */
    static String deletionCanonical(String elderId, String id, long signedAt) {
        return DELETE_MAGIC + "\n" + elderId + "\n" + id + "\n" + signedAt;
    }

    /** Base64 (standard, padded) HMAC-SHA256 of the canonical text; null if the code is invalid. */
    static String sign(String code, String canonical) {
        String norm = RemoteSigning.normalizeCode(code);
        if (norm == null) return null;
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(norm.getBytes(StandardCharsets.UTF_8), HMAC));
            return Base64.getEncoder().encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /** True when sig is the event's signature under this pairing code (constant-time compare). */
    static boolean verifies(String code, String canonical, String sig) {
        return RemoteSigning.signatureMatches(sign(code, canonical), sig);
    }

    /** The sig of a deletion of (elder, id) at signedAt under this code; null if the code is invalid. */
    static String signDeletion(String code, String elderId, String id, long signedAt) {
        return sign(code, deletionCanonical(elderId, id, signedAt));
    }

    /** True when sig is a deletion of (elder, id) at signedAt under this pairing code (constant time). */
    static boolean verifiesDeletion(String code, String elderId, String id, long signedAt, String sig) {
        return RemoteSigning.signatureMatches(signDeletion(code, elderId, id, signedAt), sig);
    }
}
