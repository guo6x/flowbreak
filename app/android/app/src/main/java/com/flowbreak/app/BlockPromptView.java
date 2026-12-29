package com.flowbreak.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Common content for the blocking overlay and the fallback activity. */
final class BlockPromptView extends ScrollView {
    private static final String HOLD_HINT = "紧急使用 5 分钟 · 长按 10 秒，每日一次";
    private static final long HOLD_MS = 10_000L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long holdUntil;
    private boolean submitting;
    private boolean assisted;
    private boolean emergencyAllowed;
    private EmergencyUnlockManager.Status availability;
    private long checkedAt;
    private boolean readyToConfirm;
    private boolean keyHeld;
    private Runnable onHeld;
    final Button rest;
    final TextView emergency;

    BlockPromptView(Context context, String packageName, long sessionMs, boolean allowEmergency) {
        super(context);
        setFillViewport(true);
        setBackgroundColor(Color.rgb(244, 248, 244));
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(24), dp(36), dp(24), dp(32));
        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        android.content.SharedPreferences prefs = context.getSharedPreferences(FlowServiceStateStore.PREFS,
                Context.MODE_PRIVATE);
        int seconds = prefs.getInt("restDuration", 180);
        String length = BreakPlan.rest(seconds);
        boolean standard = BreakPlan.standard(prefs) && (seconds == 120 || seconds == 180 || seconds == 300);
        int width = Math.min(dp(384), getResources().getDisplayMetrics().widthPixels - dp(48));
        TextView brand = label("FlowBreak", 19, NativePage.GREEN);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        android.graphics.drawable.Drawable mark = context.getDrawable(R.mipmap.ic_launcher_round);
        if (mark != null) {
            mark.setBounds(0, 0, dp(34), dp(34));
            brand.setCompoundDrawablesRelative(mark, null, null, null);
            brand.setCompoundDrawablePadding(dp(8));
        }
        brand.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        brand.setPadding(0, 0, 0, dp(16));
        content.addView(brand, width, LayoutParams.WRAP_CONTENT);
        RestScene scene = new RestScene(context, RestScene.landscape(context));
        content.addView(scene, width, Math.min(dp(173), width / 2));

        TextView title = label("先在这里停一下", 26, NativePage.INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.START);
        title.setPadding(0, dp(22), 0, dp(9));
        content.addView(title, width, LayoutParams.WRAP_CONTENT);
        String usage = sessionMs >= 60_000L ? " · 这轮用了 " + sessionMs / 60_000L + " 分钟" : "";
        TextView app = label(appLabel(packageName) + " 已暂停" + usage, 15, NativePage.GREEN);
        app.setGravity(Gravity.START);
        app.setMaxLines(2);
        app.setEllipsize(TextUtils.TruncateAt.END);
        content.addView(app, width, LayoutParams.WRAP_CONTENT);
        TextView detail = label(standard
                ? "可以直接锁屏，或离开所选应用 " + length + "。记录完整时会自动重新计时。"
                : "跟着提示放松一会儿，也可以开始后锁屏。到时回来确认，下一轮重新计时。",
                15, NativePage.MUTED);
        detail.setGravity(Gravity.START);
        detail.setPadding(0, dp(8), 0, dp(22));
        detail.setLineSpacing(dp(4), 1f);
        content.addView(detail, width, LayoutParams.WRAP_CONTENT);

        rest = new Button(context);
        rest.setText("开始 " + length + "休息");
        rest.setTextColor(Color.WHITE);
        rest.setTextSize(17);
        rest.setMinHeight(dp(56));
        rest.setPadding(dp(12), dp(14), dp(12), dp(14));
        rest.setStateListAnimator(null);
        rest.setBackgroundTintList(null);
        GradientDrawable primary = new GradientDrawable();
        primary.setColor(Color.rgb(30, 110, 82));
        primary.setCornerRadius(dp(18));
        rest.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff), primary, null));
        content.addView(rest, width, LayoutParams.WRAP_CONTENT);

        emergency = label(HOLD_HINT, 14, Color.rgb(124, 72, 44));
        emergency.setMinHeight(dp(64));
        emergency.setPadding(dp(8), dp(18), dp(8), dp(14));
        emergency.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        emergency.setFocusable(true);
        emergency.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        emergency.setOnClickListener(v -> assistedAction());
        emergency.setOnKeyListener(this::handleKey);
        emergency.setOnFocusChangeListener((view, focus) -> { if (!focus) cancelHold(); });
        emergency.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                if (!view.isEnabled()) return;
                info.setClassName(Button.class.getName());
                String action = readyToConfirm ? "确认紧急使用" : assisted ? "取消等待"
                        : "开始等待 10 秒，结束后再次确认紧急使用";
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_CLICK, action));
            }

            @Override public boolean performAccessibilityAction(View host, int action, android.os.Bundle args) {
                if (action == AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS) cancelHold();
                return super.performAccessibilityAction(host, action, args);
            }
        });
        emergency.setOnTouchListener(this::handleHold);
        content.addView(emergency, width, LayoutParams.WRAP_CONTENT);
        setEmergencyAllowed(allowEmergency);
    }

    void onEmergencyHold(Runnable callback) { onHeld = callback; }

    void setEmergencyAllowed(boolean allowed) {
        long now = SystemClock.elapsedRealtime();
        if (availability != null && emergencyAllowed == allowed && now >= checkedAt
                && now - checkedAt < 30_000L) return;
        emergencyAllowed = allowed;
        checkedAt = now;
        EmergencyUnlockManager.Status next = allowed ? EmergencyUnlockManager.status(getContext())
                : EmergencyUnlockManager.Status.OFF;
        if (availability == next) return;
        availability = next;
        boolean available = next == EmergencyUnlockManager.Status.AVAILABLE;
        if (!available) cancelHold();
        emergency.setVisibility(next == EmergencyUnlockManager.Status.OFF ? GONE : VISIBLE);
        emergency.setEnabled(available);
        emergency.setFocusable(available);
        emergency.setClickable(available);
        if (next == EmergencyUnlockManager.Status.USED) emergency.setText("紧急使用今日已用完，明天可再用");
        else if (next == EmergencyUnlockManager.Status.CLOCK_UNCERTAIN) {
            emergency.setText("暂时无法核对日期，请检查系统时间");
        } else if (available) emergency.setText(HOLD_HINT);
    }

    // Screen readers and switch access send an accessibility click instead of
    // holding a pointer. Waiting never grants access without a separate confirmation.
    private void assistedAction() {
        if (submitting || !emergency.isEnabled() || emergency.getVisibility() != VISIBLE) return;
        if (readyToConfirm) {
            main.removeCallbacks(expireConfirmation);
            readyToConfirm = assisted = false;
            submit();
        } else if (holdUntil != 0L) {
            cancelHold();
        } else {
            assisted = true;
            startHold();
        }
    }

    private final Runnable expireConfirmation = this::cancelHold;

    private void startHold() {
        if (holdUntil != 0L || readyToConfirm) return;
        holdUntil = SystemClock.uptimeMillis() + HOLD_MS;
        refreshHold.run();
    }

    private boolean handleKey(View view, int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_DPAD_CENTER
                && code != KeyEvent.KEYCODE_SPACE && code != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
        if (submitting || !view.isEnabled() || view.getVisibility() != VISIBLE) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            if (assisted) {
                view.performClick();
            } else if (holdUntil == 0L) {
                keyHeld = true;
                startHold();
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP && keyHeld) cancelHold();
        return true;
    }

    // Pointer-up, scrolling and multi-touch must cancel rather than click.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private boolean handleHold(View view, MotionEvent event) {
        if (submitting || !emergency.isEnabled() || emergency.getVisibility() != VISIBLE) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (assisted || keyHeld) cancelHold();
                startHold();
                break;
            case MotionEvent.ACTION_MOVE:
                if (event.getX() < 0 || event.getX() > view.getWidth()
                        || event.getY() < 0 || event.getY() > view.getHeight()) cancelHold();
                break;
            default:
                cancelHold();
        }
        return true;
    }

    private final Runnable refreshHold = new Runnable() {
        @Override public void run() {
            if (holdUntil == 0L) return;
            long remaining = holdUntil - SystemClock.uptimeMillis();
            if (remaining > 0L) {
                long seconds = (remaining + 999L) / 1000L;
                emergency.setText(assisted ? "还需等待 " + seconds + " 秒 · 再次激活可取消"
                        : "继续按住 " + seconds + " 秒 · 松开取消");
                main.postDelayed(this, Math.min(remaining, 1_000L));
                return;
            }
            holdUntil = 0L;
            if (assisted) {
                readyToConfirm = true;
                emergency.setText("确认紧急使用 5 分钟 · 30 秒后取消");
                main.postDelayed(expireConfirmation, 30_000L);
            } else {
                keyHeld = false;
                submit();
            }
        }
    };

    private void submit() {
        if (onHeld == null || submitting || !emergency.isEnabled() || emergency.getVisibility() != VISIBLE) return;
        submitting = true;
        emergency.setText("正在确认紧急使用…");
        onHeld.run();
    }

    void unlockFailed() {
        submitting = false;
        availability = null;
        setEmergencyAllowed(emergencyAllowed);
        if (emergency.isEnabled()) emergency.setText("暂时无法紧急使用，请先休息");
    }

    void cancelHold() {
        if (holdUntil == 0L && !readyToConfirm && !assisted && !keyHeld) return;
        holdUntil = 0L;
        assisted = readyToConfirm = keyHeld = false;
        main.removeCallbacks(expireConfirmation);
        main.removeCallbacks(refreshHold);
        emergency.setText(HOLD_HINT);
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (!hasWindowFocus) cancelHold();
    }

    @Override protected void onDetachedFromWindow() {
        cancelHold();
        super.onDetachedFromWindow();
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private String appLabel(String packageName) {
        String label = NativeFlowAppCatalog.displayLabel(getContext().getPackageManager(), packageName);
        return label.isEmpty() ? "目标应用" : label;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
