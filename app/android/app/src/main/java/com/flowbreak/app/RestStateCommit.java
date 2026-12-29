package com.flowbreak.app;

import android.content.SharedPreferences;
import java.util.Map;
import java.util.Set;

/** REST writers hold both session locks. Android may update memory before a failed disk write. */
final class RestStateCommit {
    private RestStateCommit() {}

    // Only restore fields owned by the REST transition. Never clear user settings, permission
    // flags, a newer BEGIN status or the increasing session sequence on a failed write.
    private static final String[] FIELDS = {
        "blockState", "sessionMs", "graceUntil", "leftTargetsAt", "blockedPackage",
        AccessWindowClock.ELAPSED_END, AccessWindowClock.BOOT,
        AccessWindowClock.DURATION, AccessWindowClock.SESSION,
        "checkpointWallMs", "checkpointElapsedMs", "checkpointTargetActive",
        "checkpointInteractionAvailable", "checkpointForegroundPackage",
        "dbRestRecordedSessionId", BreakPlan.EARLY,
        FlowForegroundService.PREF_REST_STARTED_AT,
        FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT,
        FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT,
        FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID,
        FlowForegroundService.PREF_REST_REQUIRED_MS,
        FlowForegroundService.PREF_REST_SESSION_ID,
        FlowForegroundService.PREF_REST_START_TARGET_ACTIVE,
        FlowForegroundService.PREF_REST_START_INTERACTION_AVAILABLE,
        FlowForegroundService.PREF_REST_START_FOREGROUND_PACKAGE,
        FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN,
        FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN,
        FlowForegroundService.PREF_REST_TARGET_APPS,
        FlowForegroundService.PREF_REST_TARGET_SESSION_ID,
        FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING,
        FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID,
        FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID,
        FlowForegroundService.PREF_INTERRUPTED_REST_AT,
        FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID,
        FlowForegroundService.PREF_COMPLETED_REST_GRACE_UNTIL,
        FlowForegroundService.PREF_PULLBACK_SESSION_ID,
        FlowForegroundService.PREF_PULLBACK_STARTED_AT,
        FlowForegroundService.PREF_PULLBACK_STARTED_ELAPSED,
        FlowForegroundService.PREF_PULLBACK_BOOT,
        FlowForegroundService.PREF_PULLBACK_TARGET_MS,
        FlowForegroundService.PREF_PULLBACK_LEFT_AT,
        FlowForegroundService.PREF_PULLBACK_SAW_TARGET,
        FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED,
        FlowForegroundService.PREF_PULLBACK_RESOLVED,
        FlowForegroundService.PREF_PULLBACK_SUCCESS
    };

    static boolean commit(SharedPreferences preferences, SharedPreferences.Editor editor) {
        return commit(preferences, editor, FIELDS);
    }

    static boolean commitCheckpoint(SharedPreferences preferences, SharedPreferences.Editor editor) {
        return commit(preferences, editor, new String[] {
                "blockState", "sessionMs", "graceUntil", "leftTargetsAt", "blockedPackage",
                AccessWindowClock.ELAPSED_END, AccessWindowClock.BOOT,
                AccessWindowClock.DURATION, AccessWindowClock.SESSION,
                "checkpointWallMs", "checkpointElapsedMs", "checkpointTargetActive",
                "checkpointInteractionAvailable", "checkpointForegroundPackage", UsageCheckpoint.KEY,
                FlowForegroundService.PREF_PULLBACK_SESSION_ID,
                FlowForegroundService.PREF_PULLBACK_STARTED_AT,
                FlowForegroundService.PREF_PULLBACK_TARGET_MS,
                FlowForegroundService.PREF_PULLBACK_LEFT_AT,
                FlowForegroundService.PREF_PULLBACK_SAW_TARGET,
                FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED,
                FlowForegroundService.PREF_PULLBACK_RESOLVED,
                FlowForegroundService.PREF_PULLBACK_SUCCESS
        });
    }

    static boolean commitEmergency(SharedPreferences preferences, SharedPreferences.Editor editor) {
        return commit(preferences, editor, new String[] {
                EmergencyUnlockManager.DAY, EmergencyUnlockManager.WALL_AT,
                EmergencyUnlockManager.ELAPSED_AT, EmergencyUnlockManager.BOOT,
                "blockState", "sessionMs", "graceUntil", "leftTargetsAt", "blockedPackage",
                AccessWindowClock.ELAPSED_END, AccessWindowClock.BOOT,
                AccessWindowClock.DURATION, AccessWindowClock.SESSION,
                "checkpointWallMs", "checkpointElapsedMs", "checkpointTargetActive",
                "checkpointInteractionAvailable", "checkpointForegroundPackage"
        });
    }

    @SuppressWarnings("unchecked")
    private static boolean commit(SharedPreferences preferences, SharedPreferences.Editor editor,
            String[] fields) {
        Map<String, ?> before = preferences.getAll();
        if (editor.commit()) return true;
        SharedPreferences.Editor restore = preferences.edit();
        for (String field : fields) {
            Object value = before.get(field);
            if (value == null) restore.remove(field);
            else if (value instanceof String) restore.putString(field, (String) value);
            else if (value instanceof Long) restore.putLong(field, (Long) value);
            else if (value instanceof Integer) restore.putInt(field, (Integer) value);
            else if (value instanceof Boolean) restore.putBoolean(field, (Boolean) value);
            else if (value instanceof Set) restore.putStringSet(field, (Set<String>) value);
        }
        // Restore the in-process snapshot even if the disk is still full. Never report success.
        restore.apply();
        return false;
    }
}
