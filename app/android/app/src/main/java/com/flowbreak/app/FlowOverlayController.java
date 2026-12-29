package com.flowbreak.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.os.Handler;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.TextView;
import java.util.Locale;

/**
 * 悬浮层控制器。80% 只显示时间，100% 提供可点选的收尾卡片。
 * 同一轮内每个提醒只出现一次，选择收尾不会延长时间。
 * 访问窗口倒计时仅用于紧急使用和旧版本已获得的窗口。
 * - 无 overlay 权限时打开 BlockActivity
 * - addView 失败时 fallback
 * - 紧急长按 10 秒，用户松开时取消
 * - 紧急长按由 Service 异步确认；结果仅作用于发起请求的 blocker generation
 *
 * 控制器不持有 Service 或 Activity，通过 Callbacks 回调业务。
 */
public final class FlowOverlayController {
    private static final String TAG = "FlowOverlay";

    private final Context context;
    private final WindowManager windowManager;
    private final Handler handler;
    private final Callbacks callbacks;

    private volatile View blockerView;
    private volatile boolean blockerAttached;
    private volatile TextView blockerEmergencyAction;
    private static final long WARNING_DURATION_MS = 6_000L;
    private volatile View warningBar;
    private volatile int warningBarLevel; // 0=无, 1=80%, 2=100%
    private String lastPrompt = "";
    private int lastLevel;
    private static final long CHOICE_DURATION_MS = 20_000L;
    private static final long GRACE_COUNTDOWN_MS = 120_000L;
    private TextView graceCountdownBar;
    private long graceCountdownUntil;
    private volatile long pendingEmergencyUnlockId;
    private long nextEmergencyUnlockId;

    /**
     * 每个异步 overlay 都有独立的 generation。dismiss* 即使在 show Runnable
     * 执行前被调用，也会让已经排队的旧任务失效，避免恢复/停止后又把旧层画回来。
     */
    private final GenerationGate blockerGeneration = new GenerationGate();
    private final GenerationGate warningBarGeneration = new GenerationGate();
    private final GenerationGate graceCountdownGeneration = new GenerationGate();

    public interface Callbacks {
        /** 用户点击"开始休息"。 */
        void onStartRest();
        default void onEarlyRest(String key) {}
        default boolean canOffer(int level, String key) { return true; }
        default void onPromptVisible(int level, String key) {}

        /** 紧急长按 10 秒触发；结果异步返回，避免阻塞主线程等待 monitor worker。 */
        void onEmergencyLongPress(EmergencyUnlockCompletion completion);

        /** 紧急长按失败时发送通知。 */
        void onEmergencyExhausted();

        /** 获取当前会话已用毫秒（用于 blocker 文案）。 */
        long currentSessionMs();

        /** 获取当前限额分钟（用于 warning 文案）。 */
        int currentLimitMinutes();

        /** 是否允许紧急解锁（prefs.allowEmergencyUnlock）。 */
        boolean allowEmergencyUnlock();
    }

    public interface EmergencyUnlockCompletion {
        void onComplete(boolean unlocked);
    }

    public FlowOverlayController(Context context, WindowManager windowManager, Handler handler, Callbacks callbacks) {
        this.context = context.getApplicationContext();
        this.windowManager = windowManager;
        this.handler = handler;
        this.callbacks = callbacks;
    }

    boolean isBlockerAttached() {
        return blockerAttached;
    }

    boolean isStageVisible(BlockStateMachine.State stage) {
        if (stage == BlockStateMachine.State.BLOCKED) return isBlockerAttached();
        if (stage != BlockStateMachine.State.PERCEPTION
                && stage != BlockStateMachine.State.COGNITION) return false;
        int level = stage == BlockStateMachine.State.PERCEPTION ? 1 : 2;
        View view = warningBar;
        return warningBarLevel == level && view != null && view.isAttachedToWindow();
    }

    /** 显示阻断全屏层。 */
    public void showBlocker(String packageName, long sessionMs, boolean allowEmergency) {
        View existingBlocker = blockerView;
        if (existingBlocker != null) {
            TextView emergencyAction = blockerEmergencyAction;
            if (emergencyAction != null) {
                handler.post(() -> {
                    if (blockerView != existingBlocker
                            || blockerEmergencyAction != emergencyAction) return;
                    ((BlockPromptView) existingBlocker).setEmergencyAllowed(allowEmergency);
                });
            }
            return;
        }
        final long generation = blockerGeneration.issue();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !Settings.canDrawOverlays(context)) {
            if (blockerGeneration.isCurrent(generation)) {
                openBlockActivity(packageName);
            }
            return;
        }
        handler.post(() -> {
            BlockPromptView root = new BlockPromptView(context, packageName, sessionMs, allowEmergency);
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    if (isCurrentBlocker(view, generation)) blockerAttached = true;
                }

                @Override public void onViewDetachedFromWindow(View view) {
                    synchronized (blockerGeneration) {
                        if (blockerView != view) return;
                        blockerAttached = false;
                        blockerView = null;
                        blockerEmergencyAction = null;
                    }
                }
            });
            root.rest.setOnClickListener(v -> {
                root.cancelHold();
                if (isCurrentBlocker(root, generation)) callbacks.onStartRest();
            });
            root.onEmergencyHold(() -> submitEmergency(root, generation));

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    type,
                    0, // Cover the app, leaving the system status and navigation bars legible.
                    PixelFormat.OPAQUE
            );
            // dismissBlocker() may have run while the view was being built. Do not
            // commit a stale view after the generation was invalidated.
            boolean fallbackToBlockActivity = false;
            synchronized (blockerGeneration) {
                if (!blockerGeneration.isCurrent(generation)
                        || blockerView != null) return;
                blockerView = root;
                blockerEmergencyAction = root.emergency;
                try {
                    windowManager.addView(root, params);
                } catch (Exception ignored) {
                    blockerAttached = false;
                    blockerView = null;
                    blockerEmergencyAction = null;
                    fallbackToBlockActivity = true;
                }
            }
            if (fallbackToBlockActivity && blockerGeneration.isCurrent(generation)) {
                openBlockActivity(packageName);
            }
        });
    }

    private void submitEmergency(BlockPromptView view, long generation) {
        if (!isCurrentBlocker(view, generation) || pendingEmergencyUnlockId != 0L) return;
        long requestId = ++nextEmergencyUnlockId;
        if (requestId == 0L) requestId = ++nextEmergencyUnlockId;
        pendingEmergencyUnlockId = requestId;
        final long submittedId = requestId;
        callbacks.onEmergencyLongPress(unlocked -> handler.post(() ->
                completeEmergencyUnlock(view, generation, submittedId, unlocked)));
    }

    private void completeEmergencyUnlock(
            BlockPromptView expectedBlocker,
            long expectedBlockerGeneration,
            long requestId,
            boolean unlocked
    ) {
        if (pendingEmergencyUnlockId != requestId
                || !isCurrentBlocker(expectedBlocker, expectedBlockerGeneration)) {
            return;
        }
        pendingEmergencyUnlockId = 0L;
        if (unlocked) dismissBlocker();
        else {
            expectedBlocker.unlockFailed();
            callbacks.onEmergencyExhausted();
        }
    }

    private boolean isCurrentBlocker(View expectedBlocker, long expectedGeneration) {
        return blockerView == expectedBlocker && blockerGeneration.isCurrent(expectedGeneration);
    }

    public void dismissBlocker() {
        blockerGeneration.invalidate();
        pendingEmergencyUnlockId = 0L;
        final View view;
        synchronized (blockerGeneration) {
            if (blockerView == null) return;
            view = blockerView;
            blockerAttached = false;
            blockerView = null;
            blockerEmergencyAction = null;
        }
        handler.post(() -> {
            ((BlockPromptView) view).cancelHold();
            try { windowManager.removeView(view); } catch (Exception ignored) { }
        });
    }

    public void showWarningBar(int level, long sessionMs, int limitMinutes) {
        showWarningBar(level, sessionMs, limitMinutes, "", 180);
    }

    boolean promptAlreadyHandled(int level, String key) {
        // A fast tap can dismiss the card before the delayed feedback runs.
        return warningBar == null && !key.isEmpty() && key.equals(lastPrompt) && lastLevel == level;
    }

    void useNotificationFallback(int level, String key) {
        if (!callbacks.canOffer(level, key)) return;
        // Invalidate a queued attachment and let the usual de-duplication rule
        // suppress only this stage. A failed notification never gets here.
        dismissWarningBar();
        lastPrompt = key;
        lastLevel = level;
    }

    void showWarningBar(int level, long sessionMs, int minutes, String key, int seconds) {
        if (level < 1 || level > 2 || !callbacks.canOffer(level, key)) return;
        if (warningBarLevel == level && (key.isEmpty() || key.equals(lastPrompt))) {
            if (warningBar instanceof ChoicePromptView) ((ChoicePromptView) warningBar).update(sessionMs, minutes);
            return;
        }
        dismissWarningBar();
        if (!key.isEmpty() && key.equals(lastPrompt) && lastLevel >= level) return;
        if (!Settings.canDrawOverlays(context)) return;
        warningBarLevel = level;
        final long generation = warningBarGeneration.issue();
        handler.post(() -> {
            if (!warningBarGeneration.isCurrent(generation) || !callbacks.canOffer(level, key)) return;
            WindowManager.LayoutParams params = pillLayout();
            View root;
            if (level == 1) {
                root = new TimeHintView(context, BreakPlan.first(sessionMs, minutes), barWidth());
                params.width = params.height = WindowManager.LayoutParams.MATCH_PARENT;
                params.y = 0;
            } else {
                ChoicePromptView card = new ChoicePromptView(context, sessionMs, minutes, seconds);
                root = card;
                params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                params.y = dp(18);
                params.width = barWidth();
                params.alpha = 1f;
                params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                card.rest.setOnClickListener(v -> choose(card, generation, key, true));
                card.finish.setOnClickListener(v -> choose(card, generation, key, false));
            }
            synchronized (warningBarGeneration) {
                if (!warningBarGeneration.isCurrent(generation) || warningBar != null) return;
                warningBar = root;
                try {
                    windowManager.addView(root, params);
                } catch (RuntimeException unavailable) {
                    Log.w(TAG, "Could not attach the time prompt", unavailable);
                    warningBar = null;
                    warningBarLevel = 0;
                    return;
                }
                lastPrompt = key;
                lastLevel = level;
                root.post(() -> {
                    if (warningBar == root && root.isAttachedToWindow() && warningBarGeneration.isCurrent(generation)) {
                        callbacks.onPromptVisible(level, key);
                    }
                });
                long duration = level == 1 ? WARNING_DURATION_MS : CHOICE_DURATION_MS;
                if (level == 2 && Build.VERSION.SDK_INT >= 29) {
                    android.view.accessibility.AccessibilityManager accessibility =
                            context.getSystemService(android.view.accessibility.AccessibilityManager.class);
                    if (accessibility != null) duration = accessibility.getRecommendedTimeoutMillis(
                            (int) duration, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
                                    | android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT);
                }
                handler.postDelayed(() -> hideWarning(root, generation), duration);
            }
        });
    }

    private void choose(View root, long generation, String key, boolean start) {
        if (!root.isAttachedToWindow() || !hideWarning(root, generation)) return;
        if (start && callbacks.canOffer(2, key)) callbacks.onEarlyRest(key);
    }

    private boolean hideWarning(View root, long generation) {
        synchronized (warningBarGeneration) {
            if (!warningBarGeneration.isCurrent(generation) || warningBar != root) return false;
            // Retain the level: a tap, timeout or another monitor tick never adds minutes.
            warningBar = null;
        }
        try { windowManager.removeView(root); } catch (RuntimeException ignored) { }
        return true;
    }

    public void dismissWarningBar() {
        warningBarGeneration.invalidate();
        final View view;
        synchronized (warningBarGeneration) {
            if (warningBar == null) {
                warningBarLevel = 0;
                return;
            }
            view = warningBar;
            warningBar = null;
            warningBarLevel = 0;
        }
        handler.post(() -> {
            try { windowManager.removeView(view); } catch (Exception ignored) { }
        });
    }

    /** Show the remaining access window only while the user is in a target app. */
    public void showGraceCountdown(long graceUntil, long now) {
        if (graceUntil <= now || graceUntil - now > GRACE_COUNTDOWN_MS
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    && !Settings.canDrawOverlays(context))) {
            dismissGraceCountdown();
            return;
        }
        final long generation;
        synchronized (graceCountdownGeneration) {
            if (graceCountdownBar != null && graceCountdownUntil == graceUntil) return;
            dismissGraceCountdown();
            generation = graceCountdownGeneration.issue();
        }
        // Anchor the remaining interval once. UI callbacks can run late, and
        // changing the wall clock must not drift the in-flight display.
        long expiresAt = SystemClock.elapsedRealtime() + (graceUntil - now);
        handler.post(() -> showGracePill(generation, graceUntil, expiresAt));
    }

    private TextView createPill(String text, int color) {
        TextView pill = new TextView(context);
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(14);
        pill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pill.setGravity(Gravity.CENTER);
        pill.setMaxWidth(barWidth());
        pill.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(20));
        pill.setBackground(bg);
        pill.setText(text);
        return pill;
    }

    private WindowManager.LayoutParams pillLayout() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
        );
        // Keep both the app toolbar and bottom navigation usable.
        // Non-touchable windows need a low obscuring opacity for Android 12+ pass-through.
        params.alpha = .76f;
        if (Build.VERSION.SDK_INT >= 31) {
            android.hardware.input.InputManager input = context.getSystemService(android.hardware.input.InputManager.class);
            if (input != null) params.alpha = Math.min(params.alpha, input.getMaximumObscuringOpacityForTouch());
        }
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = dp(64);
        return params;
    }

    private void showGracePill(long generation, long graceUntil, long expiresAt) {
        long displayTime = SystemClock.elapsedRealtime();
        String countdown = formatGraceCountdown(expiresAt, displayTime);
        if (countdown == null) return;

        TextView pill = createPill(countdown, Color.rgb(14, 56, 45));
        WindowManager.LayoutParams params = pillLayout();
        synchronized (graceCountdownGeneration) {
            if (!graceCountdownGeneration.isCurrent(generation)) return;
            try {
                windowManager.addView(pill, params);
            } catch (Exception ignored) {
                return;
            }
            graceCountdownBar = pill;
            graceCountdownUntil = graceUntil;
            scheduleGraceSecond(generation, expiresAt, displayTime);
        }
    }

    // Refresh at the next displayed second, independently of monitor sampling.
    private void scheduleGraceSecond(long generation, long until, long now) {
        long delay = (until - now - 1L) % 1_000L + 1L;
        handler.postDelayed(() -> {
            synchronized (graceCountdownGeneration) {
                if (!graceCountdownGeneration.isCurrent(generation) || graceCountdownBar == null) return;
                long next = SystemClock.elapsedRealtime();
                String countdown = formatGraceCountdown(until, next);
                if (countdown == null) {
                    dismissGraceCountdown();
                    return;
                }
                graceCountdownBar.setText(countdown);
                scheduleGraceSecond(generation, until, next);
            }
        }, delay);
    }

    public void dismissGraceCountdown() {
        final View view;
        synchronized (graceCountdownGeneration) {
            graceCountdownGeneration.invalidate();
            view = graceCountdownBar;
            graceCountdownBar = null;
            graceCountdownUntil = 0L;
        }
        if (view != null) {
            handler.post(() -> {
                try { windowManager.removeView(view); } catch (Exception ignored) { }
            });
        }
    }

    /**
     * 格式化 GRACE 倒计时文本。纯函数，便于 JVM 测试。
     * 返回 null 表示不应显示（剩余大于 2 分钟或已到期）。
     * 秒数使用 Math.ceil 语义：例如 65_001ms → 66 秒 → 1:06。
     */
    public static String formatGraceCountdown(long graceUntil, long now) {
        long remaining = graceUntil - now;
        if (remaining <= 0 || remaining > GRACE_COUNTDOWN_MS) return null;
        int secs = (int) Math.ceil(remaining / 1000d);
        int mins = secs / 60;
        int remSecs = secs % 60;
        return mins + ":" + String.format(Locale.ROOT, "%02d", remSecs) + " 后恢复限额";
    }

    public void dismissAll() {
        dismissBlocker();
        dismissWarningBar();
        dismissGraceCountdown();
    }

    /** 移除所有 Handler 回调（onDestroy 时调用）。 */
    public void clearCallbacks() {
        pendingEmergencyUnlockId = 0L;
        blockerGeneration.invalidate();
        warningBarGeneration.invalidate();
        graceCountdownGeneration.invalidate();
    }

    /**
     * Monotonic cancellation gate for a single overlay type. It is deliberately
     * package-private so JVM tests can exercise the pending-show race without
     * requiring a real WindowManager or device overlay permission.
     */
    static final class GenerationGate {
        private long generation;

        synchronized long issue() {
            return ++generation;
        }

        synchronized void invalidate() {
            generation++;
        }

        synchronized boolean isCurrent(long token) {
            return token == generation;
        }
    }

    private void openBlockActivity(String packageName) {
        Intent intent = new Intent(context, BlockActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra("blockedPackage", packageName);
        try {
            context.startActivity(intent);
        } catch (Exception e) {
            // HyperOS 可能拒绝后台 Activity 启动；阻断入口由无障碍横幅兜底。
            Log.w(TAG, "openBlockActivity rejected for " + packageName, e);
        }
    }

    private int barWidth() {
        int available = context.getResources().getDisplayMetrics().widthPixels - dp(32);
        return Math.max(1, Math.min(available, dp(400)));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
