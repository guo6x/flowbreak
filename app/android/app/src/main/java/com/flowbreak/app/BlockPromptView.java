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
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Common content for the blocking overlay and the fallback activity. */
final class BlockPromptView extends ScrollView {
    private static final String HOLD_HINT = "长按 10 秒紧急使用 · 每日一次";
    private static final long HOLD_MS = 10_000L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long holdUntil;
    private boolean submitting;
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
        content.setPadding(dp(24), dp(48), dp(24), dp(44));
        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        ImageView mark = new ImageView(context);
        mark.setImageResource(R.mipmap.ic_launcher_round);
        mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        content.addView(mark, dp(76), dp(76));
        TextView title = label("先休息，再继续", 27, Color.rgb(24, 51, 41));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(28), 0, dp(12));
        content.addView(title);

        TextView app = label(appLabel(packageName) + " 已暂停", 16, Color.rgb(31, 99, 73));
        app.setMaxLines(2);
        app.setEllipsize(TextUtils.TruncateAt.END);
        content.addView(app);
        String usage = sessionMs >= 60_000L ? "已连续使用 " + sessionMs / 60_000L + " 分钟\n" : "";
        TextView detail = label(usage + "完成休息后，可以继续使用 10 分钟", 15, Color.rgb(77, 98, 89));
        detail.setPadding(0, dp(8), 0, dp(32));
        detail.setLineSpacing(dp(5), 1f);
        content.addView(detail);

        int width = getResources().getDisplayMetrics().widthPixels >= dp(432)
                ? dp(384) : LayoutParams.MATCH_PARENT;
        rest = new Button(context);
        rest.setText("开始休息");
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
        emergency.setOnTouchListener(this::handleHold);
        content.addView(emergency, width, LayoutParams.WRAP_CONTENT);
        setEmergencyAllowed(allowEmergency);
    }

    void onEmergencyHold(Runnable callback) { onHeld = callback; }

    void setEmergencyAllowed(boolean allowed) {
        if (!allowed) cancelHold();
        emergency.setVisibility(allowed ? VISIBLE : GONE);
    }

    // Count against uptime, like Handler itself. Releasing cancels the one
    // pending callback, even when a scroll or a second pointer interrupts it.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private boolean handleHold(View view, MotionEvent event) {
        if (submitting || emergency.getVisibility() != VISIBLE) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (holdUntil == 0L) {
                    holdUntil = SystemClock.uptimeMillis() + HOLD_MS;
                    refreshHold.run();
                }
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
                emergency.setText("继续按住 " + (remaining + 999L) / 1000L + " 秒 · 松开取消");
                main.postDelayed(this, Math.min(remaining, 1_000L));
                return;
            }
            holdUntil = 0L;
            if (onHeld == null) return;
            submitting = true;
            emergency.setText("正在确认紧急使用…");
            onHeld.run();
        }
    };

    void unlockFailed() {
        submitting = false;
        emergency.setText("暂时无法紧急使用，请先休息");
    }

    void cancelHold() {
        if (holdUntil == 0L) return;
        holdUntil = 0L;
        main.removeCallbacks(refreshHold);
        emergency.setText(HOLD_HINT);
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
        try {
            android.content.pm.PackageManager pm = getContext().getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString();
        } catch (Exception ignored) {
            return "目标应用";
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
