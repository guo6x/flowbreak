package com.flowbreak.app;

import android.content.SharedPreferences;
import android.os.SystemClock;
import com.getcapacitor.JSObject;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/** Restore on the backup worker. Room owns the commit decision across process death. */
final class BackupRestore {
    static final String RECEIPT = "restore_pending";
    static final String PREPARED = "restorePrepared";
    static final String PROFILE = "restoredProfile";
    static final AtomicBoolean BUSY = new AtomicBoolean();
    private static final Object LOCK = new Object();
    private final BackupFile file;
    private final Set<String> selected;
    private final String token = UUID.randomUUID().toString();
    private final long expiresAt = SystemClock.elapsedRealtime() + 5 * 60_000;

    BackupRestore(BackupFile file, Set<String> selected) {
        this.file = file;
        this.selected = new HashSet<>(selected);
        if (!file.targets.containsAll(selected)) throw new IllegalArgumentException("Unexpected target");
    }

    JSObject preview() {
        return new JSObject().put("token", token).put("channel", file.channel).put("checked", file.checked)
                .put("apps", selected.size()).put("skipped", file.targets.size() - selected.size())
                .put("usage", file.usage.size()).put("days", file.summaries.size()).put("events", file.events.size())
                .put("limitMinutes", file.profile.optInt("sessionLimit"))
                .put("restDuration", file.profile.optInt("restDuration"));
    }

    void confirm(String requested, NativeFlowAppCatalog catalog) {
        if (!token.equals(requested) || SystemClock.elapsedRealtime() > expiresAt) throw expired();
        if (!selected.equals(catalog.installedTargets(file.targets))) {
            throw new BackupFile.Problem("本机可用应用已变化，请重新选择文件并核对。");
        }
    }

    static BackupFile.Problem expired() {
        return new BackupFile.Problem("预览已失效，请重新选择备份。");
    }

    static void requirePaused(SharedPreferences prefs) {
        boolean configured = prefs.getBoolean("serviceConfigured", false);
        if (ReminderService.enabled(prefs) || ReminderService.running()) {
            throw new BackupFile.Problem("请先在原生首页暂停自动提醒，再恢复备份。");
        }
        if (prefs.getBoolean("dataErasing", false) || FlowForegroundService.isProtectionServiceRuntimeActive()
                || (configured && prefs.getBoolean("monitoringEnabled", true))
                || prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0) > 0
                || RestBeginRequestTokenStore.STATUS_PENDING.equals(
                        prefs.getString(RestBeginRequestTokenStore.PREF_STATUS, ""))) {
            throw new BackupFile.Problem("请先在首页暂停保护，等待休息和服务结束后再恢复。");
        }
        String state = prefs.getString("blockState", "IDLE");
        boolean expired = "GRACE".equals(state) && prefs.getLong("graceUntil", 0) <= System.currentTimeMillis();
        if ((!expired && !"IDLE".equals(state)) || prefs.getLong("graceUntil", 0) > System.currentTimeMillis()
                || prefs.getBoolean(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, false)) {
            throw new BackupFile.Problem("还有未结束的计时、休息或访问窗口，请结束后再恢复。");
        }
    }

    JSObject apply(FlowDatabase db, SharedPreferences prefs) throws Exception {
        synchronized (LOCK) {
            recover(db, prefs);
            requirePaused(prefs);
            if (prefs.contains(PROFILE)) throw new BackupFile.Problem("请重新打开应用，完成上次恢复。");
            JSObject patch = new JSObject(file.profile.toString());
            patch.put("targetApps", new JSONArray(selected));
            patch.put("onboardingDone", true);
            patch.put("strongBlockingEnabled", false);
            patch.put("allowEmergencyUnlock", prefs.getBoolean("allowEmergencyUnlock", true));
            String receipt = new JSObject().put("id", token).put("profile", patch).toString();
            if (!prefs.edit().putString(PREPARED, token).commit()) {
                throw new BackupFile.Problem("无法保存恢复进度，请检查剩余空间后重试。");
            }
            try {
                db.runInTransaction(() -> {
                    FlowDao dao = db.flowDao();
                    dao.clearRestoreReceipts();
                    UsageCheckpoint.read(prefs).apply(dao);
                    dao.applyUsageFloors(file.usage);
                    for (DailySummaryEntity row : file.summaries) {
                        dao.replaceSummary(merged(dao.summaryForDay(row.date), row));
                    }
                    mergeEvents(dao);
                    dao.saveProgress(progress(dao.getProgress(), file.progress));
                    requirePaused(prefs);
                    dao.insertEvent(new FlowEventEntity(0, RECEIPT, "", "", 0, receipt, token));
                });
            } catch (RuntimeException failure) {
                // If SQLite rolled back, there cannot be a matching receipt.
                recover(db, prefs);
                if (!prefs.contains(PROFILE)) throw failure;
            }
            recover(db, prefs);
            if (!receipt.equals(prefs.getString(PROFILE, ""))) {
                throw new BackupFile.Problem("请重新打开应用，核对已写入的记录和设置。");
            }
            ProgressEntity current = db.flowDao().getProgress();
            return new JSObject(receipt).put("points", current.points).put("streak", current.streak);
        }
    }

    static void recover(FlowDatabase db, SharedPreferences prefs) throws Exception {
        synchronized (LOCK) {
            String key = prefs.getString(PREPARED, "");
            if (key.isEmpty()) return;
            String receipt = db.flowDao().restoreReceipt(key);
            SharedPreferences.Editor edit = prefs.edit().remove(PREPARED);
            if (receipt != null) {
                JSONObject profile = new JSONObject(receipt).getJSONObject("profile");
                Set<String> apps = new HashSet<>();
                JSONArray names = profile.getJSONArray("targetApps");
                for (int i = 0; i < names.length(); i++) apps.add(names.getString(i));
                edit.putBoolean("monitoringEnabled", false).putBoolean("serviceConfigured", false)
                        .remove(ReminderService.CHOICE).remove(ReminderService.ENABLED)
                        .putBoolean(PreferenceUtils.PREF_STRONG_BLOCKING_ENABLED, false)
                        .putInt("limitMinutes", profile.getInt("sessionLimit"))
                        .putInt("restDuration", profile.getInt("restDuration"))
                        .putBoolean(BreakPlan.NATURAL, profile.optBoolean(BreakPlan.NATURAL, false))
                        .putStringSet(PreferenceUtils.PREF_TARGET_APPS, apps)
                        .putInt("migrationVersion", 1).putString(PROFILE, receipt)
                        // The old floor was folded into Room inside the same transaction.
                        // Rebase the next tick on the merged value, not the old phone.
                        .remove(UsageCheckpoint.KEY);
            }
            if (!edit.commit()) {
                // SharedPreferences can update memory even on a failed disk write.
                // Keep the decision retriable in this process too.
                prefs.edit().putString(PREPARED, key).apply();
                throw new BackupFile.Problem(receipt == null ? "请检查本机存储后重试。"
                        : "记录已合并，设置尚待同步。请腾出空间后重新打开应用。");
            }
            if (receipt != null) db.flowDao().clearRestoreReceipts();
        }
    }

    static void acknowledge(SharedPreferences prefs, String id) throws Exception {
        synchronized (LOCK) {
            String receipt = prefs.getString(PROFILE, "");
            if (receipt.isEmpty()) return;
            if (!new JSONObject(receipt).getString("id").equals(id)) throw expired();
            if (!prefs.edit().remove(PROFILE).commit()) throw new BackupFile.Problem("请重新打开应用核对恢复进度。");
        }
    }

    private void mergeEvents(FlowDao dao) {
        Set<String> known = new HashSet<>();
        for (FlowEventEntity e : dao.portableEvents()) known.add(identity(e));
        for (FlowEventEntity e : file.events) {
            if (known.add(identity(e))) dao.insertEvent(e);
        }
    }

    private static String identity(FlowEventEntity e) {
        return e.timestamp + "|" + e.type + "|" + e.packageName + "|" + e.activity + "|" + e.durationSeconds;
    }

    private static ProgressEntity progress(ProgressEntity old, ProgressEntity incoming) {
        if (old == null) old = new ProgressEntity(0, 0, "", "[]");
        int newer = incoming.lastRestDay.compareTo(old.lastRestDay == null ? "" : old.lastRestDay);
        int streak = newer == 0 ? Math.max(old.streak, incoming.streak) : newer > 0 ? incoming.streak : old.streak;
        return new ProgressEntity(Math.max(old.points, incoming.points), streak,
                newer > 0 ? incoming.lastRestDay : old.lastRestDay, old.achievementsJson);
    }

    private static DailySummaryEntity merged(DailySummaryEntity a, DailySummaryEntity b) {
        if (a == null) return b;
        return new DailySummaryEntity(a.date, Math.max(a.legacyScreenSeconds, b.legacyScreenSeconds),
                Math.max(a.restCount, b.restCount), Math.max(a.interventionCount, b.interventionCount),
                Math.max(a.blockCount, b.blockCount), Math.max(a.graceSeconds, b.graceSeconds),
                Math.max(a.pullbackOutcomeCount, b.pullbackOutcomeCount),
                Math.max(a.successfulPullbackCount, b.successfulPullbackCount),
                Math.max(a.postRestReturnCount, b.postRestReturnCount),
                Math.max(a.postRestTargetSeconds, b.postRestTargetSeconds),
                b.reflectionUpdatedAt > a.reflectionUpdatedAt ? b.reflectionValue : a.reflectionValue,
                Math.max(a.reflectionUpdatedAt, b.reflectionUpdatedAt));
    }
}
