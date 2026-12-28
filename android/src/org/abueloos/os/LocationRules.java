package org.abueloos.os;

/**
 * The location consent's decisions, without Android types (tools/location_rules_selftest.sh):
 * who the yes was given for, and what the Device Owner must do with Android's own permission.
 */
final class LocationRules {
    /** What to do with Android's location permission. */
    enum Step {
        /** Leave it as it is: once settled, Android Settings stay in charge. */
        NONE,
        /** Give the permission and switch location on, once for each yes. */
        GRANT,
        /** Stop holding it fixed, so Android Settings can take it back. Also what older versions left. */
        UNPIN
    }

    private LocationRules() {}

    /**
     * The person, the cloud and the phone a yes is for. None of the three holds a line break. The
     * phone is part of it so that a copy of this app's data to a new phone does not carry the yes.
     */
    static String scope(String elderId, String cloudUrl, String phoneId) {
        return "v1\n" + text(elderId) + "\n" + text(cloudUrl) + "\n" + text(phoneId);
    }

    private static String text(String s) {
        return s == null ? "" : s;
    }

    /** A yes only counts for the person, the cloud and the phone it was given for. */
    static boolean accepted(String storedScope, String currentScope) {
        return storedScope != null && !storedScope.isEmpty() && storedScope.equals(currentScope);
    }

    /**
     * @param accepted there is a yes for this person, cloud and phone
     * @param applied  the permission was already given for it
     * @param pinned   Android still holds the permission fixed by the Device Owner
     */
    static Step step(boolean accepted, boolean applied, boolean pinned) {
        if (accepted && !applied) return Step.GRANT;
        return pinned ? Step.UNPIN : Step.NONE;
    }
}
