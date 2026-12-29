package com.flowbreak.app;

import static org.junit.Assert.*;

import android.Manifest;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import androidx.test.core.app.ApplicationProvider;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowBuild;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ReminderServiceTest {
    private Application app;
    private SharedPreferences prefs;

    @Before public void reset() {
        app = ApplicationProvider.getApplicationContext();
        prefs = app.getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().putStringSet(ReminderService.TARGETS, Collections.singleton("test.feed"))
                .putInt(ReminderService.MINUTES, 1).putBoolean(ReminderService.ENABLED, true).commit();
    }

    private void allow() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Shadows.shadowOf(app.getSystemService(AppOpsManager.class)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), app.getPackageName(), AppOpsManager.MODE_ALLOWED);
        assertTrue(ReminderService.notificationsAllowed(app));
        assertTrue(new NativeFlowPermissionManager(app).hasUsageStats());
    }

    @Test public void cannotRunWithAnActiveBlockerRestEraseOrRestore() {
        assertTrue(ReminderService.eligible(prefs));
        for (String key : new String[]{"serviceConfigured", "dataErasing"}) {
            prefs.edit().putBoolean(key, true).apply();
            assertFalse(ReminderService.eligible(prefs));
            prefs.edit().remove(key).apply();
        }
        for (String key : new String[]{BackupRestore.PROFILE, BackupRestore.PREPARED}) {
            prefs.edit().putString(key, "pending").apply();
            assertFalse(ReminderService.eligible(prefs));
            prefs.edit().remove(key).apply();
        }
        prefs.edit().putString(RestBeginRequestTokenStore.PREF_STATUS,
                RestBeginRequestTokenStore.STATUS_PENDING).apply();
        assertFalse(ReminderService.eligible(prefs));
        prefs.edit().remove(RestBeginRequestTokenStore.PREF_STATUS)
                .putLong(FlowForegroundService.PREF_REST_SESSION_ID, 1L).apply();
        assertFalse(ReminderService.eligible(prefs));
        prefs.edit().remove(FlowForegroundService.PREF_REST_SESSION_ID).apply();
        assertTrue(ReminderService.eligible(prefs));
        BackupRestore.BUSY.set(true);
        try { assertFalse(ReminderService.eligible(prefs)); }
        finally { BackupRestore.BUSY.set(false); }
    }

    @Test public void neverTransfersAnOptInOrAcceptsAnUnsupportedSelection() {
        prefs.edit().remove(ReminderService.ENABLED).putBoolean("nativeSetup", true)
                .putBoolean(ReminderService.CHOICE, true).apply();
        assertFalse(ReminderService.eligible(prefs));
        prefs.edit().putBoolean(ReminderService.ENABLED, true).putInt(ReminderService.MINUTES, 91).apply();
        assertFalse(ReminderService.eligible(prefs));
        prefs.edit().putInt(ReminderService.MINUTES, 0).apply();
        assertFalse(ReminderService.eligible(prefs));
        prefs.edit().putInt(ReminderService.MINUTES, 25).apply();
        Set<String> many = new HashSet<>();
        for (int i = 0; i <= 30; ++i) many.add("app." + i);
        for (Set<String> apps : java.util.List.of(many, Set.of("com.tencent.mm"), Set.<String>of())) {
            prefs.edit().putStringSet(ReminderService.TARGETS, apps).apply();
            assertFalse(ReminderService.eligible(prefs));
        }
    }

    @Test public void disabledChannelOrNotificationPermissionPreventsLaunch() {
        allow();
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        assertFalse(ReminderService.notificationsAllowed(app));
        assertThrows(IllegalStateException.class, () -> ReminderService.launch(app));
        allow();
        app.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(FlowNotificationController.CHANNEL_ALERT, "alert",
                        NotificationManager.IMPORTANCE_NONE));
        assertFalse(ReminderService.notificationsAllowed(app));
        assertThrows(IllegalStateException.class, () -> ReminderService.launch(app));
        assertNull(Shadows.shadowOf(app).getNextStartedService());
    }

    @Test public void missingUsageAccessRejectsStickyRestartAndNeverClaimsAHeartbeat() {
        var instance = Robolectric.buildService(ReminderService.class).create();
        try {
            Shadows.shadowOf(app.getSystemService(AppOpsManager.class)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), app.getPackageName(), AppOpsManager.MODE_IGNORED);
            assertEquals(Service.START_NOT_STICKY, instance.get().onStartCommand(null, 0, 1));
            assertFalse(ReminderService.running());
            assertFalse(ReminderService.status().fresh(1000L));
            assertFalse(prefs.contains("serviceHeartbeatAt"));
        } finally { instance.destroy(); }
    }

    @Test public void optingInOnIqooStartsOnlyTheSeparateReminderWithoutOverlay() {
        ShadowBuild.setBrand("iQOO");
        allow();
        assertFalse(new NativeFlowPermissionManager(app).isProtectionRuntimeAvailable());
        assertFalse(new NativeFlowPermissionManager(app).hasOverlay());
        ReminderService.launch(app);
        Intent request = Shadows.shadowOf(app).getNextStartedService();
        assertEquals(ReminderService.class.getName(), request.getComponent().getClassName());
        assertFalse(ReminderService.running());
        assertNull(Shadows.shadowOf(app).getNextStartedService());
        assertFalse(prefs.contains("serviceConfigured"));
        assertFalse(prefs.contains("blockState"));
        assertFalse(prefs.contains("graceUntil"));
    }

    @Test public void bootNeedsOptInAndPausedBackupNeedsNoActiveReminder() {
        ShadowBuild.setManufacturer("vivo");
        allow();
        BootReceiver boot = new BootReceiver();
        assertThrows(BackupFile.Problem.class, () -> BackupRestore.requirePaused(prefs));
        boot.onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertEquals(ReminderService.class.getName(),
                Shadows.shadowOf(app).getNextStartedService().getComponent().getClassName());
        prefs.edit().putBoolean(ReminderService.ENABLED, false).apply();
        boot.onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull(Shadows.shadowOf(app).getNextStartedService());
        BackupRestore.requirePaused(prefs);
    }

    @Test public void anExpiredNoticeDoesNotOutliveItsVisitOrSuppressTheNextVisit() {
        // Drive the worker callbacks in order without starting a background thread.
        allow();
        var instance = Robolectric.buildService(ReminderService.class).create();
        ReminderService service = instance.get();
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        var notifications = Shadows.shadowOf(manager);
        try {
            new FlowNotificationController(service).createChannels();
            ReminderSession session = new ReminderSession(Set.of("test.feed"), 1);
            ReflectionHelpers.setStaticField(ReminderService.class, "owner", service);
            ReflectionHelpers.setField(service, "session", session);
            ReflectionHelpers.setField(service, "minutes", 1);
            ReflectionHelpers.setField(service, "targets", Set.of("test.feed"));
            for (int start : new int[]{1000, 101000}) {
                for (int t = start; t < start + 60000; t += 2000) {
                    assertFalse(session.sample(t, t, "test.feed", null));
                }
                int end = start + 60000;
                assertTrue(session.sample(end, end, "test.feed", null));
                assertTrue((boolean) ReflectionHelpers.callInstanceMethod(service, "notifyIfCurrent"));
                publish(service, "notified");
                android.app.Notification alert = notifications.getNotification(ReminderService.ALERT);
                assertNotNull(alert);
                assertEquals(1, alert.actions.length);
                Intent open = Shadows.shadowOf(alert.actions[0].actionIntent).getSavedIntent();
                assertEquals(LocalBreakActivity.class.getName(), open.getComponent().getClassName());
                String key = open.getStringExtra("noticeKey");
                assertTrue(ReminderService.canStartBreak(key));
                if (start == 1000) {
                    try (var breakPage = Robolectric.buildActivity(LocalBreakActivity.class, open).setup()) {
                        LocalBreakActivity page = breakPage.get();
                        assertFalse("The notification is single-use", ReminderService.canStartBreak(key));
                        assertNull(notifications.getNotification(ReminderService.ALERT));
                        assertFalse(((PauseEvidence) ReflectionHelpers.getField(service, "pause")).key().isEmpty());
                        android.widget.Button returnButton = ReflectionHelpers.getField(page, "end");
                        assertNotNull(returnButton);
                        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(120));
                        assertEquals("返回首页", returnButton.getText().toString());
                        returnButton.performClick();
                        assertTrue(page.isFinishing());
                        Intent result = Shadows.shadowOf(page).getNextStartedActivity();
                        assertEquals(MainActivity.class.getName(), result.getComponent().getClassName());
                        assertFalse(prefs.contains("graceUntil"));
                    }
                }
                if (start == 1000) {
                    for (int t = end + 2000; t <= end + 34000; t += 2000) {
                        assertFalse(session.sample(t, t, "home", null));
                    }
                } else {
                    session.interrupt();
                }
                publish(service, "waiting");
                assertFalse(ReminderService.canStartBreak(key));
                assertFalse(session.reminded());
                assertNull(notifications.getNotification(ReminderService.ALERT));
                assertNotNull(notifications.getNotification(ReminderService.ONGOING));
                try (var expired = Robolectric.buildActivity(LocalBreakActivity.class, open).setup()) {
                    assertTrue(expired.get().isFinishing());
                    assertFalse(new LocalBreakTimer(prefs, RestSessionClock.currentBootCount(app),
                            SystemClock.elapsedRealtime()).active());
                }
            }
        } finally { instance.destroy(); }
    }

    private void publish(ReminderService service, String label) {
        ReflectionHelpers.callInstanceMethod(service, "publish",
                ClassParameter.from(String.class, label),
                ClassParameter.from(long.class, 0L));
    }

    @Test public void usesNonWakeupListenerForTheDeadlineAndCancelsItOnStop() {
        var instance = Robolectric.buildService(ReminderService.class).create();
        var alarms = Shadows.shadowOf(app.getSystemService(AlarmManager.class));
        try {
            ShadowAlarmManager.setCanScheduleExactAlarms(false);
            long due = SystemClock.elapsedRealtime() + 25000;
            ReflectionHelpers.callInstanceMethod(instance.get(), "schedule",
                    ClassParameter.from(long.class, due));
            var requests = alarms.getScheduledAlarms();
            assertEquals(1, requests.size());
            assertEquals(AlarmManager.ELAPSED_REALTIME, requests.get(0).getType());
            assertEquals(due, requests.get(0).getTriggerAtMs());
            assertEquals(0L, requests.get(0).getWindowLengthMs());
        } finally { instance.destroy(); }
        assertTrue(alarms.getScheduledAlarms().isEmpty());
    }

    @Test public void snapshotCannotConfuseAbsenceOfRecordsWithAnObservedSession() {
        ReminderSession timer = new ReminderSession(Set.of("target"), 1);
        ReminderService.Snapshot waiting = new ReminderService.Snapshot("waiting", 1000, timer);
        assertTrue(waiting.fresh(1001));
        assertFalse(waiting.confirmed);
        assertFalse(waiting.observed);
        timer.sample(2000, 2000, "target", null);
        timer.sample(4000, 4000, "target", null);
        ReminderService.Snapshot sampled = new ReminderService.Snapshot("fresh", 4000, timer);
        assertTrue(sampled.confirmed);
        assertTrue(sampled.observed);
        assertTrue(sampled.fresh(10000));
        assertFalse(sampled.fresh(10001));
        assertFalse(sampled.fresh(3999));
        assertFalse(sampled.reminded);
        timer.interrupt();
        assertFalse(new ReminderService.Snapshot("wait", 4100, timer).observed);
    }
}
