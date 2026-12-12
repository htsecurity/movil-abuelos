package org.abueloos.os;

/**
 * Runs one task on a single background thread, folding a burst of requests into one run.
 * At most one run waits at a time; the waiting flag is cleared when a run starts, so a request
 * that arrives while the task is running posts exactly one more run after it and no change is
 * missed. Used by AbueloCoreService for its own volume checks. Plain Java, no Android types, so
 * abueloos/tools/remote_volume_selftest.sh runs it on a plain JVM.
 */
final class CoalescedRunner {
    /** Where runs go: must run them one at a time, in order (a HandlerThread's Handler). */
    interface Poster {
        /** False when the runnable was not accepted (e.g. the thread is quitting). */
        boolean post(Runnable run);
    }

    private final Poster poster;
    private final Runnable task;
    private final Runnable runOnce = this::runOnce;
    /** A run is posted and has not started yet. */
    private boolean queued;
    private boolean shutDown;

    CoalescedRunner(Poster poster, Runnable task) {
        this.poster = poster;
        this.task = task;
    }

    /** Asks for one run of the task; does nothing when a run is already waiting or after shutdown. */
    void request() {
        synchronized (this) {
            if (shutDown || queued) return;
            queued = true;
        }
        boolean accepted;
        try {
            accepted = poster.post(runOnce);
        } catch (RuntimeException e) {
            accepted = false;
        }
        if (!accepted) {
            synchronized (this) {
                queued = false; // never stranded: the next request posts again
            }
        }
    }

    /** No run starts after this, even one already posted; a run in progress finishes. */
    void shutdown() {
        synchronized (this) {
            shutDown = true;
        }
    }

    private void runOnce() {
        synchronized (this) {
            queued = false; // cleared at the start, so a request during the run gets its own run
            if (shutDown) return;
        }
        task.run();
    }
}
