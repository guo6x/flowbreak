package com.flowbreak.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

/** One local-calendar-day grant. Only the monitor may commit a new access window. */
final class EmergencyUnlockManager {
    static final String DAY = "emergencyUnlockDay";
    static final String WALL_AT = "emergencyUnlockWallAt";
    static final String ELAPSED_AT = "emergencyUnlockMonotonicAt";
    static final String BOOT = "emergencyUnlockBoot";
    private static final long CLOCK_SKEW_TOLERANCE_MS = 60_000L;
    enum Status { OFF, USED, CLOCK_UNCERTAIN, AVAILABLE }

    private EmergencyUnlockManager() { }

    static Status status(Context context) {
        return status(context.getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE),
                System.currentTimeMillis(), SystemClock.elapsedRealtime(), RestSessionClock.currentBootCount(context));
    }

    static Status status(SharedPreferences prefs, long wall, long elapsed, int boot) {
        if (!prefs.getBoolean("allowEmergencyUnlock", true)) return Status.OFF;
        String lastDay = prefs.getString(DAY, "");
        if (lastDay.isEmpty()) return Status.AVAILABLE;
        String today = FlowRepository.dateFor(wall);
        if (today.equals(lastDay)) return Status.USED;
        long lastWall = prefs.getLong(WALL_AT, 0L);
        long lastElapsed = prefs.getLong(ELAPSED_AT, 0L);
        int lastBoot = prefs.getInt(BOOT, -1);
        if (today.compareTo(lastDay) < 0 || wall < lastWall) return Status.CLOCK_UNCERTAIN;
        // A large wall-time jump is not a reboot. On old records with no boot
        // count only a reset of elapsed time is independent evidence of one.
        boolean knownBoot = lastBoot >= 0 && boot >= 0;
        boolean restarted = knownBoot ? boot != lastBoot : elapsed < lastElapsed;
        if (!restarted && lastWall > 0) {
            long delta = elapsed - lastElapsed;
            if (delta < 0 || (wall - lastWall > delta + CLOCK_SKEW_TOLERANCE_MS
                    && FlowRepository.dateFor(lastWall + delta).compareTo(lastDay) <= 0)) {
                return Status.CLOCK_UNCERTAIN;
            }
        }
        return Status.AVAILABLE;
    }

    static int remainingToday(Context context) {
        return status(context) == Status.AVAILABLE ? 1 : 0;
    }

    static boolean tryUnlock(SharedPreferences prefs, long wall, long elapsed, int boot) {
        synchronized (RestSessionClock.LOCK) {
            if (!"BLOCKED".equals(prefs.getString("blockState", ""))
                    || !prefs.getBoolean("monitoringEnabled", true) || prefs.getBoolean("dataErasing", false)
                    || prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0) > 0
                    || prefs.getBoolean(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, false)
                    || RestBeginRequestTokenStore.STATUS_PENDING.equals(
                            prefs.getString(RestBeginRequestTokenStore.PREF_STATUS, ""))
                    || status(prefs, wall, elapsed, boot) != Status.AVAILABLE) return false;
            long duration = FlowServiceStateStore.EMERGENCY_GRACE_MS;
            SharedPreferences.Editor edit = prefs.edit()
                    .putString(DAY, FlowRepository.dateFor(wall)).putLong(WALL_AT, wall)
                    .putLong(ELAPSED_AT, elapsed).putInt(BOOT, boot)
                    .putString("blockState", "GRACE").putLong("graceUntil", wall + duration)
                    .putLong("leftTargetsAt", 0L).putLong("sessionMs", 0L).putString("blockedPackage", "")
                    .putLong("checkpointWallMs", wall).putLong("checkpointElapsedMs", elapsed)
                    .putBoolean("checkpointTargetActive", false)
                    .putBoolean("checkpointInteractionAvailable", false)
                    .putString("checkpointForegroundPackage", "");
            new AccessWindowClock(elapsed, boot, duration, 0L).write(edit);
            return RestStateCommit.commitEmergency(prefs, edit);
        }
    }
}
