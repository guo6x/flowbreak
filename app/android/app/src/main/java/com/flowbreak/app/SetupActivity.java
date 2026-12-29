package com.flowbreak.app;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local drafts stay separate until an explicit save or activation. */
public final class SetupActivity extends NativePage {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<String> protection = new HashSet<>();
    private final Set<String> reminders = new HashSet<>();
    private NativeFlowPermissionManager permissions;
    private NativeFlowAppCatalog catalog;
    private boolean quiet;
    private boolean restricted;
    private boolean emergency;
    private boolean standard;
    private TextView timeline;
    private TextView modeDescription;
    private int limit;
    private int reminderLimit;
    private int rest;
    private Button usage;
    private Button overlay;
    private Button notify;
    private TextView note;
    private TextView labels;
    private boolean asked;
    private boolean drawn;
    private boolean canUse;
    private boolean canDraw;
    private boolean canNotify;

    private final ActivityResultLauncher<Intent> picker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() != RESULT_OK || data == null) return;
                ArrayList<String> names = data.getStringArrayListExtra(AppPickerActivity.SELECTED);
                if (names == null || names.isEmpty() || names.size() > 30) return;
                draftChanged |= !selected().equals(new HashSet<>(names));
                selected().clear();
                selected().addAll(names);
                render();
            });
    private final ActivityResultLauncher<String> request = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                asked = true;
                refreshPermissions();
                if (!granted) notice("未获得通知权限，可到系统设置中调整。");
            });

    private Set<String> selected() { return quiet ? reminders : protection; }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        protectDraft(saved);
        createPage();
        page.setGravity(Gravity.TOP);
        permissions = new NativeFlowPermissionManager(this);
        catalog = new NativeFlowAppCatalog(this, permissions);
        restricted = NativeFlowPermissionManager.isUnsupportedDevice();
        SharedPreferences p = prefs();
        if (saved == null) {
            quiet = restricted || ReminderService.enabled(p)
                    || (!MainActivity.wantsProtection(p) && getIntent().getBooleanExtra("reminder", false));
            limit = p.getInt("limitMinutes", 25);
            reminderLimit = p.getInt(ReminderService.MINUTES, limit);
            rest = p.getInt("restDuration", 180);
            standard = BreakPlan.standard(p);
            emergency = p.getBoolean("allowEmergencyUnlock", true);
            protection.addAll(PreferenceUtils.getMigratedTargetApps(p));
            reminders.addAll(p.getStringSet(ReminderService.TARGETS, protection));
            reminders.remove("com.tencent.mm");
        } else {
            quiet = restricted || saved.getBoolean("quiet");
            limit = saved.getInt("limit", 25);
            reminderLimit = saved.getInt("reminderLimit", 25);
            rest = saved.getInt("rest", 180);
            standard = saved.getBoolean("standard", false);
            emergency = saved.getBoolean("emergency", true);
            protection.addAll(saved.getStringArrayList("protection"));
            reminders.addAll(saved.getStringArrayList("reminders"));
            asked = saved.getBoolean("asked");
        }
        render();
    }

    private void render() {
        page.removeAllViews();
        scroll.scrollTo(0, 0);
        text(page, restricted ? "自动提醒" : "选择提醒方式", 24, INK, 0, true);
        if (!restricted) {
            LinearLayout modes = new LinearLayout(this);
            add(page, modes, 14);
            String[] names = {"只提醒", "标准", "严格"};
            for (int i = 0; i < names.length; i++) {
                final int index = i;
                boolean selected = quiet ? i == 0 : i == (standard ? 1 : 2);
                Button choice = option(names[i], selected, v -> changeMode(index));
                choice.setSelected(selected);
                choice.setTextSize(15);
                choice.setPadding(dp(2), dp(6), dp(2), dp(6));
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
                if (i > 0) size.setMarginStart(dp(6));
                modes.addView(choice, size);
            }
        }
        modeDescription = text(page, "", 15, MUTED, 9, false);
        LinearLayout card = card(15);
        text(card, "想少刷哪些应用？", 18, INK, 0, true);
        labels = text(card, "", 14, MUTED, 5, false);
        describeSelected();
        action(card, selected().isEmpty() ? "选择应用" : "调整应用 · " + selected().size(), false, 12,
                v -> {
                    if (savingDraft) return;
                    picker.launch(new Intent(this, AppPickerActivity.class)
                            .putExtra("reminder", quiet)
                            .putStringArrayListExtra(AppPickerActivity.SELECTED, new ArrayList<>(selected())));
                });
        text(card, quiet ? "提醒时间" : "想连续用多久？", 17, INK, 16, true);
        choices(card, quiet ? new int[]{1, 5, 10, 15, 20, 25, 30, 45}
                : new int[]{5, 10, 15, 20, 25, 30, 45, 60}, quiet ? reminderLimit : limit, false);
        timeline = text(card, "", 14, GREEN, 10, true);
        timeline.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updatePlan();
        if (!quiet) {
            text(card, "引导休息", 17, INK, 16, true);
            choices(card, new int[]{2, 3, 5}, rest / 60, true);
            CheckBox allow = new CheckBox(this);
            allow.setMinHeight(dp(48));
            allow.setTextColor(INK);
            allow.setTextSize(15);
            allow.setText("允许每天一次紧急使用 5 分钟");
            allow.setChecked(emergency);
            allow.setOnCheckedChangeListener((button, checked) -> {
                if (savingDraft) {
                    if (checked != emergency) button.setChecked(emergency);
                    return;
                }
                draftChanged = true;
                emergency = checked;
            });
            add(card, allow, 6);
        }
        LinearLayout grants = card(14);
        text(grants, "需要的权限", 18, INK, 0, true);
        text(grants, "使用情况访问用于识别所选应用和计时。只在本机处理，随时可在系统设置中撤销。"
                + (quiet ? "提醒需要通知权限。" : "悬浮窗用于显示休息提示。通知用于提醒，可选。"), 14, MUTED, 6, false);
        usage = action(grants, "使用情况访问", false, 12, v -> {
            openSettings(usageDetails(), permissions.usageStatsSettingsIntent());
        });
        overlay = quiet ? null : action(grants, "悬浮窗", false, 8, v -> openSettings(permissions.overlaySettingsIntent()));
        notify = action(grants, "通知", false, 8, v -> notifications());
        if (quiet) {
            text(grants, "启用后会显示常驻通知。离开所选应用满 30 秒重算，锁屏或重启后重新计时。", 13, MUTED, 10, false);
        }
        note = text(page, "", 14, INK, 14, true);
        note.setVisibility(View.GONE);
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        boolean running = quiet ? ReminderService.enabled(prefs()) : MainActivity.wantsProtection(prefs());
        action(page, running ? "保存并继续" : quiet ? "开启自动提醒" : "开启保护", true, 14, v -> save(true));
        if (!running) action(page, "只保存，暂不开启", false, 8, v -> save(false));
        action(page, "返回", false, 8, v -> leaveDraft());
        drawn = true;
        refreshPermissions();
    }

    private void updatePlan() {
        timeline.setText(quiet ? "连续使用 " + reminderLimit + " 分钟后通知你" : BreakPlan.timeline(limit));
        String duration = BreakPlan.rest(rest);
        modeDescription.setText(quiet
                ? (restricted ? "这台设备支持自动提醒，暂不拦截。后台受限时通知可能延迟。"
                        : "温和提醒，只发通知，不拦截。") + "可从通知直接开始自由休息。"
                : standard ? "到点可以休息或收尾。暂停后，" + BreakPlan.standardRestHint(duration)
                : "到点可以休息或收尾。暂停后需引导休息 " + duration + "，到时确认完成。");
    }

    private void changeMode(int index) {
        boolean value = index == 0;
        if (savingDraft || quiet == value && (value || standard == (index == 1))) return;
        if (quiet != value && (MainActivity.wantsProtection(prefs()) || ReminderService.enabled(prefs()))) {
            notice("如需切换，请先回首页暂停当前模式。");
            return;
        }
        if (value && reminders.isEmpty()) {
            reminders.addAll(protection);
            reminders.remove("com.tencent.mm");
        } else if (!value && protection.isEmpty()) protection.addAll(reminders);
        draftChanged = true;
        quiet = value;
        if (!quiet) standard = index == 1;
        render();
    }

    private void describeSelected() {
        if (selected().isEmpty()) {
            labels.setText(R.string.selection_empty);
            return;
        }
        TextView target = labels;
        Set<String> copy = new HashSet<>(selected());
        target.setText(getString(R.string.selection_count, copy.size()));
        worker.execute(() -> {
            ArrayList<String> names = new ArrayList<>();
            for (String app : copy) {
                if (names.size() >= 3) break;
                String label = NativeFlowAppCatalog.displayLabel(getPackageManager(), app);
                names.add(label.isEmpty() ? app : label);
            }
            String summary = android.text.TextUtils.join("、", names) + (copy.size() > 3 ? " 等" : "");
            runOnUiThread(() -> { if (alive() && labels == target) target.setText(summary); });
        });
    }

    private void choices(LinearLayout parent, int[] values, int value, boolean duration) {
        ArrayList<Button> options = new ArrayList<>();
        LinearLayout row = null;
        int columns = duration ? 3 : getResources().getConfiguration().screenWidthDp < 345
                || getResources().getConfiguration().fontScale > 1.2f ? 2 : 4;
        boolean included = false;
        for (int i = 0; i < values.length; ++i) {
            int n = values[i];
            if (i % columns == 0) {
                row = new LinearLayout(this);
                add(parent, row, 8);
            }
            Button b = button(n + (duration ? " 分钟" : " 分"));
            b.setPadding(dp(2), dp(6), dp(2), dp(6));
            b.setTextSize(14);
            b.setSelected(n == value);
            included |= b.isSelected();
            style(b, b.isSelected());
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
            if (i % columns != 0) size.setMarginStart(dp(6));
            row.addView(b, size);
            options.add(b);
            b.setOnClickListener(v -> {
                if (savingDraft || b.isSelected()) return;
                draftChanged = true;
                for (Button other : options) {
                    other.setSelected(other == b);
                    style(other, other == b);
                }
                if (duration) rest = n * 60;
                else if (quiet) reminderLimit = n;
                else limit = n;
                updatePlan();
            });
        }
        if (!included) text(parent, "原设置为 " + (duration ? rest + " 秒" : value + " 分钟")
                + "，未选择时保留。", 14, MUTED, 4, false);
    }

    private void notifications() {
        if (savingDraft) return;
        if (Build.VERSION.SDK_INT >= 33 && !asked
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            request.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } else openSettings(permissions.appDetailFallbackIntent());
    }

    private void openSettings(Intent... intents) {
        if (!savingDraft && !navigate(permissions, intents)) notice("无法打开系统设置，请从桌面手动进入设置。");
    }

    private void refreshPermissions() {
        if (!drawn) return;
        try {
            canUse = permissions.hasUsageStats();
            canDraw = !quiet && permissions.hasOverlay();
            canNotify = ReminderService.notificationsAllowed(this);
        } catch (RuntimeException error) {
            canUse = canDraw = canNotify = false;
        }
        usage.setText(canUse ? "使用情况访问 · 已允许" : "允许使用情况访问");
        if (overlay != null) overlay.setText(canDraw ? "悬浮窗 · 已允许" : "允许悬浮窗");
        notify.setText(canNotify ? "通知 · 已允许" : quiet ? "允许提醒通知" : "允许通知 · 可选");
        if (canUse && (quiet ? canNotify : canDraw)) note.setVisibility(View.GONE);
    }

    private void notice(String message) {
        note.setVisibility(View.VISIBLE);
        note.setText(message);
        note.post(() -> scroll.smoothScrollTo(0, note.getTop() - dp(48)));
    }

    private void save(boolean enable) {
        if (savingDraft) return;
        if (selected().isEmpty() || selected().size() > 30) {
            notice("请选择 1 到 30 个应用。");
            return;
        }
        refreshPermissions();
        if (enable && (!canUse || (quiet ? !canNotify : !canDraw))) {
            notice(!canUse ? "请先允许使用情况访问。" : quiet ? "请开启通知并检查休息提醒类别。" : "请先允许悬浮窗。");
            return;
        }
        Set<String> names = new HashSet<>(selected());
        savingDraft = true;
        notice("正在核对应用…");
        worker.execute(() -> {
            String error;
            try {
                error = persist(names, enable);
            } catch (RuntimeException failure) {
                error = "保存状态未确认，请返回首页核对。";
            }
            String result = error;
            runOnUiThread(() -> {
                if (!alive()) return;
                savingDraft = false;
                if (result == null) finish();
                else notice(result);
            });
        });
    }

    private String persist(Set<String> names, boolean enable) {
        if (!catalog.installedTargets(names).equals(names) || (quiet && names.contains("com.tencent.mm"))) {
            return "有应用已不可用，请重新选择。";
        }
        SharedPreferences p = prefs();
        if (!alive() || MainActivity.pendingRestore(p) || MainActivity.hasRest(p)
                || RestBeginRequestTokenStore.STATUS_PENDING.equals(p.getString(RestBeginRequestTokenStore.PREF_STATUS, ""))) {
            return "请先结束休息或完成数据恢复。";
        }
        if (quiet && ((!restricted && MainActivity.wantsProtection(p)) || FlowForegroundService.isProtectionServiceRuntimeActive())
                || !quiet && (restricted || ReminderService.enabled(p) || ReminderService.running())) {
            return "请先回到首页暂停当前模式。";
        }
        if (quiet && (reminderLimit < 1 || reminderLimit > 90)) return "请重新选择提醒时长。";
        if (!quiet && (limit < 5 || limit > 90 || limit % 5 != 0)) return "请重新选择连续使用上限。";
        if (enable && (quiet ? !permissions.hasUsageStats() || !ReminderService.notificationsAllowed(this)
                : !permissions.evaluateCorePrerequisites(true, names.size()).isAllowed()
                || !permissions.isBackgroundStabilitySatisfied())) return "权限已变化，请重新核对。";
        SharedPreferences.Editor edit = p.edit().putBoolean(ReminderService.CHOICE, quiet)
                .putBoolean("nativeSetup", true);
        if (quiet) {
            edit.putStringSet(ReminderService.TARGETS, names).putInt(ReminderService.MINUTES, reminderLimit)
                    .putBoolean(ReminderService.ENABLED, enable).putBoolean("monitoringEnabled", false);
        } else {
            edit.putStringSet(PreferenceUtils.PREF_TARGET_APPS, names)
                    .putInt("limitMinutes", limit).putInt("restDuration", rest)
                    .putBoolean(BreakPlan.NATURAL, standard)
                    .putBoolean("allowEmergencyUnlock", emergency)
                    .putBoolean("serviceConfigured", true).putBoolean("monitoringEnabled", enable);
        }
        if (!edit.commit()) return "未能确认设置已写入，请检查存储空间并返回首页核对。";
        runOnUiThread(() -> draftChanged = false);
        if (!enable) return null;
        try {
            if (quiet) {
                ReminderService.launch(this); // Existing owner serializes a changed selection on its worker.
            } else new NativeFlowServiceController(this).sendAction(FlowForegroundService.ACTION_START);
        } catch (RuntimeException failure) {
            return "设置已保存，但服务未能启动，请回到首页检查状态。";
        }
        return null;
    }

    @Override protected void onResume() {
        super.onResume();
        if (drawn) refreshPermissions();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("quiet", quiet);
        state.putBoolean("standard", standard);
        state.putBoolean("asked", asked);
        state.putBoolean("emergency", emergency);
        state.putInt("limit", limit);
        state.putInt("reminderLimit", reminderLimit);
        state.putInt("rest", rest);
        state.putStringArrayList("protection", new ArrayList<>(protection));
        state.putStringArrayList("reminders", new ArrayList<>(reminders));
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
