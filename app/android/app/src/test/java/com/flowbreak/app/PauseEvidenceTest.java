package com.flowbreak.app;

import static org.junit.Assert.*;
import static com.flowbreak.app.TargetSessionGapReconciler.Event.*;
import com.flowbreak.app.TargetSessionGapReconciler.Event;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

/** An observed break is never inferred just from a stale checkpoint or a missing target. */
public class PauseEvidenceTest {
    private static final long START = 1_800_000_000_000L;
    private static final long UP = 123_000L;
    private static final Set<String> APPS = new HashSet<>(Arrays.asList("video", "social"));
    private final PauseEvidence proof = new PauseEvidence();

    private boolean tick(long offset, String app, boolean locked, Event... events) {
        return proof.observe(START + offset, UP + offset, locked, app, APPS,
                (begin, end) -> ForegroundUsageDetector.GapQuery.success(Arrays.asList(events)));
    }

    @Test public void onlyOneEarlyExitAfterAnActualPromptAndThirtySeconds() {
        Event left = foreground("home", null, START - 250L);
        assertFalse(tick(0, "home", false, left));
        proof.arm("one", 30_000L);
        for (int t = 0; t < 30_000; t += 2_000) assertFalse(tick(t, "home", false, left));
        assertFalse(tick(29_999, "home", false, left));
        assertTrue(tick(30_000, "home", false, left));
        assertFalse(tick(32_000, "home", false, left));
    }

    @Test public void naturalRestSurvivesDeviceSleepOnlyWithMatchingScreenHistory() {
        proof.arm("two", 120_000L);
        assertFalse(tick(0, "", true));
        assertFalse(tick(130_000, "video", false));
        proof.arm("three", 120_000L);
        assertFalse(tick(0, "", true));
        assertTrue(tick(130_000, "video", false, screenNonInteractive(START - 10),
                screenInteractive(START + 129_500), foreground("video", null, START + 129_900)));
    }

    @Test public void delayedUsageScreenEdgeNeedsItsOwnFullInterval() {
        for (int offset : new int[]{120_000, 120_399, 120_400, 121_000}) {
            proof.arm("delayed", 120_000L);
            assertFalse(tick(0, "", true));
            assertEquals(offset >= 120_400, tick(offset, "", true, screenNonInteractive(START + 400L)));
        }
        proof.arm("late", 120_000L);
        assertFalse(tick(0, "", true));
        assertFalse(tick(120_000, "", true, screenNonInteractive(START + 400L)));
        assertTrue(tick(122_000, "", true, screenNonInteractive(START + 400L)));
    }

    @Test public void aBriefUnlockOrTargetSwitchBreaksContinuity() {
        proof.arm("one", 120_000L);
        assertFalse(tick(0, "", true));
        assertFalse(tick(130_000, "", true, screenNonInteractive(START),
                screenInteractive(START + 35_000), screenNonInteractive(START + 36_000)));
        proof.arm("two", 30_000L);
        for (int t = 0; t <= 30_000; t += 2_000) {
            assertFalse(tick(t, "home", false, foreground("home", null, START),
                    foreground("social", null, START + 15_000), foreground("home", null, START + 15_250)));
        }
    }

    @Test public void missingAppLongInteractiveGapOrNoFreshEventNeverQualify() {
        for (String name : Arrays.asList("", "video", "social", "home")) {
            proof.arm(name + "1", 30_000L);
            assertFalse(tick(0, name, false));
            assertFalse(tick(31_000, name, false, foreground("home", null, START)));
            for (int t = 32_000; t <= 68_000; t += 2_000) assertFalse(tick(t, name, false));
        }
    }

    @Test public void rejectsChangedClockFailedQueryAndInterruptedObservation() {
        proof.arm("key", 30_000L);
        assertFalse(tick(0, "", true));
        assertFalse(proof.observe(START + 65_000L, UP + 30_000L, true, "", APPS,
                (a, b) -> ForegroundUsageDetector.GapQuery.success(Collections.singletonList(screenNonInteractive(START)))));
        proof.arm("next", 30_000L);
        assertFalse(tick(0, "", true));
        assertFalse(proof.observe(START + 31_000L, UP + 31_000L, true, "", APPS,
                (a, b) -> ForegroundUsageDetector.GapQuery.failure("missing")));
        assertFalse(tick(32_000, "", true, screenNonInteractive(START)));
        proof.clear();
        assertFalse(tick(121_000, "", true, screenNonInteractive(START)));
    }

    @Test public void finalObservationMayBeAReentryButNotAnEarlyReentry() {
        for (int expected : new int[]{29_999, 30_000}) {
            proof.arm("prompt:" + expected, 30_000);
            for (int t = 0; t < 30_000; t += 2_000) assertFalse(tick(t, "home", false));
            assertEquals(expected >= 30_000, tick(31_000, "video", false, foreground("home", null, START),
                    foreground("video", null, START + expected)));
        }
    }
}
