package com.flowbreak.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.room.InvalidationTracker;
import com.getcapacitor.JSObject;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The exported launcher ignores incoming extras. All routes are picked by the user or persisted state. */
public final class MainActivity extends LocalBreakActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable poll = this::refresh;
    private TextView title;
    private TextView detail;
    private TextView progress;
    private TextView today;
    private TextView comparison;
    private long nextSummary;
    private static final long SUMMARY_INTERVAL = 15_000L;
    private Button primary;
    private Button toggle;
    private Button configure;
    private Button pausedRest;
    private Button resumeRest;
    private TextView accessNotice;
    private final Runnable recheckAccess = this::updatePausedRest;
    private volatile boolean visible;
    private boolean busy;
    private boolean triedRestore;
    private boolean recovering;
    private long restoreTime;
    private volatile int visit;
    private String rendered;
    private boolean firstResume = true;
    private boolean homeRequested;
    private String message;
    // Only the home worker touches the tracker. Register before reading, so a
    // checkpoint landing just after onResume cannot leave the old total on screen.
    private InvalidationTracker watched;
    private final Runnable refreshSummary = () -> {
        if (visible && !busy && today != null && alive() && screen().equals(rendered)) {
            requestSummary();
        }
    };
    private final InvalidationTracker.Observer recordsChanged =
            new InvalidationTracker.Observer("daily_usage", "flow_events", "daily_summary") {
                @Override public void onInvalidated(java.util.Set<String> tables) {
                    if (!visible) return;
                    main.removeCallbacks(refreshSummary);
                    main.post(refreshSummary);
                }
            };

    static Intent home(Context context) {
        return new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static boolean pendingRestore(SharedPreferences preferences) {
        return BackupRestore.BUSY.get() || preferences.contains(BackupRestore.PREPARED)
                || preferences.contains(BackupRestore.PROFILE) || preferences.getBoolean("dataErasing", false);
    }

    static boolean wantsProtection(SharedPreferences preferences) {
        return preferences.getBoolean("serviceConfigured", false)
                && preferences.getBoolean("monitoringEnabled", true);
    }

    static boolean hasRest(SharedPreferences preferences) {
        return preferences.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L) > 0L
                && "RESTING".equals(preferences.getString("blockState", ""));
    }

    private boolean restricted() { return NativeFlowPermissionManager.isUnsupportedDevice(); }

    private boolean wantsReminder() {
        return restricted() || ReminderService.enabled(prefs())
                || (!wantsProtection(prefs()) && prefs().getBoolean(ReminderService.CHOICE, false));
    }

    @Override boolean showProtectionFirst() {
        return pendingRestore(prefs()) || ReminderService.enabled(prefs())
                || (!restricted() && (wantsProtection(prefs()) || hasRest(prefs())));
    }

    @Override boolean showWelcomeArt() {
        return !showProtectionFirst() && !configured(wantsReminder());
    }

    private boolean configured(boolean reminder) {
        return reminder ? prefs().contains(ReminderService.TARGETS)
                : !PreferenceUtils.getMigratedTargetApps(prefs()).isEmpty();
    }

    private String screen() {
        return pendingRestore(prefs()) ? "backup"
                : ReminderService.enabled(prefs()) ? "reminders"
                : !restricted() && hasRest(prefs()) ? "rest"
                : !restricted() && wantsProtection(prefs()) ? "protection"
                : wantsReminder() ? "quiet" : "start";
    }

    @Override void dailyControls() {
        homeRequested = false;
        rendered = screen();
        if ("backup".equals(rendered)) {
            text(page, "有一份恢复记录待核对", 23, INK, 22, true);
            text(page, "核对前暂停配置。可在下方打开更多功能，完成上次恢复。", 15, MUTED, 8, false);
            return;
        }
        if (message != null) {
            text(page, message, 15, INK, 14, true).setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }
        if (!restricted()) showInterruption();
        boolean reminder = wantsReminder();
        boolean configured = configured(reminder);
        if (configured || showProtectionFirst()) {
            LinearLayout daily = landscapeCard();
            text(daily, reminder ? "今天 · 只提醒" : "今天 · 所选应用累计", 14, 0xffe2f9ee, 0, true);
            today = text(daily, "—", 29, 0xffffffff, 4, true);
            comparison = text(daily, "正在读取本机记录", 14, 0xfff3fff5, 4, false);
            nextSummary = 0;
            if (visible) main.post(poll);
        }
        if (!showProtectionFirst()) {
            text(page, !configured ? "刷了一会儿，记得歇一歇" : reminder ? "自动提醒已暂停" : "保护已暂停",
                    24, INK, 18, true);
            if (configured) {
                text(page, summary(reminder), 15, GREEN, 8, true);
            }
            text(page, configured ? reminder ? "已保留设置，核对后再开启。后台受限时通知可能延迟。"
                    : "已保留设置，可调整模式和限额，确认后再开启。"
                    : restricted() ? "选几个想少刷的应用，到时发通知。后台可能延迟，这台设备暂不支持拦截。"
                    : "选几个想少刷的应用，让 FlowBreak 在你忘了时间时轻轻提醒。", 15, MUTED, 6, false);
            String setupLabel = configured ? reminder ? "检查并恢复提醒" : "检查并恢复保护"
                    : restricted() ? "设置自动提醒" : "设置使用限额";
            action(page, setupLabel, true, 16, v -> setup(reminder));
            if (configured && !restricted() && !reminder) {
                String duration = BreakPlan.rest(prefs().getInt("restDuration", 180));
                pausedRest = action(page, "引导休息 " + duration, false, 10, v -> rest());
                accessNotice = text(page, "访问时间结束后可再开始引导休息。", 15, MUTED, 10, false);
                updatePausedRest();
            }
            return;
        }

        LinearLayout status = card(14);
        title = text(status, "正在核对状态", 21, INK, 0, true);
        text(status, summary(reminder), 15, MUTED, 5, false);
        progress = text(status, "", 31, GREEN, 8, true);
        progress.setFontFeatureSettings("tnum");
        progress.setVisibility(View.GONE);
        detail = text(status, "", 14, MUTED, 6, false);
        primary = action(status, "查看状态", true, 14, v -> {});
        primary.setVisibility(View.GONE);
        if (!hasRest(prefs())) {
            configure = option("调整设置", false, v -> setup(reminder));
            toggle = option(reminder ? "暂停提醒" : "暂停保护", false, v -> pause(reminder));
            pair(status, configure, toggle, 10);
        } else {
            resumeRest = action(status, "查看引导休息", true, 12, v -> rest());
        }
    }

    private void updatePausedRest() {
        main.removeCallbacks(recheckAccess);
        if (pausedRest == null) return;
        SharedPreferences data = prefs();
        long remaining = 0L;
        if ("GRACE".equals(data.getString("blockState", ""))) {
            long wall = System.currentTimeMillis();
            long now = SystemClock.elapsedRealtime();
            long end = data.getLong("graceUntil", 0L);
            AccessWindowClock clock = AccessWindowClock.read(data, end, wall, now,
                    RestSessionClock.currentBootCount(this));
            if (clock != null) remaining = clock.wallEnd(end, wall, now) - wall;
        }
        accessNotice.setVisibility(remaining > 0 ? View.VISIBLE : View.GONE);
        pausedRest.setVisibility(remaining > 0 ? View.GONE : View.VISIBLE);
        if (visible && remaining > 0) main.postDelayed(recheckAccess, remaining);
    }

    private String summary(boolean reminder) {
        int count = reminder ? prefs().getStringSet(ReminderService.TARGETS, Collections.emptySet()).size()
                : PreferenceUtils.getMigratedTargetApps(prefs()).size();
        int limit = prefs().getInt(reminder ? ReminderService.MINUTES : "limitMinutes", 25);
        return count + (count == 1 ? " 个应用 " : " 个应用共用 ") + limit + " 分钟"
                + (reminder ? " · 只提醒" : BreakPlan.standard(prefs()) ? " · 标准" : " · 严格");
    }

    private void showInterruption() {
        long id = prefs().getLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, 0L);
        if (id <= 0 || id == prefs().getLong(FlowServiceStateStore.PREF_INTERRUPTION_NOTICE_SEEN, 0L)
                || hasRest(prefs())) return;
        LinearLayout note = card(14);
        text(note, "上次休息中断了", 17, INK, 0, true);
        text(note, "上次没有记为完成。准备好后，可以重新休息。", 14, MUTED, 4, false);
        action(note, "知道了", false, 10, v -> {
            note.setVisibility(View.GONE);
            worker.execute(() -> NativeFlowServiceController.acknowledgeRestInterruption(prefs(), id));
        });
    }

    private void setup(boolean quiet) {
        if (busy || pendingRestore(prefs())) return;
        message = null;
        startActivity(new Intent(this, SetupActivity.class).putExtra("reminder", quiet));
    }

    private void rest() {
        if (!busy && !restricted() && !ReminderService.enabled(prefs()) && !pendingRestore(prefs())) {
            startActivity(new Intent(this, RestEntryActivity.class));
        }
    }

    private void pause(boolean quiet) {
        if (busy || !screen().equals(rendered)) return;
        busy = true;
        toggle.setEnabled(false);
        int version = ++visit;
        worker.execute(() -> {
            String error = null;
            try {
                SharedPreferences.Editor edit = prefs().edit();
                if (quiet) edit.putBoolean(ReminderService.ENABLED, false);
                else edit.putBoolean("monitoringEnabled", false);
                boolean durable = edit.commit();
                if (quiet) ReminderService.stop(this);
                else new NativeFlowServiceController(this).sendAction(FlowForegroundService.ACTION_STOP);
                if (!durable) error = "暂停状态可能未能保存，重新打开后请核对。";
            } catch (RuntimeException failure) {
                error = "停止服务未得到确认，请检查常驻通知与权限。";
            }
            String result = error;
            main.post(() -> {
                busy = false;
                if (!alive()) return;
                message = result;
                if (rendered != null && (version == visit || visible)) showHome();
            });
        });
    }

    private void refresh() {
        main.removeCallbacks(poll);
        if (!visible || rendered == null || busy || !alive()) return;
        if (!screen().equals(rendered)) {
            showHome();
            return;
        }
        int version = visit;
        if (today != null && SystemClock.elapsedRealtime() >= nextSummary) requestSummary();
        if (title == null) return;
        boolean quiet = ReminderService.enabled(prefs());
        boolean attempt = !triedRestore || recovering;
        boolean explicit = recovering;
        recovering = false;
        triedRestore = true;
        worker.execute(() -> {
            try {
                SharedPreferences data = prefs();
                NativeFlowPermissionManager gate = new NativeFlowPermissionManager(this);
                boolean dispatched = false;
                if (attempt && visible && version == visit && !pendingRestore(data)) {
                    if (quiet && ReminderService.eligible(data) && !ReminderService.running()
                            && gate.hasUsageStats() && ReminderService.notificationsAllowed(this)) {
                        ReminderService.launch(this);
                        dispatched = true;
                    } else if (!quiet && !restricted() && !ReminderService.enabled(data)
                            && (!FlowForegroundService.isProtectionServiceRuntimeActive() || explicit)
                            && ((wantsProtection(data) && gate.evaluateCorePrerequisites(true,
                                    PreferenceUtils.getMigratedTargetApps(data).size()).isAllowed())
                            || (!data.getBoolean("monitoringEnabled", true) && hasRest(data) && gate.hasUsageStats()))) {
                        if (version == visit && visible && !pendingRestore(data)
                                && (wantsProtection(data) || hasRest(data))) {
                            new NativeFlowServiceController(this).sendAction(FlowForegroundService.ACTION_RELOAD);
                            dispatched = true;
                        }
                    }
                }
                boolean sent = dispatched;
                JSObject state = quiet ? null : new NativeFlowServiceController(this).blockState(data);
                JSObject health = quiet ? null : NativeFlowServiceController.protectionStatus(data, gate);
                boolean permitted = !quiet || (gate.hasUsageStats() && ReminderService.notificationsAllowed(this));
                main.post(() -> {
                    if (!valid(version)) return;
                    if (sent) restoreTime = SystemClock.elapsedRealtime();
                    if (quiet) showReminder(permitted);
                    else showProgress(state, health);
                    main.postDelayed(poll, 1000L);
                });
            } catch (RuntimeException error) {
                main.post(() -> {
                    if (!valid(version)) return;
                    update(title, "暂时无法确认运行状态");
                    update(detail, hasRest(prefs()) ? "请回休息页检查，确认前不会放行。"
                            : quiet ? "请检查使用情况访问和通知设置，再试一次。"
                            : "请检查使用情况访问和悬浮窗权限，再试一次。");
                    progress.setVisibility(View.GONE);
                    primary.setVisibility(View.GONE);
                    if (configure != null) update(configure, "检查设置");
                    if (resumeRest != null) update(resumeRest, "查看引导休息");
                    main.postDelayed(poll, 2000L);
                });
            }
        });
    }

    private void requestSummary() {
        nextSummary = SystemClock.elapsedRealtime() + SUMMARY_INTERVAL;
        int version = visit;
        boolean reminder = wantsReminder();
        worker.execute(() -> readSummary(version, reminder));
    }

    private void stopWatching() {
        main.removeCallbacks(refreshSummary);
        worker.execute(() -> {
            if (watched == null) return;
            InvalidationTracker tracker = watched;
            watched = null;
            tracker.removeObserver(recordsChanged);
        });
    }

    private void readSummary(int version, boolean reminder) {
        if (!visible || visit != version) return;
        try {
            if (watched == null) {
                InvalidationTracker tracker = FlowDatabase.get(this).getInvalidationTracker();
                tracker.addObserver(recordsChanged);
                watched = tracker;
            }
            org.json.JSONArray days = new NativeFlowStatisticsService(this).statisticsHistory(2).optJSONArray("days");
            org.json.JSONObject previous = days.optJSONObject(0);
            org.json.JSONObject current = days.optJSONObject(1);
            String key = reminder ? "reminderStopCount" : "earlyStopCount";
            int stops = current.optInt(key);
            String value = reminder ? "提醒后停下 " + stops + " 次"
                    : HistoryActivity.duration(current.optLong("screenTimeSeconds"));
            String detail = (reminder ? "昨天停下 " : "拦截前停下 " + stops + " 次   ·   昨天 ")
                    + previous.optInt(key) + " 次";
            if (stops > 0 && previous.optInt(key) == 0) {
                detail = reminder ? "只统计提醒后离开所选应用的次数" : "拦截前停下 " + stops + " 次";
            } else if (stops == 0 && previous.optInt(key) == 0) {
                detail = reminder ? "到时离开所选应用 30 秒就记一次" : "提醒后离开 30 秒，记一次停下";
            }
            if (reminder && current.optInt("localBreakCount") > 0) {
                detail = "主动记录休息 " + current.optInt("localBreakCount") + " 次"
                        + (previous.optInt(key) > 0 ? "   ·   昨天停下 " + previous.optInt(key) + " 次" : "");
            }
            setSummary(version, value, detail);
        } catch (RuntimeException unavailable) {
            setSummary(version, "—", "今日统计暂时不可用");
        }
    }

    private void setSummary(int version, String value, String line) {
        main.post(() -> {
            if (!visible || !alive() || visit != version || today == null || !screen().equals(rendered)) return;
            update(today, value);
            update(comparison, line);
        });
    }

    private boolean valid(int version) {
        if (version != visit || !visible || title == null || !alive()) return false;
        if (screen().equals(rendered)) return true;
        showHome();
        return false;
    }

    private static void update(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private void displayTime(String value) {
        update(progress, value);
        progress.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void buttonAction(String label, Runnable run) {
        primary.setVisibility(View.VISIBLE);
        update(primary, label);
        primary.setOnClickListener(v -> run.run());
    }

    private boolean starting() {
        return restoreTime > 0 && SystemClock.elapsedRealtime() - restoreTime < 6_000L;
    }

    private void retry() {
        if (busy || starting()) return;
        recovering = true;
        restoreTime = SystemClock.elapsedRealtime();
        primary.setVisibility(View.GONE);
        update(title, "正在重新核对");
        visit++;
        refresh();
    }

    static String time(long seconds) {
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private void showReminder(boolean permitted) {
        ReminderService.Snapshot status = ReminderService.status();
        boolean fresh = permitted && ReminderService.running() && status.fresh(SystemClock.elapsedRealtime());
        boolean confirmed = fresh && status.confirmed;
        update(title, !permitted ? "提醒缺少权限" : !fresh ? starting() ? "正在开启提醒" : "提醒可能已中断"
                : !confirmed ? "暂时无法确认使用状态"
                : status.reminded ? "已发出休息提醒" : !status.observed ? "提醒已开启" : "本轮已使用");
        displayTime(confirmed && status.observed && !status.reminded ? time(status.used / 1000L) : "");
        String note = !permitted ? "请开启使用情况访问和提醒通知。" : !fresh
                ? ReminderService.running() ? "未收到新的计时记录，请重新检查。" : status.state
                : !confirmed ? status.state + "。切换应用后再查看。"
                : status.reminded ? "离开所选应用 30 秒后开始下一轮。"
                : "只发通知，不会拦截。后台受限时可能延迟。";
        if (confirmed && status.delay > 0) {
            note += " 上次间隔 " + status.delay / 1000 + " 秒，" + (status.replayed
                    ? "已按系统记录核对。" : "停顿期间未补计。");
        }
        update(detail, note);
        if (configure != null) update(configure, permitted ? "调整设置" : "检查设置");
        if (permitted && !fresh && !starting() && !ReminderService.running()) buttonAction("恢复提醒", this::retry);
        else if (showingLocalBreak()) primary.setVisibility(View.GONE);
        else buttonAction(localStartLabel(), this::startLocal);
    }

    private void showProgress(JSObject block, JSObject health) {
        boolean available = health.optBoolean("coreProtectionOperational");
        String state = block.optString("state");
        if ("RESTING".equals(state) || "GRACE".equals(state) || (!available && starting())) {
            primary.setVisibility(View.GONE);
        }
        if ("RESTING".equals(state)) {
            org.json.JSONObject permissions = health.optJSONObject("permissions");
            boolean permitted = permissions != null && permissions.optBoolean("hasUsageStats")
                    && (!wantsProtection(prefs()) || permissions.optBoolean("hasOverlay"));
            long remaining = permitted && health.optBoolean("serviceRuntimeActive")
                    ? RestEntryActivity.remainingSeconds(block) : -1L;
            update(title, remaining < 0 ? "引导休息待核对" : remaining == 0 ? "引导休息到时，待确认" : "引导休息中");
            displayTime(remaining > 0 ? time(remaining) : "");
            update(detail, !permitted ? "请回到引导休息页检查所需权限。"
                    : remaining < 0 ? "请回到引导休息页检查计时。"
                    : remaining == 0 ? "确认前使用所选应用累计满 5 秒，仍会中断休息。"
                    : "锁屏也计时，到时请回到引导休息页确认。");
            if (resumeRest != null) update(resumeRest, remaining < 0 ? "查看引导休息"
                    : remaining == 0 ? "去确认完成" : "继续引导休息");
            return;
        }
        if (!available) {
            boolean missing = "USAGE_ACCESS_MISSING".equals(health.optString("reason"))
                    || "OVERLAY_MISSING".equals(health.optString("reason"));
            update(title, starting() ? "正在核对保护" : "保护尚未确认");
            displayTime("");
            update(detail, missing ? "请核对使用情况访问和悬浮窗权限。" : "还没有确认计时正常，请检查设置或重试。");
            if (configure != null) update(configure, missing ? "检查设置" : "调整设置");
            if (missing) primary.setVisibility(View.GONE);
            else if (!starting()) buttonAction("恢复保护", this::retry);
            return;
        }
        boolean grace = "GRACE".equals(state);
        boolean blocked = "BLOCKED".equals(state);
        long seconds = grace ? Math.max(0L, (block.optLong("graceUntil") - System.currentTimeMillis() + 999L) / 1000L)
                : block.optLong("sessionSeconds");
        update(title, grace ? "还可使用" : blocked ? "该休息了" : seconds == 0 ? "保护已开启" : "保护中 · 本轮已用");
        if (configure != null) update(configure, "调整设置");
        displayTime(grace || (!blocked && seconds > 0) ? time(seconds) : "");
        boolean degraded = health.optBoolean("strongBlockingRequested") && !health.optBoolean("strongBlockingOperational");
        String rest = BreakPlan.rest(prefs().getInt("restDuration", 180));
        String note = grace ? "访问时间结束后恢复限额。"
                : blocked ? (BreakPlan.standard(prefs()) ? BreakPlan.standardRestHint(rest)
                        : "完成引导休息后，下一轮从零计时。")
                : seconds == 0 ? "使用所选应用时开始计时。" : "离开所选应用 30 秒后重新计时。";
        update(detail, (degraded ? "基础保护已开启，强阻断暂不可用。" : "") + note);
        if (!grace) buttonAction("引导休息 " + rest, this::rest);
    }

    @Override void leavingHome() {
        if (today != null) stopWatching();
        rendered = null;
        title = detail = progress = today = comparison = null;
        primary = toggle = configure = pausedRest = resumeRest = null;
        accessNotice = null;
        main.removeCallbacks(recheckAccess);
        visit++;
        main.removeCallbacks(poll);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Android resumes after dispatching an intent. Build the page once, using
        // the latest preferences, rather than also rebuilding it while paused.
        homeRequested = rendered != null || showProtectionFirst();
    }

    @Override protected void onResume() {
        int beforeResume = visit;
        super.onResume();
        visible = true;
        triedRestore = false;
        boolean initial = firstResume;
        firstResume = false;
        if (rendered == null && !homeRequested) return;
        boolean returning = !initial && !busy && beforeResume == visit;
        if (homeRequested || returning || !screen().equals(rendered)) showHome();
        else {
            if (pausedRest != null) updatePausedRest();
            nextSummary = 0;
            refresh();
        }
    }

    @Override protected void onPause() {
        visible = false;
        if (today != null) stopWatching();
        visit++;
        main.removeCallbacks(poll);
        main.removeCallbacks(recheckAccess);
        super.onPause();
    }

    @Override protected void onDestroy() {
        leavingHome();
        worker.shutdown();
        super.onDestroy();
    }
}
