package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.getcapacitor.JSObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MonitorLivenessDiagnosticsTest {
    @Test public void t1_dueCallbackHasZeroLateness() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(123, 10L, 20L);
        long generation = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordCallbackScheduled(generation, 1_000L, 3_000L);
        diagnostics.recordMonitorStart(generation, 3_000L, 30L);

        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertEquals(3_000L, snapshot.scheduledCallbackDueElapsedMs);
        assertEquals(3_000L, snapshot.actualMonitorStartElapsedMs);
        assertEquals(0L, snapshot.callbackLatenessMs);
        assertEquals(0L, snapshot.maxCallbackLatenessMs);
        assertEquals(0L, snapshot.callbackLatenessOver3000Count);
        assertEquals(0L, snapshot.callbackLatenessOver5000Count);
    }

    @Test public void t2_callbackJitterIsMeasuredWithoutChangingSchedule() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(123, 10L, 20L);
        long generation = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordCallbackScheduled(generation, 1_000L, 3_000L);
        diagnostics.recordMonitorStart(generation, 3_200L, 30L);

        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertEquals(3_200L, snapshot.actualMonitorStartElapsedMs);
        assertEquals(200L, snapshot.callbackLatenessMs);
        assertEquals(200L, snapshot.maxCallbackLatenessMs);
        assertEquals(0L, snapshot.callbackLatenessOver3000Count);
        assertEquals(0L, snapshot.callbackLatenessOver5000Count);
    }

    @Test public void t3_longFreezeCountsOneOverFiveSecondCallback() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(123, 10L, 20L);
        long generation = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordCallbackScheduled(generation, 1_000L, 3_000L);
        diagnostics.recordMonitorStart(generation, 503_000L, 30L);

        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertEquals(500_000L, snapshot.callbackLatenessMs);
        assertEquals(500_000L, snapshot.maxCallbackLatenessMs);
        assertEquals(1L, snapshot.callbackLatenessOver3000Count);
        assertEquals(1L, snapshot.callbackLatenessOver5000Count);
        assertFalse(snapshot.callbackDeadlinePending);
    }

    @Test public void recordsDeadlineAnchorsWithoutInferringAPackageOrSuccessfulReplay() {
        MonitorLivenessDiagnostics log = new MonitorLivenessDiagnostics(1, 10L, 20L);
        long generation = log.recordServiceCreate(100L, 1_000L);
        log.recordMonitorStart(generation, 1_000L, 105L);
        log.recordMonitorEnd(generation, 1_200L, 305L);
        log.recordCallbackScheduled(generation, 1_200L, 3_200L);
        log.recordMonitorStart(generation, 125_774L, 124_879L);
        log.finishObservation(generation, true, false, true);
        log.recordMonitorEnd(generation, 125_780L, 124_885L);
        assertEquals(1_200L, log.longestDelay().previousEndElapsed);
        assertEquals(305L, log.longestDelay().previousEndWall);
        assertEquals(124_879L, log.longestDelay().resumedWall);
        assertEquals(122_574L, log.longestDelay().elapsed());
        assertFalse(log.longestDelay().replayed);
        assertFalse(log.longestDelay().verified);
        long now = 125_780L;
        for (int i = 0; i < 80; i++) {
            log.recordCallbackScheduled(generation, now, now + 2000);
            now += 2000;
            log.recordMonitorStart(generation, now, now);
            log.finishObservation(generation, true, true, false);
            log.recordMonitorEnd(generation, now, now);
        }
        assertEquals(122_574L, log.recentDelay(now).elapsed());
        assertTrue(log.recentDelay(425_775L) == null);
        assertEquals(122_574L, log.longestDelay().elapsed());
        log.recordCallbackScheduled(generation, now, now + 2_000L);
        log.recordMonitorStart(generation, now + 100_635L, now);
        log.finishObservation(generation, true, true, true);
        assertEquals(98_635L, log.recentDelay(now + 101_000L).elapsed());
        assertTrue(log.recentDelay(now + 101_000L).replayed);
        assertFalse(log.longestDelay().replayed);
        log.recordServiceCreate(1L, now + 110_000L);
        log.finishObservation(generation, true, true, true);
        assertTrue(log.longestDelay() == null);
    }

    @Test public void cancelledOrScreenOffDeadlineIsNeverPresentedAsALiveStall() {
        MonitorLivenessDiagnostics log = new MonitorLivenessDiagnostics(1, 10L, 20L);
        long generation = log.recordServiceCreate(100L, 1_000L);
        log.recordCallbackScheduled(generation, 1_000L, 3_000L);
        log.cancelPendingCallbackDeadline(generation);
        log.recordMonitorStart(generation, 90_000L, 90_000L);
        log.finishObservation(generation, true, true, true);
        assertTrue(log.longestDelay() == null);
        log.recordCallbackScheduled(generation, 91_000L, 93_000L);
        log.recordMonitorStart(generation, 190_000L, 190_000L);
        log.finishObservation(generation, false, true, true);
        assertEquals(97_000L, log.longestDelay().elapsed());
        assertTrue(log.recentDelay(190_100L) == null);
        log.clearDelayHistory();
        assertTrue(log.longestDelay() == null);
    }

    @Test public void stoppingDiscardsTheActiveWarningAndPendingWindowButKeepsHistoricalEvidence() {
        MonitorLivenessDiagnostics log = new MonitorLivenessDiagnostics(123, 10L, 20L);
        long generation = log.recordServiceCreate(1_000L, 1_000L);
        log.recordCallbackScheduled(generation, 1_000L, 3_000L);
        log.recordMonitorStart(generation, 13_000L, 13_000L);
        log.finishObservation(generation, true, true, false);
        log.recordMonitorEnd(generation, 13_100L, 13_100L);
        assertEquals(10_000L, log.recentDelay(14_000L).elapsed());
        log.recordMonitorLoopStop(generation, MonitorLivenessDiagnostics.LOOP_REASON_USER_STOP);
        assertTrue(log.recentDelay(14_000L) == null);
        assertEquals(10_000L, log.longestDelay().elapsed());
        log.recordMonitorLoopStart(generation, MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
        log.recordCallbackScheduled(generation, 50_000L, 52_000L);
        log.recordMonitorStart(generation, 72_000L, 72_000L);
        log.finishObservation(generation, true, true, true);
        assertEquals(0L, log.longestDelay().previousEndElapsed);
        assertEquals(0L, log.longestDelay().previousEndWall);
    }

    @Test public void t4_stopAndRearmDoNotBecomeAFalseDelayedCallback() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(123, 10L, 20L);
        long generation = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordMonitorLoopStart(
                generation,
                MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START
        );
        diagnostics.recordCallbackScheduled(generation, 1_000L, 3_000L);
        diagnostics.cancelPendingCallbackDeadline(generation);
        diagnostics.recordMonitorLoopStop(
                generation,
                MonitorLivenessDiagnostics.LOOP_REASON_USER_STOP
        );
        diagnostics.recordMonitorLoopStart(
                generation,
                MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START
        );
        diagnostics.recordMonitorStart(generation, 10_000L, 30L);
        diagnostics.recordCallbackScheduled(generation, 11_000L, 13_000L);
        diagnostics.recordMonitorStart(generation, 13_000L, 40L);

        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertEquals(2L, snapshot.monitorLoopStartCount);
        assertEquals(1L, snapshot.monitorLoopStopCount);
        assertEquals(0L, snapshot.callbackLatenessMs);
        assertEquals(0L, snapshot.callbackLatenessOver5000Count);
        assertEquals(0L, snapshot.callbackLatenessOver3000Count);
    }

    @Test public void t5_serviceInstanceAndLifecycleCountersAreExplicit() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(321, 10L, 20L);
        long generation = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordServiceStartCommand(
                generation,
                MonitorLivenessDiagnostics.ACTION_RELOAD,
                110L,
                1_010L
        );
        diagnostics.recordTaskRemoved(generation, 120L, 1_020L);
        diagnostics.recordServiceDestroy(generation, 130L, 1_030L);
        diagnostics.recordServiceCreate(200L, 2_000L);

        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertEquals("321-2", snapshot.serviceInstanceId);
        assertEquals(2L, snapshot.serviceCreateCount);
        assertEquals(1L, snapshot.serviceStartCommandCount);
        assertEquals(MonitorLivenessDiagnostics.ACTION_RELOAD, snapshot.lastStartCommandAction);
        assertEquals("321-1", snapshot.lastStartCommandServiceInstanceId);
        assertEquals(1L, snapshot.serviceTaskRemovedCount);
        assertEquals(1L, snapshot.serviceDestroyCount);
        assertEquals(2_000L, snapshot.serviceInstanceStartedElapsedMs);
        assertEquals(321, snapshot.processPid);
        assertEquals(10L, snapshot.processInstanceStartedElapsedMs);
        assertEquals(20L, snapshot.processInstanceStartedWallMs);
        assertEquals("321-1", snapshot.lastDestroyedServiceInstanceId);
        assertEquals("321-1", snapshot.lastTaskRemovedServiceInstanceId);
    }

    @Test public void sameProcessServiceRecreationGetsFreshMonitorState() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(321, 10L, 20L);
        long generation1 = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordMonitorLoopStart(
                generation1,
                MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START
        );
        diagnostics.recordCallbackScheduled(generation1, 1_000L, 3_000L);
        diagnostics.recordMonitorLoopShutdown(
                generation1,
                MonitorLivenessDiagnostics.LOOP_REASON_SERVICE_DESTROY
        );

        MonitorLivenessDiagnostics.Snapshot generation1Snapshot = diagnostics.snapshot();
        assertEquals(1L, generation1Snapshot.currentServiceGeneration);
        assertFalse(generation1Snapshot.monitorLoopActive);
        assertTrue(generation1Snapshot.monitorLoopShutdown);

        long generation2 = diagnostics.recordServiceCreate(200L, 2_000L);
        diagnostics.recordMonitorLoopStart(
                generation2,
                MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START
        );

        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertEquals("321-2", snapshot.serviceInstanceId);
        assertEquals(2L, generation2);
        assertEquals(2L, snapshot.currentServiceGeneration);
        assertEquals(2L, snapshot.serviceCreateCount);
        assertTrue(snapshot.monitorLoopActive);
        assertFalse(snapshot.monitorLoopShutdown);
        assertEquals(1L, snapshot.monitorLoopStartCount);
        assertEquals(0L, snapshot.monitorLoopShutdownCount);
        assertFalse(snapshot.callbackDeadlinePending);
    }

    @Test public void lateOldServiceShutdownDoesNotPoisonNewService() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(321, 10L, 20L);
        long generation1 = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordMonitorLoopStart(
                generation1,
                MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START
        );

        long generation2 = diagnostics.recordServiceCreate(200L, 2_000L);
        diagnostics.recordMonitorLoopStart(
                generation2,
                MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START
        );
        diagnostics.recordCallbackScheduled(generation2, 2_000L, 5_000L);

        diagnostics.recordMonitorLoopStop(
                generation1,
                MonitorLivenessDiagnostics.LOOP_REASON_SERVICE_DESTROY
        );
        diagnostics.recordMonitorLoopShutdown(
                generation1,
                MonitorLivenessDiagnostics.LOOP_REASON_SERVICE_DESTROY
        );
        diagnostics.cancelPendingCallbackDeadline(generation1);

        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertEquals(2L, snapshot.currentServiceGeneration);
        assertTrue(snapshot.monitorLoopActive);
        assertFalse(snapshot.monitorLoopShutdown);
        assertTrue(snapshot.callbackDeadlinePending);
        assertEquals(5_000L, snapshot.scheduledCallbackDueElapsedMs);
    }

    @Test public void oldServiceCallbackBookkeepingDoesNotOverwriteNewService() {
        MonitorLivenessDiagnostics diagnostics = new MonitorLivenessDiagnostics(321, 10L, 20L);
        long generation1 = diagnostics.recordServiceCreate(100L, 1_000L);
        diagnostics.recordCallbackScheduled(generation1, 1_000L, 3_000L);

        long generation2 = diagnostics.recordServiceCreate(200L, 2_000L);
        diagnostics.recordMonitorLoopStart(
                generation2,
                MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START
        );
        diagnostics.recordCallbackScheduled(generation2, 2_000L, 5_000L);

        diagnostics.cancelPendingCallbackDeadline(generation1);
        assertFalse(diagnostics.recordMonitorStart(generation1, 100_000L, 100L));

        MonitorLivenessDiagnostics.Snapshot beforeCurrentCallback = diagnostics.snapshot();
        assertTrue(beforeCurrentCallback.callbackDeadlinePending);
        assertEquals(5_000L, beforeCurrentCallback.scheduledCallbackDueElapsedMs);
        assertEquals(2_000L, beforeCurrentCallback.lastCallbackScheduledElapsedMs);
        assertEquals(0L, beforeCurrentCallback.actualMonitorStartElapsedMs);

        assertTrue(diagnostics.recordMonitorStart(generation2, 5_500L, 200L));
        MonitorLivenessDiagnostics.Snapshot snapshot = diagnostics.snapshot();
        assertFalse(snapshot.callbackDeadlinePending);
        assertEquals(500L, snapshot.callbackLatenessMs);
        assertEquals(500L, snapshot.maxCallbackLatenessMs);
    }

    @Test public void t6_exportContainsDiagnosticsButNoTargetHistoryOrSecrets() {
        JSObject diagnostics = FlowForegroundService.getRuntimeTrackingDiagnostics();

        assertTrue(diagnostics.has("lifecycle"));
        assertTrue(diagnostics.has("scheduler"));
        assertTrue(diagnostics.has("platform"));
        assertFalse(diagnostics.has("tv.danmaku.bili"));
        assertFalse(diagnostics.has("password"));
        assertFalse(diagnostics.has("secret"));
    }
}
