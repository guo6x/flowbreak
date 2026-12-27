package com.flowbreak.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import com.getcapacitor.JSObject;

/**
 * 负责休息完成和解锁逻辑的高风险协调器。
 *
 * 必须保持原有操作顺序：
 * 1. 先检查已经成功提交的重试（GRACE + expectedSessionId 匹配 completedRestSessionId）
 * 2. 再验证 RESTING/sessionId/休息时长
 * 3. Room 按休息会话去重，完成事件、每日次数和积分在同一事务中提交
 * 4. 兼容旧版本已写入的 dbRestRecordedSessionId
 * 5. 提交 SharedPreferences 的 GRACE 状态（commit）
 * 6. commit 失败必须报错
 * 7. Service 刷新失败不能让已经成功的完成操作回滚
 * 8. 返回原有 graceUntil、points、streak、achievement
 *
 * 不持有 Activity，不调用 PluginCall。
 * Service 刷新由调用方在 commit 成功后执行（允许失败）。
 */
public final class NativeFlowRestCoordinator {

    private final Context context;

    public NativeFlowRestCoordinator(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * 规范化 activity 值。eye/stretch/breathe 保持原值，非法值回退到 breathe。
     */
    public static String normalizeActivity(String requested) {
        if ("eye".equals(requested) || "stretch".equals(requested)
                || "breathe".equals(requested)) {
            return requested;
        }
        return "breathe";
    }

    /**
     * 完成休息并解锁。返回包含 graceUntil、points、streak、achievement 的 JSObject。
     *
     * 失败场景：
     * - 休息尚未完成：抛出 RestPendingException（前端文案"休息尚未完成，请继续完成本次引导。"）
     * - 保存休息记录失败：抛出 Exception（前端文案"保存休息记录失败"）
     *
     * Service 刷新由调用方执行，本方法只返回是否需要刷新的标记。
     */
    public Result complete(
            SharedPreferences prefs,
            String requestedActivity,
            long expectedSessionId
    ) {
        return settle(prefs, normalizeActivity(requestedActivity), expectedSessionId);
    }

    // A restarted monitor has no trustworthy record of the selected exercise.
    Result completeRecovered(SharedPreferences prefs, long expectedSessionId) {
        return settle(prefs, "recovered", expectedSessionId);
    }

    private Result settle(SharedPreferences prefs, String activity, long expectedSessionId) {
        synchronized (RestSessionClock.LOCK) {
            synchronized (RestBeginRequestTokenStore.LOCK) {
                return completeUnderClockLock(prefs, activity, expectedSessionId);
            }
        }
    }

    private Result completeUnderClockLock(
            SharedPreferences prefs,
            String activity,
            long expectedSessionId
    ) {
        FlowDao dao = FlowDatabase.get(context).flowDao();
        long now = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtime();
        int currentBootCount = RestSessionClock.currentBootCount(context);
        long activeSessionId = prefs.getLong(
                FlowForegroundService.PREF_REST_SESSION_ID, 0L
        );
        String activeBeginRequestToken = prefs.getString(
                FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
        );
        String sessionBeginRequestToken = prefs.getString(
                FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN, ""
        );
        String state = prefs.getString(
                "blockState", BlockStateMachine.State.IDLE.name()
        );

        // A retry after a successful native commit must be idempotent:
        // expectedSessionId comes from the service only after its history gate accepts it.
        if (BlockStateMachine.State.GRACE.name().equals(state)
                && expectedSessionId > 0L
                && expectedSessionId == prefs.getLong(
                        FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, -1L
                )) {
            ProgressEntity existing = dao.getProgress();
            JSObject result = new JSObject();
            long grantedUntil = prefs.getLong(FlowForegroundService.PREF_COMPLETED_REST_GRACE_UNTIL,
                    prefs.getLong("graceUntil", 0L));
            AccessWindowClock access = AccessWindowClock.read(
                    prefs, grantedUntil, now, nowElapsed, currentBootCount);
            result.put("graceUntil", access != null && access.restId == expectedSessionId
                    ? access.wallEnd(grantedUntil, now, nowElapsed) : 0L);
            result.put("points", existing == null ? 0 : existing.points);
            result.put("streak", existing == null ? 0 : existing.streak);
            result.put("achievement", "");
            return new Result(result, false);
        }

        // Legacy REST sessions did not bind the target set used by the
        // completion-history gate. Never let a direct coordinator caller
        // convert one of those sessions into GRACE without that evidence.
        if (FlowServiceStateStore.readRestTargets(prefs, expectedSessionId) == null) {
            throw new RestPendingException();
        }

        long startedAt = prefs.getLong(
                FlowForegroundService.PREF_REST_STARTED_AT, 0L
        );
        long startedAtElapsed = prefs.getLong(
                FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT, 0L
        );
        int startedBootCount = prefs.getInt(
                FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT, -1
        );
        long requiredMs = prefs.getLong(
                FlowForegroundService.PREF_REST_REQUIRED_MS, 0L
        );
        if (!BlockStateMachine.State.RESTING.name().equals(state)
                || expectedSessionId <= 0L
                || activeSessionId != expectedSessionId
                || FlowServiceStateStore.isAutomaticRestCancellationPending(prefs, expectedSessionId)
                || !RestSessionClock.isValid(
                        expectedSessionId,
                        prefs.getLong(
                                FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID, 0L
                        ),
                        startedAt,
                        startedAtElapsed,
                        startedBootCount,
                        now,
                        nowElapsed,
                        currentBootCount
                )
                || !RestSessionValidator.isComplete(
                        startedAtElapsed, requiredMs, nowElapsed
                )) {
            throw new RestPendingException();
        }

        long sessionId = expectedSessionId;
        long duration = requiredMs / 1000L;
        // Older versions recorded a completion outside a database transaction.
        // The unique event key also covers a process dying before the prefs commit.
        boolean alreadyRecorded = sessionId == prefs.getLong("dbRestRecordedSessionId", 0L);
        java.util.Calendar previousDay = java.util.Calendar.getInstance();
        previousDay.setTimeInMillis(now);
        previousDay.add(java.util.Calendar.DAY_OF_YEAR, -1);
        boolean firstRest = !alreadyRecorded && dao.recordCompletedRestOnce(
                new FlowEventEntity(now, "rest_complete", "", activity, duration, "",
                        "rest:" + sessionId + ":complete"),
                NativeFlowStatisticsService.day(now),
                NativeFlowStatisticsService.day(previousDay.getTimeInMillis())
        );
        ProgressEntity progress = dao.getProgress();
        if (progress == null) progress = new ProgressEntity(0, 0, "", "[]");
        long graceUntil = now + FlowServiceStateStore.GRACE_MS;
        SharedPreferences.Editor editor = prefs.edit()
                .putLong("dbRestRecordedSessionId", sessionId)
                .putString("blockState", BlockStateMachine.State.GRACE.name())
                .putLong("sessionMs", 0)
                .putLong("leftTargetsAt", 0L)
                .putLong("checkpointWallMs", now)
                .putLong("checkpointElapsedMs", nowElapsed)
                .putBoolean("checkpointTargetActive", false)
                .putBoolean("checkpointInteractionAvailable", false)
                .putString("checkpointForegroundPackage", "")
                .putLong("graceUntil", graceUntil)
                .putString("blockedPackage", "")
                .remove(FlowForegroundService.PREF_REST_STARTED_AT)
                .remove(FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT)
                .remove(FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT)
                .remove(FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID)
                .remove(FlowForegroundService.PREF_REST_REQUIRED_MS)
                .remove(FlowForegroundService.PREF_REST_SESSION_ID)
                .remove(FlowForegroundService.PREF_REST_START_TARGET_ACTIVE)
                .remove(FlowForegroundService.PREF_REST_START_INTERACTION_AVAILABLE)
                .remove(FlowForegroundService.PREF_REST_START_FOREGROUND_PACKAGE)
                .remove(FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN)
                .remove(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN)
                .remove(FlowForegroundService.PREF_REST_TARGET_APPS)
                .remove(FlowForegroundService.PREF_REST_TARGET_SESSION_ID)
                .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING)
                .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID)
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, sessionId)
                .putLong(FlowForegroundService.PREF_COMPLETED_REST_GRACE_UNTIL, graceUntil)
                .putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, sessionId)
                .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, now)
                .putLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, 0L)
                .putLong(FlowForegroundService.PREF_PULLBACK_LEFT_AT, 0L)
                .putBoolean(FlowForegroundService.PREF_PULLBACK_SAW_TARGET, false)
                .putBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED, false)
                .putBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, false)
                .putBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS, false)
                ;
        new AccessWindowClock(nowElapsed, currentBootCount, FlowServiceStateStore.GRACE_MS,
                sessionId).write(editor);
        // A newer BEGIN request may have been persisted while the WebView was
        // remounting. Keep that token alive so its queued command can create a
        // fresh session after this one settles; consume the token that created
        // the completed session.
        if (activeBeginRequestToken != null
                && !activeBeginRequestToken.isEmpty()
                && !activeBeginRequestToken.equals(sessionBeginRequestToken)) {
            editor.putString(
                    FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN,
                    activeBeginRequestToken
            );
        }
        boolean committed = RestStateCommit.commit(prefs, editor);
        if (!committed) throw new IllegalStateException("无法保存解锁状态");
        JSObject result = new JSObject();
        result.put("graceUntil", graceUntil);
        result.put("points", progress.points);
        result.put("streak", progress.streak);
        result.put("achievement", firstRest ? "health_guardian" : "");
        return new Result(result, true);
    }

    /**
     * 紧急解锁。返回 allowed/graceUntil/remainingToday 字段。
     * allowed=true 时 graceUntil = now + 5min，需要调用方发送 ACTION_EMERGENCY
     * 并随后写入 emergency_unlock 日志。
     *
     * 本方法只负责判断、解锁和计算 graceUntil，不写 FlowRepository 日志，
     * 以保持重构前"先发 Service action、再写日志"的顺序。
     */
    public JSObject requestEmergencyUnlock(SharedPreferences prefs) {
        boolean isBlocked = BlockStateMachine.State.BLOCKED.name().equals(
                prefs.getString("blockState", BlockStateMachine.State.IDLE.name())
        );
        boolean allowed = isBlocked && EmergencyUnlockManager.tryUnlock(context);
        long graceUntil = 0;
        if (allowed) {
            graceUntil = System.currentTimeMillis() + 5 * 60_000L;
        }
        JSObject result = new JSObject();
        result.put("allowed", allowed);
        result.put("graceUntil", graceUntil);
        result.put("remainingToday", EmergencyUnlockManager.remainingToday(context));
        return result;
    }

    /** 休息尚未完成时抛出。调用方映射到原中文文案。 */
    public static final class RestPendingException extends RuntimeException {
        public RestPendingException() { super("休息尚未完成"); }
    }

    /** complete() 返回值。needServiceRefresh 表示是否需要调用方发送 ACTION_COMPLETE_REST。 */
    public static final class Result {
        public final JSObject response;
        public final boolean needServiceRefresh;

        public Result(JSObject response, boolean needServiceRefresh) {
            this.response = response;
            this.needServiceRefresh = needServiceRefresh;
        }
    }
}
