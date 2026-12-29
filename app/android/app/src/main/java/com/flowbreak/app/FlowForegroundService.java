package com.flowbreak.app;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.KeyguardManager;
import android.app.Service;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;
import androidx.annotation.Nullable;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class FlowForegroundService extends Service {
    public static final String ACTION_START = "com.flowbreak.app.START";
    public static final String ACTION_STOP = "com.flowbreak.app.STOP";
    public static final String ACTION_RELOAD = "com.flowbreak.app.RELOAD";
    public static final String ACTION_BEGIN_REST = "com.flowbreak.app.BEGIN_REST";
    public static final String ACTION_COMPLETE_REST = "com.flowbreak.app.COMPLETE_REST";
    public static final String ACTION_CANCEL_REST = "com.flowbreak.app.CANCEL_REST";

    public static final String PREF_REST_STARTED_AT = "restStartedAt";
    public static final String PREF_REST_STARTED_ELAPSED_AT = "restStartedElapsedAt";
    public static final String PREF_REST_STARTED_BOOT_COUNT = "restStartedBootCount";
    public static final String PREF_REST_CLOCK_INVALIDATED_SESSION_ID =
            "restClockInvalidatedSessionId";
    public static final String PREF_REST_REQUIRED_MS = "restRequiredMs";
    public static final String PREF_REST_SESSION_ID = "restSessionId";
    public static final String PREF_REST_START_TARGET_ACTIVE = "restStartTargetActive";
    public static final String PREF_REST_START_INTERACTION_AVAILABLE =
            "restStartInteractionAvailable";
    public static final String PREF_REST_START_FOREGROUND_PACKAGE = "restStartForegroundPackage";
    public static final String PREF_REST_TARGET_APPS = "restTargetApps";
    public static final String PREF_REST_TARGET_SESSION_ID = "restTargetSessionId";
    public static final String PREF_REST_SESSION_SEQUENCE = "restSessionSequence";
    public static final String EXTRA_EXPECTED_REST_SESSION_ID = "expectedRestSessionId";
    public static final String EXTRA_REST_BEGIN_REQUEST_TOKEN = "restBeginRequestToken";
    public static final String PREF_REST_BEGIN_REQUEST_TOKEN = "restBeginRequestToken";
    /** Token that originally created the currently persisted REST session. */
    public static final String PREF_REST_SESSION_BEGIN_REQUEST_TOKEN =
            "restSessionBeginRequestToken";
    /** Durable marker for a cheat cancellation whose state commit is pending. */
    public static final String PREF_REST_CHEAT_CANCELLATION_PENDING =
            "restCheatCancellationPending";
    /** REST session bound to the pending cheat-cancellation marker. */
    public static final String PREF_REST_CHEAT_CANCELLATION_SESSION_ID =
            "restCheatCancellationSessionId";
    public static final String PREF_INTERRUPTED_REST_SESSION_ID = "interruptedRestSessionId";
    public static final String PREF_INTERRUPTED_REST_AT = "interruptedRestAt";
    public static final String PREF_COMPLETED_REST_SESSION_ID = "completedRestSessionId";
    public static final String PREF_COMPLETED_REST_GRACE_UNTIL = "completedRestGraceUntil";
    public static final String PREF_PULLBACK_SESSION_ID = "pullbackSessionId";
    public static final String PREF_PULLBACK_STARTED_AT = "pullbackStartedAt";
    static final String PREF_PULLBACK_STARTED_ELAPSED = "pullbackStartedElapsed";
    static final String PREF_PULLBACK_BOOT = "pullbackBoot";
    private static final long OBSERVATION_MS = 10 * 60_000L;
    public static final String PREF_PULLBACK_TARGET_MS = "pullbackTargetMs";
    public static final String PREF_PULLBACK_LEFT_AT = "pullbackLeftAt";
    public static final String PREF_PULLBACK_SAW_TARGET = "pullbackSawTarget";
    public static final String PREF_PULLBACK_RETURN_REPORTED = "pullbackReturnReported";
    public static final String PREF_PULLBACK_RESOLVED = "pullbackResolved";
    public static final String PREF_PULLBACK_SUCCESS = "pullbackSuccess";

    private static final long EMERGENCY_GRACE_MS = FlowServiceStateStore.EMERGENCY_GRACE_MS;
    private static final long GAP_RECONCILIATION_THRESHOLD_MS =
            GapReconciliationWindow.RECONCILIATION_THRESHOLD_MS;
    public static final long SERVICE_HEARTBEAT_STALE_MS =
            ProtectionRuntimeHealthEvaluator.SERVICE_HEARTBEAT_STALE_MS;
    private static final String REST_CHEAT_CANCELLATION_PERSISTENCE_FAILURE =
            "REST_CHEAT_CANCELLATION_PERSIST_FAILED";

    private static volatile BlockStateMachine.State staticState = BlockStateMachine.State.IDLE;
    private static volatile long staticSessionMs;
    private static volatile long staticGraceUntil;
    private static volatile String staticBlockedPackage = "";
    private static volatile String staticForegroundPackage = "";
    private static volatile long staticLastTickAt;
    private static volatile long staticLastUsageEventAt;
    private static volatile int staticRuntimeTargetCount;
    private static volatile int staticPersistedTargetCount;
    private static volatile boolean staticRuntimeTargetsMatchPersisted;
    private static volatile RuntimeProtectionConfigSnapshot staticRuntimeProtectionConfig =
            new RuntimeProtectionConfigSnapshot(Collections.emptySet(), false, 25);
    private static volatile int staticLimitMinutes;
    private static volatile boolean staticTargetAppsEmpty = true;
    private static volatile boolean staticAllowEmergencyUnlock = true;
    private static volatile boolean staticMonitorLooperIsMain;
    private static volatile HandlerThread staticMonitorThreadRef;
    private static volatile android.app.Application staticApplication;
    private static volatile boolean staticServiceRuntimeActive;
    private static volatile FlowForegroundService activeService;
    private static volatile MonitorHeartbeat staticMonitorHeartbeat = MonitorHeartbeat.EMPTY;
    private static volatile String staticProtectionIntegrityFailureReason = "";
    private static volatile long staticLiveUsageQueryFailureCount;
    private static volatile String staticLastLiveUsageQueryFailureClass = "";
    private static volatile boolean staticLastLiveUsageQuerySucceeded;
    private static volatile long staticGapDetectedCount;
    private static volatile long staticGapReconciliationCount;
    private static volatile long staticLastGapMs;
    private static volatile long staticLastReconciledMs;
    private static volatile long staticLastReconciliationCoverageMs;
    private static volatile String staticLastReconciliationResult = "SKIPPED";
    private static volatile String staticLastGapQueryFailureClass = "";
    private static volatile long staticHistoricalTargetMsRecovered;
    private static final RuntimeTrackingCounters runtimeTracking = new RuntimeTrackingCounters();
    private static final RestCheatEvidence restCheatEvidence = new RestCheatEvidence();
    private final TimingCheck timingCheck = new TimingCheck();
    private boolean replayedThisTick;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private HandlerThread monitorThread;
    private Handler monitorHandler;
    private FlowMonitorLoop monitorLoop;
    private long livenessServiceGeneration;
    private volatile boolean monitorShutdownRequested;
    private boolean monitorShutdownComplete;
    private boolean serviceDestroyRecorded;
    private FlowRepository repository;
    private BlockStateMachine machine;
    private Set<String> targetApps;
    private int limitMinutes;
    private final PauseEvidence pauseEvidence = new PauseEvidence();
    private volatile String promptKey = "";
    private boolean standardMode;
    private int restSeconds = 180;
    private boolean monitoringEnabled;
    private volatile int latestStartId;
    private int appliedStartId;
    private volatile boolean screenOn;
    private boolean interactionAvailable;
    private KeyguardManager keyguardManager;
    private BlockStateMachine.State lastAnnouncedState = BlockStateMachine.State.IDLE;

    // 第一阶段协作类
    private ForegroundUsageDetector foregroundDetector;
    private TargetAppClassifier targetClassifier;
    private UsageAccumulator usageAccumulator;
    private FlowNotificationController notificationController;
    private FlowOverlayController overlayController;

    // 第二阶段协作类
    private FlowServiceStateStore stateStore;
    private PullbackSessionCoordinator pullbackCoordinator;
    private long observationStartElapsed;
    private long observationWallOffset;
    private RestCheatTracker restCheatTracker;
    private NativeFlowPermissionManager permissionManager;

    // Persisted monitor checkpoint. It is a small observation anchor, not a
    // history buffer; the UsageEvents window is the source of replay evidence.
    private long checkpointWallMs;
    private long checkpointElapsedMs;
    private boolean checkpointTargetActive;
    private boolean checkpointInteractionAvailable;
    private String checkpointForegroundPackage = "";
    private boolean checkpointInitialized;
    private boolean historicalGapIntegrityFailure;
    private long lastCheckpointPersistElapsedMs;
    private boolean pullbackCheckpointDue;
    private boolean usageRestoreDue = true;
    private boolean initialRestRecoveryCaptured;
    private boolean restCompletionPending;
    private long activeRestStartedAt;
    private long activeRestStartedElapsedAt;
    private int activeRestStartedBootCount = -1;
    private long activeRestRequiredMs;
    private long activeRestSessionId;
    private boolean activeRestStartTargetActive;
    private boolean activeRestStartInteractionAvailable;
    private String activeRestStartForegroundPackage = "";
    private Set<String> activeRestTargetApps;
    private boolean monitoringLifecycleClean;
    private boolean monitoringLifecycleInitialized;
    private final Object restCompletionCallbacksLock = new Object();
    private final Set<RestCompletionCallback> pendingRestCompletionCallbacks = new HashSet<>();
    private final Object restCancellationCallbacksLock = new Object();
    private final Set<TrackedRestCancellationCallback> pendingRestCancellationCallbacks =
            new HashSet<>();
    private final List<PendingStateTransition> pendingStateTransitions = new ArrayList<>();
    private volatile String pendingRestBeginRequestToken = "";
    private boolean pendingBeginRequestRecoveryScheduled;

    public interface RestCompletionCallback {
        void onSuccess(NativeFlowRestCoordinator.Result result);
        void onDeferred();
        void onRejected(String message, Exception error);
    }

    public interface RestCancellationCallback {
        void onCancelled();
        void onDeferred();
        void onRejected(String message);
    }

    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (monitorShutdownRequested) return;
            long serviceGeneration = livenessServiceGeneration;
            long startElapsed = SystemClock.elapsedRealtime();
            long startWall = System.currentTimeMillis();
            if (!runtimeTracking.recordMonitorStart(serviceGeneration, startElapsed, startWall)) {
                return;
            }
            boolean wasInteractive = interactionAvailable && screenOn;
            replayedThisTick = false;
            boolean tickVerified = tick(startWall, startElapsed);
            if (tickVerified) cueIfDue(startElapsed, serviceGeneration);
            runtimeTracking.liveness.finishObservation(serviceGeneration,
                    wasInteractive && interactionAvailable && screenOn, tickVerified, replayedThisTick);
            if (!tickVerified) timingCheck.breakContinuity();
            long endElapsed = SystemClock.elapsedRealtime();
            long endWall = System.currentTimeMillis();
            runtimeTracking.recordMonitorEnd(serviceGeneration, endElapsed, endWall);
            // This timestamp is a process-local integrity signal. Publish it
            // atomically with the service generation and only after a tick
            // verifies its live protection inputs. A failed query must not
            // make rest completion appear safe, and a late old-instance
            // callback can never satisfy the current service's health check.
            synchronized (runtimeTracking) {
                if (tickVerified
                        && !monitorShutdownRequested
                        && runtimeTracking.isCurrentServiceGeneration(serviceGeneration)) {
                    staticMonitorHeartbeat = new MonitorHeartbeat(
                            serviceGeneration,
                            endElapsed,
                            endWall
                    );
                }
                if (tickVerified && !monitoringEnabled && appliedStartId > 0
                        && appliedStartId == latestStartId && machine != null
                        && (machine.getState() == BlockStateMachine.State.IDLE
                            || machine.getState() == BlockStateMachine.State.GRACE)
                        && runtimeTracking.isCurrentServiceGeneration(serviceGeneration)) {
                    // A manual rest can own a foreground service while monitoring is
                    // off. Once settled, there is no reason to keep waking the phone.
                    finishPausedService(appliedStartId);
                }
            }
            if (!monitorShutdownRequested && monitorLoop != null) monitorLoop.scheduleNext();
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            long now = System.currentTimeMillis();
            String action = intent == null ? null : intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                postMonitorCommand(() -> handleScreenOff(now));
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                postMonitorCommand(() -> handleScreenOn(now));
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        synchronized (runtimeTracking) {
            staticServiceRuntimeActive = false;
            staticMonitorThreadRef = null;
            staticMonitorHeartbeat = MonitorHeartbeat.EMPTY;
            staticLastTickAt = 0L;
            staticLastUsageEventAt = 0L;
            staticForegroundPackage = "";
            staticProtectionIntegrityFailureReason = "";
            staticLiveUsageQueryFailureCount = 0L;
            staticLastLiveUsageQueryFailureClass = "";
            staticLastLiveUsageQuerySucceeded = false;
            runtimeTracking.initializeProcessIdentity(
                    Process.myPid(),
                    SystemClock.elapsedRealtime(),
                    System.currentTimeMillis()
            );
        }
        staticApplication = getApplication();
        synchronized (runtimeTracking) {
            livenessServiceGeneration = runtimeTracking.recordServiceCreate(
                    System.currentTimeMillis(),
                    SystemClock.elapsedRealtime()
            );
        }
        monitorThread = new HandlerThread("FlowBreakMonitor", Process.THREAD_PRIORITY_DEFAULT);
        monitorThread.start();
        monitorHandler = new Handler(monitorThread.getLooper());
        synchronized (runtimeTracking) {
            staticMonitorThreadRef = monitorThread;
        }
        monitorLoop = new FlowMonitorLoop(
                new HandlerScheduler(monitorHandler, livenessServiceGeneration),
                monitor
        );
        staticMonitorLooperIsMain = monitorHandler.getLooper() == Looper.getMainLooper();
        stateStore = new FlowServiceStateStore(this);
        repository = FlowRepository.get(this);
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        keyguardManager = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        screenOn = powerManager == null || powerManager.isInteractive();
        interactionAvailable = isInteractionAvailable();
        notificationController = new FlowNotificationController(this);
        notificationController.createChannels();
        foregroundDetector = new ForegroundUsageDetector(this);
        targetClassifier = new TargetAppClassifier("domestic".equals(BuildConfig.CHANNEL));
        usageAccumulator = new UsageAccumulator();
        permissionManager = new NativeFlowPermissionManager(this);
        pullbackCoordinator = new PullbackSessionCoordinator();
        restCheatTracker = new RestCheatTracker();
        overlayController = new FlowOverlayController(
                this,
                (android.view.WindowManager) getSystemService(WINDOW_SERVICE),
                mainHandler,
                new FlowOverlayController.Callbacks() {
                    @Override public void onStartRest() { openRest(); }
                    @Override public boolean canOffer(int level, String key) {
                        return isCurrentPrompt(key) && isInteractionAvailable()
                                && isRuntimeTarget(staticForegroundPackage)
                                && (level == 1 ? staticState == BlockStateMachine.State.PERCEPTION
                                        : staticState == BlockStateMachine.State.COGNITION);
                    }

                    @Override public void onPromptVisible(int level, String key) {
                        prompted(level == 1 ? BlockStateMachine.State.PERCEPTION : BlockStateMachine.State.COGNITION, key);
                    }

                    @Override public void onEarlyRest(String key) {
                        if (!canOffer(2, key)) return;
                        try {
                            startActivity(RestEntryActivity.fromPrompt(FlowForegroundService.this, key));
                        } catch (RuntimeException unavailable) {
                            alert("该休息了", "可以从首页开始休息。");
                        }
                    }

                    @Override public void onEmergencyLongPress(
                            FlowOverlayController.EmergencyUnlockCompletion completion
                    ) {
                        requestEmergencyUnlock(completion);
                    }

                    @Override public void onEmergencyExhausted() {
                        postMonitorCommand(() -> alert(
                                "紧急解锁暂不可用",
                                "额度可能已用完，或保护状态暂不可确认；请重试或完成休息。"
                        ));
                    }

                    @Override public long currentSessionMs() {
                        return staticSessionMs;
                    }

                    @Override public int currentLimitMinutes() {
                        return staticLimitMinutes;
                    }

                    @Override public boolean allowEmergencyUnlock() {
                        return staticAllowEmergencyUnlock;
                    }
                }
        );
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenReceiver, filter);
        synchronized (runtimeTracking) {
            staticServiceRuntimeActive = true;
        }
        activeService = this;
        // Establish the engine snapshot before any later service command can
        // reach the monitor owner (for example BEGIN_REST after a cold start).
        postMonitorCommand(this::load);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        latestStartId = startId;
        String action = intent == null ? ACTION_START : intent.getAction();
        long expectedRestSessionId = intent == null
                ? 0L
                : intent.getLongExtra(EXTRA_EXPECTED_REST_SESSION_ID, 0L);
        String beginRequestToken = intent == null
                ? ""
                : intent.getStringExtra(EXTRA_REST_BEGIN_REQUEST_TOKEN);
        runtimeTracking.recordServiceStartCommand(
                livenessServiceGeneration,
                toSafeStartAction(action),
                System.currentTimeMillis(),
                SystemClock.elapsedRealtime()
        );
        if (ACTION_STOP.equals(action)) {
            boolean keepRest = BlockStateMachine.State.RESTING.name().equals(
                    stateStore.preferences().getString("blockState", ""))
                    && !NativeFlowPermissionManager.isUnsupportedDevice();
            if (keepRest) {
                try {
                    promoteToForeground();
                } catch (RuntimeException error) {
                    Log.e("FlowForegroundService", "Cannot continue manual rest in foreground", error);
                    stopSelfResult(startId);
                    return START_NOT_STICKY;
                }
            }
            postMonitorCommand(() -> stopMonitoring(startId));
            return keepRest ? START_STICKY : START_NOT_STICKY;
        }

        if (NativeFlowPermissionManager.isUnsupportedDevice()
                || ReminderService.enabled(stateStore.preferences()) || ReminderService.running()) {
            Log.w("FlowForegroundService",
                    NativeFlowPermissionManager.UNSUPPORTED_DEVICE_FOR_RELIABLE_MONITORING);
            if (ACTION_BEGIN_REST.equals(action)) {
                synchronized (runtimeTracking) {
                    if (runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) {
                        RestBeginRequestTokenStore.recordRejectedIfCurrent(
                                getSharedPreferences(FlowServiceStateStore.PREFS, MODE_PRIVATE),
                                beginRequestToken,
                                "UNSUPPORTED_DEVICE"
                        );
                    }
                }
            }
            rejectUnsupportedRuntime(startId);
            return START_NOT_STICKY;
        }

        // Foreground promotion stays on the Service/main entry path. The
        // engine command and the monitor loop are serialized on the worker.
        try {
            promoteToForeground();
        } catch (RuntimeException error) {
            Log.e("FlowForegroundService", "Unable to promote service before engine command", error);
            if (ACTION_BEGIN_REST.equals(action)) {
                recordBeginRequestFailure(beginRequestToken, "SERVICE_START_FAILED");
                clearPendingBeginRequestTokenIfMatches(beginRequestToken);
            }
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (ACTION_BEGIN_REST.equals(action)
                && beginRequestToken != null
                && !beginRequestToken.isEmpty()) {
            pendingRestBeginRequestToken = beginRequestToken;
        }
        boolean commandQueued = postEngineCommand(action, beginRequestToken, foreground -> {
            appliedStartId = startId;
            try {
                handleEngineCommand(action, expectedRestSessionId, beginRequestToken, foreground);
            } catch (RuntimeException error) {
                if (!ACTION_BEGIN_REST.equals(action)) throw error;
                Log.e("FlowForegroundService", "BEGIN_REST engine command failed", error);
                recordBeginRequestFailure(beginRequestToken, "SERVICE_COMMAND_FAILED");
                clearPendingBeginRequestTokenIfMatches(beginRequestToken);
                if (notificationController != null) {
                    notificationController.updateServiceNotification(snapshot());
                }
                startMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
            }
        });
        if (ACTION_BEGIN_REST.equals(action) && !commandQueued) {
            recordBeginRequestFailure(beginRequestToken, "SERVICE_COMMAND_NOT_QUEUED");
            clearPendingBeginRequestTokenIfMatches(beginRequestToken);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private void recordBeginRequestFailure(String beginRequestToken, String errorCode) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return;
            SharedPreferences preferences = stateStore == null
                    ? getSharedPreferences(FlowServiceStateStore.PREFS, MODE_PRIVATE)
                    : stateStore.preferences();
            boolean validActiveRest = stateStore != null && isPersistedRestSessionValid(
                    preferences, System.currentTimeMillis(), SystemClock.elapsedRealtime()
            );
            if (validActiveRest) {
                RestBeginRequestTokenStore.recordAcceptedIfCurrent(preferences, beginRequestToken);
            } else {
                RestBeginRequestTokenStore.recordRejectedIfCurrent(
                        preferences, beginRequestToken, errorCode
                );
            }
        }
    }

    /** Stop a runtime start attempt without deleting the user's configuration. */
    private void rejectUnsupportedRuntime(int startId) {
        stopMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_UNSUPPORTED_RUNTIME);
        postOverlayAction(() -> overlayController.dismissAll());
        mainHandler.post(() -> {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelfResult(startId);
        });
    }

    private void handleEngineCommand(
            String action,
            long expectedRestSessionId,
            String beginRequestToken,
            String restForeground
    ) {
        if (ACTION_BEGIN_REST.equals(action)) {
            if (stateStore == null) {
                recordBeginRequestFailure(beginRequestToken, "SERVICE_STATE_UNAVAILABLE");
                clearPendingBeginRequestTokenIfMatches(beginRequestToken);
                return;
            }
            if (!RestBeginRequestTokenStore.isPendingCurrentRequest(
                    stateStore.preferences(), beginRequestToken
            )) {
                Log.i("FlowForegroundService", "Ignoring resolved BEGIN_REST command");
                clearPendingBeginRequestTokenIfMatches(beginRequestToken);
                notificationController.updateServiceNotification(snapshot());
                startMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
                return;
            }
            if (!RestBeginRequestTokenStore.isCurrentRequest(
                    stateStore.preferences(), beginRequestToken
            )) {
                Log.i("FlowForegroundService", "Ignoring stale BEGIN_REST command");
                notificationController.updateServiceNotification(snapshot());
                startMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
                return;
            }
            if (machine != null
                    && machine.getState() == BlockStateMachine.State.RESTING
                    && !isPersistedRestClockValid(
                            System.currentTimeMillis(), SystemClock.elapsedRealtime()
                    )) {
                long staleSessionId = stateStore.preferences().getLong(
                        PREF_REST_SESSION_ID, 0L
                );
                if (!cancelInvalidRestOnMonitor(staleSessionId)) {
                    Log.w("FlowForegroundService",
                            "Unable to reset invalid REST clock before new begin");
                    RestBeginRequestTokenStore.recordRejectedIfCurrent(
                            stateStore.preferences(),
                            beginRequestToken,
                            "REST_CLOCK_RECOVERY_FAILED"
                    );
                    clearPendingBeginRequestTokenIfMatches(beginRequestToken);
                    return;
                }
                load();
            }
            String persistedState = machine == null
                    ? BlockStateMachine.State.IDLE.name()
                    : machine.getState().name();
            if (!isRestEntryAllowedForState(persistedState)) {
                Log.w("FlowForegroundService",
                        "BEGIN_REST rejected: current protection runtime is unhealthy");
                postOverlayAction(() -> overlayController.dismissAll());
                RestBeginRequestTokenStore.recordRejectedIfCurrent(
                        stateStore.preferences(),
                        beginRequestToken,
                        "PROTECTION_RUNTIME_UNHEALTHY"
                );
                clearPendingBeginRequestTokenIfMatches(beginRequestToken);
            } else {
                boolean started = beginRestSession(beginRequestToken, restForeground);
                if (started) {
                    RestBeginRequestTokenStore.recordAcceptedIfCurrent(
                            stateStore.preferences(), beginRequestToken
                    );
                    postOverlayAction(() -> overlayController.dismissAll());
                } else {
                    RestBeginRequestTokenStore.recordRejectedIfCurrent(
                            stateStore.preferences(),
                            beginRequestToken,
                            "REST_SESSION_PERSISTENCE_FAILED"
                    );
                }
                clearPendingBeginRequestTokenIfMatches(beginRequestToken);
            }
        } else if (ACTION_COMPLETE_REST.equals(action)) {
            // Compatibility refresh only; user completion commits via the
            // monitor-owned request after a final history verification.
            load();
            persistState(true);
            postOverlayAction(() -> overlayController.dismissAll());
        } else if (ACTION_CANCEL_REST.equals(action)) {
            if (!cancelRestOnMonitor(expectedRestSessionId, beginRequestToken)) {
                Log.i("FlowForegroundService", "Ignoring stale CANCEL_REST command");
            }
        } else {
            // START and RELOAD must not rewind a live interval to the last periodic
            // checkpoint. REST transitions have their own durable, session-bound receipts.
            synchronized (runtimeTracking) {
                if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                        || stateStore.isDataErasing()) return;
                if (machine != null && checkpointInitialized && monitoringEnabled
                        && (machine.getState() != BlockStateMachine.State.RESTING
                            || (activeRestSessionId > 0L && !isCurrentRestCancellationPending()
                                && activeRestSessionId == stateStore.preferences()
                                        .getLong(PREF_REST_SESSION_ID, 0L)))
                        && machine.getState().name().equals(stateStore.preferences()
                                .getString("blockState", BlockStateMachine.State.IDLE.name()))) {
                    if (!persistStateLocked(true)) {
                        Log.w("FlowForegroundService", "Could not checkpoint the active session before reload");
                        startMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
                        return;
                    }
                }
            }
            load();
        }

        notificationController.updateServiceNotification(snapshot());
        startMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
    }

    private boolean cancelRestOnMonitor(long expectedRestSessionId, String beginRequestToken) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return false;
            return cancelRestOnMonitorCurrentGeneration(expectedRestSessionId, beginRequestToken);
        }
    }

    private boolean cancelRestOnMonitorCurrentGeneration(
            long expectedRestSessionId,
            String beginRequestToken
    ) {
        long currentRestSessionId = stateStore == null
                ? 0L
                : stateStore.preferences().getLong(PREF_REST_SESSION_ID, 0L);
        String activeBeginRequestToken = stateStore == null
                ? ""
                : stateStore.preferences().getString(PREF_REST_BEGIN_REQUEST_TOKEN, "");
        if (machine == null || stateStore == null || !RestCancellationGate.shouldCancel(
                machine.getState(),
                expectedRestSessionId,
                currentRestSessionId,
                beginRequestToken,
                activeBeginRequestToken
        )) {
            return false;
        }
        long nowWallMs = System.currentTimeMillis();
        long nowElapsedMs = SystemClock.elapsedRealtime();
        machine.refreshAccessClock(nowWallMs, nowElapsedMs);
        BlockStateMachine.State resultingState =
                machine.stateAfterCancellation(limitMinutes * 60_000L, nowWallMs);
        FlowServiceStateStore.Checkpoint checkpoint = new FlowServiceStateStore.Checkpoint(
                nowWallMs,
                nowElapsedMs,
                checkpointTargetActive,
                checkpointInteractionAvailable,
                checkpointForegroundPackage
        );
        if (!stateStore.commitRestCancellation(
                expectedRestSessionId,
                beginRequestToken,
                resultingState,
                machine.getSessionMs(),
                resultingState == BlockStateMachine.State.GRACE ? machine.getGraceUntil() : 0L,
                machine.getLeftTargetsAt(),
                machine.getBlockedPackage(),
                pullbackCoordinator == null ? null : pullbackCoordinator.snapshot(),
                checkpoint
        )) {
            Log.w("FlowForegroundService", "REST cancellation persistence was not committed");
            return false;
        }

        // Publish the in-memory transition only after the matching durable state
        // and session cleanup have committed together.
        machine.cancelRest(limitMinutes * 60_000L, nowWallMs);
        // Resuming an existing threshold is not a new intervention or block.
        lastAnnouncedState = machine.getState();
        clearActiveRestWindow();
        machine.seedCheckpoint(nowWallMs, checkpointTargetActive);
        if (usageAccumulator != null) {
            usageAccumulator.restoreObservationAnchor(
                    nowWallMs,
                    checkpointForegroundPackage,
                    checkpointTargetActive && checkpointInteractionAvailable
            );
        }
        recordCheckpoint(
                nowWallMs,
                nowElapsedMs,
                checkpointTargetActive,
                checkpointInteractionAvailable,
                checkpointForegroundPackage
        );
        lastCheckpointPersistElapsedMs = nowElapsedMs;
        monitoringLifecycleClean = !monitoringEnabled
                && machine.getState() == BlockStateMachine.State.IDLE;
        clearIntegrityFailureIfCurrent();
        publishState();
        return true;
    }

    /**
     * Reset a REST session whose monotonic clock evidence has become invalid.
     * This transition restores the pre-rest enforcement state and deliberately
     * discards the old foreground checkpoint, which can no longer be mapped to
     * a trusted wall-clock interval.
     */
    private boolean cancelInvalidRestOnMonitor(long expectedRestSessionId) {
        synchronized (runtimeTracking) {
            // The session reset is a durable enforcement transition, not just
            // a local recovery. Serialize it with service replacement so an
            // obsolete monitor can never cancel the replacement's REST state.
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || machine == null
                    || stateStore == null) {
                return false;
            }
            SharedPreferences preferences = stateStore.preferences();
            String activeBeginToken = preferences.getString(PREF_REST_BEGIN_REQUEST_TOKEN, "");
            String nextBeginToken = nextBeginRequestTokenForCleanup(preferences, activeBeginToken);
            long nowWallMs = System.currentTimeMillis();
            long nowElapsedMs = SystemClock.elapsedRealtime();
            machine.refreshAccessClock(nowWallMs, nowElapsedMs);
            BlockStateMachine.State resultingState =
                    machine.stateAfterCancellation(limitMinutes * 60_000L, nowWallMs);
            FlowServiceStateStore.Checkpoint checkpoint = new FlowServiceStateStore.Checkpoint(
                    nowWallMs, nowElapsedMs, false, false, ""
            );
            if (!stateStore.commitInvalidRestCancellation(
                    expectedRestSessionId,
                    activeBeginToken,
                    nextBeginToken,
                    resultingState,
                    machine.getSessionMs(),
                    resultingState == BlockStateMachine.State.GRACE ? machine.getGraceUntil() : 0L,
                    machine.getLeftTargetsAt(),
                    machine.getBlockedPackage(),
                    pullbackCoordinator == null ? null : pullbackCoordinator.snapshot(),
                    checkpoint,
                    nowWallMs,
                    nowElapsedMs,
                    RestSessionClock.currentBootCount(this)
            )) {
                return false;
            }
            machine.cancelRest(limitMinutes * 60_000L, nowWallMs);
            clearActiveRestWindow();
            machine.seedCheckpoint(nowWallMs, false);
            if (usageAccumulator != null) {
                usageAccumulator.restoreObservationAnchor(nowWallMs, "", false);
            }
            recordCheckpoint(nowWallMs, nowElapsedMs, false, false, "");
            lastCheckpointPersistElapsedMs = nowElapsedMs;
            monitoringLifecycleClean = !monitoringEnabled
                    && machine.getState() == BlockStateMachine.State.IDLE;
            lastAnnouncedState = machine.getState();
            publishStateLocked();
            return true;
        }
    }

    private void clearPendingBeginRequestTokenIfMatches(String beginRequestToken) {
        if (beginRequestToken != null && beginRequestToken.equals(pendingRestBeginRequestToken)) {
            pendingRestBeginRequestToken = "";
        }
    }

    /**
     * Returns a newer BEGIN token that must survive monitor-owned cleanup.
     *
     * The plugin writes the latest token before queuing the command.  The
     * session-creation token lets us distinguish that newer request from the
     * token that belongs to the REST interval being cancelled, even when the
     * command has not reached onStartCommand yet.
     */
    private String nextBeginRequestTokenForCleanup(
            SharedPreferences preferences,
            String activeBeginToken
    ) {
        String active = activeBeginToken == null ? "" : activeBeginToken;
        String pending = pendingRestBeginRequestToken;
        if (!active.isEmpty() && pending != null && pending.equals(active)) {
            return active;
        }
        String sessionToken = preferences == null
                ? ""
                : preferences.getString(PREF_REST_SESSION_BEGIN_REQUEST_TOKEN, "");
        return !active.isEmpty() && !active.equals(sessionToken) ? active : "";
    }

    private void stopMonitoring(int startId) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || stateStore.isDataErasing()) return;
            // Both bridge entry points persist intent before dispatch. A later START
            // may have already won, even before its service command arrives.
            if (stateStore.preferences().getBoolean("monitoringEnabled", true)) return;
            appliedStartId = startId;
            monitoringEnabled = false;
            publishRuntimeConfigurationSnapshotLocked(targetApps, false, limitMinutes,
                    staticAllowEmergencyUnlock);
            postOverlayAction(() -> overlayController.dismissAll());
            long now = System.currentTimeMillis();
            if (machine != null) machine.refreshAccessClock(now, SystemClock.elapsedRealtime());
            boolean resting = machine != null && machine.getState() == BlockStateMachine.State.RESTING;
            if (resting || (machine != null && machine.getState() == BlockStateMachine.State.GRACE
                    && machine.getGraceUntil() > now)) {
                // Clear only normal usage observation. The manual rest is still
                // checked from its frozen start and grace keeps its original deadline.
                anchorCheckpointToNow(false, false, "");
                persistStateLocked(true);
                if (resting && !NativeFlowPermissionManager.isUnsupportedDevice()) {
                    notificationController.updateServiceNotification(snapshot());
                    startMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
                    return;
                }
            } else if (!monitoringLifecycleClean || machine == null
                    || machine.getState() != BlockStateMachine.State.IDLE) {
                resetMonitoringLifecycle(now, SystemClock.elapsedRealtime());
            }
            finishPausedService(startId);
        }
    }

    private void finishPausedService(int startId) {
        stopMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_USER_STOP);
        mainHandler.post(() -> {
            if (activeService != this || latestStartId != startId || monitorShutdownRequested
                    || stateStore.preferences().getBoolean("monitoringEnabled", true)) return;
            if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE);
        });
    }

    /**
     * Clears only live protection lifecycle state. Historical usage rows stay
     * intact, while a later start must begin from a fresh non-target anchor.
     */
    private void resetMonitoringLifecycle(long nowWallMs, long nowElapsedMs) {
        if (!promptKey.isEmpty()) clearPromptNotification();
        forgetPause();
        timingCheck.reset();
        if (foregroundDetector != null) foregroundDetector.reset();
        if (usageAccumulator != null) usageAccumulator.resetObservation(nowWallMs);
        if (restCheatTracker != null) restCheatTracker.reset();
        if (!updateStaticForegroundPackageIfCurrent("")) return;
        if (machine != null) {
            machine.stopMonitoring(nowWallMs);
            machine.seedCheckpoint(nowWallMs, false);
        }
        if (stateStore != null) {
            if (!clearActiveRestSessionIfCurrent()) return;
        }
        clearActiveRestWindow();
        if (pullbackCoordinator != null && stateStore != null) {
            clearPullbackTracker();
        }
        if (usageAccumulator != null) {
            usageAccumulator.restoreObservationAnchor(nowWallMs, "", false);
        }
        clearIntegrityFailureIfCurrent();
        monitoringLifecycleClean = true;
        if (machine != null) {
            recordCheckpoint(nowWallMs, nowElapsedMs, false, false, "");
            lastAnnouncedState = BlockStateMachine.State.IDLE;
            persistState(true);
        }
    }

    /**
     * Permission/query failures are an integrity boundary: preserve already
     * committed state, discard only the unverified live observation, and make
     * the next healthy cycle start at the current instant.
     */
    private void failClosedForIntegrity(String reason, long nowWallMs, long nowElapsedMs) {
        if (!promptKey.isEmpty()) clearPromptNotification();
        forgetPause();
        if (observationStartElapsed > 0L) clearPullbackTracker();
        String normalizedReason = reason == null || reason.isEmpty()
                ? "PROTECTION_INTEGRITY_FAILURE"
                : reason;
        boolean forcePersistence;
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return;
            forcePersistence = shouldForceIntegrityFailurePersist(
                    staticProtectionIntegrityFailureReason
            );
            staticProtectionIntegrityFailureReason = normalizedReason;
        }
        String foregroundBeforeIntegrityFailure = staticForegroundPackage == null
                ? ""
                : staticForegroundPackage;
        boolean showBlockerAfterFailure = false;
        String blockerPackageAfterFailure = "";
        long blockerSessionAfterFailure = 0L;
        boolean allowEmergencyAfterFailure = false;
        if (foregroundDetector != null) foregroundDetector.resetForIntegrityFailure();
        if (usageAccumulator != null) usageAccumulator.resetObservation(nowWallMs);
        if (restCheatTracker != null) restCheatTracker.reset();
        if (!updateStaticForegroundPackageIfCurrent("")) return;
        if (machine != null) {
            if (shouldCancelRestForIntegrityFailure(machine.getState())) {
                // A failed live query creates a blind interval. An active rest
                // cannot be completed after that interval because the service
                // could not verify that the user stayed away from targets.
                machine.refreshAccessClock(nowWallMs, nowElapsedMs);
                machine.cancelRest(limitMinutes * 60_000L, nowWallMs);
                if (stateStore != null && !clearActiveRestSessionIfCurrent()) return;
                clearActiveRestWindow();
                lastAnnouncedState = machine.getState();
            }
            showBlockerAfterFailure = machine.getState() == BlockStateMachine.State.BLOCKED
                    && isRuntimeTargetPackage(foregroundBeforeIntegrityFailure, nowWallMs);
            if (showBlockerAfterFailure) {
                blockerPackageAfterFailure = foregroundBeforeIntegrityFailure;
                blockerSessionAfterFailure = machine.getSessionMs();
                allowEmergencyAfterFailure = stateStore != null
                        && stateStore.allowEmergencyUnlock();
            }
            machine.seedCheckpoint(nowWallMs, false);
        }
        if (usageAccumulator != null) {
            usageAccumulator.restoreObservationAnchor(nowWallMs, "", false);
        }
        if (machine != null) {
            recordCheckpoint(nowWallMs, nowElapsedMs, false, false, "");
            monitoringLifecycleClean = !monitoringEnabled
                    && machine.getState() == BlockStateMachine.State.IDLE;
            persistState(forcePersistence);
        }
        if (notificationController != null && forcePersistence) {
            notificationController.updateServiceNotification(snapshot());
        }
        final boolean showBlocker = showBlockerAfterFailure;
        final String blockerPackage = blockerPackageAfterFailure;
        final long blockerSession = blockerSessionAfterFailure;
        final boolean allowEmergency = allowEmergencyAfterFailure;
        postOverlayAction(() -> {
            if (showBlocker) {
                overlayController.showBlocker(
                        blockerPackage,
                        blockerSession,
                        allowEmergency
                );
            } else {
                overlayController.dismissBlocker();
            }
            overlayController.dismissWarningBar();
            overlayController.dismissGraceCountdown();
        });
    }

    private void syncLiveUsageDiagnostics() {
        if (foregroundDetector == null) return;
        staticLiveUsageQueryFailureCount = foregroundDetector.getLiveUsageQueryFailureCount();
        staticLastLiveUsageQueryFailureClass = foregroundDetector.getLastLiveUsageQueryFailureClass();
        staticLastLiveUsageQuerySucceeded = foregroundDetector.wasLastLiveUsageQuerySuccessful();
    }

    private void clearIntegrityFailureIfCurrent() {
        synchronized (runtimeTracking) {
            if (runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) {
                if (shouldRetainRestCheatCancellationFailure(
                        staticProtectionIntegrityFailureReason,
                        machine == null ? null : machine.getState()
                )) {
                    return;
                }
                staticProtectionIntegrityFailureReason = "";
            }
        }
    }

    /**
     * A failed automatic REST-cheat commit leaves the durable session RESTING.
     * Keep completion blocked until that session is explicitly resolved or a
     * later retry commits the cancellation; a healthy UsageEvents read alone
     * must not erase this persistence-integrity failure.
     */
    private void markRestCheatCancellationPersistenceFailure() {
        synchronized (runtimeTracking) {
            if (runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) {
                staticProtectionIntegrityFailureReason =
                        REST_CHEAT_CANCELLATION_PERSISTENCE_FAILURE;
            }
        }
        postOverlayAction(() -> {
            overlayController.dismissBlocker();
            overlayController.dismissWarningBar();
            overlayController.dismissGraceCountdown();
        });
    }

    private void recoverAfterRestCheatPersistenceFailure(long expectedRestSessionId) {
        load();
        if (machine != null
                && machine.getState() == BlockStateMachine.State.RESTING
                && stateStore.preferences().getLong(PREF_REST_SESSION_ID, 0L)
                        == expectedRestSessionId) {
            markRestCheatCancellationPersistenceFailure();
        }
    }

    static boolean shouldRetainRestCheatCancellationFailure(
            String integrityFailureReason,
            BlockStateMachine.State currentState
    ) {
        return REST_CHEAT_CANCELLATION_PERSISTENCE_FAILURE.equals(integrityFailureReason)
                && currentState == BlockStateMachine.State.RESTING;
    }

    private void promoteToForeground() {
        notificationController.invalidateNotification();
        Notification notification = notificationController.buildServiceNotification(
                new FlowNotificationController.State(null, 0L, 0L, 0, true, false, false));

        FlowNotificationController.promote(this, FlowNotificationController.SERVICE_NOTIFICATION_ID, notification);
    }

    private FlowNotificationController.State snapshot() {
        return new FlowNotificationController.State(
                staticState,
                staticSessionMs,
                staticGraceUntil,
                staticLimitMinutes,
                staticTargetAppsEmpty,
                staticRuntimeProtectionConfig.monitoringEnabled,
                !staticProtectionIntegrityFailureReason.isEmpty()
                        || !timingCheck.failure(SystemClock.elapsedRealtime(),
                                staticRuntimeProtectionConfig.monitoringEnabled, staticState).isEmpty()
        );
    }

    private void load() {
        // A fresh heartbeat from the prior runtime configuration must not make
        // the newly loaded configuration appear operational before its first
        // successful monitor tick. Loads are serialized on the monitor owner;
        // the generation check also prevents an obsolete service from clearing
        // a replacement service's heartbeat.
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return;
            staticMonitorHeartbeat = MonitorHeartbeat.EMPTY;
            timingCheck.reset();
            restoreUsageIfNeeded();
        }
        long nowWall = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtime();
        FlowServiceRecoveryCoordinator.Result result =
                FlowServiceRecoveryCoordinator.restore(
                        stateStore,
                        nowWall,
                        nowElapsed,
                        RestSessionClock.currentBootCount(this)
                );
        boolean previousMonitoringEnabled = monitoringEnabled;
        boolean lifecycleWasInitialized = monitoringLifecycleInitialized;
        Set<String> loadedTargets = result.config.targetApps;
        Set<String> runtimeTargets = loadedTargets == null
                ? Collections.emptySet()
                : new HashSet<>(loadedTargets);
        Set<String> immutableRuntimeTargets = Collections.unmodifiableSet(runtimeTargets);
        int loadedLimitMinutes = result.config.limitMinutes;
        boolean loadedMonitoringEnabled = result.config.monitoringEnabled;
        if (!publishRuntimeProtectionConfigSnapshotIfCurrent(
                livenessServiceGeneration,
                immutableRuntimeTargets,
                loadedMonitoringEnabled,
                loadedLimitMinutes,
                result.config.allowEmergencyUnlock
        )) {
            return;
        }
        boolean sameRound = machine != null && monitoringEnabled && loadedMonitoringEnabled
                && machine.getState() == result.machine.getState()
                && machine.getSessionMs() == result.machine.getSessionMs()
                && limitMinutes == loadedLimitMinutes && restSeconds == result.config.restDurationSeconds
                && immutableRuntimeTargets.equals(targetApps) && standardMode == BreakPlan.standard(stateStore.preferences());
        if (!sameRound) {
            if (!promptKey.isEmpty()) clearPromptNotification();
            forgetPause();
        }
        standardMode = BreakPlan.standard(stateStore.preferences());
        restSeconds = result.config.restDurationSeconds;
        targetApps = immutableRuntimeTargets;
        limitMinutes = loadedLimitMinutes;
        monitoringEnabled = loadedMonitoringEnabled;
        machine = result.machine;
        FlowServiceStateStore.MachineSnapshot machineSnapshot = result.machineSnapshot;
        if (machine.getState() == BlockStateMachine.State.RESTING
                && FlowServiceStateStore.isAutomaticRestCancellationPending(
                        stateStore.preferences(), machineSnapshot.restSessionId)) {
            markRestCheatCancellationPersistenceFailure();
        }
        if (machineSnapshot.persistedState == BlockStateMachine.State.RESTING
                && !result.restClockValid) {
            if (cancelInvalidRestOnMonitor(machineSnapshot.restSessionId)) {
                // Rebuild from the atomically committed enforcement state. In
                // particular, never replay history or auto-complete the stale
                // REST snapshot that triggered this reset.
                load();
                return;
            }
            synchronized (runtimeTracking) {
                if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return;
                clearActiveRestWindow();
                failClosedForIntegrity(
                        "REST_CLOCK_INVALIDATION_CANCEL_FAILED",
                        nowWall,
                        nowElapsed
                );
            }
            return;
        }
        if (machine.getState() == BlockStateMachine.State.RESTING
                && machineSnapshot.restStartedAt > 0L
                && machineSnapshot.restRequiredMs > 0L) {
            setActiveRestWindow(machineSnapshot);
        } else {
            clearActiveRestWindow();
        }
        if (!initialRestRecoveryCaptured) {
            initialRestRecoveryCaptured = true;
            restCompletionPending = result.restCompletionPending;
        }
        checkpointWallMs = machineSnapshot.checkpointWallMs;
        checkpointElapsedMs = machineSnapshot.checkpointElapsedMs;
        checkpointTargetActive = machineSnapshot.checkpointTargetActive;
        checkpointInteractionAvailable = machineSnapshot.checkpointInteractionAvailable;
        checkpointForegroundPackage = machineSnapshot.checkpointForegroundPackage;
        checkpointInitialized = isUsableCheckpoint(machineSnapshot, targetApps);
        // A process restart clears the live foreground package before the
        // first monitor tick.  When a durable BLOCKED state is restored, keep
        // only a target package that was persisted by the last trusted
        // checkpoint (or by the machine itself as a conservative fallback).
        // This lets the first failed live query fail closed without silently
        // dropping an already-visible blocker for the cold-start window.
        String loadedForegroundPackage;
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return;
            loadedForegroundPackage = staticForegroundPackage;
        }
        if (loadedForegroundPackage == null || loadedForegroundPackage.isEmpty()) {
            loadedForegroundPackage = restoreBlockedForegroundPackage(machineSnapshot, targetApps);
        }
        if (checkpointInitialized) {
            machine.seedCheckpoint(checkpointWallMs, checkpointTargetActive);
            usageAccumulator.restoreObservationAnchor(
                    checkpointWallMs,
                    checkpointForegroundPackage,
                    checkpointTargetActive && checkpointInteractionAvailable
            );
        } else {
            usageAccumulator.resetObservation(System.currentTimeMillis());
        }
        restorePullbackTrackerFromSnapshot(result.pullbackSnapshot);
        observationStartElapsed = stateStore.preferences().getLong(PREF_PULLBACK_STARTED_ELAPSED, 0L);
        if (observationStartElapsed > 0L && (!result.pullbackSnapshot.present
                || !checkpointInitialized || !monitoringEnabled || targetApps.isEmpty()
                || (!lifecycleWasInitialized && nowElapsed - checkpointElapsedMs > GAP_RECONCILIATION_THRESHOLD_MS)
                || machine.getState() == BlockStateMachine.State.GRACE
                || machine.getState() == BlockStateMachine.State.RESTING
                || stateStore.preferences().getInt(PREF_PULLBACK_BOOT, -1) != RestSessionClock.currentBootCount(this)
                || result.pullbackSnapshot.sessionId != stateStore.preferences().getLong(
                        PREF_COMPLETED_REST_SESSION_ID, 0L))) {
            clearPullbackTracker();
        }
        if (lifecycleWasInitialized && !previousMonitoringEnabled && monitoringEnabled) {
            anchorCheckpointToNow(false, false, "");
        }
        if (!lifecycleWasInitialized) {
            monitoringLifecycleClean = !monitoringEnabled
                    && machine.getState() == BlockStateMachine.State.IDLE;
        } else if (previousMonitoringEnabled != monitoringEnabled) {
            // A real config transition needs one fresh cleanup decision. A
            // repeated reload in the same paused mode must not force a write
            // on every monitor tick.
            monitoringLifecycleClean = false;
        } else if (!monitoringEnabled
                && machine.getState() != BlockStateMachine.State.RESTING
                && machine.getState() != BlockStateMachine.State.IDLE) {
            monitoringLifecycleClean = false;
        }
        monitoringLifecycleInitialized = true;
        lastAnnouncedState = machine.getState();
        publishLoadedStateIfCurrent(loadedForegroundPackage);
        schedulePendingBeginRequestRecovery();
    }

    private void schedulePendingBeginRequestRecovery() {
        Handler worker = monitorHandler;
        if (worker == null || monitorShutdownRequested || pendingBeginRequestRecoveryScheduled) {
            return;
        }
        pendingBeginRequestRecoveryScheduled = true;
        if (!worker.postDelayed(this::recoverOrphanedPendingBeginRequest, 5_000L)) {
            pendingBeginRequestRecoveryScheduled = false;
        }
    }

    private void recoverOrphanedPendingBeginRequest() {
        pendingBeginRequestRecoveryScheduled = false;
        synchronized (runtimeTracking) {
            if (monitorShutdownRequested
                    || !runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || stateStore == null) {
                return;
            }
            SharedPreferences preferences = stateStore.preferences();
            String token = preferences.getString(PREF_REST_BEGIN_REQUEST_TOKEN, "");
            long nowWallMs = System.currentTimeMillis();
            long nowElapsedMs = SystemClock.elapsedRealtime();
            boolean validPersistedRestSession = isPersistedRestSessionValid(
                    preferences, nowWallMs, nowElapsedMs
            );
            RestBeginRequestTokenStore.PendingRecoveryResult result =
                    RestBeginRequestTokenStore.reconcilePendingRequest(
                            preferences,
                            token,
                            pendingRestBeginRequestToken,
                            nowElapsedMs,
                            validPersistedRestSession,
                            "SERVICE_RESTARTED_BEFORE_REST_START"
                    );
            if (result == RestBeginRequestTokenStore.PendingRecoveryResult.ACCEPTED
                    || result == RestBeginRequestTokenStore.PendingRecoveryResult.REJECTED) {
                clearPendingBeginRequestTokenIfMatches(token);
            } else if (result == RestBeginRequestTokenStore.PendingRecoveryResult.DEFERRED
                    || result == RestBeginRequestTokenStore.PendingRecoveryResult.WRITE_FAILED) {
                schedulePendingBeginRequestRecovery();
            }
        }
    }

    private boolean isPersistedRestSessionValid(
            SharedPreferences preferences,
            long nowWallMs,
            long nowElapsedMs
    ) {
        return preferences != null
                && BlockStateMachine.State.RESTING.name().equals(
                        preferences.getString("blockState", BlockStateMachine.State.IDLE.name())
                )
                && preferences.getLong(PREF_REST_STARTED_AT, 0L) > 0L
                && preferences.getLong(PREF_REST_REQUIRED_MS, 0L) > 0L
                && !FlowServiceStateStore.isAutomaticRestCancellationPending(
                        preferences, preferences.getLong(PREF_REST_SESSION_ID, 0L))
                && isPersistedRestClockValid(nowWallMs, nowElapsedMs);
    }

    private boolean isPersistedRestClockValid(long nowWallMs, long nowElapsedMs) {
        if (stateStore == null) return false;
        SharedPreferences preferences = stateStore.preferences();
        long restSessionId = preferences.getLong(PREF_REST_SESSION_ID, 0L);
        return RestSessionClock.isValid(
                restSessionId,
                preferences.getLong(PREF_REST_CLOCK_INVALIDATED_SESSION_ID, 0L),
                preferences.getLong(PREF_REST_STARTED_AT, 0L),
                preferences.getLong(PREF_REST_STARTED_ELAPSED_AT, 0L),
                preferences.getInt(PREF_REST_STARTED_BOOT_COUNT, -1),
                nowWallMs,
                nowElapsedMs,
                RestSessionClock.currentBootCount(this)
        );
    }

    private static boolean isUsableCheckpoint(
            FlowServiceStateStore.MachineSnapshot snapshot,
            Set<String> targets
    ) {
        if (snapshot == null
                || snapshot.checkpointWallMs <= 0L
                || snapshot.checkpointElapsedMs <= 0L
                || snapshot.checkpointForegroundPackage == null) {
            return false;
        }
        if (!snapshot.checkpointTargetActive) return true;
        return snapshot.checkpointInteractionAvailable
                && !snapshot.checkpointForegroundPackage.isEmpty()
                && targets != null
                && targets.contains(snapshot.checkpointForegroundPackage);
    }

    /**
     * Recover the last target package needed to preserve a BLOCKED overlay
     * across a cold service start.  Never trust a package outside the current
     * target set, and prefer the checkpoint only when it recorded a live,
     * interactive target observation.  The persisted machine package is a
     * conservative fallback for older checkpoints that lack those fields.
     */
    static String restoreBlockedForegroundPackage(
            FlowServiceStateStore.MachineSnapshot snapshot,
            Set<String> targets
    ) {
        if (snapshot == null
                || snapshot.persistedState != BlockStateMachine.State.BLOCKED
                || targets == null
                || targets.isEmpty()) {
            return "";
        }
        String checkpointPackage = snapshot.checkpointForegroundPackage == null
                ? ""
                : snapshot.checkpointForegroundPackage;
        if (snapshot.checkpointTargetActive
                && snapshot.checkpointInteractionAvailable
                && !checkpointPackage.isEmpty()
                && targets.contains(checkpointPackage)) {
            return checkpointPackage;
        }
        String blockedPackage = snapshot.blockedPackage == null
                ? ""
                : snapshot.blockedPackage;
        return targets.contains(blockedPackage) ? blockedPackage : "";
    }

    /** Monitor owner only. A slow OEM UsageStats query must not hold the lock
     * needed by the bridge, lifecycle callbacks and the teardown path. */
    private String observeRestForeground() {
        boolean interactive = isInteractionAvailable();
        String observed = getPackageName();
        if (machine != null && machine.getState() != BlockStateMachine.State.RESTING
                && interactive && foregroundDetector != null && targetApps != null && !targetApps.isEmpty()) {
            String foreground = foregroundDetector.detect(System.currentTimeMillis());
            if (foregroundDetector.wasLastLiveUsageQuerySuccessful()
                    && foreground != null && !foreground.isEmpty()) observed = foreground;
        }
        return observed;
    }

    private boolean beginRestSession(
            String beginRequestToken, String startForegroundPackage) {
        if (stateStore == null || machine == null) return false;
        if (isCurrentRestCancellationPending()) return false;
        long existingStartedAt = stateStore.preferences().getLong(PREF_REST_STARTED_AT, 0L);
        boolean alreadyResting = machine.getState() == BlockStateMachine.State.RESTING;
        long nowElapsed = SystemClock.elapsedRealtime();
        long now = System.currentTimeMillis();
        int bootCount = RestSessionClock.currentBootCount(this);
        long nextSessionId = nextRestSessionId(now);
        if (nextSessionId <= 0L) {
            Log.w("FlowForegroundService", "Unable to allocate a unique REST session id");
            return false;
        }
        RestSessionManager.BeginRestDecision decision = RestSessionManager.prepareBeginRest(
                alreadyResting,
                existingStartedAt,
                stateStore.restDurationSeconds(),
                now,
                nextSessionId
        );
        if (decision == null) {
            // React can remount after an orientation or WebView recreation.
            // Bind the newest accepted request to the same session rather than
            // granting a fresh timer, so its page can cancel the real session.
            if (!stateStore.bindActiveRestBeginRequestToken(beginRequestToken)) {
                Log.i("FlowForegroundService", "Ignoring stale duplicate BEGIN_REST request");
                return false;
            }
            persistState(true);
            return true;
        }
        Set<String> configuredTargets = stateStore.loadConfig().targetApps;
        Set<String> sessionTargetApps = configuredTargets == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new HashSet<>(configuredTargets));
        boolean startInteractionAvailable = isInteractionAvailable();
        boolean startTargetActive = targetClassifier != null
                && targetClassifier.isTarget(
                        startForegroundPackage,
                        sessionTargetApps,
                        stateStore.isWechatInVideoChannel(),
                        stateStore.wechatInVideoChannelAt(),
                        now
                );
        boolean persisted = stateStore.persistBeginRest(
                decision.startedAt,
                decision.requiredMs,
                decision.sessionId,
                startTargetActive,
                startInteractionAvailable,
                startForegroundPackage,
                beginRequestToken,
                sessionTargetApps,
                nowElapsed,
                bootCount,
                monitoringEnabled && isEarlyStage(machine.getState()) ? pauseEvidence.key() : ""
        );
        if (!persisted) {
            Log.i("FlowForegroundService", "Ignoring stale BEGIN_REST session commit");
            return false;
        }
        forgetPause();
        clearPromptNotification();
        if (observationStartElapsed > 0L) clearPullbackTracker();
        if (restCheatTracker != null) restCheatTracker.reset();
        machine.beginRest();
        setActiveRestWindow(
                decision.startedAt,
                decision.requiredMs,
                decision.sessionId,
                startTargetActive,
                startInteractionAvailable,
                startForegroundPackage,
                sessionTargetApps,
                nowElapsed,
                bootCount
        );
        restCompletionPending = false;
        restCheatEvidence.onRestStarted();
        monitoringLifecycleClean = false;
        anchorCheckpointToNow(
                startTargetActive,
                startInteractionAvailable,
                startForegroundPackage
        );
        persistState(true);
        return true;
    }

    /**
     * Allocates a persisted, strictly increasing REST session identity.
     * Wall-clock changes can move backwards; the sequence prevents an old
     * page's completion request from matching a later session by accident.
     */
    private long nextRestSessionId(long nowWallMs) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || stateStore == null) {
                return 0L;
            }
            synchronized (RestSessionClock.LOCK) {
                SharedPreferences preferences = stateStore.preferences();
                long previous = preferences.getLong(PREF_REST_SESSION_SEQUENCE, 0L);
                long candidate = Math.max(1L, nowWallMs);
                if (candidate <= previous) {
                    if (previous == Long.MAX_VALUE) return 0L;
                    candidate = previous + 1L;
                }
                return preferences.edit()
                        .putLong(PREF_REST_SESSION_SEQUENCE, candidate)
                        .commit()
                        ? candidate
                        : 0L;
            }
        }
    }

    private boolean isCurrentRestCancellationPending() {
        return machine != null && machine.getState() == BlockStateMachine.State.RESTING
                && (FlowServiceStateStore.isAutomaticRestCancellationPending(
                        stateStore.preferences(), activeRestSessionId)
                    || shouldRetainRestCheatCancellationFailure(
                        staticProtectionIntegrityFailureReason, machine.getState()));
    }

    private static boolean isEarlyStage(BlockStateMachine.State state) {
        return state == BlockStateMachine.State.PERCEPTION || state == BlockStateMachine.State.COGNITION;
    }

    // Called only after an overlay attached or the notification was accepted.
    private void prompted(BlockStateMachine.State stage, String key) {
        if (!isEarlyStage(stage) || key.isEmpty()) return;
        postMonitorCommand(() -> {
            if (monitoringEnabled && machine != null && machine.getState() == stage
                    && key.equals(promptKey) && pauseEvidence.key().isEmpty()
                    && staticProtectionIntegrityFailureReason.isEmpty()) {
                pauseEvidence.arm(key, BlockStateMachine.LEAVE_RESET_MS);
            }
        });
    }

    private void clearPromptNotification() {
        if (notificationController != null) notificationController.clearPrompt();
    }

    private void forgetPause() {
        pauseEvidence.clear();
        promptKey = "";
    }

    /** Observations are worker-owned. Only the verified BLOCKED branch can reset enforcement. */
    private boolean observePause(long now, long elapsed, boolean locked, String foreground) {
        if (machine == null || !monitoringEnabled || targetApps == null || targetApps.isEmpty()) return false;
        boolean blocked = machine.getState() == BlockStateMachine.State.BLOCKED;
        boolean natural = blocked && standardMode && (restSeconds == 120 || restSeconds == 180 || restSeconds == 300);
        if (!natural && !isEarlyStage(machine.getState())) {
            pauseEvidence.clear();
            return false;
        }
        if (natural && pauseEvidence.key().isEmpty()) {
            if (!locked && targetApps.contains(foreground)) return false;
            pauseEvidence.arm("natural:" + now + ":" + elapsed, restSeconds * 1000L);
        }
        String key = pauseEvidence.key();
        if (key.isEmpty()) return false;
        SharedPreferences prefs = stateStore.preferences();
        if (permissionManager == null || !staticProtectionIntegrityFailureReason.isEmpty()
                || !MainActivity.wantsProtection(prefs) || MainActivity.pendingRestore(prefs)
                || stateStore.limitMinutes() != limitMinutes || stateStore.restDurationSeconds() != restSeconds
                || standardMode != BreakPlan.standard(prefs)
                || !targetApps.equals(PreferenceUtils.getMigratedTargetApps(prefs))
                || (locked && !permissionManager.evaluateCorePrerequisites(true, targetApps.size()).isAllowed())) {
            pauseEvidence.clear();
            return false;
        }
        if (!pauseEvidence.observe(now, elapsed, locked, foreground, targetApps,
                foregroundDetector::queryEventsForReconciliation)) return false;
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || monitorShutdownRequested || !MainActivity.wantsProtection(prefs)
                    || MainActivity.pendingRestore(prefs) || ReminderService.enabled(prefs)
                    || !permissionManager.evaluateCorePrerequisites(true, targetApps.size()).isAllowed()
                    || !targetApps.equals(PreferenceUtils.getMigratedTargetApps(prefs))
                    || RestBeginRequestTokenStore.STATUS_PENDING.equals(
                            prefs.getString(RestBeginRequestTokenStore.PREF_STATUS, ""))) return false;
            if (natural) {
                if (machine.getState() != BlockStateMachine.State.BLOCKED
                        || !persistStateLocked(true)
                        || !stateStore.endNaturalRest(now, elapsed, targetApps, limitMinutes, restSeconds)) return false;
                machine.stopMonitoring(now);
                usageAccumulator.restoreObservationAnchor(now, "", false);
                recordCheckpoint(now, elapsed, false, false, "");
                lastAnnouncedState = BlockStateMachine.State.IDLE;
                forgetPause();
                publishStateLocked();
                postOverlayAction(() -> {
                    overlayController.dismissAll();
                    clearPromptNotification();
                });
                notificationController.updateServiceNotification(snapshot());
            } else if (!key.equals(promptKey)) {
                return false;
            }
            try {
                repository.dao().recordPause(natural ? "natural_rest" : "early_stop",
                        now, locked ? "locked" : "away", natural ? restSeconds : 30, key);
            } catch (RuntimeException unavailable) {
                // Losing an optional statistic cannot undo an already durable reset.
                Log.w("FlowForegroundService", "Pause statistic unavailable", unavailable);
            }
            return natural;
        }
    }

    private boolean tick(long now, long nowElapsed) {
        if (observationStartElapsed > 0L) {
            observationWallOffset = now - nowElapsed;
            if (nowElapsed < observationStartElapsed || !monitoringEnabled || targetApps == null || targetApps.isEmpty()
                    || (checkpointInitialized && !checkpointInteractionAvailable
                    && nowElapsed - checkpointElapsedMs > GAP_RECONCILIATION_THRESHOLD_MS)) {
                clearPullbackTracker();
            }
        }
        if (machine != null) {
            machine.refreshAccessClock(now, nowElapsed);
            machine.reconcileLeaveClock(checkpointWallMs, checkpointElapsedMs, now, nowElapsed);
        }
        boolean targetSetEmpty = targetApps == null || targetApps.isEmpty();
        boolean pausedResting = shouldRunPausedRestIntegrityTick(
                monitoringEnabled && !targetSetEmpty,
                machine == null ? null : machine.getState()
        );
        boolean interactionAvailableNow = (pausedResting
                ? hasActiveRestTargetSnapshot() && !activeRestTargetApps.isEmpty()
                : monitoringEnabled && !targetSetEmpty) && isInteractionAvailable();
        runtimeTracking.recordTick(
                now,
                monitoringEnabled,
                targetSetEmpty,
                interactionAvailableNow
        );
        staticLastTickAt = now;
        if (!interactionAvailableNow || pausedResting || isCurrentRestCancellationPending()) {
            timingCheck.breakContinuity();
        }
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return false;
            stateStore.writeHeartbeatIfDue(now);
        }
        if (machine != null
                && machine.getState() == BlockStateMachine.State.RESTING
                && !isPersistedRestClockValid(now, nowElapsed)) {
            long invalidSessionId = stateStore.preferences().getLong(PREF_REST_SESSION_ID, 0L);
            if (cancelInvalidRestOnMonitor(invalidSessionId)) {
                notificationController.updateServiceNotification(snapshot());
                BlockStateMachine.State restoredState = machine.getState();
                String restoredForeground = staticForegroundPackage == null
                        ? "" : staticForegroundPackage;
                boolean restoredTarget = targetClassifier != null
                        && targetClassifier.isTarget(
                                restoredForeground,
                                targetApps,
                                stateStore.isWechatInVideoChannel(),
                                stateStore.wechatInVideoChannelAt(),
                                now
                        );
                if (restoredState == BlockStateMachine.State.BLOCKED && restoredTarget) {
                    long sessionMs = machine.getSessionMs();
                    boolean allowEmergency = stateStore.allowEmergencyUnlock();
                    postOverlayAction(() -> overlayController.showBlocker(
                            restoredForeground, sessionMs, allowEmergency
                    ));
                } else {
                    postOverlayAction(() -> overlayController.dismissBlocker());
                }
                return true;
            }
            failClosedForIntegrity("REST_CLOCK_INVALIDATION_CANCEL_FAILED", now, nowElapsed);
            return false;
        }
        // A failed commit is a decision already made for this session. Resolve it
        // before the paused / empty-target shortcuts, even after a process restart.
        if (isCurrentRestCancellationPending()) {
            return handleRestCheatCancellation(null, 0L);
        }
        if (machine != null && machine.getState() == BlockStateMachine.State.RESTING
                && !hasActiveRestTargetSnapshot()) {
            failClosedForIntegrity("REST_TARGET_SNAPSHOT_MISSING", now, nowElapsed);
            return false;
        }
        if (pausedResting) {
            return tickPausedRestIntegrity(
                    now, nowElapsed, activeRestTargetApps.isEmpty(), interactionAvailableNow);
        }
        if ((!monitoringEnabled || targetSetEmpty) && machine != null
                && machine.getState() == BlockStateMachine.State.GRACE
                && machine.getGraceUntil() > now) {
            // Pausing must not erase a just-committed manual rest between the
            // completion callback and the next dashboard read.
            notificationController.updateServiceNotification(snapshot());
            postOverlayAction(() -> overlayController.dismissAll());
            return true;
        }
        if (!checkpointInitialized) {
            machine.seedCheckpoint(now, false);
            usageAccumulator.restoreObservationAnchor(now, "", false);
            recordCheckpoint(now, nowElapsed, false, false, "");
        }
        if (!monitoringEnabled) {
            runtimeTracking.recordMonitoringDisabledReturn();
            if (shouldResetMonitoringLifecycle(
                    monitoringLifecycleClean,
                    machine == null ? null : machine.getState())) {
                resetMonitoringLifecycle(now, nowElapsed);
            } else {
                // A manually started rest session is independent from the
                // monitoring switch. Keep its state and persisted session
                // until the owner completes or cancels it.
                notificationController.updateServiceNotification(snapshot());
            }
            postOverlayAction(() -> overlayController.dismissAll());
            return true;
        }
        if (targetSetEmpty) {
            runtimeTracking.recordTargetSetEmptyReturn();
            if (shouldResetMonitoringLifecycle(
                    monitoringLifecycleClean,
                    machine == null ? null : machine.getState())) {
                resetMonitoringLifecycle(now, nowElapsed);
            } else {
                // Manual rest is independent from the configured target set.
                // Keep an active RESTING session until the owner completes or
                // cancels it, just as when monitoring is manually paused.
                notificationController.updateServiceNotification(snapshot());
            }
            postOverlayAction(() -> overlayController.dismissAll());
            return true;
        }
        // The canonical paused marker is only valid until a normal configured
        // monitoring cycle becomes active again. Otherwise a later target-set
        // loss could incorrectly preserve a stale non-IDLE machine state.
        monitoringLifecycleClean = false;
        if (!interactionAvailableNow) {
            runtimeTracking.recordInteractionUnavailableReturn();
            trackPullbackOutcome(false, 0L, now);
            boolean justLocked = interactionAvailable;
            if (interactionAvailable && machine != null) {
                machine.onScreenOff(now);
            }
            observePause(now, nowElapsed, true, "");
            interactionAvailable = false;
            foregroundDetector.reset();
            usageAccumulator.resetObservation(now);
            boolean hadForeground = staticForegroundPackage != null && !staticForegroundPackage.isEmpty();
            if (!updateStaticForegroundPackageIfCurrent("")) return false;
            runtimeTracking.recordForegroundCleared(hadForeground);
            machine.seedCheckpoint(now, false);
            recordCheckpoint(now, nowElapsed, false, false, "");
            persistState(justLocked);
            postOverlayAction(() -> overlayController.dismissAll());
            return true;
        }
        if (!interactionAvailable && machine != null) {
            interactionAvailable = true;
            // Do not reuse the package from before a locked screen. A short
            // post-unlock window is enough to observe the actual foreground.
            foregroundDetector.reset();
            usageAccumulator.resetObservation(now);
            foregroundDetector.resetCursor(Math.max(0, now - 60_000L));
            machine.onScreenOn(now);
            recordCheckpoint(now, nowElapsed, false, false, "");
            persistState();
        }
        if (permissionManager == null) {
            failClosedForIntegrity("PERMISSION_MANAGER_UNAVAILABLE", now, nowElapsed);
            return false;
        }
        ProtectionPrerequisiteGate.Result prerequisites;
        try {
            prerequisites = permissionManager.evaluateCorePrerequisites(
                    monitoringEnabled,
                    targetApps.size()
            );
        } catch (Exception error) {
            String failureClass = error.getClass().getSimpleName();
            failClosedForIntegrity(
                    "PREREQUISITE_CHECK_"
                            + (failureClass == null || failureClass.isEmpty() ? "FAILED" : failureClass),
                    now,
                    nowElapsed
            );
            return false;
        }
        if (!prerequisites.isAllowed()) {
            failClosedForIntegrity(prerequisites.reason.name(), now, nowElapsed);
            return false;
        }
        RestHistoryReplayOutcome restHistoryOutcome = replayRestWindowHistory(now, nowElapsed);
        if (restHistoryOutcome == RestHistoryReplayOutcome.FAILED) return false;
        if (restHistoryOutcome == RestHistoryReplayOutcome.CANCELLED) return true;
        // UsageEvents still reports the covered app as resumed. A real attached
        // blocker prevents interaction. Keep checking which app is underneath
        // so leaving dismisses it, but never replay the covered interval.
        boolean covered = machine.getState() == BlockStateMachine.State.BLOCKED
                && overlayController.isBlockerAttached();
        if (covered) {
            machine.seedCheckpoint(now, false);
            usageAccumulator.restoreObservationAnchor(now, "", false);
            recordCheckpoint(now, nowElapsed, false, false, "");
        }
        long verifiedGapSafeEndWallMs = reconcileHistoricalGap(now, nowElapsed);
        if (historicalGapIntegrityFailure) {
            // An incomplete historical interval is an integrity failure, not
            // a successful no-op. Do not clear it with a later live query in
            // this same tick; fail closed before foreground classification.
            failClosedForIntegrity(
                    "HISTORICAL_GAP_RECONCILIATION_INCOMPLETE",
                    now,
                    nowElapsed
            );
            return false;
        }
        String previousForeground = staticForegroundPackage;
        String foreground = foregroundDetector.detect(now);
        syncLiveUsageDiagnostics();
        if (!foregroundDetector.wasLastLiveUsageQuerySuccessful()) {
            String failureClass = foregroundDetector.getLastLiveUsageQueryFailureClass();
            failClosedForIntegrity(
                    "LIVE_USAGE_QUERY_" + (failureClass == null || failureClass.isEmpty()
                            ? "FAILED"
                            : failureClass),
                    now,
                    nowElapsed
            );
            return false;
        }
        clearIntegrityFailureIfCurrent();
        boolean foregroundPresent = foreground != null && !foreground.isEmpty();
        boolean foregroundInRuntimeTargets = foregroundPresent && targetApps.contains(foreground);
        boolean foregroundIsSelfPackage = getPackageName().equals(foreground);
        boolean foregroundIsOtherNonTarget = foregroundPresent
                && !foregroundInRuntimeTargets
                && !foregroundIsSelfPackage;
        boolean foregroundChanged = previousForeground == null
                ? foreground != null
                : !previousForeground.equals(foreground);
        runtimeTracking.recordDetector(foregroundPresent, foregroundChanged);
        // The detector owns the high-water mark and rebases it on wall-clock rollback.
        staticLastUsageEventAt = foregroundDetector.getLastUsageEventAt();
        if (!updateStaticForegroundPackageIfCurrent(foreground)) return false;
        boolean isTarget = targetClassifier.isTarget(
                foreground,
                targetApps,
                stateStore.isWechatInVideoChannel(),
                stateStore.wechatInVideoChannelAt(),
                now
        );
        runtimeTracking.recordClassifierSignals(
                foregroundPresent,
                foregroundInRuntimeTargets,
                isTarget,
                foregroundIsSelfPackage,
                foregroundIsOtherNonTarget
        );

        // Use the state at the beginning of the live sample: a verified
        // departure may be the very interval which resets an ordinary round.
        if (observePause(now, nowElapsed, false, foreground)) covered = false;
        if (covered) {
            // A covered target is still in front. Do not count covered time
            // as use, or mistake the overlay for a voluntary departure.
            if (foregroundPresent) trackPullbackOutcome(isTarget, 0L, now);
            else if (observationStartElapsed > 0L) clearPullbackTracker();
            timingCheck.breakContinuity();
            runtimeTracking.recordAccumulator(0L, false);
            runtimeTracking.recordMachineSession(machine.getSessionMs(), machine.getSessionMs());
            if (isTarget) {
                long sessionMs = machine.getSessionMs();
                boolean allowEmergency = stateStore.allowEmergencyUnlock();
                postOverlayAction(() -> overlayController.showBlocker(foreground, sessionMs, allowEmergency));
            } else {
                machine.update(false, foreground, now, limitMinutes * 60_000L);
                postOverlayAction(() -> overlayController.dismissBlocker());
            }
            recordCheckpoint(now, nowElapsed, false, !isTarget, foreground);
            persistState(!isTarget);
            notificationController.updateServiceNotification(snapshot());
            return true;
        }

        long machineSessionBeforeMs = machine.getSessionMs();
        long observedTargetMs;
        BlockStateMachine.State state;
        // Never stretch usage by a clock change. Historical gaps already moved
        // the anchors up to their verified endpoint; their tail stays clamped.
        long elapsed = nowElapsed - checkpointElapsedMs;
        long wall = now - checkpointWallMs;
        boolean clockContinuous = elapsed >= 0L && wall >= 0L
                && Math.abs(elapsed - wall) <= RestSessionClock.MAX_WALL_ELAPSED_SKEW_MS;
        if (!clockContinuous) {
            machine.seedCheckpoint(now, false);
            usageAccumulator.restoreObservationAnchor(now, "", false);
        }
        // The closed gap ends exactly at the start of this tail. Both intervals
        // are disjoint, and a live transition still has to agree with the detector.
        // An uninterrupted visit can cross the exact access deadline without
        // generating a new UsageEvent. Split that verified interval at expiry.
        boolean crossesGrace = machine.getState() == BlockStateMachine.State.GRACE
                && checkpointTargetActive && isTarget
                && checkpointWallMs < machine.getGraceUntil() && machine.getGraceUntil() < now;
        TargetSessionGapReconciler.Result live = clockContinuous && checkpointInteractionAvailable
                && elapsed <= TargetSessionGapReconciler.LIVE_TAIL_MS
                && wall <= TargetSessionGapReconciler.LIVE_TAIL_MS
                ? foregroundDetector.liveInterval(checkpointWallMs, now, checkpointForegroundPackage,
                        checkpointTargetActive, targetApps, foreground, isTarget, crossesGrace)
                : null;
        if (live != null) {
            machine.seedCheckpoint(checkpointWallMs, checkpointTargetActive);
            applyVerifiedGap(live);
            usageAccumulator.queueHistory(live);
            observedTargetMs = live.historicalTargetMsRecovered;
            usageAccumulator.restoreObservationAnchor(now, foreground, isTarget);
            state = machine.getState();
        } else {
            observedTargetMs = usageAccumulator.observe(isTarget, foreground, now);
            if (isTarget && observedTargetMs > 0L) {
                usageAccumulator.queueInterval(foreground, now - observedTargetMs, now);
            }
            trackPullbackOutcome(isTarget, observedTargetMs, now);
            state = verifiedGapSafeEndWallMs > 0L
                    ? machine.updateAfterVerifiedGap(isTarget, foreground, now,
                            verifiedGapSafeEndWallMs, limitMinutes * 60_000L)
                    : machine.update(isTarget, foreground, now, limitMinutes * 60_000L);
        }
        runtimeTracking.recordAccumulator(
                observedTargetMs, !usageAccumulator.getLastObservedTargetPackage().isEmpty());
        long machineSessionAfterMs = machine.getSessionMs();
        runtimeTracking.recordMachineSession(machineSessionBeforeMs, machineSessionAfterMs);
        timingCheck.sample(nowElapsed, isTarget && checkpointTargetActive && interactionAvailableNow
                        && checkpointInteractionAvailable && clockContinuous && elapsed > 0 && wall > 0
                        && elapsed <= TargetSessionGapReconciler.LIVE_TAIL_MS && verifiedGapSafeEndWallMs <= 0,
                state, machineSessionBeforeMs, machineSessionAfterMs);
        boolean exitedTarget = !isTarget && (checkpointTargetActive || observedTargetMs > 0L);

        boolean stateChanged = state != lastAnnouncedState;
        if (stateChanged) {
            onStateChanged(state, foreground);
            lastAnnouncedState = state;
        }
        long sessionMs = machine.getSessionMs();
        if (state == BlockStateMachine.State.BLOCKED && isTarget) {
            boolean allowEmergency = stateStore.allowEmergencyUnlock();
            postOverlayAction(() -> {
                overlayController.dismissWarningBar();
                overlayController.dismissGraceCountdown();
                overlayController.showBlocker(foreground, sessionMs, allowEmergency);
            });
        } else if (isTarget && (state == BlockStateMachine.State.PERCEPTION
                || state == BlockStateMachine.State.COGNITION)) {
            int level = state == BlockStateMachine.State.PERCEPTION ? 1 : 2;
            int currentLimitMinutes = limitMinutes;
            // Replaying a foreground event may have updated lastAnnouncedState
            // without publishing the stage that canOffer() reads on the UI thread.
            if (staticState != state) publishState();
            // After process recreation the saved state can already be an early stage.
            // Restore its controls on a live target, never replay its usage or intervention count.
            if (promptKey.isEmpty()) {
                promptKey = java.util.UUID.randomUUID().toString();
                postStateTransitionFeedback(new PendingStateTransition(state, foreground, sessionMs));
            }
            String key = promptKey;
            int seconds = restSeconds;
            postOverlayAction(() -> {
                overlayController.dismissBlocker();
                overlayController.dismissGraceCountdown();
                overlayController.showWarningBar(level, sessionMs, currentLimitMinutes, key, seconds);
            });
        } else if (state == BlockStateMachine.State.GRACE && isTarget) {
            long graceUntil = machine.getGraceUntil();
            postOverlayAction(() -> {
                overlayController.dismissBlocker();
                overlayController.dismissWarningBar();
                overlayController.showGraceCountdown(graceUntil, System.currentTimeMillis());
            });
        } else {
            postOverlayAction(() -> overlayController.dismissAll());
        }
        recordCheckpoint(
                now,
                nowElapsed,
                isTarget,
                interactionAvailableNow,
                foreground
        );
        persistState(exitedTarget || stateChanged || !pendingStateTransitions.isEmpty());
        notificationController.updateServiceNotification(snapshot());
        return true;
    }

    /**
     * Manual REST uses its original target set, even if monitoring stops or
     * settings change. It must never add to normal session or usage accounting.
     */
    private boolean tickPausedRestIntegrity(
            long now,
            long nowElapsed,
            boolean targetSetEmpty,
            boolean interactionAvailableNow
    ) {
        if (isPausedRestSafeNonTargetInterval(targetSetEmpty, interactionAvailableNow)) {
            handlePausedRestSafeNonTargetInterval(now, nowElapsed);
            return true;
        }
        if (permissionManager == null) {
            failClosedForIntegrity(
                    "PAUSED_REST_PERMISSION_MANAGER_UNAVAILABLE",
                    now,
                    nowElapsed
            );
            return false;
        }

        boolean hasUsageStats;
        try {
            hasUsageStats = permissionManager.hasUsageStats();
        } catch (Exception error) {
            failClosedForIntegrity(
                    "PAUSED_REST_USAGE_ACCESS_CHECK_" + safeExceptionName(error),
                    now,
                    nowElapsed
            );
            return false;
        }
        if (!hasUsageStats) {
            failClosedForIntegrity(
                    "PAUSED_REST_USAGE_ACCESS_MISSING",
                    now,
                    nowElapsed
            );
            return false;
        }
        if (foregroundDetector == null
                || targetClassifier == null
                || stateStore == null
                || restCheatTracker == null) {
            failClosedForIntegrity(
                    "PAUSED_REST_DETECTOR_UNAVAILABLE",
                    now,
                    nowElapsed
            );
            return false;
        }

        RestHistoryReplayOutcome outcome = replayRestWindowHistory(now, nowElapsed);
        if (outcome == RestHistoryReplayOutcome.FAILED) return false;
        if (outcome == RestHistoryReplayOutcome.CANCELLED) return true;
        clearIntegrityFailureIfCurrent();

        // A valid paused tick refreshes the process-local monitor heartbeat,
        // but never increments normal session or usage accounting.
        notificationController.updateServiceNotification(snapshot());
        postOverlayAction(() -> overlayController.dismissAll());
        return true;
    }

    /**
     * Keeps a paused manual REST valid when target-app cheating is impossible.
     * This path intentionally avoids integrity-failure handling: it must not
     * cancel REST or reset the cumulative anti-cheat tracker.
     */
    private void handlePausedRestSafeNonTargetInterval(long now, long nowElapsed) {
        if (foregroundDetector != null) foregroundDetector.reset();
        if (usageAccumulator != null) {
            usageAccumulator.restoreObservationAnchor(now, "", false);
        }
        if (!updateStaticForegroundPackageIfCurrent("")) return;
        notificationController.updateServiceNotification(snapshot());
        postOverlayAction(() -> {
            overlayController.dismissBlocker();
            overlayController.dismissWarningBar();
            overlayController.dismissGraceCountdown();
        });
    }

    private static String safeExceptionName(Exception error) {
        if (error == null || error.getClass() == null) return "FAILED";
        String name = error.getClass().getSimpleName();
        return name == null || name.isEmpty() ? "FAILED" : name;
    }

    private long reconcileHistoricalGap(long nowWallMs, long nowElapsedMs) {
        historicalGapIntegrityFailure = false;
        if (!checkpointInitialized) return 0L;

        long gapMs = nowElapsedMs - checkpointElapsedMs;
        if (gapMs <= GAP_RECONCILIATION_THRESHOLD_MS) return 0L;
        if (!checkpointInteractionAvailable) {
            // A locked screen or a fresh GRACE checkpoint cannot supply a
            // foreground anchor. Resume from now, preserving any sticky block.
            discardUnreconciledGap(nowWallMs, nowElapsedMs);
            return 0L;
        }
        staticGapDetectedCount++;
        staticLastGapMs = gapMs;

        long wallGapMs = nowWallMs - checkpointWallMs;
        if (checkpointWallMs <= 0L
                || checkpointElapsedMs <= 0L
                || gapMs < 0L
                || wallGapMs <= 0L
                || Math.abs(wallGapMs - gapMs) > RestSessionClock.MAX_WALL_ELAPSED_SKEW_MS) {
            markGapIncomplete(gapMs);
            discardUnreconciledGap(nowWallMs, nowElapsedMs);
            return 0L;
        }

        GapReconciliationWindow.Decision window = GapReconciliationWindow.classify(
                gapMs, checkpointWallMs, nowWallMs
        );
        if (window.kind == GapReconciliationWindow.Kind.SKIPPED_LIVE_WINDOW) {
            // The gap is above the replay threshold but the historical window
            // is not closed yet. Keep every anchor at the checkpoint so the
            // ordinary live path can account for the full clamped delta.
            markGapResult("SKIPPED_LIVE_WINDOW", 0L, 0L);
            return 0L;
        }
        long safeEndWallMs = window.safeEndWallMs;

        staticGapReconciliationCount++;
        ForegroundUsageDetector.GapQuery query = foregroundDetector.queryEventsForReconciliation(
                Math.max(0L, checkpointWallMs - ForegroundUsageDetector.LATE_EVENT_OVERLAP_MS),
                nowWallMs
        );
        if (!query.succeeded) {
            staticLastGapQueryFailureClass = query.failureClass;
            markGapIncomplete(gapMs);
            discardUnreconciledGap(nowWallMs, nowElapsedMs);
            return 0L;
        }
        if (machine.getState() == BlockStateMachine.State.RESTING
                && !isPersistedRestClockValid(nowWallMs, nowElapsedMs)) {
            cancelInvalidRestOnMonitor(activeRestSessionId);
            markGapIncomplete(gapMs);
            discardUnreconciledGap(nowWallMs, nowElapsedMs);
            return 0L;
        }

        TargetSessionGapReconciler.Result result = TargetSessionGapReconciler.reconcile(
                new TargetSessionGapReconciler.Input(
                        checkpointWallMs,
                        safeEndWallMs,
                        checkpointForegroundPackage,
                        checkpointTargetActive,
                        checkpointInteractionAvailable,
                        targetApps,
                        query.events
                )
        );
        if (result.status != TargetSessionGapReconciler.Status.SUCCESS) {
            markGapIncomplete(gapMs);
            discardUnreconciledGap(nowWallMs, nowElapsedMs);
            return 0L;
        }

        // Align the machine clock to the exact persisted checkpoint before
        // applying the verified segments. The normal live update remains the
        // authority for the final ten-second tail.
        machine.seedCheckpoint(checkpointWallMs, checkpointTargetActive);
        applyVerifiedGap(result);
        usageAccumulator.queueHistory(result);
        usageAccumulator.restoreObservationAnchor(
                safeEndWallMs,
                result.finalForegroundPackage,
                result.finalTargetActive && result.finalInteractionAvailable
        );

        long safeEndElapsedMs = Math.max(
                checkpointElapsedMs,
                nowElapsedMs - TargetSessionGapReconciler.LIVE_TAIL_MS
        );
        checkpointWallMs = safeEndWallMs;
        checkpointElapsedMs = safeEndElapsedMs;
        checkpointTargetActive = result.finalTargetActive;
        checkpointInteractionAvailable = result.finalInteractionAvailable;
        checkpointForegroundPackage = result.finalForegroundPackage;
        checkpointInitialized = true;
        markGapResult(
                "SUCCESS",
                result.historicalTargetMsRecovered,
                result.coverageMs
        );
        // Commit the recovered usage and the new checkpoint before the live
        // tail is sampled. If the process dies after reconciliation, the next
        // instance must not replay the same closed interval again.
        persistState(true);
        return safeEndWallMs;
    }

    private void applyVerifiedGap(TargetSessionGapReconciler.Result result) {
        long limitMs = limitMinutes * 60_000L;
        for (TargetSessionGapReconciler.TimelineSegment segment : result.segments) {
            boolean segmentTarget = segment.targetActive && segment.interactionAvailable;
            // Settle the same verified interval before the machine consumes its
            // deadline. Both live transitions and delayed replay take this path.
            if (machine.getGraceUntil() > 0L || observationStartElapsed > 0L) {
                if (!segmentTarget) trackPullbackOutcome(false, 0L, segment.startWallMs);
                trackPullbackOutcome(segmentTarget, segmentTarget ? segment.durationMs() : 0L,
                        segment.endWallMs);
            }
            BlockStateMachine.State before = machine.getState();
            BlockStateMachine.State atStart = machine.updateVerifiedHistory(
                    segmentTarget,
                    segment.foregroundPackage,
                    segment.startWallMs,
                    limitMs
            );
            announceHistoricalStateChange(before, atStart, segment.foregroundPackage);
            before = machine.getState();
            BlockStateMachine.State after = machine.updateVerifiedHistory(
                    segmentTarget,
                    segment.foregroundPackage,
                    segment.endWallMs,
                    limitMs
            );
            announceHistoricalStateChange(before, after, segment.foregroundPackage);
        }

        BlockStateMachine.State before = machine.getState();
        long replayEnd = result.segments.isEmpty()
                ? machine.getLastCheckAt()
                : result.segments.get(result.segments.size() - 1).endWallMs;
        BlockStateMachine.State after = machine.updateVerifiedHistory(
                result.finalTargetActive && result.finalInteractionAvailable,
                result.finalForegroundPackage,
                replayEnd,
                limitMs
        );
        announceHistoricalStateChange(before, after, result.finalForegroundPackage);
    }

    private String historicalRestCheatPackage(TargetSessionGapReconciler.Result result) {
        if (result != null) {
            for (java.util.Map.Entry<String, Long> entry
                    : result.usageMsByTargetPackage.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0L) {
                    return entry.getKey();
                }
            }
        }
        return "";
    }

    private boolean handleRestCheatCancellation(
            TargetSessionGapReconciler.Result history, long cheatAccumulated) {
        SharedPreferences preferences = stateStore.preferences();
        long restSessionId = activeRestSessionId;
        // A storage failure must not make a verified interruption eligible for
        // completion. Record the decision before flushing any pending usage.
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || stateStore.isDataErasing()) return false;
            String token = preferences.getString(PREF_REST_BEGIN_REQUEST_TOKEN, "");
            if (!stateStore.markAutomaticRestCancellationPending(restSessionId, token)
                    || !checkpointRestUsage(history)) {
                markRestCheatCancellationPersistenceFailure();
                return false;
            }
        }
        long nowWall = System.currentTimeMillis();
        machine.refreshAccessClock(nowWall, SystemClock.elapsedRealtime());
        machine.cancelRest(limitMinutes * 60_000L, nowWall);
        // When the last visit is still ongoing, the next tick starts exactly
        // at the verified endpoint, not after the storage writes above.
        if (history == null || !monitoringEnabled || !checkpointInitialized
                || checkpointElapsedMs != activeRestStartedElapsedAt + history.coverageMs) {
            String current = staticForegroundPackage == null ? "" : staticForegroundPackage;
            boolean interactive = monitoringEnabled && isInteractionAvailable();
            anchorCheckpointToNow(interactive && isRuntimeTargetPackage(current, nowWall),
                    interactive, current);
        }
        String foreground = checkpointForegroundPackage;
        boolean target = checkpointTargetActive;
        FlowServiceStateStore.Checkpoint checkpoint = new FlowServiceStateStore.Checkpoint(
                checkpointWallMs, checkpointElapsedMs, target, checkpointInteractionAvailable, foreground);
        boolean committed;
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || stateStore.isDataErasing()) return false;
            // Serialize the whole decision with BEGIN. An older cancellation
            // must never consume a queued request belonging to the next page.
            synchronized (RestSessionClock.LOCK) {
              synchronized (RestBeginRequestTokenStore.LOCK) {
                String activeToken = preferences.getString(PREF_REST_BEGIN_REQUEST_TOKEN, "");
                String nextToken = nextBeginRequestTokenForCleanup(preferences, activeToken);
                committed = stateStore.commitAutomaticRestCancellation(
                        restSessionId,
                        activeToken,
                        nextToken,
                        machine.getState(),
                        machine.getSessionMs(),
                        machine.getGraceUntil(),
                        machine.getLeftTargetsAt(),
                        machine.getBlockedPackage(),
                        pullbackCoordinator == null ? null : pullbackCoordinator.snapshot(),
                        checkpoint
                );
              }
            }
            if (committed && repository != null && cheatAccumulated > 0L) {
                repository.log(
                        "rest_cheat",
                        historicalRestCheatPackage(history),
                        "",
                        cheatAccumulated / 1000L,
                        ""
                );
            }
        }
        if (!committed) {
            Log.w("FlowForegroundService", "REST cheat cancellation persistence was not committed");
            recoverAfterRestCheatPersistenceFailure(restSessionId);
            return false;
        }
        clearActiveRestWindow();
        clearIntegrityFailureIfCurrent();
        if (cheatAccumulated > 0L) {
            restCheatEvidence.recordCancellation(cheatAccumulated, System.currentTimeMillis());
        }
        monitoringLifecycleClean = !monitoringEnabled
                && machine.getState() == BlockStateMachine.State.IDLE;
        lastAnnouncedState = machine.getState();
        publishState();
        notificationController.updateServiceNotification(snapshot());
        if (target && machine.getState() == BlockStateMachine.State.BLOCKED) {
            long sessionMs = machine.getSessionMs();
            boolean allowEmergency = stateStore.allowEmergencyUnlock();
            postOverlayAction(() -> overlayController.showBlocker(foreground, sessionMs, allowEmergency));
        }
        alert("休息已取消", "休息期间累计使用目标应用达到 5 秒，本次休息未完成。");
        return true;
    }

    private void announceHistoricalStateChange(
            BlockStateMachine.State before,
            BlockStateMachine.State after,
            String foregroundPackage
    ) {
        if (after == before) return;
        onStateChanged(after, foregroundPackage);
        lastAnnouncedState = after;
    }

    private void markGapIncomplete(long gapMs) {
        historicalGapIntegrityFailure = true;
        markGapResult("INCOMPLETE", 0L, 0L);
        staticLastGapMs = gapMs;
    }

    private void markGapResult(String result, long reconciledMs, long coverageMs) {
        staticLastReconciliationResult = result;
        staticLastReconciledMs = reconciledMs;
        staticLastReconciliationCoverageMs = coverageMs;
        if ("SUCCESS".equals(result)) {
            replayedThisTick = true;
            staticHistoricalTargetMsRecovered += reconciledMs;
        }
    }

    private void discardUnreconciledGap(long nowWallMs, long nowElapsedMs) {
        if (observationStartElapsed > 0L) clearPullbackTracker();
        // Historical state transitions observed while replaying this interval
        // are not authoritative if later integrity checks discard the gap.
        pendingStateTransitions.clear();
        machine.seedCheckpoint(nowWallMs, false);
        usageAccumulator.restoreObservationAnchor(nowWallMs, "", false);
        recordCheckpoint(nowWallMs, nowElapsedMs, false, false, "");
    }

    private void recordCheckpoint(
            long wallMs,
            long elapsedMs,
            boolean targetActive,
            boolean interactionAvailable,
            String foregroundPackage
    ) {
        checkpointWallMs = Math.max(0L, wallMs);
        checkpointElapsedMs = Math.max(0L, elapsedMs);
        checkpointTargetActive = targetActive;
        checkpointInteractionAvailable = interactionAvailable;
        checkpointForegroundPackage = foregroundPackage == null ? "" : foregroundPackage;
        checkpointInitialized = checkpointWallMs > 0L && checkpointElapsedMs > 0L;
    }

    private void anchorCheckpointToNow(boolean targetActive, boolean interactionAvailable, String pkg) {
        long wallMs = System.currentTimeMillis();
        long elapsedMs = SystemClock.elapsedRealtime();
        machine.seedCheckpoint(wallMs, targetActive);
        usageAccumulator.restoreObservationAnchor(wallMs, pkg, targetActive && interactionAvailable);
        recordCheckpoint(wallMs, elapsedMs, targetActive, interactionAvailable, pkg);
    }

    private enum RestHistoryReplayOutcome {
        NOT_REQUIRED,
        REPLAYED,
        CANCELLED,
        FAILED
    }

    private void setActiveRestWindow(FlowServiceStateStore.MachineSnapshot snapshot) {
        setActiveRestWindow(
                snapshot.restStartedAt,
                snapshot.restRequiredMs,
                snapshot.restSessionId,
                snapshot.restStartTargetActive,
                snapshot.restStartInteractionAvailable,
                snapshot.restStartForegroundPackage,
                snapshot.restTargetApps,
                snapshot.restStartedElapsedAt,
                snapshot.restStartedBootCount
        );
    }

    private void setActiveRestWindow(
            long startedAt,
            long requiredMs,
            long sessionId,
            boolean startTargetActive,
            boolean startInteractionAvailable,
            String startForegroundPackage,
            Set<String> restTargetApps,
            long startedAtElapsed,
            int startedBootCount
    ) {
        activeRestStartedAt = Math.max(0L, startedAt);
        activeRestStartedElapsedAt = Math.max(0L, startedAtElapsed);
        activeRestStartedBootCount = startedBootCount;
        activeRestRequiredMs = Math.max(0L, requiredMs);
        activeRestSessionId = Math.max(0L, sessionId);
        activeRestStartTargetActive = startTargetActive;
        activeRestStartInteractionAvailable = startInteractionAvailable;
        activeRestStartForegroundPackage = startForegroundPackage == null
                ? ""
                : startForegroundPackage;
        activeRestTargetApps = restTargetApps == null
                ? null
                : Collections.unmodifiableSet(new HashSet<>(restTargetApps));
    }

    private boolean hasActiveRestTargetSnapshot() {
        return activeRestSessionId > 0L
                && activeRestTargetApps != null;
    }

    /**
     * Reconcile the blocker after a fail-closed reset using the last trusted
     * foreground package. A failed UsageEvents read must not hide an already
     * required blocker until the next monitor tick.
     */
    private boolean isRuntimeTargetPackage(String packageName, long nowWallMs) {
        if (packageName == null || packageName.isEmpty()
                || targetClassifier == null
                || targetApps == null
                || targetApps.isEmpty()
                || stateStore == null) {
            return false;
        }
        try {
            return targetClassifier.isTarget(
                    packageName,
                    targetApps,
                    stateStore.isWechatInVideoChannel(),
                    stateStore.wechatInVideoChannelAt(),
                    nowWallMs
            );
        } catch (Exception ignored) {
            return targetApps.contains(packageName);
        }
    }

    private void clearActiveRestWindow() {
        activeRestStartedAt = 0L;
        activeRestStartedElapsedAt = 0L;
        activeRestStartedBootCount = -1;
        activeRestRequiredMs = 0L;
        activeRestSessionId = 0L;
        activeRestStartTargetActive = false;
        activeRestStartInteractionAvailable = false;
        activeRestStartForegroundPackage = "";
        activeRestTargetApps = null;
        restCompletionPending = false;
        if (restCheatTracker != null) restCheatTracker.reset();
    }

    private long activeRestWindowEnd() {
        if (activeRestStartedAt <= 0L
                || activeRestStartedElapsedAt <= 0L
                || activeRestRequiredMs <= 0L) return 0L;
        return RestSessionClock.wallTimeAtElapsed(
                activeRestStartedAt,
                activeRestStartedElapsedAt,
                safeRestElapsedEnd()
        );
    }

    // A cue is optional, once per session and never a completion receipt.
    private void cueIfDue(long elapsed, long generation) {
        if (machine == null || machine.getState() != BlockStateMachine.State.RESTING
                || activeRestSessionId <= 0 || stateStore == null || monitorShutdownRequested
                || !runtimeTracking.isCurrentServiceGeneration(generation)) return;
        long end = safeRestElapsedEnd();
        SharedPreferences prefs = stateStore.preferences();
        if (end == 0 || elapsed < end || elapsed - end > 15_000L
                || !prefs.getBoolean(BreakPlan.CUE, false)
                || prefs.getLong("restCuedId", 0L) == activeRestSessionId
                || prefs.getLong(PREF_REST_SESSION_ID, 0L) != activeRestSessionId
                || isCurrentRestCancellationPending()) return;
        if (prefs.edit().putLong("restCuedId", activeRestSessionId).commit()) RestGuide.vibrate(this);
    }

    private long safeRestElapsedEnd() {
        if (activeRestStartedElapsedAt <= 0L || activeRestRequiredMs <= 0L) return 0L;
        return Long.MAX_VALUE - activeRestStartedElapsedAt < activeRestRequiredMs
                ? Long.MAX_VALUE
                : activeRestStartedElapsedAt + activeRestRequiredMs;
    }

    /**
     * A terminal REST decision bypasses the normal live tick. Account only its
     * verified, unconsumed tail while REST still owns the durable checkpoint.
     * The full window is for interruption detection, never for adding usage twice.
     */
    private boolean checkpointRestUsage(TargetSessionGapReconciler.Result history) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || stateStore.isDataErasing() || activeRestSessionId <= 0L
                    || machine.getState() != BlockStateMachine.State.RESTING
                    || !BlockStateMachine.State.RESTING.name().equals(
                            stateStore.preferences().getString("blockState", ""))
                    || activeRestSessionId != stateStore.preferences().getLong(PREF_REST_SESSION_ID, 0L)) {
                return false;
            }
            if (history != null && monitoringEnabled && checkpointInitialized
                    && targetApps != null && !targetApps.isEmpty()
                    && stateStore.preferences().getBoolean("monitoringEnabled", true)) {
                long end = activeRestStartedAt + history.coverageMs;
                long elapsedEnd = activeRestStartedElapsedAt + history.coverageMs;
                long from = Math.max(checkpointWallMs, activeRestStartedAt);
                if (end > from && elapsedEnd > checkpointElapsedMs) {
                    for (TargetSessionGapReconciler.TimelineSegment segment : history.segments) {
                        if (segment.contributesUsage() && targetApps.contains(segment.foregroundPackage)) {
                            usageAccumulator.queueInterval(segment.foregroundPackage,
                                    Math.max(from, segment.startWallMs), segment.endWallMs);
                        }
                    }
                    boolean target = history.finalInteractionAvailable && history.finalTargetActive
                            && targetApps.contains(history.finalForegroundPackage);
                    recordCheckpoint(end, elapsedEnd, target,
                            history.finalInteractionAvailable, history.finalForegroundPackage);
                    usageAccumulator.restoreObservationAnchor(end, history.finalForegroundPackage, target);
                    machine.seedCheckpoint(end, target);
                }
            }
            // Leave both the pending milliseconds and in-memory cursor in place
            // on failure. A retry flushes the same amount without replaying it.
            return !usageAccumulator.hasPending() || persistStateLocked(true);
        }
    }

    /**
     * Reconstruct the current REST interval from event timestamps. Endpoint
     * sampling misses short visits between polls. Replacing the previous total
     * also handles delayed events without counting overlapping queries twice.
     */
    private RestHistoryReplayOutcome replayRestWindowHistory(long nowWallMs, long nowElapsedMs) {
        if (machine == null || machine.getState() != BlockStateMachine.State.RESTING
                || nowElapsedMs == activeRestStartedElapsedAt) {
            return RestHistoryReplayOutcome.NOT_REQUIRED;
        }

        if (!isPersistedRestClockValid(nowWallMs, nowElapsedMs)) {
            if (cancelInvalidRestOnMonitor(activeRestSessionId)) {
                return RestHistoryReplayOutcome.CANCELLED;
            }
            failClosedForIntegrity(
                    "REST_CLOCK_INVALIDATION_CANCEL_FAILED",
                    nowWallMs,
                    nowElapsedMs
            );
            return RestHistoryReplayOutcome.FAILED;
        }

        if (!hasActiveRestTargetSnapshot()) {
            failClosedForIntegrity(
                    "REST_TARGET_SNAPSHOT_MISSING",
                    nowWallMs,
                    nowElapsedMs
            );
            return RestHistoryReplayOutcome.FAILED;
        }

        long restWindowEndWallMs = activeRestWindowEnd();
        // Zero enables completion, but is not itself a receipt. The user may
        // still be in a target app while the page is waiting for confirmation.
        // Check through this observation, just as explicit submission does.
        long verifiedEndElapsedMs = nowElapsedMs;
        long verifiedEndWallMs = RestSessionClock.wallTimeAtElapsed(
                activeRestStartedAt,
                activeRestStartedElapsedAt,
                verifiedEndElapsedMs
        );
        if (activeRestStartedAt <= 0L
                || activeRestStartedElapsedAt <= 0L
                || activeRestRequiredMs <= 0L
                || restWindowEndWallMs <= activeRestStartedAt
                || verifiedEndElapsedMs <= activeRestStartedElapsedAt
                || verifiedEndWallMs <= activeRestStartedAt
                || !activeRestStartInteractionAvailable) {
            failClosedForIntegrity(
                    "REST_HISTORY_RECONCILIATION_INCOMPLETE",
                    nowWallMs,
                    nowElapsedMs
            );
            return RestHistoryReplayOutcome.FAILED;
        }

        ForegroundUsageDetector.GapQuery query = activeRestTargetApps.isEmpty()
                ? ForegroundUsageDetector.GapQuery.success(Collections.emptyList())
                : foregroundDetector.queryEventsForReconciliation(
                        Math.max(0L, activeRestStartedAt - ForegroundUsageDetector.LATE_EVENT_OVERLAP_MS),
                        verifiedEndWallMs);
        if (!query.succeeded) {
            failClosedForIntegrity(
                    "REST_HISTORY_USAGE_QUERY_" + query.failureClass,
                    nowWallMs,
                    nowElapsedMs
            );
            return RestHistoryReplayOutcome.FAILED;
        }

        long afterQueryWallMs = System.currentTimeMillis();
        long afterQueryElapsedMs = SystemClock.elapsedRealtime();
        if (!isPersistedRestClockValid(afterQueryWallMs, afterQueryElapsedMs)) {
            if (cancelInvalidRestOnMonitor(activeRestSessionId)) {
                return RestHistoryReplayOutcome.CANCELLED;
            }
            failClosedForIntegrity(
                    "REST_CLOCK_INVALIDATION_CANCEL_FAILED",
                    afterQueryWallMs,
                    afterQueryElapsedMs
            );
            return RestHistoryReplayOutcome.FAILED;
        }

        TargetSessionGapReconciler.Result result = TargetSessionGapReconciler.reconcile(
                new TargetSessionGapReconciler.Input(
                        activeRestStartedAt,
                        verifiedEndWallMs,
                        activeRestStartForegroundPackage,
                        activeRestStartTargetActive,
                        activeRestStartInteractionAvailable,
                        activeRestTargetApps,
                        query.events
                )
        );
        long verifiedTargetMs = RestCheatReplay.verifiedTargetMsDuring(
                result,
                activeRestStartedAt,
                verifiedEndWallMs
        );
        if (verifiedTargetMs < 0L) {
            failClosedForIntegrity(
                    "REST_HISTORY_RECONCILIATION_INCOMPLETE",
                    nowWallMs,
                    nowElapsedMs
            );
            return RestHistoryReplayOutcome.FAILED;
        }

        // Do not change the state until the last usage checkpoint is durable.
        restCheatTracker.reset();
        restCheatTracker.applyVerifiedTargetMs(machine.getState() == BlockStateMachine.State.RESTING,
                verifiedTargetMs);
        boolean cancelled = restCheatTracker.triggered();
        String foreground = result.finalForegroundPackage == null ? "" : result.finalForegroundPackage;
        boolean paused = !monitoringEnabled || targetApps == null || targetApps.isEmpty();
        boolean present = !foreground.isEmpty();
        boolean inTargets = activeRestTargetApps.contains(foreground);
        boolean target = result.finalTargetActive && result.finalInteractionAvailable;
        restCheatEvidence.recordWindow(paused, present, inTargets, target,
                verifiedTargetMs, afterQueryWallMs);
        timingCheck.verifiedRest(activeRestSessionId, verifiedEndElapsedMs);
        if (paused) {
            boolean self = getPackageName().equals(foreground);
            runtimeTracking.recordDetector(present, !foreground.equals(staticForegroundPackage));
            runtimeTracking.recordClassifierSignals(
                    present, inTargets, target, self, present && !inTargets && !self);
        }
        if ((paused || cancelled) && !updateStaticForegroundPackageIfCurrent(foreground)) {
            return RestHistoryReplayOutcome.FAILED;
        }
        if (cancelled) {
            return handleRestCheatCancellation(result, verifiedTargetMs)
                    ? RestHistoryReplayOutcome.CANCELLED : RestHistoryReplayOutcome.FAILED;
        }

        // A recovered session must preserve any short visits but still wait for
        // the same explicit confirmation (and final history query) as a live one.
        if (restCompletionPending && verifiedEndElapsedMs >= safeRestElapsedEnd()) {
            if (!checkpointRestUsage(result)) return RestHistoryReplayOutcome.FAILED;
            restCompletionPending = false;
        }
        return RestHistoryReplayOutcome.REPLAYED;
    }

    private void handleScreenOff(long now) {
        timingCheck.breakContinuity();
        trackPullbackOutcome(false, 0L, now);
        screenOn = false;
        interactionAvailable = false;
        foregroundDetector.reset();
        usageAccumulator.resetObservation(now);
        if (!updateStaticForegroundPackageIfCurrent("")) return;
        if (machine != null) {
            long elapsed = SystemClock.elapsedRealtime();
            machine.reconcileLeaveClock(checkpointWallMs, checkpointElapsedMs, now, elapsed);
            machine.onScreenOff(now);
            observePause(now, elapsed, true, "");
            recordCheckpoint(now, elapsed, false, false, "");
            persistState(true);
        }
        postOverlayAction(() -> overlayController.dismissAll());
    }

    private void handleScreenOn(long now) {
        screenOn = true;
        interactionAvailable = false;
        foregroundDetector.reset();
        foregroundDetector.resetCursor(Math.max(0, now - ForegroundUsageDetector.INITIAL_EVENT_LOOKBACK_MS));
        if (machine != null) {
            long elapsed = SystemClock.elapsedRealtime();
            machine.reconcileLeaveClock(checkpointWallMs, checkpointElapsedMs, now, elapsed);
            machine.onScreenOn(now);
            recordCheckpoint(now, elapsed, false, false, "");
            persistState(true);
        }
    }

    /** All commands enter the same monitor queue. Only a rest start needs an
     * external foreground observation before the guarded state transition. */
    private boolean postMonitorCommand(Runnable command) {
        return postEngineCommand("", "", ignored -> command.run());
    }

    private boolean postEngineCommand(
            String action, String token, java.util.function.Consumer<String> command) {
        Handler worker = monitorHandler;
        if (worker == null || monitorShutdownRequested) return false;
        long serviceGeneration = livenessServiceGeneration;
        return worker.post(() -> {
            if (monitorShutdownRequested || !runtimeTracking.isCurrentServiceGeneration(serviceGeneration)) return;
            String foreground = "";
            if (ACTION_BEGIN_REST.equals(action) && stateStore != null
                    && RestBeginRequestTokenStore.isPendingCurrentRequest(stateStore.preferences(), token)) {
                foreground = observeRestForeground();
            }
            synchronized (runtimeTracking) {
                // A replacement, erase, cancellation or newer token may have
                // arrived during the query. The command also rechecks its token.
                if (monitorShutdownRequested
                        || !runtimeTracking.isCurrentServiceGeneration(serviceGeneration)) return;
                command.accept(foreground);
            }
        });
    }

    /**
     * Queues REST completion on the sole state-machine owner. Usage history,
     * interruption checks and the final commit therefore cannot race a
     * monitor tick or a matching CANCEL_REST command.
     */
    public static boolean requestRestCompletion(
            long expectedSessionId,
            String activity,
            NativeFlowRestCoordinator coordinator,
            RestCompletionCallback callback
    ) {
        FlowForegroundService service = activeService;
        if (service == null || service.monitorShutdownRequested || callback == null) return false;
        Handler worker = service.monitorHandler;
        if (worker == null || !service.isProtectionServiceRuntimeActive()) return false;
        RestCompletionCallback trackedCallback = service.trackRestCompletionCallback(callback);
        synchronized (service.restCompletionCallbacksLock) {
            if (service.monitorShutdownRequested || activeService != service) return false;
            service.pendingRestCompletionCallbacks.add(trackedCallback);
        }
        boolean queued = worker.post(() -> {
            if (service.monitorShutdownRequested || activeService != service) {
                trackedCallback.onDeferred();
                return;
            }
            service.completeRestOnMonitor(
                    expectedSessionId,
                    activity,
                    coordinator,
                    trackedCallback
            );
        });
        if (!queued) trackedCallback.onDeferred();
        // Once registered, every path completes the callback asynchronously
        // or defers it, so the caller must not reject it a second time.
        return true;
    }

    /**
     * Queues REST cancellation on the sole state-machine owner. The caller is
     * notified only after the monitor has either changed the REST state or
     * rejected the request as stale; posting an intent alone is not success.
     */
    public static boolean requestRestCancellation(
            long expectedRestSessionId,
            String beginRequestToken,
            RestCancellationCallback callback
    ) {
        FlowForegroundService service = activeService;
        if (service == null || service.monitorShutdownRequested || callback == null) return false;
        Handler worker = service.monitorHandler;
        if (worker == null || !service.isProtectionServiceRuntimeActive()) return false;

        TrackedRestCancellationCallback trackedCallback =
                service.trackRestCancellationCallback(callback);
        synchronized (service.restCancellationCallbacksLock) {
            if (service.monitorShutdownRequested || activeService != service) return false;
            service.pendingRestCancellationCallbacks.add(trackedCallback);
        }
        boolean queued = worker.post(() -> {
            if (!trackedCallback.start()) return;
            if (service.monitorShutdownRequested || activeService != service) {
                trackedCallback.onDeferred();
                return;
            }
            // cancelRestOnMonitor acquires the shared clock/token locks in a
            // single canonical order. Do not hold the token lock here or a
            // concurrent BEGIN could invert that order.
            boolean cancelled = service.cancelRestOnMonitor(
                    expectedRestSessionId,
                    beginRequestToken
            );
            if (!cancelled) {
                trackedCallback.onRejected(
                        "休息状态或请求已变化，未退出休息模式，请返回后重试。"
                );
                return;
            }
            service.notificationController.updateServiceNotification(service.snapshot());
            service.startMonitorLoop(MonitorLivenessDiagnostics.LOOP_REASON_ENGINE_COMMAND_START);
            trackedCallback.onCancelled();
        });
        if (!queued) trackedCallback.onDeferred();
        // After registration, every path delivers one result or a deferred
        // outcome. Returning true prevents the caller from rejecting twice.
        return true;
    }

    private TrackedRestCancellationCallback trackRestCancellationCallback(
            RestCancellationCallback delegate
    ) {
        return new TrackedRestCancellationCallback(delegate);
    }

    /** Linearizes monitor execution against service-destroy deferral. */
    private final class TrackedRestCancellationCallback implements RestCancellationCallback {
        private final RestCancellationCallback delegate;
        private final RestCancellationCallbackGate lifecycle =
                new RestCancellationCallbackGate();

        TrackedRestCancellationCallback(RestCancellationCallback delegate) {
            this.delegate = delegate;
        }

        boolean start() {
            return lifecycle.start();
        }

        void deferIfPending() {
            if (!lifecycle.deferIfPending()) return;
            deliver(delegate::onDeferred);
        }

        private void finish(Runnable notification) {
            if (!lifecycle.finish()) return;
            deliver(notification);
        }

        private void deliver(Runnable notification) {
            synchronized (restCancellationCallbacksLock) {
                pendingRestCancellationCallbacks.remove(this);
            }
            notification.run();
        }

        @Override public void onCancelled() {
            finish(delegate::onCancelled);
        }

        @Override public void onDeferred() {
            finish(delegate::onDeferred);
        }

        @Override public void onRejected(String message) {
            finish(() -> delegate.onRejected(message));
        }
    }

    private RestCompletionCallback trackRestCompletionCallback(
            RestCompletionCallback delegate
    ) {
        AtomicBoolean delivered = new AtomicBoolean(false);
        return new RestCompletionCallback() {
            private void finish(Runnable notification) {
                if (!delivered.compareAndSet(false, true)) return;
                synchronized (restCompletionCallbacksLock) {
                    pendingRestCompletionCallbacks.remove(this);
                }
                notification.run();
            }

            @Override public void onSuccess(NativeFlowRestCoordinator.Result result) {
                finish(() -> delegate.onSuccess(result));
            }

            @Override public void onDeferred() {
                finish(delegate::onDeferred);
            }

            @Override public void onRejected(String message, Exception error) {
                finish(() -> delegate.onRejected(message, error));
            }
        };
    }

    private void completeRestOnMonitor(
            long expectedSessionId,
            String activity,
            NativeFlowRestCoordinator coordinator,
            RestCompletionCallback callback
    ) {
        SharedPreferences preferences = stateStore.preferences();
        String persistedState = preferences.getString(
                "blockState", BlockStateMachine.State.IDLE.name()
        );
        long activeSessionId = preferences.getLong(PREF_REST_SESSION_ID, 0L);
        long restStartedAt = preferences.getLong(PREF_REST_STARTED_AT, 0L);
        long restStartedElapsedAt = preferences.getLong(PREF_REST_STARTED_ELAPSED_AT, 0L);
        int restStartedBootCount = preferences.getInt(PREF_REST_STARTED_BOOT_COUNT, -1);
        long restRequiredMs = preferences.getLong(PREF_REST_REQUIRED_MS, 0L);
        long completionRequestElapsedMs = SystemClock.elapsedRealtime();
        long nowWallMs = System.currentTimeMillis();
        if (expectedSessionId == activeRestSessionId && isCurrentRestCancellationPending()) {
            callback.onDeferred();
            return;
        }

        RestCompletionHistoryGate.Decision preliminary = evaluateRestHistoryGate(
                preferences,
                expectedSessionId,
                nowWallMs,
                completionRequestElapsedMs,
                false,
                -1L,
                0L
        );
        if (preliminary == RestCompletionHistoryGate.Decision.SESSION_MISMATCH) {
            callback.onRejected("休息会话已变化，请返回后重试。", null);
            return;
        }
        if (BlockStateMachine.State.RESTING.name().equals(persistedState)
                && !isPersistedRestClockValid(nowWallMs, completionRequestElapsedMs)) {
            rejectInvalidRestCompletion(activeSessionId, callback);
            return;
        }
        if (preliminary == RestCompletionHistoryGate.Decision.NOT_READY) {
            callback.onRejected("休息尚未完成，请继续完成本次引导。",
                    new NativeFlowRestCoordinator.RestPendingException());
            return;
        }

        // A retry after a successful commit is idempotent and needs no second
        // history query. No new points or session can be created here.
        if (preliminary == RestCompletionHistoryGate.Decision.ALLOW) {
            completeAfterVerifiedHistory(
                    preferences, expectedSessionId, coordinator, activity, callback);
            return;
        }

        ProtectionRuntimeHealthEvaluator.Result runtimeHealth =
                getCurrentProtectionRuntimeHealth();
        if (RestCompletionIntegrityGate.evaluate(persistedState, runtimeHealth)
                        != RestCompletionIntegrityGate.Decision.ALLOW
                || !runtimeHealth.serviceRuntimeActive
                || machine == null
                || machine.getState() != BlockStateMachine.State.RESTING
                || activeRestSessionId != expectedSessionId
                || activeRestStartedAt != restStartedAt
                || activeRestStartedElapsedAt != restStartedElapsedAt
                || activeRestStartedBootCount != restStartedBootCount
                || activeRestRequiredMs != restRequiredMs
                || foregroundDetector == null
                || targetApps == null
                || !hasActiveRestTargetSnapshot()) {
            callback.onDeferred();
            return;
        }

        TargetSessionGapReconciler.Result history = null;
        long verifiedTargetMs = -1L;
        boolean historyComplete = false;
        long queryEndElapsedMs = completionRequestElapsedMs;
        long queryEndWallMs = RestSessionClock.wallTimeAtElapsed(
                restStartedAt,
                restStartedElapsedAt,
                queryEndElapsedMs
        );
        try {
            if (queryEndWallMs <= restStartedAt
                    || !isPersistedRestClockValid(nowWallMs, completionRequestElapsedMs)) {
                rejectInvalidRestCompletion(activeSessionId, callback);
                return;
            }
            ForegroundUsageDetector.GapQuery query = activeRestTargetApps.isEmpty()
                    ? ForegroundUsageDetector.GapQuery.success(Collections.emptyList())
                    : foregroundDetector.queryEventsForReconciliation(
                            Math.max(0L, restStartedAt - ForegroundUsageDetector.LATE_EVENT_OVERLAP_MS),
                            queryEndWallMs);
            if (query.succeeded && activeRestStartInteractionAvailable) {
                history = TargetSessionGapReconciler.reconcile(
                        new TargetSessionGapReconciler.Input(
                                restStartedAt,
                                queryEndWallMs,
                                activeRestStartForegroundPackage,
                                activeRestStartTargetActive,
                                activeRestStartInteractionAvailable,
                                activeRestTargetApps,
                                query.events
                        )
                );
                verifiedTargetMs = RestCheatReplay.verifiedTargetMsDuring(
                        history,
                        restStartedAt,
                        queryEndWallMs
                );
                historyComplete = history != null
                        && history.status == TargetSessionGapReconciler.Status.SUCCESS
                        && history.coverageMs == queryEndWallMs - restStartedAt
                        && verifiedTargetMs >= 0L;
            }
        } catch (Exception error) {
            Log.w("FlowForegroundService", "REST completion history query failed", error);
        }

        long verificationWallMs = System.currentTimeMillis();
        long verificationElapsedMs = SystemClock.elapsedRealtime();
        if (!isPersistedRestClockValid(verificationWallMs, verificationElapsedMs)) {
            rejectInvalidRestCompletion(activeSessionId, callback);
            return;
        }
        long unverifiedTailMs = Math.max(0L, verificationElapsedMs - queryEndElapsedMs);
        RestCompletionHistoryGate.Decision decision = evaluateRestHistoryGate(
                preferences,
                expectedSessionId,
                verificationWallMs,
                verificationElapsedMs,
                historyComplete,
                verifiedTargetMs,
                unverifiedTailMs
        );
        if (stopCompletionForDecision(decision, history, verifiedTargetMs, callback)) return;
        if (!checkpointRestUsage(history)) {
            callback.onDeferred();
            return;
        }

        // Re-check liveness after the potentially slow UsageEvents query. The
        // Handler still owns all transitions, and no reward is written if the
        // worker became unhealthy while evidence was collected.
        ProtectionRuntimeHealthEvaluator.Result finalHealth =
                getCurrentProtectionRuntimeHealth();
        if (RestCompletionIntegrityGate.evaluate(
                        preferences.getString("blockState", BlockStateMachine.State.IDLE.name()),
                        finalHealth
                ) != RestCompletionIntegrityGate.Decision.ALLOW
                || !finalHealth.serviceRuntimeActive
                || monitorShutdownRequested
                || activeService != this) {
            callback.onDeferred();
            return;
        }
        long commitGateWallMs = System.currentTimeMillis();
        long commitGateElapsedMs = SystemClock.elapsedRealtime();
        if (!isPersistedRestClockValid(commitGateWallMs, commitGateElapsedMs)) {
            rejectInvalidRestCompletion(activeSessionId, callback);
            return;
        }
        RestCompletionHistoryGate.Decision commitDecision = evaluateRestHistoryGate(
                preferences,
                expectedSessionId,
                commitGateWallMs,
                commitGateElapsedMs,
                historyComplete,
                verifiedTargetMs,
                Math.max(0L, commitGateElapsedMs - queryEndElapsedMs)
        );
        if (stopCompletionForDecision(
                commitDecision,
                history,
                verifiedTargetMs,
                callback
        )) return;
        completeAfterVerifiedHistory(
                preferences, expectedSessionId, coordinator, activity, callback);
    }

    private void rejectInvalidRestCompletion(
            long expectedSessionId,
            RestCompletionCallback callback
    ) {
        long nowWallMs = System.currentTimeMillis();
        long nowElapsedMs = SystemClock.elapsedRealtime();
        if (!cancelInvalidRestOnMonitor(expectedSessionId)) {
            failClosedForIntegrity(
                    "REST_CLOCK_INVALIDATION_CANCEL_FAILED",
                    nowWallMs,
                    nowElapsedMs
            );
            callback.onDeferred();
            return;
        }
        callback.onRejected(
                "休息计时已失效，保护状态已恢复；请重新开始休息。",
                new NativeFlowRestCoordinator.RestPendingException()
        );
    }

    private RestCompletionHistoryGate.Decision evaluateRestHistoryGate(
            SharedPreferences preferences,
            long expectedSessionId,
            long nowWallMs,
            long nowElapsedMs,
            boolean historyComplete,
            long verifiedTargetMs,
            long unverifiedTailMs
    ) {
        return RestCompletionHistoryGate.evaluate(
                preferences.getString("blockState", BlockStateMachine.State.IDLE.name()),
                expectedSessionId,
                preferences.getLong(PREF_REST_SESSION_ID, 0L),
                preferences.getLong(PREF_COMPLETED_REST_SESSION_ID, -1L),
                preferences.getLong(PREF_REST_STARTED_AT, 0L),
                preferences.getLong(PREF_REST_STARTED_ELAPSED_AT, 0L),
                preferences.getInt(PREF_REST_STARTED_BOOT_COUNT, -1),
                preferences.getLong(PREF_REST_REQUIRED_MS, 0L),
                nowWallMs,
                nowElapsedMs,
                RestSessionClock.currentBootCount(this),
                preferences.getLong(PREF_REST_CLOCK_INVALIDATED_SESSION_ID, 0L),
                historyComplete,
                verifiedTargetMs,
                unverifiedTailMs
        );
    }

    private boolean stopCompletionForDecision(
            RestCompletionHistoryGate.Decision decision,
            TargetSessionGapReconciler.Result history,
            long verifiedTargetMs,
            RestCompletionCallback callback
    ) {
        switch (decision) {
            case ALLOW:
                return false;
            case DEFER:
                callback.onDeferred();
                return true;
            case SESSION_MISMATCH:
                callback.onRejected("休息会话已变化，请返回后重试。", null);
                return true;
            case NOT_READY:
                callback.onRejected(
                        "休息尚未完成，请继续完成本次引导。",
                        new NativeFlowRestCoordinator.RestPendingException()
                );
                return true;
            case CHEATED:
                if (machine == null || machine.getState() != BlockStateMachine.State.RESTING) {
                    callback.onDeferred();
                    return true;
                }
                if (!handleRestCheatCancellation(history, verifiedTargetMs)) {
                    callback.onDeferred();
                    return true;
                }
                callback.onRejected(
                        "检测到休息期间使用目标应用，本次休息已取消。", null
                );
                return true;
            default:
                callback.onDeferred();
                return true;
        }
    }

    private void completeAfterVerifiedHistory(
            SharedPreferences preferences,
            long expectedSessionId,
            NativeFlowRestCoordinator coordinator,
            String activity,
            RestCompletionCallback callback
    ) {
        try {
            NativeFlowRestCoordinator.Result result;
            synchronized (runtimeTracking) {
                if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) {
                    callback.onDeferred();
                    return;
                }
                result = coordinator.complete(preferences, activity, expectedSessionId);
            }
            if (result.needServiceRefresh) {
                try {
                    load();
                    persistState(true);
                    notificationController.updateServiceNotification(snapshot());
                    postOverlayAction(() -> overlayController.dismissAll());
                } catch (Exception refreshError) {
                    // The committed REST/DB state is authoritative. A refresh
                    // failure must not turn a successful settlement into a
                    // second attempt that awards points again.
                    Log.w("FlowForegroundService",
                            "Service refresh failed after REST completion", refreshError);
                }
            }
            callback.onSuccess(result);
        } catch (NativeFlowRestCoordinator.RestPendingException pending) {
            callback.onRejected("休息尚未完成，请继续完成本次引导。", pending);
        } catch (Exception error) {
            callback.onRejected("保存休息记录失败", error);
        }
    }

    /** Overlay/View state is owned by the main Looper, never by the monitor. */
    private void postOverlayAction(Runnable action) {
        if (monitorShutdownRequested) return;
        mainHandler.post(() -> {
            if (!monitorShutdownRequested && overlayController != null) action.run();
        });
    }

    static void requestBlockedEmergency(FlowOverlayController.EmergencyUnlockCompletion completion) {
        FlowForegroundService service = activeService;
        if (service == null || service.monitorShutdownRequested) {
            completion.onComplete(false);
            return;
        }
        service.requestEmergencyUnlock(completion);
    }

    private void requestEmergencyUnlock(
            FlowOverlayController.EmergencyUnlockCompletion completion
    ) {
        if (completion == null) return;
        Handler worker = monitorHandler;
        if (worker == null || monitorShutdownRequested) {
            completion.onComplete(false);
            return;
        }
        long serviceGeneration = livenessServiceGeneration;
        if (!worker.post(() -> completion.onComplete(
                performEmergencyUnlockIfCurrent(serviceGeneration)
        ))) {
            completion.onComplete(false);
        }
    }

    private boolean performEmergencyUnlockIfCurrent(long serviceGeneration) {
        synchronized (runtimeTracking) {
            if (monitorShutdownRequested
                    || !runtimeTracking.isCurrentServiceGeneration(serviceGeneration)) {
                return false;
            }
            return performEmergencyUnlock();
        }
    }

    /** Called on the monitor with runtimeTracking held, never on the overlay's UI thread. */
    private boolean performEmergencyUnlock() {
        if (machine == null || stateStore == null || !monitoringEnabled
                || machine.getState() != BlockStateMachine.State.BLOCKED
                || !persistStateLocked(true)) return false;
        int boot = RestSessionClock.currentBootCount(this);
        long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        // Keep the live state BLOCKED until the daily allowance, deadline and
        // restart checkpoint are all durable. Never grant on a partial write.
        if (!EmergencyUnlockManager.tryUnlock(stateStore.preferences(), now, elapsed, boot)) return false;
        String blocked = machine.getBlockedPackage();
        forgetPause();
        clearPromptNotification();
        if (observationStartElapsed > 0L) clearPullbackTracker();
        machine.emergencyUnlock(now, EMERGENCY_GRACE_MS);
        machine.attachAccessClock(new AccessWindowClock(elapsed, boot, EMERGENCY_GRACE_MS, 0L),
                now, elapsed);
        usageAccumulator.restoreObservationAnchor(now, "", false);
        recordCheckpoint(now, elapsed, false, false, "");
        publishStateLocked();
        repository.log("emergency_unlock", blocked, "", EMERGENCY_GRACE_MS / 1000L, "");
        return true;
    }

    private void trackPullbackOutcome(boolean isTarget, long targetDeltaMs, long now) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || machine == null || machine.getState() == BlockStateMachine.State.RESTING
                    || pullbackCoordinator == null || !pullbackCoordinator.isActive()) {
                return;
            }
            PullbackSessionCoordinator.Snapshot previousSnapshot =
                    pullbackCoordinator.snapshot();
            AccessWindowClock clock = machine.accessClock();
            long deadline = machine.getGraceUntil();
            if (previousSnapshot.resolved) return;
            if (observationStartElapsed > 0L) {
                // Unlike pre-v17 access windows this observation cannot exempt any usage.
                // Project verified intervals onto the original monotonic timeline.
                if (machine.getState() == BlockStateMachine.State.GRACE || observationWallOffset == 0L) return;
                now = previousSnapshot.startedAt + (now - observationWallOffset - observationStartElapsed);
                deadline = previousSnapshot.startedAt + OBSERVATION_MS;
            } else if (deadline <= 0L) {
                return;
            } else if (clock != null && clock.duration > 0L) {
                // Never attach an older observation to a new or emergency window.
                if (clock.restId != previousSnapshot.sessionId) return;
                // Keep the observation on its original timeline across wall-clock edits.
                long originalEnd = previousSnapshot.startedAt + clock.duration;
                now += originalEnd - deadline;
                deadline = originalEnd;
            }
            PullbackSessionCoordinator.UpdateResult result = pullbackCoordinator.update(
                    isTarget, targetDeltaMs, now, deadline, null);
            if (!result.returnObservedNow && !result.resolvedNow) return;

            // Persist each edge synchronously and idempotently before committing
            // the tracker flags. If the process dies between the Room transaction
            // and SharedPreferences checkpoint, restore replays the edge and Room
            // ignores it rather than losing or double-counting the statistic.
            long sessionId = pullbackCoordinator.currentSessionId();
            if (repository == null) {
                pullbackCoordinator.restore(previousSnapshot);
                return;
            }
            try {
                if (result.returnObservedNow) {
                    repository.recordPostRestReturnOnce(sessionId);
                }
                if (result.resolvedNow) {
                    repository.recordPullbackOutcomeOnce(
                            result.success, result.targetSeconds, sessionId
                    );
                }
            } catch (RuntimeException error) {
                pullbackCoordinator.restore(previousSnapshot);
                Log.e("FlowForegroundService", "Could not persist pullback event", error);
                return;
            }
            // The tick has not advanced its replay cursor yet. Persist both at the end.
            pullbackCheckpointDue = true;
        }
    }

    private void restorePullbackTrackerFromSnapshot(PullbackSessionCoordinator.Snapshot snapshot) {
        if (!snapshot.present || snapshot.sessionId <= 0L) {
            pullbackCoordinator.clear();
            return;
        }
        pullbackCoordinator.restore(snapshot);
    }

    private void clearPullbackTracker() {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || pullbackCoordinator == null
                    || stateStore == null) {
                return;
            }
            observationStartElapsed = 0L;
            pullbackCoordinator.clear();
            stateStore.clearPullbackSession();
        }
    }

    private boolean clearActiveRestSessionIfCurrent() {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || stateStore == null) {
                return false;
            }
            stateStore.clearActiveRestSession();
            return true;
        }
    }

    private boolean isInteractionAvailable() {
        return screenOn && (keyguardManager == null || !keyguardManager.isKeyguardLocked());
    }

    private void startMonitorLoop(String reason) {
        if (monitorLoop == null || monitorLoop.isShutdown()) return;
        runtimeTracking.recordMonitorLoopStart(livenessServiceGeneration, reason);
        monitorLoop.start();
    }

    private void stopMonitorLoop(String reason) {
        if (monitorLoop == null || monitorLoop.isShutdown()) return;
        runtimeTracking.recordMonitorLoopStop(livenessServiceGeneration, reason);
        monitorLoop.stop();
    }

    private static String toSafeStartAction(String action) {
        if (action == null || ACTION_START.equals(action)) {
            return MonitorLivenessDiagnostics.ACTION_START;
        }
        if (ACTION_RELOAD.equals(action)) {
            return MonitorLivenessDiagnostics.ACTION_RELOAD;
        }
        if (ACTION_STOP.equals(action)) {
            return MonitorLivenessDiagnostics.ACTION_STOP;
        }
        if (ACTION_BEGIN_REST.equals(action)) {
            return MonitorLivenessDiagnostics.ACTION_BEGIN_REST;
        }
        if (ACTION_COMPLETE_REST.equals(action)) {
            return MonitorLivenessDiagnostics.ACTION_COMPLETE_REST;
        }
        if (ACTION_CANCEL_REST.equals(action)) {
            return MonitorLivenessDiagnostics.ACTION_CANCEL_REST;
        }
        return MonitorLivenessDiagnostics.ACTION_UNKNOWN;
    }

    private static final class HandlerScheduler implements FlowMonitorLoop.Scheduler {
        private final Handler handler;
        private final long serviceGeneration;

        HandlerScheduler(Handler handler, long serviceGeneration) {
            this.handler = handler;
            this.serviceGeneration = serviceGeneration;
        }

        @Override public void removeCallbacks(Runnable runnable) {
            handler.removeCallbacks(runnable);
            runtimeTracking.cancelPendingCallbackDeadline(serviceGeneration);
        }

        @Override public void post(Runnable runnable) {
            handler.post(runnable);
        }

        @Override public void postDelayed(Runnable runnable, long delayMs) {
            long scheduledElapsedMs = SystemClock.elapsedRealtime();
            boolean armed = handler.postDelayed(runnable, delayMs);
            if (armed) {
                runtimeTracking.recordCallbackScheduled(
                        serviceGeneration,
                        scheduledElapsedMs,
                        scheduledElapsedMs + delayMs
                );
            }
        }
    }

    private static final class MonitorHeartbeat {
        private static final MonitorHeartbeat EMPTY = new MonitorHeartbeat(0L, 0L, 0L);

        private final long serviceGeneration;
        private final long completedElapsedMs;
        private final long completedWallMs;

        private MonitorHeartbeat(long serviceGeneration, long completedElapsedMs,
                long completedWallMs) {
            this.serviceGeneration = serviceGeneration;
            this.completedElapsedMs = completedElapsedMs;
            this.completedWallMs = completedWallMs;
        }
    }

    /** Invalidate even a queued teardown write before removing all local user data. */
    static void invalidateForDataClear() {
        synchronized (runtimeTracking) {
            runtimeTracking.clearedGeneration = runtimeTracking.currentServiceGeneration();
            runtimeTracking.liveness.clearDelayHistory();
            runtimeTracking.deactivateServiceGeneration(runtimeTracking.clearedGeneration);
            activeService = null;
            staticState = BlockStateMachine.State.IDLE;
            staticSessionMs = 0L;
            staticGraceUntil = 0L;
            staticBlockedPackage = "";
            staticForegroundPackage = "";
            staticProtectionIntegrityFailureReason = "";
            staticLastTickAt = 0L;
            staticLastUsageEventAt = 0L;
            publishRuntimeConfigurationSnapshotLocked(Collections.emptySet(), false, 25, true);
        }
    }

    private void restoreUsageIfNeeded() {
        if (!usageRestoreDue || repository == null || stateStore.isDataErasing()) return;
        applyUsage(UsageCheckpoint.read(stateStore.preferences()));
    }

    private void applyUsage(UsageCheckpoint checkpoint) {
        try {
            checkpoint.apply(repository.dao());
            usageRestoreDue = false;
        } catch (RuntimeException error) {
            // The durable cursor still owns these totals. Retrying cannot double-add.
            usageRestoreDue = true;
            Log.w("FlowForegroundService", "Usage checkpoint will be retried", error);
        }
    }

    private void onStateChanged(BlockStateMachine.State state, String pkg) {
        if (isEarlyStage(state)) {
            if (promptKey.isEmpty()) promptKey = java.util.UUID.randomUUID().toString();
        } else {
            forgetPause();
            clearPromptNotification();
        }
        if (isEarlyStage(state) || state == BlockStateMachine.State.BLOCKED) {
            pendingStateTransitions.add(new PendingStateTransition(
                    state, pkg, machine == null ? 0L : machine.getSessionMs()
            ));
        }
    }

    private void enqueuePendingStateTransitionsLocked() {
        if (pendingStateTransitions.isEmpty()) return;
        for (PendingStateTransition transition : pendingStateTransitions) {
            if (repository != null) {
                if (transition.state == BlockStateMachine.State.PERCEPTION
                        || transition.state == BlockStateMachine.State.COGNITION) {
                    repository.recordIntervention();
                } else if (transition.state == BlockStateMachine.State.BLOCKED) {
                    repository.log(
                            "block_attempt",
                            transition.packageName,
                            "",
                            transition.sessionMs / 1000L,
                            ""
                    );
                    repository.recordBlock();
                }
            }
        }
        // Keep every historical count, but only present the current stage. Two
        // rounds can cross the same threshold within one recovered interval.
        PendingStateTransition latest = pendingStateTransitions.get(pendingStateTransitions.size() - 1);
        if (latest.state == staticState) postStateTransitionFeedback(latest);
        pendingStateTransitions.clear();
    }

    /** A restored stage may need its controls again, independently of threshold accounting. */
    private void postStateTransitionFeedback(PendingStateTransition transition) {
        long serviceGeneration = livenessServiceGeneration;
        String key = promptKey;
        // Start the attachment window on the UI thread. A busy queue must not
        // consume the timeout before the first show request even runs.
        mainHandler.post(() -> mainHandler.postDelayed(() -> {
            synchronized (runtimeTracking) {
                if (!runtimeTracking.isCurrentServiceGeneration(serviceGeneration)
                        || monitorShutdownRequested || transition.state != staticState
                        || !key.equals(promptKey) || !isInteractionAvailable()
                        || !isRuntimeTarget(staticForegroundPackage)) {
                    return;
                }
            }
            boolean visible = overlayController != null
                    && overlayController.isStageVisible(transition.state);
            if (isEarlyStage(transition.state)) {
                boolean first = transition.state == BlockStateMachine.State.PERCEPTION;
                int level = first ? 1 : 2;
                if (overlayController != null && overlayController.promptAlreadyHandled(level, key)) {
                    clearPromptNotification();
                    return;
                }
                int minutes = staticLimitMinutes;
                boolean posted = notificationController.prompt(
                        first ? "本轮已用满 " + BreakPlan.duration(minutes * 48L)
                                : minutes + " 分钟到了，歇一下吗？",
                        BreakPlan.notificationMessage(first, minutes), visible, key, restSeconds);
                if (!visible && posted && overlayController != null) {
                    overlayController.useNotificationFallback(level, key);
                }
                if (visible || posted) prompted(transition.state, key);
                if (!first && visible) vibrate(new long[]{0, 80, 70, 80});
            } else if (transition.state == BlockStateMachine.State.BLOCKED) {
                notificationController.alert("先在这里停一下", "休息 " + BreakPlan.rest(restSeconds)
                        + "，下一轮重新计时。", true, visible);
                vibrate(new long[]{0, 140, 80, 140});
            }
        }, 300L));
    }

    private static final class PendingStateTransition {
        final BlockStateMachine.State state;
        final String packageName;
        final long sessionMs;

        PendingStateTransition(BlockStateMachine.State state, String packageName, long sessionMs) {
            this.state = state;
            this.packageName = packageName == null ? "" : packageName;
            this.sessionMs = Math.max(0L, sessionMs);
        }
    }

    /**
     * 发送高优先级提醒通知，导航目标根据当前 machine 状态决定。
     * 保持原 Service 私有方法的语义：BLOCKED 时跳转 rest，否则 dashboard。
     */
    private void alert(String title, String body) {
        boolean blocked = machine != null && machine.getState() == BlockStateMachine.State.BLOCKED;
        notificationController.alert(title, body, blocked);
    }

    private void persistState() {
        persistState(false);
    }

    private void persistState(boolean force) {
        synchronized (runtimeTracking) {
            persistStateLocked(force);
        }
    }

    /** Must be called while holding runtimeTracking. */
    private boolean persistStateLocked(boolean force) {
        if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return false;
        publishStateLocked();
        if (stateStore == null || machine == null || pullbackCoordinator == null) return false;
        if (stateStore.isDataErasing()) {
            if (usageAccumulator != null) usageAccumulator.clearPending();
            return false;
        }
        long nowElapsedMs = SystemClock.elapsedRealtime();
        if (!CheckpointPersistenceGate.shouldPersist(
                lastCheckpointPersistElapsedMs,
                nowElapsedMs,
                force || pullbackCheckpointDue
        )) {
            return false;
        }
        restoreUsageIfNeeded();
        UsageCheckpoint usage = null;
        if (repository != null && usageAccumulator != null && usageAccumulator.hasPending()) {
            usage = UsageCheckpoint.read(stateStore.preferences());
            if (!usageRestoreDue) usage.trimAfterSuccess(FlowRepository.today());
            try {
                usage.append(usageAccumulator.pendingSnapshot(), repository.dao());
            } catch (RuntimeException error) {
                Log.w("FlowForegroundService", "Keeping pending usage for the next checkpoint", error);
                return false;
            }
        }
        boolean durable = stateStore.persistCheckpoint(
                machine,
                pullbackCoordinator.snapshot(),
                new FlowServiceStateStore.Checkpoint(
                        checkpointWallMs,
                        checkpointElapsedMs,
                        checkpointTargetActive,
                        checkpointInteractionAvailable,
                        checkpointForegroundPackage
                ),
                usage == null ? null : usage.encode()
        );
        timingCheck.checkpoint(durable);
        if (!durable) return false;
        if (usage != null) {
            usageAccumulator.clearPending();
            applyUsage(usage);
        }
        pullbackCheckpointDue = false;
        lastCheckpointPersistElapsedMs = nowElapsedMs;
        enqueuePendingStateTransitionsLocked();
        return true;
    }

    private void publishState() {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) return;
            publishStateLocked();
        }
    }

    private boolean publishLoadedStateIfCurrent(String foregroundPackage) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)
                    || machine == null) {
                return false;
            }
            staticForegroundPackage = foregroundPackage == null ? "" : foregroundPackage;
            publishStateLocked();
            return true;
        }
    }

    private boolean updateStaticForegroundPackageIfCurrent(String foregroundPackage) {
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(livenessServiceGeneration)) {
                return false;
            }
            staticForegroundPackage = foregroundPackage == null ? "" : foregroundPackage;
            return true;
        }
    }

    private void publishStateLocked() {
        if (machine == null) return;
        staticState = machine.getState();
        staticSessionMs = machine.getSessionMs();
        staticGraceUntil = machine.getGraceUntil();
        staticBlockedPackage = machine.getBlockedPackage();
        staticLimitMinutes = limitMinutes;
        staticTargetAppsEmpty = targetApps == null || targetApps.isEmpty();
    }

    public static BlockStateMachine.State getState() { return staticState; }
    public static long getSessionSeconds() { return staticSessionMs / 1000L; }
    // The bridge reads the persisted session under the REST locks. Only substitute a
    // live counter from a matching, fresh engine. Do not acquire runtimeTracking
    // here: service writers take that lock before the REST locks.
    static long displaySessionSeconds(String state, long persistedMs) {
        MonitorHeartbeat heartbeat = staticMonitorHeartbeat;
        long age = SystemClock.elapsedRealtime() - heartbeat.completedElapsedMs;
        if (staticServiceRuntimeActive && staticRuntimeProtectionConfig.monitoringEnabled
                && !staticTargetAppsEmpty && staticProtectionIntegrityFailureReason.isEmpty()
                && heartbeat.completedElapsedMs > 0L && age >= 0L
                && age < ProtectionRuntimeHealthEvaluator.SERVICE_HEARTBEAT_STALE_MS
                && staticState.name().equals(state)
                && staticState != BlockStateMachine.State.RESTING
                && staticState != BlockStateMachine.State.GRACE) {
            long seconds = getSessionSeconds();
            if (heartbeat == staticMonitorHeartbeat) return seconds;
        }
        return Math.max(0L, persistedMs / 1000L);
    }
    public static long getGraceUntil() { return staticGraceUntil; }
    public static String getBlockedPackage() { return staticBlockedPackage; }
    public static long getLastTickAt() { return staticLastTickAt; }
    public static long getLastUsageEventAt() { return staticLastUsageEventAt; }
    public static String getForegroundPackage() { return staticForegroundPackage; }
    static boolean isCurrentPrompt(String key) {
        FlowForegroundService service = activeService;
        return service != null && !service.monitorShutdownRequested && key != null && !key.isEmpty()
                && key.equals(service.promptKey) && isEarlyStage(staticState)
                && staticRuntimeProtectionConfig.monitoringEnabled && staticProtectionIntegrityFailureReason.isEmpty();
    }

    static boolean isRuntimeTarget(String packageName) {
        return staticRuntimeProtectionConfig.targetApps.contains(packageName);
    }
    public static boolean isProtectionServiceRuntimeActive() {
        synchronized (runtimeTracking) {
            return staticServiceRuntimeActive;
        }
    }
    public static boolean isMonitorThreadAlive() {
        synchronized (runtimeTracking) {
            HandlerThread thread = staticMonitorThreadRef;
            return staticServiceRuntimeActive && thread != null && thread.isAlive();
        }
    }
    static String timingObservation(SharedPreferences prefs) {
        FlowForegroundService service = activeService;
        if (service == null || !staticServiceRuntimeActive) return "NO_RECENT_SAMPLE";
        long session = prefs.getLong(PREF_REST_SESSION_ID, 0L);
        boolean targets = session > 0L
                && !prefs.getStringSet(PREF_REST_TARGET_APPS, Collections.emptySet()).isEmpty();
        return service.timingCheck.observation(SystemClock.elapsedRealtime(), session,
                prefs.getLong(PREF_REST_STARTED_ELAPSED_AT, 0L), targets && service.isInteractionAvailable());
    }

    public static ProtectionRuntimeHealthEvaluator.Result getCurrentProtectionRuntimeHealth() {
        synchronized (runtimeTracking) {
            long capturedServiceGeneration = runtimeTracking.currentServiceGeneration();
            MonitorHeartbeat heartbeat = currentMonitorHeartbeatLocked(capturedServiceGeneration);
            boolean serviceRuntimeActive = staticServiceRuntimeActive;
            HandlerThread monitorThread = staticMonitorThreadRef;
            boolean monitorThreadAlive = serviceRuntimeActive
                    && monitorThread != null
                    && monitorThread.isAlive();
            long nowElapsedMs = SystemClock.elapsedRealtime();
            String integrityFailureReason = staticProtectionIntegrityFailureReason;
            FlowForegroundService service = activeService;
            if (integrityFailureReason.isEmpty() && serviceRuntimeActive && service != null
                    && service.livenessServiceGeneration == capturedServiceGeneration) {
                integrityFailureReason = service.timingCheck.failure(nowElapsedMs,
                        staticRuntimeProtectionConfig.monitoringEnabled, staticState);
            }
            return evaluateRuntimeHealthSnapshot(
                    capturedServiceGeneration,
                    runtimeTracking.currentServiceGeneration(),
                    serviceRuntimeActive,
                    monitorThreadAlive,
                    heartbeat.serviceGeneration,
                    heartbeat.completedElapsedMs,
                    nowElapsedMs,
                    integrityFailureReason
            );
        }
    }
    public static boolean isProtectionRuntimeHealthy() {
        return getCurrentProtectionRuntimeHealth().isHealthy();
    }
    /**
     * Prevent a stale persisted BLOCKED state from being converted into a
     * rest session after the current protection runtime loses liveness.
     * Non-BLOCKED states retain the existing manual/restoration semantics.
     */
    public static boolean isRestEntryAllowedForState(String persistedState) {
        return BlockedRestEntryGate.isAllowed(
                persistedState,
                isProtectionRuntimeHealthy()
        );
    }
    static boolean shouldResetMonitoringLifecycleForDisabledTick(
            BlockStateMachine.State currentState
    ) {
        return shouldResetMonitoringLifecycleForUnavailableTick(currentState);
    }
    static boolean shouldResetMonitoringLifecycle(
            boolean lifecycleClean,
            BlockStateMachine.State currentState
    ) {
        return !lifecycleClean
                && shouldResetMonitoringLifecycleForUnavailableTick(currentState);
    }
    static boolean shouldForceIntegrityFailurePersist(String previousFailureReason) {
        return previousFailureReason == null || previousFailureReason.isEmpty();
    }
    static boolean shouldResetMonitoringLifecycleForUnavailableTick(
            BlockStateMachine.State currentState
    ) {
        return currentState == null
                || currentState != BlockStateMachine.State.RESTING;
    }
    static boolean shouldRunPausedRestIntegrityTick(
            boolean monitoringEnabled,
            BlockStateMachine.State currentState
    ) {
        return !monitoringEnabled && currentState == BlockStateMachine.State.RESTING;
    }
    static boolean isPausedRestIntegrityObservationTrustworthy(
            boolean hasUsageStats,
            boolean hasTargets,
            boolean interactionAvailable,
            boolean usageQuerySucceeded
    ) {
        return hasUsageStats
                && hasTargets
                && interactionAvailable
                && usageQuerySucceeded;
    }
    static boolean isPausedRestSafeNonTargetInterval(
            boolean targetSetEmpty,
            boolean interactionAvailable
    ) {
        return targetSetEmpty || !interactionAvailable;
    }
    static boolean shouldCancelRestForIntegrityFailure(
            BlockStateMachine.State currentState
    ) {
        return currentState == BlockStateMachine.State.RESTING;
    }
    public static long getLastCompletedMonitorTickElapsedMs() {
        return currentMonitorHeartbeat().completedElapsedMs;
    }
    public static long getLastCompletedMonitorTickWallMs() {
        return currentMonitorHeartbeat().completedWallMs;
    }
    public static String getProtectionIntegrityFailureReason() {
        return staticProtectionIntegrityFailureReason;
    }
    public static long getLiveUsageQueryFailureCount() {
        return staticLiveUsageQueryFailureCount;
    }
    public static String getLastLiveUsageQueryFailureClass() {
        return staticLastLiveUsageQueryFailureClass;
    }
    public static boolean wasLastLiveUsageQuerySuccessful() {
        return staticLastLiveUsageQuerySucceeded;
    }

    private static MonitorHeartbeat currentMonitorHeartbeat() {
        synchronized (runtimeTracking) {
            return currentMonitorHeartbeatLocked(runtimeTracking.currentServiceGeneration());
        }
    }

    private static MonitorHeartbeat currentMonitorHeartbeatLocked(long currentServiceGeneration) {
        MonitorHeartbeat heartbeat = staticMonitorHeartbeat;
        if (heartbeatElapsedForCurrentService(
                heartbeat.serviceGeneration,
                currentServiceGeneration,
                heartbeat.completedElapsedMs
        ) <= 0L) {
            return MonitorHeartbeat.EMPTY;
        }
        return heartbeat;
    }

    static ProtectionRuntimeHealthEvaluator.Result evaluateRuntimeHealthSnapshot(
            long capturedServiceGeneration,
            long observedServiceGeneration,
            boolean serviceRuntimeActive,
            boolean monitorThreadAlive,
            long heartbeatServiceGeneration,
            long heartbeatElapsedMs,
            long nowElapsedMs,
            String integrityFailureReason
    ) {
        if (!isServiceGenerationStable(
                capturedServiceGeneration,
                observedServiceGeneration
        )) {
            return ProtectionRuntimeHealthEvaluator.evaluate(
                    false,
                    false,
                    0L,
                    nowElapsedMs,
                    "SERVICE_GENERATION_CHANGED"
            );
        }
        return ProtectionRuntimeHealthEvaluator.evaluate(
                serviceRuntimeActive,
                monitorThreadAlive,
                heartbeatElapsedForCurrentService(
                        heartbeatServiceGeneration,
                        capturedServiceGeneration,
                        heartbeatElapsedMs
                ),
                nowElapsedMs,
                integrityFailureReason
        );
    }

    static boolean isServiceGenerationStable(
            long capturedServiceGeneration,
            long observedServiceGeneration
    ) {
        return capturedServiceGeneration == observedServiceGeneration;
    }

    static long heartbeatElapsedForCurrentService(
            long heartbeatServiceGeneration,
            long currentServiceGeneration,
            long heartbeatElapsedMs
    ) {
        return heartbeatServiceGeneration > 0L
                && heartbeatServiceGeneration == currentServiceGeneration
                ? heartbeatElapsedMs
                : 0L;
    }

    public static JSObject getRuntimeTrackingDiagnostics() {
        return getRuntimeTrackingDiagnostics(null);
    }

    static boolean targetSetsMatch(Set<String> runtimeTargets, Set<String> persistedTargets) {
        return runtimeTargets != null && persistedTargets != null
                && runtimeTargets.equals(persistedTargets);
    }

    static boolean currentRuntimeTargetsMatch(Set<String> persistedTargets) {
        return targetSetsMatch(staticRuntimeProtectionConfig.targetApps, persistedTargets);
    }

    static boolean publishRuntimeProtectionConfigSnapshotIfCurrent(
            long serviceGeneration,
            Set<String> targetApps,
            boolean monitoringEnabled,
            int limitMinutes,
            boolean allowEmergencyUnlock
    ) {
        RuntimeProtectionConfigSnapshot snapshot = new RuntimeProtectionConfigSnapshot(
                targetApps,
                monitoringEnabled,
                limitMinutes
        );
        synchronized (runtimeTracking) {
            if (!runtimeTracking.isCurrentServiceGeneration(serviceGeneration)) return false;
            publishRuntimeConfigurationSnapshotLocked(
                    snapshot,
                    limitMinutes,
                    allowEmergencyUnlock
            );
            return true;
        }
    }

    private static void publishRuntimeConfigurationSnapshotLocked(
            Set<String> targetApps,
            boolean monitoringEnabled,
            int limitMinutes,
            boolean allowEmergencyUnlock
    ) {
        publishRuntimeConfigurationSnapshotLocked(
                new RuntimeProtectionConfigSnapshot(targetApps, monitoringEnabled, limitMinutes),
                limitMinutes,
                allowEmergencyUnlock
        );
    }

    private static void publishRuntimeConfigurationSnapshotLocked(
            RuntimeProtectionConfigSnapshot snapshot,
            int limitMinutes,
            boolean allowEmergencyUnlock
    ) {
        staticRuntimeProtectionConfig = snapshot;
        staticRuntimeTargetCount = snapshot.targetApps.size();
        staticLimitMinutes = limitMinutes;
        staticTargetAppsEmpty = snapshot.targetApps.isEmpty();
        staticAllowEmergencyUnlock = allowEmergencyUnlock;
    }

    static RuntimeConfigurationMatch compareRuntimeConfiguration(
            Set<String> persistedTargets,
            boolean persistedMonitoringEnabled,
            int persistedLimitMinutes
    ) {
        RuntimeProtectionConfigSnapshot runtime = staticRuntimeProtectionConfig;
        return new RuntimeConfigurationMatch(
                targetSetsMatch(runtime.targetApps, persistedTargets),
                runtime.monitoringEnabled == persistedMonitoringEnabled,
                runtime.limitMinutes == persistedLimitMinutes
        );
    }

    static final class RuntimeConfigurationMatch {
        final boolean targetSetMatchesPersisted;
        final boolean monitoringEnabledMatchesPersisted;
        final boolean runtimeLimitMinutesMatchesPersisted;

        RuntimeConfigurationMatch(
                boolean targetSetMatchesPersisted,
                boolean monitoringEnabledMatchesPersisted,
                boolean runtimeLimitMinutesMatchesPersisted
        ) {
            this.targetSetMatchesPersisted = targetSetMatchesPersisted;
            this.monitoringEnabledMatchesPersisted = monitoringEnabledMatchesPersisted;
            this.runtimeLimitMinutesMatchesPersisted = runtimeLimitMinutesMatchesPersisted;
        }
    }

    private static final class RuntimeProtectionConfigSnapshot {
        final Set<String> targetApps;
        final boolean monitoringEnabled;
        final int limitMinutes;

        RuntimeProtectionConfigSnapshot(
                Set<String> targetApps,
                boolean monitoringEnabled,
                int limitMinutes
        ) {
            this.targetApps = targetApps == null
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(new HashSet<>(targetApps));
            this.monitoringEnabled = monitoringEnabled;
            this.limitMinutes = limitMinutes;
        }
    }

    public static JSObject getRuntimeTrackingDiagnostics(SharedPreferences persistedPreferences) {
        ProtectionRuntimeHealthEvaluator.Result runtimeHealth =
                getCurrentProtectionRuntimeHealth();
        if (persistedPreferences != null) {
            Set<String> persistedTargets = PreferenceUtils.getMigratedTargetApps(persistedPreferences);
            staticPersistedTargetCount = persistedTargets.size();
            staticRuntimeTargetsMatchPersisted = targetSetsMatch(
                    staticRuntimeProtectionConfig.targetApps,
                    persistedTargets
            );
            runtimeTracking.recordTargetSetIntegrity(
                    staticRuntimeTargetCount,
                    staticPersistedTargetCount,
                    staticRuntimeTargetsMatchPersisted
            );
        }

        RuntimeTrackingSnapshot snapshot = runtimeTracking.snapshot();
        MonitorLivenessDiagnostics.Snapshot liveness = runtimeTracking.livenessSnapshot();
        MonitorHeartbeat heartbeat = currentMonitorHeartbeat();
        MonitorHeartbeat rawHeartbeat = staticMonitorHeartbeat;
        JSObject result = new JSObject();
        result.put("tickCount", snapshot.tickCount);
        result.put("detectorNonEmptyTickCount", snapshot.detectorNonEmptyTickCount);
        result.put("targetTrueTickCount", snapshot.targetTrueTickCount);
        result.put("targetFalseTickCount", snapshot.targetFalseTickCount);
        result.put("consecutiveTargetTicks", snapshot.consecutiveTargetTicks);
        result.put("maxConsecutiveTargetTicks", snapshot.maxConsecutiveTargetTicks);
        result.put("lastClassifierIsTarget", snapshot.lastClassifierIsTarget);
        result.put("lastObservedTargetMs", snapshot.lastObservedTargetMs);
        result.put("positiveObservedTargetTickCount", snapshot.positiveObservedTargetTickCount);
        result.put("machineSessionBeforeMs", snapshot.machineSessionBeforeMs);
        result.put("machineSessionAfterMs", snapshot.machineSessionAfterMs);
        result.put("machineSessionIncreaseCount", snapshot.machineSessionIncreaseCount);
        result.put("lastTickDeltaMs", snapshot.lastTickDeltaMs);
        result.put("foregroundChangedCount", snapshot.foregroundChangedCount);
        result.put("lastForegroundPresent", snapshot.lastForegroundPresent);
        result.put("accumulatorLastTargetPresent", snapshot.accumulatorLastTargetPresent);
        result.put("runtimeTargetCount", snapshot.runtimeTargetCount);
        result.put("persistedTargetCount", snapshot.persistedTargetCount);
        result.put("runtimeTargetsMatchPersisted", snapshot.runtimeTargetsMatchPersisted);

        // Passive in-memory REST telemetry. Package names and UsageEvents are
        // deliberately excluded from the export.
        RestCheatEvidence.Snapshot cheat = restCheatEvidence.snapshot();
        JSObject cheatEvidence = new JSObject();
        cheatEvidence.put("sessionObservations", cheat.sessionObservations);
        cheatEvidence.put("sessionTargetObservations", cheat.sessionTargetObservations);
        cheatEvidence.put("sessionPausedObservations", cheat.sessionPausedObservations);
        cheatEvidence.put("sessionHistoricalReplayMs", cheat.sessionHistoricalReplayMs);
        cheatEvidence.put("lastAccumulatedMs", cheat.lastAccumulatedMs);
        cheatEvidence.put("maxAccumulatedMs", cheat.maxAccumulatedMs);
        cheatEvidence.put("thresholdMs", RestCheatTracker.CHEAT_THRESHOLD_MS);
        cheatEvidence.put("lastObservationAt", cheat.lastObservationAt);
        cheatEvidence.put("cancellationCount", cheat.cancellationCount);
        cheatEvidence.put("lastCancellationAt", cheat.lastCancellationAt);
        cheatEvidence.put("lastCancelledAccumulatedMs", cheat.lastCancelledAccumulatedMs);
        cheatEvidence.put("lastForegroundPresent", cheat.lastForegroundPresent);
        cheatEvidence.put("lastForegroundInTargets", cheat.lastForegroundInTargets);
        cheatEvidence.put("lastIsTarget", cheat.lastIsTarget);
        cheatEvidence.put("lastSource", cheat.lastSource);
        result.put("restCheatEvidence", cheatEvidence);

        JSObject timing = new JSObject();
        timing.put("lastTickExecutionMs", snapshot.lastTickExecutionMs);
        timing.put("maxTickExecutionMs", snapshot.maxTickExecutionMs);
        timing.put("averageTickExecutionMs", snapshot.averageTickExecutionMs);
        timing.put("lastPostDelayGapMs", snapshot.lastPostDelayGapMs);
        timing.put("maxPostDelayGapMs", snapshot.maxPostDelayGapMs);
        timing.put("averagePostDelayGapMs", snapshot.averagePostDelayGapMs);
        timing.put("postDelayGapOver3000Count", snapshot.postDelayGapOver3000Count);
        timing.put("postDelayGapOver5000Count", snapshot.postDelayGapOver5000Count);
        result.put("timing", timing);

        JSObject reasons = new JSObject();
        reasons.put("foregroundInRuntimeTargetTickCount", snapshot.foregroundInRuntimeTargetTickCount);
        reasons.put("foregroundNotInRuntimeTargetTickCount", snapshot.foregroundNotInRuntimeTargetTickCount);
        reasons.put("classifierFalseForegroundInRuntimeTargetCount", snapshot.classifierFalseForegroundInRuntimeTargetCount);
        reasons.put("classifierFalseForegroundNotInRuntimeTargetCount", snapshot.classifierFalseForegroundNotInRuntimeTargetCount);
        reasons.put("foregroundIsSelfPackageTickCount", snapshot.foregroundIsSelfPackageTickCount);
        reasons.put("foregroundIsOtherNonTargetTickCount", snapshot.foregroundIsOtherNonTargetTickCount);
        reasons.put("monitoringDisabledTickCount", snapshot.monitoringDisabledTickCount);
        reasons.put("targetSetEmptyTickCount", snapshot.targetSetEmptyTickCount);
        reasons.put("interactionUnavailableTickCount", snapshot.interactionUnavailableTickCount);
        result.put("reasonCounters", reasons);
        result.put("gapDetectedCount", staticGapDetectedCount);
        result.put("gapReconciliationCount", staticGapReconciliationCount);
        result.put("lastGapMs", staticLastGapMs);
        result.put("lastReconciledMs", staticLastReconciledMs);
        result.put("lastReconciliationCoverageMs", staticLastReconciliationCoverageMs);
        result.put("lastReconciliationResult", staticLastReconciliationResult);
        result.put("lastGapQueryFailureClass", staticLastGapQueryFailureClass);
        result.put("historicalTargetMsRecovered", staticHistoricalTargetMsRecovered);
        result.put("serviceRuntimeActive", staticServiceRuntimeActive);
        result.put("lastCompletedMonitorTickElapsedMs", heartbeat.completedElapsedMs);
        result.put("lastCompletedMonitorTickWallMs", heartbeat.completedWallMs);
        result.put("monitorThreadAlive", isMonitorThreadAlive());
        result.put("coreRuntimeHealthy", runtimeHealth.isHealthy());
        result.put("coreRuntimeHealthReason", runtimeHealth.reason);
        result.put("coreRuntimeHealthCheckedAtElapsedMs", runtimeHealth.nowElapsedMs);
        result.put("heartbeatFresh", runtimeHealth.heartbeatFresh);
        result.put("monitorLooperIsMain", staticMonitorLooperIsMain);
        result.put("protectionIntegrityFailureReason", staticProtectionIntegrityFailureReason);
        result.put("liveUsageQueryFailureCount", staticLiveUsageQueryFailureCount);
        result.put("lastLiveUsageQueryFailureClass", staticLastLiveUsageQueryFailureClass);
        result.put("lastLiveUsageQuerySucceeded", staticLastLiveUsageQuerySucceeded);

        JSObject lifecycle = new JSObject();
        lifecycle.put("processPid", liveness.processPid);
        lifecycle.put("processInstanceStartedElapsedMs", liveness.processInstanceStartedElapsedMs);
        lifecycle.put("processInstanceStartedWallMs", liveness.processInstanceStartedWallMs);
        lifecycle.put("serviceInstanceId", liveness.serviceInstanceId);
        lifecycle.put("currentServiceGeneration", liveness.currentServiceGeneration);
        lifecycle.put("serviceCreateCount", liveness.serviceCreateCount);
        lifecycle.put("serviceInstanceStartedElapsedMs", liveness.serviceInstanceStartedElapsedMs);
        lifecycle.put("serviceInstanceStartedWallMs", liveness.serviceInstanceStartedWallMs);
        lifecycle.put("serviceStartCommandCount", liveness.serviceStartCommandCount);
        lifecycle.put("lastStartCommandElapsedMs", liveness.lastStartCommandElapsedMs);
        lifecycle.put("lastStartCommandWallMs", liveness.lastStartCommandWallMs);
        lifecycle.put("lastStartCommandAction", liveness.lastStartCommandAction);
        lifecycle.put("lastStartCommandServiceInstanceId", liveness.lastStartCommandServiceInstanceId);
        lifecycle.put("lastStartCommandServiceGeneration", liveness.lastStartCommandServiceGeneration);
        lifecycle.put("serviceDestroyCount", liveness.serviceDestroyCount);
        lifecycle.put("lastServiceDestroyElapsedMs", liveness.lastServiceDestroyElapsedMs);
        lifecycle.put("lastServiceDestroyWallMs", liveness.lastServiceDestroyWallMs);
        lifecycle.put("lastDestroyedServiceInstanceId", liveness.lastDestroyedServiceInstanceId);
        lifecycle.put("lastDestroyedServiceGeneration", liveness.lastDestroyedServiceGeneration);
        lifecycle.put("lastCompletedMonitorTickServiceGeneration", rawHeartbeat.serviceGeneration);
        lifecycle.put(
                "heartbeatGenerationMatchesCurrent",
                heartbeatElapsedForCurrentService(
                        rawHeartbeat.serviceGeneration,
                        liveness.currentServiceGeneration,
                        rawHeartbeat.completedElapsedMs
                ) > 0L
        );
        lifecycle.put("serviceTaskRemovedCount", liveness.serviceTaskRemovedCount);
        lifecycle.put("lastTaskRemovedElapsedMs", liveness.lastTaskRemovedElapsedMs);
        lifecycle.put("lastTaskRemovedWallMs", liveness.lastTaskRemovedWallMs);
        lifecycle.put("lastTaskRemovedServiceInstanceId", liveness.lastTaskRemovedServiceInstanceId);
        lifecycle.put("lastTaskRemovedServiceGeneration", liveness.lastTaskRemovedServiceGeneration);
        lifecycle.put("monitorLoopActive", liveness.monitorLoopActive);
        lifecycle.put("monitorLoopShutdown", liveness.monitorLoopShutdown);
        lifecycle.put("monitorLoopStartCount", liveness.monitorLoopStartCount);
        lifecycle.put("monitorLoopStopCount", liveness.monitorLoopStopCount);
        lifecycle.put("monitorLoopShutdownCount", liveness.monitorLoopShutdownCount);
        lifecycle.put("lastMonitorLoopStartReason", liveness.lastMonitorLoopStartReason);
        lifecycle.put("lastMonitorLoopStopReason", liveness.lastMonitorLoopStopReason);
        lifecycle.put("lastMonitorLoopShutdownReason", liveness.lastMonitorLoopShutdownReason);
        HandlerThread currentMonitorThread = staticMonitorThreadRef;
        lifecycle.put("monitorThreadExists", currentMonitorThread != null);
        lifecycle.put(
                "monitorThreadIsAliveNow",
                currentMonitorThread != null && currentMonitorThread.isAlive()
        );
        lifecycle.put(
                "monitorThreadState",
                currentMonitorThread == null
                        ? "NOT_CREATED"
                        : currentMonitorThread.getState().name()
        );
        lifecycle.put("monitorLooperIsMain", staticMonitorLooperIsMain);
        result.put("lifecycle", lifecycle);

        JSObject scheduler = new JSObject();
        scheduler.put("periodMs", FlowMonitorLoop.PERIOD_MS);
        scheduler.put("lastMonitorStartElapsedMs", liveness.lastMonitorStartElapsedMs);
        scheduler.put("lastMonitorStartWallMs", liveness.lastMonitorStartWallMs);
        scheduler.put("lastMonitorEndElapsedMs", liveness.lastMonitorEndElapsedMs);
        scheduler.put("lastMonitorEndWallMs", liveness.lastMonitorEndWallMs);
        scheduler.put("lastCallbackScheduledElapsedMs", liveness.lastCallbackScheduledElapsedMs);
        scheduler.put("scheduledCallbackDueElapsedMs", liveness.scheduledCallbackDueElapsedMs);
        scheduler.put("callbackDeadlinePending", liveness.callbackDeadlinePending);
        scheduler.put("actualMonitorStartElapsedMs", liveness.actualMonitorStartElapsedMs);
        scheduler.put("callbackLatenessMs", liveness.callbackLatenessMs);
        scheduler.put("lastCallbackLatenessMs", liveness.callbackLatenessMs);
        scheduler.put("maxCallbackLatenessMs", liveness.maxCallbackLatenessMs);
        scheduler.put("callbackLatenessOver3000Count", liveness.callbackLatenessOver3000Count);
        scheduler.put("callbackLatenessOver5000Count", liveness.callbackLatenessOver5000Count);
        // These anchors stay local, outside the shareable diagnostics whitelist.
        MonitorLivenessDiagnostics.Delay longest = runtimeTracking.liveness.longestDelay();
        if (longest != null) {
            scheduler.put("longestDelayDueElapsedMs", longest.due);
            scheduler.put("longestDelayResumedElapsedMs", longest.resumed);
            scheduler.put("longestDelayPreviousEndWallMs", longest.previousEndWall);
            scheduler.put("longestDelayPreviousEndElapsedMs", longest.previousEndElapsed);
            scheduler.put("longestDelayResumedWallMs", longest.resumedWall);
            scheduler.put("longestDelayVerified", longest.verified);
            scheduler.put("longestDelayReplayed", longest.replayed);
            scheduler.put("longestDelayInteractive", longest.interactive);
        }
        MonitorLivenessDiagnostics.Delay delay = runtimeTracking.liveness.recentDelay(SystemClock.elapsedRealtime());
        if (delay != null && staticServiceRuntimeActive) {
            result.put("recentDelayMs", delay.elapsed());
            result.put("recentDelayReplayed", delay.replayed);
        }
        result.put("scheduler", scheduler);
        result.put("platform", getPlatformDiagnostics());

        JSArray recent = new JSArray();
        for (RecentTickSnapshot tick : snapshot.recentTicks) {
            JSObject row = new JSObject();
            row.put("sequence", tick.sequence);
            row.put("startDeltaMs", tick.startDeltaMs);
            row.put("executionMs", tick.executionMs);
            row.put("postDelayGapMs", tick.postDelayGapMs);
            row.put("monitoringEnabled", tick.monitoringEnabled);
            row.put("targetSetEmpty", tick.targetSetEmpty);
            row.put("interactionAvailable", tick.interactionAvailable);
            row.put("foregroundPresent", tick.foregroundPresent);
            row.put("foregroundInRuntimeTargets", tick.foregroundInRuntimeTargets);
            row.put("classifierEvaluated", tick.classifierEvaluated);
            row.put("classifierIsTarget", tick.classifierIsTarget);
            row.put("machineSessionBeforeMs", tick.machineSessionBeforeMs);
            row.put("machineSessionAfterMs", tick.machineSessionAfterMs);
            row.put("machineSessionDeltaMs", tick.machineSessionDeltaMs);
            recent.put(row);
        }
        result.put("recentTicks", recent);
        return result;
    }

    private static JSObject getPlatformDiagnostics() {
        JSObject result = new JSObject();
        result.put("isIgnoringBatteryOptimizations", "UNAVAILABLE");
        result.put("isBackgroundRestricted", "UNAVAILABLE");
        result.put("appStandbyBucket", "UNAVAILABLE");
        result.put("powerSaveMode", "UNAVAILABLE");

        Context context = staticApplication;
        if (context == null) return result;

        PowerManager powerManager = null;
        try {
            powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (powerManager != null) {
                try {
                    result.put(
                            "isIgnoringBatteryOptimizations",
                            powerManager.isIgnoringBatteryOptimizations(context.getPackageName())
                    );
                } catch (RuntimeException ignored) { }
                try {
                    result.put("powerSaveMode", powerManager.isPowerSaveMode());
                } catch (RuntimeException ignored) { }
            }
        } catch (RuntimeException ignored) { }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                ActivityManager activityManager =
                        (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (activityManager != null) {
                    result.put("isBackgroundRestricted", activityManager.isBackgroundRestricted());
                }
            } catch (RuntimeException ignored) { }
            try {
                UsageStatsManager usageStatsManager =
                        (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
                if (usageStatsManager != null) {
                    result.put("appStandbyBucket", usageStatsManager.getAppStandbyBucket());
                }
            } catch (RuntimeException ignored) { }
        }
        return result;
    }

    public static int getCurrentLevel() {
        if (staticState == BlockStateMachine.State.PERCEPTION) return 1;
        if (staticState == BlockStateMachine.State.COGNITION) return 2;
        if (staticState == BlockStateMachine.State.BLOCKED) return 3;
        return 0;
    }
    public static long getTotalMinutes() { return staticSessionMs / 60_000L; }

    /**
     * Process-lifetime observations for the native tick path. This state is
     * intentionally not persisted and contains no foreground package history.
     */
    static final class RuntimeTrackingCounters {
        private static final int RECENT_TICK_CAPACITY = 64;
        private final MonitorLivenessDiagnostics liveness;
        private long clearedGeneration = -1L;

        private long tickCount;
        private long detectorNonEmptyTickCount;
        private long targetTrueTickCount;
        private long targetFalseTickCount;
        private long consecutiveTargetTicks;
        private long maxConsecutiveTargetTicks;
        private boolean lastClassifierIsTarget;
        private long lastObservedTargetMs;
        private long positiveObservedTargetTickCount;
        private long machineSessionBeforeMs;
        private long machineSessionAfterMs;
        private long machineSessionIncreaseCount;
        private long lastTickDeltaMs;
        private long foregroundChangedCount;
        private boolean lastForegroundPresent;
        private boolean accumulatorLastTargetPresent;
        private long lastTickAt;

        private int runtimeTargetCount;
        private int persistedTargetCount;
        private boolean runtimeTargetsMatchPersisted;

        private long lastTickExecutionMs;
        private long maxTickExecutionMs;
        private long sumTickExecutionMs;
        private long tickExecutionSampleCount;
        private long lastPostDelayGapMs;
        private long maxPostDelayGapMs;
        private long sumPostDelayGapMs;
        private long postDelayGapSampleCount;
        private long postDelayGapOver3000Count;
        private long postDelayGapOver5000Count;
        private long lastMonitorStartElapsed;
        private long previousMonitorEndElapsed;
        private long nextSequence;

        private long foregroundInRuntimeTargetTickCount;
        private long foregroundNotInRuntimeTargetTickCount;
        private long classifierFalseForegroundInRuntimeTargetCount;
        private long classifierFalseForegroundNotInRuntimeTargetCount;
        private long foregroundIsSelfPackageTickCount;
        private long foregroundIsOtherNonTargetTickCount;
        private long monitoringDisabledTickCount;
        private long targetSetEmptyTickCount;
        private long interactionUnavailableTickCount;

        private final RecentTick[] recentTickRing = new RecentTick[RECENT_TICK_CAPACITY];
        private int recentTickSize;
        private int recentTickWriteIndex;
        private RecentTick currentTick;

        RuntimeTrackingCounters() {
            liveness = createLivenessDiagnostics();
        }

        private static MonitorLivenessDiagnostics createLivenessDiagnostics() {
            try {
                return new MonitorLivenessDiagnostics(
                        Process.myPid(),
                        SystemClock.elapsedRealtime(),
                        System.currentTimeMillis()
                );
            } catch (RuntimeException ignored) {
                // Android local JVM tests may not provide framework clock/PID
                // implementations. A real service fills these values in onCreate.
                return new MonitorLivenessDiagnostics(0, 0L, 0L);
            }
        }

        synchronized void initializeProcessIdentity(int pid, long elapsedMs, long wallMs) {
            liveness.initializeProcessIdentity(pid, elapsedMs, wallMs);
        }

        synchronized long recordServiceCreate(long wallMs, long elapsedMs) {
            resetTickAnchors();
            return liveness.recordServiceCreate(wallMs, elapsedMs);
        }

        // Keep the measured samples but never count time deliberately spent
        // paused or between two service instances as a scheduler freeze.
        private void resetTickAnchors() {
            previousMonitorEndElapsed = 0L;
            lastMonitorStartElapsed = 0L;
            lastTickAt = 0L;
            currentTick = null;
        }

        synchronized long currentServiceGeneration() {
            return liveness.currentServiceGeneration();
        }

        void recordServiceStartCommand(long serviceGeneration, String action, long wallMs,
                long elapsedMs) {
            liveness.recordServiceStartCommand(serviceGeneration, action, wallMs, elapsedMs);
        }

        void recordServiceDestroy(long serviceGeneration, long wallMs, long elapsedMs) {
            liveness.recordServiceDestroy(serviceGeneration, wallMs, elapsedMs);
        }

        void recordTaskRemoved(long serviceGeneration, long wallMs, long elapsedMs) {
            liveness.recordTaskRemoved(serviceGeneration, wallMs, elapsedMs);
        }

        void recordMonitorLoopStart(long serviceGeneration, String reason) {
            liveness.recordMonitorLoopStart(serviceGeneration, reason);
        }

        synchronized void recordMonitorLoopStop(long serviceGeneration, String reason) {
            if (!liveness.isCurrentServiceGeneration(serviceGeneration)) return;
            resetTickAnchors();
            liveness.recordMonitorLoopStop(serviceGeneration, reason);
        }

        void recordMonitorLoopShutdown(long serviceGeneration, String reason) {
            liveness.recordMonitorLoopShutdown(serviceGeneration, reason);
        }

        void recordCallbackScheduled(long serviceGeneration, long scheduledElapsedMs,
                long dueElapsedMs) {
            liveness.recordCallbackScheduled(serviceGeneration, scheduledElapsedMs, dueElapsedMs);
        }

        void cancelPendingCallbackDeadline(long serviceGeneration) {
            liveness.cancelPendingCallbackDeadline(serviceGeneration);
        }

        synchronized MonitorLivenessDiagnostics.Snapshot livenessSnapshot() {
            return liveness.snapshot();
        }

        synchronized boolean isCurrentServiceGeneration(long serviceGeneration) {
            return serviceGeneration > clearedGeneration
                    && liveness.isCurrentServiceGeneration(serviceGeneration);
        }

        synchronized void deactivateServiceGeneration(long serviceGeneration) {
            if (!liveness.isCurrentServiceGeneration(serviceGeneration)) return;
            staticServiceRuntimeActive = false;
            staticMonitorThreadRef = null;
            staticMonitorHeartbeat = MonitorHeartbeat.EMPTY;
        }

        synchronized boolean recordMonitorStart(long serviceGeneration, long startElapsed,
                long startWall) {
            if (!liveness.recordMonitorStart(serviceGeneration, startElapsed, startWall)) {
                return false;
            }
            long startDeltaMs = lastMonitorStartElapsed <= 0L
                    ? 0L
                    : Math.max(0L, startElapsed - lastMonitorStartElapsed);
            long postDelayGapMs = previousMonitorEndElapsed <= 0L
                    ? 0L
                    : Math.max(0L, startElapsed - previousMonitorEndElapsed);
            lastMonitorStartElapsed = startElapsed;
            lastPostDelayGapMs = postDelayGapMs;
            if (previousMonitorEndElapsed > 0L) {
                sumPostDelayGapMs += postDelayGapMs;
                postDelayGapSampleCount++;
                maxPostDelayGapMs = Math.max(maxPostDelayGapMs, postDelayGapMs);
                if (postDelayGapMs > 3_000L) postDelayGapOver3000Count++;
                if (postDelayGapMs > 5_000L) postDelayGapOver5000Count++;
            }
            currentTick = appendRecentTick(startDeltaMs, 0L, postDelayGapMs, startElapsed);
            return true;
        }

        synchronized void recordMonitorEnd(long serviceGeneration, long endElapsed, long endWall) {
            if (!liveness.recordMonitorEnd(serviceGeneration, endElapsed, endWall)) return;
            if (currentTick == null || currentTick.startElapsed <= 0L) return;
            long executionMs = Math.max(0L, endElapsed - currentTick.startElapsed);
            currentTick.executionMs = executionMs;
            lastTickExecutionMs = executionMs;
            maxTickExecutionMs = Math.max(maxTickExecutionMs, executionMs);
            sumTickExecutionMs += executionMs;
            tickExecutionSampleCount++;
            previousMonitorEndElapsed = endElapsed;
            currentTick = null;
        }

        synchronized void recordTick(long now) {
            recordTick(now, false, false, false);
        }

        synchronized void recordTick(
                long now,
                boolean monitoringEnabled,
                boolean targetSetEmpty,
                boolean interactionAvailable
        ) {
            ensureCurrentTick();
            lastTickDeltaMs = lastTickAt <= 0L ? 0L : Math.max(0L, now - lastTickAt);
            lastTickAt = now;
            tickCount++;
            currentTick.monitoringEnabled = monitoringEnabled;
            currentTick.targetSetEmpty = targetSetEmpty;
            currentTick.interactionAvailable = interactionAvailable;
        }

        synchronized void recordDetector(boolean foregroundPresent, boolean foregroundChanged) {
            ensureCurrentTick();
            if (foregroundPresent) detectorNonEmptyTickCount++;
            if (foregroundChanged) foregroundChangedCount++;
            lastForegroundPresent = foregroundPresent;
            currentTick.foregroundPresent = foregroundPresent;
        }

        synchronized void recordForegroundCleared(boolean wasPresent) {
            ensureCurrentTick();
            if (wasPresent) foregroundChangedCount++;
            lastForegroundPresent = false;
            currentTick.foregroundPresent = false;
            currentTick.foregroundInRuntimeTargets = false;
            currentTick.classifierEvaluated = false;
            currentTick.classifierIsTarget = false;
        }

        synchronized void recordClassifierSignals(
                boolean foregroundPresent,
                boolean foregroundInRuntimeTargets,
                boolean isTarget,
                boolean foregroundIsSelfPackage,
                boolean foregroundIsOtherNonTarget
        ) {
            ensureCurrentTick();
            recordClassifier(isTarget);
            currentTick.foregroundPresent = foregroundPresent;
            currentTick.foregroundInRuntimeTargets = foregroundInRuntimeTargets;
            currentTick.classifierEvaluated = true;
            currentTick.classifierIsTarget = isTarget;
            if (foregroundInRuntimeTargets) {
                foregroundInRuntimeTargetTickCount++;
            } else {
                foregroundNotInRuntimeTargetTickCount++;
            }
            if (!isTarget) {
                if (foregroundInRuntimeTargets) {
                    classifierFalseForegroundInRuntimeTargetCount++;
                } else {
                    classifierFalseForegroundNotInRuntimeTargetCount++;
                }
            }
            if (foregroundIsSelfPackage) foregroundIsSelfPackageTickCount++;
            if (foregroundIsOtherNonTarget) foregroundIsOtherNonTargetTickCount++;
        }

        synchronized void recordClassifier(boolean isTarget) {
            lastClassifierIsTarget = isTarget;
            if (isTarget) {
                targetTrueTickCount++;
                consecutiveTargetTicks++;
                maxConsecutiveTargetTicks = Math.max(
                        maxConsecutiveTargetTicks,
                        consecutiveTargetTicks
                );
            } else {
                targetFalseTickCount++;
                consecutiveTargetTicks = 0L;
            }
            if (currentTick != null) {
                currentTick.classifierEvaluated = true;
                currentTick.classifierIsTarget = isTarget;
            }
        }

        synchronized void recordMonitoringDisabledReturn() {
            monitoringDisabledTickCount++;
        }

        synchronized void recordTargetSetEmptyReturn() {
            targetSetEmptyTickCount++;
        }

        synchronized void recordInteractionUnavailableReturn() {
            interactionUnavailableTickCount++;
        }

        synchronized void recordTargetSetIntegrity(
                int runtimeCount,
                int persistedCount,
                boolean matches
        ) {
            runtimeTargetCount = runtimeCount;
            persistedTargetCount = persistedCount;
            runtimeTargetsMatchPersisted = matches;
        }

        synchronized void recordAccumulator(long observedTargetMs, boolean targetPresent) {
            ensureCurrentTick();
            lastObservedTargetMs = observedTargetMs;
            if (observedTargetMs > 0L) positiveObservedTargetTickCount++;
            accumulatorLastTargetPresent = targetPresent;
        }

        synchronized void recordMachineSession(long beforeMs, long afterMs) {
            ensureCurrentTick();
            machineSessionBeforeMs = beforeMs;
            machineSessionAfterMs = afterMs;
            if (afterMs > beforeMs) machineSessionIncreaseCount++;
            currentTick.machineSessionBeforeMs = beforeMs;
            currentTick.machineSessionAfterMs = afterMs;
            currentTick.machineSessionDeltaMs = afterMs - beforeMs;
        }

        private void ensureCurrentTick() {
            if (currentTick == null) currentTick = appendRecentTick(0L, 0L, 0L, 0L);
        }

        private RecentTick appendRecentTick(
                long startDeltaMs,
                long executionMs,
                long postDelayGapMs,
                long startElapsed
        ) {
            RecentTick tick = new RecentTick(
                    ++nextSequence,
                    startDeltaMs,
                    executionMs,
                    postDelayGapMs,
                    startElapsed
            );
            recentTickRing[recentTickWriteIndex] = tick;
            recentTickWriteIndex = (recentTickWriteIndex + 1) % RECENT_TICK_CAPACITY;
            recentTickSize = Math.min(RECENT_TICK_CAPACITY, recentTickSize + 1);
            return tick;
        }

        synchronized RuntimeTrackingSnapshot snapshot() {
            RecentTickSnapshot[] recent = new RecentTickSnapshot[recentTickSize];
            int firstIndex = recentTickSize == RECENT_TICK_CAPACITY ? recentTickWriteIndex : 0;
            for (int i = 0; i < recentTickSize; i++) {
                RecentTick tick = recentTickRing[(firstIndex + i) % RECENT_TICK_CAPACITY];
                recent[i] = tick.snapshot();
            }
            return new RuntimeTrackingSnapshot(
                    tickCount,
                    detectorNonEmptyTickCount,
                    targetTrueTickCount,
                    targetFalseTickCount,
                    consecutiveTargetTicks,
                    maxConsecutiveTargetTicks,
                    lastClassifierIsTarget,
                    lastObservedTargetMs,
                    positiveObservedTargetTickCount,
                    machineSessionBeforeMs,
                    machineSessionAfterMs,
                    machineSessionIncreaseCount,
                    lastTickDeltaMs,
                    foregroundChangedCount,
                    lastForegroundPresent,
                    accumulatorLastTargetPresent,
                    runtimeTargetCount,
                    persistedTargetCount,
                    runtimeTargetsMatchPersisted,
                    lastTickExecutionMs,
                    maxTickExecutionMs,
                    tickExecutionSampleCount == 0L
                            ? 0D
                            : (double) sumTickExecutionMs / tickExecutionSampleCount,
                    lastPostDelayGapMs,
                    maxPostDelayGapMs,
                    postDelayGapSampleCount == 0L
                            ? 0D
                            : (double) sumPostDelayGapMs / postDelayGapSampleCount,
                    postDelayGapOver3000Count,
                    postDelayGapOver5000Count,
                    foregroundInRuntimeTargetTickCount,
                    foregroundNotInRuntimeTargetTickCount,
                    classifierFalseForegroundInRuntimeTargetCount,
                    classifierFalseForegroundNotInRuntimeTargetCount,
                    foregroundIsSelfPackageTickCount,
                    foregroundIsOtherNonTargetTickCount,
                    monitoringDisabledTickCount,
                    targetSetEmptyTickCount,
                    interactionUnavailableTickCount,
                    recent
            );
        }
    }

    static final class RecentTick {
        final long sequence;
        final long startDeltaMs;
        final long postDelayGapMs;
        final long startElapsed;
        long executionMs;
        boolean monitoringEnabled;
        boolean targetSetEmpty;
        boolean interactionAvailable;
        boolean foregroundPresent;
        boolean foregroundInRuntimeTargets;
        boolean classifierEvaluated;
        boolean classifierIsTarget;
        long machineSessionBeforeMs;
        long machineSessionAfterMs;
        long machineSessionDeltaMs;

        RecentTick(
                long sequence,
                long startDeltaMs,
                long executionMs,
                long postDelayGapMs,
                long startElapsed
        ) {
            this.sequence = sequence;
            this.startDeltaMs = startDeltaMs;
            this.executionMs = executionMs;
            this.postDelayGapMs = postDelayGapMs;
            this.startElapsed = startElapsed;
        }

        RecentTickSnapshot snapshot() {
            return new RecentTickSnapshot(
                    sequence,
                    startDeltaMs,
                    executionMs,
                    postDelayGapMs,
                    monitoringEnabled,
                    targetSetEmpty,
                    interactionAvailable,
                    foregroundPresent,
                    foregroundInRuntimeTargets,
                    classifierEvaluated,
                    classifierIsTarget,
                    machineSessionBeforeMs,
                    machineSessionAfterMs,
                    machineSessionDeltaMs
            );
        }
    }

    static final class RecentTickSnapshot {
        final long sequence;
        final long startDeltaMs;
        final long executionMs;
        final long postDelayGapMs;
        final boolean monitoringEnabled;
        final boolean targetSetEmpty;
        final boolean interactionAvailable;
        final boolean foregroundPresent;
        final boolean foregroundInRuntimeTargets;
        final boolean classifierEvaluated;
        final boolean classifierIsTarget;
        final long machineSessionBeforeMs;
        final long machineSessionAfterMs;
        final long machineSessionDeltaMs;

        RecentTickSnapshot(
                long sequence,
                long startDeltaMs,
                long executionMs,
                long postDelayGapMs,
                boolean monitoringEnabled,
                boolean targetSetEmpty,
                boolean interactionAvailable,
                boolean foregroundPresent,
                boolean foregroundInRuntimeTargets,
                boolean classifierEvaluated,
                boolean classifierIsTarget,
                long machineSessionBeforeMs,
                long machineSessionAfterMs,
                long machineSessionDeltaMs
        ) {
            this.sequence = sequence;
            this.startDeltaMs = startDeltaMs;
            this.executionMs = executionMs;
            this.postDelayGapMs = postDelayGapMs;
            this.monitoringEnabled = monitoringEnabled;
            this.targetSetEmpty = targetSetEmpty;
            this.interactionAvailable = interactionAvailable;
            this.foregroundPresent = foregroundPresent;
            this.foregroundInRuntimeTargets = foregroundInRuntimeTargets;
            this.classifierEvaluated = classifierEvaluated;
            this.classifierIsTarget = classifierIsTarget;
            this.machineSessionBeforeMs = machineSessionBeforeMs;
            this.machineSessionAfterMs = machineSessionAfterMs;
            this.machineSessionDeltaMs = machineSessionDeltaMs;
        }
    }

    static final class RuntimeTrackingSnapshot {
        final long tickCount;
        final long detectorNonEmptyTickCount;
        final long targetTrueTickCount;
        final long targetFalseTickCount;
        final long consecutiveTargetTicks;
        final long maxConsecutiveTargetTicks;
        final boolean lastClassifierIsTarget;
        final long lastObservedTargetMs;
        final long positiveObservedTargetTickCount;
        final long machineSessionBeforeMs;
        final long machineSessionAfterMs;
        final long machineSessionIncreaseCount;
        final long lastTickDeltaMs;
        final long foregroundChangedCount;
        final boolean lastForegroundPresent;
        final boolean accumulatorLastTargetPresent;
        final int runtimeTargetCount;
        final int persistedTargetCount;
        final boolean runtimeTargetsMatchPersisted;
        final long lastTickExecutionMs;
        final long maxTickExecutionMs;
        final double averageTickExecutionMs;
        final long lastPostDelayGapMs;
        final long maxPostDelayGapMs;
        final double averagePostDelayGapMs;
        final long postDelayGapOver3000Count;
        final long postDelayGapOver5000Count;
        final long foregroundInRuntimeTargetTickCount;
        final long foregroundNotInRuntimeTargetTickCount;
        final long classifierFalseForegroundInRuntimeTargetCount;
        final long classifierFalseForegroundNotInRuntimeTargetCount;
        final long foregroundIsSelfPackageTickCount;
        final long foregroundIsOtherNonTargetTickCount;
        final long monitoringDisabledTickCount;
        final long targetSetEmptyTickCount;
        final long interactionUnavailableTickCount;
        final RecentTickSnapshot[] recentTicks;

        RuntimeTrackingSnapshot(
                long tickCount,
                long detectorNonEmptyTickCount,
                long targetTrueTickCount,
                long targetFalseTickCount,
                long consecutiveTargetTicks,
                long maxConsecutiveTargetTicks,
                boolean lastClassifierIsTarget,
                long lastObservedTargetMs,
                long positiveObservedTargetTickCount,
                long machineSessionBeforeMs,
                long machineSessionAfterMs,
                long machineSessionIncreaseCount,
                long lastTickDeltaMs,
                long foregroundChangedCount,
                boolean lastForegroundPresent,
                boolean accumulatorLastTargetPresent,
                int runtimeTargetCount,
                int persistedTargetCount,
                boolean runtimeTargetsMatchPersisted,
                long lastTickExecutionMs,
                long maxTickExecutionMs,
                double averageTickExecutionMs,
                long lastPostDelayGapMs,
                long maxPostDelayGapMs,
                double averagePostDelayGapMs,
                long postDelayGapOver3000Count,
                long postDelayGapOver5000Count,
                long foregroundInRuntimeTargetTickCount,
                long foregroundNotInRuntimeTargetTickCount,
                long classifierFalseForegroundInRuntimeTargetCount,
                long classifierFalseForegroundNotInRuntimeTargetCount,
                long foregroundIsSelfPackageTickCount,
                long foregroundIsOtherNonTargetTickCount,
                long monitoringDisabledTickCount,
                long targetSetEmptyTickCount,
                long interactionUnavailableTickCount,
                RecentTickSnapshot[] recentTicks
        ) {
            this.tickCount = tickCount;
            this.detectorNonEmptyTickCount = detectorNonEmptyTickCount;
            this.targetTrueTickCount = targetTrueTickCount;
            this.targetFalseTickCount = targetFalseTickCount;
            this.consecutiveTargetTicks = consecutiveTargetTicks;
            this.maxConsecutiveTargetTicks = maxConsecutiveTargetTicks;
            this.lastClassifierIsTarget = lastClassifierIsTarget;
            this.lastObservedTargetMs = lastObservedTargetMs;
            this.positiveObservedTargetTickCount = positiveObservedTargetTickCount;
            this.machineSessionBeforeMs = machineSessionBeforeMs;
            this.machineSessionAfterMs = machineSessionAfterMs;
            this.machineSessionIncreaseCount = machineSessionIncreaseCount;
            this.lastTickDeltaMs = lastTickDeltaMs;
            this.foregroundChangedCount = foregroundChangedCount;
            this.lastForegroundPresent = lastForegroundPresent;
            this.accumulatorLastTargetPresent = accumulatorLastTargetPresent;
            this.runtimeTargetCount = runtimeTargetCount;
            this.persistedTargetCount = persistedTargetCount;
            this.runtimeTargetsMatchPersisted = runtimeTargetsMatchPersisted;
            this.lastTickExecutionMs = lastTickExecutionMs;
            this.maxTickExecutionMs = maxTickExecutionMs;
            this.averageTickExecutionMs = averageTickExecutionMs;
            this.lastPostDelayGapMs = lastPostDelayGapMs;
            this.maxPostDelayGapMs = maxPostDelayGapMs;
            this.averagePostDelayGapMs = averagePostDelayGapMs;
            this.postDelayGapOver3000Count = postDelayGapOver3000Count;
            this.postDelayGapOver5000Count = postDelayGapOver5000Count;
            this.foregroundInRuntimeTargetTickCount = foregroundInRuntimeTargetTickCount;
            this.foregroundNotInRuntimeTargetTickCount = foregroundNotInRuntimeTargetTickCount;
            this.classifierFalseForegroundInRuntimeTargetCount = classifierFalseForegroundInRuntimeTargetCount;
            this.classifierFalseForegroundNotInRuntimeTargetCount = classifierFalseForegroundNotInRuntimeTargetCount;
            this.foregroundIsSelfPackageTickCount = foregroundIsSelfPackageTickCount;
            this.foregroundIsOtherNonTargetTickCount = foregroundIsOtherNonTargetTickCount;
            this.monitoringDisabledTickCount = monitoringDisabledTickCount;
            this.targetSetEmptyTickCount = targetSetEmptyTickCount;
            this.interactionUnavailableTickCount = interactionUnavailableTickCount;
            this.recentTicks = recentTicks;
        }
    }

    private void vibrate(long[] pattern) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE);
                if (vm != null && vm.getDefaultVibrator().hasVibrator()) {
                    vm.getDefaultVibrator().vibrate(VibrationEffect.createWaveform(pattern, -1));
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v != null && v.hasVibrator()) {
                    v.vibrate(VibrationEffect.createWaveform(pattern, -1));
                }
            }
        } catch (Exception ignored) { }
    }

    private void openRest() {
        String persistedState = stateStore == null
                ? staticState.name()
                : stateStore.preferences().getString(
                        "blockState",
                        BlockStateMachine.State.IDLE.name()
                );
        if (!isRestEntryAllowedForState(persistedState)) {
            Log.w("FlowForegroundService",
                    "openRest rejected: current protection runtime is unhealthy");
            overlayController.dismissAll();
            return;
        }
        try {
            startActivity(RestEntryActivity.intent(this));
        } catch (RuntimeException unavailable) {
            alert("该休息了", "请回到 FlowBreak 开始休息。");
        }
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onTaskRemoved(Intent rootIntent) {
        runtimeTracking.recordTaskRemoved(
                livenessServiceGeneration,
                System.currentTimeMillis(),
                SystemClock.elapsedRealtime()
        );
        // START_STICKY is the supported recovery path. Scheduling an exact
        // alarm to resurrect a background foreground-service is both brittle
        // on Android 15+ and unsuitable for a user-trust product.
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        synchronized (runtimeTracking) {
            // Serialize teardown with monitor-owned BEGIN_REST. If the queued
            // command never ran, settle its durable receipt before pending
            // worker messages are removed below.
            monitorShutdownRequested = true;
            if (activeService == this) activeService = null;
            resolvePendingBeginRequestOnShutdown();
            runtimeTracking.deactivateServiceGeneration(livenessServiceGeneration);
        }
        deferPendingRestCompletionCallbacks();
        deferPendingRestCancellationCallbacks();
        if (!serviceDestroyRecorded) {
            serviceDestroyRecorded = true;
            runtimeTracking.recordServiceDestroy(
                    livenessServiceGeneration,
                    System.currentTimeMillis(),
                    SystemClock.elapsedRealtime()
            );
        }
        requestMonitorShutdown();
        if (activeService == null) clearPromptNotification();
        overlayController.clearCallbacks();
        overlayController.dismissAll();
        try { unregisterReceiver(screenReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    private void resolvePendingBeginRequestOnShutdown() {
        String token = pendingRestBeginRequestToken;
        if (token == null || token.isEmpty() || stateStore == null) return;
        SharedPreferences preferences = stateStore.preferences();
        long nowWallMs = System.currentTimeMillis();
        long nowElapsedMs = SystemClock.elapsedRealtime();
        boolean validPersistedRestSession = isPersistedRestSessionValid(
                preferences, nowWallMs, nowElapsedMs
        );
        RestBeginRequestTokenStore.PendingRecoveryResult result =
                RestBeginRequestTokenStore.reconcilePendingRequest(
                        preferences,
                        token,
                        "",
                        nowElapsedMs + RestBeginRequestTokenStore.PENDING_RECOVERY_TIMEOUT_MS,
                        validPersistedRestSession,
                        "SERVICE_STOPPED_BEFORE_REST_START"
                );
        if (result == RestBeginRequestTokenStore.PendingRecoveryResult.ACCEPTED
                || result == RestBeginRequestTokenStore.PendingRecoveryResult.REJECTED) {
            clearPendingBeginRequestTokenIfMatches(token);
        }
    }

    private void deferPendingRestCompletionCallbacks() {
        RestCompletionCallback[] pending;
        synchronized (restCompletionCallbacksLock) {
            pending = pendingRestCompletionCallbacks.toArray(new RestCompletionCallback[0]);
        }
        for (RestCompletionCallback callback : pending) {
            callback.onDeferred();
        }
    }

    private void deferPendingRestCancellationCallbacks() {
        TrackedRestCancellationCallback[] pending;
        synchronized (restCancellationCallbacksLock) {
            pending = pendingRestCancellationCallbacks.toArray(
                    new TrackedRestCancellationCallback[0]
            );
        }
        for (TrackedRestCancellationCallback callback : pending) {
            callback.deferIfPending();
        }
    }

    private void requestMonitorShutdown() {
        Handler worker = monitorHandler;
        HandlerThread thread = monitorThread;
        if (worker == null || thread == null) return;
        long serviceGeneration = livenessServiceGeneration;
        runtimeTracking.cancelPendingCallbackDeadline(serviceGeneration);
        worker.removeCallbacksAndMessages(null);
        worker.postAtFrontOfQueue(() -> {
            if (monitorShutdownComplete) return;
            monitorShutdownComplete = true;
            if (monitorLoop != null && !monitorLoop.isShutdown()) {
                runtimeTracking.recordMonitorLoopStop(
                        serviceGeneration,
                        MonitorLivenessDiagnostics.LOOP_REASON_SERVICE_DESTROY
                );
                runtimeTracking.recordMonitorLoopShutdown(
                        serviceGeneration,
                        MonitorLivenessDiagnostics.LOOP_REASON_SERVICE_DESTROY
                );
                monitorLoop.shutdown();
            }
            if (runtimeTracking.isCurrentServiceGeneration(serviceGeneration)) {
                persistState(true);
            }
            thread.quitSafely();
        });
    }
}
