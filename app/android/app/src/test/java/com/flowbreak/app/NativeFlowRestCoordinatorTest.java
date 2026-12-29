package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import androidx.test.core.app.ApplicationProvider;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowSystemClock;

/**
 * 验证休息协调器的 activity 规范化和完成态幂等重试。
 */
@RunWith(RobolectricTestRunner.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class NativeFlowRestCoordinatorTest {
    private static final long ROOM_WORKER_TIMEOUT_SECONDS = 30L;

    @Test public void eyeActivityIsPreserved() {
        assertEquals("eye", NativeFlowRestCoordinator.normalizeActivity("eye"));
    }

    @Test public void stretchActivityIsPreserved() {
        assertEquals("stretch", NativeFlowRestCoordinator.normalizeActivity("stretch"));
    }

    @Test public void breatheActivityIsPreserved() {
        assertEquals("breathe", NativeFlowRestCoordinator.normalizeActivity("breathe"));
    }

    @Test public void unknownActivityFallsBackToBreathe() {
        assertEquals("breathe", NativeFlowRestCoordinator.normalizeActivity("unknown"));
        assertEquals("breathe", NativeFlowRestCoordinator.normalizeActivity(""));
        assertEquals("breathe", NativeFlowRestCoordinator.normalizeActivity("walking"));
        assertEquals("breathe", NativeFlowRestCoordinator.normalizeActivity("EYE"));
        assertEquals("breathe", NativeFlowRestCoordinator.normalizeActivity(null));
    }

    @Test public void completedRestKeepsAQueuedNewBeginTokenForTheNextSession() throws Exception {
        checkCompletionWithPendingCancellation(false);
    }

    @Test public void pendingCancellationRefusesUnlockBeforeRewardWrites() throws Exception {
        checkCompletionWithPendingCancellation(true);
    }

    private void checkCompletionWithPendingCancellation(boolean sameSession) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        Settings.Global.putInt(
                context.getContentResolver(), Settings.Global.BOOT_COUNT, 12
        );
        int bootCount = RestSessionClock.currentBootCount(context);
        assertTrue(bootCount >= 0);
        runOnWorker(() -> {
            FlowDao dao = FlowDatabase.get(context).flowDao();
            dao.clearAll();
            return null;
        });
        SharedPreferences prefs = context.getSharedPreferences(
                FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();

        ShadowSystemClock.advanceBy(180_000L, TimeUnit.MILLISECONDS);
        long nowWall = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtime();
        long sessionId = 9_010L;
        prefs.edit()
                .putString(BreakPlan.EARLY, "choice-1")
                .putString("blockState", BlockStateMachine.State.RESTING.name())
                .putLong(FlowForegroundService.PREF_REST_STARTED_AT, nowWall - 180_000L)
                .putLong(FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT,
                        nowElapsed - 180_000L)
                .putInt(FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT, bootCount)
                .putLong(FlowForegroundService.PREF_REST_REQUIRED_MS, 180_000L)
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, sessionId)
                .putString(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, "begin-new")
                .putString(FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN,
                        "begin-original")
                .putStringSet(FlowForegroundService.PREF_REST_TARGET_APPS,
                        java.util.Collections.singleton("com.example.target"))
                .putLong(FlowForegroundService.PREF_REST_TARGET_SESSION_ID, sessionId)
                .putBoolean(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, true)
                .putLong(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID,
                        sameSession ? sessionId : sessionId - 1L)
                .commit();

        if (sameSession) {
            try {
                runOnWorker(() -> new NativeFlowRestCoordinator(context)
                        .complete(prefs, "breathe", sessionId));
                fail("a confirmed cancellation must never award a rest");
            } catch (ExecutionException expected) {
                assertTrue(expected.getCause()
                        instanceof NativeFlowRestCoordinator.RestPendingException);
            }
            assertEquals("RESTING", prefs.getString("blockState", ""));
            assertTrue(prefs.getBoolean(
                    FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, false));
            assertFalse(prefs.contains("dbRestRecordedSessionId"));
            int recorded = runOnWorker(() -> FlowDatabase.get(context).flowDao()
                    .countEventsSince("rest_complete", 0L));
            assertEquals(0, recorded);
            assertEquals(0, (int) runOnWorker(() -> FlowDatabase.get(context).flowDao()
                    .countEventsSince("early_stop", 0L)));
            return;
        }

        NativeFlowRestCoordinator.Result result = runOnWorker(
                () -> new NativeFlowRestCoordinator(context)
                        .complete(prefs, "breathe", sessionId)
        );

        assertTrue(result.needServiceRefresh);
        assertEquals("begin-new", prefs.getString(
                FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
        ));
        assertFalse(prefs.contains(FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN));
        assertEquals("IDLE", prefs.getString("blockState", ""));
        assertEquals(0L, prefs.getLong("sessionMs", -1L));
        assertEquals(0L, prefs.getLong("graceUntil", -1L));
        assertFalse(prefs.contains(AccessWindowClock.ELAPSED_END));
        assertFalse(prefs.contains(AccessWindowClock.BOOT));
        assertFalse(prefs.contains(AccessWindowClock.SESSION));
        assertEquals(0L, result.response.getLong("graceUntil"));
        assertEquals(sessionId, new NativeFlowServiceController(context)
                .blockState(prefs).getLong("completedRestSessionId"));
        NativeFlowRestCoordinator.Result retry = runOnWorker(
                () -> new NativeFlowRestCoordinator(context).complete(prefs, "eye", sessionId));
        assertFalse(retry.needServiceRefresh);
        assertEquals(0L, retry.response.getLong("graceUntil"));
        assertEquals(result.response.getInt("points"), retry.response.getInt("points"));
        assertFalse(prefs.contains(BreakPlan.EARLY));
        assertEquals(1, (int) runOnWorker(() -> FlowDatabase.get(context).flowDao()
                .countEventsSince("early_stop", 0L)));
        assertFalse(prefs.contains(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING));
        assertFalse(prefs.contains(
                FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID
        ));
    }

    @Test public void onlyLocalVerifiedOutcomesCountOnceAndStayInTheirDayAndMode() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        runOnWorker(() -> {
            FlowDao dao = FlowDatabase.get(context).flowDao();
            dao.clearAll();
            NativeFlowStatisticsService stats = new NativeFlowStatisticsService(context);
            assertEquals(0, stats.dashboardSummary().getInt("earlyStopCount"));
            java.util.Calendar then = java.util.Calendar.getInstance();
            then.add(java.util.Calendar.DAY_OF_YEAR, -1);
            then.set(java.util.Calendar.HOUR_OF_DAY, 12);
            long yesterday = then.getTimeInMillis();
            long now = System.currentTimeMillis();
            dao.recordPause("early_stop", yesterday, "guided", 120, "old");
            dao.recordPause("early_stop", now, "away", 30, "round");
            dao.recordPause("early_stop", now, "locked", 30, "round");
            dao.recordPause("reminder_stop", now, "away", 30, "reminder");
            dao.recordPause("natural_rest", now, "locked", 180, "natural");
            dao.recordPause("local_break", now, "stretch", 120, "free");
            dao.recordPause("early_stop", now + 600_000L, "away", 30, "clock-ahead");
            org.json.JSONArray history = stats.statisticsHistory(3).getJSONArray("days");
            assertEquals(0, history.getJSONObject(0).getInt("earlyStopCount"));
            assertEquals(1, history.getJSONObject(1).getInt("earlyStopCount"));
            assertEquals(0, history.getJSONObject(1).getInt("reminderStopCount"));
            for (org.json.JSONObject day : new org.json.JSONObject[]{
                    history.getJSONObject(2), stats.dashboardSummary()}) {
                assertEquals(1, day.getInt("earlyStopCount"));
                assertEquals(1, day.getInt("reminderStopCount"));
                assertEquals(1, day.getInt("naturalRestCount"));
                assertEquals(1, day.getInt("localBreakCount"));
                assertEquals(0, day.getInt("restCount"));
                assertEquals(0, day.getLong("unlockSeconds"));
            }
            return null;
        });
    }

    @Test public void aDatabaseCommitBeforePreferenceRecoveryDoesNotAwardTwice()
            throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences(
                FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 12);
        ShadowSystemClock.advanceBy(181_000L, TimeUnit.MILLISECONDS);
        long nowWall = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtime();
        FlowServiceStateStore store = new FlowServiceStateStore(context);
        runOnWorker(() -> {
            FlowDao dao = FlowDatabase.get(context).flowDao();
            dao.clearAll();
            for (int attempt = 0; attempt < 2; attempt++) {
                // Simulate dying after the Room transaction but before any pref writes.
                prefs.edit().clear().commit();
                assertTrue(store.persistBeginRest(nowWall - 180_000L, 180_000L, 945L, false,
                        true, "", "", java.util.Collections.emptySet(),
                        nowElapsed - 180_000L, RestSessionClock.currentBootCount(context)));
                new NativeFlowRestCoordinator(context).complete(prefs, "eye", 945L);
            }
            assertEquals(1, dao.countEventsSince("rest_complete", 0L));
            assertEquals(20, dao.getProgress().points);
            assertEquals(1, dao.summaryForDay(NativeFlowStatisticsService.day(nowWall)).restCount);
            assertEquals(0L, dao.summaryForDay(NativeFlowStatisticsService.day(nowWall)).graceSeconds);
            assertEquals(180L, dao.allEvents().get(0).durationSeconds);
            return null;
        });
    }

    @Test public void legacyRestWithoutTargetSnapshotCannotBeCompletedDirectly()
            throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences(
                FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        long now = System.currentTimeMillis();
        long sessionId = 8_008L;
        prefs.edit()
                .putString("blockState", BlockStateMachine.State.RESTING.name())
                .putLong(FlowForegroundService.PREF_REST_STARTED_AT, now - 180_000L)
                .putLong(FlowForegroundService.PREF_REST_REQUIRED_MS, 180_000L)
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, sessionId)
                .commit();

        NativeFlowRestCoordinator coordinator = new NativeFlowRestCoordinator(context);
        try {
            runOnWorker(() -> coordinator.complete(prefs, "breathe", sessionId));
            fail("a legacy session without target provenance must not complete");
        } catch (ExecutionException expected) {
            assertTrue(expected.getCause()
                    instanceof NativeFlowRestCoordinator.RestPendingException);
        }

        assertEquals(BlockStateMachine.State.RESTING.name(), prefs.getString("blockState", ""));
        assertFalse(prefs.contains(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID));
    }

    @Test public void malformedTargetSnapshotCannotBeCompletedDirectly()
            throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences(
                FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        long now = System.currentTimeMillis();
        long sessionId = 8_009L;
        prefs.edit()
                .putString("blockState", BlockStateMachine.State.RESTING.name())
                .putLong(FlowForegroundService.PREF_REST_STARTED_AT, now - 180_000L)
                .putLong(FlowForegroundService.PREF_REST_REQUIRED_MS, 180_000L)
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, sessionId)
                .putString(FlowForegroundService.PREF_REST_TARGET_APPS, "malformed")
                .putLong(FlowForegroundService.PREF_REST_TARGET_SESSION_ID, sessionId)
                .commit();

        NativeFlowRestCoordinator coordinator = new NativeFlowRestCoordinator(context);
        try {
            runOnWorker(() -> coordinator.complete(prefs, "breathe", sessionId));
            fail("a malformed target snapshot must not authorize completion");
        } catch (ExecutionException expected) {
            assertTrue(expected.getCause()
                    instanceof NativeFlowRestCoordinator.RestPendingException);
        }

        assertEquals(BlockStateMachine.State.RESTING.name(), prefs.getString("blockState", ""));
        assertFalse(prefs.contains(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID));
    }

    @Test public void committedSessionRetryReturnsExistingResultWithoutRepeatingEffects()
            throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences(
                FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        AtomicReference<String> fixtureStage = new AtomicReference<>("starting Room fixture");
        runOnWorker(() -> {
            FlowDao dao = FlowDatabase.get(context).flowDao();
            fixtureStage.set("clearAll");
            dao.clearAll();
            long now = System.currentTimeMillis();
            String today = NativeFlowStatisticsService.day(now);
            fixtureStage.set("insertEvent");
            dao.insertEvent(new FlowEventEntity(
                    now, "rest_complete", "", "breathe", 60L, ""));
            fixtureStage.set("recordRest");
            dao.recordRest(today, 60L);
            fixtureStage.set("saveProgress");
            dao.saveProgress(new ProgressEntity(
                    20, 1, today, "[\"health_guardian\"]"));
            return null;
        }, fixtureStage);
        prefs.edit().clear().commit();

        long sessionId = System.currentTimeMillis();
        long committedGraceUntil = System.currentTimeMillis() + 10 * 60_000L;
        prefs.edit()
                .putString("blockState", BlockStateMachine.State.GRACE.name())
                .putLong("graceUntil", committedGraceUntil)
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, sessionId)
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_GRACE_UNTIL,
                        committedGraceUntil)
                .commit();

        NativeFlowRestCoordinator coordinator = new NativeFlowRestCoordinator(context);
        try {
            runOnWorker(() -> coordinator.complete(prefs, "breathe", sessionId + 1L));
            fail("a different expected session must not reuse this completed result");
        } catch (ExecutionException expected) {
            assertTrue(expected.getCause()
                    instanceof NativeFlowRestCoordinator.RestPendingException);
        }
        NativeFlowRestCoordinator.Result retry = runOnWorker(
                () -> coordinator.complete(prefs, "stretch", sessionId));

        assertFalse(retry.needServiceRefresh);
        assertEquals(0L, prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L));
        assertEquals(sessionId, prefs.getLong(
                FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, -1L));
        assertTrue(committedGraceUntil > System.currentTimeMillis());
        assertEquals(committedGraceUntil, retry.response.getLong("graceUntil"));
        assertEquals(20, retry.response.getInt("points"));
        assertEquals(1, retry.response.getInt("streak"));
        assertEquals("", retry.response.getString("achievement"));
        int restCompleteEventCount = runOnWorker(
                () -> FlowDatabase.get(context).flowDao()
                        .countEventsSince("rest_complete", 0L)
        );
        assertEquals(1, restCompleteEventCount);
        ProgressEntity progressAfterRetry = runOnWorker(
                () -> FlowDatabase.get(context).flowDao().getProgress()
        );
        assertNotNull(progressAfterRetry);
        assertEquals(20, progressAfterRetry.points);
        assertEquals(1, progressAfterRetry.streak);
        DailySummaryEntity summary = runOnWorker(() -> FlowDatabase.get(context).flowDao()
                .summaryForDay(NativeFlowStatisticsService.day(System.currentTimeMillis())));
        assertNotNull(summary);
        assertEquals(1, summary.restCount);
        assertEquals(0L, prefs.getLong("dbRestRecordedSessionId", 0L));
    }

    private static <T> T runOnWorker(Callable<T> callable) throws Exception {
        return runOnWorker(callable, new AtomicReference<>("worker operation"));
    }

    private static <T> T runOnWorker(
            Callable<T> callable,
            AtomicReference<String> stage
    ) throws Exception {
        FutureTask<T> task = new FutureTask<>(callable);
        Thread worker = new Thread(task, "rest-coordinator-test");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(ROOM_WORKER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            StringBuilder workerStack = new StringBuilder();
            for (StackTraceElement frame : worker.getStackTrace()) {
                workerStack.append("\n  at ").append(frame);
            }
            task.cancel(true);
            worker.interrupt();
            throw new AssertionError(
                    "Room worker timed out during " + stage.get()
                            + "; worker stack:" + workerStack,
                    timeout
            );
        }
    }
}
