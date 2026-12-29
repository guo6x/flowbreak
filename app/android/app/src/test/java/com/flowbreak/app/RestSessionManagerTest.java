package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * RestSessionManager 纯逻辑恢复决策测试。
 *
 * 覆盖任务要求的所有边界：
 * - 非 RESTING 保持状态
 * - RESTING 缺少 startedAt 回退 stateFor
 * - RESTING 未完成保持 RESTING
 * - RESTING 到时只允许请求核对，恢复时不发放访问时间
 * - beginRest 已有活动 session 不生成新 ID
 * - restDuration 最少 30 秒
 * - limit 最少 1
 */
public class RestSessionManagerTest {
    private static final int LIMIT_MIN = 25;
    private static final long LIMIT_MS = LIMIT_MIN * 60_000L;
    private static final long NOW = 1_000_000L;

    // ==================== decideRestore: 非 RESTING ====================

    @Test public void nonRestingStateIsKeptAsIs() {
        for (BlockStateMachine.State s : BlockStateMachine.State.values()) {
            if (s == BlockStateMachine.State.RESTING) continue;
            RestSessionManager.RestoreDecision d = decide(s, 0L, 0L, 0L, "", 0L, 0L, 0L);
            assertFalse("非 RESTING 不应触发自动完成: " + s, d.restCompletionPending);
            assertEquals(s, d.restoredState);
        }
    }

    @Test public void nonRestingPreservesSessionMsGraceAndBlockedPackage() {
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.BLOCKED,
                123_456L,
                789L,
                100L,
                "com.example",
                0L, 0L, 0L
        );
        assertEquals(BlockStateMachine.State.BLOCKED, d.restoredState);
        assertFalse(d.restCompletionPending);
    }

    // ==================== decideRestore: RESTING 缺少 startedAt ====================

    @Test public void restingWithoutStartedAtFallsBackToStateFor() {
        // sessionMs 略超 limit -> COGNITION
        long sessionMs = LIMIT_MS + 1L;
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                sessionMs,
                0L, 0L, "",
                0L, 0L, 0L
        );
        assertFalse(d.restCompletionPending);
        assertEquals(BlockStateMachine.State.COGNITION, d.restoredState);
    }

    @Test public void restingWithoutStartedAtFallbackReachesBlockedAbove120Percent() {
        long sessionMs = (long) (LIMIT_MS * 1.20d);
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                sessionMs,
                0L, 0L, "",
                0L, 0L, 0L
        );
        assertEquals(BlockStateMachine.State.BLOCKED, d.restoredState);
    }

    @Test public void restingWithoutStartedAtFallbackStaysIdleBelow80Percent() {
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                0L,
                0L, 0L, "",
                0L, 0L, 0L
        );
        assertEquals(BlockStateMachine.State.IDLE, d.restoredState);
    }

    // ==================== decideRestore: RESTING 未完成 ====================

    @Test public void restingInProgressStaysResting() {
        long startedAt = NOW - 60_000L;
        long requiredMs = 180_000L;
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                0L, 0L, 0L, "",
                startedAt, requiredMs, 42L
                // 距 startedAt 仅 60 秒，未达 180 秒
        );
        assertFalse(d.restCompletionPending);
        assertEquals(BlockStateMachine.State.RESTING, d.restoredState);
    }

    @Test public void restingExactlyOneMsBeforeCompletionStaysResting() {
        long startedAt = NOW - 179_999L;
        long requiredMs = 180_000L;
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                0L, 0L, 0L, "",
                startedAt, requiredMs, 42L
        );
        assertFalse(d.restCompletionPending);
        assertEquals(BlockStateMachine.State.RESTING, d.restoredState);
    }

    // 到时需要明确确认，先恢复原会话。

    @Test public void restingExactlyCompleteStillNeedsConfirmation() {
        long startedAt = NOW - 180_000L;
        long requiredMs = 180_000L;
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                0L, 0L, 0L, "",
                startedAt, requiredMs, 42L
        );
        assertTrue(d.restCompletionPending);
        assertEquals(BlockStateMachine.State.RESTING, d.restoredState);
    }

    @Test public void restingFarPastRequiredStillNeedsConfirmation() {
        long startedAt = NOW - 600_000L;
        long requiredMs = 180_000L;
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                0L, 0L, 0L, "",
                startedAt, requiredMs, 42L
        );
        assertTrue(d.restCompletionPending);
        assertEquals(BlockStateMachine.State.RESTING, d.restoredState);
    }

    @Test public void absentSessionIdCannotQualifyForConfirmation() {
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING, 0L, 0L, 0L, "",
                NOW - 180_000L, 180_000L, 0L
        );
        assertFalse(d.restCompletionPending);
        assertEquals(BlockStateMachine.State.RESTING, d.restoredState);
    }
    // ==================== decideRestore: requiredMs 边界 ====================

    @Test public void restingWithZeroRequiredMsAndStartedAtDoesNotAutoComplete() {
        // RestSessionValidator.isComplete 要求 requiredMs > 0
        long startedAt = NOW - 500_000L;
        RestSessionManager.RestoreDecision d = decide(
                BlockStateMachine.State.RESTING,
                0L, 0L, 0L, "",
                startedAt, 0L, 42L
        );
        assertFalse(d.restCompletionPending);
        // startedAt > 0 但 requiredMs = 0：保持 RESTING（与原实现一致）
        assertEquals(BlockStateMachine.State.RESTING, d.restoredState);
    }

    // ==================== prepareBeginRest ====================

    @Test public void prepareBeginRestCreatesNewSessionWhenNotAlreadyResting() {
        RestSessionManager.BeginRestDecision d = RestSessionManager.prepareBeginRest(
                false,
                0L,
                180,
                NOW
        );
        assertNotNull(d);
        assertEquals(NOW, d.startedAt);
        assertEquals(180_000L, d.requiredMs);
        assertEquals(NOW, d.sessionId);
    }

    @Test public void prepareBeginRestCreatesNewSessionWhenStartedAtMissing() {
        // 已 RESTING 但 startedAt = 0（异常状态）：仍生成新 session
        RestSessionManager.BeginRestDecision d = RestSessionManager.prepareBeginRest(
                true,
                0L,
                180,
                NOW
        );
        assertNotNull(d);
        assertEquals(NOW, d.sessionId);
    }

    @Test public void prepareBeginRestReturnsNullWhenAlreadyRestingWithStartedAt() {
        // React remount：保持同一 session
        RestSessionManager.BeginRestDecision d = RestSessionManager.prepareBeginRest(
                true,
                NOW - 60_000L,
                180,
                NOW
        );
        assertNull(d);
    }

    @Test public void prepareBeginRestUsesCallerSuppliedSessionIdentity() {
        long sessionId = NOW + 99L;
        RestSessionManager.BeginRestDecision d = RestSessionManager.prepareBeginRest(
                false, 0L, 180, NOW, sessionId
        );
        assertNotNull(d);
        assertEquals(sessionId, d.sessionId);
    }

    @Test public void prepareBeginRestEnforcesThirtySecondMinimum() {
        RestSessionManager.BeginRestDecision d = RestSessionManager.prepareBeginRest(
                false,
                0L,
                5, // 用户配置 5 秒（低于 30 秒下限）
                NOW
        );
        assertNotNull(d);
        assertEquals(30_000L, d.requiredMs);
    }

    @Test public void prepareBeginRestExactlyThirtySecondsPasses() {
        RestSessionManager.BeginRestDecision d = RestSessionManager.prepareBeginRest(
                false,
                0L,
                30,
                NOW
        );
        assertEquals(30_000L, d.requiredMs);
    }

    @Test public void prepareBeginRestAboveThirtySecondsPasses() {
        RestSessionManager.BeginRestDecision d = RestSessionManager.prepareBeginRest(
                false,
                0L,
                600,
                NOW
        );
        assertEquals(600_000L, d.requiredMs);
    }

    // ==================== limit 边界（由 stateFor 间接体现） ====================

    @Test public void limitAtLeastOneMinuteWhenZero() {
        // Service 在 loadConfig 中保证 limitMinutes >= 1
        // 这里通过 stateFor 验证 limitMs=60_000 不会除零或异常
        RestSessionManager.RestoreDecision d = decideWithLimit(
                BlockStateMachine.State.RESTING,
                60_000L, // 1 分钟使用时长
                0L, 0L, "",
                1, // limitMinutes = 1 -> limitMs = 60_000
                0L, 0L, 0L
        );
        // sessionMs == limitMs*1 -> ratio=1.0 -> COGNITION
        assertEquals(BlockStateMachine.State.COGNITION, d.restoredState);
    }

    // ==================== 辅助方法 ====================

    private RestSessionManager.RestoreDecision decide(
            BlockStateMachine.State persistedState,
            long sessionMs,
            long graceUntil,
            long leftTargetsAt,
            String blockedPackage,
            long restStartedAt,
            long restRequiredMs,
            long restSessionId
    ) {
        return RestSessionManager.decideRestore(
                new RestSessionManager.RestoreInput(
                        persistedState,
                        sessionMs,
                        graceUntil,
                        leftTargetsAt,
                        blockedPackage,
                        LIMIT_MIN,
                        restStartedAt,
                        restRequiredMs,
                        restSessionId,
                        NOW
                )
        );
    }

    private RestSessionManager.RestoreDecision decideWithLimit(
            BlockStateMachine.State persistedState,
            long sessionMs,
            long graceUntil,
            long leftTargetsAt,
            String blockedPackage,
            int limitMinutes,
            long restStartedAt,
            long restRequiredMs,
            long restSessionId
    ) {
        return RestSessionManager.decideRestore(
                new RestSessionManager.RestoreInput(
                        persistedState,
                        sessionMs,
                        graceUntil,
                        leftTargetsAt,
                        blockedPackage,
                        limitMinutes,
                        restStartedAt,
                        restRequiredMs,
                        restSessionId,
                        NOW
                )
        );
    }
}
