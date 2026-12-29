package com.flowbreak.app;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Search in memory. Only visible rows request an icon, never on the main thread. */
public final class AppPickerActivity extends NativePage {
    static final String SELECTED = "selected";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayList<Item> all = new ArrayList<>();
    private final ArrayList<Item> filtered = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final Set<String> requested = new HashSet<>();
    private final LruCache<String, Drawable> icons = new LruCache<>(48);
    private final Rows rows = new Rows();
    private EditText query;
    private TextView status;
    private CheckBox only;
    private Button confirm;
    private ListView list;
    private boolean ready;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        protectDraft(state);
        createPage();
        // Replace the outer scroll with a fixed header and footer around a recycling list.
        FrameLayout root = (FrameLayout) scroll.getParent();
        FrameLayout.LayoutParams size = (FrameLayout.LayoutParams) scroll.getLayoutParams();
        scroll.removeView(page);
        root.removeView(scroll);
        root.addView(page, size);
        page.setPadding(dp(18), dp(16), dp(18), dp(14));
        ArrayList<String> initial = state == null ? getIntent().getStringArrayListExtra(SELECTED)
                : state.getStringArrayList(SELECTED);
        if (initial != null) selected.addAll(initial);
        boolean reminder = getIntent().getBooleanExtra("reminder", false);
        text(page, "选择应用", 24, INK, 0, true);
        text(page, reminder ? "所选应用共用限额。只提醒模式不支持微信。"
                : "共用一次限额。设置、电话等必要应用不参与。", 14, MUTED, 4, false);
        query = new EditText(this);
        query.setSingleLine(true);
        query.setHint("搜索应用名称或包名");
        query.setTextSize(16);
        query.setTextColor(INK);
        query.setMinHeight(dp(48));
        query.setBackground(round(Color.WHITE, 15));
        query.setPadding(dp(14), 0, dp(10), 0);
        if (state != null) query.setText(state.getString("query"));
        add(page, query, 14);
        only = new CheckBox(this);
        only.setText("只看已选");
        only.setTextSize(15);
        only.setTextColor(GREEN);
        only.setChecked(state != null && state.getBoolean("only"));
        only.setMinHeight(dp(48));
        add(page, only, 0);
        status = text(page, "正在读取本机应用…", 14, MUTED, 0, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, row, index, id) -> toggle(filtered.get(index)));
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        confirm = option("选好了", true, v -> {
            if (!ready || selected.isEmpty() || selected.size() > 30) return;
            setResult(RESULT_OK, new Intent().putStringArrayListExtra(SELECTED, new ArrayList<>(selected)));
            finish();
        });
        confirm.setEnabled(false);
        pair(page, option("返回", false, v -> leaveDraft()), confirm, 10);
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int at, int old, int count) {}
            @Override public void onTextChanged(CharSequence s, int at, int old, int count) {}
            @Override public void afterTextChanged(Editable s) { filter(); }
        });
        only.setOnCheckedChangeListener((v, value) -> filter());
        list.setFocusableInTouchMode(true);
        list.requestFocus();
        worker.execute(() -> load(reminder));
    }

    private void load(boolean reminder) {
        try {
            NativeFlowAppCatalog catalog = new NativeFlowAppCatalog(this, new NativeFlowPermissionManager(this));
            JSONArray visible = catalog.launchableApps(false).getJSONArray("apps");
            ArrayList<Item> items = new ArrayList<>();
            for (int i = 0; i < visible.length(); i++) {
                JSONObject entry = visible.getJSONObject(i);
                String name = entry.getString("packageName");
                if (reminder && "com.tencent.mm".equals(name)) continue;
                String hint = "domestic".equals(BuildConfig.CHANNEL) && "com.tencent.mm".equals(name)
                        ? "只计视频号用时，需开启可选的「无障碍强阻断」。识别可能不准。" : null;
                items.add(new Item(name, entry.getString("label"), hint));
            }
            runOnUiThread(() -> {
                if (!alive()) return;
                Set<String> missing = new HashSet<>(selected);
                for (Item item : items) missing.remove(item.name);
                for (String name : missing) all.add(new Item(name, "暂不可用 · 可取消选择", null));
                for (Item item : items) if (selected.contains(item.name)) all.add(item);
                for (Item item : items) if (!selected.contains(item.name)) all.add(item);
                ready = true;
                filter();
            });
        } catch (Exception error) {
            runOnUiThread(() -> status.setText("无法读取应用，请返回后重试。"));
        }
    }

    private void filter() {
        if (!ready) return;
        String keyword = query.getText().toString().trim().toLowerCase(Locale.ROOT);
        filtered.clear();
        for (Item item : all) {
            if (only.isChecked() && !selected.contains(item.name)) continue;
            if (item.key.contains(keyword)) filtered.add(item);
        }
        update();
        list.setSelection(0);
    }

    private void update() {
        rows.notifyDataSetChanged();
        status.setText(filtered.isEmpty() ? "没有符合条件的应用" : "最多选择 30 个");
        confirm.setText(getString(R.string.selection_ready, selected.size()));
        confirm.setEnabled(!selected.isEmpty() && selected.size() <= 30);
        confirm.setAlpha(confirm.isEnabled() ? 1f : .55f);
    }

    private void toggle(Item item) {
        if (selected.contains(item.name)) {
            selected.remove(item.name);
            if (only.isChecked()) filtered.remove(item);
        } else if (selected.size() < 30) {
            selected.add(item.name);
        } else {
            status.setText(R.string.selection_full);
            return;
        }
        draftChanged = true;
        update();
    }

    private static final class Item {
        final String name, label, key, hint;
        Item(String name, String label, String hint) {
            this.name = name;
            this.label = label;
            this.hint = hint;
            key = (label + " " + name).toLowerCase(Locale.ROOT);
        }
    }

    private final class Row extends LinearLayout {
        final ImageView icon;
        final TextView label, name, hint;
        final CheckBox mark;
        Row() {
            super(AppPickerActivity.this);
            setPadding(dp(8), dp(10), dp(6), dp(10));
            setGravity(Gravity.CENTER_VERTICAL);
            icon = new ImageView(AppPickerActivity.this);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, dp(36), dp(36));
            LinearLayout info = column();
            info.setPadding(dp(12), 0, dp(5), 0);
            addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            label = text(info, "", 16, INK, 0, true);
            name = text(info, "", 12, MUTED, 2, false);
            name.setSingleLine();
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            hint = text(info, "", 13, MUTED, 4, false);
            mark = new CheckBox(AppPickerActivity.this);
            mark.setClickable(false);
            mark.setFocusable(false);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(mark);
        }
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return filtered.size(); }
        @Override public Item getItem(int i) { return filtered.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int position, View old, ViewGroup parent) {
            Row row = old instanceof Row ? (Row) old : new Row();
            Item item = getItem(position);
            row.label.setText(item.label);
            row.name.setText(item.name);
            row.hint.setText(item.hint);
            row.hint.setVisibility(item.hint == null ? View.GONE : View.VISIBLE);
            boolean checked = selected.contains(item.name);
            row.mark.setChecked(checked);
            row.setContentDescription(item.label + "，" + item.name + (checked ? "，已选" : "，未选")
                    + (item.hint == null ? "" : "。" + item.hint));
            row.setBackground(checked ? round(TINT, 14) : null);
            row.icon.setImageDrawable(icons.get(item.name));
            if (row.icon.getDrawable() == null && !worker.isShutdown() && requested.add(item.name)) {
                worker.execute(() -> loadIcon(item.name));
            }
            return row;
        }
    }

    private void loadIcon(String name) {
        try {
            Drawable icon = getPackageManager().getApplicationIcon(name);
            runOnUiThread(() -> {
                if (!alive()) return;
                icons.put(name, icon);
                requested.remove(name);
                for (int i = 0; i < list.getChildCount(); ++i) {
                    View view = list.getChildAt(i);
                    if (view instanceof Row && name.equals(((Row) view).name.getText().toString())) {
                        ((Row) view).icon.setImageDrawable(icon);
                    }
                }
            });
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            // The name and label remain available even after an uninstall.
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList(SELECTED, new ArrayList<>(selected));
        state.putString("query", query.getText().toString());
        state.putBoolean("only", only.isChecked());
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
