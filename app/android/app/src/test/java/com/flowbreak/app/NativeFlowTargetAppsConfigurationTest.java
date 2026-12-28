package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PluginCall;
import java.util.Arrays;
import java.util.Collections;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSettings;
import org.robolectric.shadows.ShadowBuild;

/** Exercises the real plugin persistence and boot receiver, not a copied policy. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class NativeFlowTargetAppsConfigurationTest {
    private static final String TARGET = "com.example.video";
    private static final String UPDATED_TARGET = "com.example.updated-video";
    private SharedPreferences preferences;
    private TestPlugin plugin;
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        preferences = context.getSharedPreferences("FlowBreakPrefs", Context.MODE_PRIVATE);
        preferences.edit().clear().commit();
        ShadowSettings.setCanDrawOverlays(false);
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ERRORED);
        plugin = new TestPlugin(context);
        plugin.load();
    }

    @After public void tearDown() {
        plugin.handleOnDestroy();
        preferences.edit().clear().commit();
    }

    @Test public void usesTheInstalledAppLabelForKnownPackages() {
        PackageManager pm = context.getPackageManager();
        PackageInfo target = new PackageInfo();
        target.packageName = TARGET;
        target.applicationInfo = new ApplicationInfo();
        target.applicationInfo.packageName = TARGET;
        target.applicationInfo.nonLocalizedLabel = " Clock ";
        Shadows.shadowOf(pm).installPackage(target);
        assertEquals("Clock", NativeFlowAppCatalog.displayLabel(pm, TARGET));
    }

    @Test public void keepsTheNameOptionalWhenARecordedPackageIsGone() {
        PackageManager pm = context.getPackageManager();
        assertEquals("", NativeFlowAppCatalog.displayLabel(pm, "com.example.uninstalled"));
        assertEquals("", NativeFlowAppCatalog.displayLabel(pm, ""));
    }

    @Test public void resumeDefersPermissionChecksAndIgnoresSupersededVisits() {
        plugin.handleOnResume();
        assertNull(plugin.delivered);
        Runnable first = plugin.queued;
        assertNotNull(first);
        plugin.pause();
        plugin.handleOnResume();
        Runnable second = plugin.queued;
        first.run();
        assertNull(plugin.delivered);
        second.run();
        assertNotNull(plugin.delivered);
        assertFalse(plugin.delivered.optBoolean("hasOverlay"));
        assertFalse(plugin.retain);
    }

    @Test public void destroyedBridgeCannotRestoreAServiceOrDeliverStalePermissions() {
        assertResolved(saveTargets(TARGET));
        preferences.edit().putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true).commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        plugin.handleOnResume();
        Runnable pending = plugin.queued;
        assertNotNull(pending);
        plugin.handleOnDestroy();
        pending.run();
        assertNull(plugin.delivered);
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void pausedBeforeLaunchProbeCanStillRecoverAtTheNextResume() {
        assertResolved(saveTargets(TARGET));
        preferences.edit().putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true).commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        plugin.handleOnResume();
        plugin.pause();
        plugin.queued.run();
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        plugin.handleOnResume();
        plugin.queued.run();
        assertEquals(FlowForegroundService.ACTION_RELOAD,
                Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService().getAction());
        plugin.handleOnResume();
        plugin.queued.run();
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void launchRestoresConfiguredRuntimeOnlyOnceWithoutRewritingSettings() {
        assertResolved(saveTargets(TARGET));
        preferences.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", true)
                .putInt("limitMinutes", 35).commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        plugin.restoreConfiguredRuntimeOnLaunch();
        plugin.restoreConfiguredRuntimeOnLaunch();
        Intent intent = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(intent);
        assertEquals(FlowForegroundService.ACTION_RELOAD, intent.getAction());
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        assertEquals(35, preferences.getInt("limitMinutes", 0));
    }

    @Test public void launchDoesNotUndoUserPauseOrTriggerStop() {
        assertResolved(saveTargets(TARGET));
        preferences.edit().putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", false).commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        plugin.restoreConfiguredRuntimeOnLaunch();
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        assertFalse(preferences.getBoolean("monitoringEnabled", true));
    }

    @Test public void pausedRestMayRestartVerificationWithoutTurningOnMonitoring() {
        preferences.edit().putBoolean("monitoringEnabled", false)
                .putString("blockState", "RESTING")
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, 19L).commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        plugin.restoreConfiguredRuntimeOnLaunch();
        Intent intent = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(intent);
        assertEquals(FlowForegroundService.ACTION_RELOAD, intent.getAction());
        assertFalse(preferences.getBoolean("monitoringEnabled", true));
        assertEquals(19L, preferences.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L));
    }

    @Test public void missingPermissionsPreventColdLaunchWithoutErasingIntent() {
        assertResolved(saveTargets(TARGET));
        preferences.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", true).commit();
        plugin.restoreConfiguredRuntimeOnLaunch();
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        assertTrue(preferences.getBoolean("monitoringEnabled", false));
    }

    @Test public void returningFromSettingsCanRetryAMissedLaunchOnlyOnce() {
        assertResolved(saveTargets(TARGET));
        preferences.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", true).commit();
        plugin.restoreConfiguredRuntimeOnLaunch();
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        plugin.failServiceAction = true;
        plugin.restoreConfiguredRuntimeOnLaunch();
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        plugin.failServiceAction = false;
        plugin.restoreConfiguredRuntimeOnLaunch();
        plugin.restoreConfiguredRuntimeOnLaunch();
        assertEquals(FlowForegroundService.ACTION_RELOAD,
                Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService().getAction());
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void aNewPauseWinsWhileUsagePermissionIsBeingRepaired() {
        assertResolved(saveTargets(TARGET));
        preferences.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", true).commit();
        plugin.restoreConfiguredRuntimeOnLaunch();
        preferences.edit().putBoolean("monitoringEnabled", false).commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        plugin.restoreConfiguredRuntimeOnLaunch();
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void freshTargetSelectionDoesNotGrantBootActivationEligibility() {
        RecordingCall call = saveTargets(TARGET);

        assertResolved(call);
        assertEquals(Collections.singleton(TARGET),
                PreferenceUtils.getMigratedTargetApps(preferences));
        assertFalse(preferences.contains("serviceConfigured"));
        assertFalse(preferences.contains("monitoringEnabled"));
        assertNoServiceStartAfterBoot();
    }

    @Test public void explicitlyUnconfiguredDeviceRemainsUnconfiguredAfterTargetSelection() {
        preferences.edit()
                .putBoolean("serviceConfigured", false)
                .putBoolean("monitoringEnabled", true)
                .commit();

        RecordingCall call = saveTargets(TARGET);

        assertResolved(call);
        assertFalse(preferences.getBoolean("serviceConfigured", true));
        assertTrue(preferences.getBoolean("monitoringEnabled", false));
        assertNoServiceStartAfterBoot();
    }

    @Test public void configuredActiveDeviceCanUpdateTargetsAndReloadExistingProtection() {
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .putInt("limitMinutes", 30)
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS,
                        Collections.singleton("com.example.old"))
                .commit();

        RecordingCall call = saveTargets(TARGET);

        assertResolved(call);
        assertEquals(Collections.singleton(TARGET),
                PreferenceUtils.getMigratedTargetApps(preferences));
        assertTrue(preferences.getBoolean("serviceConfigured", false));
        assertTrue(preferences.getBoolean("monitoringEnabled", false));
        assertEquals(30, preferences.getInt("limitMinutes", 0));
        Intent reload = Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .getNextStartedService();
        assertNotNull(reload);
        assertEquals(FlowForegroundService.ACTION_RELOAD, reload.getAction());
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void configuredPausedDeviceCanUpdateTargetsWithoutReenablingProtection() {
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", false)
                .commit();

        RecordingCall call = saveTargets(TARGET);

        assertResolved(call);
        assertEquals(Collections.singleton(TARGET),
                PreferenceUtils.getMigratedTargetApps(preferences));
        assertTrue(preferences.getBoolean("serviceConfigured", false));
        assertFalse(preferences.getBoolean("monitoringEnabled", true));
        assertNoServiceStartAfterBoot();
    }

    @Test public void blockedBrandCannotStartEvenWhenManufacturerIsGeneric() {
        ShadowBuild.setManufacturer("Android");
        ShadowBuild.setBrand(" iQOO ");
        preferences.edit().putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, Collections.singleton(TARGET)).apply();
        ShadowSettings.setCanDrawOverlays(true);
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        NativeFlowPermissionManager permissions = new NativeFlowPermissionManager(context);
        assertTrue(permissions.permissionState().optBoolean("unsupportedDevice"));
        assertFalse(permissions.isProtectionRuntimeAvailable());
        RecordingCall start = new RecordingCall("startService", new JSObject());
        plugin.startService(start);
        assertFalse(start.resolved);
        assertTrue(start.rejection.contains("UNSUPPORTED"));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void unsupportedDeviceCannotQueueAProtectedRestOrPausedStartup() {
        ShadowBuild.setManufacturer("vivo");
        preferences.edit().putBoolean("monitoringEnabled", false).apply();
        java.util.Map<String, ?> before = preferences.getAll();
        RecordingCall rest = new RecordingCall("beginRest", new JSObject());
        plugin.beginRest(rest);
        assertNotNull(rest.rejection);
        assertTrue(rest.rejection.contains("UNSUPPORTED"));
        RecordingCall start = new RecordingCall("startService",
                new JSObject().put("monitoringEnabled", false));
        plugin.startService(start);
        assertNotNull(start.rejection);
        assertEquals(before, preferences.getAll());
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void noSettingsOrNotificationPromptOnUnsupportedBrand() {
        ShadowBuild.setBrand("vivo");
        RecordingCall call = new RecordingCall("requestNotificationPermission", new JSObject());
        plugin.requestNotificationPermission(call);
        assertNotNull(call.rejection);
        RecordingCall overlay = new RecordingCall("requestOverlayPermission", new JSObject());
        plugin.requestOverlayPermission(overlay);
        assertNotNull(overlay.rejection);
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity());
        plugin.stopService(new RecordingCall("stopService", new JSObject()));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void unsupportedConfiguredDeviceCanSaveTargetsWithoutReloadingProtection() {
        ShadowBuild.setManufacturer("vivo");
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .commit();

        RecordingCall call = saveTargets(UPDATED_TARGET);

        assertResolved(call);
        assertEquals(Collections.singleton(UPDATED_TARGET),
                PreferenceUtils.getMigratedTargetApps(preferences));
        assertTrue(preferences.getBoolean("monitoringEnabled", false));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void unsupportedConfiguredDeviceCanSaveRulesWithoutReloadingProtection() {
        ShadowBuild.setManufacturer("iQOO");
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .commit();
        JSObject options = new JSObject();
        options.put("limitMinutes", 40);

        RecordingCall call = saveSettings(options);

        assertResolved(call);
        assertEquals(40, preferences.getInt("limitMinutes", 0));
        assertTrue(preferences.getBoolean("monitoringEnabled", false));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void targetSaveReportsPersistedStateWhenReloadFails() {
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS,
                        Collections.singleton(TARGET))
                .commit();
        plugin.failServiceAction = true;

        RecordingCall call = saveTargets(UPDATED_TARGET);

        assertPartialPersistenceFailure(call, FlowForegroundService.ACTION_RELOAD);
        assertEquals(Collections.singleton(UPDATED_TARGET),
                PreferenceUtils.getMigratedTargetApps(preferences));
        assertEquals("[\"com.example.updated-video\"]",
                call.rejectionData.getJSObject("settings")
                        .optJSONArray("targetApps")
                        .toString());
    }

    @Test public void invalidTargetSelectionDoesNotChangeConfigurationOrExistingTargets() {
        preferences.edit()
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, Collections.singleton(TARGET))
                .commit();

        RecordingCall call = saveTargets("com.android.settings");

        assertFalse(call.resolved);
        assertNotNull(call.rejection);
        assertEquals(Collections.singleton(TARGET),
                PreferenceUtils.getMigratedTargetApps(preferences));
        assertFalse(preferences.contains("serviceConfigured"));
        assertNoServiceStartAfterBoot();
    }

    @Test public void explicitStartAfterTargetSelectionStillRequiresActivationPrerequisites() {
        assertResolved(saveTargets(TARGET));
        RecordingCall start = new RecordingCall("startService", new JSObject());

        plugin.startService(start);

        assertFalse(start.resolved);
        assertNotNull(start.rejection);
        assertTrue(start.rejection.startsWith("PROTECTION_PREREQUISITE_"));
        assertFalse(preferences.getBoolean("serviceConfigured", false));
        assertNoServiceStartAfterBoot();
    }

    @Test public void explicitStartWithPrerequisitesStillConfiguresAndActivatesProtection() {
        assertResolved(saveTargets(TARGET));
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        JSObject options = new JSObject();
        options.put("monitoringEnabled", true);
        RecordingCall start = new RecordingCall("startService", options);

        plugin.startService(start);

        assertResolved(start);
        assertTrue(preferences.getBoolean("serviceConfigured", false));
        assertTrue(preferences.getBoolean("monitoringEnabled", false));
        Intent started = Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .getNextStartedService();
        assertNotNull(started);
        assertEquals(FlowForegroundService.ACTION_START, started.getAction());
        assertTrue(BootReceiver.shouldStartMonitoring(
                preferences.getBoolean("serviceConfigured", false),
                preferences.getBoolean("monitoringEnabled", true), "xiaomi", true));
    }

    @Test public void ordinarySettingsSaveDoesNotGrantBootActivationEligibility() {
        JSObject options = new JSObject();
        options.put("limitMinutes", 30);

        RecordingCall call = saveSettings(options);

        assertResolved(call);
        assertEquals(30, preferences.getInt("limitMinutes", 0));
        assertFalse(preferences.contains("serviceConfigured"));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void explicitEnableStillFailsClosedBeforeSavingOrStartingService() {
        preferences.edit()
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, Collections.singleton(TARGET))
                .putInt("limitMinutes", 25)
                .commit();
        JSObject options = new JSObject();
        options.put("monitoringEnabled", true);
        options.put("limitMinutes", 40);

        RecordingCall call = saveSettings(options);

        assertFalse(call.resolved);
        assertNotNull(call.rejection);
        assertEquals(25, preferences.getInt("limitMinutes", 0));
        assertFalse(preferences.getBoolean("serviceConfigured", false));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void explicitDisablePersistsAndStopsExistingProtection() {
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .commit();
        JSObject options = new JSObject();
        options.put("monitoringEnabled", false);

        RecordingCall call = saveSettings(options);

        assertResolved(call);
        assertTrue(preferences.getBoolean("serviceConfigured", false));
        assertFalse(preferences.getBoolean("monitoringEnabled", true));
        Intent stop = Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .getNextStartedService();
        assertNotNull(stop);
        assertEquals(FlowForegroundService.ACTION_STOP, stop.getAction());
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void configuredSupportedDeviceReloadsOnlyExistingProtection() {
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        JSObject options = new JSObject();
        options.put("limitMinutes", 30);

        RecordingCall call = saveSettings(options);

        assertResolved(call);
        Intent reload = Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .getNextStartedService();
        assertNotNull(reload);
        assertEquals(FlowForegroundService.ACTION_RELOAD, reload.getAction());
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void settingsSaveReportsPersistedStateWhenReloadFails() {
        preferences.edit()
                .putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true)
                .putInt("limitMinutes", 25)
                .commit();
        Shadows.shadowOf(appOps()).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        ShadowSettings.setCanDrawOverlays(true);
        plugin.failServiceAction = true;
        JSObject options = new JSObject();
        options.put("limitMinutes", 40);

        RecordingCall call = saveSettings(options);

        assertPartialPersistenceFailure(call, FlowForegroundService.ACTION_RELOAD);
        assertEquals(40, preferences.getInt("limitMinutes", 0));
        assertEquals(40, call.rejectionData.getJSObject("settings").optInt("limitMinutes"));
    }

    private RecordingCall saveTargets(String... packages) {
        JSObject options = new JSObject();
        options.put("packageNames", new JSArray(Arrays.asList(packages)));
        RecordingCall call = new RecordingCall("saveTargetApps", options);
        plugin.saveTargetApps(call);
        return call;
    }

    private RecordingCall saveSettings(JSObject options) {
        RecordingCall call = new RecordingCall("saveSettings", options);
        plugin.saveSettings(call);
        return call;
    }

    private void assertNoServiceStartAfterBoot() {
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        assertFalse(BootReceiver.shouldStartMonitoring(
                preferences.getBoolean("serviceConfigured", false),
                preferences.getBoolean("monitoringEnabled", true), "xiaomi", true));
    }

    private void assertResolved(RecordingCall call) {
        assertTrue(call.resolved);
        assertNull(call.rejection);
    }

    private void assertPartialPersistenceFailure(RecordingCall call, String action) {
        assertFalse(call.resolved);
        assertEquals("SERVICE_ACTION_FAILED_AFTER_PERSIST", call.rejectionCode);
        assertNotNull(call.rejection);
        assertTrue(call.rejection.contains("已保存"));
        assertNotNull(call.rejectionData);
        assertTrue(call.rejectionData.optBoolean("persisted"));
        assertFalse(call.rejectionData.optBoolean("serviceReloaded"));
        assertEquals(action, call.rejectionData.getString("serviceAction"));
    }

    private AppOpsManager appOps() {
        return (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
    }

    private static final class TestPlugin extends NativeFlowPlugin {
        private final Context context;
        boolean failServiceAction;
        Runnable queued;
        JSObject delivered;
        boolean retain;
        void pause() { handleOnPause(); }

        @Override public void execute(Runnable runnable) { queued = runnable; }
        @Override protected boolean hasListeners(String eventName) { return true; }
        @Override protected void notifyListeners(String eventName, JSObject data, boolean retain) {
            assertEquals("permissionsChanged", eventName);
            delivered = data;
            this.retain = retain;
        }

        TestPlugin(Context context) {
            this.context = context;
        }

        @Override public Context getContext() {
            return context;
        }

        @Override protected void dispatchServiceAction(String action) {
            if (failServiceAction) throw new IllegalStateException("injected service action failure");
            super.dispatchServiceAction(action);
        }
    }

    private static final class RecordingCall extends PluginCall {
        boolean resolved;
        String rejection;
        String rejectionCode;
        JSObject rejectionData;

        RecordingCall(String method, JSObject options) {
            super(null, "NativeFlow", "test-call", method, options);
        }

        @Override public void resolve() {
            resolved = true;
        }

        @Override public void reject(String message) {
            rejection = message;
        }

        @Override public void reject(String message, Exception cause) {
            rejection = message;
        }

        @Override public void reject(
                String message,
                String code,
                Exception cause,
                JSObject data
        ) {
            rejection = message;
            rejectionCode = code;
            rejectionData = data;
        }
    }
}
