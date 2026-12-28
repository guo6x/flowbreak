package com.flowbreak.app;

/** A user-initiated, process-local sample. No UsageStats or service is involved. */
final class BackgroundCheck {
    static final long STEP_MS = 2_000L;
    static final long MIN_MS = 60_000L;
    static final long MAX_MS = 180_000L;
    static final long GAP_MS = 6_000L;
    enum Result { INTERRUPTED, TOO_SHORT, TOO_LONG, SCREEN_OFF, GAP, REGULAR }

    private final long start;
    private long last;
    private long longest;
    private long gapStart;
    private boolean invalid;
    private boolean screenOff;
    private boolean finished;
    private int samples;

    BackgroundCheck(long now) {
        start = last = now;
    }

    synchronized void screenOff() {
        screenOff = true;
    }

    synchronized void interrupt() {
        invalid = true;
    }

    synchronized boolean sample(long now, boolean interactive) {
        if (finished || invalid || now - start > MAX_MS) return false;
        if (!interactive) screenOff = true;
        record(now);
        samples++;
        return !invalid && !screenOff && now - start < MAX_MS;
    }

    private void record(long now) {
        if (now < last) invalid = true;
        if (now - last > longest) {
            longest = now - last;
            gapStart = last - start;
        }
        last = now;
    }

    synchronized Result finish(long now) {
        if (finished) return Result.INTERRUPTED;
        finished = true;
        record(now); // A frozen process may not have delivered even one callback.
        if (invalid) return Result.INTERRUPTED;
        if (screenOff) return Result.SCREEN_OFF;
        if (duration() < MIN_MS) return Result.TOO_SHORT;
        if (duration() > MAX_MS) return Result.TOO_LONG;
        if (longest > GAP_MS) return Result.GAP;
        return samples > 0 ? Result.REGULAR : Result.INTERRUPTED;
    }

    long duration() { return last - start; }
    long longest() { return longest; }
    long gapStart() { return gapStart; }
}
