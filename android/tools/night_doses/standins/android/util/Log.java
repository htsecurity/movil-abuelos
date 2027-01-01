package android.util;

/** Silent, unless the test runs with -Dlog=true. */
public final class Log {
    private static int say(String tag, String message, Throwable t) {
        if (Boolean.getBoolean("log")) System.out.println("  " + tag + ": " + message + (t == null ? "" : " " + t));
        return 0;
    }

    public static int i(String tag, String message) {
        return say(tag, message, null);
    }

    public static int w(String tag, String message) {
        return say(tag, message, null);
    }

    public static int w(String tag, String message, Throwable t) {
        return say(tag, message, t);
    }
}
