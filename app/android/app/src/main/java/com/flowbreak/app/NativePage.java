package com.flowbreak.app;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.content.SharedPreferences;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.net.Uri;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.Collections;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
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

abstract class NativePage extends ComponentActivity {
    static final int INK = 0xff1e3328;
    static final int MUTED = 0xff465b51;
    static final int GREEN = 0xff1a704f;
    static final int TINT = 0xffdfefe6;
    static final int PAPER = 0xfff4f7f3;
    ScrollView scroll;
    LinearLayout page;
    boolean draftChanged;
    boolean savingDraft;
    private AlertDialog discard;

    SharedPreferences prefs() {
        return getSharedPreferences(FlowServiceStateStore.PREFS, MODE_PRIVATE);
    }

    Intent usageDetails() {
        return Build.VERSION.SDK_INT >= 29
                ? new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + getPackageName())) : null;
    }

    boolean navigate(NativeFlowPermissionManager access, Intent... intents) {
        ArrayList<Intent> candidates = new ArrayList<>();
        Collections.addAll(candidates, intents);
        candidates.add(access.appDetailFallbackIntent());
        candidates.add(access.generalSettingsFallbackIntent());
        return new NativeFlowSettingsNavigator(this::startActivity).tryOpen(candidates) == null;
    }

    void createPage() {
        FrameLayout root = new FrameLayout(this);
        // LocalBreakTheme already provides the full-window paper background.
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                            | WindowInsetsCompat.Type.ime());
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
        root.post(() -> FirstFrame.reportAfterDraw(this, root));
    }

    boolean alive() { return !isFinishing() && !isDestroyed(); }

    // Only the setup and app picker have uncommitted edits.
    void protectDraft(Bundle saved) {
        draftChanged = saved != null && saved.getBoolean("draftChanged");
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leaveDraft(); }
        });
    }

    void leaveDraft() {
        if (savingDraft || !alive()) return;
        if (!draftChanged) {
            finish();
            return;
        }
        if (discard != null && discard.isShowing()) return;
        discard = new AlertDialog.Builder(this)
                .setTitle("放弃这次修改？")
                .setMessage("返回后会保留之前的设置。")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("放弃修改", (dialog, which) -> finish())
                .show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("draftChanged", draftChanged);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (discard != null) discard.dismiss();
        super.onDestroy();
    }

    LinearLayout card(int margin) {
        LinearLayout panel = column();
        panel.setPadding(dp(16), dp(15), dp(16), dp(16));
        panel.setBackground(round(Color.WHITE, 22));
        add(page, panel, margin);
        return panel;
    }

    void brand() {
        TextView brand = text(page, "FlowBreak", 20, GREEN, 0, true);
        brand.setCompoundDrawablePadding(dp(10));
        android.graphics.drawable.Drawable logo = ContextCompat.getDrawable(this, R.mipmap.ic_launcher_round);
        if (logo != null) {
            logo.setBounds(0, 0, dp(36), dp(36));
            brand.setCompoundDrawablesRelative(logo, null, null, null);
        }
    }

    void pair(LinearLayout parent, Button first, Button second, int top) {
        // Keep actions whole when large text would strand one character on a second line.
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(520));
        int inset = parent == page ? 0 : parent.getPaddingLeft() + parent.getPaddingRight();
        int slot = (width - page.getPaddingLeft() - page.getPaddingRight() - inset - dp(8)) / 2;
        if (buttonWidth(first) > slot || buttonWidth(second) > slot) {
            add(parent, first, top);
            add(parent, second, 8);
            return;
        }
        LinearLayout row = new LinearLayout(this);
        add(parent, row, top);
        row.addView(first, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
        size.setMarginStart(dp(8));
        row.addView(second, size);
    }

    private static int buttonWidth(Button button) {
        return (int) Math.ceil(button.getPaint().measureText(button.getText().toString()))
                + button.getPaddingLeft() + button.getPaddingRight();
    }

    Button option(String title, boolean primary, View.OnClickListener click) {
        Button button = button(title);
        style(button, primary);
        button.setOnClickListener(click);
        return button;
    }

    LinearLayout landscapeCard() {
        FrameLayout panel = new FrameLayout(this);
        Bitmap image = RestScene.landscape(this);
        panel.setBackground(round(image == null ? 0xff124639 : Color.TRANSPARENT, 23));
        panel.setClipToOutline(true);
        if (image != null) {
            ImageView background = new ImageView(this);
            background.setScaleType(ImageView.ScaleType.CENTER_CROP);
            background.setImageBitmap(image);
            background.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            panel.addView(background, new FrameLayout.LayoutParams(-1, -1));
        }
        LinearLayout content = column();
        content.setPadding(dp(18), dp(16), dp(18), dp(16));
        content.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xf209382d, 0xc513443c, 0x38134337}));
        panel.addView(content, new FrameLayout.LayoutParams(-1, -2));
        add(page, panel, 16);
        return content;
    }

    RestScene artwork() {
        RestScene view = new RestScene(this, RestScene.landscape(this));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(
                Math.max(100, Math.min(178, getResources().getConfiguration().screenHeightDp / 5))));
        size.topMargin = dp(16);
        page.addView(view, size);
        return view;
    }

    /** Only a foreground confirmation tap may send the user to the launcher. */
    void returnToDesktop() {
        if (!alive()) return;
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException unavailable) {
            startActivity(MainActivity.home(this));
        }
        finish();
    }

    int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    void add(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(margin);
        parent.addView(view, size);
    }

    TextView text(LinearLayout parent, String value, int sp, int color, int margin, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(sp);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setLineSpacing(dp(3), 1f);
        add(parent, label, margin);
        return label;
    }

    GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    Button button(String title) {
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

    void style(Button button, boolean primary) {
        button.setTextColor(primary ? Color.WHITE : GREEN);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33124d3a),
                round(primary ? GREEN : TINT, 16), null));
    }

    Button action(LinearLayout parent, String title, boolean primary, int margin, View.OnClickListener click) {
        Button button = option(title, primary, click);
        add(parent, button, margin);
        return button;
    }
}
