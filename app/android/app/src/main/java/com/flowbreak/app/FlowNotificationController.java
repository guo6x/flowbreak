package com.flowbreak.app;

import android.annotation.SuppressLint;
import android.app.Service;
import android.content.pm.ServiceInfo;
import androidx.core.app.ServiceCompat;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.app.NotificationCompat;

/**
 * 通知控制器，封装两个 channel、常驻通知和提醒通知。
 *
 * 从 FlowForegroundService 抽取，保持原有：
 * - CHANNEL_SERVICE = flowbreak_service
 * - CHANNEL_ALERT = flowbreak_alert
 * - SERVICE_NOTIFICATION_ID = 1001
 * - ALERT_NOTIFICATION_ID = 1002
 * - 展示实际监控开关、休息状态以及精确到秒的访问窗口
 * - channel 只在不存在时创建
 * - 通知权限判断
 *
 * 控制器只负责构建 Notification，不调用 startForeground。
 */
public final class FlowNotificationController {
    public static final String CHANNEL_SERVICE = "flowbreak_service";
    public static final String CHANNEL_ALERT = "flowbreak_alert";
    public static final int SERVICE_NOTIFICATION_ID = 1001;
    public static final int ALERT_NOTIFICATION_ID = 1002;

    private final Context context;
    private volatile String lastPosted;
    private long lastPostElapsed;

    // Domestic also has an accessibility-only source-set manifest. Lint 31.13
    // inspects that fragment separately. CI checks the merged entries by name,
    // and the APK and installed-package checks verify each service independently.
    @SuppressLint("ForegroundServiceType")
    static void promote(Service service, int id, Notification note) {
        if (Build.VERSION.SDK_INT >= 34) {
            ServiceCompat.startForeground(service, id, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            service.startForeground(id, note);
        }
    }

    public FlowNotificationController(Context context) {
        this.context = context.getApplicationContext();
    }

    /** 创建两个 channel，只在不存在时创建。 */
    public void createChannels() {
        // Both modes use the same user-controlled channels.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (manager.getNotificationChannel(CHANNEL_SERVICE) == null) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_SERVICE, "FlowBreak 运行状态", NotificationManager.IMPORTANCE_LOW
            ));
        }
        if (manager.getNotificationChannel(CHANNEL_ALERT) == null) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ALERT, "休息与阻断提醒", NotificationManager.IMPORTANCE_HIGH
            ));
        }
    }

    /** 构建常驻前台通知。 */
    public Notification buildServiceNotification(State snapshot) {
        Intent open = MainActivity.home(context);
        PendingIntent pending = PendingIntent.getActivity(
                context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        String content = formatServiceContent(snapshot);
        String title = formatTitle(snapshot);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_stat_flowbreak)
                .setColor(0xff1c5943)
                .setContentTitle(title)
                .setContentText(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_LOW);
        if (snapshot.showProgress()) {
            builder.setProgress(100, progress(snapshot), false);
        }
        return builder.build();
    }

    private static int progress(State snapshot) {
        return snapshot.showProgress() ? (int) Math.min(100d,
                100d * Math.max(0L, snapshot.sessionMs) / (snapshot.limitMinutes * 60_000L)) : -1;
    }

    static String visibleState(State snapshot, long now) {
        return formatTitle(snapshot) + "|" + formatServiceContent(snapshot, now) + "|" + progress(snapshot);
    }

    void invalidateNotification() {
        lastPosted = null;
    }

    /** Avoid building and posting the same notification on every two-second tick. */
    public void updateServiceNotification(State snapshot) {
        if (!canPostNotifications()) {
            lastPosted = null;
            return;
        }
        long elapsed = android.os.SystemClock.elapsedRealtime();
        String visible = visibleState(snapshot, System.currentTimeMillis());
        if (visible.equals(lastPosted) && elapsed >= lastPostElapsed && elapsed - lastPostElapsed < 60_000L) return;
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.notify(SERVICE_NOTIFICATION_ID, buildServiceNotification(snapshot));
            lastPostElapsed = elapsed;
            lastPosted = visible;
        } catch (Exception ignored) {
            lastPosted = null;
        }
    }

    /** 发送高优先级提醒通知。 */
    public void alert(String title, String body, boolean blocked) {
        alert(title, body, blocked, false);
    }

    /** Keep a tray entry, but don't put a second banner over the active overlay. */
    void alert(String title, String body, boolean blocked, boolean overlayVisible) {
        post(title, body, overlayVisible, "", 0);
    }

    boolean prompt(String title, String body, boolean visible, String key, int seconds) {
        return post(title, body, visible, key, seconds);
    }

    void clearPrompt() {
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(ALERT_NOTIFICATION_ID);
        } catch (RuntimeException ignored) {
            // A disabled system channel cannot interrupt a durable rest transition.
        }
    }

    private boolean post(String title, String body, boolean overlayVisible, String key, int seconds) {
        try {
            return postIfAllowed(title, body, overlayVisible, key, seconds);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private boolean postIfAllowed(String title, String body, boolean overlayVisible, String key, int seconds) {
        if (!canPostNotifications() || !androidx.core.app.NotificationManagerCompat.from(context)
                .areNotificationsEnabled()) return false;
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return false;
        // On Android 8+ a silent notification can still pop over an attached hint
        // on a high-importance channel. Use the existing quiet status lane only
        // when the user permits both notifications. Never raise channel importance.
        String channelId = overlayVisible ? CHANNEL_SERVICE : CHANNEL_ALERT;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = nm.getNotificationChannel(CHANNEL_ALERT);
            if (channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
            if (overlayVisible) {
                NotificationChannel status = nm.getNotificationChannel(CHANNEL_SERVICE);
                if (status == null || status.getImportance() < NotificationManager.IMPORTANCE_MIN
                        || status.getImportance() > NotificationManager.IMPORTANCE_LOW) return false;
            }
        }
        PendingIntent pending = PendingIntent.getActivity(context, 2, MainActivity.home(context),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder notification = new NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_flowbreak)
                .setColor(0xff1c5943)
                .setSilent(overlayVisible)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(overlayVisible ? NotificationCompat.PRIORITY_LOW : NotificationCompat.PRIORITY_HIGH);
        if (!key.isEmpty()) {
            PendingIntent rest = PendingIntent.getActivity(context, 12, RestEntryActivity.fromPrompt(context, key),
                    PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            notification.addAction(R.drawable.ic_stat_flowbreak, "现在休息 " + BreakPlan.rest(seconds), rest);
        }
        nm.notify(ALERT_NOTIFICATION_ID, notification.build());
        return true;
    }

    public boolean canPostNotifications() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 构建常驻通知正文：显示当前状态与剩余额度。
     * 纯函数，便于 JVM 测试。
     */
    public static String formatServiceContent(State snapshot) {
        return formatServiceContent(snapshot, System.currentTimeMillis());
    }

    static String formatTitle(State snapshot) {
        if (snapshot.machineState == null) return "FlowBreak · 正在确认状态";
        if (snapshot.integrityFailure) return "FlowBreak · 保护待确认";
        if (snapshot.machineState == BlockStateMachine.State.RESTING) return "FlowBreak · 正在休息";
        if (!snapshot.monitoringEnabled) return "FlowBreak · 保护已暂停";
        if (snapshot.targetAppsEmpty) return "FlowBreak · 未选择应用";
        if (snapshot.machineState == BlockStateMachine.State.BLOCKED) return "FlowBreak · 应用已暂停";
        return "FlowBreak · 使用计时";
    }

    public static String formatServiceContent(State snapshot, long now) {
        if (snapshot.machineState == null) return "正在读取本机设置…";
        if (snapshot.integrityFailure) return "无法确认计时状态，请打开应用检查";
        BlockStateMachine.State state = snapshot.machineState;
        if (state == BlockStateMachine.State.RESTING) {
            return snapshot.monitoringEnabled && !snapshot.targetAppsEmpty
                    ? "锁屏也能计时，到时请确认完成" : "保护已暂停 · 本次休息仍在计时";
        }
        if (state == BlockStateMachine.State.GRACE) {
            long remaining = snapshot.graceUntil - now;
            if (remaining <= 0L) return "访问窗口已结束";
            long seconds = (long) Math.ceil(remaining / 1000d);
            return "访问窗口 · 还剩 " + seconds / 60L + ":"
                    + String.format(java.util.Locale.ROOT, "%02d", seconds % 60L);
        }
        if (!snapshot.monitoringEnabled) return "已停止累计使用时间，点击返回首页";
        if (snapshot.targetAppsEmpty) return "选择要提醒的应用后再开始计时";
        int usedMin = (int) (snapshot.sessionMs / 60_000L);
        int limitMin = snapshot.limitMinutes;
        int remainMin = Math.max(0, limitMin - usedMin);
        if (state == BlockStateMachine.State.BLOCKED) {
            return "先停一下，完成休息后重新计时";
        }
        if (remainMin > 0) {
            return "连续使用 " + usedMin + "/" + limitMin + " 分钟 · 还剩 " + remainMin + " 分钟";
        }
        return "连续使用 " + usedMin + "/" + limitMin + " 分钟";
    }

    /** 不可变通知状态快照，由 Service 每次传入。 */
    public static final class State {
        public final BlockStateMachine.State machineState;
        public final long sessionMs;
        public final long graceUntil;
        public final int limitMinutes;
        public final boolean targetAppsEmpty;
        public final boolean monitoringEnabled;
        public final boolean integrityFailure;

        boolean showProgress() {
            return monitoringEnabled && !targetAppsEmpty && !integrityFailure
                    && limitMinutes > 0 && machineState != null
                    && machineState != BlockStateMachine.State.RESTING
                    && machineState != BlockStateMachine.State.GRACE
                    && machineState != BlockStateMachine.State.BLOCKED;
        }

        public State(
                BlockStateMachine.State machineState,
                long sessionMs,
                long graceUntil,
                int limitMinutes,
                boolean targetAppsEmpty,
                boolean monitoringEnabled,
                boolean integrityFailure
        ) {
            this.machineState = machineState;
            this.sessionMs = sessionMs;
            this.graceUntil = graceUntil;
            this.limitMinutes = limitMinutes;
            this.targetAppsEmpty = targetAppsEmpty;
            this.monitoringEnabled = monitoringEnabled;
            this.integrityFailure = integrityFailure;
        }
    }
}
