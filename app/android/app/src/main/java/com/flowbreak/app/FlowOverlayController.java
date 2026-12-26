package com.flowbreak.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.os.Handler;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/**
 * 悬浮层控制器，封装 blocker 全屏层、warning 顶部浮条、grace 底部倒计时条。
 *
 * 从 FlowForegroundService 抽取，保持原有：
 * - TYPE_APPLICATION_OVERLAY 和旧版本 TYPE_PHONE
 * - LayoutParams flags
 * - warning 顶部 y=40dp，grace 底部 y=40dp
 * - warning 相同 level 不重建，level 变化时先 dismiss
 * - grace 已存在时只更新文字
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
    private volatile View graceCountdownBar;
    private volatile TextView graceCountdownText;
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

    /**
     * 渐进式提醒浮条。
     * level 1 (PERCEPTION 80%) 提醒，level 2 (COGNITION 100%) 即将暂停。
     */
    public void showWarningBar(int level, long sessionMs, int limitMinutes) {
        if (warningBarLevel == level) return;
        dismissWarningBar();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !Settings.canDrawOverlays(context)) {
            return;
        }
        warningBarLevel = level;
        final long generation = warningBarGeneration.issue();
        handler.post(() -> {
            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.setGravity(Gravity.CENTER_VERTICAL);
            root.setPadding(dp(14), dp(12), dp(14), dp(12));

            GradientDrawable bg = new GradientDrawable();
            // Non-touchable overlays can be translucent on newer Android versions.
            // Keep contrast even when the underlying app has a bright toolbar.
            int color = level == 1 ? Color.rgb(12, 68, 51) : Color.rgb(112, 48, 12);
            bg.setColor(color);
            bg.setCornerRadius(dp(12));
            root.setBackground(bg);

            TextView msg = new TextView(context);
            msg.setTextColor(Color.WHITE);
            msg.setTextSize(14);
            msg.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            msg.setGravity(Gravity.CENTER);
            if (level == 1) {
                msg.setText("已用 80% · 可以准备收尾了");
            } else {
                msg.setText("已用满 " + limitMinutes + " 分钟 · 记得保存进度");
            }
            root.addView(msg, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ));

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    barWidth(),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            params.y = dp(40);
            synchronized (warningBarGeneration) {
                if (!warningBarGeneration.isCurrent(generation)
                        || warningBar != null) return;
                warningBar = root;
                try {
                    windowManager.addView(root, params);
                    handler.postDelayed(() -> {
                        synchronized (warningBarGeneration) {
                            if (!warningBarGeneration.isCurrent(generation) || warningBar != root) return;
                            // Keep the level until the user leaves or the stage changes.
                            warningBar = null;
                        }
                        try { windowManager.removeView(root); } catch (Exception ignored) { }
                    }, WARNING_DURATION_MS);
                } catch (Exception ignored) {
                    warningBar = null;
                    warningBarLevel = 0;
                }
            }
        });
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

    /** GRACE 窗口最后 2 分钟倒计时浮条。 */
    public void showGraceCountdown(long graceUntil, long now) {
        String countdown = formatGraceCountdown(graceUntil, now);
        if (countdown == null) {
            dismissGraceCountdown();
            return;
        }
        if (graceCountdownBar != null) {
            if (graceCountdownText != null) graceCountdownText.setText(countdown);
            return;
        }
        // Invalidate a pending show before checking permission. If permission was
        // revoked while the task was queued, the old task must not resurrect it.
        final long generation = graceCountdownGeneration.issue();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !Settings.canDrawOverlays(context)) {
            return;
        }
        handler.post(() -> {
            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.setGravity(Gravity.CENTER_VERTICAL);
            root.setPadding(dp(14), dp(10), dp(14), dp(10));

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.rgb(14, 56, 45));
            bg.setCornerRadius(dp(10));
            root.setBackground(bg);

            TextView msg = new TextView(context);
            msg.setTextColor(Color.WHITE);
            msg.setGravity(Gravity.CENTER);
            msg.setTextSize(14);
            msg.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            msg.setText(countdown);
            root.addView(msg, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    barWidth(),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            params.y = dp(40);
            synchronized (graceCountdownGeneration) {
                if (!graceCountdownGeneration.isCurrent(generation)
                        || graceCountdownBar != null) return;
                graceCountdownBar = root;
                graceCountdownText = msg;
                try {
                    windowManager.addView(root, params);
                } catch (Exception ignored) {
                    graceCountdownBar = null;
                    graceCountdownText = null;
                }
            }
        });
    }

    public void dismissGraceCountdown() {
        graceCountdownGeneration.invalidate();
        final View view;
        synchronized (graceCountdownGeneration) {
            if (graceCountdownBar == null) return;
            view = graceCountdownBar;
            graceCountdownBar = null;
            graceCountdownText = null;
        }
        handler.post(() -> {
            try { windowManager.removeView(view); } catch (Exception ignored) { }
        });
    }

    /**
     * 格式化 GRACE 倒计时文本。纯函数，便于 JVM 测试。
     * 返回 null 表示不应显示（剩余大于 2 分钟或已到期）。
     * 秒数使用 Math.ceil 语义：例如 65_001ms → 66 秒 → 1:06。
     */
    public static String formatGraceCountdown(long graceUntil, long now) {
        long remaining = graceUntil - now;
        if (remaining <= 0 || remaining > 2 * 60_000L) return null;
        int secs = (int) Math.ceil(remaining / 1000d);
        int mins = secs / 60;
        int remSecs = secs % 60;
        return "访问窗口还剩 " + mins + ":"
                + String.format(Locale.ROOT, "%02d", remSecs)
                + " · 准备保存进度";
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
