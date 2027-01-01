package org.abueloos.os;

import android.os.Looper;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Runs on Android (android_engine_check.sh, through app_process): loads every class of the app that holds a Pattern,
 * compiles the ones written inside a method, and then feeds the readers with StrangerTextSelfTest. The computer accepts
 * patterns that Android refuses, and there the class that holds one closes the app the first time it is touched.
 */
public final class AndroidEngineCheck {
    private AndroidEngineCheck() {}

    /** @param args the classes that hold a pattern, by their simple names */
    @SuppressWarnings("deprecation") // prepareMainLooper: here nobody else makes one
    public static void main(String[] args) {
        Looper.prepareMainLooper(); // some of them keep a Handler
        // Exercise both appendReplacement and appendTail on Android itself. A desktop
        // JDK also accepts the StringBuilder overloads that older phones do not have.
        if (!"Cita el 17 de diciembre de 2026.".equals(EventSayings.said("Cita el 17/12/2026."))
                || !"Sin fecha".equals(EventSayings.said("Sin fecha"))) {
            throw new AssertionError("Spoken appointment date or surrounding text changed");
        }
        System.out.println("Spoken appointments with and without a date passed");
        int broken = 0;
        for (String name : args) broken += load("org.abueloos.os." + name);
        for (String[] each : PatternsOfTheApp.INSIDE_METHODS) {
            try {
                Pattern.compile(each[1]);
            } catch (PatternSyntaxException e) {
                broken++;
                System.out.println("FAIL: " + each[0] + " has a pattern that Android refuses: " + e.getMessage());
            }
        }
        if (args.length == 0 || broken > 0) {
            System.out.println("FAIL: " + args.length + " classes, " + broken + " broken");
            System.exit(1);
        }
        System.out.println("android engine: " + args.length + " classes with patterns load, and " + PatternsOfTheApp.INSIDE_METHODS.length
                + " patterns inside a method compile");
        StrangerTextSelfTest.main(new String[0]);
        System.exit(0);
    }

    private static int load(String name) {
        try {
            Class<?> loaded = Class.forName(name);
            int broken = 0;
            for (Class<?> inner : loaded.getDeclaredClasses()) broken += load(inner.getName());
            return broken;
        } catch (Throwable e) {
            System.out.println("FAIL: " + name + " does not load on Android: " + (e.getCause() == null ? e : e.getCause()));
            return 1;
        }
    }
}
