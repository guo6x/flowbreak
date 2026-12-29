package com.flowbreak.app;

import static org.junit.Assert.*;
import static com.flowbreak.app.BackgroundCheck.Result.*;

import org.junit.Test;

public class BackgroundCheckTest {
    @Test public void normalWindowShowsNoLongPauseButNeverGrantsProtection() {
        BackgroundCheck check = new BackgroundCheck(10_000);
        for (int i = 1; i < 30; i++) assertTrue(check.sample(10_000 + i * 2_000, true));
        assertEquals(REGULAR, check.finish(70_000));
        assertEquals(2_000, check.longest());
        assertFalse(check.sample(73_000, true));
        assertEquals(INTERRUPTED, check.finish(75_000));
    }

    @Test public void detectsBothHistoricalGapLengthsIncludingTheTailAndKeepsRelativeTimes() {
        for (long gap : new long[]{124_574, 100_635}) {
            BackgroundCheck check = new BackgroundCheck(100);
            check.sample(2_100, true);
            check.sample(4_100, true);
            assertEquals(GAP, check.finish(4_100 + gap));
            assertEquals(4_000, check.gapStart());
            assertEquals(gap, check.longest());
            assertEquals(4_000 + gap, check.duration());
        }
    }

    @Test public void entirelyFrozenOrSlowStartIsNeverReportedAsRegular() {
        assertEquals(GAP, new BackgroundCheck(500).finish(65_000));
        BackgroundCheck check = new BackgroundCheck(500);
        check.sample(60_000, true);
        assertEquals(GAP, check.finish(62_000));
        assertEquals(0, check.gapStart());
        assertEquals(59_500, check.longest());
    }

    @Test public void unreliableScreenStateDoesNotBecomeAFalseSuccessOrAFakeFreeze() {
        BackgroundCheck check = new BackgroundCheck(10_000);
        check.interrupt();
        assertFalse(check.sample(12_000, true));
        assertEquals(INTERRUPTED, check.finish(88_000));
    }

    @Test public void rejectsWrongWindowClockAndScreenOffEvenIfInteractiveAtReturn() {
        assertEquals(TOO_SHORT, new BackgroundCheck(0).finish(59_999));
        BackgroundCheck timeout = new BackgroundCheck(100);
        assertFalse(timeout.sample(180_101, true));
        assertEquals(TOO_LONG, timeout.finish(181_000));
        BackgroundCheck clock = new BackgroundCheck(1_000);
        assertFalse(clock.sample(800, true));
        assertEquals(INTERRUPTED, clock.finish(62_000));
        BackgroundCheck screen = new BackgroundCheck(200);
        screen.screenOff();
        assertEquals(SCREEN_OFF, screen.finish(76_000));
        BackgroundCheck locked = new BackgroundCheck(100);
        assertFalse(locked.sample(20_000, false));
        assertEquals(SCREEN_OFF, locked.finish(70_000));
    }
}
