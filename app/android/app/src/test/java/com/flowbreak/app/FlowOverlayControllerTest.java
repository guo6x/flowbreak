package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;
import androidx.test.core.app.ApplicationProvider;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowSettings;

@RunWith(RobolectricTestRunner.class)
public class FlowOverlayControllerTest {
    private static final long NOW = 10_000_000L;

    @Test public void remainingAboveTwoMinutesReturnsNull() {
        // 剩余大于 2 分钟不显示
        assertNull(FlowOverlayController.formatGraceCountdown(NOW + 120_001L, NOW));
        assertNull(FlowOverlayController.formatGraceCountdown(NOW + 180_000L, NOW));
    }

    @Test public void exactlyTwoMinutesShowsCountdown() {
        // 恰好 2 分钟（120_000ms）显示
        // ceil(120000/1000) = 120 秒 = 2:00
        String result = FlowOverlayController.formatGraceCountdown(NOW + 120_000L, NOW);
        assertEquals("2:00 后恢复限额", result);
    }

    @Test public void oneMinuteFiveSecondsFormat() {
        // 65_000ms = 1 分 5 秒
        // ceil(65000/1000) = 65 秒 = 1:05
        String result = FlowOverlayController.formatGraceCountdown(NOW + 65_000L, NOW);
        assertEquals("1:05 后恢复限额", result);
    }

    @Test public void sixtyFiveThousandOneMillisecondsUsesCeil() {
        // 65_001ms → ceil(65.001) = 66 秒 = 1:06
        // 验证 Math.ceil 语义
        String result = FlowOverlayController.formatGraceCountdown(NOW + 65_001L, NOW);
        assertEquals("1:06 后恢复限额", result);
    }

    @Test public void belowOneMinuteFormat() {
        // 30_000ms = 30 秒 = 0:30
        String result = FlowOverlayController.formatGraceCountdown(NOW + 30_000L, NOW);
        assertEquals("0:30 后恢复限额", result);
    }

    @Test public void oneSecondRemaining() {
        // 1_000ms = 1 秒 = 0:01
        String result = FlowOverlayController.formatGraceCountdown(NOW + 1_000L, NOW);
        assertEquals("0:01 后恢复限额", result);
    }

    @Test public void fiveHundredMillisecondsCeilsToOneSecond() {
        // 500ms → ceil(0.5) = 1 秒 = 0:01
        String result = FlowOverlayController.formatGraceCountdown(NOW + 500L, NOW);
        assertEquals("0:01 后恢复限额", result);
    }

    @Test public void expiredReturnsNull() {
        // 已到期（remaining=0 或负值）不显示
        assertNull(FlowOverlayController.formatGraceCountdown(NOW, NOW));
        assertNull(FlowOverlayController.formatGraceCountdown(NOW - 1_000L, NOW));
        assertNull(FlowOverlayController.formatGraceCountdown(NOW - 100_000L, NOW));
    }

    @Test public void oneMillisecondRemainingCeilsToOneSecond() {
        // 1ms → ceil(0.001) = 1 秒 = 0:01
        String result = FlowOverlayController.formatGraceCountdown(NOW + 1L, NOW);
        assertEquals("0:01 后恢复限额", result);
    }

    @Test public void oneMinuteExactlyShowsOneMinuteZeroSeconds() {
        // 60_000ms = 60 秒 = 1:00
        String result = FlowOverlayController.formatGraceCountdown(NOW + 60_000L, NOW);
        assertEquals("1:00 后恢复限额", result);
    }

    @Test public void fiftyNineThousandMillisecondsShowsFiftyNineSeconds() {
        // 59_000ms = 59 秒 = 0:59
        String result = FlowOverlayController.formatGraceCountdown(NOW + 59_000L, NOW);
        assertEquals("0:59 后恢复限额", result);
    }

    @Test public void pendingOverlayShowIsInvalidatedByDismiss() {
        FlowOverlayController.GenerationGate gate = new FlowOverlayController.GenerationGate();

        long pendingShow = gate.issue();
        assertTrue(gate.isCurrent(pendingShow));

        // Models dismiss* running before the Handler executes the queued show.
        gate.invalidate();
        assertFalse(gate.isCurrent(pendingShow));
    }

    @Test public void newerOverlayShowSupersedesOlderPendingShow() {
        FlowOverlayController.GenerationGate gate = new FlowOverlayController.GenerationGate();

        long firstShow = gate.issue();
        long replacementShow = gate.issue();

        assertFalse(gate.isCurrent(firstShow));
        assertTrue(gate.isCurrent(replacementShow));
    }

    @Test public void clearCallbacksInvalidationLeavesNoPendingGeneration() {
        FlowOverlayController.GenerationGate blocker = new FlowOverlayController.GenerationGate();
        FlowOverlayController.GenerationGate warning = new FlowOverlayController.GenerationGate();
        FlowOverlayController.GenerationGate grace = new FlowOverlayController.GenerationGate();

        long blockerShow = blocker.issue();
        long warningShow = warning.issue();
        long graceShow = grace.issue();
        blocker.invalidate();
        warning.invalidate();
        grace.invalidate();

        assertFalse(blocker.isCurrent(blockerShow));
        assertFalse(warning.isCurrent(warningShow));
        assertFalse(grace.isCurrent(graceShow));
    }

    @Test public void countdownStaysClearOfBottomControlsAndExpiresBetweenMonitorTicks() throws Exception {
        FlowOverlayController controller = createOverlayController();
        org.robolectric.shadows.ShadowLooper main = Shadows.shadowOf(Looper.getMainLooper());
        long now = System.currentTimeMillis();
        controller.showGraceCountdown(now + 2_400L, now);
        main.idle();
        View pill = (View) getField(controller, "graceCountdownBar");
        assertNotNull(pill);
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) pill.getLayoutParams();
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, layout.width);
        assertEquals(Gravity.TOP, layout.gravity & Gravity.VERTICAL_GRAVITY_MASK);
        assertTrue((layout.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0);
        assertEquals("0:03 后恢复限额", ((TextView) pill).getText().toString());
        main.idleFor(500L, TimeUnit.MILLISECONDS);
        assertEquals("0:02 后恢复限额", ((TextView) pill).getText().toString());
        main.idleFor(2L, TimeUnit.SECONDS);
        assertNull("do not wait for another service sample", getField(controller, "graceCountdownBar"));
        assertFalse(pill.isAttachedToWindow());
    }

    @Test public void countdownIgnoresQueuedAndPreviousWindowUpdates() throws Exception {
        FlowOverlayController controller = createOverlayController();
        org.robolectric.shadows.ShadowLooper main = Shadows.shadowOf(Looper.getMainLooper());
        long now = System.currentTimeMillis();
        controller.showGraceCountdown(now + 2_000L, now);
        controller.dismissGraceCountdown();
        main.idle();
        assertNull(getField(controller, "graceCountdownBar"));
        controller.showGraceCountdown(now + 2_000L, now);
        main.idle();
        View old = (View) getField(controller, "graceCountdownBar");
        controller.showGraceCountdown(now + 70_000L, now);
        // Delay the main thread itself, so callbacks must catch up to the
        // actual deadline instead of applying a single tick on resume.
        main.idle();
        ShadowSystemClock.advanceBy(3_000L, TimeUnit.MILLISECONDS);
        main.idle();
        View current = (View) getField(controller, "graceCountdownBar");
        assertNotNull(current);
        assertFalse(old.isAttachedToWindow());
        assertEquals("1:07 后恢复限额", ((TextView) current).getText().toString());
        controller.dismissAll();
        main.idleFor(2L, TimeUnit.SECONDS);
        assertNull(getField(controller, "graceCountdownBar"));
    }

    @Test public void queuedCountdownIsNotShownAfterDeadline() throws Exception {
        FlowOverlayController controller = createOverlayController();
        long now = System.currentTimeMillis();
        controller.showGraceCountdown(now + 750L, now);
        ShadowSystemClock.advanceBy(1_000L, TimeUnit.MILLISECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(getField(controller, "graceCountdownBar"));
    }

    @Test public void stagesHaveDistinctTouchAndAccessibilityBehavior() throws Exception {
        FlowOverlayController controller = createOverlayController();
        org.robolectric.shadows.ShadowLooper main = Shadows.shadowOf(Looper.getMainLooper());
        controller.showWarningBar(1, 240_000L, 5);
        main.idle();
        View first = (View) getField(controller, "warningBar");
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) first.getLayoutParams();
        assertEquals(Gravity.TOP, layout.gravity & Gravity.VERTICAL_GRAVITY_MASK);
        assertTrue((layout.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0);
        assertTrue(layout.alpha <= 0.8f);
        assertEquals("已用 4 分钟 · 还有 1 分钟", ((TimeHintView) first).label.getText().toString());
        controller.showWarningBar(2, 300_000L, 5);
        main.idle();
        assertFalse(first.isAttachedToWindow());
        ChoicePromptView choice = (ChoicePromptView) getField(controller, "warningBar");
        layout = (WindowManager.LayoutParams) choice.getLayoutParams();
        assertEquals(Gravity.BOTTOM, layout.gravity & Gravity.VERTICAL_GRAVITY_MASK);
        assertTrue((layout.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0);
        assertTrue((layout.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0);
        assertTrue((layout.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
        assertTrue(layout.width > 0 && layout.width < first.getResources().getDisplayMetrics().widthPixels);
        assertEquals("用最后 1 分钟收尾", choice.finish.getText().toString());
        assertTrue(choice.rest.getText().toString().startsWith("现在休息 "));
        controller.showWarningBar(2, 315_000L, 5);
        main.idle();
        assertEquals("用最后 45 秒收尾", choice.finish.getText().toString());
        assertTrue(choice.finish.performClick());
        main.idle();
        assertFalse(choice.isAttachedToWindow());
        controller.showWarningBar(2, 316_000L, 5);
        main.idle();
        assertNull(getField(controller, "warningBar"));
        // A removed card cannot reopen a session or cancel another one.
        choice.rest.performClick();
        assertEquals(0, restRequests);
    }

    @Test public void earlyRestTapIsSingleUseAndDismissedRoundStaysQuiet() throws Exception {
        FlowOverlayController controller = createOverlayController();
        org.robolectric.shadows.ShadowLooper main = Shadows.shadowOf(Looper.getMainLooper());
        controller.showWarningBar(2, 300_000L, 5, "round", 120);
        main.idle();
        ChoicePromptView choice = (ChoicePromptView) getField(controller, "warningBar");
        assertEquals("现在休息 2 分钟", choice.rest.getText());
        choice.rest.performClick();
        choice.rest.performClick();
        main.idle();
        assertEquals(1, restRequests);
        controller.dismissAll();
        controller.showWarningBar(2, 325_000L, 5, "round", 120);
        main.idle();
        assertNull(getField(controller, "warningBar"));
        controller.showWarningBar(2, 300_000L, 5, "new", 120);
        main.idle();
        assertNotNull(getField(controller, "warningBar"));
        choice.finish.performClick();
        assertNotNull(getField(controller, "warningBar"));
        controller.dismissAll();
        main.idle();
    }

    @Test public void timeCueDoesNotNeedWindowFocus() {
        Context context = ApplicationProvider.getApplicationContext();
        TimeHintView view = new TimeHintView(context, "已用 4 分钟", 400);
        WindowManager wm = context.getSystemService(WindowManager.class);
        WindowManager.LayoutParams attributes = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                android.graphics.PixelFormat.TRANSLUCENT);
        attributes.alpha = .76f;
        wm.addView(view, attributes);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse(view.hasWindowFocus());
        wm.removeView(view);
    }

    private int restRequests;

    @Test public void stageReminderIsBriefAndDoesNotReopenOnEveryTick() throws Exception {
        FlowOverlayController controller = createOverlayController();
        org.robolectric.shadows.ShadowLooper main = Shadows.shadowOf(Looper.getMainLooper());
        controller.showWarningBar(1, 240_000L, 5);
        main.idle();
        View first = (View) getField(controller, "warningBar");
        assertNotNull(first);
        assertTrue(controller.isStageVisible(BlockStateMachine.State.PERCEPTION));
        assertFalse(controller.isStageVisible(BlockStateMachine.State.COGNITION));
        int screenWidth = first.getResources().getDisplayMetrics().widthPixels;
        int max = ((TimeHintView) first).label.getMaxWidth();
        assertTrue(max > 0 && max < screenWidth);
        main.idleFor(7, TimeUnit.SECONDS);
        assertNull(getField(controller, "warningBar"));
        assertFalse(controller.isStageVisible(BlockStateMachine.State.PERCEPTION));
        controller.showWarningBar(1, 250_000L, 5);
        main.idle();
        assertNull("same stage should stay quiet", getField(controller, "warningBar"));
        controller.showWarningBar(2, 300_000L, 5);
        main.idle();
        assertNotNull(getField(controller, "warningBar"));
        main.idleFor(4, TimeUnit.SECONDS);
        controller.dismissAll();
        controller.showWarningBar(2, 309_000L, 5);
        main.idleFor(3, TimeUnit.SECONDS);
        assertNotNull("the old timer must not dismiss a new bar", getField(controller, "warningBar"));
        controller.dismissAll();
        main.idle();
    }

    @Test public void onlyVisibleOverlaySuppressesDuplicateHeadsUp() {
        android.app.Application app = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        android.app.NotificationManager manager = app.getSystemService(android.app.NotificationManager.class);
        FlowNotificationController notifications = new FlowNotificationController(app);
        notifications.createChannels();
        notifications.alert("准备休息", "即将到限", false, true);
        android.app.Notification shown = Shadows.shadowOf(manager)
                .getNotification(FlowNotificationController.ALERT_NOTIFICATION_ID);
        assertEquals(R.drawable.ic_stat_flowbreak, shown.getSmallIcon().getResId());
        assertEquals(android.app.Notification.PRIORITY_LOW, shown.priority);
        assertEquals(FlowNotificationController.CHANNEL_SERVICE, shown.getChannelId());
        assertEquals(android.app.NotificationManager.IMPORTANCE_LOW,
                manager.getNotificationChannel(shown.getChannelId()).getImportance());
        notifications.alert("应用已暂停", "请先休息", true, false);
        android.app.Notification fallback = Shadows.shadowOf(manager)
                .getNotification(FlowNotificationController.ALERT_NOTIFICATION_ID);
        assertEquals(android.app.Notification.PRIORITY_HIGH, fallback.priority);
        assertEquals(FlowNotificationController.CHANNEL_ALERT, fallback.getChannelId());
        assertEquals(android.app.NotificationManager.IMPORTANCE_HIGH,
                manager.getNotificationChannel(fallback.getChannelId()).getImportance());
    }

    @Test public void trayActionRespectsBothTheAlertAndStatusChannels() {
        android.app.Application app = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        android.app.NotificationManager manager = app.getSystemService(android.app.NotificationManager.class);
        FlowNotificationController notifications = new FlowNotificationController(app);
        notifications.createChannels();
        assertTrue(notifications.prompt("已用 4 分钟", "还有 1 分钟", true, "round", 120));
        android.app.Notification note = Shadows.shadowOf(manager)
                .getNotification(FlowNotificationController.ALERT_NOTIFICATION_ID);
        assertEquals(1, note.actions.length);
        assertEquals(FlowNotificationController.CHANNEL_SERVICE, note.getChannelId());
        notifications.clearPrompt();
        manager.deleteNotificationChannel(FlowNotificationController.CHANNEL_SERVICE);
        assertFalse(notifications.prompt("提醒", "可休息", true, "round", 120));
        assertTrue(notifications.prompt("提醒", "可休息", false, "round", 120));
        notifications.createChannels();
        manager.deleteNotificationChannel(FlowNotificationController.CHANNEL_ALERT);
        assertFalse(notifications.prompt("提醒", "可休息", true, "round", 120));
        assertFalse(notifications.prompt("提醒", "可休息", false, "round", 120));
    }

    private FlowOverlayController createOverlayController() {
        Context context = ApplicationProvider.getApplicationContext();
        ShadowSettings.setCanDrawOverlays(true);
        return new FlowOverlayController(
                context,
                (WindowManager) context.getSystemService(Context.WINDOW_SERVICE),
                new Handler(Looper.getMainLooper()),
                new FlowOverlayController.Callbacks() {
                    @Override public void onStartRest() { }
                    @Override public void onEarlyRest(String key) { restRequests++; }
                    @Override public void onEmergencyLongPress(
                            FlowOverlayController.EmergencyUnlockCompletion completion
                    ) { completion.onComplete(false); }
                    @Override public void onEmergencyExhausted() { }
                    @Override public long currentSessionMs() { return 0L; }
                    @Override public int currentLimitMinutes() { return 25; }
                    @Override public boolean allowEmergencyUnlock() { return false; }
                }
        );
    }

    @Test public void existingBlockerRefreshesEmergencyActionWhenPreferenceChanges()
            throws Exception {
        FlowOverlayController controller = createOverlayController();

        controller.showBlocker("tv.example", 60_000L, false);
        assertFalse(controller.isBlockerAttached());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(controller.isBlockerAttached());
        TextView emergencyAction = emergencyAction(controller);
        assertNotNull(emergencyAction);
        assertEquals(View.GONE, emergencyAction.getVisibility());

        controller.showBlocker("tv.example", 60_000L, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.VISIBLE, emergencyAction.getVisibility());

        controller.showBlocker("tv.example", 60_000L, false);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.GONE, emergencyAction.getVisibility());
        controller.dismissBlocker();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse(controller.isBlockerAttached());
    }

    @Test public void emergencyOverlayWaitsForTheActualUnlockResult() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        ShadowSettings.setCanDrawOverlays(true);
        AtomicReference<FlowOverlayController.EmergencyUnlockCompletion> pending =
                new AtomicReference<>();
        AtomicInteger exhausted = new AtomicInteger();
        FlowOverlayController controller = new FlowOverlayController(
                context,
                (WindowManager) context.getSystemService(Context.WINDOW_SERVICE),
                new Handler(Looper.getMainLooper()),
                new FlowOverlayController.Callbacks() {
                    @Override public void onStartRest() { }
                    @Override public void onEmergencyLongPress(
                            FlowOverlayController.EmergencyUnlockCompletion completion
                    ) { pending.set(completion); }
                    @Override public void onEmergencyExhausted() { exhausted.incrementAndGet(); }
                    @Override public long currentSessionMs() { return 0L; }
                    @Override public int currentLimitMinutes() { return 25; }
                    @Override public boolean allowEmergencyUnlock() { return true; }
                }
        );

        controller.showBlocker("tv.example", 60_000L, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        TextView action = emergencyAction(controller);
        MotionEvent down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 0f, 0f, 0);
        try {
            assertTrue(action.dispatchTouchEvent(down));
        } finally {
            down.recycle();
        }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(10L, TimeUnit.SECONDS);

        assertNotNull("long press should submit an asynchronous unlock request", pending.get());
        assertEquals("a pending request must not be reported as exhausted", 0, exhausted.get());
        assertNotNull("the blocker stays visible until the service confirms success",
                getField(controller, "blockerView"));

        pending.get().onComplete(false);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, exhausted.get());
        assertNotNull("failed confirmation must not dismiss the blocker",
                getField(controller, "blockerView"));
        controller.dismissBlocker();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void lateEmergencyResultCannotAffectAReplacementBlocker() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        ShadowSettings.setCanDrawOverlays(true);

        for (boolean staleResult : new boolean[]{true, false}) {
            AtomicReference<FlowOverlayController.EmergencyUnlockCompletion> firstRequest =
                    new AtomicReference<>();
            AtomicReference<FlowOverlayController.EmergencyUnlockCompletion> secondRequest =
                    new AtomicReference<>();
            AtomicInteger requestCount = new AtomicInteger();
            AtomicInteger exhausted = new AtomicInteger();
            FlowOverlayController controller = new FlowOverlayController(
                    context,
                    (WindowManager) context.getSystemService(Context.WINDOW_SERVICE),
                    new Handler(Looper.getMainLooper()),
                    new FlowOverlayController.Callbacks() {
                        @Override public void onStartRest() { }
                        @Override public void onEmergencyLongPress(
                                FlowOverlayController.EmergencyUnlockCompletion completion
                        ) {
                            if (requestCount.incrementAndGet() == 1) {
                                firstRequest.set(completion);
                            } else {
                                secondRequest.set(completion);
                            }
                        }
                        @Override public void onEmergencyExhausted() {
                            exhausted.incrementAndGet();
                        }
                        @Override public long currentSessionMs() { return 0L; }
                        @Override public int currentLimitMinutes() { return 25; }
                        @Override public boolean allowEmergencyUnlock() { return true; }
                    }
            );

            controller.showBlocker("tv.example", 60_000L, true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            longPressEmergencyAction(controller);
            assertNotNull(firstRequest.get());

            controller.dismissBlocker();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            controller.showBlocker("tv.example", 60_000L, true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Object replacementBlocker = getField(controller, "blockerView");
            longPressEmergencyAction(controller);
            assertNotNull(secondRequest.get());

            firstRequest.get().onComplete(staleResult);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals("the replacement blocker must ignore the old result",
                    replacementBlocker, getField(controller, "blockerView"));
            assertEquals("the old failure must not clear the new pending request", 0,
                    exhausted.get());

            secondRequest.get().onComplete(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNull("only the replacement request may dismiss its blocker",
                    getField(controller, "blockerView"));
        }
    }

    private static void longPressEmergencyAction(FlowOverlayController controller) throws Exception {
        TextView action = emergencyAction(controller);
        MotionEvent down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 0f, 0f, 0);
        try {
            assertTrue(action.dispatchTouchEvent(down));
        } finally {
            down.recycle();
        }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(10L, TimeUnit.SECONDS);
    }

    private static TextView emergencyAction(FlowOverlayController controller) throws Exception {
        java.lang.reflect.Field field = FlowOverlayController.class.getDeclaredField(
                "blockerEmergencyAction"
        );
        field.setAccessible(true);
        return (TextView) field.get(controller);
    }

    private static Object getField(Object target, String name) throws Exception {
        java.lang.reflect.Field field = FlowOverlayController.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
