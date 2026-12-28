package com.flowbreak.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * FlowForegroundService 的配置加载、状态持久化、心跳节流和数据清除状态。
 *
 * 从 FlowForegroundService 抽取，保持原有 SharedPreferences 语义：
 *
 * - loadConfig: 读取 targetApps/limitMinutes/monitoringEnabled/restDuration/allowEmergencyUnlock
 * - loadMachineSnapshot: 读取 machine 构造参数和绑定到 restSessionId 的 RESTING 目标快照
 * - persist: 一次 Editor 写入 machine 字段 + pullback 字段，使用 apply()
 * - commitRestCancellation: 原子持久化取消后的 machine/checkpoint 并移除 REST session
 * - clearActiveRestSession: 移除 REST 会话及其 session-bound target snapshot
 * - clearPullbackSession: 移除全部 pullback 字段
 * - writeHeartbeatIfDue: 30 秒节流，key=serviceHeartbeatAt，apply()
 * - isDataErasing: 读取 dataErasing
 *
 * 不持有 Service 或 Activity，仅持有 application Context。
 */
public final class FlowServiceStateStore {
    public static final String PREFS = "FlowBreakPrefs";
    static final String PREF_INTERRUPTION_NOTICE_SEEN = "interruptionNoticeSeenId";
    public static final long GRACE_MS = 10 * 60_000L;
    public static final long EMERGENCY_GRACE_MS = 5 * 60_000L;

    /** Minimal persisted monitor checkpoint used to reconcile long callbacks. */
    public static final class Checkpoint {
        public final long wallMs;
        public final long elapsedMs;
        public final boolean targetActive;
        public final boolean interactionAvailable;
        public final String foregroundPackage;

        public Checkpoint(
                long wallMs,
                long elapsedMs,
                boolean targetActive,
                boolean interactionAvailable,
                String foregroundPackage
        ) {
            this.wallMs = wallMs;
            this.elapsedMs = elapsedMs;
            this.targetActive = targetActive;
            this.interactionAvailable = interactionAvailable;
            this.foregroundPackage = foregroundPackage == null ? "" : foregroundPackage;
        }
    }

    /** 应用配置快照。 */
    public static final class Config {
        public final Set<String> targetApps;
        public final int limitMinutes;
        public final boolean monitoringEnabled;
        public final int restDurationSeconds;
        public final boolean allowEmergencyUnlock;

        public Config(
                Set<String> targetApps,
                int limitMinutes,
                boolean monitoringEnabled,
                int restDurationSeconds,
                boolean allowEmergencyUnlock
        ) {
            this.targetApps = targetApps;
            this.limitMinutes = limitMinutes;
            this.monitoringEnabled = monitoringEnabled;
            this.restDurationSeconds = restDurationSeconds;
            this.allowEmergencyUnlock = allowEmergencyUnlock;
        }
    }

    /** machine 构造参数和 RESTING 恢复所需字段；restTargetApps 为 null 表示没有有效快照。 */
    public static final class MachineSnapshot {
        public final BlockStateMachine.State persistedState;
        public final long sessionMs;
        public final long graceUntil;
        public final long leftTargetsAt;
        public final String blockedPackage;
        public final long restStartedAt;
        public final long restStartedElapsedAt;
        public final int restStartedBootCount;
        public final long restRequiredMs;
        public final long restSessionId;
        public final boolean restStartTargetActive;
        public final boolean restStartInteractionAvailable;
        public final String restStartForegroundPackage;
        /** Null means this persisted REST session predates or lacks its target snapshot. */
        public final Set<String> restTargetApps;
        public final long checkpointWallMs;
        public final long checkpointElapsedMs;
        public final boolean checkpointTargetActive;
        public final boolean checkpointInteractionAvailable;
        public final String checkpointForegroundPackage;

        public MachineSnapshot(
                BlockStateMachine.State persistedState,
                long sessionMs,
                long graceUntil,
                long leftTargetsAt,
                String blockedPackage,
                long restStartedAt,
                long restRequiredMs,
                long restSessionId
        ) {
            this(
                    persistedState,
                    sessionMs,
                    graceUntil,
                    leftTargetsAt,
                    blockedPackage,
                    restStartedAt,
                    restRequiredMs,
                    restSessionId,
                    false,
                    false,
                    "",
                    0L,
                    0L,
                    false,
                    false,
                    ""
            );
        }

        public MachineSnapshot(
                BlockStateMachine.State persistedState,
                long sessionMs,
                long graceUntil,
                long leftTargetsAt,
                String blockedPackage,
                long restStartedAt,
                long restRequiredMs,
                long restSessionId,
                long checkpointWallMs,
                long checkpointElapsedMs,
                boolean checkpointTargetActive,
                boolean checkpointInteractionAvailable,
                String checkpointForegroundPackage
        ) {
            this(
                    persistedState,
                    sessionMs,
                    graceUntil,
                    leftTargetsAt,
                    blockedPackage,
                    restStartedAt,
                    restRequiredMs,
                    restSessionId,
                    false,
                    false,
                    "",
                    checkpointWallMs,
                    checkpointElapsedMs,
                    checkpointTargetActive,
                    checkpointInteractionAvailable,
                    checkpointForegroundPackage
            );
        }

        public MachineSnapshot(
                BlockStateMachine.State persistedState,
                long sessionMs,
                long graceUntil,
                long leftTargetsAt,
                String blockedPackage,
                long restStartedAt,
                long restRequiredMs,
                long restSessionId,
                boolean restStartTargetActive,
                boolean restStartInteractionAvailable,
                String restStartForegroundPackage,
                long checkpointWallMs,
                long checkpointElapsedMs,
                boolean checkpointTargetActive,
                boolean checkpointInteractionAvailable,
                String checkpointForegroundPackage
        ) {
            this(
                    persistedState,
                    sessionMs,
                    graceUntil,
                    leftTargetsAt,
                    blockedPackage,
                    restStartedAt,
                    restRequiredMs,
                    restSessionId,
                    restStartTargetActive,
                    restStartInteractionAvailable,
                    restStartForegroundPackage,
                    checkpointWallMs,
                    checkpointElapsedMs,
                    checkpointTargetActive,
                    checkpointInteractionAvailable,
                    checkpointForegroundPackage,
                    null
            );
        }

        public MachineSnapshot(
                BlockStateMachine.State persistedState,
                long sessionMs,
                long graceUntil,
                long leftTargetsAt,
                String blockedPackage,
                long restStartedAt,
                long restRequiredMs,
                long restSessionId,
                boolean restStartTargetActive,
                boolean restStartInteractionAvailable,
                String restStartForegroundPackage,
                long checkpointWallMs,
                long checkpointElapsedMs,
                boolean checkpointTargetActive,
                boolean checkpointInteractionAvailable,
                String checkpointForegroundPackage,
                Set<String> restTargetApps
        ) {
            this(
                    persistedState,
                    sessionMs,
                    graceUntil,
                    leftTargetsAt,
                    blockedPackage,
                    restStartedAt,
                    restRequiredMs,
                    restSessionId,
                    restStartTargetActive,
                    restStartInteractionAvailable,
                    restStartForegroundPackage,
                    checkpointWallMs,
                    checkpointElapsedMs,
                    checkpointTargetActive,
                    checkpointInteractionAvailable,
                    checkpointForegroundPackage,
                    restStartedAt,
                    0,
                    restTargetApps
            );
        }

        public MachineSnapshot(
                BlockStateMachine.State persistedState,
                long sessionMs,
                long graceUntil,
                long leftTargetsAt,
                String blockedPackage,
                long restStartedAt,
                long restRequiredMs,
                long restSessionId,
                boolean restStartTargetActive,
                boolean restStartInteractionAvailable,
                String restStartForegroundPackage,
                long checkpointWallMs,
                long checkpointElapsedMs,
                boolean checkpointTargetActive,
                boolean checkpointInteractionAvailable,
                String checkpointForegroundPackage,
                long restStartedElapsedAt,
                int restStartedBootCount,
                Set<String> restTargetApps
        ) {
            this.persistedState = persistedState;
            this.sessionMs = sessionMs;
            this.graceUntil = graceUntil;
            this.leftTargetsAt = leftTargetsAt;
            this.blockedPackage = blockedPackage;
            this.restStartedAt = restStartedAt;
            this.restStartedElapsedAt = restStartedElapsedAt;
            this.restStartedBootCount = restStartedBootCount;
            this.restRequiredMs = restRequiredMs;
            this.restSessionId = restSessionId;
            this.restStartTargetActive = restStartTargetActive;
            this.restStartInteractionAvailable = restStartInteractionAvailable;
            this.restStartForegroundPackage = restStartForegroundPackage == null
                    ? ""
                    : restStartForegroundPackage;
            this.restTargetApps = restTargetApps == null
                    ? null
                    : Collections.unmodifiableSet(new HashSet<>(restTargetApps));
            this.checkpointWallMs = checkpointWallMs;
            this.checkpointElapsedMs = checkpointElapsedMs;
            this.checkpointTargetActive = checkpointTargetActive;
            this.checkpointInteractionAvailable = checkpointInteractionAvailable;
            this.checkpointForegroundPackage = checkpointForegroundPackage == null
                    ? ""
                    : checkpointForegroundPackage;
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private long lastHeartbeatWrittenAt;

    public FlowServiceStateStore(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 直接暴露 prefs，供 Service 中仍需直接读取的少量字段使用。 */
    public SharedPreferences preferences() {
        return prefs;
    }

    /** 读取应用配置。limitMinutes 最少 1。 */
    public Config loadConfig() {
        return new Config(
                PreferenceUtils.getMigratedTargetApps(prefs),
                Math.max(1, prefs.getInt("limitMinutes", 25)),
                prefs.getBoolean("monitoringEnabled", true),
                prefs.getInt("restDuration", 180),
                prefs.getBoolean("allowEmergencyUnlock", true)
        );
    }

    /** An explicitly empty set is valid. Missing, malformed and stale snapshots are not. */
    static Set<String> readRestTargets(SharedPreferences prefs, long sessionId) {
        if (sessionId <= 0L) return null;
        java.util.Map<String, ?> snapshot = prefs.getAll();
        if (!Long.valueOf(sessionId).equals(snapshot.get(
                FlowForegroundService.PREF_REST_TARGET_SESSION_ID))) return null;
        Object raw = snapshot.get(FlowForegroundService.PREF_REST_TARGET_APPS);
        if (!(raw instanceof Set<?>)) return null;
        Set<String> targets = new HashSet<>();
        for (Object item : (Set<?>) raw) {
            if (!(item instanceof String) || ((String) item).trim().isEmpty()) return null;
            targets.add((String) item);
        }
        return targets;
    }

    /**
     * 读取 machine 构造参数和 RESTING 恢复字段。
     * 非法 blockState 值回退为 IDLE。
     */
    public MachineSnapshot loadMachineSnapshot() {
        BlockStateMachine.State state;
        try {
            state = BlockStateMachine.State.valueOf(
                    prefs.getString("blockState", BlockStateMachine.State.IDLE.name())
            );
        } catch (Exception ignored) {
            state = BlockStateMachine.State.IDLE;
        }
        long restSessionId = prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L);
        Set<String> restTargetApps = readRestTargets(prefs, restSessionId);
        return new MachineSnapshot(
                state,
                prefs.getLong("sessionMs", 0L),
                prefs.getLong("graceUntil", 0L),
                prefs.getLong("leftTargetsAt", 0L),
                prefs.getString("blockedPackage", ""),
                prefs.getLong(FlowForegroundService.PREF_REST_STARTED_AT, 0L),
                prefs.getLong(FlowForegroundService.PREF_REST_REQUIRED_MS, 0L),
                restSessionId,
                prefs.getBoolean(FlowForegroundService.PREF_REST_START_TARGET_ACTIVE, false),
                prefs.getBoolean(FlowForegroundService.PREF_REST_START_INTERACTION_AVAILABLE, false),
                prefs.getString(FlowForegroundService.PREF_REST_START_FOREGROUND_PACKAGE, ""),
                prefs.getLong("checkpointWallMs", 0L),
                prefs.getLong("checkpointElapsedMs", 0L),
                prefs.getBoolean("checkpointTargetActive", false),
                prefs.getBoolean("checkpointInteractionAvailable", false),
                prefs.getString("checkpointForegroundPackage", ""),
                prefs.getLong(FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT, 0L),
                prefs.getInt(FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT, -1),
                restTargetApps
        );
    }

    /** Writes the monitor snapshot without changing the last committed usage. */
    public void persist(
            BlockStateMachine machine,
            PullbackSessionCoordinator.Snapshot pullback
    ) {
        persist(machine, pullback, null);
    }

    /** Persists machine, pullback and the latest monitor checkpoint together. */
    public void persist(
            BlockStateMachine machine,
            PullbackSessionCoordinator.Snapshot pullback,
            Checkpoint checkpoint
    ) {
        persistCheckpoint(machine, pullback, checkpoint, null);
    }

    boolean persistCheckpoint(
            BlockStateMachine machine,
            PullbackSessionCoordinator.Snapshot pullback,
            Checkpoint checkpoint,
            Set<String> usage
    ) {
        synchronized (RestSessionClock.LOCK) {
            if (isDataErasing()) return false;
            SharedPreferences.Editor editor = prefs.edit()
                    .putString("blockState", machine.getState().name())
                    .putLong("sessionMs", machine.getSessionMs())
                    .putLong("graceUntil", machine.getGraceUntil())
                    .putLong("leftTargetsAt", machine.getLeftTargetsAt())
                    .putString("blockedPackage", machine.getBlockedPackage());
            if (machine.accessClock() != null) machine.accessClock().write(editor);
            else AccessWindowClock.clear(editor);
            if (checkpoint != null) {
                editor.putLong("checkpointWallMs", checkpoint.wallMs)
                        .putLong("checkpointElapsedMs", checkpoint.elapsedMs)
                        .putBoolean("checkpointTargetActive", checkpoint.targetActive)
                        .putBoolean("checkpointInteractionAvailable", checkpoint.interactionAvailable)
                        .putString("checkpointForegroundPackage", checkpoint.foregroundPackage);
            }
            if (pullback != null && pullback.present) {
                editor.putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, pullback.sessionId)
                        .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, pullback.startedAt)
                        .putLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, pullback.targetMs)
                        .putLong(FlowForegroundService.PREF_PULLBACK_LEFT_AT, pullback.leftTargetsAt)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SAW_TARGET, pullback.sawTarget)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED, pullback.returnReported)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, pullback.resolved)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS, pullback.success);
            }
            if (usage != null) {
                // Both cursors must be durable before advancing the Room usage floor.
                return RestStateCommit.commitCheckpoint(prefs, editor.putStringSet(UsageCheckpoint.KEY, usage));
            }
            editor.apply();
            return true;
        }
    }

    /**
     * 自动完成 RESTING -> GRACE 的同步持久化。
     * 使用 commit()，关键状态在服务被杀恢复时不能丢失。
     * 当前会话已确认需要取消时，拒绝进入解锁窗口。
     */
    public boolean persistAutoCompletedRest(
            long graceUntil,
            long restSessionId,
            long nowWallMs,
            long nowElapsedMs,
            int currentBootCount
    ) {
        synchronized (RestSessionClock.LOCK) {
          synchronized (RestBeginRequestTokenStore.LOCK) {
            long startedAt = prefs.getLong(FlowForegroundService.PREF_REST_STARTED_AT, 0L);
            long startedAtElapsed = prefs.getLong(
                    FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT, 0L
            );
            long requiredMs = prefs.getLong(FlowForegroundService.PREF_REST_REQUIRED_MS, 0L);
            int startedBootCount = prefs.getInt(
                    FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT, -1
            );
            if (restSessionId <= 0L
                    || isAutomaticRestCancellationPending(prefs, restSessionId)
                    || !BlockStateMachine.State.RESTING.name().equals(
                            prefs.getString("blockState", BlockStateMachine.State.IDLE.name()))
                    || prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L)
                            != restSessionId
                    || readRestTargets(prefs, restSessionId) == null
                    || !RestSessionClock.isValid(
                            restSessionId,
                            prefs.getLong(
                                    FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID,
                                    0L
                            ),
                            startedAt,
                            startedAtElapsed,
                            startedBootCount,
                            nowWallMs,
                            nowElapsedMs,
                            currentBootCount
                    )
                    || !RestSessionValidator.isComplete(
                            startedAtElapsed, requiredMs, nowElapsedMs
                    )) {
                return false;
            }
            String activeBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
            );
            String sessionBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN, ""
            );
            SharedPreferences.Editor editor = prefs.edit()
                    .putString("blockState", BlockStateMachine.State.GRACE.name())
                    .putLong("sessionMs", 0L)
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
                    .remove(FlowForegroundService.PREF_REST_TARGET_APPS)
                    .remove(FlowForegroundService.PREF_REST_TARGET_SESSION_ID)
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING)
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID)
                    .putLong(FlowForegroundService.PREF_COMPLETED_REST_SESSION_ID, restSessionId)
                    .putLong(FlowForegroundService.PREF_COMPLETED_REST_GRACE_UNTIL, graceUntil);
            new AccessWindowClock(nowElapsedMs, currentBootCount,
                    graceUntil - nowWallMs, restSessionId).write(editor);
            preserveQueuedBeginToken(editor, activeBeginRequestToken, sessionBeginRequestToken);
            return RestStateCommit.commit(prefs, editor);
          }
        }
    }

    /**
     * Atomically commits a token-bound REST cancellation and clears its active session fields.
     * The monitor remains the sole state-machine owner; this synchronized preference transaction
     * prevents a stale cancellation from clearing a newer session and makes the state transition
     * durable before the service publishes it in memory.
     */
    public boolean commitRestCancellation(
            long expectedRestSessionId,
            String expectedBeginRequestToken,
            BlockStateMachine.State resultingState,
            long sessionMs,
            long graceUntil,
            long leftTargetsAt,
            String blockedPackage,
            PullbackSessionCoordinator.Snapshot pullback,
            Checkpoint checkpoint
    ) {
        return commitRestCancellation(
                expectedRestSessionId,
                expectedBeginRequestToken,
                "",
                resultingState,
                sessionMs,
                graceUntil,
                leftTargetsAt,
                blockedPackage,
                pullback,
                checkpoint
        );
    }

    /** Atomically cancel while optionally retaining a newly queued BEGIN token. */
    public boolean commitRestCancellation(
            long expectedRestSessionId,
            String expectedBeginRequestToken,
            String nextBeginRequestToken,
            BlockStateMachine.State resultingState,
            long sessionMs,
            long graceUntil,
            long leftTargetsAt,
            String blockedPackage,
            PullbackSessionCoordinator.Snapshot pullback,
            Checkpoint checkpoint
    ) {
        if (resultingState == null) return false;
        synchronized (RestSessionClock.LOCK) {
          synchronized (RestBeginRequestTokenStore.LOCK) {
            long activeRestSessionId = prefs.getLong(
                    FlowForegroundService.PREF_REST_SESSION_ID,
                    0L
            );
            String activeBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN,
                    ""
            );
            if (!BlockStateMachine.State.RESTING.name().equals(
                            prefs.getString("blockState", BlockStateMachine.State.IDLE.name()))
                    || !RestCancellationGate.shouldCancel(
                            BlockStateMachine.State.RESTING,
                            expectedRestSessionId,
                            activeRestSessionId,
                            expectedBeginRequestToken,
                            activeBeginRequestToken
                    )) {
                return false;
            }

            SharedPreferences.Editor editor = prefs.edit()
                    .putString("blockState", resultingState.name())
                    .putLong("sessionMs", sessionMs)
                    .putLong("graceUntil", graceUntil)
                    .putLong("leftTargetsAt", leftTargetsAt)
                    .putString("blockedPackage", blockedPackage == null ? "" : blockedPackage)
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
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID);
            if (checkpoint != null) {
                editor.putLong("checkpointWallMs", checkpoint.wallMs)
                        .putLong("checkpointElapsedMs", checkpoint.elapsedMs)
                        .putBoolean("checkpointTargetActive", checkpoint.targetActive)
                        .putBoolean("checkpointInteractionAvailable",
                                checkpoint.interactionAvailable)
                        .putString("checkpointForegroundPackage", checkpoint.foregroundPackage);
            }
            if (pullback != null && pullback.present) {
                editor.putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, pullback.sessionId)
                        .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, pullback.startedAt)
                        .putLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, pullback.targetMs)
                        .putLong(FlowForegroundService.PREF_PULLBACK_LEFT_AT, pullback.leftTargetsAt)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SAW_TARGET,
                                pullback.sawTarget)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED,
                                pullback.returnReported)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, pullback.resolved)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS, pullback.success);
            }
            if (nextBeginRequestToken != null && !nextBeginRequestToken.isEmpty()) {
                if (!nextBeginRequestToken.equals(activeBeginRequestToken)) return false;
                editor.putString(
                        FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN,
                        nextBeginRequestToken
                );
            }
            return RestStateCommit.commit(prefs, editor);
          }
        }
    }

    /**
     * Invalid REST clocks may be cleared without a user CANCEL token, but only
     * while the same persisted session remains RESTING and its current clock
     * evidence is still invalid. This is the fail-closed recovery path for old
     * sessions without monotonic anchors and for TIME_SET changes.
     */
    public boolean commitInvalidRestCancellation(
            long expectedRestSessionId,
            String expectedActiveBeginRequestToken,
            String nextBeginRequestToken,
            BlockStateMachine.State resultingState,
            long sessionMs,
            long graceUntil,
            long leftTargetsAt,
            String blockedPackage,
            PullbackSessionCoordinator.Snapshot pullback,
            Checkpoint checkpoint,
            long nowWallMs,
            long nowElapsedMs,
            int currentBootCount
    ) {
        if (resultingState == null) return false;
        synchronized (RestSessionClock.LOCK) {
          synchronized (RestBeginRequestTokenStore.LOCK) {
            long activeRestSessionId = prefs.getLong(
                    FlowForegroundService.PREF_REST_SESSION_ID, 0L
            );
            String activeBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
            );
            long startedAt = prefs.getLong(FlowForegroundService.PREF_REST_STARTED_AT, 0L);
            long startedAtElapsed = prefs.getLong(
                    FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT, 0L
            );
            int startedBootCount = prefs.getInt(
                    FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT, -1
            );
            long invalidatedSessionId = prefs.getLong(
                    FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID, 0L
            );
            if (!BlockStateMachine.State.RESTING.name().equals(
                            prefs.getString("blockState", BlockStateMachine.State.IDLE.name()))
                    || expectedRestSessionId != activeRestSessionId
                    || !safeToken(expectedActiveBeginRequestToken).equals(
                            activeBeginRequestToken
                    )
                    || RestSessionClock.isValid(
                            activeRestSessionId,
                            invalidatedSessionId,
                            startedAt,
                            startedAtElapsed,
                            startedBootCount,
                            nowWallMs,
                            nowElapsedMs,
                            currentBootCount
                    )) {
                return false;
            }

            SharedPreferences.Editor editor = prefs.edit()
                    .putString("blockState", resultingState.name())
                    .putLong("sessionMs", sessionMs)
                    .putLong("graceUntil", graceUntil)
                    .putLong("leftTargetsAt", leftTargetsAt)
                    .putString("blockedPackage", blockedPackage == null ? "" : blockedPackage)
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
                    .remove(FlowForegroundService.PREF_REST_TARGET_APPS)
                    .remove(FlowForegroundService.PREF_REST_TARGET_SESSION_ID)
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING)
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID);
            if (nextBeginRequestToken != null && !nextBeginRequestToken.isEmpty()) {
                if (!nextBeginRequestToken.equals(activeBeginRequestToken)) return false;
                editor.putString(
                        FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN,
                        nextBeginRequestToken
                );
            } else {
                editor.remove(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN);
            }
            if (checkpoint != null) {
                editor.putLong("checkpointWallMs", checkpoint.wallMs)
                        .putLong("checkpointElapsedMs", checkpoint.elapsedMs)
                        .putBoolean("checkpointTargetActive", checkpoint.targetActive)
                        .putBoolean("checkpointInteractionAvailable",
                                checkpoint.interactionAvailable)
                        .putString("checkpointForegroundPackage", checkpoint.foregroundPackage);
            }
            if (pullback != null && pullback.present) {
                editor.putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, pullback.sessionId)
                        .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, pullback.startedAt)
                        .putLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, pullback.targetMs)
                        .putLong(FlowForegroundService.PREF_PULLBACK_LEFT_AT, pullback.leftTargetsAt)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SAW_TARGET,
                                pullback.sawTarget)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED,
                                pullback.returnReported)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED,
                                pullback.resolved)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS,
                                pullback.success);
            }
            return RestStateCommit.commit(prefs, editor);
          }
        }
    }

    /**
     * Atomically records an automatic REST cancellation (for example a
     * verified cheat timeline) while preserving a newer BEGIN request.
     * Unlike a user CANCEL this path also supports legacy sessions that have
     * no BEGIN token, but it remains bound to the active REST session.
     */
    public boolean commitAutomaticRestCancellation(
            long expectedRestSessionId,
            String expectedActiveBeginRequestToken,
            String nextBeginRequestToken,
            BlockStateMachine.State resultingState,
            long sessionMs,
            long graceUntil,
            long leftTargetsAt,
            String blockedPackage,
            PullbackSessionCoordinator.Snapshot pullback,
            Checkpoint checkpoint
    ) {
        if (resultingState == null) return false;
        synchronized (RestSessionClock.LOCK) {
          synchronized (RestBeginRequestTokenStore.LOCK) {
            long activeRestSessionId = prefs.getLong(
                    FlowForegroundService.PREF_REST_SESSION_ID, 0L
            );
            String activeBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
            );
            if (!BlockStateMachine.State.RESTING.name().equals(
                            prefs.getString("blockState", BlockStateMachine.State.IDLE.name()))
                    || expectedRestSessionId <= 0L
                    || expectedRestSessionId != activeRestSessionId
                    || !safeToken(expectedActiveBeginRequestToken).equals(
                            activeBeginRequestToken
                    )) {
                return false;
            }

            SharedPreferences.Editor editor = prefs.edit()
                    .putLong(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID, expectedRestSessionId)
                    .putLong(FlowForegroundService.PREF_INTERRUPTED_REST_AT,
                            checkpoint == null ? 0L : checkpoint.wallMs)
                    .putString("blockState", resultingState.name())
                    .putLong("sessionMs", sessionMs)
                    .putLong("graceUntil", graceUntil)
                    .putLong("leftTargetsAt", leftTargetsAt)
                    .putString("blockedPackage", blockedPackage == null ? "" : blockedPackage)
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
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID);
            if (nextBeginRequestToken != null && !nextBeginRequestToken.isEmpty()) {
                if (!nextBeginRequestToken.equals(activeBeginRequestToken)) return false;
                editor.putString(
                        FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN,
                        nextBeginRequestToken
                );
            }
            if (checkpoint != null) {
                editor.putLong("checkpointWallMs", checkpoint.wallMs)
                        .putLong("checkpointElapsedMs", checkpoint.elapsedMs)
                        .putBoolean("checkpointTargetActive", checkpoint.targetActive)
                        .putBoolean("checkpointInteractionAvailable",
                                checkpoint.interactionAvailable)
                        .putString("checkpointForegroundPackage", checkpoint.foregroundPackage);
            }
            if (pullback != null && pullback.present) {
                editor.putLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, pullback.sessionId)
                        .putLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, pullback.startedAt)
                        .putLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, pullback.targetMs)
                        .putLong(FlowForegroundService.PREF_PULLBACK_LEFT_AT, pullback.leftTargetsAt)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SAW_TARGET,
                                pullback.sawTarget)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED,
                                pullback.returnReported)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED,
                                pullback.resolved)
                        .putBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS,
                                pullback.success);
            }
            return RestStateCommit.commit(prefs, editor);
          }
        }
    }

    /**
     * Durably records that a verified REST-cheat cancellation is pending. The
     * marker is intentionally written before the state transition so a process
     * death between the two commits still recovers fail-closed.
     */
    public boolean markAutomaticRestCancellationPending(
            long expectedRestSessionId,
            String expectedActiveBeginRequestToken
    ) {
        synchronized (RestSessionClock.LOCK) {
          synchronized (RestBeginRequestTokenStore.LOCK) {
            long activeRestSessionId = prefs.getLong(
                    FlowForegroundService.PREF_REST_SESSION_ID, 0L
            );
            String activeBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
            );
            if (!BlockStateMachine.State.RESTING.name().equals(
                            prefs.getString("blockState", BlockStateMachine.State.IDLE.name()))
                    || expectedRestSessionId <= 0L
                    || expectedRestSessionId != activeRestSessionId
                    || !safeToken(expectedActiveBeginRequestToken).equals(
                            activeBeginRequestToken
                    )) {
                return false;
            }
            return prefs.edit()
                    .putBoolean(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, true)
                    .putLong(
                            FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID,
                            expectedRestSessionId
                    )
                    .commit();
          }
        }
    }

    static boolean isAutomaticRestCancellationPending(SharedPreferences preferences, long sessionId) {
        return sessionId > 0L
                && preferences.getBoolean(
                        FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING, false)
                && preferences.getLong(
                        FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID, 0L)
                        == sessionId;
    }

    private static String safeToken(String token) {
        return token == null ? "" : token;
    }

    /** 写入 beginRest 的 session 字段；未传目标快照时恢复必须 fail-closed。 */
    public void persistBeginRest(long startedAt, long requiredMs, long sessionId) {
        persistBeginRest(startedAt, requiredMs, sessionId, false, false, "", "");
    }

    public boolean persistBeginRest(
            long startedAt,
            long requiredMs,
            long sessionId,
            boolean startTargetActive,
            boolean startInteractionAvailable,
            String startForegroundPackage
    ) {
        return persistBeginRest(
                startedAt,
                requiredMs,
                sessionId,
                startTargetActive,
                startInteractionAvailable,
                startForegroundPackage,
                ""
        );
    }

    /** Writes the REST session and its verified foreground baseline. */
    public boolean persistBeginRest(
            long startedAt,
            long requiredMs,
            long sessionId,
            boolean startTargetActive,
            boolean startInteractionAvailable,
            String startForegroundPackage,
            String beginRequestToken
    ) {
        return persistBeginRest(
                startedAt,
                requiredMs,
                sessionId,
                startTargetActive,
                startInteractionAvailable,
                startForegroundPackage,
                beginRequestToken,
                null
        );
    }

    /** Writes a REST session and the exact target set that governs that session. */
    public boolean persistBeginRest(
            long startedAt,
            long requiredMs,
            long sessionId,
            boolean startTargetActive,
            boolean startInteractionAvailable,
            String startForegroundPackage,
            String beginRequestToken,
            Set<String> restTargetApps
    ) {
        return persistBeginRest(
                startedAt,
                requiredMs,
                sessionId,
                startTargetActive,
                startInteractionAvailable,
                startForegroundPackage,
                beginRequestToken,
                restTargetApps,
                startedAt,
                0
        );
    }

    /** Writes the REST session with wall, monotonic and boot-identity anchors. */
    public boolean persistBeginRest(
            long startedAt,
            long requiredMs,
            long sessionId,
            boolean startTargetActive,
            boolean startInteractionAvailable,
            String startForegroundPackage,
            String beginRequestToken,
            Set<String> restTargetApps,
            long startedAtElapsed,
            int startedBootCount
    ) {
        synchronized (RestSessionClock.LOCK) {
            if (BlockStateMachine.State.RESTING.name().equals(prefs.getString("blockState", ""))
                    && isAutomaticRestCancellationPending(prefs,
                            prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L))) {
                return false;
            }
            SharedPreferences.Editor editor = prefs.edit()
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING)
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID)
                    .remove(FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID)
                    .remove(FlowForegroundService.PREF_INTERRUPTED_REST_AT)
                    .remove(PREF_INTERRUPTION_NOTICE_SEEN)
                    .putString("blockState", BlockStateMachine.State.RESTING.name())
                    .putLong(FlowForegroundService.PREF_REST_STARTED_AT, startedAt)
                    .putLong(FlowForegroundService.PREF_REST_STARTED_ELAPSED_AT, startedAtElapsed)
                    .putInt(FlowForegroundService.PREF_REST_STARTED_BOOT_COUNT, startedBootCount)
                    .putLong(FlowForegroundService.PREF_REST_REQUIRED_MS, requiredMs)
                    .putLong(FlowForegroundService.PREF_REST_SESSION_ID, sessionId)
                    .remove(FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID)
                    .putBoolean(FlowForegroundService.PREF_REST_START_TARGET_ACTIVE, startTargetActive)
                    .putBoolean(FlowForegroundService.PREF_REST_START_INTERACTION_AVAILABLE,
                            startInteractionAvailable)
                    .putString(FlowForegroundService.PREF_REST_START_FOREGROUND_PACKAGE,
                            startForegroundPackage == null ? "" : startForegroundPackage)
                    .remove(FlowForegroundService.PREF_REST_TARGET_APPS)
                    .remove(FlowForegroundService.PREF_REST_TARGET_SESSION_ID);
            if (restTargetApps != null) {
                editor.putStringSet(
                                FlowForegroundService.PREF_REST_TARGET_APPS,
                                new HashSet<>(restTargetApps)
                        )
                        .putLong(FlowForegroundService.PREF_REST_TARGET_SESSION_ID, sessionId);
            }
            String normalizedToken = beginRequestToken == null ? "" : beginRequestToken;
            if (!normalizedToken.isEmpty()) {
                editor.putString(
                        FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN,
                        normalizedToken
                );
                return RestBeginRequestTokenStore.commitSessionIfCurrent(
                        prefs,
                        normalizedToken,
                        editor
                );
            }
            synchronized (RestBeginRequestTokenStore.LOCK) {
                editor.remove(FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN)
                        .putString(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, "");
                return RestStateCommit.commit(prefs, editor);
            }
        }
    }

    /** Bind a remounted REST page's current BEGIN token to the existing session. */
    public boolean bindActiveRestBeginRequestToken(String beginRequestToken) {
        return RestBeginRequestTokenStore.bindExistingSession(prefs, beginRequestToken);
    }

    /** 移除 REST 会话和目标快照字段，使用 apply()。 */
    public void clearActiveRestSession() {
        synchronized (RestSessionClock.LOCK) {
          synchronized (RestBeginRequestTokenStore.LOCK) {
            String activeBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, ""
            );
            String sessionBeginRequestToken = prefs.getString(
                    FlowForegroundService.PREF_REST_SESSION_BEGIN_REQUEST_TOKEN, ""
            );
            SharedPreferences.Editor editor = prefs.edit()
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
                    .remove(FlowForegroundService.PREF_REST_TARGET_APPS)
                    .remove(FlowForegroundService.PREF_REST_TARGET_SESSION_ID)
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_PENDING)
                    .remove(FlowForegroundService.PREF_REST_CHEAT_CANCELLATION_SESSION_ID);
            preserveQueuedBeginToken(editor, activeBeginRequestToken, sessionBeginRequestToken);
            editor.apply();
          }
        }
    }

    /**
     * Keep a BEGIN token that arrived after the current REST session started.
     * All callers invoke this while holding the canonical clock -> token locks,
     * so a queued request cannot be deleted between the read and the commit.
     */
    private static void preserveQueuedBeginToken(
            SharedPreferences.Editor editor,
            String activeBeginRequestToken,
            String sessionBeginRequestToken
    ) {
        String active = safeToken(activeBeginRequestToken);
        String session = safeToken(sessionBeginRequestToken);
        if (!active.isEmpty() && !active.equals(session)) {
            editor.putString(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, active);
        } else {
            editor.remove(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN);
        }
    }

    /** 移除全部 pullback 字段，使用 apply()。 */
    public void clearPullbackSession() {
        prefs.edit()
                .remove(FlowForegroundService.PREF_PULLBACK_SESSION_ID)
                .remove(FlowForegroundService.PREF_PULLBACK_STARTED_AT)
                .remove(FlowForegroundService.PREF_PULLBACK_TARGET_MS)
                .remove(FlowForegroundService.PREF_PULLBACK_LEFT_AT)
                .remove(FlowForegroundService.PREF_PULLBACK_SAW_TARGET)
                .remove(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED)
                .remove(FlowForegroundService.PREF_PULLBACK_RESOLVED)
                .remove(FlowForegroundService.PREF_PULLBACK_SUCCESS)
                .apply();
    }

    /**
     * 读取 pullback session 持久化字段，与 restorePullbackTracker() 规则一致：
     * - pullbackSessionId <= 0 返回 Snapshot.empty()
     * - 有 session 时完整读取所有字段
     */
    public PullbackSessionCoordinator.Snapshot loadPullbackSnapshot() {
        long sessionId = prefs.getLong(FlowForegroundService.PREF_PULLBACK_SESSION_ID, 0L);
        if (sessionId <= 0L) {
            return PullbackSessionCoordinator.Snapshot.empty();
        }
        return new PullbackSessionCoordinator.Snapshot(
                true,
                sessionId,
                prefs.getLong(FlowForegroundService.PREF_PULLBACK_STARTED_AT, 0L),
                prefs.getLong(FlowForegroundService.PREF_PULLBACK_TARGET_MS, 0L),
                prefs.getLong(FlowForegroundService.PREF_PULLBACK_LEFT_AT, 0L),
                prefs.getBoolean(FlowForegroundService.PREF_PULLBACK_SAW_TARGET, false),
                prefs.getBoolean(FlowForegroundService.PREF_PULLBACK_RETURN_REPORTED, false),
                prefs.getBoolean(FlowForegroundService.PREF_PULLBACK_RESOLVED, false),
                prefs.getBoolean(FlowForegroundService.PREF_PULLBACK_SUCCESS, false)
        );
    }

    /** 写入 monitoringEnabled，使用 apply()。 */
    public void setMonitoringEnabled(boolean enabled) {
        prefs.edit().putBoolean("monitoringEnabled", enabled).apply();
    }

    /**
     * 节流写入心跳。key=serviceHeartbeatAt，apply()。
     * 使用 HeartbeatGate 纯逻辑判断。
     */
    public boolean writeHeartbeatIfDue(long now) {
        // A wall-clock rollback starts a new throttle interval. Otherwise the
        // persisted diagnostic can remain in the future for hours.
        if (now > 0L && now < lastHeartbeatWrittenAt) lastHeartbeatWrittenAt = 0L;
        if (!HeartbeatGate.shouldWrite(lastHeartbeatWrittenAt, now)) return false;
        lastHeartbeatWrittenAt = now;
        prefs.edit().putLong("serviceHeartbeatAt", now).apply();
        return true;
    }

    /** 数据清除期间标志。 */
    public boolean isDataErasing() {
        return prefs.getBoolean("dataErasing", false);
    }

    /** 读取 wechatInVideoChannel 偏好（目标判定器使用）。 */
    public boolean isWechatInVideoChannel() {
        return prefs.getBoolean("wechatInVideoChannel", false);
    }

    /** 读取 wechatInVideoChannelAt 偏好（目标判定器使用）。 */
    public long wechatInVideoChannelAt() {
        return prefs.getLong("wechatInVideoChannelAt", 0L);
    }

    /** 读取 limitMinutes，最少 1。 */
    public int limitMinutes() {
        return Math.max(1, prefs.getInt("limitMinutes", 25));
    }

    /** 读取 restDuration 秒数。 */
    public int restDurationSeconds() {
        return prefs.getInt("restDuration", 180);
    }

    /** 读取 allowEmergencyUnlock。 */
    public boolean allowEmergencyUnlock() {
        return prefs.getBoolean("allowEmergencyUnlock", true);
    }
}
