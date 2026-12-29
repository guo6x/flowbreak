package com.flowbreak.app;

import android.content.Context;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class FlowRepository {
    private static volatile FlowRepository instance;
    private final FlowDao dao;
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();

    private FlowRepository(Context context) {
        dao = FlowDatabase.get(context).flowDao();
    }

    public static FlowRepository get(Context context) {
        if (instance == null) {
            synchronized (FlowRepository.class) {
                if (instance == null) instance = new FlowRepository(context);
            }
        }
        return instance;
    }

    public FlowDao dao() { return dao; }

    // Serialize explicitly saved breaks with backup barriers and clearAllBlocking.
    static void writeLocalBreak(Runnable write) {
        executor.execute(write);
    }

    public void log(String type, String packageName, String activity, long duration, String metadata) {
        executor.execute(() -> dao.insertEvent(new FlowEventEntity(
                System.currentTimeMillis(), type, packageName, activity, duration, metadata
        )));
    }

    public void recordBlock() {
        executor.execute(() -> dao.recordBlock(today()));
    }

    public void recordIntervention() {
        executor.execute(() -> dao.recordIntervention(today()));
    }

    public void recordPostRestReturn(long sessionId) {
        executor.execute(() -> dao.recordPostRestReturn(
                today(),
                new FlowEventEntity(
                        System.currentTimeMillis(), "post_rest_return", "", "", 0,
                        "{\"sessionId\":" + Math.max(0L, sessionId) + "}"
                )
        ));
    }

    /**
     * Persist a post-rest return before the service commits its tracker snapshot.
     * The unique session key makes a replay safe if the process dies between these writes.
     * Must be called from a background thread; this intentionally bypasses the async queue.
     */
    public void recordPostRestReturnOnce(long sessionId) {
        if (sessionId <= 0L) throw new IllegalArgumentException("sessionId must be positive");
        long timestamp = System.currentTimeMillis();
        dao.recordPostRestReturnOnce(
                dateFor(timestamp),
                new FlowEventEntity(
                        timestamp,
                        "post_rest_return",
                        "",
                        "",
                        0L,
                        "{\"sessionId\":" + sessionId + "}",
                        "pullback:" + sessionId + ":return"
                )
        );
    }

    public void recordPullbackOutcome(boolean success, long targetSeconds, long sessionId) {
        executor.execute(() -> dao.recordPullbackOutcome(
                today(),
                success,
                Math.max(0L, targetSeconds),
                new FlowEventEntity(
                        System.currentTimeMillis(),
                        success ? "pullback_success" : "pullback_unresolved",
                        "",
                        "",
                        Math.max(0L, targetSeconds),
                        "{\"sessionId\":" + Math.max(0L, sessionId) + "}"
                )
        ));
    }

    /**
     * Persist a pullback outcome before the service commits its tracker snapshot.
     * Replayed session edges are ignored by the database's unique idempotency key.
     * Must be called from a background thread; this intentionally bypasses the async queue.
     */
    public void recordPullbackOutcomeOnce(boolean success, long targetSeconds, long sessionId) {
        if (sessionId <= 0L) throw new IllegalArgumentException("sessionId must be positive");
        long normalizedTargetSeconds = Math.max(0L, targetSeconds);
        long timestamp = System.currentTimeMillis();
        dao.recordPullbackOutcomeOnce(
                dateFor(timestamp),
                success,
                normalizedTargetSeconds,
                new FlowEventEntity(
                        timestamp,
                        success ? "pullback_success" : "pullback_unresolved",
                        "",
                        "",
                        normalizedTargetSeconds,
                        "{\"sessionId\":" + sessionId + "}",
                        "pullback:" + sessionId + ":outcome"
                )
        );
    }

    // A paused service can still have an earlier event queued. Drain that queue
    // on the backup worker before taking a consistent Room snapshot.
    void awaitWrites() throws Exception {
        executor.submit(() -> {}).get();
    }

    public void clearAllBlocking() throws Exception {
        Future<?> clear = executor.submit(dao::clearAll);
        clear.get();
    }

    public static String today() {
        return dateFor(System.currentTimeMillis());
    }

    static String dateFor(long timestamp) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(timestamp));
    }
}
