package org.abueloos.os;

/** One visit to the UNION of nearby circles. No coordinates or building identity kept.
 * A short GPS loss indoors is not an exit. Only independent samples can confirm an
 * uncertain exit, and a reliable reading beyond the radius exits immediately. */
final class ChurchVisit {
    static final double RADIUS=300.0;
    static final long HOLD_MS=30*60_000L;
    static final long FRESH_MS=120_000L;
    private static final long EXIT_GAP=3_000L;
    private long seen,pending;
    private boolean inside;
    private double distance=Double.POSITIVE_INFINITY;

    /** Use boot time, independent of changes to the phone clock. Some Android 11
     * GPS providers instead put Unix milliseconds in both fields. For live callbacks
     * only, require both dates to agree and a very short delivery window. Never
     * reinterpret an arbitrary future monotonic time or an old cached reading. */
    static long sampleTime(long now, long wallNow, long elapsed, long utc) {
        if (elapsed > 0 && elapsed <= now) return elapsed;
        if (wallNow < 1_000_000_000_000L || elapsed < 1_000_000_000_000L
                || utc < 1_000_000_000_000L || Math.abs(elapsed - utc) > 1000) return 0;
        long age = wallNow - Math.min(elapsed, utc);
        if (age < -1000 || age > 15000 || age >= now) return 0;
        return now - Math.max(0, age);
    }

    static boolean usable(long now,long at,float accuracy){
        return at>0 && at<=now && now-at<FRESH_MS && accuracy>0 && accuracy<=50;
    }

    void resume(long lastInside){
        if(lastInside>0){inside=true;seen=lastInside;}
    }

    boolean update(long now,long at,float accuracy,double metres){
        if(inside && (now<seen || now-seen>=HOLD_MS)){
            inside=false;seen=0;pending=0;
        }
        if(!usable(now,at,accuracy) || at<=seen || at<pending || !(metres>=0))return inside;
        distance=metres;
        if(inside && metres>RADIUS && metres-RADIUS<accuracy){
            if(pending==0 || at-pending>FRESH_MS){pending=at;return true;}
            if(at-pending<EXIT_GAP)return true;
        }
        pending=0;
        seen=at;
        inside=metres<=RADIUS;
        return inside;
    }

    long lastInside(){return inside?seen:0;}
    long interval(long now,float speed){
        if(pending!=0)return 8000;
        if(now-seen>FRESH_MS || seen==0)return 20000;
        boolean moving=speed>=1;
        if(Math.abs(distance-RADIUS)<160)return moving?8000:15000;
        if(speed>=4)return 12000;
        return moving?15000:(distance<900?20000:30000);
    }
}
