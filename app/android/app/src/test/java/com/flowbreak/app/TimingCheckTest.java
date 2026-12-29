package com.flowbreak.app;

import static org.junit.Assert.*;
import static com.flowbreak.app.BlockStateMachine.State.*;
import org.junit.Test;

public class TimingCheckTest {
    private final TimingCheck check = new TimingCheck();

    @Test public void stallRequiresContinuousEligibleTicksAndRecentProofOfNoProgress() {
        for (long time = 1; time < 10_001; time += 2000) {
            check.sample(time, true, IDLE, 4000, 4000);
            assertEquals("", check.failure(time, true, IDLE));
        }
        check.sample(10_001, true, IDLE, 4000, 4000);
        assertEquals("TIMER_STALLED", check.failure(10_001, true, IDLE));
        assertEquals("", check.failure(10_002, false, IDLE));
        assertEquals("", check.failure(10_002, true, GRACE));
        check.sample(12_001, false, IDLE, 4000, 4000);
        assertEquals("TIMER_STALLED", check.observation(15_001, 0, 0, false));
        check.sample(20_001, true, IDLE, 4000, 5800);
        assertEquals("", check.failure(20_101, true, IDLE));
        assertEquals("TIMER_MOVED", check.observation(20_101, 0, 0, false));
        assertEquals("NO_RECENT_SAMPLE", check.observation(120_000, 0, 0, false));
    }

    @Test public void noStallForGapsPausesResetsRestGraceOrBlock() {
        for (BlockStateMachine.State state : new BlockStateMachine.State[]{RESTING, GRACE, BLOCKED}) {
            for (long at = 1; at <= 20_001; at += 2_000) check.sample(at, true, state, 0, 0);
            assertEquals("NO_RECENT_SAMPLE", check.observation(20_001, 0, 0, false));
        }
        for (long at = 22_001; at <= 200_000; at += 2_000) {
            check.sample(at, at % 8000 != 1, PERCEPTION, 1000, 1000);
        }
        check.sample(250_000, true, COGNITION, 15_000, 15_000);
        check.sample(252_000, true, COGNITION, 15_000, 0);
        assertEquals("", check.failure(252_000, true, COGNITION));
    }

    @Test public void verificationBelongsOnlyToThisRestAndIsNeverInferredFromHeartbeat() {
        assertEquals("REST_PENDING", check.observation(6000, 14, 5000, true));
        check.verifiedRest(14, 6500);
        assertEquals("REST_VERIFIED", check.observation(6900, 14, 5000, true));
        assertEquals("REST_PENDING", check.observation(6900, 15, 6800, true));
        assertEquals("REST_DELAYED", check.observation(19000, 15, 6800, true));
        assertEquals("REST_IDLE", check.observation(19000, 15, 6800, false));
        check.reset();
        assertEquals("NO_RECENT_SAMPLE", check.observation(19000, 0, 0, true));
    }

    @Test public void storageFailuresMustBeConsecutiveAndClearAfterDurableRetry() {
        check.checkpoint(false);
        check.checkpoint(false);
        check.checkpoint(true);
        check.checkpoint(false);
        assertEquals("", check.failure(6000, true, IDLE));
        check.checkpoint(false);
        check.checkpoint(false);
        assertEquals("CHECKPOINT_WRITE_FAILED", check.failure(8000, true, IDLE));
        check.checkpoint(true);
        assertEquals("", check.failure(9000, true, IDLE));
    }
}
