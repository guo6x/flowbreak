package com.flowbreak.app;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.ContextCompat;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A real first screen without Capacitor, browser initialization or protected-session side effects. */
public class LocalBreakActivity extends NativePage {
    // Legacy preferences remain local on upgrade. Neither bypasses the native launcher.
    static final String LOCAL_FIRST = "preferLocalStart";
    static final String FULL_MODE = "fullModeChosen";
    static final String NO_WEBVIEW = "rendererUnavailable";
    // The reminder page and the launcher can display the same free break in this process.
    private static String selectedTimer;
    private static String selectedExercise;
    final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::updateTimer;
    private final OnBackPressedCallback toolBack = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() {
            if (!checking) showHome();
        }
    };
    private int boot;
    private LocalBreakTimer timer;
    private Button resumeLocal;
    private Button leaveTimer;
    private TextView clock;
    private TextView heading;
    private TextView description;
    private Button end;
    private TextView saved;
    private Button record;
    private RestGuide guide;
    private String exercise = "eye";
    private boolean cuePlayed;
    private boolean recordBusy;
    private int selected = 2;
    private boolean leaving;
    private boolean resumed;
    private boolean webReady;
    private boolean confirmingData;
    private boolean meteredAccepted;
    private Consumer<Boolean> opening;
    private final Runnable openingTimeout = this::openingFailed;
    private boolean checking;
    private boolean receiverRegistered;
    private volatile BackgroundCheck check;
    private ScheduledExecutorService worker;
    private String result;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            BackgroundCheck current = check;
            if (current != null) current.screenOff();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            selected = state.getInt("duration", 2);
            exercise = state.getString("exercise", "eye");
            cuePlayed = state.getBoolean("cue", false);
            result = state.getBoolean("checking") ? interrupted() : state.getString("result");
        } else if (!(this instanceof MainActivity) && getIntent().getBooleanExtra(NO_WEBVIEW, false)) {
            result = "完整功能尚未加载。如多次打不开，请启用或更新 Android 系统 WebView。仍可使用自由休息。";
        }
        boot = RestSessionClock.currentBootCount(this);
        timer = new LocalBreakTimer(prefs(), boot, SystemClock.elapsedRealtime());
        if (state == null && fromReminder()) {
            if (!ReminderService.acceptBreak(getIntent().getStringExtra("noticeKey"))) {
                finish();
                return;
            }
            // A finished timer stays available for recording, but is not a running break.
            long now = SystemClock.elapsedRealtime();
            if (timer.secondsLeft(now) == 0) timer.start(2, now);
        }
        createPage();
        getOnBackPressedDispatcher().addCallback(this, toolBack);
        if (state != null && state.getBoolean("opening")) {
            // A recreation can land on a different network.
            showDataConfirmation();
            return;
        }
        if (state != null && state.getBoolean("confirmingData")) {
            showDataConfirmation();
            return;
        }
        if (timer.active() && (state == null ? !showProtectionFirst() : state.getBoolean("timer"))) showTimer();
        else showHome();
    }

    boolean showProtectionFirst() { return false; }
    boolean showWelcomeArt() { return true; }
    void dailyControls() {}
    void leavingHome() {}

    private boolean needsDataConfirmation() {
        try {
            ConnectivityManager network = getSystemService(ConnectivityManager.class);
            return network == null || network.getActiveNetwork() == null || network.isActiveNetworkMetered();
        } catch (RuntimeException unavailable) {
            return true;
        }
    }

    void requestFullMode() {
        if (leaving || opening != null || confirmingData) return;
        showDataConfirmation();
    }

    private void showDataConfirmation() {
        resetPage();
        confirmingData = true;
        toolBack.setEnabled(true);
        boolean metered = needsDataConfirmation();
        text(page, "更多功能与备份", 24, INK, 0, true);
        text(page, "可使用备份与恢复、详细统计、个性设置和运行诊断。日常限额、提醒和休息留在首页就能用。", 15, MUTED, 10, false);
        LinearLayout panel = card(16);
        text(panel, metered ? "当前网络可能计费" : "打开前了解流量", 18, INK, 0, true);
        text(panel, "扩展功能会加载系统网页内核。手机可能下载资源，测试中曾记录约 3 MB。离线打开后重新联网也可能发生。"
                + (metered ? "建议等连上不计费的 Wi-Fi 再打开。" : ""), 15, MUTED, 6, false);
        action(page, "留在首页", true, 16, v -> showHome());
        action(page, metered ? "仍然打开" : "打开扩展功能", false, 8, v -> {
            if (!confirmingData || !resumed) return;
            if (!metered && needsDataConfirmation()) {
                showDataConfirmation();
                return;
            }
            prepareFullMode(metered);
        });
        LinearLayout usage = card(16);
        text(usage, "本次开机以来 · FlowBreak 流量", 16, INK, 0, true);
        TextView totals = text(usage, "", 15, GREEN, 8, true);
        totals.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Runnable update = () -> totals.setText(LocalTraffic.read().display());
        update.run();
        text(usage, "来自系统，含所有网络，更新可能延迟。只能看到计入本应用的字节数，不能判断来源、内容或费用。", 13, MUTED, 8, false);
        action(usage, "刷新读数", false, 10, v -> update.run());
    }

    private void prepareFullMode(boolean accepted) {
        if (leaving || opening != null) return;
        resetPage();
        meteredAccepted = accepted;
        toolBack.setEnabled(true);
        TextView label = text(page, "正在打开 FlowBreak", 23, INK, 0, true);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        text(page, "正在准备扩展功能，首次打开可能需要几秒。", 15, MUTED, 10, false);
        action(page, "返回首页", false, 24, v -> showHome());

        opening = new Consumer<Boolean>() {
            @Override public void accept(Boolean ready) {
                if (opening != this || isFinishing() || isDestroyed()) return;
                main.removeCallbacks(openingTimeout);
                if (!ready) {
                    openingFailed();
                    return;
                }
                webReady = true;
                openWhenVisible();
            }
        };
        // A broken provider must not strand people on the loading screen.
        main.postDelayed(openingTimeout, 20_000L);
        LocalTraffic.remember(LocalTraffic.read());
        FullModeStartup.prepare(getApplicationContext(), opening);
    }

    private void openingFailed() {
        result = "完整功能暂时无法打开。请稍后重试，或检查 Android 系统 WebView 是否可用。";
        showHome();
    }

    private void openWhenVisible() {
        if (!resumed || !webReady || opening == null || leaving || isFinishing() || isDestroyed()) return;
        if (!meteredAccepted && needsDataConfirmation()) {
            showDataConfirmation();
            return;
        }
        opening = null;
        leaving = true;
        try {
            // Never forward extras from an exported launcher intent.
            Intent open = FlowActivity.requested(this);
            if (NativeFlowPermissionManager.isUnsupportedDevice() || prefs().getBoolean("nativeSetup", false)) {
                open.putExtra("navigateTo", "/dashboard");
            }
            startActivity(open);
        } catch (RuntimeException error) {
            leaving = false;
            openingFailed();
        }
    }

    private void resetPage() {
        leavingHome();
        main.removeCallbacks(openingTimeout);
        opening = null;
        webReady = false;
        confirmingData = false;
        meteredAccepted = false;
        toolBack.setEnabled(false);
        main.removeCallbacks(refresh);
        page.removeAllViews();
        scroll.scrollTo(0, 0);
        if (guide != null) guide.hide();
        guide = null;
        clock = null;
        resumeLocal = leaveTimer = null;
    }

    void showHome() {
        resetPage();
        boolean launcher = this instanceof MainActivity;
        boolean unsupported = NativeFlowPermissionManager.isUnsupportedDevice();
        brand();
        if (!launcher || showWelcomeArt()) artwork();
        if (launcher) dailyControls();
        if (launcher && MainActivity.pendingRestore(prefs())) {
            action(page, "更多功能与备份", true, 16, v -> requestFullMode());
            return;
        }
        if (result != null) {
            TextView status = text(page, result, 15, INK, 14, true);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            status.post(() -> scroll.smoothScrollTo(0, status.getTop() - dp(12)));
        }
        syncLocalTimer();
        if (launcher) {
            if (!showProtectionFirst()) freeControls(false);
            else if (!MainActivity.hasRest(prefs()) && timer.active()) localResumeAction(page, false);
            pair(page, option("本机记录", false, v -> startActivity(new Intent(this, HistoryActivity.class))),
                    option("设置与工具", false, v -> showTools(unsupported)), 14);
        } else {
            freeControls(true);
            secondaryTools(unsupported);
            action(page, getIntent().getBooleanExtra(NO_WEBVIEW, false)
                    ? "关闭" : "返回 FlowBreak", false, 10, v -> finish());
        }
    }

    private boolean fromReminder() {
        return !(this instanceof MainActivity) && getIntent().hasExtra("noticeKey");
    }

    private void showTools(boolean unsupported) {
        resetPage();
        toolBack.setEnabled(true);
        text(page, "设置与工具", 24, INK, 0, true);
        if (showProtectionFirst() && !MainActivity.hasRest(prefs())) freeControls(false);
        LinearLayout timing = card(16);
        text(timing, "后台计时", 17, INK, 0, true);
        text(timing, "如果通知迟到，看看手机有没有暂停计时。检查不需要额外权限。", 14, MUTED, 6, false);
        if (unsupported) action(timing, "如何设置系统应用限额", false, 12, v -> showSystemLimits());
        action(timing, "检查后台计时", false, 12, v -> showCheck());
        LinearLayout options = card(14);
        text(options, "偏好与数据", 17, INK, 0, true);
        text(options, "查看流量，或打开详细统计、备份和隐私设置。加载扩展功能前会先征求你的同意。", 14, MUTED, 6, false);
        action(options, "更多功能与备份", false, 12, v -> requestFullMode());
        action(page, "返回首页", true, 18, v -> showHome());
    }

    private void secondaryTools(boolean unsupported) {
        if (unsupported) action(page, "如何设置系统应用限额", false, 14, v -> showSystemLimits());
        action(page, "检查后台计时", false, 12, v -> showCheck());
    }

    boolean showingLocalBreak() { return resumeLocal != null; }

    String localStartLabel() { return "自由休息 " + selected + " 分钟"; }

    private void localResumeAction(LinearLayout parent, boolean primary) {
        resumeLocal = action(parent, "继续自由休息", primary, 12, v -> startLocal());
        updateTimer();
    }

    private void freeControls(boolean primary) {
        LinearLayout card = card(16);
        text(card, "自由休息", 18, INK, 0, true);
        text(card, "无需授权，不改变保护状态。", 14, MUTED, 4, false);
        if (timer.ownsClock(SystemClock.elapsedRealtime())) {
            localResumeAction(card, primary);
            return;
        }
        LinearLayout choices = new LinearLayout(this);
        add(card, choices, 12);
        int[] minutes = {2, 3, 5};
        Button start = button("");
        Runnable update = () -> {
            for (int i = 0; i < choices.getChildCount(); i++) {
                Button option = (Button) choices.getChildAt(i);
                option.setSelected(minutes[i] == selected);
                style(option, option.isSelected());
            }
            start.setText(localStartLabel());
        };
        for (int item : minutes) {
            Button choice = button(item + " 分钟");
            choice.setTextSize(14);
            choice.setPadding(dp(2), dp(5), dp(2), dp(5));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
            if (item != 2) size.setMarginStart(dp(6));
            choices.addView(choice, size);
            choice.setOnClickListener(v -> { selected = item; update.run(); });
        }
        update.run();
        style(start, primary);
        start.setOnClickListener(v -> startLocal());
        add(card, start, 12);
    }

    private void syncLocalTimer() {
        long now = SystemClock.elapsedRealtime();
        if (timer.ownsClock(now)) return;
        timer = new LocalBreakTimer(prefs(), boot, now);
        exercise = "eye";
        cuePlayed = false;
    }

    void startLocal() {
        syncLocalTimer();
        if (!timer.active()) timer.start(selected, SystemClock.elapsedRealtime());
        showTimer();
    }

    private void showTimer() {
        resetPage();
        // Opening a result is not a timer crossing zero while this page was visible.
        if (timer.secondsLeft(SystemClock.elapsedRealtime()) == 0) cuePlayed = true;
        brand();
        RestScene scene = artwork();
        if (timer.identity().equals(selectedTimer)) exercise = selectedExercise;
        heading = text(page, RestGuide.heading(exercise), 23, INK, 20, true);
        guide = new RestGuide(this, scene, false, mode -> {
            selectedTimer = timer.identity();
            exercise = selectedExercise = mode;
            heading.setText(RestGuide.heading(mode));
        });
        guide.show(exercise);
        clock = text(page, "", 27, GREEN, 8, true);
        clock.setFontFeatureSettings("tnum");
        description = text(page, "自由休息 · 不改变保护状态。锁屏也计时，到时可选择是否记录。", 14, MUTED, 6, false);
        saved = text(page, "", 14, INK, 10, false);
        saved.setVisibility(View.GONE);
        saved.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        record = action(page, "记下这次自由休息", true, 14, v -> saveLocal());
        record.setVisibility(View.GONE);
        LocalBreakTimer displayed = timer;
        String back = this instanceof MainActivity || fromReminder() ? "返回首页，继续计时" : "返回，继续计时";
        leaveTimer = action(page, back, true, 14, v -> {
            if (!recordBusy && timer == displayed && v == leaveTimer) leaveLocalTimer();
        });
        // Without a boot identifier a notification timer cannot be transferred to the launcher.
        if (fromReminder() && boot < 0) leaveTimer.setVisibility(View.GONE);
        end = action(page, "提前结束休息", false, 12, v -> {
            if (recordBusy || timer != displayed || clock == null || v != end) return;
            long now = SystemClock.elapsedRealtime();
            if (clock.getVisibility() == View.VISIBLE && timer.secondsLeft(now) == 0) {
                updateTimer();
                return;
            }
            if (timer.ownsClock(now)) timer.clear();
            result = null;
            leaveLocalTimer();
        });
        updateTimer();
    }

    private void leaveLocalTimer() {
        if (fromReminder()) {
            startActivity(MainActivity.home(this));
            finish();
        } else showHome();
    }

    private void saveLocal() {
        long ticks = SystemClock.elapsedRealtime();
        if (recordBusy || !timer.ownsClock(ticks) || timer.secondsLeft(ticks) != 0) return;
        recordBusy = true;
        record.setEnabled(false);
        end.setEnabled(false);
        String key = timer.identity();
        String mode = exercise;
        int seconds = timer.minutes() * 60;
        long at = System.currentTimeMillis();
        LocalBreakTimer owner = timer;
        FlowRepository.writeLocalBreak(() -> {
            boolean ok = false;
            try {
                if (!MainActivity.pendingRestore(prefs()) && owner.ownsClock(SystemClock.elapsedRealtime())) {
                    FlowDatabase.get(this).flowDao().recordPause("local_break", at, mode, seconds, key);
                    ok = true;
                }
            } catch (RuntimeException unavailable) {
                // The user may retry. The local timer identity makes it idempotent.
            }
            boolean success = ok;
            main.post(() -> {
                recordBusy = false;
                if (!alive() || clock == null || !timer.identity().equals(key)) return;
                end.setEnabled(true);
                record.setEnabled(!success);
                if (success) record.setVisibility(View.GONE);
                saved.setVisibility(View.VISIBLE);
                saved.setText(success ? "已记在本机的自由休息中。" : "暂时无法记录。可以重试，也可以直接返回。");
            });
        });
    }

    private void updateTimer() {
        main.removeCallbacks(refresh);
        if ((clock == null && resumeLocal == null) || !timer.active()) return;
        long now = SystemClock.elapsedRealtime();
        if (!timer.ownsClock(now)) {
            showHome();
            return;
        }
        long seconds = timer.secondsLeft(now);
        if (resumeLocal != null) {
            if (seconds == 0) resumeLocal.setText("自由休息已到时，查看结果");
            else main.postDelayed(refresh, seconds * 1000L);
            return;
        }
        clock.setText(MainActivity.time(seconds));
        if (seconds == 0) {
            if (!cuePlayed && resumed && prefs().getBoolean(BreakPlan.CUE, false)) RestGuide.vibrate(this);
            cuePlayed = true;
            heading.setText("这次休息结束了");
            guide.hide();
            clock.setVisibility(View.GONE);
            leaveTimer.setVisibility(View.GONE);
            description.setText("感觉怎么样？可以再放松一会儿，或把这次 " + timer.minutes() + " 分钟的自由休息记下来。");
            if (saved.getVisibility() != View.VISIBLE) record.setVisibility(View.VISIBLE);
            end.setText(fromReminder() ? "返回首页" : "返回");
        } else {
            main.postDelayed(refresh, 1000);
        }
    }

    private void showSystemLimits() {
        resetPage();
        toolBack.setEnabled(true);
        text(page, "用手机自带的应用限额", 23, INK, 0, true);
        text(page, "部分 vivo 和 iQOO 手机可以限制每天使用某个应用的总时长。", 16, MUTED, 12, false);
        text(page, "1　打开系统设置，搜索「健康使用设备」。", 16, INK, 20, false);
        text(page, "2　进入「应用限额」，点「添加限额」，选择想少用的应用。", 16, INK, 12, false);
        text(page, "3　设置每天可用的时长并保存。", 16, INK, 12, false);
        text(page, "只想定时休息？部分版本可在「健康守护」里找「使用时长提醒」。", 15, INK, 16, false);
        TextView note = text(page, "菜单因系统版本而异。限额和提醒由手机管理，无需向 FlowBreak 授权。", 14, MUTED, 12, false);
        action(page, "打开系统设置", true, 24, v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            } catch (RuntimeException unavailable) {
                note.setText("请从桌面手动打开系统设置，搜索「健康使用设备」。部分系统可能没有此功能。");
            }
        });
        action(page, "返回", false, 10, v -> showHome());
    }

    private void showCheck() {
        resetPage();
        toolBack.setEnabled(true);
        text(page, "检查后台计时", 25, INK, 0, true);
        text(page, "开始后会回到桌面。保持亮屏，等 1 到 3 分钟再打开 FlowBreak。", 17, INK, 16, false);
        text(page, "每 2 秒检查一次进程能否运行。只测调度间隔，不查看你打开的应用，不申请权限，也不会开启自动保护。", 15, MUTED, 12, false);
        text(page, "结果只显示在本机。锁屏、进程重启或超过 3 分钟都需要重测。", 14, MUTED, 10, false);
        action(page, "开始并回到桌面", true, 24, v -> {
            if (checking) return;
            checking = true;
            try {
                if (moveTaskToBack(true)) return;
            } catch (RuntimeException unavailable) {
                // Multi-window or an OEM launcher may prevent leaving the task.
            }
            checking = false;
            result = interrupted();
            showHome();
        });
        action(page, "返回", false, 10, v -> showHome());
    }

    private boolean interactive(BackgroundCheck sample) {
        try {
            PowerManager power = getSystemService(PowerManager.class);
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            if (power != null && keyguard != null) return power.isInteractive() && !keyguard.isKeyguardLocked();
        } catch (RuntimeException unavailable) {
            // Never interpret an unreadable device state as a good sample.
        }
        sample.interrupt();
        return false;
    }

    private void beginCheck() {
        BackgroundCheck sample = new BackgroundCheck(SystemClock.elapsedRealtime());
        check = sample;
        try {
            ContextCompat.registerReceiver(this, screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            receiverRegistered = true;
            if (!interactive(sample)) {
                sample.screenOff();
                return;
            }
            ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
            worker = executor;
            executor.scheduleWithFixedDelay(() -> {
                boolean unlocked = interactive(sample);
                if (!sample.sample(SystemClock.elapsedRealtime(), unlocked)) executor.shutdown();
            }, BackgroundCheck.STEP_MS, BackgroundCheck.STEP_MS, TimeUnit.MILLISECONDS);
        } catch (RuntimeException unavailable) {
            sample.interrupt();
        }
    }

    private void stopCheck() {
        if (worker != null) {
            worker.shutdownNow();
            worker = null;
        }
        if (receiverRegistered) {
            unregisterReceiver(screenOff);
            receiverRegistered = false;
        }
        check = null;
        checking = false;
    }

    private String interrupted() { return "本次检查未完成，请重新测试。"; }

    private String describe(BackgroundCheck sample) {
        if (!interactive(sample)) sample.screenOff();
        BackgroundCheck.Result outcome = sample.finish(SystemClock.elapsedRealtime());
        switch (outcome) {
            case TOO_SHORT: return "离开不足 1 分钟，请保持亮屏再试。";
            case TOO_LONG: return "离开超过 3 分钟，已停止检查，请重新测试。";
            case SCREEN_OFF: return "屏幕关闭或已锁定，本次无法判断。";
            case GAP:
                return String.format(Locale.CHINA,
                        "后台 %.1f 秒，第 %.1f 至 %.1f 秒之间没有采样（间隔 %.1f 秒）。提醒可能延迟。%s",
                        sample.duration() / 1000.0, sample.gapStart() / 1000.0,
                        (sample.gapStart() + sample.longest()) / 1000.0, sample.longest() / 1000.0,
                        "这项检查不能验证自动保护。");
            case REGULAR:
                return String.format(Locale.CHINA,
                        "后台 %.1f 秒，最长采样间隔 %.1f 秒。未发现超过 6 秒的停顿，仍不能证明自动保护可靠。",
                        sample.duration() / 1000.0, sample.longest() / 1000.0);
            default: return interrupted();
        }
    }

    @Override protected void onStop() {
        main.removeCallbacks(refresh);
        if (checking && check == null && !isFinishing() && !isChangingConfigurations()) beginCheck();
        super.onStop();
    }

    @Override protected void onStart() {
        super.onStart();
        if (check != null) {
            result = describe(check);
            stopCheck();
            showHome();
        }
        updateTimer();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (leaving) {
            leaving = false;
            showHome();
        }
        openWhenVisible();
        if (checking && check == null) {
            // A rapid task switch can resume without onStop, leaving no window.
            checking = false;
            result = interrupted();
            showHome();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("opening", opening != null);
        state.putBoolean("confirmingData", confirmingData);
        state.putBoolean("checking", checking);
        state.putString("exercise", exercise);
        state.putBoolean("cue", cuePlayed);
        state.putBoolean("timer", clock != null);
        state.putInt("duration", selected);
        state.putString("result", result);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        opening = null;
        main.removeCallbacks(openingTimeout);
        main.removeCallbacks(refresh);
        stopCheck();
        super.onDestroy();
    }
}
