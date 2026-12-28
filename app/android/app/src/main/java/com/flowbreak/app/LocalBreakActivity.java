package com.flowbreak.app;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A real first screen without Capacitor, browser initialization or protected-session side effects. */
public class LocalBreakActivity extends ComponentActivity {
    static final String FULL_MODE = "fullModeChosen";
    static final String LOCAL_FIRST = "preferLocalStart";
    static final String NO_WEBVIEW = "rendererUnavailable";
    private static final int INK = 0xff1e3328;
    private static final int MUTED = 0xff465b51;
    private static final int GREEN = 0xff1a704f;
    private static final int TINT = 0xffdfefe6;
    private static final int PAPER = 0xfff4f7f3;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::updateTimer;
    private final OnBackPressedCallback toolBack = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() {
            if (!checking) showHome();
        }
    };
    private LocalBreakTimer timer;
    private ScrollView scroll;
    private LinearLayout page;
    private TextView clock;
    private TextView heading;
    private TextView description;
    private Button end;
    private Bitmap landscape;
    private int selected = 2;
    private boolean leaving;
    private boolean resumed;
    private boolean webReady;
    private boolean confirmingData;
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

    boolean openExistingSession(SharedPreferences prefs) { return false; }

    private SharedPreferences prefs() {
        return getSharedPreferences(FlowServiceStateStore.PREFS, MODE_PRIVATE);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            selected = state.getInt("duration", 2);
            result = state.getBoolean("checking") ? interrupted() : state.getString("result");
        } else if (!(this instanceof MainActivity) && getIntent().getBooleanExtra(NO_WEBVIEW, false)) {
            result = "完整功能尚未加载。如多次打不开，请启用或更新 Android 系统 WebView。现在仍可独立计时。";
        }
        int boot = RestSessionClock.currentBootCount(this);
        timer = new LocalBreakTimer(prefs(), boot, SystemClock.elapsedRealtime());
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(PAPER);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(520));
        root.addView(scroll, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));
        page = column();
        page.setGravity(Gravity.CENTER_VERTICAL);
        page.setPadding(dp(22), dp(20), dp(22), dp(20));
        scroll.addView(page);
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this, toolBack);
        if (state == null && openExistingSession(prefs())) {
            prepareFullMode();
            return;
        }
        if (state != null && state.getBoolean("opening")) {
            // Do not carry a first-run decision across recreation on another network.
            if (openExistingSession(prefs())) prepareFullMode();
            else requestFullMode();
            return;
        }
        if (state != null && state.getBoolean("confirmingData")) {
            showDataConfirmation();
            return;
        }
        if (timer.active()) showTimer();
        else showHome();
        root.post(() -> FirstFrame.reportAfterDraw(this, root));
    }

    private boolean needsDataConfirmation() {
        if (prefs().getBoolean(FULL_MODE, false)) return false;
        try {
            ConnectivityManager network = getSystemService(ConnectivityManager.class);
            return network == null || network.isActiveNetworkMetered();
        } catch (RuntimeException unavailable) {
            return true;
        }
    }

    private void requestFullMode() {
        if (leaving || opening != null) return;
        if (!needsDataConfirmation()) {
            prepareFullMode();
            return;
        }
        showDataConfirmation();
    }

    private void showDataConfirmation() {
        resetPage();
        confirmingData = true;
        toolBack.setEnabled(true);
        artwork();
        text(page, "要用当前网络打开吗？", 24, INK, 22, true);
        text(page, "当前网络可能按流量计费。首次打开完整功能时，系统组件可能下载资源。"
                + "测试中曾记录约 3 MB，实际用量因设备而异。", 16, MUTED, 12, false);
        text(page, "你可以先用独立计时，连上不计费的 Wi-Fi 后再打开。", 15, MUTED, 8, false);
        action(page, "先用独立计时", true, 24, v -> showHome());
        action(page, "仍然打开", false, 10, v -> prepareFullMode());
    }

    private void prepareFullMode() {
        if (leaving || opening != null) return;
        resetPage();
        toolBack.setEnabled(true);
        TextView label = text(page, "正在打开 FlowBreak", 23, INK, 0, true);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        text(page, "正在准备完整功能，首次打开可能需要几秒。", 15, MUTED, 10, false);
        action(page, "返回独立计时", false, 24, v -> showHome());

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
        FullModeStartup.prepare(getApplicationContext(), opening);
    }

    private void openingFailed() {
        result = "完整功能暂时无法打开。请稍后重试，或检查 Android 系统 WebView 是否可用。";
        showHome();
    }

    private void openWhenVisible() {
        if (!resumed || !webReady || opening == null || leaving || isFinishing() || isDestroyed()) return;
        opening = null;
        leaving = true;
        try {
            // Never forward extras from an exported launcher intent.
            Intent open = new Intent(this, FlowActivity.class);
            if (NativeFlowPermissionManager.isUnsupportedDevice()) {
                open.putExtra("navigateTo", "/dashboard");
            }
            startActivity(open);
            finish();
        } catch (RuntimeException error) {
            leaving = false;
            openingFailed();
        }
    }

    private void resetPage() {
        main.removeCallbacks(openingTimeout);
        opening = null;
        webReady = false;
        confirmingData = false;
        toolBack.setEnabled(false);
        main.removeCallbacks(refresh);
        page.removeAllViews();
        scroll.scrollTo(0, 0);
        clock = null;
    }

    private void showHome() {
        resetPage();
        boolean launcher = this instanceof MainActivity;
        boolean unsupported = NativeFlowPermissionManager.isUnsupportedDevice();
        TextView brand = text(page, "FlowBreak", 20, GREEN, 0, true);
        brand.setCompoundDrawablePadding(dp(10));
        android.graphics.drawable.Drawable logo = ContextCompat.getDrawable(this, R.mipmap.ic_launcher_round);
        if (logo != null) {
            logo.setBounds(0, 0, dp(36), dp(36));
            brand.setCompoundDrawablesRelative(logo, null, null, null);
        }
        artwork();
        if (launcher && !unsupported) {
            text(page, "给注意力，留一点空白", 25, INK, 20, true);
            text(page, "设定想少刷的应用和时长，快到限额时提醒你，也可以先休息一会儿。", 15, MUTED, 6, false);
            action(page, "打开完整功能", true, 16, v -> requestFullMode());
            text(page, "首次打开完整功能时，系统可能下载资源，曾记录约 3 MB 流量。可等连上 Wi-Fi 再打开。", 13, MUTED, 8, false);
        }
        LinearLayout card = column();
        card.setPadding(dp(16), dp(15), dp(16), dp(16));
        card.setBackground(round(Color.WHITE, 22));
        add(page, card, 18);
        text(card, "独立休息计时", 19, INK, 0, true);
        text(card, unsupported ? "这台设备的后台计时可能中断，暂不开启自动保护。你仍可随时休息，无需授权。"
                : "无需授权，不加载网页。只计时，不拦截应用，也不改变保护状态。", 14, MUTED, 5, false);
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
            start.setText(String.format(Locale.CHINA, "休息 %d 分钟", selected));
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
        style(start, unsupported || !launcher);
        start.setOnClickListener(v -> {
            timer.start(selected, SystemClock.elapsedRealtime());
            showTimer();
        });
        add(card, start, 12);
        if (result != null) {
            TextView status = text(page, result, 15, INK, 14, true);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            status.post(() -> scroll.smoothScrollTo(0, status.getTop() - dp(12)));
        }
        if (unsupported) action(page, "如何设置系统应用限额", false, 14, v -> showSystemLimits());
        action(page, "检查后台计时", false, 14, v -> showCheck());
        if (!unsupported && (!launcher || prefs().getBoolean(FULL_MODE, false)
                || prefs().getBoolean(LOCAL_FIRST, false))) {
            CheckBox prefer = new CheckBox(this);
            prefer.setText("优先打开独立计时");
            prefer.setTextColor(INK);
            prefer.setTextSize(16);
            prefer.setMinHeight(dp(48));
            prefer.setChecked(prefs().getBoolean(LOCAL_FIRST, false));
            prefer.setOnCheckedChangeListener((view, value) -> prefs().edit().putBoolean(LOCAL_FIRST, value).apply());
            add(page, prefer, 10);
            text(page, "下次重新启动应用时生效。保护已开启、休息待核对或备份待恢复时，仍先打开完整功能。", 13, MUTED, 0, false);
        }
        if (!launcher) action(page, getIntent().getBooleanExtra(NO_WEBVIEW, false)
                ? "关闭" : "返回 FlowBreak", false, 10, v -> finish());
        else if (unsupported) {
            action(page, "查看设置和历史", false, 10, v -> requestFullMode());
            text(page, "此入口会打开完整功能，首次加载时系统可能下载资源并计入流量。", 13, MUTED, 6, false);
        }
    }

    private void showTimer() {
        resetPage();
        artwork();
        heading = text(page, "放下手机，看向远处", 23, INK, 28, true);
        clock = text(page, "", 56, GREEN, 12, true);
        clock.setFontFeatureSettings("tnum");
        description = text(page, "锁屏也能计时，回来后查看结果。独立计时不发通知，不计入休息记录，也不开放访问窗口。", 15, MUTED, 8, false);
        end = action(page, "结束计时", false, 28, v -> {
            timer.clear();
            result = null;
            showHome();
        });
        updateTimer();
    }

    private void updateTimer() {
        main.removeCallbacks(refresh);
        if (clock == null || !timer.active()) return;
        long seconds = timer.secondsLeft(SystemClock.elapsedRealtime());
        clock.setText(String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60));
        if (seconds == 0) {
            heading.setText("这次休息结束了");
            description.setText("活动一下肩颈，感受一下现在的状态。");
            end.setText("返回");
            style(end, true);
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

    private void artwork() {
        if (landscape == null) {
            try (InputStream stream = getAssets().open("public/scenes/0-small.webp")) {
                landscape = BitmapFactory.decodeStream(stream);
            } catch (IOException ignored) { return; }
        }
        if (landscape == null) return;
        ImageView view = new ImageView(this);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImageBitmap(landscape);
        view.setBackground(round(TINT, 22));
        view.setClipToOutline(true);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(
                Math.min(168, getResources().getConfiguration().screenHeightDp / 5)));
        size.topMargin = dp(18);
        page.addView(view, size);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void add(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(margin);
        parent.addView(view, size);
    }

    private TextView text(LinearLayout parent, String value, int sp, int color, int margin, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(sp);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setLineSpacing(dp(3), 1f);
        add(parent, label, margin);
        return label;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private Button button(String title) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        button.setTextSize(16);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setText(title);
        button.setStateListAnimator(null);
        return button;
    }

    private void style(Button button, boolean primary) {
        button.setTextColor(primary ? Color.WHITE : GREEN);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33124d3a),
                round(primary ? GREEN : TINT, 16), null));
    }

    private Button action(LinearLayout parent, String title, boolean primary, int margin, View.OnClickListener click) {
        Button button = button(title);
        style(button, primary);
        button.setOnClickListener(click);
        add(parent, button, margin);
        return button;
    }
}
