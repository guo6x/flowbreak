package com.flowbreak.app;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Explicit opt-in reminder. Only verified departures go into the local reminder count.
 * No access windows, overlay, accessibility, usage totals or protection commands.
 */
public final class ReminderService extends Service {
    static final String ENABLED = "reminderEnabled";
    static final String TARGETS = "reminderTargets";
    static final String MINUTES = "reminderMinutes";
    static final String CHOICE = "reminderChosen";
    static final int ONGOING = 1011;
    static final int ALERT = 1012;
    private static final long STEP = ReminderSession.STEP_MS;
    private static volatile ReminderService owner;
    private static volatile Snapshot latest = new Snapshot("尚未启动");
    private SharedPreferences prefs;
    private NativeFlowPermissionManager permissions;
    private NotificationManager notifications;
    private HandlerThread thread;
    private Handler worker;
    private ForegroundUsageDetector detector;
    private ReminderSession session;
    private final PauseEvidence pause = new PauseEvidence();
    private volatile String noticeKey = "";
    private Set<String> targets;
    private int minutes;
    private String lastLabel;
    private volatile long alarmAt;
    private AlarmManager alarms;
    private volatile boolean closed;
    private volatile boolean alarmScheduled;
    private long requireEventAfter;
    private volatile boolean failed;
    private boolean coldStart;
    private final Runnable sample = this::tick;
    private final AlarmManager.OnAlarmListener deadline = () -> {
        if (!current()) return;
        alarmAt = 0;
        alarmScheduled = false;
        worker.removeCallbacks(sample);
        tick(); // Never trust the scheduled time alone to post a reminder.
    };

    static final class Snapshot {
        final String state;
        final long sampledAt;
        final long used;
        final long delay;
        final boolean replayed;
        final boolean reminded;
        final boolean observed;
        final boolean confirmed;

        Snapshot(String error) { this(error, 0L, null); }

        Snapshot(String state, long time, ReminderSession session) {
            this.state = state;
            this.sampledAt = time;
            used = session == null ? 0L : session.usedMs();
            delay = session == null ? 0L : session.delayMs();
            replayed = session != null && session.replayed();
            reminded = session != null && session.reminded();
            observed = session != null && session.observed();
            confirmed = session != null && session.wall() > 0L;
        }

        boolean fresh(long now) {
            return sampledAt > 0 && now >= sampledAt && now - sampledAt <= ReminderSession.LATE_MS;
        }
    }

    static boolean enabled(SharedPreferences prefs) {
        return prefs.getBoolean(ENABLED, false);
    }

    static boolean eligible(SharedPreferences prefs) {
        int minutes = prefs.getInt(MINUTES, 25);
        Set<String> names = prefs.getStringSet(TARGETS, Collections.emptySet());
        return minutes >= 1 && minutes <= 90 && !names.isEmpty() && names.size() <= 30
                && !names.contains("com.tencent.mm") && enabled(prefs) && !prefs.getBoolean("dataErasing", false)
                && !BackupRestore.BUSY.get() && !prefs.contains(BackupRestore.PREPARED)
                && !prefs.contains(BackupRestore.PROFILE)
                && !(prefs.getBoolean("serviceConfigured", false) && prefs.getBoolean("monitoringEnabled", true))
                && prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L) == 0L
                && !RestBeginRequestTokenStore.STATUS_PENDING.equals(
                        prefs.getString(RestBeginRequestTokenStore.PREF_STATUS, ""));
    }

    static boolean canStartBreak(String key) {
        ReminderService current = owner;
        return current != null && current.current() && key != null && !key.isEmpty()
                && key.equals(current.noticeKey) && current.matchesConfig() && eligible(current.prefs);
    }

    // Consuming the action must not consume the separate 30-second observation.
    static boolean acceptBreak(String key) {
        ReminderService service = owner;
        if (service == null) return false;
        synchronized (service) {
            if (!service.current() || !canStartBreak(key)) return false;
            service.noticeKey = "";
            try { service.notifications.cancel(ALERT); }
            catch (RuntimeException unavailable) { /* The key cannot be used again. */ }
            return true;
        }
    }

    static boolean running() { return owner != null; }
    static Snapshot status() { return latest; }

    static boolean notificationsAllowed(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()
                || !new FlowNotificationController(context).canPostNotifications()) return false;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = manager.getNotificationChannel(FlowNotificationController.CHANNEL_ALERT);
            if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        }
        return true;
    }

    static void launch(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(FlowServiceStateStore.PREFS, MODE_PRIVATE);
        if (!eligible(prefs) || FlowForegroundService.isProtectionServiceRuntimeActive()
                || !new NativeFlowPermissionManager(context).hasUsageStats()
                || !notificationsAllowed(context)) {
            throw new IllegalStateException("请检查权限和其他保护状态。");
        }
        if (!running()) latest = new Snapshot("正在启动");
        ContextCompat.startForegroundService(context, new Intent(context, ReminderService.class));
    }

    static void stop(Context context) {
        ReminderService service = owner;
        if (service != null) service.close();
        context.stopService(new Intent(context, ReminderService.class));
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(ALERT);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(FlowServiceStateStore.PREFS, MODE_PRIVATE);
        permissions = new NativeFlowPermissionManager(this);
        notifications = getSystemService(NotificationManager.class);
        alarms = getSystemService(AlarmManager.class);
        detector = new ForegroundUsageDetector(this, new ForegroundAppTracker(), 60_000L);
    }

    @Override public synchronized int onStartCommand(Intent intent, int flags, int startId) {
        if (closed || failed) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        try {
            if (!eligible(prefs) || FlowForegroundService.isProtectionServiceRuntimeActive()
                    || !permissions.hasUsageStats() || !notificationsAllowed(this)) {
                fail("请检查提醒所需的权限与设置");
                return START_NOT_STICKY;
            }
            if (current()) {
                worker.post(this::prepare);
                return START_STICKY;
            }
            if (worker != null) {
                fail("配置已经改变，请重新开启提醒");
                return START_NOT_STICKY;
            }
            new FlowNotificationController(this).createChannels();
            coldStart = intent == null;
            latest = new Snapshot("正在核对应用");
            FlowNotificationController.promote(this, ONGOING, ongoing("正在核对应用", 0L));
            thread = new HandlerThread("FlowBreakReminder", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            worker = new Handler(thread.getLooper());
            owner = this;
            worker.post(this::prepare);
            return START_STICKY;
        } catch (RuntimeException error) {
            fail("系统未能开启提醒");
            return START_NOT_STICKY;
        }
    }

    private void prepare() {
        try {
            if (!current()) return;
            // An identical request must not disturb a pending tick or deadline.
            if (session != null && matchesConfig()) return;
            if (!eligible(prefs)) {
                fail("请检查提醒设置");
                return;
            }
            worker.removeCallbacks(sample);
            noticeKey = "";
            targets = new HashSet<>(prefs.getStringSet(TARGETS, Collections.emptySet()));
            minutes = prefs.getInt(MINUTES, 25);
            requireEventAfter = 0;
            detector.resetForIntegrityFailure();
            if (!targets.equals(new NativeFlowAppCatalog(this, permissions).installedTargets(targets))) {
                fail("可用应用已变化，请重新选择");
                return;
            }
            synchronized (this) {
                if (!current()) return;
                schedule(0L);
                pause.clear();
                noticeKey = "";
                notifications.cancel(ALERT);
                session = new ReminderSession(targets, minutes);
            }
            tick();
        } catch (RuntimeException error) {
            fail("应用列表暂时不可用");
        }
    }

    private boolean matchesConfig() {
        return prefs.getInt(MINUTES, 25) == minutes
                && targets.equals(prefs.getStringSet(TARGETS, Collections.emptySet()));
    }

    private boolean current() { return !closed && !failed && owner == this; }

    private boolean interactive() {
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager lock = getSystemService(KeyguardManager.class);
        return power != null && power.isInteractive() && lock != null && !lock.isKeyguardLocked();
    }

    private void tick() {
        if (!current()) return;
        try {
            if (!eligible(prefs) || FlowForegroundService.isProtectionServiceRuntimeActive()
                    || !permissions.hasUsageStats() || !notificationsAllowed(this)) {
                fail("提醒已中断，请检查权限与设置");
                return;
            }
            if (!matchesConfig()) {
                worker.post(this::prepare);
                return;
            }
            if (!interactive()) {
                observePause(System.currentTimeMillis(), SystemClock.elapsedRealtime(), true, "");
                detector.reset();
                session.interrupt();
                requireEventAfter = System.currentTimeMillis();
                publish("锁屏后重新计时", 0L);
            } else {
                readSample(System.currentTimeMillis(), SystemClock.elapsedRealtime());
            }
            if (current()) worker.postDelayed(sample, STEP);
        } catch (RuntimeException error) {
            fail("提醒已中断，请重新开启");
        }
    }

    private void unconfirmed(String reason, long from) {
        pause.clear();
        detector.reset();
        session.interrupt();
        requireEventAfter = from;
        publish(reason, 0L);
    }

    private void readSample(long now, long ticks) {
        String app = detector.detect(now);
        if (!detector.wasLastLiveUsageQuerySuccessful()) {
            unconfirmed("系统使用记录暂不可用", now);
            return;
        }
        if (requireEventAfter > now) requireEventAfter = now;
        if (app.isEmpty() || detector.foregroundSince() < requireEventAfter) {
            if (interactive()) pause.clear();
            session.interrupt();
            publish("等待新的应用切换记录", 0L);
            return;
        }
        requireEventAfter = 0;
        boolean active = targets.contains(app);
        boolean pastHistory = session.pastHistory(ticks);
        TargetSessionGapReconciler.Result interval = null;
        if (pastHistory) {
            // The last poll is too old to replay. Check only the detector's cached
            // tail, starting without a foreground so an old target cannot carry over.
            if (active) interval = detector.liveInterval(now - STEP, now, "", false, targets, app, true, false);
        } else if (session.needsHistory(now, ticks)) {
            ForegroundUsageDetector.GapQuery history = detector.queryEventsForReconciliation(session.wall(), now);
            if (history.succeeded) {
                interval = TargetSessionGapReconciler.reconcile(new TargetSessionGapReconciler.Input(
                        session.wall(), now, session.previous(), session.inTarget(), true, targets, history.events));
            }
        } else if (session.wall() > 0) {
            interval = detector.liveInterval(session.wall(), now, session.previous(), session.inTarget(),
                    targets, app, active, false);
        }
        if (!current() || !eligible(prefs) || !matchesConfig()) return;
        if (SystemClock.elapsedRealtime() - ticks > STEP || !interactive()) {
            unconfirmed("正在重新核对使用记录", now);
            return;
        }
        if (pastHistory) pause.clear();
        else observePause(now, ticks, false, app);
        boolean due = session.sample(now, ticks, app, interval);
        // A return may prove the previous exit. Never carry its alert into the new visit.
        if (active && !session.reminded()) pause.clear();
        if (session.needsEvent()) {
            unconfirmed("计时曾中断，等待新的应用切换记录", now);
            return;
        }
        if (due && !notifyIfCurrent()) return;
        long left = active && !session.reminded() ? minutes * 60_000L - session.usedMs() : 0;
        String label = session.reminded() ? "已发出休息提醒" : active ? "正在计时，预计剩余"
                : coldStart && !session.observed() ? "已重新启动，等待使用所选应用"
                : "等待使用所选应用";
        publish(label, left > 0 ? ticks + left : 0L);
    }

    private void observePause(long now, long ticks, boolean locked, String app) {
        String key = pause.key();
        if (key.isEmpty()) return;
        if (!pause.observe(now, ticks, locked, app, targets, detector::queryEventsForReconciliation)
                || !current() || !eligible(prefs) || !matchesConfig()
                || !permissions.hasUsageStats() || !notificationsAllowed(this)) return;
        try {
            FlowDatabase.get(this).flowDao().recordPause("reminder_stop", now, locked ? "locked" : "away", 30, key);
        } catch (RuntimeException unavailable) {
            // A missing optional statistic must not take down reminders.
            android.util.Log.w("ReminderService", "Reminder outcome unavailable", unavailable);
        }
    }

    private synchronized boolean notifyIfCurrent() {
        if (!current() || !eligible(prefs) || !matchesConfig()) return false;
        if (!permissions.hasUsageStats() || !notificationsAllowed(this)) {
            fail("提醒权限已变化，请重新检查");
            return false;
        }
        if (!interactive()) {
            unconfirmed("锁屏后重新计时", System.currentTimeMillis());
            return false;
        }
        noticeKey = java.util.UUID.randomUUID().toString();
        PendingIntent rest = PendingIntent.getActivity(this, ALERT,
                new Intent(this, LocalBreakActivity.class).putExtra("noticeKey", noticeKey)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        notifications.notify(ALERT, base(FlowNotificationController.CHANNEL_ALERT,
                minutes + " 分钟到了，歇一下吗？", "把目光放远一点，或者先收尾。")
                .addAction(R.drawable.ic_stat_flowbreak, "自由休息 2 分钟", rest)
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build());
        session.delivered();
        pause.arm(noticeKey, BlockStateMachine.LEAVE_RESET_MS);
        return true;
    }

    private synchronized void publish(String label, long next) {
        if (!current() || !eligible(prefs) || !matchesConfig()) return;
        // Keep the status notification. The alert belongs to just one visit.
        if (latest.reminded && !session.reminded()) {
            noticeKey = "";
            notifications.cancel(ALERT);
        }
        latest = new Snapshot(label, SystemClock.elapsedRealtime(), session);
        // SystemUI draws a countdown even if the app's worker is briefly delayed.
        boolean shifted = (next == 0) != (alarmAt == 0) || Math.abs(alarmAt - next) > 1_000L;
        if (!label.equals(lastLabel) || shifted) {
            schedule(next);
            notifications.notify(ONGOING, ongoing(label, next));
            lastLabel = label;
        }
    }

    private void schedule(long next) {
        alarmAt = next;
        if (alarms == null) return;
        if (alarmScheduled) {
            alarmScheduled = false;
            try { alarms.cancel(deadline); }
            catch (RuntimeException ignored) { /* The listener still checks owner and session. */ }
        }
        if (next == 0L) return;
        // The process-bound listener doesn't require exact-alarm access on Android 14+.
        // It only rechecks current usage. Never wake the phone or request an exemption.
        try {
            if (Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT >= 34 || alarms.canScheduleExactAlarms()) {
                alarms.setExact(AlarmManager.ELAPSED_REALTIME, next, "FlowBreak", deadline, worker);
                alarmScheduled = true;
                return;
            }
        } catch (RuntimeException unsupported) {
            // Some devices impose stricter restrictions. Try a batched check.
        }
        try {
            alarms.set(AlarmManager.ELAPSED_REALTIME, next, "FlowBreak", deadline, worker);
            alarmScheduled = true;
        } catch (RuntimeException unavailable) {
            // The worker continues checking without an alarm.
        }
    }

    private NotificationCompat.Builder base(String channel, String title, String text) {
        PendingIntent home = PendingIntent.getActivity(this, ONGOING, MainActivity.home(this),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new NotificationCompat.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_stat_flowbreak).setColor(0xff1c5943)
                .setContentTitle(title).setContentText(text).setContentIntent(home);
    }

    private Notification ongoing(String text, long next) {
        NotificationCompat.Builder status = base(FlowNotificationController.CHANNEL_SERVICE,
                "FlowBreak · 自动提醒", text)
                .setPriority(NotificationCompat.PRIORITY_LOW).setOnlyAlertOnce(true).setOngoing(true)
                .setShowWhen(next > 0);
        if (next > 0) {
            status.setWhen(System.currentTimeMillis() + Math.max(0L, next - SystemClock.elapsedRealtime()))
                    .setUsesChronometer(true).setChronometerCountDown(true);
        }
        return status.build();
    }

    private synchronized void fail(String reason) {
        if (closed || failed) return;
        failed = true;
        latest = new Snapshot(reason);
        stopSelf();
    }

    private synchronized void close() {
        if (closed) return;
        closed = true;
        if (owner == this) {
            owner = null;
            if (!failed) latest = new Snapshot("提醒已停止");
        }
        if (worker != null) worker.removeCallbacksAndMessages(null);
        schedule(0L);
        if (notifications != null) {
            try { notifications.cancel(ALERT); }
            catch (RuntimeException ignored) { /* A system notification may be unavailable. */ }
        }
    }

    @Override public void onDestroy() {
        close();
        if (thread != null) thread.quitSafely();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
