package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import java.util.Calendar;
import java.util.Map;
import org.junit.Test;

public class UsageAccumulatorTest {
    private static final String PKG_A = "com.example.a";
    private static final String PKG_B = "com.example.b";

    // ==================== observe ====================

    @Test public void firstObservationOfTargetReturnsZero() {
        UsageAccumulator acc = new UsageAccumulator();
        // 首次观察目标应用：lastObservedTargetPackage 为空，continuedTarget=false
        assertEquals(0L, acc.observe(true, PKG_A, 1_000L));
    }

    @Test public void consecutiveTargetObservationsAccumulateDelta() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 1_000L);
        // 第二次观察，delta = 2000 - 1000 = 1000ms
        assertEquals(1_000L, acc.observe(true, PKG_A, 2_000L));
        // 第三次，delta = 4000 - 2000 = 2000ms
        assertEquals(2_000L, acc.observe(true, PKG_A, 4_000L));
    }

    @Test public void switchingFromTargetAToTargetBStillAccumulatesDelta() {
        // 当前逻辑不要求前后是同一个目标包，只要前一次也是目标包，就会累计 delta
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 1_000L);
        assertEquals(2_000L, acc.observe(true, PKG_B, 3_000L));
    }

    @Test public void switchingFromTargetToNonTargetReturnsZeroAndClearsContinuation() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 1_000L);
        // 切到非目标：返回 0 并清空 lastObservedTargetPackage
        assertEquals(0L, acc.observe(false, "com.other", 3_000L));
        assertEquals("", acc.getLastObservedTargetPackage());
    }

    @Test public void switchingFromNonTargetBackToTargetReturnsZeroFirstTime() {
        // 非目标切回目标，首次返回 0（因为 lastObservedTargetPackage 已被清空）
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 1_000L);
        acc.observe(false, "com.other", 3_000L);
        assertEquals(0L, acc.observe(true, PKG_A, 5_000L));
        // 再次观察才累计
        assertEquals(2_000L, acc.observe(true, PKG_A, 7_000L));
    }

    @Test public void deltaClampedToTenSeconds() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 1_000L);
        // 间隔 15 秒，但 delta 被 clamp 到 10_000ms
        assertEquals(10_000L, acc.observe(true, PKG_A, 16_000L));
    }

    @Test public void timeGoingBackwardsReturnsZero() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 5_000L);
        // 时间倒退：now - lastObservedAt < 0，被 clamp 到 0
        assertEquals(0L, acc.observe(true, PKG_A, 3_000L));
    }

    @Test public void resetObservationMakesNextTargetReturnZero() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 1_000L);
        acc.observe(true, PKG_A, 3_000L);
        acc.resetObservation(10_000L);
        // reset 后 lastObservedTargetPackage 被清空，首次目标返回 0
        assertEquals(0L, acc.observe(true, PKG_A, 12_000L));
        assertEquals(2_000L, acc.observe(true, PKG_A, 14_000L));
    }

    @Test public void restoredObservationAnchorCountsOnlyPostReplayTail() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.restoreObservationAnchor(100_000L, PKG_A, true);

        assertEquals(5_000L, acc.observe(true, PKG_A, 105_000L));
        assertEquals(0L, acc.observe(false, "com.other", 110_000L));
    }

    @Test public void nullPackageOnTargetBehavesConsistently() {
        // isTarget=true 但 packageName=null：lastObservedTargetPackage 设为空字符串，
        // 与原实现一致（acc.isTarget && packageName != null ? packageName : ""）
        UsageAccumulator acc = new UsageAccumulator();
        acc.observe(true, PKG_A, 1_000L);
        acc.observe(true, null, 3_000L);
        // lastObservedTargetPackage 被清空，下一次目标观察应返回 0
        assertEquals("", acc.getLastObservedTargetPackage());
        assertEquals(0L, acc.observe(true, PKG_A, 5_000L));
    }

    @Test public void pendingMillisecondsAreKeptUntilCheckpointAndSeparatedByPackage() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.queueInterval(PKG_A, 1_000L, 2_500L);
        acc.queueInterval(PKG_B, 2_500L, 3_500L);
        acc.queueInterval(PKG_A, 3_500L, 4_200L);
        Map<String, Long> pending = acc.pendingSnapshot();
        String day = FlowRepository.dateFor(1_000L);
        assertEquals(Long.valueOf(2_200L), pending.get(UsageCheckpoint.key(day, PKG_A)));
        assertEquals(Long.valueOf(1_000L), pending.get(UsageCheckpoint.key(day, PKG_B)));
        acc.clearPending();
        assertTrue(acc.pendingSnapshot().isEmpty());
        assertEquals(2, pending.size());
    }

    @Test public void acrossMidnightKeepsEachDaysOwnMilliseconds() {
        Calendar midnight = Calendar.getInstance();
        midnight.clear();
        midnight.set(2026, Calendar.JANUARY, 2);
        long boundary = midnight.getTimeInMillis();
        UsageAccumulator acc = new UsageAccumulator();
        acc.queueInterval(PKG_A, boundary - 1_234L, boundary + 2_345L);
        assertEquals(Long.valueOf(1_234L),
                acc.pendingSnapshot().get("2026-01-01|" + PKG_A));
        assertEquals(Long.valueOf(2_345L),
                acc.pendingSnapshot().get("2026-01-02|" + PKG_A));
    }

    @Test public void emptyInvalidAndReversedIntervalsAreIgnored() {
        UsageAccumulator acc = new UsageAccumulator();
        acc.queueInterval(null, 0L, 1L);
        acc.queueInterval("", 0L, 1L);
        acc.queueInterval(PKG_A, 2L, 1L);
        acc.queueInterval(PKG_A, 1L, 1L);
        acc.queueInterval(PKG_A, -1L, 1L);
        assertTrue(acc.pendingSnapshot().isEmpty());
    }
}
