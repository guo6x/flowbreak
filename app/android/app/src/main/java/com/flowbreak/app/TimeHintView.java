package com.flowbreak.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** A short, noninteractive time cue. No dim layer or full-screen color fill. */
final class TimeHintView extends FrameLayout {
    final TextView label;
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private long start;
    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow()) return;
            long age = android.os.SystemClock.uptimeMillis() - start;
            if (age >= 6_000L) return;
            edge.setAlpha((int) (132 - 78 * Math.cos(age * Math.PI / 1_500)));
            invalidate();
            // Limit the frame rate of this peripheral cue, including on high-refresh screens.
            postDelayed(this, 50L);
        }
    };

    static boolean motion(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return ValueAnimator.areAnimatorsEnabled();
        return Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0;
    }

    TimeHintView(Context context, String text, int width) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        edge.setStyle(Paint.Style.STROKE);
        edge.setColor(0xff6ce0a4);
        edge.setAlpha(150);
        edge.setStrokeWidth(4 * density);
        label = new TextView(context);
        label.setTextColor(0xffffffff);
        label.setTextSize(15);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setMaxWidth(width);
        label.setGravity(Gravity.CENTER);
        label.setPadding(dp(17), dp(10), dp(17), dp(10));
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(22));
        pill.setColor(0xff0a382b);
        pill.setStroke(dp(1), 0xff84cfa8);
        label.setBackground(pill);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        label.setText(text);
        LayoutParams layout = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        layout.topMargin = dp(58);
        addView(label, layout);
    }

    private int dp(int size) { return Math.round(size * density); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawRoundRect(0f, 0f, getWidth(), getHeight(), 18 * density, 18 * density, edge);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!motion(getContext())) return;
        start = android.os.SystemClock.uptimeMillis();
        post(pulse);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(pulse);
        super.onDetachedFromWindow();
    }
}
