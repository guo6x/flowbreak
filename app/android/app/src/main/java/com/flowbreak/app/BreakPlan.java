package com.flowbreak.app;

import android.content.SharedPreferences;

/** UI language and timing shared by the setup, prompts, notifications and rest pages. */
final class BreakPlan {
    static final String NATURAL = "allowNaturalRest";
    static final String CUE = "restFinishCue";
    static final String EARLY = "earlyRestPrompt";

    private BreakPlan() {}

    // Preserve the user's existing strict protection until they choose Standard.
    static boolean standard(SharedPreferences preferences) {
        return preferences.getBoolean(NATURAL, !preferences.getBoolean("serviceConfigured", false)
                && !preferences.contains(PreferenceUtils.PREF_TARGET_APPS));
    }

    static String timeline(int minutes) {
        return duration(minutes * 48L) + "轻提醒 · " + duration(minutes * 60L)
                + "问你 · " + duration(minutes * 72L) + "暂停";
    }

    static String rest(int seconds) {
        return duration(Math.max(30, seconds));
    }

    static String standardRestHint(String duration) {
        return "锁屏或离开所选应用，持续满 " + duration + "。记录完整时会自动重新计时。";
    }

    static String first(long used, int minutes) {
        return "已用 " + used / 60_000L + " 分钟 · 还有 " + duration(
                Math.max(0, minutes * 60_000L - used + 999L) / 1000L);
    }

    // Tray notifications can outlive the visible card. Never freeze a countdown in them.
    static String notificationMessage(boolean first, int minutes) {
        return first ? "用到 " + duration(minutes * 60L) + "时，可以选择休息或收尾。"
                : "本轮用到 " + duration(minutes * 72L) + "将暂停访问。";
    }

    static String remaining(long used, int minutes) {
        return duration(Math.max(0L, minutes * 72_000L - used + 999L) / 1000L);
    }

    static String duration(long seconds) {
        if (seconds < 60) return seconds + " 秒";
        if (seconds % 60 == 0) return seconds / 60 + " 分钟";
        return seconds / 60 + " 分 " + seconds % 60 + " 秒";
    }
}
