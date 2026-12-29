package com.flowbreak.app;

import android.content.SharedPreferences;

/**
 * A single grant can outlive the monitor, screen lock or a newer manual REST.
 * UsageEvents needs a wall-time boundary, but elapsedRealtime owns its duration.
 */
final class AccessWindowClock {
    static final String ELAPSED_END = "graceElapsedEnd";
    static final String BOOT = "graceBootCount";
    static final String DURATION = "graceDurationMs";
    static final String SESSION = "graceRestSessionId";

    final long endElapsed;
    final int boot;
    final long duration;
    final long restId;

    AccessWindowClock(long elapsed, int boot, long duration, long restId) {
        this.endElapsed = elapsed + duration;
        this.boot = boot;
        this.duration = duration;
        this.restId = restId;
    }

    void write(SharedPreferences.Editor editor) {
        if (duration == 0L) {
            clear(editor);
            return;
        }
        editor.putLong(ELAPSED_END, endElapsed).putInt(BOOT, boot)
                .putLong(DURATION, duration).putLong(SESSION, restId);
    }

    static void clear(SharedPreferences.Editor editor) {
        editor.remove(ELAPSED_END).remove(BOOT).remove(DURATION).remove(SESSION);
    }

    static AccessWindowClock read(SharedPreferences prefs, long wallEnd, long wall,
            long elapsed, int boot) {
        if (wallEnd <= 0L) return null;
        if (!prefs.contains(ELAPSED_END)) {
            if (prefs.contains(BOOT) || prefs.contains(DURATION) || prefs.contains(SESSION)) return null;
            // Old builds only persisted a wall deadline. Keep the original
            // split (also for replay) instead of inventing an elapsed anchor.
            if (wallEnd - wall > FlowServiceStateStore.GRACE_MS) return null;
            long restId = wallEnd == prefs.getLong(
                    FlowForegroundService.PREF_COMPLETED_REST_GRACE_UNTIL, 0L)
                    ? prefs.getLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 0L) : 0L;
            return new AccessWindowClock(0L, -1, 0L, restId);
        }
        long end = prefs.getLong(ELAPSED_END, 0L);
        long duration = prefs.getLong(DURATION, 0L);
        if (!prefs.contains(SESSION) || end <= 0L || duration <= 0L || duration > FlowServiceStateStore.GRACE_MS
                || end < duration || boot < 0 || prefs.getInt(BOOT, -1) != boot
                || elapsed < end - duration) return null;
        return new AccessWindowClock(end - duration, boot, duration, prefs.getLong(SESSION, 0L));
    }

    long wallEnd(long previous, long wall, long elapsed) {
        if (duration == 0L) return previous - wall <= FlowServiceStateStore.GRACE_MS ? previous : 0L;
        if (elapsed < endElapsed - duration || wall <= 0L) return 0L;
        long remaining = endElapsed - elapsed;
        if (remaining > Long.MAX_VALUE - wall) return 0L;
        long projected = Math.max(0L, wall + remaining);
        // Avoid moving the exact split or recreating the countdown for the
        // sub-millisecond sampling difference between the two clock reads.
        if ((previous > wall) == (remaining > 0) && Math.abs(projected - previous) <= 2L) {
            return previous;
        }
        return projected;
    }
}
