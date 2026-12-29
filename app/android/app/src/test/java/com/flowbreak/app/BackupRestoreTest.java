package com.flowbreak.app;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.room.Room;
import com.getcapacitor.JSObject;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BackupRestoreTest {
    private static final String APP = "com.example.video";
    private static final String DAY = "2026-12-26";
    private SharedPreferences prefs;
    private FlowDatabase db;
    private FlowDao dao;
    private JSONObject payload;

    @Before public void setUp() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        prefs = context.getSharedPreferences("backup-test", 0);
        prefs.edit().clear().commit();
        db = Room.inMemoryDatabaseBuilder(context, FlowDatabase.class).allowMainThreadQueries().build();
        dao = db.flowDao();
        payload = new JSONObject().put("formatVersion", 2).put("exportedAt", "2026-12-27").put("channel", "domestic")
                .put("settings", new JSONObject().put("limitMinutes", 15).put("restDuration", 120)
                        .put("targetApps", new JSONArray().put(APP).put("com.example.missing"))
                        .put("strongBlockingEnabled", true).put("monitoringEnabled", true)
                        .put("graceUntil", 999999).put("serviceConfigured", true))
                .put("webCache", new JSONObject().put("profile", new JSONObject().put("name", "小林")
                        .put("type", "worker").put("dailyGoal", 90).put("selectedBackground", 3)))
                .put("usage", new JSONArray().put(new JSONObject().put("date", DAY).put("packageName", APP)
                        .put("seconds", 120)))
                .put("dailySummaries", new JSONArray().put(new JSONObject().put("date", DAY)
                        .put("legacyScreenSeconds", 0).put("restCount", 2).put("interventionCount", 3)
                        .put("blockCount", 1).put("unlockSeconds", 1200).put("pullbackOutcomeCount", 2)
                        .put("successfulPullbackCount", 1).put("postRestReturnCount", 1)
                        .put("postRestTargetSeconds", 7).put("reflectionValue", 3).put("reflectionUpdatedAt", 12)))
                .put("events", new JSONArray().put(new JSONObject().put("id", 42).put("timestamp", 60)
                        .put("packageName", "").put("type", "rest_complete").put("activity", "eye")
                        .put("durationSeconds", 120).put("metadata", "must not import")))
                .put("progress", new JSONObject().put("points", 50).put("streak", 2).put("lastRestDay", DAY));
    }

    @After public void close() {
        db.close();
        prefs.edit().clear().commit();
    }

    private BackupFile read(String raw) throws Exception {
        return BackupFile.read(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
    }

    private BackupRestore staged() throws Exception {
        return new BackupRestore(read(payload.toString()), Collections.singleton(APP));
    }

    @Test public void portableBackupIsCheckedAndSupportsLegacyExports() throws Exception {
        assertFalse(read(payload.toString()).checked);
        String encoded = new String(BackupFile.encode(payload), StandardCharsets.UTF_8);
        assertTrue(read(encoded).checked);
        assertThrows(BackupFile.Problem.class, () -> read(encoded.replace("小林", "小张")));
        assertThrows(BackupFile.Problem.class, () -> read(encoded.substring(0, encoded.length() - 2)));
        assertThrows(BackupFile.Problem.class, () -> read("{\"formatVersion\":1,\"targetCount\":2}"));
        assertThrows(BackupFile.Problem.class, () -> read("{\"formatVersion\":999}"));
        assertThrows(BackupFile.Problem.class, () -> read("{\"formatVersion\":2}"));
    }

    @Test public void standardAndPauseEventsTravelButDeviceCuesAndRunningStateDoNot() throws Exception {
        JSONObject settings = payload.getJSONObject("settings");
        settings.put(BreakPlan.NATURAL, "false");
        assertThrows(BackupFile.Problem.class, () -> read(payload.toString()));
        settings.put(BreakPlan.NATURAL, true).put(BreakPlan.CUE, true);
        JSONArray events = payload.getJSONArray("events");
        for (String type : new String[] {"early_stop", "natural_rest", "reminder_stop", "local_break"}) {
            events.put(new JSONObject().put("id", events.length() + 1).put("timestamp", 61 + events.length())
                    .put("packageName", "").put("type", type).put("activity", "").put("durationSeconds", 30));
        }
        for (int i = 0; i < 2; i++) {
            JSObject result = staged().apply(db, prefs);
            BackupRestore.acknowledge(prefs, result.getString("id"));
            assertTrue(BreakPlan.standard(prefs));
            assertFalse(prefs.getBoolean(BreakPlan.CUE, false));
            assertFalse(prefs.getBoolean("monitoringEnabled", true));
            assertEquals(5, dao.eventCount());
        }
    }

    @Test public void rejectsUntrustedSyntaxAndOversize() {
        String raw = payload.toString();
        assertThrows(BackupFile.Problem.class, () -> read(raw + "[]"));
        assertThrows(BackupFile.Problem.class, () -> read("{\"channel\":\"play\"," + raw.substring(1)));
        assertThrows(BackupFile.Problem.class, () -> read("{\"x\":[[[[[[[[[[[[[[[0]]]]]]]]]]]]]]]," + raw.substring(1)));
        assertThrows(BackupFile.Problem.class, () -> read("//comment\n" + raw));
        assertThrows(BackupFile.Problem.class, () -> BackupFile.read(
                new ByteArrayInputStream(new byte[BackupFile.MAX_BYTES + 1])));
        assertThrows(BackupFile.Problem.class, () -> BackupFile.read(
                new ByteArrayInputStream(new byte[]{(byte) 0xc1, (byte) 0xff})));
    }

    @Test public void rejectsInvalidDaysDuplicatedRowsAndNumbers() throws Exception {
        String raw = payload.toString();
        for (String bad : new String[] {
                raw.replace(DAY, "2026-02-29"), raw.replace(APP, "../../data"),
                raw.replace("\"points\":50", "\"points\":\"50\""),
                raw.replace("\"points\":50", "\"points\":50.3"),
                raw.replace("\"streak\":2", "\"streak\":-1"),
                raw.replace("\"restDuration\":120", "\"restDuration\":1"),
                raw.replace("\"limitMinutes\":15", "\"limitMinutes\":300"),
                raw.replace("rest_complete", "restore_pending"),
                raw.replace("小林", "123456789012345678901"),
                raw.replace("\"successfulPullbackCount\":1", "\"successfulPullbackCount\":4")
        }) assertThrows(BackupFile.Problem.class, () -> read(bad));
        JSONArray usage = payload.getJSONArray("usage");
        usage.put(usage.get(0));
        assertThrows(BackupFile.Problem.class, this::staged);
        assertEquals(0, dao.usageRowCount());
    }

    @Test public void cancelOrStalePreviewCannotWrite() throws Exception {
        BackupRestore restore = staged();
        JSObject info = restore.preview();
        assertEquals(1, info.optInt("apps"));
        assertEquals(1, info.optInt("skipped"));
        assertFalse(info.toString().contains(APP));
        assertFalse(info.toString().contains("小林"));
        assertThrows(BackupFile.Problem.class, () -> restore.confirm("wrong", null));
        assertTrue(prefs.getAll().isEmpty());
        assertEquals(0, dao.usageRowCount());
    }

    @Test public void mergeTwicePreservesProgressAndNeverReplaysPermissionsOrRuntime() throws Exception {
        prefs.edit().putBoolean(BreakPlan.NATURAL, true).putBoolean("monitoringEnabled", false).putBoolean("serviceConfigured", true)
                .putBoolean("allowEmergencyUnlock", false).putBoolean("strongBlockingEnabled", true)
                .putString("emergencyDay", "local").putStringSet(UsageCheckpoint.KEY,
                        Collections.singleton(DAY + "|" + APP + "|3000")).commit();
        dao.saveProgress(new ProgressEntity(80, 4, "2026-12-25", "[]"));
        dao.saveReflection(DAY, 1, 99, new FlowEventEntity(99, "daily_reflection", "", "", 0, ""));
        dao.addUsage(DAY, "other.app", 850);
        for (int i = 0; i < 2; i++) {
            JSObject result = staged().apply(db, prefs);
            assertEquals("小林", result.getJSONObject("profile").getString("name"));
            assertThrows(BackupFile.Problem.class, () -> BackupRestore.acknowledge(prefs, "stale"));
            BackupRestore.acknowledge(prefs, result.optString("id"));
            assertFalse(prefs.contains(BackupRestore.PROFILE));
            assertFalse(prefs.contains(BackupRestore.PREPARED));
            assertEquals(120, dao.usageSeconds(DAY, APP));
            assertEquals(850, dao.usageSeconds(DAY, "other.app"));
            assertEquals(2, dao.eventCount());
            assertEquals("", dao.allEvents().get(0).metadata);
            assertEquals(2, dao.summaryForDay(DAY).restCount);
            assertEquals(1, dao.summaryForDay(DAY).reflectionValue);
            assertEquals(80, dao.getProgress().points);
            assertEquals(2, dao.getProgress().streak);
            assertFalse(prefs.getBoolean("monitoringEnabled", true));
            assertFalse(BreakPlan.standard(prefs));
            assertFalse(prefs.getBoolean("strongBlockingEnabled", true));
            assertFalse(prefs.getBoolean("allowEmergencyUnlock", true));
            assertFalse(prefs.contains("graceUntil"));
            assertEquals("local", prefs.getString("emergencyDay", ""));
            assertEquals(Collections.singleton(APP), prefs.getStringSet("targetApps", null));
        }
        UsageCheckpoint next = UsageCheckpoint.read(prefs);
        HashMap<String, Long> delta = new HashMap<>();
        delta.put(DAY + "|" + APP, 1000L);
        next.append(delta, dao);
        next.apply(dao);
        assertEquals(121, dao.usageSeconds(DAY, APP));
    }

    @Test public void livePausedRestAccessAndBlockingCannotBeReplaced() {
        for (String state : new String[]{"BLOCKED", "RESTING", "COGNITION", "PERCEPTION", "GRACE"}) {
            prefs.edit().clear().putString("blockState", state).putLong("graceUntil",
                    state.equals("GRACE") ? System.currentTimeMillis() + 10000 : 0).commit();
            assertThrows(BackupFile.Problem.class, () -> staged().apply(db, prefs));
        }
        prefs.edit().clear().putBoolean("serviceConfigured", true).commit();
        assertThrows(BackupFile.Problem.class, () -> staged().apply(db, prefs));
        prefs.edit().clear().putBoolean("monitoringEnabled", false)
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, 5).commit();
        assertThrows(BackupFile.Problem.class, () -> staged().apply(db, prefs));
        prefs.edit().clear().putString(RestBeginRequestTokenStore.PREF_STATUS, "PENDING").commit();
        assertThrows(BackupFile.Problem.class, () -> staged().apply(db, prefs));
        assertEquals(0, dao.eventCount());
        assertEquals(0, dao.usageRowCount());
    }

    @Test public void sqliteAbortsDoNotPartiallyOverwriteSettingsOrStatistics() throws Exception {
        dao.addUsage(DAY, APP, 5);
        prefs.edit().putInt("limitMinutes", 40).commit();
        db.getOpenHelper().getWritableDatabase().execSQL("CREATE TRIGGER fail BEFORE INSERT ON flow_events "
                + "WHEN NEW.type='restore_pending' BEGIN SELECT RAISE(ABORT,'storage full'); END");
        assertThrows(RuntimeException.class, () -> staged().apply(db, prefs));
        assertEquals(5, dao.usageSeconds(DAY, APP));
        assertNull(dao.getProgress());
        assertEquals(40, prefs.getInt("limitMinutes", 0));
        assertFalse(prefs.contains(BackupRestore.PREPARED));
        assertFalse(prefs.contains(BackupRestore.PROFILE));
        assertEquals(0, dao.eventCount());
    }

    @Test public void interruptedCommitUsesOnlyMatchingReceiptAndRedeliversUntilAcknowledged() throws Exception {
        prefs.edit().putString(BackupRestore.PREPARED, "absent").putInt("limitMinutes", 35).commit();
        BackupRestore.recover(db, prefs);
        assertEquals(35, prefs.getInt("limitMinutes", 0));
        JSObject patch = staged().apply(db, prefs);
        String key = patch.optString("id");
        String receipt = prefs.getString(BackupRestore.PROFILE, "");
        prefs.edit().clear().putString(BackupRestore.PREPARED, key).commit();
        dao.insertEvent(new FlowEventEntity(0, BackupRestore.RECEIPT, "", "", 0, receipt, key));
        BackupRestore.recover(db, prefs);
        BackupRestore.recover(db, prefs);
        assertEquals(receipt, prefs.getString(BackupRestore.PROFILE, ""));
        assertEquals(15, prefs.getInt("limitMinutes", 0));
        assertEquals(1, dao.eventCount());
        BackupRestore.acknowledge(prefs, key);
        assertFalse(prefs.contains(BackupRestore.PROFILE));
    }
}
