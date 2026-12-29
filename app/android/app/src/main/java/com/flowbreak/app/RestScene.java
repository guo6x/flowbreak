package com.flowbreak.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;

/** The bundled local landscape doubles as the background for the two moving guides. */
@android.annotation.SuppressLint("AppCompatCustomView")
final class RestScene extends ImageView {
    // The immutable bundled image is shared by the home page, history and the blocker.
    // Keep no Activity reference, and allow it to be reclaimed when those views disappear.
    private static WeakReference<Bitmap> cached = new WeakReference<>(null);
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shoulders = new Path();
    private final Runnable next = this::invalidate;
    private String mode = "eye";
    private long phaseStart;
    private boolean animate;
    private boolean running;

    static Bitmap landscape(Context context) {
        Bitmap existing = cached.get();
        if (existing != null && !existing.isRecycled()) return existing;
        try (InputStream stream = context.getAssets().open("public/scenes/0-small.webp")) {
            Bitmap decoded = BitmapFactory.decodeStream(stream);
            if (decoded != null) cached = new WeakReference<>(decoded);
            return decoded;
        } catch (IOException ignored) { return null; }
    }

    RestScene(Context context, Bitmap landscape) {
        super(context);
        setScaleType(ImageView.ScaleType.CENTER_CROP);
        setImageBitmap(landscape);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(landscape == null ? 0xff175448 : android.graphics.Color.TRANSPARENT);
        shape.setCornerRadius(getResources().getDisplayMetrics().density * 23f);
        setBackground(shape);
        setClipToOutline(true);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setTypeface(Typeface.DEFAULT_BOLD);
        ink.setTextAlign(Paint.Align.CENTER);
    }

    void exercise(String choice, boolean visible) {
        boolean motion = visible && TimeHintView.motion(getContext());
        if (mode.equals(choice) && visible == running && animate == motion) return;
        if (!mode.equals(choice) || visible && !running) phaseStart = SystemClock.elapsedRealtime();
        mode = choice;
        animate = motion;
        running = visible;
        removeCallbacks(next);
        invalidate();
    }

    static float breath(long age) {
        long tick = Math.max(0L, age) % 10_000L;
        double half = tick < 4_000L ? tick / 4_000d : (10_000L - tick) / 6_000d;
        return (float) ((1 - Math.cos(half * Math.PI)) / 2);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (!running || "eye".equals(mode)) return;
        float x = getWidth() / 2f;
        float y = getHeight() / 2f;
        float r = Math.min(x, y) * .92f;
        long age = SystemClock.elapsedRealtime() - phaseStart;
        float wave = animate ? breath(age) : .5f;
        c.drawColor(0x6405241e);
        if ("breathe".equals(mode)) {
            ink.setStyle(Paint.Style.FILL);
            float scale = (.57f + .4f * wave) * r;
            ink.setColor(0x2abcefcf);
            c.drawCircle(x, y, scale, ink);
            ink.setColor(0x469ce9cc);
            c.drawCircle(x, y, scale * .83f, ink);
            ink.setColor(0xffe6f7e8);
            c.drawCircle(x, y, scale * .65f, ink);
            ink.setColor(0xff174739);
            ink.setTextSize(Math.min(r * .28f, 20 * getResources().getDisplayMetrics().density));
            String phase = !animate ? "呼吸" : age % 10_000L < 4_000L ? "吸气" : "呼气";
            c.drawText(phase, x, y - (ink.ascent() + ink.descent()) / 2, ink);
        } else if ("stretch".equals(mode)) {
            // A slow shoulder lift and release. No forced neck rotation.
            ink.setStyle(Paint.Style.STROKE);
            ink.setColor(0xfff2f9e9);
            ink.setStrokeWidth(Math.max(2, r * .052f));
            c.drawCircle(x, y - r * .35f, r * .29f, ink);
            float h = y + (.38f - wave * .32f) * r;
            shoulders.reset();
            for (int sign = -1; sign <= 1; sign += 2) {
                float dx = sign * r;
                shoulders.moveTo(x + dx * .15f, y + .05f * r);
                shoulders.cubicTo(x + dx * .18f, y + .39f * r,
                        x + dx * .7f, h - r * .14f, x + dx * .7f, y + r * .71f);
                float ax = x + dx * .91f;
                float tip = h - r * .18f;
                shoulders.moveTo(ax, tip + r * .38f);
                shoulders.lineTo(ax, tip);
                shoulders.moveTo(ax - r * .105f, tip + r * .12f);
                shoulders.lineTo(ax, tip);
                shoulders.lineTo(ax + r * .105f, tip + r * .12f);
            }
            c.drawPath(shoulders, ink);
        }
        removeCallbacks(next);
        if (animate && isShown() && getWindowVisibility() == VISIBLE) postOnAnimationDelayed(next, 40L);
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible) removeCallbacks(next);
        else if (animate && running && !"eye".equals(mode)) invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(next);
        super.onDetachedFromWindow();
    }
}
