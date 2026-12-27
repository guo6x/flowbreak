package com.flowbreak.app;

/**
 * Process-local evidence only. No app names, wall clock or per-tick storage.
 * A healthy service heartbeat alone cannot prove the timer moved.
 */
final class TimingCheck {
    private static final long MAX_SAMPLE_GAP = 6_000L;
    private static final long STALL_MS = 10_000L;
    private static final long FRESH_MS = 90_000L;
    private long lastSample;
    private long stoppedFor;
    private long progressAt;
    private long stalledAt;
    private long restSession;
    private long restAt;
    private int storageFailures;

    synchronized void reset() {
        lastSample = stoppedFor = progressAt = stalledAt = restSession = restAt = 0;
        storageFailures = 0;
    }

    synchronized void breakContinuity() {
        lastSample = stoppedFor = 0;
    }

    synchronized void sample(long elapsed, boolean continuousTarget, BlockStateMachine.State state,
                             long before, long after) {
        if (!continuousTarget || elapsed <= 0 || after < before
                || (state != BlockStateMachine.State.IDLE && state != BlockStateMachine.State.PERCEPTION
                    && state != BlockStateMachine.State.COGNITION)) {
            breakContinuity();
            return;
        }
        long delta = elapsed - lastSample;
        if (after > before) {
            progressAt = elapsed;
            stoppedFor = stalledAt = 0;
        } else if (lastSample > 0 && delta > 0 && delta <= MAX_SAMPLE_GAP) {
            stoppedFor += delta;
            if (stoppedFor >= STALL_MS) stalledAt = elapsed;
        } else {
            stoppedFor = 0;
        }
        lastSample = elapsed;
    }

    synchronized void verifiedRest(long sessionId, long elapsed) {
        restSession = sessionId;
        restAt = elapsed;
        breakContinuity();
    }

    synchronized void checkpoint(boolean saved) {
        storageFailures = saved ? 0 : Math.min(3, storageFailures + 1);
    }

    synchronized String failure(long now, boolean monitoring, BlockStateMachine.State state) {
        if (storageFailures >= 3) return "CHECKPOINT_WRITE_FAILED";
        if (monitoring && fresh(stalledAt, now) && (state == BlockStateMachine.State.IDLE
                || state == BlockStateMachine.State.PERCEPTION || state == BlockStateMachine.State.COGNITION)) {
            return "TIMER_STALLED";
        }
        return "";
    }

    synchronized String observation(long now, long activeRest, long started, boolean needsVerification) {
        if (activeRest > 0) {
            if (!needsVerification) return "REST_IDLE";
            long verified = restSession == activeRest ? restAt : 0;
            if (verified > 0 && now >= verified && now - verified <= STALL_MS) return "REST_VERIFIED";
            long reference = Math.max(verified, started);
            return reference > 0 && now > reference && now - reference > STALL_MS
                    ? "REST_DELAYED" : "REST_PENDING";
        }
        if (fresh(stalledAt, now)) return "TIMER_STALLED";
        return fresh(progressAt, now) ? "TIMER_MOVED" : "NO_RECENT_SAMPLE";
    }

    private static boolean fresh(long at, long now) {
        return at > 0 && now >= at && now - at <= FRESH_MS;
    }
}
