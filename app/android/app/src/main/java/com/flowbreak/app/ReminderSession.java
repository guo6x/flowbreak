package com.flowbreak.app;

import java.util.Set;

/**
 * Notification only. A sample never opens an access window, updates statistics
 * or hands time to the blocker. Losing the clock or query breaks continuity.
 */
final class ReminderSession {
    static final long STEP_MS = 2_000L;
    static final long LATE_MS = 6_000L;
    static final long HISTORY_MS = 180_000L;
    private final Set<String> targets;
    private final long limitMs;
    private String previous = "";
    private long wall;
    private long elapsed;
    private long awaySince;
    private long used;
    private boolean notified;
    private boolean awaitingEvent;
    private long lastDelay;
    private boolean replayed;

    ReminderSession(Set<String> targets, int minutes) {
        this.targets = targets;
        limitMs = Math.max(1, minutes) * 60_000L;
    }

    long usedMs() { return used; }
    long delayMs() { return lastDelay; }
    boolean replayed() { return replayed; }
    boolean observed() { return used > 0L; }
    boolean needsEvent() { return awaitingEvent; }
    void delivered() { if (used >= limitMs && inTarget()) notified = true; }
    boolean reminded() { return notified; }
    boolean inTarget() { return targets.contains(previous); }
    long wall() { return wall; }
    String previous() { return previous; }

    boolean pastHistory(long ticks) {
        return wall > 0L && ticks - elapsed > HISTORY_MS;
    }

    boolean needsHistory(long now, long ticks) {
        long delta = ticks - elapsed;
        return wall > 0 && delta > LATE_MS && delta <= HISTORY_MS && validClock(now, ticks);
    }

    private boolean validClock(long now, long ticks) {
        return now > wall && ticks > elapsed && Math.abs((now - wall) - (ticks - elapsed)) <= 1_000L;
    }

    void interrupt() {
        reset();
        previous = "";
        awaitingEvent = true;
        wall = elapsed = 0;
    }

    private void reset() {
        used = awaySince = 0;
        notified = false;
    }

    private void count(long start, long end, boolean target) {
        if (target) {
            if (awaySince > 0 && start - awaySince >= BlockStateMachine.LEAVE_RESET_MS) reset();
            awaySince = 0;
            used = Math.min(limitMs, used + end - start);
        } else {
            if (awaySince == 0) awaySince = start;
            if (end - awaySince >= BlockStateMachine.LEAVE_RESET_MS) reset();
        }
    }

    /** Returns true while a notice is due. Commit delivery only after notify() succeeds. */
    boolean sample(long now, long ticks, String app, TargetSessionGapReconciler.Result interval) {
        if (app == null || app.isEmpty()) {
            interrupt();
            return false;
        }
        // The service poll and the system deadline can fire in the same millisecond.
        if (wall > 0 && ticks == elapsed && app.equals(previous) && Math.abs(now - wall) <= 1L) {
            return inTarget() && used >= limitMs && !notified;
        }
        awaitingEvent = false;
        boolean current = targets.contains(app);
        long delta = ticks - elapsed;
        boolean late = wall > 0 && delta > LATE_MS;
        boolean valid = wall > 0 && validClock(now, ticks);
        if (late) {
            lastDelay = delta;
            replayed = false;
        }
        if (valid && delta > HISTORY_MS && current && freshEntry(interval, app, now)) {
            // A new foreground event proves where we are now, never how long we were there.
            reset();
        } else if (valid && delta <= HISTORY_MS && matches(interval, app, current, wall, now, late)) {
            // Map event boundaries to elapsed time. Small wall-clock corrections
            // must not build up into an early notice or reset the away timeout.
            long start = elapsed;
            for (TargetSessionGapReconciler.TimelineSegment part : interval.segments) {
                long end = elapsed + (part.endWallMs - wall) * delta / (now - wall);
                if (!part.interactionAvailable) reset();
                else count(start, end, part.contributesUsage());
                start = end;
            }
            if (late) replayed = true;
        } else if (!valid || late) {
            reset();
            if (wall > 0L) {
                interrupt();
                return false;
            }
        } else {
            // No reliable transition timestamp: credit only two matching
            // target samples; never backfill an entire visit on entry.
            count(elapsed, ticks, current && app.equals(previous));
        }
        previous = app;
        wall = now;
        elapsed = ticks;
        return current && used >= limitMs && !notified;
    }

    private static boolean freshEntry(TargetSessionGapReconciler.Result interval, String app, long now) {
        if (!matches(interval, app, true, now - STEP_MS, now, false)) return false;
        boolean resumed = false;
        for (TargetSessionGapReconciler.Transition event : interval.transitions) {
            // Old activities may stop after the new one resumed. Reject competing
            // foregrounds or screen/keyguard changes within this short window.
            if (event.eventType == TargetSessionGapReconciler.EventType.BACKGROUND) continue;
            if (event.eventType != TargetSessionGapReconciler.EventType.FOREGROUND
                    || !event.interactionAvailable || !app.equals(event.foregroundPackage)) return false;
            resumed = true;
        }
        return resumed;
    }

    private static boolean matches(TargetSessionGapReconciler.Result interval, String app,
            boolean current, long start, long now, boolean needsLongProof) {
        if (interval == null || interval.status != TargetSessionGapReconciler.Status.SUCCESS
                || interval.coverageMs != now - start || !interval.finalInteractionAvailable
                || !app.equals(interval.finalForegroundPackage) || interval.finalTargetActive != current
                || interval.segments.isEmpty() || interval.segments.get(0).startWallMs != start) return false;
        // An empty event list plus an unchanged stale endpoint cannot prove
        // continuous use across a freeze. Require an actual foreground event.
        if (interval.coverageMs <= LATE_MS && !needsLongProof) return true;
        for (TargetSessionGapReconciler.Transition event : interval.transitions) {
            if (event.eventType == TargetSessionGapReconciler.EventType.FOREGROUND) return true;
        }
        return false;
    }
}
