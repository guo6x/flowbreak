package com.flowbreak.app;

import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The same exercises are available without usage access or overlay permission. */
final class RestGuide {
    private final NativePage page;
    private final RestScene scene;
    private final LinearLayout panel;
    private final TextView instruction;
    private final Button[] buttons = new Button[3];
    private final String[] modes = {"eye", "breathe", "stretch"};
    private String selected = "eye";
    private boolean visible;

    RestGuide(NativePage page, RestScene scene, boolean guided,
            java.util.function.Consumer<String> onChange) {
        this.page = page;
        this.scene = scene;
        panel = page.column();
        page.add(page.page, panel, 8);
        instruction = page.text(panel, "", 15, NativePage.MUTED, 0, false);
        LinearLayout row = new LinearLayout(page);
        page.add(panel, row, 15);
        String[] labels = {"看远处", "深呼吸", "松肩颈"};
        for (int i = 0; i < modes.length; i++) {
            String mode = modes[i];
            Button button = page.option(labels[i], i == 0, v -> {
                show(mode);
                onChange.accept(mode);
            });
            button.setPadding(page.dp(2), page.dp(8), page.dp(2), page.dp(8));
            button.setTextSize(15);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) size.setMarginStart(page.dp(6));
            row.addView(button, size);
            buttons[i] = button;
        }
        CheckBox cue = new CheckBox(page);
        cue.setText(guided ? "到时轻振一次" : "在此页到时轻振一次");
        cue.setMinHeight(page.dp(48));
        cue.setTextSize(14);
        cue.setTextColor(NativePage.MUTED);
        cue.setChecked(page.prefs().getBoolean(BreakPlan.CUE, false));
        cue.setOnCheckedChangeListener((v, enabled) ->
                page.prefs().edit().putBoolean(BreakPlan.CUE, enabled).apply());
        page.add(panel, cue, 4);
        hide();
    }

    void hide() {
        visible = false;
        panel.setVisibility(View.GONE);
        scene.exercise("eye", false);
    }

    void show(String exercise) {
        if (visible && selected.equals(exercise)) return;
        selected = exercise;
        visible = true;
        panel.setVisibility(View.VISIBLE);
        for (int i = 0; i < buttons.length; i++) {
            boolean active = modes[i].equals(exercise);
            buttons[i].setSelected(active);
            page.style(buttons[i], active);
        }
        String tip;
        if ("stretch".equals(exercise)) {
            tip = "轻轻提肩，呼气时放下。放松下巴，按舒服的幅度重复。";
        } else if ("breathe".equals(exercise)) {
            tip = TimeHintView.motion(page)
                    ? "光圈变大时吸气，变小时呼气。按自己舒服的节奏来。"
                    : "慢慢吸气，慢慢呼气。按自己舒服的节奏来。";
        } else {
            tip = "把手机放到一边，找一处远景。看看光线和颜色，轻轻眨眨眼。";
        }
        instruction.setText(tip);
        scene.exercise(exercise, true);
    }

    static String heading(String mode) {
        if ("stretch".equals(mode)) return "让肩膀慢慢放松";
        if ("breathe".equals(mode)) return "慢慢吸气，再慢慢呼气";
        return "把目光放远一点";
    }

    static void vibrate(android.content.Context context) {
        try {
            android.os.Vibrator device = context.getSystemService(android.os.Vibrator.class);
            if (device == null || !device.hasVibrator()) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                device.vibrate(android.os.VibrationEffect.createOneShot(105, 78));
            } else {
                device.vibrate(105L);
            }
        } catch (RuntimeException ignored) {
            // A muted or restricted device must not interrupt a rest.
        }
    }
}
