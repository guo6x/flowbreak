package com.flowbreak.app;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** The same persisted records as Statistics. No foreground queries or permission requests. */
public final class HistoryActivity extends NativePage {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private NativeFlowStatisticsService stats;
    private int visit;
    private boolean saving;
    private TextView feedback;
    private final Button[] ratings = new Button[3];

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        createPage();
        page.setGravity(Gravity.TOP);
        stats = new NativeFlowStatisticsService(this);
        text(page, "正在读取本机记录…", 17, INK, 18, true);
    }

    @Override protected void onResume() {
        super.onResume();
        int request = ++visit;
        worker.execute(() -> {
            try {
                JSONArray days = stats.statisticsHistory(7).getJSONArray("days");
                JSONArray apps = stats.appUsageList().getJSONArray("apps");
                runOnUiThread(() -> {
                    if (!alive() || request != visit) return;
                    render(days, apps);
                });
            } catch (Exception unavailable) {
                runOnUiThread(() -> {
                    if (!alive() || request != visit) return;
                    page.removeAllViews();
                    text(page, "暂时读不到本机记录，请稍后重试。", 17, INK, 18, true);
                    action(page, "返回首页", false, 18, v -> finish());
                });
            }
        });
    }

    static String duration(long seconds) {
        if (seconds < 60) return Math.max(0, seconds) + " 秒";
        if (seconds < 3600) return seconds / 60 + " 分钟";
        long remain = seconds / 60 % 60;
        return seconds / 3600 + " 小时" + (remain == 0 ? "" : " " + remain + " 分");
    }

    private void render(JSONArray days, JSONArray apps) {
        int offset = scroll.getScrollY();
        page.removeAllViews();
        JSONObject now = days.optJSONObject(days.length() - 1);
        text(page, "本机记录", 24, INK, 0, true);
        text(page, "记录「提醒与拦截」模式的使用情况，更新可能略有延迟。只提醒和独立计时不计入。", 14, MUTED, 6, false);
        LinearLayout today = card(16);
        text(today, "今天 · 所选应用", 16, INK, 0, true);
        text(today, duration(now.optLong("screenTimeSeconds")), 30, GREEN, 4, true);
        text(today, "完成休息 " + now.optInt("restCount") + " 次   ·   拦截 "
                + now.optInt("blockCount") + " 次", 14, MUTED, 4, false);
        if (apps.length() == 0) {
            text(today, "今天还没有分应用记录。", 14, MUTED, 14, false);
        } else {
            for (int i = 0; i < apps.length(); i++) {
                JSONObject item = apps.optJSONObject(i);
                text(today, item.optString("label", item.optString("packageName")) + "　"
                        + duration(item.optLong("totalTimeSeconds")), 15, INK, 10, false);
            }
        }
        LinearLayout week = card(14);
        long largest = 0L;
        int rests = 0;
        for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.optJSONObject(i);
            largest = Math.max(largest, day.optLong("screenTimeSeconds"));
            rests += day.optInt("restCount");
        }
        text(week, "近 7 天 · 休息 " + rests + " 次", 18, INK, 0, true);
        if (largest == 0L && rests == 0) {
            text(week, "还没有使用记录。开启提醒与拦截后，可以在这里看看每天用了多久。", 14, MUTED, 10, false);
        } else for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.optJSONObject(i);
            long used = day.optLong("screenTimeSeconds");
            String date = day.optString("date");
            boolean current = i == days.length() - 1;
            String label = (current ? "今天" : date.substring(5).replace('-', '/')) + "　" + duration(used);
            text(week, label, 14, current ? GREEN : MUTED, 10, current);
            LinearLayout line = new LinearLayout(this);
            line.setBackground(round(PAPER, 4));
            line.setWeightSum(1f);
            line.setMinimumHeight(dp(6));
            if (used > 0) {
                View bar = new View(this);
                bar.setBackground(round(current ? GREEN : 0xff8ebfa5, 4));
                line.addView(bar, new LinearLayout.LayoutParams(0, dp(6), (float) used / largest));
            }
            add(week, line, 4);
        }
        LinearLayout card = card(14);
        text(card, "今天的提醒有帮助吗？", 17, INK, 0, true);
        feedback = text(card, "只保存在本机，今天可以修改。", 14, MUTED, 6, false);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ratings[2] = action(card, "有帮助", false, 12, v -> rate("helped"));
        ratings[1] = option("一般", false, v -> rate("neutral"));
        ratings[0] = option("没帮助", false, v -> rate("not_helped"));
        pair(card, ratings[1], ratings[0], 8);
        select(now.optInt("reflectionValue"));
        action(page, "返回首页", false, 16, v -> finish());
        if (offset > 0) scroll.post(() -> scroll.scrollTo(0, offset));
    }

    private void select(int value) {
        for (int i = 0; i < ratings.length; i++) {
            ratings[i].setSelected(value == i + 1);
            style(ratings[i], value == i + 1);
        }
    }

    private void rate(String value) {
        if (saving) return;
        if (MainActivity.pendingRestore(prefs())) {
            feedback.setText(getString(R.string.rating_deferred));
            return;
        }
        saving = true;
        worker.execute(() -> {
            boolean saved;
            try {
                saved = !MainActivity.pendingRestore(prefs()) && stats.saveDailyReflection(value) != null;
            } catch (RuntimeException unavailable) {
                saved = false;
            }
            boolean ok = saved;
            runOnUiThread(() -> {
                if (!alive()) return;
                saving = false;
                if (ok) select(NativeFlowStatisticsService.reflectionValue(value));
                feedback.setText(ok ? "已保存，今天可以修改。" : "暂时无法保存，请稍后再试。");
            });
        });
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
