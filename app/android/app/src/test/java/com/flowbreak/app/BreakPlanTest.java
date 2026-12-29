package com.flowbreak.app;

import static org.junit.Assert.*;
import org.junit.Test;

public class BreakPlanTest {
    @Test public void minutesAreRealAndDoNotExtendTheBuffer() {
        assertEquals("已用 20 分钟 · 还有 5 分钟", BreakPlan.first(1_200_000L, 25));
        assertEquals("已用 4 分钟 · 还有 1 分钟", BreakPlan.first(240_000L, 5));
        assertEquals("5 分钟", BreakPlan.remaining(1_500_000L, 25));
        assertEquals("3 分 30 秒", BreakPlan.remaining(1_590_000L, 25));
        assertEquals("14 秒", BreakPlan.remaining(346_000L, 5));
        assertEquals("1 秒", BreakPlan.remaining(359_999L, 5));
        assertEquals("0 秒", BreakPlan.remaining(360_000L, 5));
        assertEquals("0 秒", BreakPlan.remaining(360_999L, 5));
        assertEquals("30 秒", BreakPlan.rest(30));
        assertEquals("2 分钟", BreakPlan.rest(120));
    }

    @Test public void persistentAlertsNameTheThresholdInsteadOfARemainingDuration() {
        assertEquals("用到 5 分钟时，可以选择休息或收尾。", BreakPlan.notificationMessage(true, 5));
        assertEquals("本轮用到 6 分钟将暂停访问。", BreakPlan.notificationMessage(false, 5));
        assertEquals("本轮用到 2 分 24 秒将暂停访问。", BreakPlan.notificationMessage(false, 2));
    }

    @Test public void timelineUsesExactThresholds() {
        assertEquals("4 分钟轻提醒 · 5 分钟问你 · 6 分钟暂停", BreakPlan.timeline(5));
        assertEquals("20 分钟轻提醒 · 25 分钟问你 · 30 分钟暂停", BreakPlan.timeline(25));
        assertEquals("1 分 36 秒轻提醒 · 2 分钟问你 · 2 分 24 秒暂停", BreakPlan.timeline(2));
    }
}
