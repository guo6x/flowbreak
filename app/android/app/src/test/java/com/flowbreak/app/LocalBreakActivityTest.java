package com.flowbreak.app;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.CheckBox;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBuild;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LocalBreakActivityTest {
    private Context context;
    private SharedPreferences prefs;

    @Before public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    private Button find(View view, String label) {
        assertFalse(view instanceof WebView);
        if (view instanceof Button && label.contentEquals(((Button) view).getText())) return (Button) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Button match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    @Test public void freshInstallWaitsForExplicitChoiceAndIgnoresExternalNavigation() {
        Intent incoming = new Intent(context, MainActivity.class).putExtra("navigateTo", "rest");
        try (var activity = Robolectric.buildActivity(MainActivity.class, incoming).setup()) {
            MainActivity launcher = activity.get();
            View root = launcher.findViewById(android.R.id.content);
            assertNull(find(root, "no such button"));
            assertNull(Shadows.shadowOf(launcher).getNextStartedActivity());
            assertFalse(prefs.contains("pendingNavigation"));
            assertNull(find(root, "如何设置系统应用限额"));
            find(root, "打开完整功能").performClick();
            Intent next = Shadows.shadowOf(launcher).getNextStartedActivity();
            assertEquals(FlowActivity.class.getName(), next.getComponent().getClassName());
            assertFalse(next.hasExtra("navigateTo"));
            assertTrue(launcher.isFinishing());
            // A broken or obsolete WebView may never reach the first usable route.
            assertFalse(launcher.openExistingSession(prefs));
        }
        prefs.edit().putBoolean(LocalBreakActivity.FULL_MODE, true).apply();
        try (var activity = Robolectric.buildActivity(MainActivity.class).create()) {
            assertEquals(FlowActivity.class.getName(),
                    Shadows.shadowOf(activity.get()).getNextStartedActivity().getComponent().getClassName());
        }
    }

    @Test public void existingUsersKeepSettingsAndRecoveryRoutesOnUpgrade() {
        MainActivity launcher = new MainActivity();
        assertFalse(launcher.openExistingSession(prefs));
        prefs.edit().putInt("migrationVersion", 1).apply();
        assertTrue(launcher.openExistingSession(prefs));
        prefs.edit().clear().putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", false).apply();
        assertTrue(launcher.openExistingSession(prefs));
        prefs.edit().clear().putLong(FlowForegroundService.PREF_REST_SESSION_ID, 19L).apply();
        assertTrue(launcher.openExistingSession(prefs));
        prefs.edit().clear().putString(BackupRestore.PREPARED, "pending").apply();
        assertTrue(launcher.openExistingSession(prefs));
    }

    @Test public void lighterEntryIsOptInAndCannotSuppressAnActiveServiceOrRestRecovery() {
        prefs.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", false)
                .putInt("migrationVersion", 1).apply();
        MainActivity launcher = new MainActivity();
        try (var activity = Robolectric.buildActivity(LocalBreakActivity.class).setup()) {
            CheckBox prefer = (CheckBox) find(activity.get().findViewById(android.R.id.content), "优先打开独立计时");
            assertFalse(prefer.isChecked());
            prefer.performClick();
            assertFalse(launcher.openExistingSession(prefs));
            prefs.edit().putBoolean("monitoringEnabled", true).apply();
            assertTrue(launcher.openExistingSession(prefs));
            prefs.edit().putBoolean("monitoringEnabled", false)
                    .putLong(FlowForegroundService.PREF_REST_SESSION_ID, 23L).apply();
            assertTrue(launcher.openExistingSession(prefs));
            prefs.edit().remove(FlowForegroundService.PREF_REST_SESSION_ID).putString(BackupRestore.PROFILE, "pending").apply();
            assertTrue(launcher.openExistingSession(prefs));
            prefs.edit().remove(BackupRestore.PROFILE).apply();
            assertFalse(launcher.openExistingSession(prefs));
            prefer.performClick();
            assertTrue(launcher.openExistingSession(prefs));
        }
    }

    @Test public void unsupportedUpgradeCanUseAndStopTimerWithoutActivatingProtection() {
        ShadowBuild.setBrand("iQOO");
        prefs.edit().putBoolean("serviceConfigured", true).putInt("limitMinutes", 18)
                .putBoolean("monitoringEnabled", false).apply();
        java.util.Map<String, ?> before = prefs.getAll();
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity launcher = activity.get();
            View root = launcher.findViewById(android.R.id.content);
            assertNull(find(root, "打开完整功能"));
            find(root, "5 分钟").performClick();
            find(root, "休息 5 分钟").performClick();
            assertNull(find(root, "查看设置和历史"));
            find(root, "结束计时").performClick();
            assertNotNull(find(root, "检查后台计时"));
            assertEquals(before, prefs.getAll());
            assertNull(Shadows.shadowOf(launcher).getNextStartedService());
            assertNull(Shadows.shadowOf(launcher).getNextStartedActivity());
            find(root, "查看设置和历史").performClick();
            Intent next = Shadows.shadowOf(launcher).getNextStartedActivity();
            assertEquals("/dashboard", next.getStringExtra("navigateTo"));
        }
    }

    @Test public void vivoOffersSystemLimitInstructionsWithoutRequestingAnyPermission() {
        ShadowBuild.setManufacturer("vivo");
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity launcher = activity.get();
            View root = launcher.findViewById(android.R.id.content);
            find(root, "如何设置系统应用限额").performClick();
            assertNull(Shadows.shadowOf(launcher).getNextStartedActivity());
            find(root, "打开系统设置").performClick();
            Intent next = Shadows.shadowOf(launcher).getNextStartedActivity();
            assertEquals(android.provider.Settings.ACTION_SETTINGS, next.getAction());
            assertNull(next.getData());
            assertNull(next.getExtras());
            find(root, "返回").performClick();
            assertNotNull(find(root, "休息 2 分钟"));
            assertNull(Shadows.shadowOf(launcher).getNextStartedService());
            assertTrue(prefs.getAll().isEmpty());
        }
    }

    @Test public void fallbackAndLocalEntryDoNotForwardExternalSettingsOrStartMonitoring() {
        prefs.edit().putInt("migrationVersion", 1).apply();
        try (var activity = Robolectric.buildActivity(LocalBreakActivity.class,
                new Intent(context, LocalBreakActivity.class).putExtra(LocalBreakActivity.NO_WEBVIEW, true)).setup()) {
            LocalBreakActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            assertNotNull(find(root, "关闭"));
            assertNull(find(root, "打开完整功能"));
            assertNotNull(find(root, "休息 2 分钟"));
            assertNull(Shadows.shadowOf(host).getNextStartedService());
        }
    }

    @Test public void timerUsesElapsedTimeSurvivesReloadAndIgnoresRebootAndCorruption() {
        LocalBreakTimer timer = new LocalBreakTimer(prefs, 7, 10);
        assertThrows(IllegalArgumentException.class, () -> timer.start(-2, 10));
        timer.start(2, 10);
        assertEquals(120, timer.secondsLeft(10));
        LocalBreakTimer restored = new LocalBreakTimer(prefs, 7, 110);
        assertTrue(restored.active());
        assertEquals(1, restored.secondsLeft(120_009));
        assertEquals(0, restored.secondsLeft(120_010));
        assertFalse(new LocalBreakTimer(prefs, 8, 120_009).active());
        timer.start(2, 10);
        assertFalse(new LocalBreakTimer(prefs, 7, 9).active());
        timer.start(2, 10);
        assertFalse(new LocalBreakTimer(prefs, 7, 800_000).active());
        new LocalBreakTimer(prefs, -1, 2).start(2, 10);
        assertTrue(prefs.getAll().isEmpty());
    }

    @Test public void systemBackLeavesOnlyTheCurrentToolAndPreservesTheRunningTimer() {
        ShadowBuild.setManufacturer("vivo");
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            assertFalse(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
            for (String tool : new String[]{"检查后台计时", "如何设置系统应用限额"}) {
                find(root, tool).performClick();
                assertTrue(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
                host.getOnBackPressedDispatcher().onBackPressed();
                assertNotNull(find(root, "休息 2 分钟"));
                assertFalse(host.isFinishing());
                assertFalse(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
            }
            find(root, "休息 2 分钟").performClick();
            assertFalse(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
            assertNotNull(find(root, "结束计时"));
            assertNull(Shadows.shadowOf(host).getNextStartedService());
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
        }
    }

    @Test public void localToolsNeverRedirectEvenForAnExistingAccount() {
        prefs.edit().putInt("migrationVersion", 1).apply();
        try (var activity = Robolectric.buildActivity(LocalBreakActivity.class).setup()) {
            View root = activity.get().findViewById(android.R.id.content);
            assertNull(find(root, "打开完整功能"));
            find(root, "检查后台计时").performClick();
            assertNotNull(find(root, "开始并回到桌面"));
            find(root, "返回").performClick();
            find(root, "返回 FlowBreak").performClick();
            assertTrue(activity.get().isFinishing());
        }
    }
}
