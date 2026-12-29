package com.flowbreak.app;

import java.util.Set;
import com.flowbreak.app.TargetSessionGapReconciler.Event;
import com.flowbreak.app.TargetSessionGapReconciler.EventType;

/**
 * Process-local evidence for a single pause. A live sample starts a candidate;
 * only a second pass over UsageEvents can confirm it. No background polling is
 * added. A gap is acceptable during sleep only with a matching screen-off edge.
 */
final class PauseEvidence {
    interface History {
        ForegroundUsageDetector.GapQuery query(long start, long end);
    }

    private static final long MAX_POLL_MS = 6_000L;
    private static final long ANCHOR_MS = 10_000L;
    private static final long MAX_DRIFT_MS = 1_000L;
    private String key = "";
    private long required;
    private long wall;
    private long elapsed;
    private long previous;
    private boolean screenOff;
    private String first = "";

    void arm(String identity, long durationMs) {
        clear();
        if (identity == null || identity.isEmpty() || durationMs < BlockStateMachine.LEAVE_RESET_MS) return;
        key = identity;
        required = durationMs;
    }

    void clear() {
        key = "";
        wall = elapsed = previous = 0L;
        first = "";
        screenOff = false;
    }

    String key() { return key; }

    boolean observe(long now, long ticks, boolean locked, String app, Set<String> targets, History history) {
        if (key.isEmpty()) return false;
        if (now <= 0L || ticks <= 0L || targets == null || targets.isEmpty() || history == null
                || (!locked && (app == null || app.isEmpty()))) {
            clear();
            return false;
        }
        boolean target = !locked && targets.contains(app);
        if (wall != 0L && (ticks < previous || now < wall
                || Math.abs((now - wall) - (ticks - elapsed)) > MAX_DRIFT_MS
                || (!screenOff && ticks - previous > MAX_POLL_MS))) {
            clear();
            return false;
        }
        if (wall != 0L && now - wall >= required && ticks - elapsed >= required) {
            long original = wall;
            boolean valid;
            try {
                valid = verified(now, ticks, target, locked, app, targets, history);
            } catch (RuntimeException unavailable) {
                clear();
                return false;
            }
            // A late screen-off event moves the start forward. Never shorten the pause.
            if (wall != original && locked && (now - wall < required || ticks - elapsed < required)) previous = ticks;
            else clear();
            return valid;
        }
        if (target) {
            wall = elapsed = previous = 0L;
            return false;
        }
        if (wall == 0L || locked != screenOff) {
            wall = now;
            elapsed = ticks;
            screenOff = locked;
            first = locked ? "" : app;
        }
        previous = ticks;
        return false;
    }

    private boolean verified(long now, long ticks, boolean target, boolean locked, String app, Set<String> targets,
            History history) {
        long begin = Math.max(0L, wall - ANCHOR_MS);
        ForegroundUsageDetector.GapQuery result = history.query(begin, now);
        if (result == null || !result.succeeded) return false;
        boolean anchored = false;
        boolean exited = false;
        long last = begin;
        long boundary = wall + required;
        for (Event event : result.events) {
            if (event == null || event.type == null || event.timestamp < last || event.timestamp > now) return false;
            last = event.timestamp;
            boolean off = event.type == EventType.SCREEN_NON_INTERACTIVE || event.type == EventType.KEYGUARD_SHOWN;
            boolean on = event.type == EventType.SCREEN_INTERACTIVE || event.type == EventType.KEYGUARD_HIDDEN;
            boolean resumed = event.type == EventType.FOREGROUND;
            if (last <= wall) {
                if (off || on) anchored = screenOff && off;
                if (resumed) anchored = !screenOff && first.equals(event.packageName);
                if (!screenOff && event.type == EventType.BACKGROUND && first.equals(event.packageName)) anchored = false;
            } else if (!anchored && off && screenOff && last - wall <= MAX_DRIFT_MS) {
                elapsed += last - wall;
                wall = last;
                boundary = wall + required;
                anchored = true;
            } else if (last < boundary) {
                if ((screenOff && on) || (!screenOff && off)) return false;
                if (resumed && (event.packageName == null || event.packageName.isEmpty()
                        || targets.contains(event.packageName))) return false;
            } else if ((screenOff && on) || (resumed && app.equals(event.packageName))) {
                exited = true;
            }
        }
        return anchored && ticks - elapsed >= required && now >= boundary && (!(target || screenOff && !locked) || exited);
    }
}
