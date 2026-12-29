package com.flowbreak.app;

/**
 * 进程死亡后状态恢复协调器。
 *
 * 从 FlowForegroundService.load() 抽取，负责：
 * - 读取 SharedPreferences 持久化状态
 * - RestSessionManager 恢复决策
 * - 保留已到时的休息，等待使用记录核对与用户确认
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
        public final boolean restCompletionPending;
        public final boolean restClockValid;

        Result(
                FlowServiceStateStore.Config config,
                BlockStateMachine machine,
                FlowServiceStateStore.MachineSnapshot machineSnapshot,
                PullbackSessionCoordinator.Snapshot pullbackSnapshot,
                boolean restCompletionPending,
                boolean restClockValid
        ) {
            this.config = config;
            this.machine = machine;
            this.machineSnapshot = machineSnapshot;
            this.pullbackSnapshot = pullbackSnapshot;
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
        FlowServiceStateStore.MachineSnapshot snapshot = stateStore.loadMachineSnapshot();
        return restore(
                stateStore,
                now,
                now,
                snapshot.restStartedBootCount >= 0 ? snapshot.restStartedBootCount
                        : stateStore.preferences().getInt(AccessWindowClock.BOOT, 0)
        );
    }

    /** Restore using current wall/elapsed clocks and the system boot identity. */
    public static Result restore(
            FlowServiceStateStore stateStore,
            long nowWall,
            long nowElapsed,
            int currentBootCount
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

        // Time alone never settles a session. The monitor checks the bound
        // targets, clock and usage history, including time after the timer hits zero.
        BlockStateMachine machine = new BlockStateMachine(
                decision.restoredState, snapshot.sessionMs, snapshot.graceUntil,
                snapshot.leftTargetsAt, snapshot.blockedPackage);
        if (snapshot.graceUntil > 0L) {
            machine.attachAccessClock(AccessWindowClock.read(stateStore.preferences(),
                    snapshot.graceUntil, nowWall, nowElapsed, currentBootCount), nowWall, nowElapsed);
        }
        PullbackSessionCoordinator.Snapshot pullbackSnapshot = stateStore.loadPullbackSnapshot();

        return new Result(
                config,
                machine,
                snapshot,
                pullbackSnapshot,
                decision.restCompletionPending,
                restClockValid
        );
    }

    private FlowServiceRecoveryCoordinator() { }
}
