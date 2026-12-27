package com.flowbreak.app;

/**
 * Pure, deterministic blocker state machine. Android services only provide time
 * and foreground-package observations; all threshold behavior lives here so it
 * can be covered by local unit tests.
 */
public final class BlockStateMachine {
    public enum State {
        IDLE, PERCEPTION, COGNITION, BLOCKED, RESTING, GRACE
    }

    public static final long LEAVE_RESET_MS = 30_000L;

    private State state;
    private long sessionMs;
    private long graceUntil;
    private AccessWindowClock accessClock;
    private long lastCheckAt;
    private long leftTargetsAt;
    private String blockedPackage;
    private boolean targetActive;

    public BlockStateMachine(
            State state,
            long sessionMs,
            long graceUntil,
            long leftTargetsAt,
            String blockedPackage
    ) {
        this.state = state == null ? State.IDLE : state;
        this.sessionMs = Math.max(0, sessionMs);
        this.graceUntil = Math.max(0, graceUntil);
        this.leftTargetsAt = Math.max(0, leftTargetsAt);
        this.blockedPackage = blockedPackage == null ? "" : blockedPackage;
    }

    public State update(boolean targetInForeground, String foregroundPackage, long now, long limitMs) {
        limitMs = Math.max(1_000L, limitMs);
        long delta = lastCheckAt <= 0 ? 0 : Math.max(0, Math.min(10_000L, now - lastCheckAt));
        lastCheckAt = now;

        return updateWithDelta(targetInForeground, foregroundPackage, now, limitMs, delta, now);
    }

    /**
     * Applies an ordered, independently verified historical interval.
     *
     * <p>The ordinary live path keeps its ten-second clamp.  Only this replay
     * API may use the full elapsed interval, and only callers that have
     * reconstructed an ordered timeline may invoke it.</p>
     */
    public State updateVerifiedHistory(
            boolean targetInForeground,
            String foregroundPackage,
            long now,
            long limitMs
    ) {
        limitMs = Math.max(1_000L, limitMs);
        if (lastCheckAt > 0L && now < lastCheckAt) return state;
        if (state == State.GRACE
                && lastCheckAt > 0L
                && graceUntil > lastCheckAt
                && graceUntil < now) {
            long graceBoundary = graceUntil;
            long deltaToGraceBoundary = graceBoundary - lastCheckAt;
            lastCheckAt = graceBoundary;
            updateWithDelta(
                    targetInForeground,
                    foregroundPackage,
                    graceBoundary,
                    limitMs,
                    deltaToGraceBoundary,
                    graceBoundary
            );
        }
        long delta = lastCheckAt <= 0L ? 0L : Math.max(0L, now - lastCheckAt);
        lastCheckAt = now;
        return updateWithDelta(targetInForeground, foregroundPackage, now, limitMs, delta, now);
    }

    /**
     * Applies the first live observation after a verified replay.
     *
     * <p>The elapsed delta remains subject to the ordinary ten-second live
     * clamp.  A target re-entry may, however, use only the verified endpoint
     * for the thirty-second leave-reset decision; the unverified tail must not
     * be treated as proven non-target time.</p>
     */
    public State updateAfterVerifiedGap(
            boolean targetInForeground,
            String foregroundPackage,
            long now,
            long verifiedThrough,
            long limitMs
    ) {
        limitMs = Math.max(1_000L, limitMs);
        if (lastCheckAt > 0L && now < lastCheckAt) return state;
        long previous = lastCheckAt;
        long delta = lastCheckAt <= 0L ? 0L : Math.max(0L, Math.min(10_000L, now - lastCheckAt));
        long resetEvaluationAt = verifiedThrough >= previous && verifiedThrough <= now
                ? verifiedThrough
                : previous;
        lastCheckAt = now;
        return updateWithDelta(
                targetInForeground,
                foregroundPackage,
                now,
                limitMs,
                delta,
                resetEvaluationAt
        );
    }

    // Keep the time already spent away when wall time moves. An elapsed
    // rollback (e.g. reboot) cannot establish any additional time away.
    void reconcileLeaveClock(long checkpointWall, long checkpointElapsed, long wall, long elapsed) {
        if (leftTargetsAt <= 0L || checkpointWall < leftTargetsAt || checkpointElapsed <= 0L) return;
        long wallDelta = wall - checkpointWall;
        long elapsedDelta = elapsed - checkpointElapsed;
        if (wallDelta >= 0L && elapsedDelta >= 0L
                && Math.abs(wallDelta - elapsedDelta) <= RestSessionClock.MAX_WALL_ELAPSED_SKEW_MS) return;
        long away = Math.min(LEAVE_RESET_MS, checkpointWall - leftTargetsAt)
                + Math.min(LEAVE_RESET_MS, Math.max(0L, elapsedDelta));
        leftTargetsAt = Math.max(1L, wall - Math.min(LEAVE_RESET_MS, away));
    }

    void attachAccessClock(AccessWindowClock clock, long wall, long elapsed) {
        accessClock = clock;
        if (clock == null) graceUntil = 0L;
        else refreshAccessClock(wall, elapsed);
    }

    void refreshAccessClock(long wall, long elapsed) {
        if (accessClock != null && graceUntil > 0L) {
            graceUntil = accessClock.wallEnd(graceUntil, wall, elapsed);
        }
    }

    AccessWindowClock accessClock() {
        return graceUntil > 0L ? accessClock : null;
    }

    /** Seeds the state-machine clock at a persisted monitor checkpoint. */
    public void seedCheckpoint(long checkpointWallMs, boolean targetActive) {
        lastCheckAt = Math.max(0L, checkpointWallMs);
        this.targetActive = targetActive;
    }

    private State updateWithDelta(
            boolean targetInForeground,
            String foregroundPackage,
            long now,
            long limitMs,
            long delta,
            long leaveResetEvaluationAt
    ) {

        // A new manual REST owns the state even if earlier grace has time left.
        if (state == State.RESTING) return state;
        if (graceUntil > now) {
            state = State.GRACE;
            leftTargetsAt = 0;
            targetActive = targetInForeground;
            return state;
        }
        if (state == State.GRACE && graceUntil <= now) {
            sessionMs = 0;
            graceUntil = 0;
            state = State.IDLE;
            targetActive = false;
        }

        if (targetInForeground) {
            // A target can be foreground again after the phone was locked or
            // FlowBreak was backgrounded. Reset before accepting it when the
            // user has been away from every target for the full grace period.
            // BLOCKED is sticky: only a completed rest or a legitimate
            // emergency unlock may leave it, never plain time away.
            if (leftTargetsAt > 0
                    && leaveResetEvaluationAt - leftTargetsAt >= LEAVE_RESET_MS
                    && state != State.BLOCKED) {
                reset();
            }
            leftTargetsAt = 0;
            if (targetActive) sessionMs += delta;
            targetActive = true;
            blockedPackage = foregroundPackage == null ? "" : foregroundPackage;
            state = stateFor(sessionMs, limitMs);
            return state;
        }

        if (state == State.BLOCKED) {
            // Once blocked, staying away must not reset the session: returning
            // to a target later must re-enter BLOCKED immediately.
            if (leftTargetsAt == 0 && sessionMs > 0) leftTargetsAt = now;
            targetActive = false;
            return state;
        }

        if (leftTargetsAt == 0 && sessionMs > 0) {
            leftTargetsAt = now;
        } else if (now - leftTargetsAt >= LEAVE_RESET_MS) {
            reset();
        }
        targetActive = false;
        return state;
    }

    public State beginRest() {
        state = State.RESTING;
        return state;
    }

    /** Marks a screen-off transition as leaving all target applications. */
    public void onScreenOff(long now) {
        targetActive = false;
        lastCheckAt = now;
        if (state != State.RESTING && state != State.GRACE && sessionMs > 0 && leftTargetsAt == 0) {
            leftTargetsAt = now;
        }
    }

    /** Prevents elapsed wall-clock time while the display was off from being counted. */
    public void onScreenOn(long now) {
        targetActive = false;
        lastCheckAt = now;
    }

    public State completeRest(long now, long graceMs) {
        sessionMs = 0;
        leftTargetsAt = 0;
        blockedPackage = "";
        targetActive = false;
        accessClock = null;
        graceUntil = now + Math.max(0, graceMs);
        state = State.GRACE;
        lastCheckAt = now;
        return state;
    }

    State stateAfterCancellation(long limitMs, long now) {
        return graceUntil > now ? State.GRACE : stateFor(sessionMs, limitMs);
    }

    public State cancelRest(long limitMs) {
        return cancelRest(limitMs, lastCheckAt);
    }

    State cancelRest(long limitMs, long now) {
        state = stateAfterCancellation(limitMs, now);
        if (state != State.GRACE) graceUntil = 0L;
        return state;
    }

    public State emergencyUnlock(long now, long graceMs) {
        return completeRest(now, graceMs);
    }

    /**
     * Ends the user's monitoring lifecycle without touching historical usage.
     * Unlike the ordinary leave reset, this also clears GRACE/RESTING and
     * advances the observation clock so a later restart cannot resurrect an
     * old protection state.
     */
    public State stopMonitoring(long now) {
        state = State.IDLE;
        sessionMs = 0;
        graceUntil = 0;
        lastCheckAt = Math.max(0, now);
        leftTargetsAt = 0;
        blockedPackage = "";
        targetActive = false;
        return state;
    }

    public void reset() {
        state = State.IDLE;
        sessionMs = 0;
        leftTargetsAt = 0;
        blockedPackage = "";
    }

    public static State stateFor(long sessionMs, long limitMs) {
        double ratio = sessionMs / (double) Math.max(1L, limitMs);
        if (ratio >= 1.20d) return State.BLOCKED;
        if (ratio >= 1.00d) return State.COGNITION;
        if (ratio >= 0.80d) return State.PERCEPTION;
        return State.IDLE;
    }

    public State getState() { return state; }
    public long getSessionMs() { return sessionMs; }
    public long getGraceUntil() { return graceUntil; }
    public long getLeftTargetsAt() { return leftTargetsAt; }
    public String getBlockedPackage() { return blockedPackage; }
    public boolean getTargetActive() { return targetActive; }
    public long getLastCheckAt() { return lastCheckAt; }
}
