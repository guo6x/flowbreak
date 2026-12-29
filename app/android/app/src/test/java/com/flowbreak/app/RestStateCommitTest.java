package com.flowbreak.app;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;
import java.lang.reflect.Proxy;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RestStateCommitTest {
    @Test public void failedDiskWriteRestoresSessionAndKeepsConcurrentSettings() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("commit-failure", Context.MODE_PRIVATE);
        prefs.edit().clear().putString("blockState", "RESTING")
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, 82L)
                .putStringSet(FlowForegroundService.PREF_REST_TARGET_APPS, Collections.singleton("test.app"))
                .putBoolean(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, true)
                .putInt("limitMinutes", 25).commit();
        SharedPreferences.Editor editor = prefs.edit().putString("blockState", "GRACE")
                .remove(FlowForegroundService.PREF_REST_SESSION_ID)
                .remove(FlowForegroundService.PREF_REST_TARGET_APPS)
                .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING)
                .putLong("interruptedRestAt", 1234L)
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 82L);
        new AccessWindowClock(500L, 42, 600_000L, 82L).write(editor);
        SharedPreferences.Editor failed = (SharedPreferences.Editor) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    if (!"commit".equals(method.getName())) throw new AssertionError(method);
                    editor.apply();
                    prefs.edit().putInt("limitMinutes", 45).apply();
                    return false;
                });
        assertFalse(RestStateCommit.commit(prefs, failed));
        assertEquals("RESTING", prefs.getString("blockState", ""));
        assertEquals(82L, prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L));
        assertEquals(Collections.singleton("test.app"),
                prefs.getStringSet(FlowForegroundService.PREF_REST_TARGET_APPS, null));
        assertTrue(prefs.getBoolean(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, false));
        assertFalse(prefs.contains(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID));
        assertFalse(prefs.contains("interruptedRestAt"));
        assertFalse(prefs.contains(AccessWindowClock.ELAPSED_END));
        assertFalse(prefs.contains(AccessWindowClock.BOOT));
        assertFalse(prefs.contains(AccessWindowClock.DURATION));
        assertFalse(prefs.contains(AccessWindowClock.SESSION));
        assertEquals(45, prefs.getInt("limitMinutes", 0));
    }

    @Test public void failedEmergencyCommitKeepsBlockAndAllowanceTogether() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("emergency-failure", Context.MODE_PRIVATE);
        prefs.edit().clear().putString("blockState", "BLOCKED").putLong("sessionMs", 360_123L)
                .putLong("checkpointWallMs", 46L).commit();
        SharedPreferences.Editor failed = (SharedPreferences.Editor) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    if (!"commit".equals(method.getName())) throw new AssertionError(method);
                    prefs.edit().putString("blockState", "GRACE").putLong("sessionMs", 0L)
                            .putString("emergencyUnlockDay", FlowRepository.today())
                            .putLong("emergencyUnlockMonotonicAt", 18L).putLong("emergencyUnlockWallAt", 12L)
                            .putInt("emergencyUnlockBoot", 5).putLong("graceUntil", 15L)
                            .putLong(AccessWindowClock.ELAPSED_END, 9L).putLong("checkpointWallMs", 99L)
                            .putInt("limitMinutes", 40).apply();
                    return false;
                });
        assertFalse(RestStateCommit.commitEmergency(prefs, failed));
        assertEquals("BLOCKED", prefs.getString("blockState", ""));
        assertEquals(360_123L, prefs.getLong("sessionMs", 0L));
        assertEquals(46L, prefs.getLong("checkpointWallMs", 0L));
        assertEquals(40, prefs.getInt("limitMinutes", 0));
        assertFalse(prefs.contains("graceUntil"));
        assertFalse(prefs.contains(AccessWindowClock.ELAPSED_END));
        assertFalse(prefs.contains("emergencyUnlockDay"));
        assertFalse(prefs.contains("emergencyUnlockBoot"));
        assertFalse(prefs.contains("emergencyUnlockWallAt"));
        assertFalse(prefs.contains("emergencyUnlockMonotonicAt"));
    }

    @Test public void checkpointFailureRestoresBothCursorsWithoutUndoingSessionReceipt() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("checkpoint-failure", Context.MODE_PRIVATE);
        prefs.edit().clear().putLong("sessionMs", 800L).putLong("checkpointWallMs", 10L)
                .putLong(AccessWindowClock.ELAPSED_END, 91_000L)
                .putStringSet(UsageCheckpoint.KEY, Collections.singleton("2026-01-02|app|800")).commit();
        SharedPreferences.Editor failed = (SharedPreferences.Editor) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    if (!"commit".equals(method.getName())) throw new AssertionError(method);
                    prefs.edit().putLong("sessionMs", 1800L).putLong("checkpointWallMs", 1010L)
                            .remove(AccessWindowClock.ELAPSED_END)
                            .putStringSet(UsageCheckpoint.KEY, Collections.singleton("2026-01-02|app|1800"))
                            .putLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 48L).apply();
                    return false;
                });
        assertFalse(RestStateCommit.commitCheckpoint(prefs, failed));
        assertEquals(800L, prefs.getLong("sessionMs", 0L));
        assertEquals(10L, prefs.getLong("checkpointWallMs", 0L));
        assertEquals(91_000L, prefs.getLong(AccessWindowClock.ELAPSED_END, 0L));
        assertEquals(Collections.singleton("2026-01-02|app|800"),
                prefs.getStringSet(UsageCheckpoint.KEY, null));
        assertEquals(48L, prefs.getLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, 0L));
    }
}
