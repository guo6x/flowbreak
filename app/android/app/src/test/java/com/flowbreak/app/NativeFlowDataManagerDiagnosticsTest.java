package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.getcapacitor.JSObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class NativeFlowDataManagerDiagnosticsTest {
    @Test public void independentTimerAndLauncherPreferenceStayOutOfExports() throws Exception {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        android.content.SharedPreferences prefs = context.getSharedPreferences("local-export", 0);
        prefs.edit().clear().putBoolean(LocalBreakActivity.LOCAL_FIRST, true)
                .putBoolean(LocalBreakActivity.FULL_MODE, true).putInt("limitMinutes", 15).apply();
        new LocalBreakTimer(prefs, 1, 100L).start(3, 100L);
        assertEquals(6, prefs.getAll().size());
        NativeFlowDataManager manager = new NativeFlowDataManager(context);
        java.util.concurrent.FutureTask<String> task = new java.util.concurrent.FutureTask<>(
                () -> manager.exportJson(new JSObject(), prefs));
        new Thread(task).start();
        org.json.JSONObject settings = new org.json.JSONObject(task.get(30, java.util.concurrent.TimeUnit.SECONDS))
                .getJSONObject("settings");
        assertEquals(15, settings.getInt("limitMinutes"));
        assertEquals(1, settings.length());
    }

    @Test public void sharedDiagnosticsKeepsSupportSummaryAndOmitsUsageTimeline() {
        JSObject runtimeTracking = new JSObject();
        runtimeTracking.put("lastCompletedMonitorTickWallMs", 1_792_329_600_000L);
        runtimeTracking.put("recentTicks", "recent tick observations");
        runtimeTracking.put("recentDelayMs", 125_000);
        runtimeTracking.put("scheduler", new JSObject().put("longestDelayDueElapsedMs", 16_000));

        JSObject source = new JSObject();
        source.put("versionName", "1.0.0");
        source.put("channel", "domestic");
        source.put("serviceAlive", true);
        source.put("databaseVersion", FlowDatabaseSchema.VERSION);
        source.put("databaseSchemaCurrent", true);
        source.put("eventCount", 42);
        source.put("targetCount", 2);
        source.put("runtimeTracking", runtimeTracking);
        source.put("lastUsageEventAt", 1_792_329_600_000L);
        source.put("latestEventAt", 1_792_329_600_000L);
        source.put("graceUntil", 1_792_329_600_000L);
        source.put("wechatInVideoChannel", true);
        source.put("wechatInVideoChannelAt", 1_792_329_600_000L);
        source.put("restStartForegroundPackage", "com.example.target");
        source.put("timingObservation", "TIMER_STALLED");
        source.put("recentRestInterrupted", true);

        assertTrue(source.has("versionName"));
        assertEquals("1.0.0", source.optString("versionName"));
        JSObject shared = NativeFlowDataManager.shareableDiagnostics(source);

        assertEquals("1.0.0", shared.optString("versionName"));
        assertEquals("domestic", shared.optString("channel"));
        assertEquals(FlowDatabaseSchema.VERSION, shared.optInt("databaseVersion"));
        assertTrue(shared.optBoolean("databaseSchemaCurrent"));
        assertTrue(shared.optBoolean("serviceAlive"));
        assertEquals(42, shared.optInt("eventCount"));
        assertEquals(2, shared.optInt("targetCount"));
        assertFalse(shared.has("runtimeTracking"));
        assertFalse(shared.has("lastUsageEventAt"));
        assertFalse(shared.has("timingObservation"));
        assertFalse(shared.has("recentRestInterrupted"));
        assertFalse(shared.has("latestEventAt"));
        assertFalse(shared.has("graceUntil"));
        assertFalse(shared.has("wechatInVideoChannel"));
        assertFalse(shared.has("wechatInVideoChannelAt"));
        assertFalse(shared.has("restStartForegroundPackage"));
    }
}
