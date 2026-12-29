package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import androidx.test.core.app.ApplicationProvider;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowSettings;

/** Service-level evidence regressions for both persisted REST history replay paths. */
@RunWith(org.robolectric.RobolectricTestRunner.class)
@Config(sdk = 35)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class FlowForegroundServiceRestReplayEvidenceRegressionTest {
    private static final String TARGET = "tv.danmaku.bili";
    private static final String SAFE = "com.example.reader";
    private static final long REST_REQUIRED_MS = 180_000L;
    private static final long VERIFIED_TARGET_MS = 4_000L;
    private static final int BOOT_COUNT = 41;

    private Context context;
    private SharedPreferences preferences;
    private UsageStatsManager usageStatsManager;
    private ServiceController<FlowForegroundService> serviceController;
    private FlowForegroundService service;

    @Before public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        preferences = context.getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        preferences.edit().clear().commit();
        preferences.edit()
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, Collections.singleton(TARGET))
                .putBoolean("monitoringEnabled", true)
                .putInt("limitMinutes", 25)
                .putInt("restDuration", 180)
                .commit();

        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, BOOT_COUNT);
        AppOpsManager appOps = context.getSystemService(AppOpsManager.class);
        Shadows.shadowOf(appOps).setMode(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.getPackageName(),
                AppOpsManager.MODE_ALLOWED
        );
        ShadowSettings.setCanDrawOverlays(true);
        usageStatsManager = context.getSystemService(UsageStatsManager.class);
        Shadows.shadowOf(usageStatsManager).reset();
    }

    @After public void tearDown() throws Exception {
        if (serviceController != null) {
            Object thread = getField(service, "monitorThread");
            serviceController.destroy();
            if (thread instanceof Thread) ((Thread) thread).join(TimeUnit.SECONDS.toMillis(5L));
        }
        if (usageStatsManager != null) Shadows.shadowOf(usageStatsManager).reset();
        preferences.edit().clear().commit();
    }

    @Test public void pausedRestUsesFrozenTargetsWithoutCountingRepeatedQueriesTwice() throws Exception {
        RestWindow rest = persistActiveRest(901L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 5_000L);
        preferences.edit().putBoolean("monitoringEnabled", false)
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, Collections.emptySet()).commit();
        createServiceAndAwaitInitialLoad();
        RestCheatEvidence evidence = resetSessionEvidence();

        assertTrue("loaded service must have the persisted active REST target snapshot",
                onMonitor(() -> (Boolean) invoke(service, "hasActiveRestTargetSnapshot")));
        assertEquals(BlockStateMachine.State.RESTING,
                onMonitor(() -> ((BlockStateMachine) getField(service, "machine")).getState()));

        assertTrue(tickWithScreenOn());
        assertTrue(tickWithScreenOn());
        assertEquals(BlockStateMachine.State.RESTING,
                onMonitor(() -> ((BlockStateMachine) getField(service, "machine")).getState()));
        RestCheatEvidence.Snapshot snapshot = evidence.snapshot();
        assertEquals("HISTORICAL_REPLAY", snapshot.lastSource);
        assertEquals(VERIFIED_TARGET_MS, snapshot.sessionHistoricalReplayMs);
        assertEquals(VERIFIED_TARGET_MS, snapshot.lastAccumulatedMs);
        assertEquals(2L, snapshot.sessionPausedObservations);
    }

    @Test public void twoShortVisitsBetweenPollsCancelAtExactlyFiveSeconds() throws Exception {
        RestWindow rest = persistActiveRest(903L);
        preferences.edit().putBoolean("monitoringEnabled", false).commit();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 3_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 6_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 9_000L);
        createServiceAndAwaitInitialLoad();
        RestCheatEvidence evidence = resetSessionEvidence();
        assertTrue(tickWithScreenOn());
        assertEquals(5_000L, evidence.snapshot().lastAccumulatedMs);
        assertEquals(BlockStateMachine.State.IDLE.name(), preferences.getString("blockState", ""));
        assertEquals(0L, preferences.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L));
        assertFalse(preferences.contains(UsageCheckpoint.KEY));
    }

    @Test public void automaticInterruptionFlushesOnlyUnaccountedUseAcrossTwoApps() throws Exception {
        RestWindow rest = persistActiveRest(941L);
        long start = rest.startedAtWallMs;
        String second = "com.example.files";
        java.util.Set<String> targets = new java.util.HashSet<>(java.util.Arrays.asList(TARGET, second));
        String day = FlowRepository.dateFor(start + 1_000L);
        preferences.edit()
                .putStringSet(PreferenceUtils.PREF_TARGET_APPS, targets)
                .putStringSet(FlowForegroundService.PREF_REST_TARGET_APPS, targets)
                .putLong("checkpointWallMs", start + 6_500L)
                .putLong("checkpointElapsedMs", SystemClock.elapsedRealtime() - 8_500L)
                .putBoolean("checkpointInteractionAvailable", true)
                .putBoolean("checkpointTargetActive", true)
                .putString("checkpointForegroundPackage", second)
                .putStringSet(UsageCheckpoint.KEY, Collections.singleton(day + "|" + TARGET + "|2822"))
                .commit();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 3_822L);
        addUsageEvent(second, UsageEvents.Event.ACTIVITY_RESUMED, start + 6_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 10_300L);
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> {
            FlowDatabase.get(context).flowDao().clearAll();
            // A partial second from this visit is already queued in memory.
            UsageAccumulator usage = (UsageAccumulator) getField(service, "usageAccumulator");
            usage.queueInterval(second, start + 6_000L, start + 6_500L);
            return null;
        });
        assertTrue(tickWithScreenOn());
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(941L, preferences.getLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L));
        assertTrue(preferences.getStringSet(UsageCheckpoint.KEY, Collections.emptySet())
                .contains(day + "|" + TARGET + "|2822"));
        String row = FlowRepository.dateFor(start + 6_000L) + "|" + second + "|4300";
        assertTrue(preferences.getStringSet(UsageCheckpoint.KEY, Collections.emptySet()).contains(row));
        assertEquals(4L, (long) onMonitor(() -> FlowDatabase.get(context).flowDao()
                .usageSeconds(FlowRepository.dateFor(start + 6_000L), second)));
        onMonitor(() -> { invoke(service, "load"); return null; });
        assertTrue(tickWithScreenOn());
        assertTrue(preferences.getStringSet(UsageCheckpoint.KEY, Collections.emptySet()).contains(row));
    }

    @Test public void ongoingVisitContinuesFromTheVerifiedInterruptionBoundary() throws Exception {
        RestWindow rest = persistActiveRest(944L);
        long start = rest.startedAtWallMs;
        long origin = SystemClock.elapsedRealtime() - 15_000L;
        preferences.edit().putLong("checkpointWallMs", start)
                .putLong("checkpointElapsedMs", origin)
                .putBoolean("checkpointInteractionAvailable", true)
                .putString("checkpointForegroundPackage", SAFE).commit();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 9_500L);
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
        ShadowSystemClock.advanceBy(750L, TimeUnit.MILLISECONDS);
        long elapsed = SystemClock.elapsedRealtime();
        long end = start + elapsed - origin;
        assertTrue(tickAt(end));
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(end, preferences.getLong("checkpointWallMs", 0L));
        assertEquals(elapsed, preferences.getLong("checkpointElapsedMs", 0L));
        assertTrue(preferences.getBoolean("checkpointTargetActive", false));
        long recorded = end - start - 9_500L;
        String key = FlowRepository.dateFor(start + 9_500L) + "|" + TARGET + "|";
        assertTrue(preferences.getStringSet(UsageCheckpoint.KEY, Collections.emptySet())
                .contains(key + recorded));
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, end + 1_230L);
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(end + 2_000L));
        assertTrue(preferences.getStringSet(UsageCheckpoint.KEY, Collections.emptySet())
                .contains(key + (recorded + 1_230L)));
        assertEquals(1_230L, currentSession());
    }

    @Test public void failedFinalUsageWriteKeepsTheInterruptionAndRetriesOnlyOnce() throws Exception {
        RestWindow rest = persistActiveRest(943L);
        long start = rest.startedAtWallMs;
        preferences.edit().putLong("checkpointWallMs", start)
                .putLong("checkpointElapsedMs", SystemClock.elapsedRealtime() - 15_000L)
                .putBoolean("checkpointInteractionAvailable", true)
                .putString("checkpointForegroundPackage", SAFE).commit();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 500L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 6_750L);
        createServiceAndAwaitInitialLoad();
        FlowServiceStateStore store = (FlowServiceStateStore) getField(service, "stateStore");
        onMonitor(() -> {
            FlowDatabase.get(context).flowDao().clearAll();
            setField(store, "prefs", failingUsageWrites());
            return null;
        });
        try {
            assertFalse(tickWithScreenOn());
            assertEquals("RESTING", preferences.getString("blockState", ""));
            assertTrue(FlowServiceStateStore.isAutomaticRestCancellationPending(preferences, 943L));
            assertFalse(preferences.contains(UsageCheckpoint.KEY));
        } finally {
            onMonitor(() -> { setField(store, "prefs", preferences); return null; });
        }
        assertTrue(tickWithScreenOn());
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(943L, preferences.getLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L));
        assertFalse(preferences.contains(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID));
        assertTrue(tickWithScreenOn());
        String day = FlowRepository.dateFor(start + 500L);
        assertEquals(Collections.singleton(day + "|" + TARGET + "|6250"),
                preferences.getStringSet(UsageCheckpoint.KEY, Collections.emptySet()));
        assertEquals(6L, (long) onMonitor(() ->
                FlowDatabase.get(context).flowDao().usageSeconds(day, TARGET)));
    }

    private SharedPreferences failingUsageWrites() {
        ClassLoader loader = getClass().getClassLoader();
        return (SharedPreferences) Proxy.newProxyInstance(loader,
                new Class<?>[]{SharedPreferences.class}, (ignored, method, args) -> {
                    if (!method.getName().equals("edit")) return method.invoke(preferences, args);
                    SharedPreferences.Editor editor = preferences.edit();
                    boolean[] includesUsage = {false};
                    return Proxy.newProxyInstance(loader, new Class<?>[]{SharedPreferences.Editor.class},
                            (proxy, edit, values) -> {
                                if (edit.getName().equals("putStringSet")
                                        && UsageCheckpoint.KEY.equals(values[0])) includesUsage[0] = true;
                                if (includesUsage[0] && edit.getName().equals("commit")) {
                                    editor.apply();
                                    return false;
                                }
                                Object result = edit.invoke(editor, values);
                                return result == editor ? proxy : result;
                            });
                });
    }

    @Test public void recoveredRestFlushesTheLastShortVisitWhileAwaitingConfirmation() throws Exception {
        long age = REST_REQUIRED_MS + 15_000L;
        RestWindow rest = persistActiveRest(942L, age);
        long start = rest.startedAtWallMs + age - 8_000L;
        preferences.edit()
                .putLong("checkpointWallMs", start)
                .putLong("checkpointElapsedMs", SystemClock.elapsedRealtime() - 8_000L)
                .putBoolean("checkpointInteractionAvailable", true)
                .putString("checkpointForegroundPackage", SAFE)
                .commit();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 4_270L);
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
        assertTrue(tickWithScreenOn());
        assertEquals("RESTING", preferences.getString("blockState", ""));
        assertEquals(0L, preferences.getLong("graceUntil", 0L));
        assertTrue(preferences.getStringSet(UsageCheckpoint.KEY, Collections.emptySet())
                .contains(FlowRepository.dateFor(start + 1_000L) + "|" + TARGET + "|3270"));
    }

    @Test public void delayedEventCanCorrectEarlierWindowWithoutAddingBothTotals() throws Exception {
        RestWindow rest = persistActiveRest(904L);
        preferences.edit().putBoolean("monitoringEnabled", false).commit();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 5_999L);
        createServiceAndAwaitInitialLoad();
        RestCheatEvidence evidence = resetSessionEvidence();
        assertTrue(tickWithScreenOn());
        assertEquals(4_999L, evidence.snapshot().lastAccumulatedMs);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_PAUSED, rest.startedAtWallMs + 2_000L);
        assertTrue(tickWithScreenOn());
        assertEquals(1_000L, evidence.snapshot().lastAccumulatedMs);
        assertEquals("RESTING", preferences.getString("blockState", ""));
    }

    @Test public void activeMonitorIgnoresLockedTimeAndUsesCumulativeVisits() throws Exception {
        RestWindow rest = persistActiveRest(905L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 1_000L);
        addUsageEvent("android", UsageEvents.Event.SCREEN_NON_INTERACTIVE, rest.startedAtWallMs + 2_000L);
        addUsageEvent("android", UsageEvents.Event.SCREEN_INTERACTIVE, rest.startedAtWallMs + 12_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 13_000L);
        createServiceAndAwaitInitialLoad();
        RestCheatEvidence evidence = resetSessionEvidence();
        assertTrue(tickWithScreenOn());
        assertEquals(2_000L, evidence.snapshot().lastAccumulatedMs);
        assertEquals("RESTING", preferences.getString("blockState", ""));
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 15_200L);
        ShadowSystemClock.advanceBy(3_200L, TimeUnit.MILLISECONDS);
        assertTrue(tickWithScreenOn());
        assertEquals("IDLE", preferences.getString("blockState", ""));
    }

    @Test public void expiredPausedRestAwaitsConfirmationEvenAfterProcessRecovery() throws Exception {
        persistActiveRest(906L, REST_REQUIRED_MS + 15_000L);
        preferences.edit().putBoolean("monitoringEnabled", false).commit();
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
        assertTrue(tickWithScreenOn());
        assertEquals(0L, preferences.getLong("graceUntil", 0L));
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickWithScreenOn());
        assertEquals("RESTING", preferences.getString("blockState", ""));
        assertEquals(0L, preferences.getLong("graceUntil", 0L));
        assertEquals(906L, preferences.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L));
        assertEquals(0, (int) onMonitor(() -> FlowDatabase.get(context).flowDao()
                .countEventsSince("rest_complete", 0L)));
    }

    @Test public void unchangedTargetCountsOnlyTheRemainderOfTheTickThatEndsGrace() throws Exception {
        assertGraceRemainderAfter(2_000L);
    }

    @Test public void delayedTickCountsGraceRemainderOnceAfterVerifiedReplay() throws Exception {
        assertGraceRemainderAfter(24_000L);
    }

    private void assertGraceRemainderAfter(long intervalMs) throws Exception {
        ShadowSystemClock.advanceBy(45_000L, TimeUnit.MILLISECONDS);
        long deadline = System.currentTimeMillis() + 12_000L;
        preferences.edit().putString("blockState", "GRACE").putLong("graceUntil", deadline).commit();
        createServiceAndAwaitInitialLoad();
        // The installed trial had no app transitions between these samples.
        long first = deadline + 742L - intervalMs;
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, first - 1_000L);
        assertTrue(tickAt(first));
        assertEquals(0L, currentSession());
        ShadowSystemClock.advanceBy(intervalMs, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(deadline + 742L));
        assertEquals(742L, currentSession());
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(deadline + 2_742L));
        assertEquals(2_742L, currentSession());
    }

    @Test public void continuousTargetSettlesObservationWhenLiveTickSpansExpiry() throws Exception {
        assertObservationAtExpiry(2_000L);
    }

    @Test public void delayedReplaySettlesObservationBeforeDeadlineIsCleared() throws Exception {
        assertObservationAtExpiry(24_000L);
    }

    private void assertObservationAtExpiry(long intervalMs) throws Exception {
        // Assert this rest's outcome, not a previous case's same-day total.
        FlowRepository.get(context).clearAllBlocking();
        ShadowSystemClock.advanceBy(700_000L, TimeUnit.MILLISECONDS);
        long start = System.currentTimeMillis();
        long deadline = start + 1_500L;
        long sessionId = start - 700_000L;
        SharedPreferences.Editor edit = preferences.edit().putString("blockState", "GRACE")
                .putLong("graceUntil", deadline)
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_GRACE_UNTIL, deadline)
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, sessionId)
                .putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, sessionId)
                .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, deadline - 600_000L)
                .putLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, 585_000L)
                .putBoolean(FlowForegroundService.PREF_PULLBACK_SAW_TARGET, true)
                .putBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED, true);
        // Exercise both the elapsed-time receipt and the legacy wall-only receipt.
        if (intervalMs == 2_000L) {
            new AccessWindowClock(SystemClock.elapsedRealtime() - 598_500L,
                    BOOT_COUNT, 600_000L, sessionId).write(edit);
        }
        edit.commit();
        createServiceAndAwaitInitialLoad();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        ShadowSystemClock.advanceBy(intervalMs, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + intervalMs));

        assertEquals(intervalMs - 1_500L, currentSession());
        assertTrue(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, false));
        assertFalse(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS, true));
        assertEquals(586_500L, preferences.getLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, -1));
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + intervalMs + 2_000L));
        DailySummaryEntity summary = onMonitor(() -> FlowDatabase.get(context).flowDao()
                .summaryForDay(FlowRepository.dateFor(System.currentTimeMillis())));
        assertEquals(1, summary.pullbackOutcomeCount);
        assertEquals(0, summary.successfulPullbackCount);
        assertEquals(586L, summary.postRestTargetSeconds);
    }

    @Test public void aNewWindowCannotSettleAnOlderObservation() throws Exception {
        ShadowSystemClock.advanceBy(700_000L, TimeUnit.MILLISECONDS);
        long now = System.currentTimeMillis();
        long originalEnd = now + 1_500L;
        SharedPreferences.Editor edit = preferences.edit().putString("blockState", "GRACE")
                .putLong("graceUntil", originalEnd)
                .putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, 707L)
                .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, originalEnd - 600_000L);
        new AccessWindowClock(SystemClock.elapsedRealtime() - 598_500L,
                BOOT_COUNT, 600_000L, 708L).write(edit);
        edit.commit();
        createServiceAndAwaitInitialLoad();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, now - 300L);
        assertTrue(tickAt(now));
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(now + 2_000L));
        assertFalse(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, false));
        assertFalse(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED, false));
    }

    @Test public void enteringTargetAfterGraceDoesNotChargeTimeBeforeEntry() throws Exception {
        ShadowSystemClock.advanceBy(45_000L, TimeUnit.MILLISECONDS);
        long deadline = System.currentTimeMillis() + 12_000L;
        preferences.edit().putString("blockState", "GRACE").putLong("graceUntil", deadline).commit();
        createServiceAndAwaitInitialLoad();
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, deadline - 2_000L);
        assertTrue(tickAt(deadline - 1_000L));
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, deadline + 600L);
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(deadline + 1_000L));
        assertEquals(400L, currentSession());
    }

    @Test public void accessCountdownAppearsOnlyOverTargetsAndClearsWhenLeaving() throws Exception {
        ShadowSystemClock.advanceBy(45_000L, TimeUnit.MILLISECONDS);
        long now = System.currentTimeMillis();
        preferences.edit().putString("blockState", "GRACE").putLong("graceUntil", now + 70_000L).commit();
        createServiceAndAwaitInitialLoad();
        Object overlay = getField(service, "overlayController");
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, now - 9_000L);
        assertTrue(tickAt(now - 8_000L));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(getField(overlay, "graceCountdownBar") == null);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, now - 7_000L);
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(now - 6_000L));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(getField(overlay, "graceCountdownBar") != null);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, now - 5_000L);
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(now - 4_000L));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(getField(overlay, "graceCountdownBar") == null);
    }

    @Test public void pendingBlockerDoesNotHideActualUseBeforeItAttaches() throws Exception {
        ShadowSystemClock.advanceBy(45_000L, TimeUnit.MILLISECONDS);
        preferences.edit().putString("blockState", "BLOCKED").putString("blockedPackage", TARGET)
                .putLong("sessionMs", 1_801_000L).commit();
        createServiceAndAwaitInitialLoad();
        long start = System.currentTimeMillis() - 9_000L;
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        FlowOverlayController overlay = (FlowOverlayController) getField(service, "overlayController");
        assertFalse(overlay.isBlockerAttached());
        long initial = currentSession();
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 2_000L));
        assertEquals(initial + 2_000L, currentSession());
    }

    @Test public void visibleBlockerFreezesSessionAndDailyUsageAcrossDelayedTick() throws Exception {
        ShadowSystemClock.advanceBy(45_000L, TimeUnit.MILLISECONDS);
        preferences.edit().putString("blockState", "BLOCKED").putString("blockedPackage", TARGET)
                .putLong("sessionMs", 1_801_000L).commit();
        createServiceAndAwaitInitialLoad();
        long start = System.currentTimeMillis() - 31_000L;
        String day = FlowRepository.dateFor(start);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Object overlay = getField(service, "overlayController");
        assertTrue("test must display the full-screen blocker", getField(overlay, "blockerView") != null);
        long atBlock = currentSession();
        long usage = onMonitor(() -> FlowDatabase.get(context).flowDao().usageSeconds(day, TARGET));
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 2_000L));
        assertEquals(atBlock, currentSession());
        ShadowSystemClock.advanceBy(24_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 26_000L));
        assertEquals(atBlock, currentSession());
        assertEquals(usage, (long) onMonitor(() -> FlowDatabase.get(context).flowDao()
                .usageSeconds(day, TARGET)));
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 26_500L);
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 28_000L));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(getField(overlay, "blockerView") == null);
        assertEquals("BLOCKED", preferences.getString("blockState", ""));
        assertEquals(atBlock, currentSession());
    }

    @Test public void activeMonitorCountsShortIntervalsWithNoTargetAtEitherEndpoint() throws Exception {
        ShadowSystemClock.advanceBy(30_000L, TimeUnit.MILLISECONDS);
        createServiceAndAwaitInitialLoad();
        // Robolectric advances elapsedRealtime but not the JVM wall clock.
        long start = System.currentTimeMillis();
        String day = FlowRepository.dateFor(start);
        long before = onMonitor(() -> FlowDatabase.get(context).flowDao().usageSeconds(day, TARGET));
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 300L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 1_550L);
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 2_000L));
        assertEquals(1_250L, (long) onMonitor(() ->
                ((BlockStateMachine) getField(service, "machine")).getSessionMs()));
        assertEquals(1_250L, preferences.getLong("sessionMs", 0L));
        assertEquals(before + 1L, (long) onMonitor(() -> FlowDatabase.get(context).flowDao()
                .usageSeconds(day, TARGET)));
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 4_000L));
        assertEquals(before + 1L, (long) onMonitor(() -> FlowDatabase.get(context).flowDao()
                .usageSeconds(day, TARGET)));
        assertEquals(1_250L, (long) onMonitor(() ->
                ((BlockStateMachine) getField(service, "machine")).getSessionMs()));
    }

    @Test public void pausingProtectionKeepsActiveRestAndItsFrozenTargets() throws Exception {
        persistActiveRest(920L);
        createServiceAndAwaitInitialLoad();
        pauseProtection();
        assertFalse(preferences.getBoolean("monitoringEnabled", true));
        assertEquals("RESTING", preferences.getString("blockState", ""));
        assertEquals(920L, preferences.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L));
        assertTrue(onMonitor(() -> (Boolean) invoke(service, "hasActiveRestTargetSnapshot")));
    }

    @Test public void pausingProtectionPreservesEarnedGraceDeadline() throws Exception {
        long deadline = System.currentTimeMillis() + 60_000L;
        preferences.edit().putString("blockState", "GRACE")
                .putLong("graceUntil", deadline).commit();
        createServiceAndAwaitInitialLoad();
        pauseProtection();
        assertFalse(preferences.getBoolean("monitoringEnabled", true));
        assertEquals("GRACE", preferences.getString("blockState", ""));
        assertEquals(deadline, preferences.getLong("graceUntil", 0L));
        preferences.edit().putLong("graceUntil", System.currentTimeMillis() - 1L).commit();
        com.getcapacitor.JSObject snapshot = new NativeFlowServiceController(context)
                .blockState(preferences);
        assertEquals("IDLE", snapshot.getString("state"));
        assertEquals(0L, snapshot.getLong("graceUntil"));
    }

    @Test public void delayedStopDoesNotOverwriteANewerEnable() throws Exception {
        createServiceAndAwaitInitialLoad();
        preferences.edit().putBoolean("monitoringEnabled", false).commit();
        preferences.edit().putBoolean("monitoringEnabled", true).commit();
        onMonitor(() -> {
            invoke(service, "stopMonitoring", new Class<?>[]{int.class}, 1);
            return null;
        });
        assertTrue(preferences.getBoolean("monitoringEnabled", false));
        assertTrue(onMonitor(() -> (Boolean) getField(service, "monitoringEnabled")));
    }

    @Test public void erasedDataCannotFallBackToLiveRestOrTarget() throws Exception {
        persistActiveRest(921L);
        createServiceAndAwaitInitialLoad();
        assertEquals(BlockStateMachine.State.RESTING, FlowForegroundService.getState());
        FlowForegroundService.invalidateForDataClear();
        preferences.edit().clear().commit();
        com.getcapacitor.JSObject snapshot = new NativeFlowServiceController(context)
                .blockState(preferences);
        assertEquals("IDLE", snapshot.getString("state"));
        assertEquals(0L, snapshot.getLong("sessionSeconds"));
        assertEquals("", snapshot.getString("blockedPackage"));
    }

    private void pauseProtection() throws Exception {
        preferences.edit().putBoolean("monitoringEnabled", false).commit();
        onMonitor(() -> {
            invoke(service, "stopMonitoring", new Class<?>[]{int.class}, 1);
            return null;
        });
    }

    @Test public void settingsReloadPreservesUsageSinceLastCheckpoint() throws Exception {
        ShadowSystemClock.advanceBy(30_000L, TimeUnit.MILLISECONDS);
        createServiceAndAwaitInitialLoad();
        long start = System.currentTimeMillis() - 2_000L;
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 300L);
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 2_000L));
        assertEquals(1_700L, currentSession());
        preferences.edit().putInt("limitMinutes", 30).commit();
        onMonitor(() -> {
            invoke(service, "handleEngineCommand",
                    new Class<?>[]{String.class, long.class, String.class, String.class},
                    FlowForegroundService.ACTION_RELOAD, 0L, "", "");
            // Assert before the immediate monitor callback can cover up a lost checkpoint.
            assertEquals(1_700L, ((BlockStateMachine) getField(service, "machine")).getSessionMs());
            assertEquals(1_700L, preferences.getLong("sessionMs", 0L));
            return null;
        });
    }

    @Test public void rebootAfterPrefsCommitKeepsFractionAndDoesNotRepeatRoomWrite() throws Exception {
        String day = "2025-12-16";
        String key = UsageCheckpoint.key(day, TARGET);
        preferences.edit().putStringSet(UsageCheckpoint.KEY,
                Collections.singleton(key + "|1750")).commit();
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> {
            FlowDao dao = FlowDatabase.get(context).flowDao();
            assertEquals(1L, dao.usageSeconds(day, TARGET));
            UsageCheckpoint replay = UsageCheckpoint.read(preferences);
            replay.apply(dao);
            replay.apply(dao);
            assertEquals(1L, dao.usageSeconds(day, TARGET));
            replay.append(Collections.singletonMap(key, 250L), dao);
            replay.apply(dao);
            assertEquals(2L, dao.usageSeconds(day, TARGET));
            UsageCheckpoint.read(preferences).apply(dao);
            assertEquals(2L, dao.usageSeconds(day, TARGET));
            return null;
        });
    }

    @Test public void upgradePreservesExistingWholeSecondsAndRejectsInvalidRows() throws Exception {
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> {
            FlowDao dao = FlowDatabase.get(context).flowDao();
            String day = "2026-01-08";
            dao.addUsage(day, TARGET, 123L);
            preferences.edit().putStringSet(UsageCheckpoint.KEY,
                    new java.util.HashSet<>(java.util.Arrays.asList(
                            "broken", "bad|bad|bad", day + "|bad|oops", day + "|bad|-1"))).commit();
            UsageCheckpoint checkpoint = UsageCheckpoint.read(preferences);
            assertTrue(checkpoint.isEmpty());
            checkpoint.append(Collections.singletonMap(UsageCheckpoint.key(day, TARGET), 1_900L), dao);
            checkpoint.apply(dao);
            assertEquals(124L, dao.usageSeconds(day, TARGET));
            checkpoint.trimAfterSuccess("2026-01-09");
            assertTrue(checkpoint.isEmpty());
            return null;
        });
    }

    @Test public void oldServiceCannotRestoreUsageAfterDataClear() throws Exception {
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> {
            UsageAccumulator usage = (UsageAccumulator) getField(service, "usageAccumulator");
            usage.queueInterval(TARGET, 1_000L, 4_000L);
            FlowForegroundService.invalidateForDataClear();
            preferences.edit().clear().commit();
            invoke(service, "persistState", new Class<?>[]{boolean.class}, true);
            assertTrue(preferences.getAll().isEmpty());
            return null;
        });
    }

    @Test public void delayedMonitorIncludesShortVisitsInLastTenSecondsExactlyOnce() throws Exception {
        ShadowSystemClock.advanceBy(35_000L, TimeUnit.MILLISECONDS);
        createServiceAndAwaitInitialLoad();
        long start = System.currentTimeMillis() - 24_000L;
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 4_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 15_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 19_500L);
        ShadowSystemClock.advanceBy(24_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 24_000L));
        assertEquals(7_500L, currentSession());
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + 26_000L));
        assertEquals(7_500L, currentSession());
    }

    @Test public void sparseCheckAfterThirtyThreeSecondsInterruptsRestBeforeAnyUnlock() throws Exception {
        RestWindow rest = persistActiveRest(950L, 33_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 500L);
        createServiceAndAwaitInitialLoad();
        assertTrue(tickWithScreenOn());
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(950L, preferences.getLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L));
        assertEquals(0L, preferences.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L));
        assertEquals(0L, preferences.getLong("graceUntil", 0L));
        assertEquals(0L, preferences.getLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 0L));
        assertTrue(tickWithScreenOn());
        assertEquals(0L, preferences.getLong("graceUntil", 0L));
    }

    @Test public void workerGapAcrossSelfAndBackDoesNotCreditFlowBreakOrDoubleTheTail() throws Exception {
        long gap = 124_574L;
        ShadowSystemClock.advanceBy(gap + 10_000L, TimeUnit.MILLISECONDS);
        createServiceAndAwaitInitialLoad();
        long start = System.currentTimeMillis() - gap;
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        addUsageEvent(context.getPackageName(), UsageEvents.Event.ACTIVITY_RESUMED, start + 77_505L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + gap - 5_000L);
        ShadowSystemClock.advanceBy(gap, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + gap));
        // The real return to FlowBreak lasted more than 30s. Only the
        // final 5s belong to the new continuous session.
        assertEquals(5_000L, currentSession());
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + gap + 2_000L));
        assertEquals(7_000L, currentSession());
    }

    @Test public void suspendedWorkerReplaysTheTargetAndDoesNotInventUseOnHome() throws Exception {
        long gap = 100_635L;
        ShadowSystemClock.advanceBy(gap + 10_000L, TimeUnit.MILLISECONDS);
        createServiceAndAwaitInitialLoad();
        long start = System.currentTimeMillis() - gap;
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, start + 79_459L);
        ShadowSystemClock.advanceBy(gap, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + gap));
        assertEquals(78_459L, currentSession());
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(start + gap + 2_000L));
        assertEquals(78_459L, currentSession());
    }

    @Test public void aWallClockJumpCannotInflateReplayedUsage() throws Exception {
        ShadowSystemClock.advanceBy(40_000L, TimeUnit.MILLISECONDS);
        createServiceAndAwaitInitialLoad();
        long start = System.currentTimeMillis() - 55_000L;
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, start - 1_000L);
        assertTrue(tickAt(start));
        ShadowSystemClock.advanceBy(15_000L, TimeUnit.MILLISECONDS);
        assertTrue(!tickAt(start + 55_000L));
        assertEquals(0L, currentSession());
    }

    @Test public void recoveredRestChecksVisitsUpToSettlementEvenAfterTimerZero() throws Exception {
        RestWindow rest = persistActiveRest(918L, REST_REQUIRED_MS + 16_000L);
        preferences.edit().putBoolean("monitoringEnabled", false).commit();
        long end = rest.startedAtWallMs + REST_REQUIRED_MS;
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, end + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, end + 7_000L);
        createServiceAndAwaitInitialLoad();
        assertTrue(tickWithScreenOn());
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(918L, preferences.getLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L));
        assertEquals(0L, preferences.getLong("graceUntil", 0L));
    }

    @Test public void monitoredRestContinuesCheckingAfterTimerZeroUntilUserSubmits() throws Exception {
        RestWindow rest = persistActiveRest(919L, REST_REQUIRED_MS - 1_000L);
        createServiceAndAwaitInitialLoad();
        long end = rest.startedAtWallMs + REST_REQUIRED_MS;
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, end - 10_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, end - 6_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, end + 500L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, end + 2_500L);
        // Keep the injected elapsed time within Robolectric's wall-clock tolerance.
        ShadowSystemClock.advanceBy(4_000L, TimeUnit.MILLISECONDS);
        assertTrue(tickAt(end + 3_000L));
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(919L, preferences.getLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L));
    }

    private long currentSession() throws Exception {
        return onMonitor(() -> ((BlockStateMachine) getField(service, "machine")).getSessionMs());
    }

    private long fixtureWall;

    private String promptRound(boolean delivered) throws Exception {
        ShadowSystemClock.advanceBy(80_000L, TimeUnit.MILLISECONDS);
        fixtureWall = System.currentTimeMillis();
        preferences.edit().putString("blockState", "IDLE").putLong("sessionMs", 239_000L)
                .putInt("limitMinutes", 5).putBoolean("serviceConfigured", true).commit();
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 100L);
        assertTrue(tickAt(fixtureWall));
        advance(2_000L);
        assertEquals("PERCEPTION", preferences.getString("blockState", ""));
        String key = (String) getField(service, "promptKey");
        assertFalse(key.isEmpty());
        if (delivered) {
            invoke(service, "prompted", new Class<?>[]{BlockStateMachine.State.class, String.class},
                    BlockStateMachine.State.PERCEPTION, key);
        }
        onMonitor(() -> null);
        return key;
    }

    private void advance(long ms) throws Exception {
        ShadowSystemClock.advanceBy(ms, TimeUnit.MILLISECONDS);
        fixtureWall += ms;
        assertTrue(tickAt(fixtureWall));
    }

    @Test public void firstPromptPublishesStageBeforeDispatchToMain() throws Exception {
        assertPublishedBeforeFirstPost(false);
    }

    @Test public void firstPromptFromVerifiedIntervalPublishesStageBeforeDispatchToMain() throws Exception {
        assertPublishedBeforeFirstPost(true);
    }

    private void seedNearFirstPrompt() throws Exception {
        ShadowSystemClock.advanceBy(80_000L, TimeUnit.MILLISECONDS);
        fixtureWall = System.currentTimeMillis();
        preferences.edit().putString("blockState", "IDLE").putLong("sessionMs", 239_000L)
                .putInt("limitMinutes", 5).putBoolean("serviceConfigured", true).commit();
        createServiceAndAwaitInitialLoad();
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 100L);
        assertTrue(tickAt(fixtureWall));
    }

    @Test public void replayedPromptsOnlyOfferTheLastRoundsFallback() throws Exception {
        allowAlerts();
        seedNearFirstPrompt();
        FlowRepository.get(context).awaitWrites();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 2_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 34_000L);
        advance(285_000L);
        assertEquals(BlockStateMachine.State.PERCEPTION, FlowForegroundService.getState());
        ShadowSettings.setCanDrawOverlays(false);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        android.app.Notification alert = stageAlert();
        assertTrue("An older prompt cannot consume the current fallback", alert != null);
        assertEquals(FlowNotificationController.CHANNEL_ALERT, alert.getChannelId());
        FlowRepository.get(context).awaitWrites();
        DailySummaryEntity day = onMonitor(() -> FlowDatabase.get(context).flowDao()
                .summaryForDay(FlowRepository.today()));
        assertEquals("Both threshold crossings must still be recorded", 2, day.interventionCount);
    }

    private void assertPublishedBeforeFirstPost(boolean resumed) throws Exception {
        seedNearFirstPrompt();
        AtomicReference<BlockStateMachine.State> first = new AtomicReference<>();
        // A free UI thread can read the stage the instant the worker posts its task.
        setField(service, "mainHandler", new android.os.Handler(Looper.getMainLooper()) {
            @Override public boolean sendMessageAtTime(android.os.Message msg, long at) {
                if (at <= SystemClock.uptimeMillis()) first.compareAndSet(null, FlowForegroundService.getState());
                return super.sendMessageAtTime(msg, at);
            }
        });
        if (resumed) addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 1_500L);
        advance(2_000L);
        assertEquals(BlockStateMachine.State.PERCEPTION, first.get());
    }

    private void allowAlerts() {
        android.app.Application app = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
    }

    private android.app.Notification stageAlert() {
        return Shadows.shadowOf(context.getSystemService(android.app.NotificationManager.class))
                .getNotification(FlowNotificationController.ALERT_NOTIFICATION_ID);
    }

    @Test public void slowMainThreadDoesNotCoverTheFirstHintWithASecondBanner() throws Exception {
        allowAlerts();
        promptRound(false);
        // Let both the show request and the old fallback deadline become due before handling either.
        ShadowSystemClock.advanceBy(500L, TimeUnit.MILLISECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        FlowOverlayController overlay = (FlowOverlayController) getField(service, "overlayController");
        assertTrue(overlay.isStageVisible(BlockStateMachine.State.PERCEPTION));
        assertEquals(FlowNotificationController.CHANNEL_SERVICE, stageAlert().getChannelId());
    }

    @Test public void immediateChoiceDoesNotReopenAsAHeadsUpAlert() throws Exception {
        allowAlerts();
        promptRound(false);
        org.robolectric.shadows.ShadowLooper main = Shadows.shadowOf(Looper.getMainLooper());
        main.idleFor(500L, TimeUnit.MILLISECONDS);
        for (int i = 0; i < 30; i++) advance(2_000L);
        main.idle();
        FlowOverlayController overlay = (FlowOverlayController) getField(service, "overlayController");
        assertTrue(overlay.isStageVisible(BlockStateMachine.State.COGNITION));
        ((ChoicePromptView) getField(overlay, "warningBar")).finish.performClick();
        main.idleFor(500L, TimeUnit.MILLISECONDS);
        assertFalse(overlay.isStageVisible(BlockStateMachine.State.COGNITION));
        android.app.Notification alert = stageAlert();
        assertTrue(alert == null || FlowNotificationController.CHANNEL_SERVICE.equals(alert.getChannelId()));
    }

    @Test public void acceptedFallbackReplacesOnlyItsOwnStage() throws Exception {
        allowAlerts();
        String key = promptRound(false);
        FlowOverlayController overlay = (FlowOverlayController) getField(service, "overlayController");
        ShadowSettings.setCanDrawOverlays(false);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        assertEquals(FlowNotificationController.CHANNEL_ALERT, stageAlert().getChannelId());
        ShadowSettings.setCanDrawOverlays(true);
        advance(2_000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse(overlay.isStageVisible(BlockStateMachine.State.PERCEPTION));
        for (int i = 0; i < 30; i++) advance(2_000L);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        assertEquals(key, getField(service, "promptKey"));
        assertTrue(overlay.isStageVisible(BlockStateMachine.State.COGNITION));
        assertEquals(FlowNotificationController.CHANNEL_SERVICE, stageAlert().getChannelId());
    }

    @Test public void rejectedFallbackAllowsTheNextOverlayAttempt() throws Exception {
        allowAlerts();
        promptRound(false);
        context.getSystemService(android.app.NotificationManager.class)
                .deleteNotificationChannel(FlowNotificationController.CHANNEL_ALERT);
        ShadowSettings.setCanDrawOverlays(false);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        assertTrue(stageAlert() == null);
        ShadowSettings.setCanDrawOverlays(true);
        advance(2_000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(((FlowOverlayController) getField(service, "overlayController"))
                .isStageVisible(BlockStateMachine.State.PERCEPTION));
    }

    @Test public void onlyObservedPromptCountsAndReloadDoesNotEraseItsAnchor() throws Exception {
        String key = promptRound(true);
        onMonitor(() -> invoke(service, "load"));
        assertEquals(key, getField(service, "promptKey"));
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 200L);
        for (int i = 0; i < 15; i++) advance(2_000L);
        assertEquals(0, count("early_stop"));
        advance(2_000L);
        assertEquals(1, count("early_stop"));
        assertEquals(0, count("natural_rest"));
        assertEquals(0, count("rest_complete"));
        assertEquals(0L, currentSession());
        advance(2_000L);
        assertEquals(1, count("early_stop"));
    }

    @Test public void restoredChoiceIsActionableAgainWithoutReplayingTheThreshold() throws Exception {
        ShadowSystemClock.advanceBy(80_000L, TimeUnit.MILLISECONDS);
        fixtureWall = System.currentTimeMillis();
        preferences.edit().putString("blockState", "COGNITION").putLong("sessionMs", 305_000L)
                .putInt("limitMinutes", 5).putBoolean("serviceConfigured", true).commit();
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 100L);
        assertTrue(tickAt(fixtureWall));
        advance(2_000L);
        assertEquals("COGNITION", preferences.getString("blockState", ""));
        String key = (String) getField(service, "promptKey");
        assertFalse(key.isEmpty());
        assertTrue(FlowForegroundService.isCurrentPrompt(key));
        long beforeReload = currentSession();
        assertTrue(beforeReload > 305_000L);
        onMonitor(() -> {
            invoke(service, "handleEngineCommand",
                    new Class<?>[]{String.class, long.class, String.class, String.class},
                    FlowForegroundService.ACTION_RELOAD, 0L, "", "");
            // This fixture provides each clock edge explicitly below. Do not run a second
            // scheduler against the same Robolectric clock while injecting UsageEvents.
            invoke(service, "stopMonitorLoop", new Class<?>[]{String.class}, "fixture");
            assertEquals(key, getField(service, "promptKey"));
            assertEquals(beforeReload, preferences.getLong("sessionMs", 0L));
            return null;
        });
        assertEquals(0, count("early_stop"));
        assertEquals(0, count("block_attempt"));
        invoke(service, "prompted", new Class<?>[]{BlockStateMachine.State.class, String.class},
                BlockStateMachine.State.COGNITION, key);
        assertEquals(key, onMonitor(() -> ((PauseEvidence) getField(service, "pauseEvidence")).key()));
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 200L);
        for (int i = 0; i < 16; i++) {
            advance(2_000L);
            if (i < 15) assertEquals("before 30s, tick " + i, key,
                    onMonitor(() -> ((PauseEvidence) getField(service, "pauseEvidence")).key()));
        }
        assertEquals(1, count("early_stop"));
        assertFalse(FlowForegroundService.isCurrentPrompt(key));
        assertEquals(0L, currentSession());
        onMonitor(() -> {
            DailySummaryEntity summary = FlowDatabase.get(context).flowDao().summaryForDay(FlowRepository.today());
            assertTrue(summary == null || summary.interventionCount == 0);
            return null;
        });
    }

    @Test public void undeliveredThresholdIsNeverCountedAsAnEarlyStop() throws Exception {
        promptRound(false);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 200L);
        for (int i = 0; i < 19; i++) advance(2_000L);
        assertEquals(0, count("early_stop"));
    }

    @Test public void quickVisitToHomeIsNotAnEarlyStopButSubsequentLockCanBe() throws Exception {
        promptRound(true);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 200L);
        for (int i = 0; i < 13; i++) advance(2_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 200L);
        advance(2_000L);
        advance(2_000L);
        assertEquals(0, count("early_stop"));
        screenOff();
        addUsageEvent("android", UsageEvents.Event.SCREEN_INTERACTIVE, fixtureWall + 31_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 31_100L);
        advance(32_000L);
        assertEquals(1, count("early_stop"));
        assertEquals(0, count("natural_rest"));
    }

    private void observeFromRecentCompletion(long checkpointAge, int boot) throws Exception {
        observeFromRecentCompletion(checkpointAge, boot, 598_500L);
    }

    private void observeFromRecentCompletion(long checkpointAge, int boot, long observationAge)
            throws Exception {
        ShadowSystemClock.advanceBy(700_000L, TimeUnit.MILLISECONDS);
        fixtureWall = System.currentTimeMillis();
        long ticks = SystemClock.elapsedRealtime();
        preferences.edit().putString("blockState", "IDLE").putBoolean("serviceConfigured", true)
                .putLong("checkpointWallMs", fixtureWall - checkpointAge)
                .putLong("checkpointElapsedMs", ticks - checkpointAge)
                .putBoolean("checkpointInteractionAvailable", false)
                .putString("checkpointForegroundPackage", "")
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 881L)
                .putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, 881L)
                .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, fixtureWall - observationAge)
                .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_ELAPSED, ticks - observationAge)
                .putInt(FlowForegroundService.PREF_PULLBACK_BOOT, boot).commit();
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
    }

    @Test public void stayingUnderTheBlockerIsNotLeavingAfterAReturn() throws Exception {
        // The new 10-minute observation can span another block at a 5-minute limit.
        preferences.edit().putInt("limitMinutes", 5).putLong("sessionMs", 359_000L).commit();
        observeFromRecentCompletion(500L, BOOT_COUNT, 380_000L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 200L);
        assertTrue(tickAt(fixtureWall));
        advance(2_000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(((FlowOverlayController) getField(service, "overlayController")).isBlockerAttached());
        long atBlock = currentSession();
        for (int i = 0; i < 18; i++) advance(2_000L);
        assertEquals(atBlock, currentSession());
        assertEquals(1, count("post_rest_return"));
        assertEquals(0, count("pullback_success"));

        // Actually leave the covered target, then remain away for the full interval.
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall + 200L);
        advance(2_000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        for (int i = 0; i < 14; i++) advance(2_000L);
        assertEquals(0, count("pullback_success"));
        advance(2_000L);
        assertEquals(1, count("pullback_success"));
        assertEquals(atBlock, currentSession());
    }

    @Test public void observationDoesNotGiveExtraAccessOrConsumeTheNextSession() throws Exception {
        observeFromRecentCompletion(500L, BOOT_COUNT);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 200L);
        assertTrue(tickAt(fixtureWall));
        advance(2_000L);
        assertEquals(2_000L, currentSession());
        assertEquals(0, preferences.getLong("graceUntil", -1L));
        assertTrue(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, false));
        assertFalse(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS, true));
        assertEquals(1_500L, preferences.getLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, -1));
    }

    @Test public void afterRebootCannotClaimACompletedObservation() throws Exception {
        observeFromRecentCompletion(500L, BOOT_COUNT - 1);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 200L);
        assertTrue(tickAt(fixtureWall));
        advance(2_000L);
        assertFalse(preferences.contains(FlowForegroundService.PREF_PULLBACK_SESSION_ID));
    }

    @Test public void aLongUnverifiedColdGapDoesNotBecomeATenMinuteSuccess() throws Exception {
        observeFromRecentCompletion(595_000L, BOOT_COUNT);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 200L);
        assertTrue(tickAt(fixtureWall));
        advance(2_000L);
        assertFalse(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, false));
        assertFalse(preferences.getBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS, false));
    }

    private void startBlocked(boolean standard) throws Exception {
        ShadowSystemClock.advanceBy(40_000L, TimeUnit.MILLISECONDS);
        fixtureWall = System.currentTimeMillis();
        preferences.edit().putString("blockState", "BLOCKED").putLong("sessionMs", 1_800_000L)
                .putString("blockedPackage", TARGET).putBoolean("serviceConfigured", true)
                .putBoolean(BreakPlan.NATURAL, standard).putInt("restDuration", 120).commit();
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
    }

    private void screenOff() throws Exception {
        addUsageEvent("android", UsageEvents.Event.SCREEN_NON_INTERACTIVE, fixtureWall - 1);
        onMonitor(() -> invoke(service, "handleScreenOff", new Class<?>[]{long.class}, fixtureWall));
    }

    @Test public void cancellingGuidanceDoesNotRecordTheSameBlockTwice() throws Exception {
        preferences.edit().putLong("sessionMs", 1_800_000L)
                .putString("blockedPackage", TARGET).putBoolean("serviceConfigured", true).commit();
        RestWindow rest = persistActiveRest(984L);
        preferences.edit().putString(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, "cancel").commit();
        createServiceAndAwaitInitialLoad();
        onMonitor(() -> { FlowDatabase.get(context).flowDao().clearAll(); return null; });
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 100L);
        fixtureWall = System.currentTimeMillis();
        assertTrue(tickAt(fixtureWall));
        assertEquals("RESTING", preferences.getString("blockState", ""));
        assertTrue(onMonitor(() -> (Boolean) invoke(service, "cancelRestOnMonitor",
                new Class<?>[]{long.class, String.class}, 984L, "cancel")));
        assertEquals("BLOCKED", preferences.getString("blockState", ""));
        advance(2_000L);
        FlowRepository.get(context).awaitWrites();
        assertEquals(0, count("block_attempt"));
        assertEquals(0, count("rest_complete"));
        assertEquals("BLOCKED", preferences.getString("blockState", ""));
    }

    @Test public void standardSleepResetsBlockWithoutIssuingAccessOrPoints() throws Exception {
        startBlocked(true);
        screenOff();
        ShadowSystemClock.advanceBy(125_000L, TimeUnit.MILLISECONDS);
        fixtureWall += 125_000L;
        addUsageEvent("android", UsageEvents.Event.SCREEN_INTERACTIVE, fixtureWall - 200);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 100);
        assertTrue(tickAt(fixtureWall));
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(0L, preferences.getLong("graceUntil", 0L));
        assertEquals(0L, preferences.getLong("sessionMs", 1L));
        assertTrue(tickAt(fixtureWall));
        assertEquals(1, count("natural_rest"));
        assertEquals(0, count("rest_complete"));
        assertEquals(0, count("early_stop"));
        ShadowSystemClock.advanceBy(2_000L, TimeUnit.MILLISECONDS);
        fixtureWall += 2_000L;
        assertTrue(tickAt(fixtureWall));
        assertEquals(2L, FlowForegroundService.getSessionSeconds());
    }

    @Test public void strictStillRequiresExplicitRestAfterScreenOff() throws Exception {
        startBlocked(false);
        screenOff();
        ShadowSystemClock.advanceBy(601_000L, TimeUnit.MILLISECONDS);
        fixtureWall += 601_000L;
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 50L);
        assertTrue(tickAt(fixtureWall));
        assertEquals("BLOCKED", preferences.getString("blockState", ""));
        assertEquals(0, count("natural_rest"));
    }

    @Test public void missingOffEdgeOrEarlyReturnCannotReleaseBlock() throws Exception {
        startBlocked(true);
        screenOff();
        ShadowSystemClock.advanceBy(126_000L, TimeUnit.MILLISECONDS);
        fixtureWall += 126_000L;
        addUsageEvent("android", UsageEvents.Event.SCREEN_INTERACTIVE, fixtureWall - 10_000);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 9_000);
        assertTrue(tickAt(fixtureWall));
        assertEquals("BLOCKED", preferences.getString("blockState", ""));
        assertEquals(0, count("natural_rest"));
    }

    @Test public void ordinaryExitCanQualifyInStandardModeOnlyWithAContinuousTrace() throws Exception {
        startBlocked(true);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 50);
        for (int i = 0; i < 30; i++) {
            assertTrue(tickAt(fixtureWall));
            assertEquals("BLOCKED", preferences.getString("blockState", ""));
            ShadowSystemClock.advanceBy(4_000L, TimeUnit.MILLISECONDS);
            fixtureWall += 4_000L;
        }
        assertTrue(tickAt(fixtureWall));
        assertEquals("IDLE", preferences.getString("blockState", ""));
        assertEquals(1, count("natural_rest"));
    }

    @Test public void pendingManualRestTakesPriorityOverNaturalRest() throws Exception {
        startBlocked(true);
        screenOff();
        ShadowSystemClock.advanceBy(121_000L, TimeUnit.MILLISECONDS);
        fixtureWall += 121_000L;
        assertTrue(RestBeginRequestTokenStore.persistLatestRequest(preferences, "incoming"));
        assertTrue(RestBeginRequestTokenStore.isPendingCurrentRequest(preferences, "incoming"));
        addUsageEvent("android", UsageEvents.Event.SCREEN_INTERACTIVE, fixtureWall - 200);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, fixtureWall - 100);
        assertTrue(tickAt(fixtureWall));
        assertEquals("BLOCKED", preferences.getString("blockState", ""));
        assertEquals(0, count("natural_rest"));
    }

    private int count(String type) throws Exception {
        return onMonitor(() -> FlowDatabase.get(context).flowDao().countEventsSince(type, 0L));
    }

    private boolean tickWithScreenOn() throws Exception {
        return tickAt(System.currentTimeMillis());
    }

    private boolean tickAt(long wallMs) throws Exception {
        return onMonitor(() -> {
            setField(service, "screenOn", true);
            setField(service, "keyguardManager", null);
            return (Boolean) invoke(service, "tick", new Class<?>[]{long.class, long.class},
                    wallMs, SystemClock.elapsedRealtime());
        });
    }

    @Test public void pendingRestWindowReplayRecordsVerifiedHistoricalEvidence() throws Exception {
        RestWindow rest = persistActiveRest(902L);
        addUsageEvent(TARGET, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 1_000L);
        addUsageEvent(SAFE, UsageEvents.Event.ACTIVITY_RESUMED, rest.startedAtWallMs + 5_000L);
        createServiceAndAwaitInitialLoad();
        RestCheatEvidence evidence = resetSessionEvidence();

        assertEquals(BlockStateMachine.State.RESTING,
                onMonitor(() -> ((BlockStateMachine) getField(service, "machine")).getState()));

        Object outcome = onMonitor(() -> invoke(
                service,
                "replayRestWindowHistory",
                new Class<?>[]{long.class, long.class},
                System.currentTimeMillis(),
                SystemClock.elapsedRealtime()
        ));

        assertEquals("REPLAYED", outcome.toString());
        RestCheatEvidence.Snapshot snapshot = evidence.snapshot();
        assertEquals("HISTORICAL_REPLAY", snapshot.lastSource);
        assertEquals(VERIFIED_TARGET_MS, snapshot.sessionHistoricalReplayMs);
        assertEquals(VERIFIED_TARGET_MS, snapshot.lastAccumulatedMs);
    }

    private RestWindow persistActiveRest(long sessionId) {
        return persistActiveRest(sessionId, 15_000L);
    }

    private RestWindow persistActiveRest(long sessionId, long ageMs) {
        // Advance the Robolectric clock so the persisted monotonic anchor remains
        // positive even when the test runner starts elapsedRealtime near zero.
        ShadowSystemClock.advanceBy(ageMs + 15_000L, TimeUnit.MILLISECONDS);
        long nowWallMs = System.currentTimeMillis();
        long nowElapsedMs = SystemClock.elapsedRealtime();
        long startedAtWallMs = nowWallMs - ageMs;
        long startedAtElapsedMs = nowElapsedMs - ageMs;
        int currentBootCount = RestSessionClock.currentBootCount(context);
        assertTrue("Robolectric boot count must be available", currentBootCount >= 0);

        FlowServiceStateStore store = new FlowServiceStateStore(context);
        assertTrue("test fixture must persist a valid REST session", store.persistBeginRest(
                startedAtWallMs,
                REST_REQUIRED_MS,
                sessionId,
                false,
                true,
                SAFE,
                "",
                Collections.singleton(TARGET),
                startedAtElapsedMs,
                currentBootCount
        ));
        return new RestWindow(startedAtWallMs);
    }

    private void createServiceAndAwaitInitialLoad() throws Exception {
        serviceController = Robolectric.buildService(FlowForegroundService.class).create();
        service = serviceController.get();
        onMonitor(() -> null);
    }

    private RestCheatEvidence resetSessionEvidence() throws Exception {
        Field field = FlowForegroundService.class.getDeclaredField("restCheatEvidence");
        field.setAccessible(true);
        RestCheatEvidence evidence = (RestCheatEvidence) field.get(null);
        evidence.onRestStarted();
        assertEquals("AWAITING_NATIVE_OBSERVATION", evidence.snapshot().lastSource);
        return evidence;
    }

    private void addUsageEvent(String packageName, int eventType, long at) throws Exception {
        UsageEvents.Event event = new UsageEvents.Event();
        setField(event, "mPackage", packageName);
        setField(event, "mClass", "MainActivity");
        setField(event, "mTimeStamp", at);
        setField(event, "mEventType", eventType);
        Shadows.shadowOf(usageStatsManager).addEvent(event);
    }

    private static Object invoke(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    private static Object invoke(
            Object target,
            String name,
            Class<?>[] parameterTypes,
            Object... arguments
    ) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return method.invoke(target, arguments);
    }

    private <T> T onMonitor(Callable<T> operation) throws Exception {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Method post = FlowForegroundService.class.getDeclaredMethod(
                "postMonitorCommand", Runnable.class
        );
        post.setAccessible(true);
        boolean queued = (Boolean) post.invoke(service, (Runnable) () -> {
            try {
                result.set(operation.call());
            } catch (Throwable error) {
                failure.set(error);
            } finally {
                completed.countDown();
            }
        });
        assertTrue("monitor worker should accept the test command", queued);
        assertTrue("monitor worker command should complete", completed.await(10L, TimeUnit.SECONDS));
        if (failure.get() != null) {
            throw new AssertionError("Monitor test command failed", failure.get());
        }
        return result.get();
    }

    private static Object getField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void setField(Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static final class RestWindow {
        final long startedAtWallMs;

        RestWindow(long startedAtWallMs) {
            this.startedAtWallMs = startedAtWallMs;
        }
    }
}
