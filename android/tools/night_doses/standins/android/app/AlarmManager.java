package android.app;

import java.util.Map;
import java.util.TreeMap;

/** The alarms of one phone. The test's clock rings them (NightPhone). */
public class AlarmManager {
    public static final class AlarmClockInfo {
        final long at;

        public AlarmClockInfo(long at, PendingIntent show) {
            this.at = at;
        }
    }

    public static final class Alarm {
        public final long at;
        public final PendingIntent what;

        Alarm(long at, PendingIntent what) {
            this.at = at;
            this.what = what;
        }
    }

    /** One alarm per number: arming it again moves it. */
    public final Map<Integer, Alarm> armed = new TreeMap<>();

    public void setAlarmClock(AlarmClockInfo info, PendingIntent what) {
        armed.put(what.request, new Alarm(info.at, what));
    }

    public void cancel(PendingIntent what) {
        armed.remove(what.request);
    }

    /** The alarm that rings first, or null. */
    public Alarm next() {
        Alarm first = null;
        for (Alarm a : armed.values()) if (first == null || a.at < first.at) first = a;
        return first;
    }

    /** It rang: Android forgets it before the app hears it. */
    public void rang(Alarm a) {
        armed.values().remove(a);
    }
}
