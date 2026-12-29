package com.flowbreak.app;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import androidx.activity.result.ActivityResult;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(
        name = "NativeFlow",
        permissions = @Permission(
                alias = "notifications",
                strings = Manifest.permission.POST_NOTIFICATIONS
        )
)
public class NativeFlowPlugin extends Plugin {
    private static final String PREFS = "FlowBreakPrefs";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private NativeFlowPermissionManager permissions;
    private NativeFlowServiceController serviceController;
    private NativeFlowAppCatalog appCatalog;
    private NativeFlowStatisticsService statisticsService;
    private NativeFlowDataManager dataManager;
    private NativeFlowRestCoordinator restCoordinator;
    private boolean launchChecked;
    // Lifecycle callbacks run on the main thread. Permission queries and
    // service recovery share Capacitor's serialized plugin thread.
    private volatile int visit;

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Keep service commands behind a small seam so persistence failures can be
     * exercised without starting a real Android service. Production behavior
     * remains the same; tests can inject a command failure after preferences
     * have been written.
     */
    protected void dispatchServiceAction(String action) {
        serviceController.sendAction(action);
    }

    /** Build the same persisted settings snapshot exposed by loadSettings. */
    private JSObject persistedSettingsSnapshot(SharedPreferences preferences) {
        com.getcapacitor.JSArray apps = new com.getcapacitor.JSArray();
        for (String value : PreferenceUtils.getMigratedTargetApps(preferences)) apps.put(value);
        JSObject result = new JSObject();
        result.put("limitMinutes", preferences.getInt("limitMinutes", 25));
        result.put("restDuration", preferences.getInt("restDuration", 180));
        result.put("allowNaturalRest", BreakPlan.standard(preferences));
        result.put("restFinishCue", preferences.getBoolean(BreakPlan.CUE, false));
        result.put("allowEmergencyUnlock", preferences.getBoolean("allowEmergencyUnlock", true));
        result.put(
                "strongBlockingEnabled",
                PreferenceUtils.isStrongBlockingEnabled(
                        preferences, "domestic".equals(BuildConfig.CHANNEL)
                )
        );
        result.put("monitoringEnabled", preferences.getBoolean("monitoringEnabled", true));
        result.put("targetApps", apps);
        result.put("channel", BuildConfig.CHANNEL);
        result.put("nativeSetup", preferences.getBoolean("nativeSetup", false));
        result.put("reminderEnabled", ReminderService.enabled(preferences));
        return result;
    }

    /**
     * Preferences and service commands are not one atomic transaction. If the
     * command fails after apply(), report the persisted state instead of
     * promising that the old settings are still active.
     */
    private void rejectAfterPersist(
            PluginCall call,
            String message,
            String action,
            Exception error,
            SharedPreferences preferences
    ) {
        JSObject data = new JSObject();
        data.put("persisted", true);
        data.put("serviceReloaded", false);
        data.put("serviceAction", action);
        data.put("settings", persistedSettingsSnapshot(preferences));
        call.reject(message, "SERVICE_ACTION_FAILED_AFTER_PERSIST", error, data);
    }

    private void enqueueRestCancellationFallback(long expectedSessionId, String beginRequestToken) {
        try {
            serviceController.sendAction(
                    FlowForegroundService.ACTION_CANCEL_REST,
                    expectedSessionId,
                    beginRequestToken
            );
        } catch (RuntimeException error) {
            Log.w("NativeFlowPlugin", "Could not enqueue token-bound REST cancellation", error);
        }
    }

    private static void dispatchRestResult(Runnable completion) {
        // A service worker can finish after Activity detachment. The bridge
        // result still belongs on the main thread, but must not depend on an
        // Activity that may no longer exist.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            completion.run();
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(completion);
        }
    }

    static boolean mayReturnHome(int requestedVisit, int currentVisit, boolean focused, long expected,
            long completed, String state, boolean justCommitted) {
        return justCommitted && requestedVisit == currentVisit && focused && expected > 0L
                && expected == completed && "IDLE".equals(state);
    }

    FlowForegroundService.RestCompletionCallback restCompletionCallback(PluginCall call) {
        int requestedVisit = visit;
        long requested = call.getData().optLong("restSessionId", 0L);
        boolean desktop = call.getData().optBoolean("returnToDesktop", false);
        return new FlowForegroundService.RestCompletionCallback() {
            @Override public void onSuccess(NativeFlowRestCoordinator.Result result) {
                dispatchRestResult(() -> {
                    call.resolve(result.response);
                    if (!desktop || !result.needServiceRefresh || requestedVisit != visit) return;
                    // Never take focus from another app when the history query finishes late.
                    try {
                        android.app.Activity host = getActivity();
                        if (host == null || host.isFinishing() || host.isDestroyed()) return;
                        SharedPreferences current = prefs();
                        if (!mayReturnHome(requestedVisit, visit, host.hasWindowFocus(), requested,
                                current.getLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 0L),
                                current.getString("blockState", ""), result.needServiceRefresh)
                                || MainActivity.pendingRestore(current)) return;
                        host.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        host.finish();
                    } catch (RuntimeException unavailable) {
                        // The completion view remains usable if there is no available launcher.
                        Log.w("NativeFlowPlugin", "Could not return to launcher", unavailable);
                    }
                });
            }

            @Override public void onDeferred() {
                dispatchRestResult(() -> call.reject(RestCompletionIntegrityGate.RETRYABLE_MESSAGE));
            }

            @Override public void onRejected(String message, Exception error) {
                dispatchRestResult(() -> {
                    if (error == null) call.reject(message);
                    else call.reject(message, error);
                });
            }
        };
    }

    /**
     * Reject any transition that would activate protection without the hard
     * core prerequisites. The persisted configuration remains untouched.
     */
    private boolean rejectMonitoringActivation(PluginCall call, boolean requested, int targetCount) {
        if (!requested) return false;
        if (usesReminders(call)) return true;
        ProtectionPrerequisiteGate.Result prerequisites = permissions.evaluateCorePrerequisites(
                true,
                targetCount
        );
        if (!prerequisites.isAllowed()) {
            call.reject(
                    "PROTECTION_PREREQUISITE_"
                            + prerequisites.code()
                            + ": "
                            + prerequisites.message()
            );
            return true;
        }
        return false;
    }

    @Override
    public void load() {
        super.load();
        Context appContext = getContext().getApplicationContext();
        permissions = new NativeFlowPermissionManager(appContext);
        serviceController = new NativeFlowServiceController(appContext);
        appCatalog = new NativeFlowAppCatalog(appContext, permissions);
        statisticsService = new NativeFlowStatisticsService(appContext);
        dataManager = new NativeFlowDataManager(appContext);
        restCoordinator = new NativeFlowRestCoordinator(appContext);
    }

    @Override
    protected void handleOnResume() {
        int resumed = ++visit;
        execute(() -> {
            if (resumed != visit) return;
            restoreConfiguredRuntimeOnLaunch(resumed);
            if (resumed != visit || !hasListeners("permissionsChanged")) return;
            try {
                JSObject current = permissions.permissionState();
                if (resumed == visit) notifyListeners("permissionsChanged", current, false);
            } catch (RuntimeException error) {
                // The mounted page also performs its own bounded read.
                Log.w("NativeFlowPlugin", "Permission refresh unavailable", error);
            }
        });
    }

    @PluginMethod public void reportReady(PluginCall call) {
        dispatchRestResult(() -> {
            android.app.Activity activity = getActivity();
            if (activity instanceof FlowActivity && !activity.isDestroyed() && !activity.isFinishing()) {
                ((FlowActivity) activity).firstRouteCommitted();
            }
            call.resolve();
        });
    }

    @Override
    protected void handleOnPause() {
        visit++;
    }

    /**
     * One foreground launch attempt, without rewriting the user's intent from
     * localStorage. A paused monitor may only be resumed to verify its own REST.
     */
    void restoreConfiguredRuntimeOnLaunch() {
        restoreConfiguredRuntimeOnLaunch(visit);
    }

    private void restoreConfiguredRuntimeOnLaunch(int resumed) {
        if (launchChecked) return;
        try {
            SharedPreferences current = prefs();
            if (ReminderService.enabled(current) || current.contains(BackupRestore.PREPARED) || BackupRestore.BUSY.get()) {
                // A subsequent foreground visit may complete the recovery.
                return;
            }
            if (FlowForegroundService.isProtectionServiceRuntimeActive()
                    || !permissions.isProtectionRuntimeAvailable()
                    || !permissions.isBackgroundStabilitySatisfied()) return;
            boolean enabled = current.getBoolean("monitoringEnabled", true);
            boolean configured = current.getBoolean("serviceConfigured", false);
            boolean hasRest = BlockStateMachine.State.RESTING.name().equals(
                    current.getString("blockState", ""))
                    && current.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L) > 0L;
            if (enabled) {
                if (!configured || !permissions.evaluateCorePrerequisites(
                        true, PreferenceUtils.getMigratedTargetApps(current).size()).isAllowed()) return;
            } else if (!hasRest || !permissions.hasUsageStats()) {
                return;
            }
            if (visit != resumed || enabled != current.getBoolean("monitoringEnabled", true)
                    || BackupRestore.BUSY.get() || current.contains(BackupRestore.PREPARED)) return;
            dispatchServiceAction(FlowForegroundService.ACTION_RELOAD);
            launchChecked = true;
        } catch (RuntimeException error) {
            // No immediate retry loop. Recheck after a later user visit or permission change.
            Log.w("NativeFlowPlugin", "Could not restore monitor at launch", error);
        }
    }

    @Override
    protected void handleOnDestroy() {
        visit++;
        preview = null;
        // Let a committed import finish even when the picker rotates or the Activity exits.
        executor.shutdown();
    }

    // ==================== Permissions ====================

    @PluginMethod public void checkPermissions(PluginCall call) {
        call.resolve(permissions.permissionState());
    }

    @PluginMethod public void openNativeHome(PluginCall call) {
        dispatchRestResult(() -> {
            android.app.Activity host = getActivity();
            if (host == null || host.isFinishing() || host.isDestroyed()) {
                call.reject("请回到 FlowBreak 后重试。");
                return;
            }
            try {
                host.startActivity(MainActivity.home(host));
                call.resolve();
            } catch (RuntimeException unavailable) {
                call.reject("暂时无法打开首页。", unavailable);
            }
        });
    }

    @PluginMethod public void openLocalBreak(PluginCall call) {
        dispatchRestResult(() -> {
            android.app.Activity host = getActivity();
            if (host == null || host.isFinishing() || host.isDestroyed()) {
                call.reject("请回到 FlowBreak 后重试。");
                return;
            }
            try {
                host.startActivity(new Intent(host, LocalBreakActivity.class));
                call.resolve();
            } catch (RuntimeException error) {
                call.reject("暂时无法打开自由休息，请稍后重试。", error);
            }
        });
    }

    @PluginMethod public void requestUsageStatsPermission(PluginCall call) {
        openSettings(call, permissions.usageStatsSettingsIntent(),
                "无法打开使用情况访问设置，请到系统设置中手动为 FlowBreak 开启使用情况访问权限");
    }

    @PluginMethod public void requestOverlayPermission(PluginCall call) {
        openSettings(call, permissions.overlaySettingsIntent(),
                "无法打开悬浮窗设置，请到系统设置中手动为 FlowBreak 开启悬浮窗权限");
    }

    @PluginMethod public void requestIgnoreBatteryOptimizations(PluginCall call) {
        openSettings(call, permissions.batteryOptimizationSettingsIntent(),
                "无法打开电池设置，请到系统设置中手动调整 FlowBreak 的后台电池限制");
    }

    @PluginMethod public void requestNotificationPermission(PluginCall call) {
        if (rejectUnsupportedPermissionRequest(call)) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissionForAlias("notifications", call, "checkPermissions");
        } else {
            call.resolve();
        }
    }

    @PluginMethod public void requestAccessibilityPermission(PluginCall call) {
        openSettings(call, permissions.accessibilitySettingsIntent(),
                "无法打开无障碍设置，请到系统设置中手动配置 FlowBreak 无障碍增强");
    }

    @PluginMethod public void openAutoStartSettings(PluginCall call) {
        openSettings(call, permissions.autoStartCandidateIntents(),
                "无法打开后台设置页，请到系统设置手动允许 FlowBreak 后台运行");
    }

    // ==================== Service Control ====================

    @PluginMethod public void startService(PluginCall call) {
        if (restoring(call) || usesReminders(call)) return;
        if (!permissions.isProtectionRuntimeAvailable()) {
            call.reject("PROTECTION_PREREQUISITE_UNSUPPORTED_DEVICE: 当前设备暂不支持自动拦截，可在首页设置自动提醒。");
            return;
        }
        try {
            boolean monitoringEnabled = call.getBoolean("monitoringEnabled", true);
            Set<String> requestedTargets = null;
            com.getcapacitor.JSArray apps = call.getArray("apps");
            if (apps != null) {
                requestedTargets = appCatalog.filterTargetApps(
                        NativeFlowAppCatalog.toStringSet(apps)
                );
                if (requestedTargets.isEmpty()) {
                    call.reject("PROTECTION_PREREQUISITE_NO_TARGETS: 至少需要一个有效的受限应用");
                    return;
                }
            }
            int targetCount = requestedTargets == null
                    ? PreferenceUtils.getMigratedTargetApps(prefs()).size()
                    : requestedTargets.size();
            if (rejectMonitoringActivation(call, monitoringEnabled, targetCount)) return;
            SharedPreferences current = prefs();
            SharedPreferences.Editor editor = current.edit()
                    .putBoolean(BreakPlan.NATURAL, BreakPlan.standard(current))
                    .putBoolean("serviceConfigured", true)
                    .putBoolean("monitoringEnabled", monitoringEnabled);
            if (monitoringEnabled) editor.remove(ReminderService.CHOICE);
            if (call.getData().has("limitMinutes")) {
                editor.putInt("limitMinutes", Math.max(1, call.getInt("limitMinutes", 25)));
            }
            if (requestedTargets != null) {
                editor.putStringSet(PreferenceUtils.PREF_TARGET_APPS, requestedTargets);
            }
            editor.apply();
            dispatchServiceAction(FlowForegroundService.ACTION_START);
            call.resolve();
        } catch (Exception error) {
            call.reject("保护服务启动失败，请在首页确认当前状态。", error);
        }
    }

    @PluginMethod public void stopService(PluginCall call) {
        try {
            prefs().edit().putBoolean("monitoringEnabled", false).apply();
            dispatchServiceAction(FlowForegroundService.ACTION_STOP);
            call.resolve();
        } catch (Exception error) {
            call.reject("保护服务停止失败", error);
        }
    }

    private boolean usesReminders(PluginCall call) {
        if (!ReminderService.enabled(prefs()) && !ReminderService.running()) return false;
        call.reject("请先在首页暂停自动提醒，再使用拦截保护或引导休息。");
        return true;
    }

    @PluginMethod public void beginRest(PluginCall call) {
        if (restoring(call) || usesReminders(call)) return;
        if (!permissions.isProtectionRuntimeAvailable()) {
            call.reject("UNSUPPORTED_DEVICE: 当前设备可在首页设置自动提醒或使用自由休息。");
            return;
        }
        String beginRequestToken = null;
        try {
            String persistedState = prefs().getString(
                    "blockState",
                    BlockStateMachine.State.IDLE.name()
            );
            if (!FlowForegroundService.isRestEntryAllowedForState(persistedState)) {
                call.reject("PROTECTION_RUNTIME_UNHEALTHY");
                return;
            }
            beginRequestToken = UUID.randomUUID().toString();
            boolean persisted = RestBeginRequestTokenStore.persistLatestRequest(
                    prefs(),
                    beginRequestToken
            );
            if (!persisted) {
                call.reject("休息模式请求未能安全保存，请重试。");
                return;
            }
            serviceController.sendAction(
                    FlowForegroundService.ACTION_BEGIN_REST,
                    null,
                    beginRequestToken
            );
            JSObject result = new JSObject();
            result.put("beginRequestToken", beginRequestToken);
            call.resolve(result);
        } catch (Exception error) {
            if (beginRequestToken != null) {
                try {
                    RestBeginRequestTokenStore.recordRejectedIfCurrent(
                            prefs(), beginRequestToken, "SERVICE_COMMAND_FAILED"
                    );
                } catch (Exception statusError) {
                    Log.w("NativeFlowPlugin", "Could not persist REST begin rejection", statusError);
                }
            }
            call.reject("休息模式启动失败", error);
        }
    }

    @PluginMethod public void cancelRest(PluginCall call) {
        try {
            String beginRequestToken = call.getString("beginRequestToken", "");
            if (beginRequestToken == null || beginRequestToken.isEmpty()) {
                call.reject("休息请求已失效，请返回后重试。");
                return;
            }
            long expectedRestSessionId = prefs().getLong(
                    FlowForegroundService.PREF_REST_SESSION_ID,
                    0L
            );
            boolean queued = FlowForegroundService.requestRestCancellation(
                    expectedRestSessionId,
                    beginRequestToken,
                    new FlowForegroundService.RestCancellationCallback() {
                        private void finishOnUiThread(Runnable completion) {
                            dispatchRestResult(completion);
                        }

                        @Override public void onCancelled() {
                            finishOnUiThread(call::resolve);
                        }

                        @Override public void onRejected(String message) {
                            finishOnUiThread(() -> call.reject(message));
                        }

                        @Override public void onDeferred() {
                            // The asynchronous API stays unconfirmed, but leave a token-bound
                            // service command queued so the session can still be reconciled.
                            enqueueRestCancellationFallback(
                                    expectedRestSessionId,
                                    beginRequestToken
                            );
                            finishOnUiThread(() -> call.reject(
                                    "尚未确认退出休息模式；后台可能仍在处理，请刷新状态后再操作。"
                            ));
                        }
                    }
            );
            if (!queued) {
                enqueueRestCancellationFallback(expectedRestSessionId, beginRequestToken);
                call.reject("尚未确认退出休息模式；请刷新状态后再操作。");
            }
        } catch (Exception error) {
            call.reject("休息模式退出失败", error);
        }
    }

    @PluginMethod public void acknowledgeRestInterruption(PluginCall call) {
        Object raw = call.getData().opt("sessionId");
        if (!(raw instanceof Number)) {
            call.reject("无效的休息记录。");
            return;
        }
        long sessionId = ((Number) raw).longValue();
        if (sessionId <= 0L || sessionId > 9007199254740991L || ((Number) raw).doubleValue() != sessionId) {
            call.reject("无效的休息记录。");
            return;
        }
        execute(call, "未能保存休息提示状态。", () -> {
            NativeFlowServiceController.acknowledgeRestInterruption(prefs(), sessionId);
            return new JSObject();
        });
    }

    @PluginMethod public void getBlockState(PluginCall call) {
        call.resolve(serviceController.blockState(prefs()));
    }

    @PluginMethod public void getCurrentFatigueLevel(PluginCall call) {
        call.resolve(serviceController.fatigueLevel());
    }

    @PluginMethod public void getCurrentApp(PluginCall call) {
        execute(call, "读取当前应用失败", serviceController::currentApp);
    }

    @PluginMethod public void getProtectionStatus(PluginCall call) {
        try {
            call.resolve(NativeFlowServiceController.protectionStatus(prefs(), permissions));
        } catch (Exception error) {
            call.reject("读取保护状态失败", error);
        }
    }

    // ==================== Rest Coordination ====================

    @PluginMethod public void completeRestAndUnlock(PluginCall call) {
        String requestedActivity = call.getString("activity", "breathe");
        long expectedSessionId = call.getData().optLong("restSessionId", 0L);
        if (expectedSessionId <= 0L) {
            call.reject(RestCompletionIntegrityGate.RETRYABLE_MESSAGE);
            return;
        }
        boolean queued = FlowForegroundService.requestRestCompletion(
                expectedSessionId,
                requestedActivity,
                restCoordinator,
                restCompletionCallback(call)
        );
        if (!queued) call.reject(RestCompletionIntegrityGate.RETRYABLE_MESSAGE);
    }

    // ==================== App Catalog ====================

    @PluginMethod public void getLaunchableApps(PluginCall call) {
        boolean includeIcons = call.getBoolean("includeIcons", true);
        execute(call, "读取应用列表失败", () -> appCatalog.launchableApps(includeIcons));
    }

    @PluginMethod public void getAppIcons(PluginCall call) {
        Set<String> names = NativeFlowAppCatalog.toStringSet(call.getArray("packageNames"));
        execute(call, "读取应用图标失败", () -> appCatalog.icons(names));
    }

    @PluginMethod public void saveTargetApps(PluginCall call) {
        if (restoring(call)) return;
        Set<String> filtered = appCatalog.filterTargetApps(
                NativeFlowAppCatalog.toStringSet(call.getArray("packageNames"))
        );
        if (filtered.isEmpty()) {
            call.reject("至少选择一个可阻断应用");
            return;
        }
        if (filtered.size() > 30) {
            call.reject("最多选择 30 个应用");
            return;
        }
        SharedPreferences current = prefs();
        boolean shouldReload = ProtectionSettingsSaveGate.mayReload(
                current.getBoolean("serviceConfigured", false),
                current.getBoolean("monitoringEnabled", true),
                permissions.isProtectionRuntimeAvailable(),
                permissions.isBackgroundStabilitySatisfied()
        );
        current.edit()
                .putBoolean(BreakPlan.NATURAL, BreakPlan.standard(current))
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, filtered)
                .apply();
        try {
            if (shouldReload) dispatchServiceAction(FlowForegroundService.ACTION_RELOAD);
            call.resolve();
        } catch (Exception error) {
            rejectAfterPersist(
                    call,
                    "受限应用已保存，但保护服务重载失败，请稍后重试。",
                    FlowForegroundService.ACTION_RELOAD,
                    error,
                    current
            );
        }
    }

    // ==================== Settings ====================

    @PluginMethod public void saveSettings(PluginCall call) {
        if (restoring(call)) return;
        JSObject data = call.getData();
        SharedPreferences current = prefs();
        boolean monitoringEnabled = data.has("monitoringEnabled")
                ? call.getBoolean("monitoringEnabled", true)
                : current.getBoolean("monitoringEnabled", true);
        boolean wasConfigured = current.getBoolean("serviceConfigured", false);
        com.getcapacitor.JSArray apps = call.getArray("targetApps");
        Set<String> filteredTargets = null;
        if (apps != null) {
            filteredTargets = appCatalog.filterTargetApps(
                    NativeFlowAppCatalog.toStringSet(apps)
            );
        }
        int targetCount = filteredTargets == null
                ? PreferenceUtils.getMigratedTargetApps(current).size()
                : filteredTargets.size();
        // Ordinary edits are not activation requests. Explicit activation must
        // pass the same fail-closed device, permission, and stability gate used
        // by the monitoring control.
        if (ProtectionSettingsSaveGate.requiresActivationCheck(
                data.has("monitoringEnabled"), monitoringEnabled)
                && rejectMonitoringActivation(call, monitoringEnabled, targetCount)) return;
        SharedPreferences.Editor editor = current.edit();
        if (ProtectionSettingsSaveGate.shouldMarkConfigured(
                data.has("monitoringEnabled"), monitoringEnabled)) {
            editor.putBoolean("serviceConfigured", true);
        }
        if (data.has("limitMinutes")) editor.putInt(
                "limitMinutes", Math.max(1, call.getInt("limitMinutes", 25))
        );
        if (data.has("restDuration")) editor.putInt(
                "restDuration", Math.max(30, call.getInt("restDuration", 180))
        );
        editor.putBoolean(BreakPlan.NATURAL, data.has(BreakPlan.NATURAL)
                ? call.getBoolean(BreakPlan.NATURAL, false) : BreakPlan.standard(current));
        if (data.has(BreakPlan.CUE)) editor.putBoolean(BreakPlan.CUE, call.getBoolean(BreakPlan.CUE, false));
        if (data.has("allowEmergencyUnlock")) editor.putBoolean(
                "allowEmergencyUnlock", call.getBoolean("allowEmergencyUnlock", true)
        );
        if (data.has("strongBlockingEnabled") && "domestic".equals(BuildConfig.CHANNEL)) {
            editor.putBoolean(
                    PreferenceUtils.PREF_STRONG_BLOCKING_ENABLED,
                    call.getBoolean(PreferenceUtils.PREF_STRONG_BLOCKING_ENABLED, false)
            );
        }
        if (data.has("monitoringEnabled")) editor.putBoolean(
                "monitoringEnabled", call.getBoolean("monitoringEnabled", true)
        );
        if (filteredTargets != null && !filteredTargets.isEmpty()) {
            editor.putStringSet(PreferenceUtils.PREF_TARGET_APPS, filteredTargets);
        }
        editor.apply();
        try {
            // Do not send a reload/start command from a settings-only save
            // when this device cannot run a supported protection service.
            if (data.has("monitoringEnabled") && !monitoringEnabled) {
                dispatchServiceAction(FlowForegroundService.ACTION_STOP);
            } else if (ProtectionSettingsSaveGate.mayReload(
                    wasConfigured,
                    monitoringEnabled,
                    permissions.isProtectionRuntimeAvailable(),
                    permissions.isBackgroundStabilitySatisfied())) {
                dispatchServiceAction(FlowForegroundService.ACTION_RELOAD);
            }
            call.resolve();
        } catch (Exception error) {
            String action = data.has("monitoringEnabled") && !monitoringEnabled
                    ? FlowForegroundService.ACTION_STOP
                    : FlowForegroundService.ACTION_RELOAD;
            String message = FlowForegroundService.ACTION_STOP.equals(action)
                    ? "设置已保存，但保护服务停止失败，请稍后重试。"
                    : "设置已保存，但保护服务重载失败，请稍后重试。";
            rejectAfterPersist(call, message, action, error, current);
        }
    }

    @PluginMethod public void loadSettings(PluginCall call) {
        SharedPreferences preferences = prefs();
        if (!preferences.contains(BackupRestore.PREPARED) && !preferences.contains(BackupRestore.PROFILE)) {
            call.resolve(settingsForLaunch(preferences));
            return;
        }
        execute(call, "上次恢复的设置未同步，请检查存储空间后重新打开。", () -> {
            BackupRestore.recover(FlowDatabase.get(getContext()), preferences);
            JSObject result = settingsForLaunch(preferences);
            String receipt = preferences.getString(BackupRestore.PROFILE, "");
            if (!receipt.isEmpty()) result.put("restored", new JSObject(receipt));
            return result;
        });
    }

    private JSObject settingsForLaunch(SharedPreferences preferences) {
        return persistedSettingsSnapshot(preferences)
                .put("migrated", preferences.getInt("migrationVersion", 0) >= 1);
    }

    // ==================== Statistics ====================

    @PluginMethod public void getUsageStats(PluginCall call) {
        execute(call, "读取使用时长失败", statisticsService::usageStats);
    }

    @PluginMethod public void getAppUsageList(PluginCall call) {
        execute(call, "读取应用使用时长失败", statisticsService::appUsageList);
    }

    @PluginMethod public void getDashboardSummary(PluginCall call) {
        execute(call, "读取仪表盘数据失败", statisticsService::dashboardSummary);
    }

    @PluginMethod public void getStatisticsHistory(PluginCall call) {
        int days = call.getInt("days", 7);
        execute(call, "读取历史统计失败", () -> statisticsService.statisticsHistory(days));
    }

    @PluginMethod public void getValidationSummary(PluginCall call) {
        int days = call.getInt("days", 7);
        execute(call, "读取效果验证数据失败", () -> statisticsService.validationSummary(days));
    }

    @PluginMethod public void saveDailyReflection(PluginCall call) {
        if (restoring(call)) return;
        String value = call.getString("value", "");
        if (NativeFlowStatisticsService.reflectionValue(value) == 0) {
            call.reject("无效的反馈值");
            return;
        }
        execute(
                call,
                "保存今日反馈失败",
                () -> statisticsService.saveDailyReflection(value)
        );
    }

    // ==================== Data / Diagnostics ====================

    @PluginMethod public void getDiagnostics(PluginCall call) {
        execute(call, "读取运行诊断失败", () -> {
            JSObject result = dataManager.diagnostics(prefs());
            result.put("permissions", permissions.permissionState());
            return result;
        });
    }

    @PluginMethod public void exportDiagnostics(PluginCall call) {
        execute(call, "导出诊断失败", () -> {
            JSObject result = new JSObject();
            result.put("json", dataManager.diagnosticsJson(permissions, prefs()));
            return result;
        });
    }

    @PluginMethod public void shareDiagnostics(PluginCall call) {
        executeShare(call, "导出诊断失败", "无法打开系统分享面板", "导出 FlowBreak 脱敏诊断",
                () -> {
                    String content = dataManager.diagnosticsJson(permissions, prefs());
                    String fileName = "flowbreak-diagnostics-"
                            + NativeFlowStatisticsService.day(System.currentTimeMillis()) + ".json";
                    Uri uri = dataManager.writeExportFile(fileName, content);
                    return dataManager.buildShareIntent(uri, "导出 FlowBreak 脱敏诊断");
                });
    }

    @PluginMethod public void migrateLegacyData(PluginCall call) {
        if (restoring(call)) return;
        JSObject payload = call.getObject("payload", new JSObject());
        execute(call, "迁移失败，可稍后重试", () -> dataManager.migrateLegacyData(payload, prefs()));
    }

    @PluginMethod public void exportLocalData(PluginCall call) {
        JSObject uiData = call.getObject("uiData", new JSObject());
        execute(call, "导出数据失败", () -> {
            JSObject result = new JSObject();
            result.put("json", dataManager.exportJson(uiData, prefs()));
            return result;
        });
    }

    @PluginMethod public void shareLocalData(PluginCall call) {
        JSObject uiData = call.getObject("uiData", new JSObject());
        executeShare(call, "导出数据失败", "无法打开系统分享面板", "导出 FlowBreak 数据",
                () -> {
                    String content = dataManager.exportJson(uiData, prefs());
                    String fileName = "flowbreak-export-"
                            + NativeFlowStatisticsService.day(System.currentTimeMillis()) + ".json";
                    Uri uri = dataManager.writeExportFile(fileName, content);
                    return dataManager.buildShareIntent(uri, "导出 FlowBreak 数据");
                });
    }

    // A selection grants temporary access to this document only. Never keep a
    // URI, a picker grant or an imported file in localStorage.
    private final java.util.concurrent.atomic.AtomicBoolean picking = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile BackupRestore preview;

    @PluginMethod public void createBackup(PluginCall call) {
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .putExtra(Intent.EXTRA_TITLE, "FlowBreak-" + FlowRepository.today() + ".json");
        pickDocument(call, save, "onBackupDestination");
    }

    @PluginMethod public void chooseBackup(PluginCall call) {
        preview = null;
        pickDocument(call, new Intent(Intent.ACTION_OPEN_DOCUMENT), "onBackupSource");
    }

    private void pickDocument(PluginCall call, Intent intent, String callback) {
        if (!picking.compareAndSet(false, true)) {
            call.reject("请先完成上一次文件选择。");
            return;
        }
        intent.addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        dispatchRestResult(() -> {
            try {
                startActivityForResult(call, intent, callback);
            } catch (RuntimeException error) {
                picking.set(false);
                call.reject("无法打开系统文件选择器，请确认文件管理器可用。");
            }
        });
    }

    @ActivityCallback
    private void onBackupDestination(PluginCall call, ActivityResult result) {
        documentResult(call, result, true);
    }

    @ActivityCallback
    private void onBackupSource(PluginCall call, ActivityResult result) {
        documentResult(call, result, false);
    }

    private void documentResult(PluginCall call, ActivityResult result, boolean save) {
        picking.set(false);
        if (call == null) return;
        if (result.getResultCode() == android.app.Activity.RESULT_CANCELED) {
            call.resolve(new JSObject().put("cancelled", true));
            return;
        }
        Uri uri = result.getData() == null ? null : result.getData().getData();
        if (result.getResultCode() != android.app.Activity.RESULT_OK
                || uri == null || !"content".equals(uri.getScheme())) {
            call.reject("未取得所选文件，请在系统文件选择器中重试。");
            return;
        }
        execute(call, save ? "备份未完成，请检查空间并重新保存，勿使用本次文件。" : "未能读取备份，请选择本机可用的 JSON 文件。", () -> {
            android.content.ContentResolver resolver = getContext().getContentResolver();
            if (save) {
                FlowRepository.get(getContext()).awaitWrites();
                JSObject profile = call.getObject("profile", new JSObject());
                byte[] bytes = BackupFile.encode(dataManager.portableRows(profile, prefs()));
                try (java.io.OutputStream out = resolver.openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException("Document unavailable");
                    out.write(bytes);
                    out.flush();
                }
                return new JSObject().put("bytes", bytes.length);
            }
            try (java.io.InputStream in = resolver.openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("Document unavailable");
                BackupFile file = BackupFile.read(in);
                BackupRestore snapshot = new BackupRestore(file, appCatalog.installedTargets(file.targets));
                preview = snapshot;
                return snapshot.preview();
            }
        });
    }

    @PluginMethod public void discardBackup(PluginCall call) {
        BackupRestore current = preview;
        if (current != null && current.preview().optString("token").equals(call.getString("token", ""))) {
            preview = null;
        }
        call.resolve();
    }

    @PluginMethod public void restoreBackup(PluginCall call) {
        BackupRestore snapshot = preview;
        preview = null;
        if (snapshot == null) {
            call.reject(BackupRestore.expired().getMessage());
            return;
        }
        if (!BackupRestore.BUSY.compareAndSet(false, true)) {
            call.reject("正在恢复，请等待完成。");
            return;
        }
        try {
            execute(call, "恢复未完成，请重新打开应用核对记录后重试。", () -> {
                try {
                    snapshot.confirm(call.getString("token", ""), appCatalog);
                    FlowRepository.get(getContext()).awaitWrites();
                    return snapshot.apply(FlowDatabase.get(getContext()), prefs());
                } finally {
                    BackupRestore.BUSY.set(false);
                }
            });
        } catch (RuntimeException error) {
            BackupRestore.BUSY.set(false);
            call.reject("本次恢复未开始，请重新打开应用。");
        }
    }

    @PluginMethod public void acknowledgeBackup(PluginCall call) {
        execute(call, "请重新打开应用，核对已恢复的设置。", () -> {
            BackupRestore.acknowledge(prefs(), call.getString("id", ""));
            return new JSObject();
        });
    }

    private boolean restoring(PluginCall call) {
        SharedPreferences current = prefs();
        if (!BackupRestore.BUSY.get() && !current.contains(BackupRestore.PREPARED)
                && !current.contains(BackupRestore.PROFILE)) return false;
        call.reject("正在恢复数据，请稍后重试。如持续出现，请重新打开应用。");
        return true;
    }

    @PluginMethod public void clearLocalData(PluginCall call) {
        if (BackupRestore.BUSY.get()) {
            call.reject("正在恢复，请等待完成后再清除。");
            return;
        }
        preview = null;
        executor.execute(() -> {
            SharedPreferences preferences = prefs();
            try {
                dataManager.clearLocalData(preferences, serviceController);
                dispatchRestResult(call::resolve);
            } catch (Exception error) {
                dispatchRestResult(() -> call.reject("清除本地数据失败", error));
            }
        });
    }

    @PluginMethod public void getBuildInfo(PluginCall call) {
        call.resolve(dataManager.buildInfo());
    }

    @PluginMethod public void consumePendingNavigation(PluginCall call) {
        call.resolve(dataManager.consumePendingNavigation(prefs()));
    }

    @PluginMethod public void getCrashLogs(PluginCall call) {
        execute(call, "读取崩溃日志失败", dataManager::crashLogs);
    }

    @PluginMethod public void clearCrashLogs(PluginCall call) {
        execute(call, "清除崩溃日志失败", () -> {
            dataManager.clearCrashLogs();
            return new JSObject();
        });
    }

    // ==================== Helpers ====================

    private void openSettings(PluginCall call, Intent preferred, String failureMessage) {
        if (preferred == null) {
            // Preserve no-op semantics for capabilities unavailable on this API
            // or channel (especially Accessibility in the Play build).
            call.resolve();
            return;
        }
        openSettings(call, java.util.Collections.singletonList(preferred), failureMessage);
    }

    private boolean rejectUnsupportedPermissionRequest(PluginCall call) {
        if (permissions.isProtectionRuntimeAvailable()) return false;
        call.reject("这台设备暂不支持自动拦截，可在首页设置自动提醒。");
        return true;
    }

    private void openSettings(PluginCall call, java.util.List<Intent> preferred,
            String failureMessage) {
        if (rejectUnsupportedPermissionRequest(call)) return;
        java.util.List<Intent> candidates = new java.util.ArrayList<>(preferred);
        candidates.add(permissions.appDetailFallbackIntent());
        candidates.add(permissions.generalSettingsFallbackIntent());
        new NativeFlowSettingsNavigator(getContext()::startActivity)
                .open(call, candidates, failureMessage);
    }

    private interface NativeTask {
        JSObject run() throws Exception;
    }

    private interface IntentTask {
        Intent run() throws Exception;
    }

    /** 在单线程 Executor 上执行任务，成功时在 UI 线程 resolve。 */
    private void execute(PluginCall call, String errorMessage, NativeTask task) {
        executor.execute(() -> {
            try {
                JSObject result = task.run();
                dispatchRestResult(() -> call.resolve(result));
            } catch (BackupFile.Problem issue) {
                dispatchRestResult(() -> call.reject(issue.getMessage()));
            } catch (Exception error) {
                dispatchRestResult(() -> call.reject(errorMessage, error));
            }
        });
    }

    /**
     * 在 Executor 上准备分享 Intent，然后在 UI 线程启动 chooser。
     * 准备失败用 prepareErrorMessage；chooser 启动失败用 launchErrorMessage。
     */
    private void executeShare(PluginCall call, String prepareErrorMessage,
                              String launchErrorMessage, String chooserTitle, IntentTask task) {
        executor.execute(() -> {
            try {
                Intent chooser = task.run();
                dispatchRestResult(() -> {
                    try {
                        getActivity().startActivity(chooser);
                        call.resolve();
                    } catch (Exception error) {
                        call.reject(launchErrorMessage, error);
                    }
                });
            } catch (Exception error) {
                dispatchRestResult(() -> call.reject(prepareErrorMessage, error));
            }
        });
    }
}
