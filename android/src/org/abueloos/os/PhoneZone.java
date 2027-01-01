package org.abueloos.os;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.TimeZone;

/** The phone's own time zone: what she hears is the hour on her wall, in Madrid or in the Canary Islands. */
final class PhoneZone {
    /** Only for a phone that has no zone of its own. */
    static final String FALLBACK = "Europe/Madrid";

    private PhoneZone() {}

    /** That moment on the phone's clock. */
    static LocalDateTime at(long epochMs) {
        return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDateTime();
    }

    /** True for a real place («Atlantic/Canary»). «GMT» and «Etc/…» are what Android says when none was set. */
    static boolean isSet(String id) {
        return id != null && id.indexOf('/') > 0 && !id.startsWith("Etc/")
                && Arrays.asList(TimeZone.getAvailableIDs()).contains(id);
    }
}
