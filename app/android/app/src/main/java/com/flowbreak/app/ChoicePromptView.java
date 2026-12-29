package com.flowbreak.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A compact question with a finite remaining buffer. The timer stays with the service. */
final class ChoicePromptView extends ScrollView {
    final Button rest;
    final Button finish;
    private final TextView detail;
    private String remaining;

    ChoicePromptView(Context context, long used, int minutes, int seconds) {
        super(context);
        setBackground(shape(NativePage.PAPER, 26));
        setClipToOutline(true);
        setElevation(dp(5));
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        boolean shortScreen = getResources().getConfiguration().screenHeightDp < 440;
        body.setPadding(dp(18), dp(shortScreen ? 10 : 16), dp(18), dp(14));
        addView(body, -1, -2);
        if (!shortScreen) {
            TextView brand = label(body, "FlowBreak", 14, 0xff1c5a44, true, 0);
            android.graphics.drawable.Drawable icon = context.getDrawable(R.mipmap.ic_launcher_round);
            if (icon != null) {
                icon.setBounds(0, 0, dp(28), dp(28));
                brand.setCompoundDrawablePadding(dp(7));
                brand.setCompoundDrawablesRelative(icon, null, null, null);
            }
        }
        TextView question = label(body, minutes + " 分钟到了，歇一下吗？", 21, NativePage.INK, true, shortScreen ? 0 : 8);
        question.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        detail = label(body, "", 15, NativePage.MUTED, false, 5);
        rest = action(body, "现在休息 " + BreakPlan.rest(seconds), true);
        finish = action(body, "", false);
        update(used, minutes);
    }

    void update(long used, int minutes) {
        String time = BreakPlan.remaining(used, minutes);
        if (time.equals(remaining)) return;
        remaining = time;
        detail.setText("再用 " + time + "，将暂停访问。");
        finish.setText("用最后 " + time + "收尾");
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // On a small, rotated or large-font screen the content can scroll,
        // but the user can always interact with the app outside the card.
        int cap = Math.round(getResources().getDisplayMetrics().heightPixels * .72f);
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(heightSpec), cap),
                MeasureSpec.AT_MOST));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (TimeHintView.motion(getContext())) {
            setTranslationY(dp(12));
            animate().translationY(0).setDuration(240).start();
        }
    }

    private TextView label(LinearLayout body, String text, int sp, int color, boolean bold, int top) {
        TextView title = new TextView(getContext());
        title.setText(text);
        title.setTextSize(sp);
        title.setTextColor(color);
        if (bold) title.setTypeface(Typeface.DEFAULT_BOLD);
        add(body, title, top);
        return title;
    }

    private Button action(LinearLayout body, String text, boolean primary) {
        Button action = new Button(getContext());
        action.setText(text);
        action.setTextSize(16);
        action.setAllCaps(false);
        action.setTypeface(Typeface.DEFAULT_BOLD);
        action.setTextColor(primary ? 0xffffffff : 0xff16583f);
        action.setGravity(Gravity.CENTER);
        action.setStateListAnimator(null);
        action.setBackgroundTintList(null);
        action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33124d3a),
                shape(primary ? NativePage.GREEN : NativePage.TINT, 16), null));
        action.setPadding(dp(8), dp(9), dp(8), dp(9));
        action.setMinHeight(dp(50));
        action.setFilterTouchesWhenObscured(true);
        add(body, action, primary ? 14 : 8);
        return action;
    }

    private void add(LinearLayout body, View view, int top) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.topMargin = dp(top);
        body.addView(view, size);
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
