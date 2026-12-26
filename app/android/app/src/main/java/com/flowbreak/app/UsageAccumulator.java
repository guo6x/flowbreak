package com.flowbreak.app;

import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Accumulates observed intervals until the monitor commits its next replay cursor. */
public final class UsageAccumulator {
    public static final long MAX_DELTA_MS = 10_000L;

    private final Map<String, Long> pendingUsageMs = new HashMap<>();
    private long lastObservedAt;
    private String lastObservedTargetPackage = "";

    /**
     * 观察一次目标应用状态，返回本次应累计的 delta 毫秒数。
     *
     * @param isTarget 当前前台是否为目标应用
     * @param packageName 前台包名（可为 null）
     * @param now 当前时间
     * @return continuedTarget ? delta : 0
     */
    public long observe(boolean isTarget, String packageName, long now) {
        long delta = lastObservedAt <= 0L ? 0L : Math.max(0L, Math.min(MAX_DELTA_MS, now - lastObservedAt));
        boolean continuedTarget = isTarget && !lastObservedTargetPackage.isEmpty();
        lastObservedAt = now;
        lastObservedTargetPackage = isTarget && packageName != null ? packageName : "";
        return continuedTarget ? delta : 0L;
    }

    /** Attribute each millisecond to its local calendar day, including DST boundaries. */
    void queueInterval(String packageName, long startMs, long endMs) {
        if (packageName == null || packageName.isEmpty() || startMs < 0L || endMs <= startMs) return;
        Calendar boundary = Calendar.getInstance();
        boundary.setTimeInMillis(startMs);
        boundary.add(Calendar.DAY_OF_MONTH, 1);
        boundary.set(Calendar.HOUR_OF_DAY, 0);
        boundary.set(Calendar.MINUTE, 0);
        boundary.set(Calendar.SECOND, 0);
        boundary.set(Calendar.MILLISECOND, 0);
        while (startMs < endMs) {
            long stop = Math.min(endMs, boundary.getTimeInMillis());
            if (stop <= startMs) return;
            String key = UsageCheckpoint.key(FlowRepository.dateFor(startMs), packageName);
            pendingUsageMs.merge(key, stop - startMs, Long::sum);
            startMs = stop;
            boundary.add(Calendar.DAY_OF_MONTH, 1);
        }
    }

    void queueHistory(TargetSessionGapReconciler.Result result) {
        for (TargetSessionGapReconciler.TimelineSegment segment : result.segments) {
            if (segment.contributesUsage()) {
                queueInterval(segment.foregroundPackage, segment.startWallMs, segment.endWallMs);
            }
        }
    }

    /** 重置观测状态（屏幕关闭、监控关闭、目标列表为空时调用）。 */
    public void resetObservation(long now) {
        lastObservedAt = now;
        lastObservedTargetPackage = "";
    }

    /**
     * Restores the live observation anchor after a verified historical replay.
     * The next live observation can account only for the post-replay tail.
     */
    public void restoreObservationAnchor(long now, String packageName, boolean isTarget) {
        lastObservedAt = now;
        lastObservedTargetPackage = isTarget && packageName != null ? packageName : "";
    }

    boolean hasPending() { return !pendingUsageMs.isEmpty(); }

    void clearPending() { pendingUsageMs.clear(); }

    public Map<String, Long> pendingSnapshot() {
        return Collections.unmodifiableMap(new HashMap<>(pendingUsageMs));
    }

    public long getLastObservedAt() {
        return lastObservedAt;
    }

    public String getLastObservedTargetPackage() {
        return lastObservedTargetPackage;
    }
}
