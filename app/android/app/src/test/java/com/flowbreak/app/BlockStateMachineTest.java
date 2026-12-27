package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class BlockStateMachineTest {
    private static final long LIMIT = 100_000L;

    @Test public void changingWallTimeCannotResetAVisitBeforeThirtySecondsAway() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.IDLE, 42_000L, 0L, 1_000_000L, "one");
        machine.reconcileLeaveClock(1_010_000L, 50_000L, 4_611_000L, 51_000L);
        machine.seedCheckpoint(4_611_000L, false);
        machine.update(true, "one", 4_629_999L, LIMIT);
        assertEquals(42_000L, machine.getSessionMs());
    }

    @Test public void rollingBackTheClockDuringLockKeepsTheExactLeaveBoundary() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.IDLE, 42_000L, 0L, 4_600_000L, "one");
        machine.reconcileLeaveClock(4_610_000L, 50_000L, 1_011_000L, 51_000L);
        machine.onScreenOn(1_030_000L);
        machine.update(true, "one", 1_030_000L, LIMIT);
        assertEquals(0L, machine.getSessionMs());
    }

    @Test public void elapsedRollbackCannotProveTimeAwayOrUnlockAnExistingBlock() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.BLOCKED, 120_000L, 0L, 1_000_000L, "one");
        machine.reconcileLeaveClock(1_010_000L, 50_000L, 4_610_000L, 100L);
        assertEquals(4_600_000L, machine.getLeftTargetsAt());
        assertEquals(BlockStateMachine.State.BLOCKED, machine.update(true, "one", 4_650_000L, LIMIT));
    }

    @Test public void manualRestDuringGraceSurvivesLiveAndHistoryUpdates() {
        BlockStateMachine machine = fresh();
        machine.completeRest(1_000L, 60_000L);
        machine.beginRest();
        assertEquals(BlockStateMachine.State.RESTING, machine.update(true, "one", 20_000L, LIMIT));
        assertEquals(BlockStateMachine.State.RESTING, machine.update(false, "", 62_000L, LIMIT));
        assertEquals(0L, machine.getSessionMs());
        machine.cancelRest(LIMIT);
        assertEquals(BlockStateMachine.State.IDLE, machine.update(false, "", 63_000L, LIMIT));
    }

    @Test public void cancellingManualRestPreservesOnlyTheOriginalUnexpiredWindow() {
        BlockStateMachine machine = fresh();
        machine.completeRest(1_000L, 60_000L);
        machine.beginRest();
        assertEquals(BlockStateMachine.State.GRACE, machine.cancelRest(LIMIT, 60_999L));
        assertEquals(61_000L, machine.getGraceUntil());
        machine.beginRest();
        assertEquals(BlockStateMachine.State.IDLE, machine.cancelRest(LIMIT, 61_000L));
        assertEquals(0L, machine.getGraceUntil());
    }

    @Test public void mapsThresholdBoundaries() {
        assertEquals(BlockStateMachine.State.IDLE, BlockStateMachine.stateFor(79_999, LIMIT));
        assertEquals(BlockStateMachine.State.PERCEPTION, BlockStateMachine.stateFor(80_000, LIMIT));
        assertEquals(BlockStateMachine.State.COGNITION, BlockStateMachine.stateFor(100_000, LIMIT));
        assertEquals(BlockStateMachine.State.BLOCKED, BlockStateMachine.stateFor(120_000, LIMIT));
    }

    @Test public void switchesBetweenTargetAppsWithoutResettingSharedSession() {
        BlockStateMachine machine = fresh();
        machine.update(true, "one", 1_000, LIMIT);
        machine.update(true, "one", 11_000, LIMIT);
        machine.update(true, "two", 21_000, LIMIT);
        assertEquals(20_000, machine.getSessionMs());
        assertEquals("two", machine.getBlockedPackage());
    }

    @Test public void leavingTargetsForThirtySecondsResetsSession() {
        BlockStateMachine machine = fresh();
        machine.update(true, "one", 1_000, LIMIT);
        machine.update(true, "one", 11_000, LIMIT);
        machine.update(false, "", 12_000, LIMIT);
        machine.update(false, "", 42_000, LIMIT);
        assertEquals(BlockStateMachine.State.IDLE, machine.getState());
        assertEquals(0, machine.getSessionMs());
    }

    @Test public void completedRestCreatesGraceThenStartsNewSession() {
        BlockStateMachine machine = fresh();
        machine.completeRest(10_000, 600_000);
        assertEquals(BlockStateMachine.State.GRACE, machine.update(true, "one", 20_000, LIMIT));
        assertEquals(610_000, machine.getGraceUntil());
        assertEquals(BlockStateMachine.State.IDLE, machine.update(false, "", 610_001, LIMIT));
        machine.update(true, "one", 611_000, LIMIT);
        machine.update(true, "one", 621_000, LIMIT);
        assertEquals(10_000, machine.getSessionMs());
    }

    @Test public void restoredBlockedStateDoesNotGainOfflineTime() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.BLOCKED, 120_000, 0, 0, "one"
        );
        machine.update(true, "one", 5_000_000, LIMIT);
        assertEquals(120_000, machine.getSessionMs());
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
    }

    @Test public void targetAlreadyOpenAtGraceExpiryStartsFromZero() {
        BlockStateMachine machine = fresh();
        machine.completeRest(10_000, 10_000);
        machine.update(true, "one", 15_000, LIMIT);
        machine.update(true, "one", 20_001, LIMIT);
        assertEquals(0, machine.getSessionMs());
        machine.update(true, "one", 30_001, LIMIT);
        assertEquals(10_000, machine.getSessionMs());
    }

    @Test public void cancellingRestRestoresBlockedState() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.BLOCKED, 120_000, 0, 0, "one"
        );
        machine.beginRest();
        assertEquals(BlockStateMachine.State.BLOCKED, machine.cancelRest(LIMIT));
    }

    @Test public void screenOffForThirtySecondsResetsBeforeNextTargetUse() {
        BlockStateMachine machine = fresh();
        machine.update(true, "one", 1_000, LIMIT);
        machine.update(true, "one", 11_000, LIMIT);
        machine.onScreenOff(12_000);
        machine.onScreenOn(43_000);
        machine.update(true, "one", 44_000, LIMIT);
        assertEquals(BlockStateMachine.State.IDLE, machine.getState());
        assertEquals(0, machine.getSessionMs());

        machine.update(true, "one", 54_000, LIMIT);
        assertEquals(10_000, machine.getSessionMs());
    }

    @Test public void cognitionLeavesForThirtySecondsStillResets() {
        BlockStateMachine machine = fresh();
        for (int i = 0; i < 11; i++) {
            machine.update(true, "one", 1_000L + i * 10_000L, LIMIT);
        }
        assertEquals(BlockStateMachine.State.COGNITION, machine.getState());
        assertEquals(100_000, machine.getSessionMs());
        machine.update(false, "", 102_000, LIMIT);
        machine.update(false, "", 132_000, LIMIT);
        assertEquals(BlockStateMachine.State.IDLE, machine.getState());
        assertEquals(0, machine.getSessionMs());
    }

    @Test public void blockedStaysBlockedAfterTwentyNineSecondsAway() {
        BlockStateMachine machine = blocked();
        machine.update(true, "one", 1_000, LIMIT);
        machine.update(false, "", 12_000, LIMIT);
        machine.update(true, "one", 41_000, LIMIT);
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        assertEquals(120_000, machine.getSessionMs());
    }

    @Test public void blockedStaysBlockedAfterThirtySecondsAway() {
        BlockStateMachine machine = blocked();
        machine.update(true, "one", 1_000, LIMIT);
        machine.update(false, "", 12_000, LIMIT);
        machine.update(true, "one", 42_000, LIMIT);
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        assertEquals(120_000, machine.getSessionMs());
    }

    @Test public void blockedStaysBlockedAfterFiveMinutesAway() {
        BlockStateMachine machine = blocked();
        machine.update(true, "one", 1_000, LIMIT);
        machine.update(false, "", 12_000, LIMIT);
        machine.update(true, "one", 312_000, LIMIT);
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        assertEquals(120_000, machine.getSessionMs());
    }

    @Test public void blockedReentryImmediatelyBlocksAgain() {
        BlockStateMachine machine = blocked();
        machine.update(true, "one", 1_000, LIMIT);
        machine.update(false, "", 12_000, LIMIT);
        machine.update(false, "", 312_000, LIMIT);
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        machine.update(true, "one", 313_000, LIMIT);
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        assertEquals(120_000, machine.getSessionMs());
    }

    @Test public void blockedSurvivesScreenOffAndOn() {
        BlockStateMachine machine = blocked();
        machine.update(true, "one", 1_000, LIMIT);
        machine.onScreenOff(12_000);
        machine.onScreenOn(70_000);
        machine.update(true, "one", 71_000, LIMIT);
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        assertEquals(120_000, machine.getSessionMs());
    }

    @Test public void restoredBlockedSnapshotStaysBlockedAfterLongAbsence() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.BLOCKED, 120_000, 0, 100_000, "one"
        );
        machine.update(true, "one", 5_000_000, LIMIT);
        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        assertEquals(120_000, machine.getSessionMs());
    }

    @Test public void completeRestLeavesBlockedIntoGrace() {
        BlockStateMachine machine = blocked();
        machine.update(true, "one", 1_000, LIMIT);
        assertEquals(BlockStateMachine.State.GRACE, machine.completeRest(10_000, 600_000));
        assertEquals(BlockStateMachine.State.GRACE, machine.update(true, "one", 20_000, LIMIT));
        assertEquals(610_000, machine.getGraceUntil());
    }

    @Test public void emergencyUnlockLeavesBlockedIntoGrace() {
        BlockStateMachine machine = blocked();
        machine.update(true, "one", 1_000, LIMIT);
        assertEquals(BlockStateMachine.State.GRACE, machine.emergencyUnlock(10_000, 300_000));
        assertEquals(310_000, machine.getGraceUntil());
        assertEquals(BlockStateMachine.State.GRACE, machine.update(true, "one", 20_000, LIMIT));
    }

    @Test public void stoppingMonitoringClearsAllLiveLifecycleState() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.BLOCKED,
                120_000L,
                0L,
                80_000L,
                "one"
        );
        machine.seedCheckpoint(90_000L, true);

        assertEquals(BlockStateMachine.State.IDLE, machine.stopMonitoring(100_000L));
        assertEquals(0L, machine.getSessionMs());
        assertEquals(0L, machine.getGraceUntil());
        assertEquals(0L, machine.getLeftTargetsAt());
        assertEquals("", machine.getBlockedPackage());
        assertEquals(false, machine.getTargetActive());
        assertEquals(100_000L, machine.getLastCheckAt());
    }

    @Test public void verifiedHistoryCrossingGraceExpiryCountsOnlyPostGraceTargetTime() {
        long checkpoint = 1_000_000L;
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.GRACE,
                0L,
                checkpoint + 100_000L,
                0L,
                ""
        );
        machine.seedCheckpoint(checkpoint, true);

        assertEquals(
                BlockStateMachine.State.BLOCKED,
                machine.updateVerifiedHistory(true, "one", checkpoint + 500_000L, 300_000L)
        );
        assertEquals(400_000L, machine.getSessionMs());
    }

    @Test public void verifiedHistoryEndingInsideGraceDoesNotCountTarget() {
        long checkpoint = 1_000_000L;
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.GRACE,
                0L,
                checkpoint + 100_000L,
                0L,
                ""
        );
        machine.seedCheckpoint(checkpoint, true);

        assertEquals(
                BlockStateMachine.State.GRACE,
                machine.updateVerifiedHistory(true, "one", checkpoint + 50_000L, 300_000L)
        );
        assertEquals(0L, machine.getSessionMs());
    }

    @Test public void verifiedTailTargetReentryDoesNotUseUnknownTailForReset() {
        long safeEnd = 490_000L;
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.COGNITION,
                300_000L,
                0L,
                470_000L,
                "one"
        );
        machine.seedCheckpoint(safeEnd, false);

        machine.updateAfterVerifiedGap(true, "one", 500_000L, safeEnd, 300_000L);

        assertEquals(BlockStateMachine.State.COGNITION, machine.getState());
        assertEquals(300_000L, machine.getSessionMs());
    }

    @Test public void verifiedTailThirtySecondLeaveAllowsReset() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.COGNITION,
                300_000L,
                0L,
                460_000L,
                "one"
        );
        machine.seedCheckpoint(490_000L, false);

        machine.updateAfterVerifiedGap(true, "one", 500_000L, 490_000L, 300_000L);

        assertEquals(BlockStateMachine.State.IDLE, machine.getState());
        assertEquals(0L, machine.getSessionMs());
    }

    @Test public void verifiedTailKeepsBlockedSticky() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.BLOCKED,
                360_000L,
                0L,
                460_000L,
                "one"
        );
        machine.seedCheckpoint(490_000L, false);

        machine.updateAfterVerifiedGap(true, "one", 500_000L, 490_000L, 300_000L);

        assertEquals(BlockStateMachine.State.BLOCKED, machine.getState());
        assertEquals(360_000L, machine.getSessionMs());
    }

    @Test public void verifiedTailContinuousTargetCountsOnlyLiveTailOnce() {
        BlockStateMachine machine = new BlockStateMachine(
                BlockStateMachine.State.COGNITION,
                300_000L,
                0L,
                0L,
                "one"
        );
        machine.seedCheckpoint(490_000L, true);

        machine.updateAfterVerifiedGap(true, "one", 500_000L, 490_000L, 300_000L);

        assertEquals(310_000L, machine.getSessionMs());
    }

    private BlockStateMachine blocked() {
        return new BlockStateMachine(BlockStateMachine.State.BLOCKED, 120_000L, 0, 0, "one");
    }

    private BlockStateMachine fresh() {
        return new BlockStateMachine(BlockStateMachine.State.IDLE, 0, 0, 0, "");
    }
}
