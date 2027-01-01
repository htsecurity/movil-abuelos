package org.abueloos.os;

import java.util.Collection;

/** Which screen the keys «ESTÁS EN UNA LLAMADA» and «VOLVER A LA LLAMADA» bring back. */
final class CallReturn {
    enum Way {
        /** Our own call screen (or the end card of the call that has just finished). */
        OURS,
        /** Android gave the call to its own phone app: it does that with an emergency call. */
        PHONE_APP,
        /** The app the call belongs to (WhatsApp). */
        OTHER_APP,
        /** A call in another app, and no way to know which: only a sentence. */
        SAY
    }

    private CallReturn() {}

    /**
     * ours: we have the call, or its end card is still owed. inCall and simCall: what Android counts
     * (a call of WhatsApp is not a SIM call). app: the app of the call, or null.
     */
    static Way way(boolean ours, boolean inCall, boolean simCall, String app) {
        if (ours || !inCall) return Way.OURS;
        if (simCall) return Way.PHONE_APP;
        return app != null ? Way.OTHER_APP : Way.SAY;
    }

    /**
     * Android tells which apps can hold calls of their own, not which one has this call. With a single one it
     * is that one; with more, null: the wrong app would leave her talking to somebody she cannot see.
     */
    static String app(Collection<String> callApps) {
        return callApps.size() == 1 ? callApps.iterator().next() : null;
    }
}
