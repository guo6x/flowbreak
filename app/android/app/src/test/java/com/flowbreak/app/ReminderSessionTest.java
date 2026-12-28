package com.flowbreak.app;

import java.util.Arrays;
import java.util.Set;
import org.junit.Test;
import static com.flowbreak.app.TargetSessionGapReconciler.Event.*;
import static org.junit.Assert.*;

public class ReminderSessionTest {
    private final Set<String> apps = Set.of("feed", "video");
    private final ReminderSession session = new ReminderSession(apps, 1);

    private boolean at(long wall, String app) {
        return session.sample(wall, wall, app, null);
    }

    private boolean replay(long now, String app, TargetSessionGapReconciler.Event... events) {
        return session.sample(now, now, app, TargetSessionGapReconciler.reconcile(
                new TargetSessionGapReconciler.Input(session.wall(), now, session.previous(),
                        session.inTarget(), true, apps, Arrays.asList(events))));
    }

    @Test public void onlyNotifiesOnceForLiveUseThenResetsAfterThirtySecondsAway() {
        assertFalse(at(1000, "home"));
        assertFalse(at(3000, "feed"));
        assertFalse(session.observed());
        for (int i = 5; i <= 61; i += 2) assertFalse(at(i * 1000L, "feed"));
        assertTrue(session.observed());
        assertTrue(at(63000, "feed"));
        assertFalse(session.reminded());
        session.delivered();
        assertFalse(at(65000, "feed"));
        for (int i = 67; i <= 91; i += 2) assertFalse(at(i * 1000L, "home"));
        assertTrue(session.reminded());
        assertFalse(at(93000, "video"));
        assertTrue(session.reminded());
        for (int i = 95; i <= 127; i += 2) assertFalse(at(i * 1000L, "home"));
        assertFalse(session.reminded());
        assertEquals(0L, session.usedMs());
    }

    @Test public void deadlineAndPollAtSameTickKeepTimeAndDeliverOnlyOnce() {
        for (int i = 1; i <= 59; i += 2) assertFalse(at(i * 1000L, "feed"));
        assertFalse(session.sample(59001L, 59000L, "feed", null));
        assertEquals(58000L, session.usedMs());
        assertTrue(at(61000L, "feed"));
        session.delivered();
        assertFalse(at(61000L, "feed"));
        assertTrue(session.reminded());
        assertFalse(session.needsEvent());
    }

    @Test public void iqooLengthPauseWithNoUsableEventCannotCreateTime() {
        at(1000, "feed");
        at(3000, "feed");
        assertFalse(replay(127574L, "feed"));
        assertEquals(124574L, session.delayMs());
        assertFalse(session.replayed());
        assertFalse(session.observed());
        assertEquals(0L, session.usedMs());
        assertFalse(at(129574, "feed"));
        assertTrue(session.needsHistory(150000, 150000));
        assertEquals(0L, session.usedMs());
    }

    @Test public void liveEvidenceAcrossAFreezeCanPromptOnReturnToTarget() {
        at(1000, "home");
        assertTrue(session.needsHistory(101635, 101635));
        assertTrue(replay(101635, "video", foreground("feed", "X", 3000),
                foreground("home", "Y", 30000), foreground("video", "Z", 45000)));
        assertEquals(100635L, session.delayMs());
        assertTrue(session.replayed());
        session.delivered();
        assertFalse(at(103635, "video"));
        assertTrue(session.reminded());
    }

    @Test public void aCompletedOldVisitCannotAlertOverAnotherAppOrAfterUnlock() {
        at(1000, "home");
        assertFalse(replay(101635, "home", foreground("feed", "X", 2000),
                foreground("home", "Y", 70000)));
        assertEquals(0L, session.usedMs());
        assertFalse(replay(201635, "feed", foreground("feed", "X", 105000),
                screenNonInteractive(180000), screenInteractive(199000)));
        assertEquals(2635L, session.usedMs());
        session.interrupt();
        assertFalse(session.observed());
        assertFalse(at(402000, "feed"));
        assertEquals(0L, session.usedMs());
    }

    @Test public void mismatchedEndpointClockOrOutOfOrderEventsBreakContinuity() {
        at(1000, "home");
        assertFalse(replay(102000, "video", foreground("feed", "X", 2000)));
        assertFalse(session.replayed());
        assertFalse(replay(202000, "feed", foreground("feed", "Y", 115000),
                foreground("video", "X", 113000)));
        assertEquals(0L, session.usedMs());
        assertFalse(session.sample(300000, 204000, "feed", null));
        assertFalse(session.sample(1000, 206000, "feed", null));
        assertFalse(session.sample(1001, 20, "feed", null));
        assertEquals(0L, session.usedMs());
        assertFalse(session.needsHistory(181002, 180021));
    }

    @Test public void switchingTargetsUsesTransitionsWithoutCountingSelfOrDoubleCounting() {
        at(1000, "feed");
        assertFalse(replay(5000, "video", foreground("self", "A", 1500),
                foreground("video", "B", 4000)));
        assertEquals(1500L, session.usedMs());
        assertFalse(at(7000, "video"));
        assertEquals(3500L, session.usedMs());
    }

    @Test public void unprovenGapDropsTheAnchorAndOnlyFollowingSamplesCanCount() {
        at(1000, "feed");
        at(3000, "feed");
        assertFalse(at(9000 + 1, "feed"));
        assertTrue(session.needsEvent());
        assertEquals(0L, session.wall());
        assertFalse(at(11001, "feed"));
        assertEquals(0L, session.usedMs());
        assertFalse(at(13001, "feed"));
        assertEquals(2000L, session.usedMs());
    }

    @Test public void smallRepeatedClockChangesNeverSpeedUpAContinuousVisit() {
        for (int i = 1; i <= 30; i++) assertFalse(session.sample(2900L * i, 2000L * i, "feed", null));
        assertEquals(58000L, session.usedMs());
        assertTrue(session.sample(89900, 62000, "feed", null));
        assertFalse(session.reminded());
        assertTrue(session.sample(92000, 64000, "feed", null));
        session.delivered();
        assertFalse(session.sample(94100, 66000, "feed", null));
    }

    @Test public void repeatedEmptyQueryOrRevocationNeverAdvancesTheClock() {
        at(1000, "feed");
        at(3000, "feed");
        session.interrupt();
        for (int i = 5; i <= 115; i += 2) assertFalse(at(i * 1000L, ""));
        assertEquals(0L, session.usedMs());
        assertFalse(session.observed());
    }
}
