package com.flowbreak.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import java.util.Set;

/**
 * 负责前台服务的启停动作、当前阻断状态读取和疲劳百分比兼容返回。
 * 不持有 Activity，不直接处理 PluginCall。
 *
 * 必须保持原有的 ContextCompat.startForegroundService 与 Context.startService 选择条件：
 * SDK >= O 且 action != ACTION_STOP 时使用 startForegroundService，否则使用 startService。
 */
public final class NativeFlowServiceController {
    private final Context context;

    public NativeFlowServiceController(Context context) {
        this.context = context.getApplicationContext();
    }

    /** 发送一个 action 到 FlowForegroundService。 */
    public void sendAction(String action) {
        sendAction(action, null);
    }

    /** Sends an action with the REST session identity captured by its caller. */
    public void sendAction(String action, Long expectedRestSessionId) {
        sendAction(action, expectedRestSessionId, null);
    }

    /** Sends an action bound to a REST begin/cancel request token. */
    public void sendAction(
            String action,
            Long expectedRestSessionId,
            String restBeginRequestToken
    ) {
        Intent intent = new Intent(context, FlowForegroundService.class);
        if (NativeFlowPermissionManager.isUnsupportedDevice()) {
            if (FlowForegroundService.ACTION_STOP.equals(action)) {
                // A stop command must not create the very service it wants to stop.
                context.stopService(intent);
                return;
            }
            throw new IllegalStateException(
                    NativeFlowPermissionManager.UNSUPPORTED_DEVICE_FOR_RELIABLE_MONITORING);
        }
        if (!FlowForegroundService.ACTION_STOP.equals(action) && (ReminderService.running()
                || ReminderService.enabled(context.getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE)))) {
            throw new IllegalStateException("请先暂停自动提醒。");
        }
        intent.setAction(action);
        if (expectedRestSessionId != null) {
            intent.putExtra(
                    FlowForegroundService.EXTRA_EXPECTED_REST_SESSION_ID,
                    expectedRestSessionId
            );
        }
        if (restBeginRequestToken != null) {
            intent.putExtra(
                    FlowForegroundService.EXTRA_REST_BEGIN_REQUEST_TOKEN,
                    restBeginRequestToken
            );
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !FlowForegroundService.ACTION_STOP.equals(action)) {
            ContextCompat.startForegroundService(context, intent);
        } else {
            context.startService(intent);
        }
    }

    /** One health verdict for both surfaces. Call from a worker on the native screen. */
    static JSObject protectionStatus(SharedPreferences preferences, NativeFlowPermissionManager permissions) {
        Set<String> targets = PreferenceUtils.getMigratedTargetApps(preferences);
        boolean monitoringEnabled = preferences.getBoolean("monitoringEnabled", true);
        int limitMinutes = Math.max(1, preferences.getInt("limitMinutes", 25));
        FlowForegroundService.RuntimeConfigurationMatch runtimeConfigurationMatch =
                FlowForegroundService.compareRuntimeConfiguration(
                        targets,
                        monitoringEnabled,
                        limitMinutes
                );
        ProtectionRuntimeHealthEvaluator.Result runtimeHealth =
                FlowForegroundService.getCurrentProtectionRuntimeHealth();
        long currentHeartbeatWall = FlowForegroundService.getLastCompletedMonitorTickWallMs();
        long currentHeartbeatElapsed = runtimeHealth.lastCompletedMonitorTickElapsedMs;
        long nowElapsed = runtimeHealth.nowElapsedMs;
        JSObject permissionState = permissions.permissionState();
        boolean supportedRuntime = permissionState.optBoolean("protectionRuntimeAvailable", false);
        boolean hasUsageStats = permissionState.optBoolean("hasUsageStats");
        boolean hasOverlay = permissionState.optBoolean("hasOverlay");
        boolean serviceRuntimeActive = runtimeHealth.serviceRuntimeActive;
        boolean monitorThreadAlive = runtimeHealth.monitorThreadAlive;
        boolean strongRequested = PreferenceUtils.isStrongBlockingEnabled(
                preferences, "domestic".equals(BuildConfig.CHANNEL)
        );
        boolean accessibilityEnabledInSettings = permissionState.optBoolean("hasAccessibility");
        boolean accessibilityRuntimeConnected = AccessibilityRuntimeState.isConnected();
        ProtectionStatusEvaluator.Result status = ProtectionStatusEvaluator.evaluate(
                new ProtectionStatusEvaluator.Input(
                        preferences.getBoolean("serviceConfigured", false),
                        monitoringEnabled,
                        supportedRuntime,
                        !targets.isEmpty(),
                        runtimeConfigurationMatch.targetSetMatchesPersisted,
                        runtimeConfigurationMatch.monitoringEnabledMatchesPersisted,
                        runtimeConfigurationMatch.runtimeLimitMinutesMatchesPersisted,
                        hasUsageStats,
                        hasOverlay,
                        serviceRuntimeActive,
                        monitorThreadAlive,
                        currentHeartbeatElapsed,
                        nowElapsed,
                        strongRequested,
                        accessibilityEnabledInSettings,
                        accessibilityRuntimeConnected,
                        runtimeHealth.integrityFailureReason
                ),
                runtimeHealth
        );
        JSObject result = new JSObject();
        result.put("status", status.status.name());
        result.put("reason", status.reason);
        result.put("coreProtectionOperational", status.coreProtectionOperational);
        result.put("strongBlockingRequested", status.strongBlockingRequested);
        result.put("strongBlockingOperational", status.strongBlockingOperational);
        result.put("strongBlockingDegradedReason", status.strongBlockingDegradedReason);
        result.put("monitoringConfigured", preferences.getBoolean("serviceConfigured", false));
        result.put("monitoringEnabled", monitoringEnabled);
        result.put("targetCount", targets.size());
        result.put("runtimeTargetsMatchPersisted",
                runtimeConfigurationMatch.targetSetMatchesPersisted);
        result.put("runtimeMonitoringEnabledMatchesPersisted",
                runtimeConfigurationMatch.monitoringEnabledMatchesPersisted);
        result.put("runtimeLimitMinutesMatchesPersisted",
                runtimeConfigurationMatch.runtimeLimitMinutesMatchesPersisted);
        result.put("serviceRuntimeActive", serviceRuntimeActive);
        result.put("monitorThreadAlive", monitorThreadAlive);
        result.put("heartbeatFresh", status.runtimeHealth.heartbeatFresh);
        result.put("currentServiceHeartbeatAt", currentHeartbeatWall);
        result.put("currentServiceHeartbeatElapsedMs", currentHeartbeatElapsed);
        result.put("coreRuntimeHealthReason", status.runtimeHealth.reason);
        result.put("coreRuntimeHealthCheckedAtElapsedMs", status.runtimeHealth.nowElapsedMs);
        result.put("accessibilityEnabledInSettings", accessibilityEnabledInSettings);
        result.put("accessibilityRuntimeConnected", accessibilityRuntimeConnected);
        result.put("protectionRuntimeAvailable", supportedRuntime);
        result.put("reminderEnabled", ReminderService.enabled(preferences));
        result.put("reminderChosen", preferences.getBoolean(ReminderService.CHOICE, false)
                && !(preferences.getBoolean("serviceConfigured", false) && monitoringEnabled));
        result.put("permissions", permissionState); // Reminder mode never changes blocking capability.
        return result;
    }

    /** 停止前台服务。 */
    public void stopService() {
        context.stopService(new Intent(context, FlowForegroundService.class));
    }

    /**
     * 会话身份和状态以持久化结果为准，连续使用时间可读取同状态的实时计数。
     */
    public JSObject blockState(SharedPreferences prefs) {
        synchronized (RestSessionClock.LOCK) {
            synchronized (RestBeginRequestTokenStore.LOCK) {
                return readBlockState(prefs);
            }
        }
    }

    // This is a UI receipt, never a cancellation, completion or access grant.
    static void acknowledgeRestInterruption(SharedPreferences prefs, long sessionId) {
        synchronized (RestSessionClock.LOCK) {
            if (sessionId <= 0L || sessionId != prefs.getLong(
                    FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L)
                    || sessionId == prefs.getLong(FlowServiceStateStore.PREF_INTERRUPTION_NOTICE_SEEN, 0L)) return;
            prefs.edit().putLong(FlowServiceStateStore.PREF_INTERRUPTION_NOTICE_SEEN, sessionId).apply();
        }
    }

    private JSObject readBlockState(SharedPreferences prefs) {
        JSObject result = new JSObject();
        String state = prefs.getString(
                "blockState", FlowForegroundService.getState().name()
        );
        long restSessionId = prefs.getLong(
                FlowForegroundService.PREF_REST_SESSION_ID, 0L
        );
        long restStartedAt = prefs.getLong(
                FlowForegroundService.PREF_REST_STARTED_AT, 0L
        );
        long restStartedElapsedAt = prefs.getLong(
                FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT, 0L
        );
        int restStartedBootCount = prefs.getInt(
                FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT, -1
        );
        long restRequiredMs = prefs.getLong(
                FlowForegroundService.PREF_REST_REQUIRED_MS, 0L
        );
        long nowWallMs = System.currentTimeMillis();
        long nowElapsedMs = SystemClock.elapsedRealtime();
        long graceUntil = prefs.getLong("graceUntil", FlowForegroundService.getGraceUntil());
        if (graceUntil > 0L) {
            AccessWindowClock access = AccessWindowClock.read(prefs, graceUntil, nowWallMs,
                    nowElapsedMs, RestSessionClock.currentBootCount(context));
            graceUntil = access == null ? 0L : access.wallEnd(graceUntil, nowWallMs, nowElapsedMs);
            result.put("graceRestSessionId", access == null ? 0L : access.restId);
        }
        if (BlockStateMachine.State.GRACE.name().equals(state) && graceUntil <= nowWallMs
                && !prefs.getBoolean("monitoringEnabled", true)) {
            state = BlockStateMachine.State.IDLE.name();
            graceUntil = 0L;
        }
        boolean restClockValid = !BlockStateMachine.State.RESTING.name().equals(state)
                || RestSessionClock.isValid(
                        restSessionId,
                        prefs.getLong(
                                FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID,
                                0L
                        ),
                        restStartedAt,
                        restStartedElapsedAt,
                        restStartedBootCount,
                        nowWallMs,
                        nowElapsedMs,
                        RestSessionClock.currentBootCount(context)
                );
        long remainingMs = BlockStateMachine.State.RESTING.name().equals(state)
                        && restClockValid
                ? RestSessionClock.remainingMs(
                        restStartedElapsedAt, restRequiredMs, nowElapsedMs
                )
                : 0L;
        long remainingSeconds = remainingMs / 1000L
                + (remainingMs % 1000L == 0L ? 0L : 1L);
        result.put("state", state);
        result.put("sessionSeconds", FlowForegroundService.displaySessionSeconds(state,
                prefs.getLong("sessionMs", FlowForegroundService.getSessionSeconds() * 1000L)));
        result.put("graceUntil", graceUntil);
        result.put("blockedPackage", prefs.getString(
                "blockedPackage", FlowForegroundService.getBlockedPackage()
        ));
        result.put("restStartedAt", restStartedAt);
        result.put("restRequiredSeconds", restRequiredMs / 1000L);
        result.put("restSessionId", restSessionId);
        result.put("restCancellationPending",
                FlowServiceStateStore.isAutomaticRestCancellationPending(prefs, restSessionId));
        result.put("completedRestSessionId", prefs.getLong(
                FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 0L));
        long interruptedId = prefs.getLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L);
        result.put("interruptedRestSessionId", interruptedId);
        result.put("interruptionNoticeSeen", interruptedId > 0L
                && interruptedId == prefs.getLong(FlowServiceStateStore.PREF_INTERRUPTION_NOTICE_SEEN, 0L));
        result.put("interruptedRestAt", prefs.getLong(
                FlowForegroundService.PREF_INTERRUPTED_REST_AT, 0L));
        result.put("restClockValid", restClockValid);
        result.put("restRemainingMs", remainingMs);
        result.put("restRemainingSeconds", remainingSeconds);
        result.put("restBeginRequestToken", prefs.getString(
                FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
        ));
        result.put("restBeginRequestStatusToken", prefs.getString(
                RestBeginRequestTokenStore.PREF_STATUS_TOKEN, ""
        ));
        result.put("restBeginRequestStatus", prefs.getString(
                RestBeginRequestTokenStore.PREF_STATUS, ""
        ));
        result.put("restBeginRequestErrorCode", prefs.getString(
                RestBeginRequestTokenStore.PREF_ERROR_CODE, ""
        ));
        return result;
    }

    /** 疲劳等级兼容返回。 */
    public JSObject fatigueLevel() {
        JSObject result = new JSObject();
        result.put("level", FlowForegroundService.getCurrentLevel());
        result.put("minutes", FlowForegroundService.getTotalMinutes());
        return result;
    }

    /** 当前前台包名。 */
    public JSObject currentApp() {
        JSObject result = new JSObject();
        String pkg = FlowForegroundService.getForegroundPackage();
        result.put("packageName", pkg);
        if (FlowForegroundService.isRuntimeTarget(pkg)) {
            String label = NativeFlowAppCatalog.displayLabel(context.getPackageManager(), pkg);
            if (!label.isEmpty()) result.put("label", label);
        }
        return result;
    }
}
