package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowUsageStatsManager;

/**
 * ForegroundUsageDetector ???????? bootstrap??????????/???
 * ???? ShadowUsageStatsManager.addEvent ??????? queryEvents ???
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ForegroundUsageDetectorTest {
    private static final long NOW = 1_000_000_000L;

    private ShadowUsageStatsManager shadow;

    @Before public void setUp() {
        UsageStatsManager manager = ApplicationProvider.getApplicationContext()
                .getSystemService(UsageStatsManager.class);
        shadow = Shadows.shadowOf(manager);
    }

    @After public void tearDown() {
        shadow.reset();
    }

    private static ForegroundUsageDetector detector() {
        Context context = ApplicationProvider.getApplicationContext();
        return new ForegroundUsageDetector(context);
    }

    private void event(String pkg, String cls, int type, long ts) {
        // Event 的字段在 SDK stub 中不可见，通过反射填充（字段名与
        // ShadowUsageStatsManager 内部读取一致：mPackage/mClass/mTimeStamp/mEventType）。
        UsageEvents.Event event = new UsageEvents.Event();
        try {
            setField(event, "mPackage", pkg);
            setField(event, "mClass", cls);
            setField(event, "mTimeStamp", ts);
            setField(event, "mEventType", type);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        shadow.addEvent(event);
    }

    private static void setField(Object target, String name, Object value)
            throws ReflectiveOperationException {
        java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test public void coldStartIdentifiesTargetAlreadyInForeground() {
        // 冷启动：目标应用已在前台，事件流以旧实例的 STOPPED 收尾
        event("com.example.video", "BrowserActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 60_000L);
        event("com.example.video", "MainActivity", UsageEvents.Event.ACTIVITY_STOPPED, NOW - 59_000L);
        assertEquals("com.example.video", detector().detect(NOW));
    }

    @Test public void samePackageHandoverIsRecognizedAcrossDetectRounds() {
        event("com.example.video", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 10_000L);
        event("com.example.video", "MainActivity", UsageEvents.Event.ACTIVITY_PAUSED, NOW - 9_000L);
        event("com.example.video", "BrowserActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 8_000L);
        event("com.example.video", "MainActivity", UsageEvents.Event.ACTIVITY_STOPPED, NOW - 7_000L);
        ForegroundUsageDetector detector = detector();
        // 第一轮只看到一半事件：Main RESUMED + Main PAUSED -> 前台未知
        assertEquals("", detector.detect(NOW - 8_500L));
        // 最迟下一轮必须识别仍在前台的同一包
        assertEquals("com.example.video", detector.detect(NOW));
    }

    @Test public void bootstrapRetriesUntilRecentResumeIsObserved() {
        ForegroundUsageDetector detector = detector();
        // 最迟下一轮必须识别仍在前台的同一包
        assertEquals("", detector.detect(NOW - 10_000L));
        // 新事件到达后，下一轮识别
        event("com.example.video", "BrowserActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 5_000L);
        assertEquals("com.example.video", detector.detect(NOW));
    }

    @Test public void screenOffResetClearsForegroundUntilNewEvents() {
        event("com.example.video", "BrowserActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 60_000L);
        ForegroundUsageDetector detector = detector();
        assertEquals("com.example.video", detector.detect(NOW));

        detector.reset(); // 屏幕关闭语义
        assertEquals("", detector.detect(NOW + 1_000L));
        event("com.example.video", "BrowserActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 2_000L);
        assertEquals("com.example.video", detector.detect(NOW + 3_000L));
    }

    @Test public void integrityResetForcesFullLookbackBootstrap() {
        ForegroundUsageDetector detector = detector();
        detector.resetCursor(NOW);

        detector.resetForIntegrityFailure();

        assertEquals(0L, detector.getCursor());
    }

    @Test public void crossPackageSwitchUpdatesForeground() {
        event("com.example.video", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 20_000L);
        event("com.example.video", "MainActivity", UsageEvents.Event.ACTIVITY_PAUSED, NOW - 15_000L);
        event("com.android.chrome", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 10_000L);
        assertEquals("com.android.chrome", detector().detect(NOW));
    }

    @Test public void cursorAdvancesPastNowAndLastUsageEventIsTracked() {
        event("com.example.video", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 30_000L);
        ForegroundUsageDetector detector = detector();
        detector.detect(NOW);
        assertEquals(NOW - 30_000L, detector.getLastUsageEventAt());
        assertEquals(true, detector.getCursor() >= NOW);
    }

    @Test public void clockRollbackRebasesTheCursorAndDetectsLeavingTheTarget() {
        long hour = 3_600_000L;
        event("clock", "Clock", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 120_000L);
        ForegroundUsageDetector detector = detector();
        assertEquals("clock", detector.detect(NOW));
        assertEquals("clock", detector.detect(NOW + hour));

        // An empty incremental query with a future begin time must not pin Clock
        // to the foreground for the next hour. Rebuild from the older resume.
        assertEquals("clock", detector.detect(NOW + 1_000L));
        assertTrue(detector.wasLastLiveUsageQuerySuccessful());
        assertEquals(NOW + 1_000L, detector.getCursor());
        event("clock", "Clock", UsageEvents.Event.ACTIVITY_PAUSED, NOW + 2_000L);
        event("com.flowbreak.app.cn", "Main", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 2_001L);
        assertEquals("com.flowbreak.app.cn", detector.detect(NOW + 3_000L));
        event("home", "Home", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 4_000L);
        assertEquals("home", detector.detect(NOW + 5_000L));
    }

    @Test public void rollbackDropsFutureTrackerCacheAndDiagnosticEvenInsideTheOverlap() {
        event("clock", "Clock", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 4_000L);
        ForegroundUsageDetector detector = detector();
        assertEquals("clock", detector.detect(NOW + 5_000L));

        assertEquals("", detector.detect(NOW));
        assertEquals(0, detector.recentEventCacheSizeForTest());
        assertEquals(0L, detector.getLastUsageEventAt());
        event("home", "Home", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 500L);
        assertEquals("home", detector.detect(NOW + 1_000L));
        assertEquals(NOW + 500L, detector.getLastUsageEventAt());
    }

    @Test public void rollbackRecoversTheCurrentForegroundEvenIfTheNextQueryIsEmpty() {
        event("clock", "Clock", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 3_500_000L);
        event("reader", "Book", UsageEvents.Event.ACTIVITY_RESUMED, NOW - 120_000L);
        ForegroundUsageDetector detector = detector();
        assertEquals("clock", detector.detect(NOW + 3_600_000L));
        assertEquals("reader", detector.detect(NOW));
        assertEquals("reader", detector.detect(NOW + 15_000L));
        assertEquals(NOW - 120_000L, detector.getLastUsageEventAt());
    }

    @Test public void lateVisibleForegroundEventBeforeCursorIsRecovered() {
        event("com.flowbreak.app.cn", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("com.flowbreak.app.cn", detector.detect(NOW + 500L));

        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 300L);
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 2_500L));
    }

    @Test public void targetEventAfterCursorIsObserved() {
        event("com.flowbreak.app.cn", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("com.flowbreak.app.cn", detector.detect(NOW + 500L));

        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 700L);
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 2_500L));
    }

    @Test public void sameTimestampNewForegroundEventsPreserveQueryOrder() {
        event("com.flowbreak.app.cn", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("com.flowbreak.app.cn", detector.detect(NOW + 500L));

        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 700L);
        event("com.example.reader", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 700L);
        assertEquals("com.example.reader", detector.detect(NOW + 2_500L));
    }

    @Test public void sameTimestampPauseThenOtherResumePreservesOrder() {
        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 500L));

        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_PAUSED, NOW + 700L);
        event("com.android.launcher3", "Launcher", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 700L);
        assertEquals("com.android.launcher3", detector.detect(NOW + 2_500L));
    }

    @Test public void lateIrrelevantEventDoesNotEnterForegroundRecoveryCache() {
        event("com.flowbreak.app.cn", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("com.flowbreak.app.cn", detector.detect(NOW + 500L));
        assertEquals(1, detector.recentEventCacheSizeForTest());

        shadow.addEvent("com.example.anything", NOW + 300L, UsageEvents.Event.USER_INTERACTION);
        shadow.addEvent("com.example.anything", NOW + 400L, UsageEvents.Event.CONFIGURATION_CHANGE);
        assertEquals("com.flowbreak.app.cn", detector.detect(NOW + 2_500L));
        assertEquals(1, detector.recentEventCacheSizeForTest());
        assertEquals(NOW + 400L, detector.getLastUsageEventAt());
    }

    @Test public void lateEventAfterLaterStaleSelfStopTriggersOrderedRebuild() {
        event("com.flowbreak.app.cn", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        event("com.flowbreak.app.cn", "OtherActivity", UsageEvents.Event.ACTIVITY_STOPPED, NOW + 350L);
        ForegroundUsageDetector detector = detector();
        assertEquals("com.flowbreak.app.cn", detector.detect(NOW + 500L));

        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 300L);
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 2_500L));
    }

    @Test public void duplicateOverlapEventsAreIdempotent() {
        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 500L));
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 2_500L));
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 4_500L));
        assertEquals(NOW + 100L, detector.getLastUsageEventAt());
    }

    @Test public void stableTargetForegroundSurvivesRoundsWithoutNewEvents() {
        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 500L));
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 2_500L));
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 4_500L));
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 6_500L));
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 12_500L));
    }

    @Test public void liveQueryExceptionClearsStaleForegroundAndRecoversSafely() {
        Context context = ApplicationProvider.getApplicationContext();
        UsageStatsManager manager = context.getSystemService(UsageStatsManager.class);
        final boolean[] fail = {false};
        ForegroundUsageDetector detector = new ForegroundUsageDetector(
                context,
                new ForegroundAppTracker(),
                ForegroundUsageDetector.INITIAL_EVENT_LOOKBACK_MS,
                (begin, end) -> {
                    if (fail[0]) throw new SecurityException("usage access revoked");
                    return manager.queryEvents(begin, end);
                }
        );

        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 500L));
        assertTrue(detector.wasLastLiveUsageQuerySuccessful());

        fail[0] = true;
        assertEquals("", detector.detect(NOW + 2_500L));
        assertFalse(detector.wasLastLiveUsageQuerySuccessful());
        assertEquals(1L, detector.getLiveUsageQueryFailureCount());
        assertEquals("SecurityException", detector.getLastLiveUsageQueryFailureClass());

        fail[0] = false;
        event("com.example.reader", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 3_000L);
        assertEquals("com.example.reader", detector.detect(NOW + 4_000L));
        assertTrue(detector.wasLastLiveUsageQuerySuccessful());
    }

    @Test public void liveQueryFailureForcesFullLookbackBootstrap() {
        Context context = ApplicationProvider.getApplicationContext();
        UsageStatsManager manager = context.getSystemService(UsageStatsManager.class);
        final boolean[] fail = {false};
        ForegroundUsageDetector detector = new ForegroundUsageDetector(
                context,
                new ForegroundAppTracker(),
                ForegroundUsageDetector.INITIAL_EVENT_LOOKBACK_MS,
                (begin, end) -> {
                    if (fail[0]) throw new SecurityException("usage access revoked");
                    return manager.queryEvents(begin, end);
                }
        );

        long targetResume = NOW - 120_000L;
        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, targetResume);
        assertEquals("tv.danmaku.bili", detector.detect(NOW));

        fail[0] = true;
        assertEquals("", detector.detect(NOW + 90_000L));
        assertEquals(0L, detector.getCursor());

        fail[0] = false;
        // No new event is added here. Recovery must rediscover the older
        // foreground event from the full lookback window.
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 91_000L));
        assertTrue(detector.wasLastLiveUsageQuerySuccessful());
    }

    @Test public void nullLiveQueryFailsClosedWithSanitizedCategory() {
        Context context = ApplicationProvider.getApplicationContext();
        ForegroundUsageDetector detector = new ForegroundUsageDetector(
                context,
                new ForegroundAppTracker(),
                ForegroundUsageDetector.INITIAL_EVENT_LOOKBACK_MS,
                (begin, end) -> null
        );

        assertEquals("", detector.detect(NOW));
        assertFalse(detector.wasLastLiveUsageQuerySuccessful());
        assertEquals(1L, detector.getLiveUsageQueryFailureCount());
        assertEquals("USAGE_EVENTS_NULL", detector.getLastLiveUsageQueryFailureClass());
    }

    @Test public void realSwitchAwayClearsTargetBeforeLauncherResumes() {
        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 500L));

        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_PAUSED, NOW + 700L);
        event("com.android.launcher3", "Launcher", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 800L);
        assertEquals("com.android.launcher3", detector.detect(NOW + 2_500L));
    }

    @Test public void targetToOtherAppSwitchIsObserved() {
        event("tv.danmaku.bili", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 100L);
        ForegroundUsageDetector detector = detector();
        assertEquals("tv.danmaku.bili", detector.detect(NOW + 500L));

        event("com.example.reader", "MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, NOW + 700L);
        assertEquals("com.example.reader", detector.detect(NOW + 2_500L));
    }

    @Test public void recentEventCacheIsBounded() {
        ForegroundUsageDetector detector = detector();
        for (int index = 0; index < 5_000; index++) {
            event(
                    "com.example.app" + index,
                    "MainActivity",
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    NOW + 100L + index
            );
        }

        assertEquals("com.example.app4999", detector.detect(NOW + 6_000L));
        assertEquals(true, detector.recentEventCacheSizeForTest()
                <= ForegroundUsageDetector.MAX_RECENT_EVENT_CACHE_SIZE);
    }
}
