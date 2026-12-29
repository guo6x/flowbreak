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
        boolean reminder = ReminderService.enabled(prefs()) || NativeFlowPermissionManager.isUnsupportedDevice()
                || (!MainActivity.wantsProtection(prefs()) && prefs().getBoolean(ReminderService.CHOICE, false));
        String key = reminder ? "reminderStopCount" : "earlyStopCount";
        String labelForMode = reminder ? "提醒后停下" : "拦截前停下";
        boolean hasProtectionData = apps.length() > 0;
        int early = 0;
        int quiet = 0;
        int natural = 0;
        int free = 0;
        for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.optJSONObject(i);
            early += day.optInt("earlyStopCount");
            quiet += day.optInt("reminderStopCount");
            natural += day.optInt("naturalRestCount");
            free += day.optInt("localBreakCount");
            hasProtectionData |= day.optLong("screenTimeSeconds") > 0 || day.optInt("restCount") > 0
                    || day.optInt("blockCount") > 0 || day.optInt("earlyStopCount") > 0 || day.optInt("naturalRestCount") > 0;
        }
        LinearLayout outcome = landscapeCard();
        text(outcome, "近 7 天 · " + (reminder ? "只提醒" : "标准与严格"), 14, 0xffe2f9ee, 0, true);
        text(outcome, labelForMode + " " + (reminder ? quiet : early) + "\u00a0次", 25, 0xffffffff, 4, true);
        text(outcome, "今天 " + now.optInt(key) + " 次   ·   昨天 " + days.optJSONObject(days.length() - 2).optInt(key) + " 次",
                14, 0xfff3fff5, 4, false);
        text(page, "发出提醒后，连续离开所选应用或锁屏满 30 秒，才记一次。"
                + (reminder ? "" : "拦截前开始并完成引导也算，同一轮只记一次。")
                + "记录不足时不计。", 14, MUTED, 10, false);
        if (natural + free > 0 || (reminder ? early : quiet) > 0) {
            LinearLayout others = card(14);
            text(others, "近 7 天的其他记录", 16, INK, 0, true);
            if (reminder && early > 0) text(others, "拦截前停下　" + early + " 次", 14, MUTED, 8, false);
            if (!reminder && quiet > 0) text(others, "只提醒后停下　" + quiet + " 次", 14, MUTED, 8, false);
            if (natural > 0) text(others, "拦截后自然休息　" + natural + " 次", 14, MUTED, 8, false);
            if (free > 0) text(others, "自己记下的自由休息　" + free + " 次", 14, MUTED, 8, false);
            if (free > 0 && quiet > 0) text(others, "同一次自由休息也可能是提醒后的停下，两项分开看。", 13, MUTED, 8, false);
        }
        if (reminder) text(page, hasProtectionData ? "只提醒不累计用时。下方是标准或严格模式下的记录。"
                : "只提醒不累计用时。自由休息结束后，你可以选择是否记下这一次。", 14, MUTED, 10, false);
        if (hasProtectionData) showProtectionRecords(now, apps, days);
        else if (!reminder && free == 0) text(page, "这里会显示所选应用的用时和你主动记下的自由休息。", 14, MUTED, 14, false);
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

    private void showProtectionRecords(JSONObject now, JSONArray apps, JSONArray days) {
        LinearLayout today = card(16);
        text(today, "今天 · 标准与严格", 16, INK, 0, true);
        text(today, duration(now.optLong("screenTimeSeconds")), 30, GREEN, 4, true);
        text(today, "完成引导 " + now.optInt("restCount") + " 次   ·   拦截 "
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
        text(week, "近 7 天所选应用用时", 18, INK, 0, true);
        text(week, "完成引导 " + rests + " 次", 14, MUTED, 4, false);
        if (largest == 0L && rests == 0) {
            text(week, "暂无使用记录。标准与严格模式会记录所选应用的用时。", 14, MUTED, 10, false);
        } else for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.optJSONObject(i);
            long used = day.optLong("screenTimeSeconds");
            String date = day.optString("date");
            boolean current = i == days.length() - 1;
            String label = (current ? "今天" : date.substring(5).replace('-', '/')) + "　" + duration(used);
            if (day.optInt("earlyStopCount") > 0) label += "　停下 " + day.optInt("earlyStopCount") + " 次";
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
