package com.flowbreak.app;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import java.util.function.Consumer;
import org.robolectric.shadows.ShadowBuild;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, shadows = LocalBreakActivityTest.Startup.class)
public class LocalBreakActivityTest {
    @Implements(value = FullModeStartup.class, isInAndroidSdk = false)
    public static class Startup {
        static Consumer<Boolean> complete;
        static int calls;

        @Implementation protected static void prepare(Context context, Consumer<Boolean> result) {
            calls++;
            complete = result;
        }
    }

    @Implements(value = RestGuide.class, isInAndroidSdk = false)
    public static class Cue {
        static int calls;
        @Implementation protected static void vibrate(Context context) { calls++; }
    }

    @Test @Config(shadows = Cue.class)
    public void freeBreakOnlyVibratesOnTheTimerPageWhenTheTimeRunsOut() {
        Cue.calls = 0;
        prefs.edit().putBoolean(BreakPlan.CUE, true).apply();
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            View root = host.get().findViewById(android.R.id.content);
            var ui = Shadows.shadowOf(android.os.Looper.getMainLooper());
            find(root, "自由休息 2 分钟").performClick();
            find(root, "返回首页，继续计时").performClick();
            ui.idleFor(java.time.Duration.ofSeconds(121));
            find(root, "自由休息已到时，查看结果").performClick();
            assertEquals("Opening the result must not play a late cue", 0, Cue.calls);
            find(root, "返回").performClick();
            find(root, "自由休息 2 分钟").performClick();
            ui.idleFor(java.time.Duration.ofSeconds(121));
            assertEquals(1, Cue.calls);
            host.pause().stop().restart().start().resume();
            assertEquals(1, Cue.calls);
        }
    }

    private Context context;
    private SharedPreferences prefs;

    @Before public void setUp() {
        Startup.complete = null;
        Startup.calls = 0;
        context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    private Button find(View view, String label) {
        assertFalse(view instanceof WebView);
        if (view.getVisibility() != View.VISIBLE) return null;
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

    @SuppressWarnings("deprecation")
    private void setMetered(boolean value) {
        android.net.ConnectivityManager cm = context.getSystemService(android.net.ConnectivityManager.class);
        Shadows.shadowOf(cm).setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(
                android.net.NetworkInfo.DetailedState.CONNECTED,
                value ? android.net.ConnectivityManager.TYPE_MOBILE : android.net.ConnectivityManager.TYPE_WIFI,
                0, true, android.net.NetworkInfo.State.CONNECTED));
        assertEquals(value, cm.isActiveNetworkMetered());
    }

    private void openTools(View root) {
        assertNull(find(root, "更多功能与备份"));
        assertNull(find(root, "检查后台计时"));
        find(root, "设置与工具").performClick();
        assertNotNull(find(root, "检查后台计时"));
    }

    @Test public void meteredFirstChoiceCanStayLocalWithoutStartingTheBrowser() {
        setMetered(true);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            openTools(root);
            find(root, "更多功能与备份").performClick();
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            assertNotNull(find(root, "仍然打开"));
            find(root, "留在首页").performClick();
            assertNotNull(find(root, "自由休息 2 分钟"));
            openTools(root);
            find(root, "更多功能与备份").performClick();
            host.getOnBackPressedDispatcher().onBackPressed();
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            assertNotNull(find(root, "设置与工具"));
            assertFalse(prefs.contains(LocalBreakActivity.FULL_MODE));
            assertEquals(0, Startup.calls);
        }
    }

    @Test public void wifiPreviewAndRefreshNeverStartTheProviderEvenAfterAnEarlierOptIn() {
        prefs.edit().putBoolean(LocalBreakActivity.FULL_MODE, true).apply();
        setMetered(false);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            openTools(root);
            find(root, "更多功能与备份").performClick();
            find(root, "刷新读数").performClick();
            assertEquals(0, Startup.calls);
            setMetered(true);
            find(root, "打开扩展功能").performClick();
            assertNotNull(find(root, "仍然打开"));
            assertEquals(0, Startup.calls);
            find(root, "留在首页").performClick();
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
        }
    }

    @Test public void counterDecreaseOrMissingSamplesNeverBecomeAZeroTrafficClaim() {
        try {
            LocalTraffic.remember(null);
            assertTrue(new LocalTraffic(20, 0).display().contains("暂无"));
            LocalTraffic.remember(new LocalTraffic(890, 120));
            String values = new LocalTraffic(2865952, 19097).display();
            assertTrue(values.contains("2.87 MB"));
            assertTrue(values.contains("19.0 KB"));
            assertTrue(new LocalTraffic(900, 100).display().contains("无法"));
            assertTrue(new LocalTraffic(-1, 90).display().contains("暂未提供"));
            LocalTraffic.remember(new LocalTraffic(1, -1));
            assertTrue(new LocalTraffic(300, 400).display().contains("暂无"));
        } finally { LocalTraffic.remember(null); }
    }

    @Test public void firstTapDoesNotSwitchWindowDuringWebViewStartup() {
        setMetered(false);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            openTools(root);
            find(root, "更多功能与备份").performClick();
            find(root, "打开扩展功能").performClick();
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            assertNotNull(find(root, "返回首页"));
            assertFalse(host.isFinishing());
        }
    }

    @Test public void freshInstallWaitsForTwoExplicitChoicesAndIgnoresExternalNavigation() {
        setMetered(false);
        Intent incoming = new Intent(context, MainActivity.class).putExtra("navigateTo", "rest");
        try (var activity = Robolectric.buildActivity(MainActivity.class, incoming).setup()) {
            MainActivity launcher = activity.get();
            View root = launcher.findViewById(android.R.id.content);
            assertNull(find(root, "no such button"));
            assertNull(Shadows.shadowOf(launcher).getNextStartedActivity());
            assertFalse(prefs.contains("pendingNavigation"));
            assertEquals(0, Startup.calls);
            assertNull(find(root, "如何设置系统应用限额"));
            openTools(root);
            find(root, "更多功能与备份").performClick();
            find(root, "打开扩展功能").performClick();
            assertEquals(1, Startup.calls);
            Startup.complete.accept(true);
            Intent next = Shadows.shadowOf(launcher).getNextStartedActivity();
            assertEquals(FlowActivity.class.getName(), next.getComponent().getClassName());
            assertFalse(next.hasExtra("navigateTo"));
            assertTrue(FlowActivity.requestedHere(next));
            assertFalse(launcher.isFinishing());
        }
        prefs.edit().putBoolean(LocalBreakActivity.FULL_MODE, true).apply();
        setMetered(true);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertEquals(1, Startup.calls);
            assertNull(Shadows.shadowOf(activity.get()).getNextStartedActivity());
            View root = activity.get().findViewById(android.R.id.content);
            openTools(root);
            find(root, "更多功能与备份").performClick();
            assertEquals(1, Startup.calls);
            find(root, "仍然打开").performClick();
            assertEquals(2, Startup.calls);
            Startup.complete.accept(true);
            assertEquals(FlowActivity.class.getName(),
                    Shadows.shadowOf(activity.get()).getNextStartedActivity().getComponent().getClassName());
        }
    }

    @Test public void cancelledSlowOrFailedProviderCannotOpenOverTheLocalTimerOrANewerAttempt() {
        setMetered(false);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            openTools(root);
            find(root, "更多功能与备份").performClick();
            Button open = find(root, "打开扩展功能");
            open.performClick();
            open.performClick();
            assertEquals(1, Startup.calls);
            Consumer<Boolean> stale = Startup.complete;
            find(root, "返回首页").performClick();
            openTools(root);
            find(root, "更多功能与备份").performClick();
            find(root, "打开扩展功能").performClick();
            assertEquals(2, Startup.calls);
            stale.accept(true);
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            Startup.complete.accept(false);
            openTools(root);
            assertNotNull(find(root, "检查后台计时"));
            find(root, "更多功能与备份").performClick();
            find(root, "打开扩展功能").performClick();
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(21));
            find(root, "自由休息 2 分钟").performClick();
            Startup.complete.accept(true);
            assertNotNull(find(root, "提前结束休息"));
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            assertFalse(prefs.contains(LocalBreakActivity.FULL_MODE));
        }
    }

    @Test public void meteredHandoverWhilePreparingRequiresAnotherChoiceBeforeShowingWeb() {
        setMetered(false);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            openTools(root);
            find(root, "更多功能与备份").performClick();
            find(root, "打开扩展功能").performClick();
            activity.pause();
            Startup.complete.accept(true);
            setMetered(true);
            activity.resume();
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            find(root, "留在首页").performClick();
            assertNotNull(find(root, "设置使用限额"));
        }
    }

    @Test public void recreationInNewProcessSkipsCapacitorAndReturnsToLauncher() {
        Intent stale = new Intent(context, FlowActivity.class).putExtra("navigateTo", "rest")
                .putExtra("flowbreak.extensionProcess", "old");
        assertFalse(FlowActivity.requestedHere(stale));
        assertFalse(FlowActivity.requestedHere(null));
        try (var activity = Robolectric.buildActivity(FlowActivity.class, stale).create()) {
            FlowActivity host = activity.get();
            assertTrue(host.isFinishing());
            assertNull(host.getBridge());
            assertNull(find(host.getWindow().getDecorView(), "not a button"));
            Intent next = Shadows.shadowOf(host).getNextStartedActivity();
            assertEquals(MainActivity.class.getName(), next.getComponent().getClassName());
            assertFalse(next.hasExtra("navigateTo"));
            assertFalse(prefs.contains("pendingNavigation"));
        }
    }

    @Test public void readyInBackgroundWaitsForResumeAndOpensOnlyOnce() {
        setMetered(false);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            openTools(root);
            find(root, "更多功能与备份").performClick();
            find(root, "打开扩展功能").performClick();
            activity.pause().stop();
            Startup.complete.accept(true);
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            activity.restart().start().resume();
            assertNotNull(Shadows.shadowOf(host).getNextStartedActivity());
            Startup.complete.accept(true);
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
        }
    }

    @Test public void meteredWarningSurvivesRotationWithoutSilentOptIn() {
        setMetered(true);
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            openTools(host.findViewById(android.R.id.content));
            find(host.findViewById(android.R.id.content), "更多功能与备份").performClick();
            activity.recreate();
            MainActivity recreated = activity.get();
            assertEquals(0, Startup.calls);
            View root = recreated.findViewById(android.R.id.content);
            assertNotNull(find(root, "留在首页"));
            find(root, "仍然打开").performClick();
            Consumer<Boolean> original = Startup.complete;
            activity.recreate();
            original.accept(true);
            assertNull(Shadows.shadowOf(recreated).getNextStartedActivity());
            assertFalse(prefs.getBoolean(LocalBreakActivity.FULL_MODE, false));
            assertEquals(1, Startup.calls);
            assertNotNull(find(activity.get().findViewById(android.R.id.content), "留在首页"));
        }
    }

    private void awaitReadout(MainActivity host, String expected) throws Exception {
        android.view.View view = host.findViewById(android.R.id.content);
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(6);
        do {
            // Drain posted UI work without advancing the 15-second refresh timer.
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            java.util.ArrayList<View> matches = new java.util.ArrayList<>();
            view.findViewsWithText(matches, expected, View.FIND_VIEWS_WITH_TEXT);
            for (View match : matches) {
                if (match instanceof android.widget.TextView
                        && expected.contentEquals(((android.widget.TextView) match).getText())) return;
            }
            Thread.sleep(10L);
        } while (System.nanoTime() < deadline);
        fail("Missing current home readout: " + expected);
    }

    @Test public void currentVisitReflectsLateUsageAndStopsWithoutWaitingForTheNextPoll() throws Exception {
        prefs.edit().putInt("migrationVersion", 1).putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", false)
                .putStringSet("targetApps", java.util.Set.of("test.example")).apply();
        FlowDao dao = FlowDatabase.get(context).flowDao();
        String today = FlowRepository.today();
        java.util.concurrent.ExecutorService writes = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            writes.submit(() -> {
                dao.clearAll();
                dao.addUsage(today, "test.example", 14);
            }).get();
            try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
                MainActivity host = activity.get();
                awaitReadout(host, "14 秒");
                writes.submit(() -> dao.addUsage(today, "test.example", 8)).get();
                awaitReadout(host, "22 秒");
                writes.submit(() -> dao.recordPause("early_stop", System.currentTimeMillis(),
                        "away", 30, "test-exit")).get();
                awaitReadout(host, "拦截前停下 1 次");
                activity.pause();
                writes.submit(() -> dao.addUsage(today, "test.example", 3)).get();
                activity.resume();
                awaitReadout(host, "25 秒");
                assertNull(Shadows.shadowOf(host).getNextStartedService());
            }
        } finally {
            try {
                writes.submit(dao::clearAll).get();
            } finally {
                writes.shutdown();
            }
        }
    }

    @Test public void upgradeUsesNativeControlsEvenAfterOfflineWebChoiceAndKeepsSettings() {
        prefs.edit().putBoolean(LocalBreakActivity.FULL_MODE, true)
                .putInt("migrationVersion", 1).putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", false).putInt("limitMinutes", 18)
                .putStringSet("targetApps", java.util.Set.of("test.example")).apply();
        java.util.Map<String, ?> saved = prefs.getAll();
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            assertNull(Shadows.shadowOf(host).getNextStartedService());
            View root = host.findViewById(android.R.id.content);
            find(root, "检查并恢复保护").performClick();
            Intent edit = Shadows.shadowOf(host).getNextStartedActivity();
            assertEquals(SetupActivity.class.getName(), edit.getComponent().getClassName());
            assertFalse(edit.getBooleanExtra("reminder", true));
            assertNull(Shadows.shadowOf(host).getNextStartedService());
            assertEquals(saved, prefs.getAll());
            assertEquals(0, Startup.calls);
        }
    }

    @Test public void restoreAndRestTakePriorityWithoutStartingTheBrowser() {
        prefs.edit().putBoolean(LocalBreakActivity.FULL_MODE, true)
                .putBoolean(LocalBreakActivity.LOCAL_FIRST, true).putInt("migrationVersion", 1)
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, 23L)
                .putString("blockState", "RESTING").putBoolean("monitoringEnabled", false).apply();
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            assertNotNull(find(root, "查看引导休息"));
            assertNull(find(root, "设置使用限额"));
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
        }
        assertEquals(0, Startup.calls);
    }

    @Test public void pendingRestoreNeitherStartsTheServiceNorOpensWebViewOnItsOwn() {
        prefs.edit().clear().putString(BackupRestore.PROFILE, "pending").apply();
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            assertNull(find(root, "设置使用限额"));
            assertNotNull(find(root, "更多功能与备份"));
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
            assertNull(Shadows.shadowOf(host).getNextStartedService());
        }
        assertEquals(0, Startup.calls);
    }

    @Test public void unsupportedUpgradeCanUseAndStopTimerWithoutActivatingProtection() {
        ShadowBuild.setBrand("iQOO");
        prefs.edit().putBoolean("serviceConfigured", true).putInt("limitMinutes", 18)
                .putBoolean("monitoringEnabled", false).apply();
        java.util.Map<String, ?> before = prefs.getAll();
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity launcher = activity.get();
            View root = launcher.findViewById(android.R.id.content);
            assertNotNull(find(root, "设置自动提醒"));
            assertNull(find(root, "设置使用限额"));
            find(root, "5 分钟").performClick();
            find(root, "自由休息 5 分钟").performClick();
            assertNull(find(root, "更多功能与备份"));
            find(root, "提前结束休息").performClick();
            openTools(root);
            assertNotNull(find(root, "检查后台计时"));
            assertEquals(before, prefs.getAll());
            assertNull(Shadows.shadowOf(launcher).getNextStartedService());
            assertNull(Shadows.shadowOf(launcher).getNextStartedActivity());
            setMetered(true);
            find(root, "更多功能与备份").performClick();
            assertEquals(0, Startup.calls);
            find(root, "仍然打开").performClick();
            assertEquals(1, Startup.calls);
            Startup.complete.accept(true);
            Intent next = Shadows.shadowOf(launcher).getNextStartedActivity();
            assertEquals("/dashboard", next.getStringExtra("navigateTo"));
        }
    }

    @Test public void vivoOffersSystemLimitInstructionsWithoutRequestingAnyPermission() {
        ShadowBuild.setManufacturer("vivo");
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity launcher = activity.get();
            View root = launcher.findViewById(android.R.id.content);
            openTools(root);
            find(root, "如何设置系统应用限额").performClick();
            assertNull(Shadows.shadowOf(launcher).getNextStartedActivity());
            find(root, "打开系统设置").performClick();
            Intent next = Shadows.shadowOf(launcher).getNextStartedActivity();
            assertEquals(android.provider.Settings.ACTION_SETTINGS, next.getAction());
            assertNull(next.getData());
            assertNull(next.getExtras());
            find(root, "返回").performClick();
            assertNotNull(find(root, "自由休息 2 分钟"));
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
            assertNull(find(root, "更多功能与备份"));
            assertNotNull(find(root, "自由休息 2 分钟"));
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

    @Test public void aNewReminderKeepsAnOngoingBreakButStartsFreshAfterItExpires() {
        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 7);
        java.util.Set<String> targets = java.util.Set.of("test.feed");
        prefs.edit().putStringSet(ReminderService.TARGETS, targets)
                .putBoolean(ReminderService.ENABLED, true).putInt(ReminderService.MINUTES, 1).apply();
        var instance = Robolectric.buildService(ReminderService.class).create();
        ReminderService service = instance.get();
        // Only the notification action matters here. Do not start the polling thread.
        ReflectionHelpers.setStaticField(ReminderService.class, "owner", service);
        ReflectionHelpers.setField(service, "targets", targets);
        ReflectionHelpers.setField(service, "minutes", 1);
        ReflectionHelpers.setField(service, "noticeKey", "first");
        Intent first = new Intent(context, LocalBreakActivity.class).putExtra("noticeKey", "first");
        Intent next = new Intent(context, LocalBreakActivity.class).putExtra("noticeKey", "next");
        LocalBreakTimer running = new LocalBreakTimer(prefs, 7, SystemClock.elapsedRealtime());
        running.start(3, SystemClock.elapsedRealtime());
        try (var previous = Robolectric.buildActivity(LocalBreakActivity.class, first).setup()) {
            assertTrue(running.ownsClock(SystemClock.elapsedRealtime()));
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(3));
            Button oldEnd = find(previous.get().findViewById(android.R.id.content), "返回首页");
            assertNotNull(oldEnd);
            previous.pause().stop();
            ReflectionHelpers.setField(service, "noticeKey", "next");
            try (var stale = Robolectric.buildActivity(LocalBreakActivity.class, first).setup()) {
                assertTrue(stale.get().isFinishing());
                assertTrue(running.ownsClock(SystemClock.elapsedRealtime()));
            }
            try (var fresh = Robolectric.buildActivity(LocalBreakActivity.class, next).setup()) {
                View root = fresh.get().findViewById(android.R.id.content);
                assertNotNull(find(root, "提前结束休息"));
                assertNull(find(root, "记下这次自由休息"));
                LocalBreakTimer current = new LocalBreakTimer(prefs, 7, SystemClock.elapsedRealtime());
                assertEquals(120L, current.secondsLeft(SystemClock.elapsedRealtime()));
                assertNotEquals(running.identity(), current.identity());
                // The old page can read the new clock on restart before a queued tap arrives.
                previous.restart().start().resume();
                oldEnd.performClick();
                assertTrue(current.ownsClock(SystemClock.elapsedRealtime()));
                assertFalse(ReminderService.canStartBreak("next"));
                find(root, "深呼吸").performClick();
                find(root, "返回首页，继续计时").performClick();
                Intent result = Shadows.shadowOf(fresh.get()).getNextStartedActivity();
                assertEquals(MainActivity.class.getName(), result.getComponent().getClassName());
                try (var launcher = Robolectric.buildActivity(MainActivity.class, result).create()) {
                    View home = launcher.get().findViewById(android.R.id.content);
                    find(home, "继续自由休息").performClick();
                    assertTrue(find(home, "深呼吸").isSelected());
                    assertTrue(current.ownsClock(SystemClock.elapsedRealtime()));
                }
            }
        } finally { instance.destroy(); }
    }

    @Test public void lostOwnerCannotClearAnotherPagesBreak() {
        LocalBreakTimer first = new LocalBreakTimer(prefs, 7, 11);
        first.start(2, 11);
        LocalBreakTimer second = new LocalBreakTimer(prefs, 7, 12);
        second.start(3, 12);
        assertFalse(first.ownsClock(122_000));
        first.clear();
        assertTrue(second.ownsClock(122_000));
        assertEquals(59, second.secondsLeft(122_000));
    }

    @Test public void protectedHomeKeepsAnIndependentFreeBreakUntilTheUserDismissesItsResult() {
        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 7);
        prefs.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", true)
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, java.util.Set.of("test.feed")).apply();
        try (var activity = Robolectric.buildActivity(MainActivity.class).create()) {
            MainActivity home = activity.get();
            View root = home.findViewById(android.R.id.content);
            openTools(root);
            find(root, "自由休息 2 分钟").performClick();
            find(root, "深呼吸").performClick();
            find(root, "返回首页，继续计时").performClick();
            assertNotNull(find(root, "暂停保护"));
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30));
            find(root, "继续自由休息").performClick();
            assertTrue(find(root, "深呼吸").isSelected());
            find(root, "返回首页，继续计时").performClick();
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(90));
            find(root, "自由休息已到时，查看结果").performClick();
            assertNotNull(find(root, "记下这次自由休息"));
            assertNull(find(root, "返回首页，继续计时"));
            assertNull(find(root, "提前结束休息"));
            assertNull(find(root, "确认完成，回到桌面"));
            find(root, "返回").performClick();
            assertNull(find(root, "自由休息已到时，查看结果"));
            assertTrue(MainActivity.wantsProtection(prefs));
            assertFalse(MainActivity.hasRest(prefs));
            assertFalse(prefs.contains("graceUntil"));
            assertNull(Shadows.shadowOf(home).getNextStartedService());
        }
    }

    @Test public void standaloneTimerReturnsToItsOwnToolsAndKeepsCounting() {
        try (var host = Robolectric.buildActivity(LocalBreakActivity.class).setup()) {
            View root = host.get().findViewById(android.R.id.content);
            find(root, "自由休息 2 分钟").performClick();
            assertNull(find(root, "返回首页，继续计时"));
            find(root, "返回，继续计时").performClick();
            assertNotNull(find(root, "继续自由休息"));
            assertNotNull(find(root, "返回 FlowBreak"));
            assertNull(Shadows.shadowOf(host.get()).getNextStartedActivity());
        }
    }

    @Test public void recordingIsOptInAfterTheLocalTimerAndNeverRewardsOrOpensTheBrowser() {
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = activity.get();
            View root = home.findViewById(android.R.id.content);
            find(root, "自由休息 2 分钟").performClick();
            assertNull(find(root, "记下这次自由休息"));
            find(root, "深呼吸").performClick();
            assertTrue(find(root, "深呼吸").isSelected());
            find(root, "松肩颈").performClick();
            assertTrue(find(root, "松肩颈").isSelected());
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(120));
            assertNotNull(find(root, "记下这次自由休息"));
            assertNull(find(root, "松肩颈"));
            find(root, "返回").performClick();
            assertFalse(prefs.contains("graceUntil"));
            assertFalse(prefs.contains("points"));
            assertEquals(0, Startup.calls);
            assertNull(Shadows.shadowOf(home).getNextStartedService());
        }
    }

    @Test public void systemBackLeavesOnlyTheCurrentToolAndPreservesTheRunningTimer() {
        ShadowBuild.setManufacturer("vivo");
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity host = activity.get();
            View root = host.findViewById(android.R.id.content);
            assertFalse(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
            for (String tool : new String[]{"检查后台计时", "如何设置系统应用限额"}) {
                openTools(root);
                find(root, tool).performClick();
                assertTrue(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
                host.getOnBackPressedDispatcher().onBackPressed();
                assertNotNull(find(root, "自由休息 2 分钟"));
                assertFalse(host.isFinishing());
                assertFalse(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
            }
            find(root, "自由休息 2 分钟").performClick();
            assertFalse(host.getOnBackPressedDispatcher().hasEnabledCallbacks());
            assertNotNull(find(root, "提前结束休息"));
            assertNull(Shadows.shadowOf(host).getNextStartedService());
            assertNull(Shadows.shadowOf(host).getNextStartedActivity());
        }
    }

    @Test public void localToolsNeverRedirectEvenForAnExistingAccount() {
        prefs.edit().putInt("migrationVersion", 1).apply();
        try (var activity = Robolectric.buildActivity(LocalBreakActivity.class).setup()) {
            View root = activity.get().findViewById(android.R.id.content);
            assertNull(find(root, "更多功能与备份"));
            find(root, "检查后台计时").performClick();
            assertNotNull(find(root, "开始并回到桌面"));
            find(root, "返回").performClick();
            find(root, "返回 FlowBreak").performClick();
            assertTrue(activity.get().isFinishing());
        }
    }
}
