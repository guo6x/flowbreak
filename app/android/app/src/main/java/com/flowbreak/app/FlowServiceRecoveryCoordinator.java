package com.flowbreak.app;

/**
 * 进程死亡后状态恢复协调器。
 *
 * 从 FlowForegroundService.load() 抽取，负责：
 * - 读取 SharedPreferences 持久化状态
 * - RestSessionManager 恢复决策
 * - 必要时同步持久化自动完成结果
 * - 构造 BlockStateMachine
 * - 读取 pullback snapshot
 * - 返回恢复结果
 *
 * 不持有 Context、Service、Activity，不访问 Repository、通知、overlay 或线程。
 * 时间由调用方传入，不读取系统时间。
 */
public final class FlowServiceRecoveryCoordinator {

    /** 恢复结果：包含配置、machine 和 pullback 快照。 */
    public static final class Result {
        public final FlowServiceStateStore.Config config;
        public final BlockStateMachine machine;
        public final FlowServiceStateStore.MachineSnapshot machineSnapshot;
        public final PullbackSessionCoordinator.Snapshot pullbackSnapshot;
        public final boolean autoCompletedRest;
        public final boolean restCompletionPending;
        public final boolean restClockValid;

        Result(
                FlowServiceStateStore.Config config,
                BlockStateMachine machine,
                FlowServiceStateStore.MachineSnapshot machineSnapshot,
                PullbackSessionCoordinator.Snapshot pullbackSnapshot,
                boolean autoCompletedRest,
                boolean restCompletionPending,
                boolean restClockValid
        ) {
            this.config = config;
            this.machine = machine;
            this.machineSnapshot = machineSnapshot;
            this.pullbackSnapshot = pullbackSnapshot;
            this.autoCompletedRest = autoCompletedRest;
            this.restCompletionPending = restCompletionPending;
            this.restClockValid = restClockValid;
        }
    }

    /**
     * 执行完整恢复链路。纯函数，不持有任何外部引用。
     *
     * @param stateStore 持久化状态存储
     * @param now 当前时间
     * @return 恢复结果
     */
    public static Result restore(FlowServiceStateStore stateStore, long now) {
        return restore(stateStore, now, false);
    }

    /**
     * Restore while deferring an expired REST completion until its persisted
     * UsageEvents window has been checked for target use.
     */
    public static Result restore(
            FlowServiceStateStore stateStore,
            long now,
            boolean deferExpiredRestCompletion
    ) {
        FlowServiceStateStore.MachineSnapshot snapshot = stateStore.loadMachineSnapshot();
        return restore(
                stateStore,
                now,
                now,
                snapshot.restStartedBootCount >= 0 ? snapshot.restStartedBootCount
                        : stateStore.preferences().getInt(AccessWindowClock.BOOT, 0),
                deferExpiredRestCompletion
        );
    }

    /** Restore using current wall/elapsed clocks and the system boot identity. */
    public static Result restore(
            FlowServiceStateStore stateStore,
            long nowWall,
            long nowElapsed,
            int currentBootCount,
            boolean deferExpiredRestCompletion
    ) {
        // 1) 读取配置
        FlowServiceStateStore.Config config = stateStore.loadConfig();

        // 2) 读取 machine 快照
        FlowServiceStateStore.MachineSnapshot snapshot = stateStore.loadMachineSnapshot();
        long invalidatedSessionId = stateStore.preferences().getLong(
                FlowForegroundService.PREF_REST_CLOCK_INVALIDATED_SESSION_ID, 0L
        );
        boolean restClockValid = snapshot.persistedState != BlockStateMachine.State.RESTING
                || RestSessionClock.isValid(
                        snapshot.restSessionId,
                        invalidatedSessionId,
                        snapshot.restStartedAt,
                        snapshot.restStartedElapsedAt,
                        snapshot.restStartedBootCount,
                        nowWall,
                        nowElapsed,
                        currentBootCount
                );

        // 3) 恢复决策
        RestSessionManager.RestoreDecision decision = RestSessionManager.decideRestore(
                new RestSessionManager.RestoreInput(
                        snapshot.persistedState,
                        snapshot.sessionMs,
                        snapshot.graceUntil,
                        snapshot.leftTargetsAt,
                        snapshot.blockedPackage,
                        config.limitMinutes,
                        snapshot.restStartedAt,
                        snapshot.restRequiredMs,
                        snapshot.restSessionId,
                        nowWall,
                        snapshot.restStartedElapsedAt,
                        snapshot.restStartedBootCount,
                        nowElapsed,
                        restClockValid
                )
        );

        // A REST session without a session-bound target snapshot cannot be
        // verified against current mutable settings. Keep it RESTING and let
        // the service fail closed; never turn this legacy state into GRACE.
        boolean missingRestTargetSnapshot = snapshot.persistedState
                        == BlockStateMachine.State.RESTING
                && restClockValid
                && snapshot.restStartedAt > 0L
                && snapshot.restRequiredMs > 0L
                && snapshot.restTargetApps == null;

        // 4) 自动完成时同步持久化
        boolean restCompletionPending = decision.autoCompletedRest
                && (deferExpiredRestCompletion || missingRestTargetSnapshot);
        boolean autoCompletedRest = false;
        if (decision.autoCompletedRest && !restCompletionPending) {
            autoCompletedRest = stateStore.persistAutoCompletedRest(
                    decision.generatedGraceUntil,
                    decision.completedRestSessionId,
                    nowWall,
                    nowElapsed,
                    currentBootCount
            );
            if (!autoCompletedRest) restCompletionPending = true;
        }

        // 5) 计算最终 machine 字段
        BlockStateMachine.State restoredState = restCompletionPending
                ? BlockStateMachine.State.RESTING
                : decision.restoredState;
        long machineSessionMs = autoCompletedRest
                ? 0L
                : snapshot.sessionMs;
        long machineGraceUntil = autoCompletedRest
                ? decision.generatedGraceUntil
                : snapshot.graceUntil;
        String machineBlockedPackage = autoCompletedRest
                ? ""
                : snapshot.blockedPackage;

        // 6) 创建 machine
        BlockStateMachine machine = new BlockStateMachine(
                restoredState,
                machineSessionMs,
                machineGraceUntil,
                snapshot.leftTargetsAt,
                machineBlockedPackage
        );
        if (machineGraceUntil > 0L) {
            machine.attachAccessClock(AccessWindowClock.read(stateStore.preferences(),
                    machineGraceUntil, nowWall, nowElapsed, currentBootCount), nowWall, nowElapsed);
        }

        // 7) 读取 pullback snapshot
        PullbackSessionCoordinator.Snapshot pullbackSnapshot = stateStore.loadPullbackSnapshot();

        return new Result(
                config,
                machine,
                snapshot,
                pullbackSnapshot,
                autoCompletedRest,
                restCompletionPending,
                restClockValid
        );
    }

    private FlowServiceRecoveryCoordinator() { }
}
