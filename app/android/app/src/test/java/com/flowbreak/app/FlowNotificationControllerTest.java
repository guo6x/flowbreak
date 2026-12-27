package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class FlowNotificationControllerTest {
    private static final long NOW = 10_000_000L;

    private static FlowNotificationController.State state(
            BlockStateMachine.State machineState,
            long sessionMs,
            long graceUntil,
            int limitMinutes,
            boolean targetAppsEmpty
    ) {
        return new FlowNotificationController.State(
                machineState, sessionMs, graceUntil, limitMinutes, targetAppsEmpty, true, false
        );
    }

    @Test public void idleTicksReuseOnlyVisuallyIdenticalNotifications() {
        String first = FlowNotificationController.visibleState(state(BlockStateMachine.State.IDLE, 0, 0, 25, false), NOW);
        assertEquals(first, FlowNotificationController.visibleState(
                state(BlockStateMachine.State.IDLE, 2000, 0, 25, false), NOW + 2000));
        org.junit.Assert.assertNotEquals(first, FlowNotificationController.visibleState(
                state(BlockStateMachine.State.IDLE, 16000, 0, 25, false), NOW + 16000));
        FlowNotificationController.State grace = state(BlockStateMachine.State.GRACE, 0, NOW + 5000, 25, false);
        org.junit.Assert.assertNotEquals(FlowNotificationController.visibleState(grace, NOW),
                FlowNotificationController.visibleState(grace, NOW + 2000));
    }

    @Test public void nullMachineStateShowsMonitoringHint() {
        // 初次提升为前台服务时，还没有加载本次运行的配置。
        FlowNotificationController.State s = state(null, 0L, 0L, 25, false);
        assertEquals("正在读取本机设置…",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void idleWithRemainingMinutesShowsProgress() {
        FlowNotificationController.State s = state(
                BlockStateMachine.State.IDLE, 10 * 60_000L, 0L, 25, false
        );
        assertEquals("连续使用 10/25 分钟 · 还剩 15 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void idleAtLimitDropsRemainingSuffix() {
        // 已用满：remainMin=0，不显示"还剩"
        FlowNotificationController.State s = state(
                BlockStateMachine.State.IDLE, 25 * 60_000L, 0L, 25, false
        );
        assertEquals("连续使用 25/25 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void blockedShowsPausedText() {
        FlowNotificationController.State s = state(
                BlockStateMachine.State.BLOCKED, 30 * 60_000L, 0L, 25, false
        );
        assertEquals("已暂停 · 完成休息可解锁 10 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void restingShowsRestingText() {
        FlowNotificationController.State s = state(
                BlockStateMachine.State.RESTING, 0L, 0L, 25, false
        );
        assertEquals("休息中 · 完成后解锁 10 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void graceRoundsUpAtTheSecondBoundary() {
        FlowNotificationController.State s = state(
                BlockStateMachine.State.GRACE, 0L, NOW + 125_999L, 25, false
        );
        assertEquals("访问窗口 · 还剩 2:06",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void graceBelowOneMinuteStillShowsSeconds() {
        FlowNotificationController.State s = state(
                BlockStateMachine.State.GRACE, 0L, NOW + 30_000L, 25, false
        );
        assertEquals("访问窗口 · 还剩 0:30",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void negativeRemainingClampedToZero() {
        // sessionMs 超过 limit 导致 remainMin 为负，应归零显示
        FlowNotificationController.State s = state(
                BlockStateMachine.State.IDLE, 30 * 60_000L, 0L, 25, false
        );
        // 30 - 25 = 5 分钟已超，但 remainMin 被 Math.max(0, ...) 归零，所以不显示"还剩"
        assertEquals("连续使用 30/25 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void limitBoundaryAtOneMinute() {
        // limitMinutes=1, sessionMs=0：还剩 1 分钟
        FlowNotificationController.State s = state(
                BlockStateMachine.State.IDLE, 0L, 0L, 1, false
        );
        assertEquals("连续使用 0/1 分钟 · 还剩 1 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void expiredWindowDoesNotPromiseAccess() {
        FlowNotificationController.State s = state(
                BlockStateMachine.State.GRACE, 0L, NOW - 1_000L, 25, false
        );
        assertEquals("访问窗口已结束",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void perceptionShowsRemainingMinutes() {
        // PERCEPTION 状态（80%）应显示剩余分钟
        FlowNotificationController.State s = state(
                BlockStateMachine.State.PERCEPTION, 20 * 60_000L, 0L, 25, false
        );
        assertEquals("连续使用 20/25 分钟 · 还剩 5 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void cognitionShowsRemainingMinutes() {
        // COGNITION 状态（100%）应显示"已用满"格式
        FlowNotificationController.State s = state(
                BlockStateMachine.State.COGNITION, 25 * 60_000L, 0L, 25, false
        );
        assertEquals("连续使用 25/25 分钟",
                FlowNotificationController.formatServiceContent(s, NOW));
    }

    @Test public void manualRestAndPausedGraceNeverClaimMonitoringOrShowUsageProgress() {
        FlowNotificationController.State rest = new FlowNotificationController.State(
                BlockStateMachine.State.RESTING, 30_000L, 0L, 25, true, false, false);
        assertEquals("FlowBreak · 正在休息", FlowNotificationController.formatTitle(rest));
        assertEquals("保护已暂停 · 本次休息仍在计时", FlowNotificationController.formatServiceContent(rest, NOW));
        assertEquals(false, rest.showProgress());
        FlowNotificationController.State grace = new FlowNotificationController.State(
                BlockStateMachine.State.GRACE, 0L, NOW + 8_500L, 25, false, false, false);
        assertEquals("FlowBreak · 保护已暂停", FlowNotificationController.formatTitle(grace));
        assertEquals("访问窗口 · 还剩 0:09", FlowNotificationController.formatServiceContent(grace, NOW));
        assertEquals(false, grace.showProgress());
    }

    @Test public void noTargetsAndIntegrityFailuresHideProgress() {
        FlowNotificationController.State empty = state(BlockStateMachine.State.IDLE, 3000L, 0L, 5, true);
        assertEquals("FlowBreak · 未选择应用", FlowNotificationController.formatTitle(empty));
        assertEquals(false, empty.showProgress());
        FlowNotificationController.State failed = new FlowNotificationController.State(
                BlockStateMachine.State.IDLE, 30_000L, 0L, 25, false, true, true);
        assertEquals("FlowBreak · 保护待确认", FlowNotificationController.formatTitle(failed));
        assertEquals(false, failed.showProgress());
        assertEquals(true, state(BlockStateMachine.State.IDLE, 15000L, 0L, 25, false).showProgress());
    }
}
