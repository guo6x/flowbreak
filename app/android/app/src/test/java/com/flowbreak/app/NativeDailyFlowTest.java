package com.flowbreak.app;

import static org.junit.Assert.*;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.TextView;
import androidx.test.core.app.ApplicationProvider;
import com.getcapacitor.JSObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBuild;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class NativeDailyFlowTest {
    private Context context;
    private SharedPreferences prefs;

    @Before public void reset() {
        context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    private TextView find(View view, String label) {
        assertFalse(view instanceof WebView);
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void tap(NativePage page, String label) {
        TextView found = find(page.page, label);
        assertTrue(label, found instanceof Button && found.isEnabled());
        assertTrue(found.performClick());
    }

    @Test public void setupAndHistoryStayNativeWithoutStartingMonitoringOrTheBrowser() {
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = host.get();
            tap(home, "设置使用限额");
            assertEquals(SetupActivity.class.getName(),
                    Shadows.shadowOf(home).getNextStartedActivity().getComponent().getClassName());
            tap(home, "本机记录");
            assertEquals(HistoryActivity.class.getName(),
                    Shadows.shadowOf(home).getNextStartedActivity().getComponent().getClassName());
            assertNull(Shadows.shadowOf(home).getNextStartedService());
        }
        assertFalse(prefs.getBoolean("serviceConfigured", false));
        assertFalse(ReminderService.enabled(prefs));
    }

    @Test public void returningFromANotificationRebuildsHomeOnceWithCurrentSettings() {
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = host.get();
            View original = find(home.page, "设置使用限额");
            assertNotNull(original);
            host.pause();
            home.onNewIntent(MainActivity.home(home));
            // Android resumes after delivering the intent. Do not build a stale, hidden page.
            assertSame(original, find(home.page, "设置使用限额"));
            prefs.edit().putBoolean(ReminderService.CHOICE, true)
                    .putStringSet(ReminderService.TARGETS, java.util.Set.of("test.feed"))
                    .putInt(ReminderService.MINUTES, 10).apply();
            host.resume();
            assertNotNull(find(home.page, "检查并恢复提醒"));
            assertNotNull(find(home.page, "1 个应用 10 分钟 · 只提醒"));
            assertNull(find(home.page, "设置使用限额"));
        }
    }

    @Test public void aHomeIntentFromToolsStillOpensTheRunningReminderOnResume() {
        prefs.edit().putBoolean(ReminderService.CHOICE, true)
                .putStringSet(ReminderService.TARGETS, java.util.Set.of("test.feed"))
                .putInt(ReminderService.MINUTES, 10).apply();
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = host.get();
            tap(home, "设置与工具");
            host.pause();
            prefs.edit().putBoolean(ReminderService.ENABLED, true).apply();
            home.onNewIntent(MainActivity.home(home));
            host.resume();
            assertNotNull(find(home.page, "暂停提醒"));
            assertNull(find(home.page, "后台计时"));
        }
    }

    @Test public void iqooCanConfigureRemindersButCannotPickBlockingOrRequestOverlay() {
        ShadowBuild.setBrand("iQOO");
        Shadows.shadowOf(context.getSystemService(AppOpsManager.class)).setMode(
                AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(),
                context.getPackageName(), AppOpsManager.MODE_IGNORED);
        prefs.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", true).apply();
        try (var host = Robolectric.buildActivity(SetupActivity.class).setup()) {
            SetupActivity setup = host.get();
            assertNotNull(find(setup.page, "允许提醒通知"));
            assertNotNull(find(setup.page, "允许使用情况访问"));
            assertNull(find(setup.page, "允许悬浮窗"));
            assertNull(find(setup.page, "标准"));
            assertNull(find(setup.page, "开启保护"));
            tap(setup, "开启自动提醒");
            assertNotNull(find(setup.page, "请选择 1 到 30 个应用。"));
            assertNull(Shadows.shadowOf(setup).getNextStartedService());
            tap(setup, "选择应用");
            Intent next = Shadows.shadowOf(setup).getNextStartedActivity();
            assertEquals(AppPickerActivity.class.getName(), next.getComponent().getClassName());
            assertTrue(next.getBooleanExtra("reminder", false));
        }
        assertFalse(ReminderService.enabled(prefs));
    }

    @Test public void existingProtectionStaysStrictUnlessTheUserOptsIn() {
        prefs.edit().putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", true).commit();
        try (var host = Robolectric.buildActivity(SetupActivity.class).create()) {
            assertTrue(find(host.get().page, "严格").isSelected());
            tap(host.get(), "标准");
            assertTrue(find(host.get().page, "标准").isSelected());
            assertNotNull(find(host.get().page, "到点可以休息或收尾。暂停后，锁屏或离开所选应用，持续满 3 分钟。记录完整时会自动重新计时。"));
            assertFalse(prefs.contains(BreakPlan.NATURAL));
        }
    }

    @Test public void breathingExpandsGentlyAndReturnsToRest() {
        assertEquals(0f, RestScene.breath(0), .01f);
        assertEquals(.5f, RestScene.breath(2_000), .01f);
        assertEquals(1f, RestScene.breath(4_000), .01f);
        assertEquals(.5f, RestScene.breath(7_000), .01f);
        assertEquals(0f, RestScene.breath(10_000), .01f);
    }

    @Test public void draftsSurviveRotationButDoNotEnableEitherMode() {
        try (var activity = Robolectric.buildActivity(SetupActivity.class).setup()) {
            SetupActivity setup = activity.get();
            tap(setup, "只提醒");
            tap(setup, "1 分");
            assertNull(find(setup.page, "允许悬浮窗"));
            activity.recreate();
            setup = activity.get();
            assertTrue(find(setup.page, "1 分").isSelected());
            assertNotNull(find(setup.page, "开启自动提醒"));
            tap(setup, "标准");
            assertNotNull(find(setup.page, "允许悬浮窗"));
            assertNull(find(setup.page, "1 分"));
            assertTrue(find(setup.page, "25 分").isSelected());
            assertTrue(find(setup.page, "标准").isSelected());
            assertNotNull(find(setup.page, "20 分钟轻提醒 · 25 分钟问你 · 30 分钟暂停"));
            tap(setup, "严格");
            assertTrue(find(setup.page, "严格").isSelected());
            tap(setup, "5 分");
            assertNotNull(find(setup.page, "4 分钟轻提醒 · 5 分钟问你 · 6 分钟暂停"));
            assertTrue(find(setup.page, "3 分钟").isSelected());
            tap(setup, "5 分钟");
            assertTrue(find(setup.page, "5 分").isSelected());
            assertTrue(find(setup.page, "5 分钟").isSelected());
            assertNull(Shadows.shadowOf(setup).getNextStartedService());
        }
        assertTrue(prefs.getAll().isEmpty());
    }

    @Test public void systemBackAndReturnKeepEditsUntilAnExplicitDiscard() {
        try (var activity = Robolectric.buildActivity(SetupActivity.class).setup()) {
            tap(activity.get(), "10 分");
            activity.recreate();
            SetupActivity setup = activity.get();
            setup.getOnBackPressedDispatcher().onBackPressed();
            android.app.AlertDialog prompt = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(prompt.isShowing());
            prompt.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(setup.isFinishing());
            assertTrue(find(setup.page, "10 分").isSelected());
            tap(setup, "返回");
            prompt = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertTrue(setup.isFinishing());
        }
        assertTrue(prefs.getAll().isEmpty());
    }

    @Test public void changingAnEnabledModeRequiresAnExplicitPause() {
        prefs.edit().putBoolean(ReminderService.ENABLED, true).apply();
        try (var host = Robolectric.buildActivity(SetupActivity.class).setup()) {
            SetupActivity setup = host.get();
            tap(setup, "标准");
            assertNotNull(find(setup.page, "如需切换，请先回首页暂停当前模式。"));
            assertNull(find(setup.page, "允许悬浮窗"));
            assertNull(find(setup.page, "只保存，暂不开启"));
        }
        assertTrue(ReminderService.enabled(prefs));
        assertFalse(prefs.getBoolean("serviceConfigured", false));
    }

    @Test public void pausedReminderOpensEditableSettingsWithoutTurningItBackOn() {
        prefs.edit().putBoolean(ReminderService.CHOICE, true)
                .putStringSet(ReminderService.TARGETS, java.util.Set.of("test.feed"))
                .putInt(ReminderService.MINUTES, 5).apply();
        java.util.Map<String, ?> saved = prefs.getAll();
        try (var host = Robolectric.buildActivity(MainActivity.class).create()) {
            MainActivity home = host.get();
            assertNotNull(find(home.page, "自动提醒已暂停"));
            assertNull(find(home.page, "检查并恢复保护"));
            tap(home, "检查并恢复提醒");
            Intent edit = Shadows.shadowOf(home).getNextStartedActivity();
            assertEquals(SetupActivity.class.getName(), edit.getComponent().getClassName());
            assertTrue(edit.getBooleanExtra("reminder", false));
            try (var draft = Robolectric.buildActivity(SetupActivity.class, edit).create()) {
                SetupActivity setup = draft.get();
                assertTrue(find(setup.page, "只提醒").isSelected());
                assertTrue(find(setup.page, "5 分").isSelected());
                assertNotNull(find(setup.page, "开启自动提醒"));
                tap(setup, "标准");
                assertTrue(find(setup.page, "标准").isSelected());
                assertNotNull(find(setup.page, "开启保护"));
                assertNull(Shadows.shadowOf(setup).getNextStartedService());
            }
            assertNull(Shadows.shadowOf(home).getNextStartedService());
            assertEquals(saved, prefs.getAll());
        }
    }

    private Intent request() {
        return RestEntryActivity.intent(context).putExtra("requestToken", "pending");
    }

    private JSObject sample(long seconds) {
        return new JSObject().put("state", "RESTING").put("restSessionId", 71L)
                .put("restBeginRequestToken", "pending").put("restRequiredSeconds", 120)
                .put("restRemainingSeconds", seconds).put("restClockValid", true);
    }

    private void showRestProgress(MainActivity home, JSObject state) {
        showRestProgress(home, state, true, true, true);
    }

    private void showRestProgress(MainActivity home, JSObject state,
            boolean running, boolean usage, boolean overlay) {
        JSObject permissions = new JSObject().put("hasUsageStats", usage).put("hasOverlay", overlay);
        JSObject health = new JSObject().put("serviceRuntimeActive", running).put("permissions", permissions);
        ReflectionHelpers.callInstanceMethod(home, "showProgress",
                ReflectionHelpers.ClassParameter.from(JSObject.class, state),
                ReflectionHelpers.ClassParameter.from(JSObject.class, health));
    }

    @Test public void homeOnlyOffersConfirmationWhenTheGuideCanVerifyIt() {
        prefs.edit().putLong(FlowForegroundService.PREF_REST_SESSION_ID, 71L)
                .putString("blockState", "RESTING").putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", true).apply();
        try (var host = Robolectric.buildActivity(MainActivity.class).create()) {
            MainActivity home = host.get();
            for (int missing = 0; missing < 3; missing++) {
                showRestProgress(home, sample(0), missing != 0, missing != 1, missing != 2);
                assertNull(find(home.page, "去确认完成"));
                assertNotNull(find(home.page, "引导休息待核对"));
                assertNotNull(find(home.page, "查看引导休息"));
            }
            // A voluntary guide with protection paused needs usage access, not overlay permission.
            prefs.edit().putBoolean("monitoringEnabled", false).apply();
            showRestProgress(home, sample(0), true, true, false);
            assertNotNull(find(home.page, "去确认完成"));
            assertTrue(MainActivity.hasRest(prefs));
            assertFalse(MainActivity.wantsProtection(prefs));
        }
    }

    @Test public void homeDistinguishesAnActiveGuidedRestFromAnUnverifiedOrElapsedClock() {
        prefs.edit().putLong(FlowForegroundService.PREF_REST_SESSION_ID, 71L)
                .putString("blockState", "RESTING").apply();
        try (var host = Robolectric.buildActivity(MainActivity.class).create()) {
            MainActivity home = host.get();
            showRestProgress(home, sample(33));
            assertNotNull(find(home.page, "0:33"));
            assertNotNull(find(home.page, "继续引导休息"));
            showRestProgress(home, sample(0).put("restCancellationPending", true));
            assertNotNull(find(home.page, "查看引导休息"));
            assertNull(find(home.page, "去确认完成"));
            showRestProgress(home, sample(0));
            assertNotNull(find(home.page, "引导休息到时，待确认"));
            assertNull(find(home.page, "继续引导休息"));
            tap(home, "去确认完成");
            assertEquals(RestEntryActivity.class.getName(),
                    Shadows.shadowOf(home).getNextStartedActivity().getComponent().getClassName());
            assertNull(Shadows.shadowOf(home).getNextStartedService());
            assertTrue(MainActivity.hasRest(prefs));
        }
    }

    @Test public void restWaitsForTheMatchingTokenALiveOwnerAndCompleteTime() {
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create()) {
            RestEntryActivity rest = host.get();
            rest.render(sample(0).put("restBeginRequestToken", "old"), true, true, true);
            assertNull(find(rest.page, "确认完成，回到桌面"));
            rest.render(sample(91), true, true, true);
            assertNotNull(find(rest.page, "1:31"));
            assertNotNull(find(rest.page, "提前结束休息"));
            assertNotNull(find(rest.page, "返回首页，继续计时"));
            assertNull(find(rest.page, "确认完成，回到桌面"));
            tap(rest, "深呼吸");
            rest.render(sample(58), true, true, true);
            assertNotNull(find(rest.page, "0:58"));
            assertNotNull(find(rest.page, "慢慢吸气，再慢慢呼气"));
            tap(rest, "松肩颈");
            assertNotNull(find(rest.page, "让肩膀慢慢放松"));
            assertTrue(find(rest.page, "松肩颈").isSelected());
            rest.render(sample(0), false, true, true);
            assertNull(find(rest.page, "确认完成，回到桌面"));
            assertNull(find(rest.page, "返回首页，继续计时"));
            assertNotNull(find(rest.page, "返回首页"));
            rest.render(sample(0), true, false, true);
            assertNotNull(find(rest.page, "检查使用情况访问"));
            assertNull(find(rest.page, "确认完成，回到桌面"));
            rest.render(sample(0), true, true, false);
            assertNotNull(find(rest.page, "检查悬浮窗权限"));
            assertNull(find(rest.page, "确认完成，回到桌面"));
            rest.render(sample(0).put("restClockValid", false), true, true, true);
            assertNull(find(rest.page, "确认完成，回到桌面"));
            rest.render(sample(0).put("restCancellationPending", true), true, true, true);
            assertNull(find(rest.page, "确认完成，回到桌面"));
            rest.render(sample(0), true, true, true);
            assertNotNull(find(rest.page, "确认完成，回到桌面"));
            assertNull(find(rest.page, "深呼吸"));
            assertNull(find(rest.page, "提前结束休息"));
            assertNull(find(rest.page, "返回首页，继续计时"));
            assertNull(find(rest.page, "结束本次休息"));
            assertNull(find(rest.page, "返回首页"));
            assertNotNull(find(rest.page, "2 分钟到了"));
            assertFalse(prefs.contains("graceUntil"));
        }
    }

    @Test public void unverifiedCompletionCanRetryOrEndWithoutGettingAccess() {
        Bundle saved = new Bundle();
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create()) {
            RestEntryActivity rest = host.get();
            rest.render(sample(0), true, true, true);
            assertNull(find(rest.page, "结束本次休息"));
            ReflectionHelpers.callInstanceMethod(rest, "retry",
                    ReflectionHelpers.ClassParameter.from(String.class,
                            RestCompletionIntegrityGate.RETRYABLE_MESSAGE));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            rest.render(sample(0), true, true, true);
            assertNotNull(find(rest.page, "确认完成，回到桌面"));
            assertNotNull(find(rest.page, "结束本次休息"));
            assertNotNull(find(rest.page, "返回首页"));
            rest.onSaveInstanceState(saved);
        }
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create(saved)) {
            RestEntryActivity rest = host.get();
            rest.render(sample(0), true, true, true);
            assertNotNull(find(rest.page, "结束本次休息"));
            rest.render(sample(0).put("restCancellationPending", true), true, true, true);
            assertNull(find(rest.page, "结束本次休息"));
            assertNull(find(rest.page, "确认完成，回到桌面"));
            assertFalse(prefs.contains("graceUntil"));
        }
    }

    @Test public void staleConfirmationCannotConsumeANewerSessionAndResultSurvivesRecreation() {
        prefs.edit().putLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 71L).commit();
        Bundle saved = new Bundle();
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create()) {
            RestEntryActivity rest = host.get();
            rest.render(sample(1), true, true, true);
            rest.render(sample(0).put("restSessionId", 72L)
                    .put("interruptedRestSessionId", 71L), true, true, true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNotNull(find(rest.page, "本次休息中断了"));
            assertNotNull(find(rest.page, "返回首页"));
            assertNull(find(rest.page, "返回首页，继续计时"));
            assertNull(find(rest.page, "确认完成，回到桌面"));
            assertNull(find(rest.page, "结束本次休息"));
            assertNull(find(rest.page, "看远处"));
            rest.onSaveInstanceState(saved);
            assertFalse(prefs.contains(FlowServiceStateStore.PREF_INTERRUPTION_NOTICE_SEEN));
        }
        try (var next = Robolectric.buildActivity(RestEntryActivity.class, request()).create(saved)) {
            assertNotNull(find(next.get().page, "本次休息中断了"));
            tap(next.get(), "返回首页");
            assertEquals(71L, prefs.getLong(FlowServiceStateStore.PREF_INTERRUPTION_NOTICE_SEEN, 0L));
            assertNull(Shadows.shadowOf(next.get()).getNextStartedService());
        }
        assertFalse(prefs.contains("graceUntil"));
    }

    @Test public void pausedProtectionWaitsForExistingAccessBeforeOfferingGuidedRest() {
        android.provider.Settings.Global.putInt(context.getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, 3);
        SharedPreferences.Editor saved = prefs.edit().putBoolean("serviceConfigured", true)
                .putBoolean("monitoringEnabled", false).putInt("restDuration", 120)
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, java.util.Set.of("test.feed"))
                .putString("blockState", "GRACE").putLong("graceUntil", System.currentTimeMillis() + 60000L);
        new AccessWindowClock(android.os.SystemClock.elapsedRealtime(), 3, 60000L, 216L).write(saved);
        saved.apply();
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = host.get();
            assertNull(find(home.page, "引导休息 2 分钟"));
            assertNotNull(find(home.page, "访问时间结束后可再开始引导休息。"));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(62));
            assertNotNull(find(home.page, "引导休息 2 分钟"));
            assertNotNull(find(home.page, "自由休息 2 分钟"));
            assertNotNull(find(home.page, "检查并恢复保护"));
            assertNull(find(home.page, "访问时间结束后可再开始引导休息。"));
            assertNull(Shadows.shadowOf(home).getNextStartedService());
        }
    }

    @Test public void returningToTheSameRestKeepsTheExerciseButANewRestStartsFresh() {
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create()) {
            RestEntryActivity rest = host.get();
            rest.render(sample(80).put("restSessionId", 217L), true, true, true);
            tap(rest, "深呼吸");
            tap(rest, "返回首页，继续计时");
        }
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create()) {
            RestEntryActivity rest = host.get();
            rest.render(sample(64).put("restSessionId", 217L), true, true, true);
            assertNotNull(find(rest.page, "慢慢吸气，再慢慢呼气"));
            assertTrue(find(rest.page, "深呼吸").isSelected());
        }
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create()) {
            RestEntryActivity rest = host.get();
            rest.render(sample(90).put("restSessionId", 218L), true, true, true);
            assertNotNull(find(rest.page, "把目光放远一点"));
            assertTrue(find(rest.page, "看远处").isSelected());
        }
    }

    @Test public void restBackGoesHomeWithoutIssuingAnAccessOrCancellationRequest() {
        try (var host = Robolectric.buildActivity(RestEntryActivity.class, request()).create()) {
            RestEntryActivity rest = host.get();
            rest.render(sample(16), true, true, true);
            tap(rest, "返回首页，继续计时");
            assertEquals(MainActivity.class.getName(),
                    Shadows.shadowOf(rest).getNextStartedActivity().getComponent().getClassName());
            assertNull(Shadows.shadowOf(rest).getNextStartedService());
        }
        assertFalse(prefs.contains("graceUntil"));
    }

    @Test public void dailyHistoryUsesSecondsBeforeRoundingAndDoesNotOverstateSmallAmounts() {
        assertEquals("0 秒", HistoryActivity.duration(0));
        assertEquals("59 秒", HistoryActivity.duration(59));
        assertEquals("1 分钟", HistoryActivity.duration(61));
        assertEquals("1 小时", HistoryActivity.duration(3600));
        assertEquals("2 小时 5 分", HistoryActivity.duration(7500));
    }
}
