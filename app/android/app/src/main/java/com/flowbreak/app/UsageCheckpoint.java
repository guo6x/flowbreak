package com.flowbreak.app;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.regex.Pattern;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Together with the replay cursor, persist absolute per-day totals (including sub-seconds).
 * Room can lag behind this checkpoint. Replaying its floors is safe both before and after
 * a process death, unlike submitting an increment a second time.
 */
final class UsageCheckpoint {
    static final String KEY = "usageCheckpointMs";
    private static final Pattern VALID_KEY = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}\\|[A-Za-z0-9_.]+");
    private final Map<String, Long> totals = new HashMap<>();

    static UsageCheckpoint read(SharedPreferences prefs) {
        UsageCheckpoint result = new UsageCheckpoint();
        Object raw = prefs.getAll().get(KEY);
        if (!(raw instanceof Set<?>)) return result;
        for (Object value : (Set<?>) raw) {
            if (!(value instanceof String)) continue;
            String row = (String) value;
            int split = row.lastIndexOf('|');
            if (split <= 11 || row.charAt(10) != '|') continue;
            String key = row.substring(0, split);
            if (!VALID_KEY.matcher(key).matches()) continue;
            try {
                long ms = Long.parseLong(row.substring(split + 1));
                if (ms > 0 && ms < Long.MAX_VALUE / 2) {
                    result.totals.merge(key, ms, Math::max);
                }
            } catch (NumberFormatException ignored) {
                // Invalid local storage should not disable protection.
            }
        }
        return result;
    }

    static String key(String date, String pkg) {
        return date + "|" + pkg;
    }

    /** Called on the monitor worker. On upgrade only Room knows the previous whole seconds. */
    void append(Map<String, Long> pending, FlowDao dao) {
        for (Map.Entry<String, Long> entry : pending.entrySet()) {
            String key = entry.getKey();
            long base = totals.computeIfAbsent(key, ignored ->
                    dao.usageSeconds(key.substring(0, 10), key.substring(11)) * 1_000L);
            totals.put(key, base + entry.getValue());
        }
    }

    boolean isEmpty() { return totals.isEmpty(); }

    Set<String> encode() {
        if (totals.isEmpty()) return Collections.emptySet();
        Set<String> rows = new HashSet<>();
        for (Map.Entry<String, Long> entry : totals.entrySet()) {
            rows.add(entry.getKey() + "|" + entry.getValue());
        }
        return rows;
    }

    void apply(FlowDao dao) {
        List<DailyUsageEntity> rows = new ArrayList<>();
        for (Map.Entry<String, Long> entry : totals.entrySet()) {
            String key = entry.getKey();
            long seconds = entry.getValue() / 1_000L;
            if (seconds > 0L) rows.add(new DailyUsageEntity(
                    key.substring(0, 10), key.substring(11), seconds));
        }
        if (!rows.isEmpty()) dao.applyUsageFloors(rows);
    }

    // After Room confirms a write retain just today's fractions and absolute baselines.
    void trimAfterSuccess(String today) {
        totals.keySet().removeIf(key -> !key.startsWith(today + "|"));
    }
}
