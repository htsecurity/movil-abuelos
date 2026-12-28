package org.abueloos.os;

import org.abueloos.os.LocationRules.Step;

/** LocationRules on a plain JVM: who the yes was for, and what to do with Android's permission. */
public final class LocationRulesSelfTest {
    private static int checks;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (!want.equals(got)) throw new AssertionError(what + ": " + got + ", wanted " + want);
    }

    public static void main(String[] args) {
        String carmen = LocationRules.scope("carmen", "https://a.supabase.co", "phone1");

        check("nothing accepted yet", LocationRules.accepted("", carmen), false);
        check("never stored", LocationRules.accepted(null, carmen), false);
        check("same person, same cloud", LocationRules.accepted(carmen, carmen), true);
        check("another person", LocationRules.accepted(carmen,
                LocationRules.scope("pepe", "https://a.supabase.co", "phone1")), false);
        check("another cloud", LocationRules.accepted(carmen,
                LocationRules.scope("carmen", "https://b.supabase.co", "phone1")), false);
        check("a copy of the data on another phone", LocationRules.accepted(carmen,
                LocationRules.scope("carmen", "https://a.supabase.co", "phone2")), false);
        String alone = LocationRules.scope("", "", "phone1");
        check("a phone without a cloud can accept", LocationRules.accepted(alone, alone), true);
        check("connecting a cloud later asks again", LocationRules.accepted(alone, carmen), false);
        check("missing values are the same as empty ones", LocationRules.scope(null, null, "phone1"), alone);
        check("id and address never run together", LocationRules.scope("a", "bc", "")
                .equals(LocationRules.scope("ab", "c", "")), false);

        // step(accepted, applied, pinned)
        check("fresh phone: nothing is granted", LocationRules.step(false, false, false), Step.NONE);
        check("update from a version that granted it alone: let go of it", LocationRules.step(false, false, true),
                Step.UNPIN);
        check("just accepted", LocationRules.step(true, false, false), Step.GRANT);
        check("accepted with an old pinned grant", LocationRules.step(true, false, true), Step.GRANT);
        check("killed between granting and unpinning", LocationRules.step(true, true, true), Step.UNPIN);
        check("accepted and settled: Android Settings stay in charge",
                LocationRules.step(true, true, false), Step.NONE);
        check("taken back", LocationRules.step(false, false, false), Step.NONE);
        check("taken back while it was being given", LocationRules.step(false, true, true), Step.UNPIN);
        check("never given without a yes", LocationRules.step(false, true, false), Step.NONE);

        System.out.println("LocationRules: " + checks + " checks passed");
    }
}
