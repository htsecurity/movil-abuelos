package org.abueloos.os;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Each stream's lowest and highest index, read once per process: they almost never change while
 * the app runs, and each read is a call into Android's audio service (AbueloCoreService checks
 * the volume many times a minute). Only good reads are kept: a max of 0 or less, or a min read that failed,
 * is asked again next time, so one bad answer cannot hold a stream at 0 until the app restarts.
 * Streams named as live-min streams always read min fresh: for the call stream, AOSP main (read
 * in review, not checked on Android 9-15) can move its min when a Bluetooth call device comes and
 * goes, while its max only changes from fixed tables, so the max is kept for every stream.
 * The current index (get) is never kept. Plain Java, no Android types, so
 * abueloos/tools/remote_volume_selftest.sh runs it on a plain JVM.
 */
final class StreamLimitCache {
    private final Map<Integer, Integer> mins = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> maxes = new ConcurrentHashMap<>();
    private final Set<Integer> liveMinStreams;

    /** liveMinStreams: streams whose min is read on every check instead of kept. */
    StreamLimitCache(int... liveMinStreams) {
        Set<Integer> live = new HashSet<>();
        for (int stream : liveMinStreams) live.add(stream);
        this.liveMinStreams = Collections.unmodifiableSet(live);
    }

    /**
     * The streams of raw with min and max served from this cache. raw.min may throw when the phone
     * cannot say: the stream then counts as min 0 for this check, and nothing is kept.
     */
    VolumeLevels.Streams over(VolumeLevels.Streams raw) {
        return new Cached(raw);
    }

    private final class Cached implements VolumeLevels.Streams {
        private final VolumeLevels.Streams raw;

        Cached(VolumeLevels.Streams raw) {
            this.raw = raw;
        }

        @Override public int min(int stream) {
            Integer known = mins.get(stream);
            if (known != null) return known;
            int read;
            try {
                read = raw.min(stream);
            } catch (RuntimeException e) {
                return 0; // as before: 0 when it cannot say, but asked again next time
            }
            if (read >= 0 && !liveMinStreams.contains(stream)) mins.put(stream, read);
            return read;
        }

        @Override public int max(int stream) {
            Integer known = maxes.get(stream);
            if (known != null) return known;
            int read = raw.max(stream); // a throw goes on to VolumeLevels, which skips the stream
            if (read > 0) maxes.put(stream, read);
            return read;
        }

        @Override public int get(int stream) {
            return raw.get(stream);
        }

        @Override public void set(int stream, int index) {
            raw.set(stream, index);
        }

        @Override public void failed(int stream, RuntimeException e) {
            raw.failed(stream, e);
        }
    }
}
