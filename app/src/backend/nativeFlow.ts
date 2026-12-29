import { registerPlugin, PluginListenerHandle } from '@capacitor/core';

export type BlockState = 'IDLE' | 'PERCEPTION' | 'COGNITION' | 'BLOCKED' | 'RESTING' | 'GRACE';

export interface LaunchableApp {
  packageName: string;
  label: string;
  iconDataUri: string;
}

export interface PermissionState {
  hasUsageStats: boolean;
  hasOverlay: boolean;
  isIgnoringBattery: boolean;
  hasNotification: boolean;
  hasAccessibility: boolean;
  isDomestic: boolean;
  channel: 'play' | 'domestic' | 'base';
  manufacturer?: string;
  /** Standard Android background restriction only; not OEM autostart or runtime health. */
  backgroundRestriction?: 'restricted' | 'not_restricted' | 'unknown';
  unsupportedDevice: boolean;
  protectionRuntimeAvailable: boolean;
}

export type NativeProtectionStatusName =
  | 'PAUSED'
  | 'UNCONFIGURED'
  | 'UNSUPPORTED'
  | 'STARTING_OR_UNCONFIRMED'
  | 'ACTIVE'
  | 'DEGRADED';

export interface NativeProtectionStatus {
  status: NativeProtectionStatusName;
  reminderEnabled?: boolean;
  reminderChosen?: boolean;
  reason: string;
  coreProtectionOperational: boolean;
  strongBlockingRequested: boolean;
  strongBlockingOperational: boolean;
  strongBlockingDegradedReason: string;
  monitoringConfigured: boolean;
  monitoringEnabled: boolean;
  targetCount: number;
  serviceRuntimeActive: boolean;
  monitorThreadAlive: boolean;
  heartbeatFresh: boolean;
  currentServiceHeartbeatAt: number;
  accessibilityEnabledInSettings: boolean;
  accessibilityRuntimeConnected: boolean;
  protectionRuntimeAvailable: boolean;
  permissions: PermissionState;
}

export interface RestoreResult {
  id: string;
  profile: import('./storage').UserProfile;
  points?: number;
  streak?: number;
}

export interface BackupPreview {
  token: string;
  channel: 'play' | 'domestic';
  checked: boolean;
  apps: number;
  skipped: number;
  usage: number;
  days: number;
  events: number;
  limitMinutes: number;
  restDuration: number;
}

export interface PauseCounts {
  earlyStopCount?: number;
  naturalRestCount?: number;
  reminderStopCount?: number;
  localBreakCount?: number;
}

export interface NativeSettings {
  migrated?: boolean;
  nativeSetup?: boolean;
  reminderEnabled?: boolean;
  restored?: RestoreResult;
  limitMinutes: number;
  restDuration: number;
  allowNaturalRest?: boolean;
  restFinishCue?: boolean;
  allowEmergencyUnlock: boolean;
  strongBlockingEnabled: boolean;
  monitoringEnabled: boolean;
  targetApps: string[];
  channel: string;
}

export interface RecentRuntimeTick {
  sequence: number;
  startDeltaMs: number;
  executionMs: number;
  postDelayGapMs: number;
  monitoringEnabled: boolean;
  targetSetEmpty: boolean;
  interactionAvailable: boolean;
  foregroundPresent: boolean;
  foregroundInRuntimeTargets: boolean;
  classifierEvaluated: boolean;
  classifierIsTarget: boolean;
  machineSessionBeforeMs: number;
  machineSessionAfterMs: number;
  machineSessionDeltaMs: number;
}

export interface RuntimeTrackingDiagnostics {
  recentDelayMs?: number;
  recentDelayReplayed?: boolean;
  tickCount: number;
  detectorNonEmptyTickCount: number;
  targetTrueTickCount: number;
  targetFalseTickCount: number;
  consecutiveTargetTicks: number;
  maxConsecutiveTargetTicks: number;
  lastClassifierIsTarget: boolean;
  lastObservedTargetMs: number;
  positiveObservedTargetTickCount: number;
  machineSessionBeforeMs: number;
  machineSessionAfterMs: number;
  machineSessionIncreaseCount: number;
  lastTickDeltaMs: number;
  foregroundChangedCount: number;
  lastForegroundPresent: boolean;
  accumulatorLastTargetPresent: boolean;
  runtimeTargetCount: number;
  persistedTargetCount: number;
  runtimeTargetsMatchPersisted: boolean;
  monitorThreadAlive: boolean;
  monitorLooperIsMain: boolean;
  lastCompletedMonitorTickElapsedMs?: number;
  lastCompletedMonitorTickWallMs?: number;
  protectionIntegrityFailureReason?: string;
  liveUsageQueryFailureCount?: number;
  lastLiveUsageQueryFailureClass?: string;
  lastLiveUsageQuerySucceeded?: boolean;
  timing: {
    lastTickExecutionMs: number;
    maxTickExecutionMs: number;
    averageTickExecutionMs: number;
    lastPostDelayGapMs: number;
    maxPostDelayGapMs: number;
    averagePostDelayGapMs: number;
    postDelayGapOver3000Count: number;
    postDelayGapOver5000Count: number;
  };
  reasonCounters: {
    foregroundInRuntimeTargetTickCount: number;
    foregroundNotInRuntimeTargetTickCount: number;
    classifierFalseForegroundInRuntimeTargetCount: number;
    classifierFalseForegroundNotInRuntimeTargetCount: number;
    foregroundIsSelfPackageTickCount: number;
    foregroundIsOtherNonTargetTickCount: number;
    monitoringDisabledTickCount: number;
    targetSetEmptyTickCount: number;
    interactionUnavailableTickCount: number;
  };
  recentTicks: RecentRuntimeTick[];
}

export interface NativeFlowPlugin {
  checkPermissions(): Promise<PermissionState>;
  requestUsageStatsPermission(): Promise<void>;
  requestOverlayPermission(): Promise<void>;
  requestIgnoreBatteryOptimizations(): Promise<void>;
  requestNotificationPermission(): Promise<void>;
  requestAccessibilityPermission(): Promise<void>;
  openAutoStartSettings(): Promise<void>;
  getUsageStats(): Promise<{ screenTimeSeconds: number }>;
  startService(options?: {
    limitMinutes?: number;
    apps?: string[];
    monitoringEnabled?: boolean;
  }): Promise<void>;
  stopService(): Promise<void>;
  beginRest(): Promise<{ beginRequestToken: string }>;
  cancelRest(options: { beginRequestToken: string }): Promise<void>;
  getCurrentApp(): Promise<{ packageName: string; label?: string }>;
  getCurrentFatigueLevel(): Promise<{ level: number; minutes: number }>;
  getProtectionStatus(): Promise<NativeProtectionStatus>;
  getBlockState(): Promise<{
    state: BlockState;
    sessionSeconds: number;
    graceUntil: number;
    graceRestSessionId?: number;
    blockedPackage: string;
    restStartedAt: number;
    restRequiredSeconds: number;
    restSessionId?: number;
    restCancellationPending?: boolean;
    completedRestSessionId?: number;
    interruptedRestSessionId?: number;
    interruptedRestAt?: number;
    interruptionNoticeSeen?: boolean;
    restClockValid?: boolean;
    restRemainingMs?: number;
    restRemainingSeconds?: number;
    restBeginRequestToken?: string;
    restBeginRequestStatusToken?: string;
    restBeginRequestStatus?: 'PENDING' | 'ACCEPTED' | 'REJECTED' | '';
    restBeginRequestErrorCode?: string;
  }>;
  acknowledgeRestInterruption(options: { sessionId: number }): Promise<void>;
  completeRestAndUnlock(options: {
    activity: 'eye' | 'stretch' | 'breathe';
    duration: number;
    restSessionId: number;
    returnToDesktop?: boolean;
  }): Promise<{ graceUntil: number; points: number; streak: number; achievement: string }>;
  getLaunchableApps(options?: { includeIcons: boolean }): Promise<{ apps: LaunchableApp[] }>;
  getAppIcons(options: { packageNames: string[] }): Promise<Record<string, string>>;
  saveTargetApps(options: { packageNames: string[] }): Promise<void>;
  saveSettings(options: Partial<{
    limitMinutes: number;
    restDuration: number;
    targetApps: string[];
    allowNaturalRest: boolean;
    restFinishCue: boolean;
    allowEmergencyUnlock: boolean;
    strongBlockingEnabled: boolean;
    monitoringEnabled: boolean;
  }>): Promise<void>;
  loadSettings(): Promise<NativeSettings>;
  getAppUsageList(): Promise<{
    apps: Array<{ packageName: string; label?: string; totalTimeSeconds: number }>;
  }>;
  getDashboardSummary(): Promise<PauseCounts & {
    blockCount: number;
    restCount: number;
    rescuedSeconds: number;
    unlockSeconds: number;
    points: number;
    streak: number;
    pullbackOutcomeCount: number;
    successfulPullbackCount: number;
    postRestReturnCount: number;
    postRestTargetSeconds: number;
    reflectionValue: number;
  }>;
  getStatisticsHistory(options: { days: number }): Promise<{
    days: Array<PauseCounts & {
      date: string;
      screenTimeSeconds: number;
      restCount: number;
      interventionCount: number;
      blockCount: number;
      unlockSeconds: number;
      pullbackOutcomeCount: number;
      successfulPullbackCount: number;
      postRestReturnCount: number;
      postRestTargetSeconds: number;
      reflectionValue: number;
    }>;
  }>;
  getValidationSummary(options: { days: number }): Promise<{
    days: number;
    restCount: number;
    outcomeCount: number;
    successfulPullbackCount: number;
    postRestReturnCount: number;
    postRestTargetSeconds: number;
    helpedDays: number;
    neutralDays: number;
    notHelpedDays: number;
  }>;
  saveDailyReflection(options: { value: 'helped' | 'neutral' | 'not_helped' }): Promise<void>;
  getDiagnostics(): Promise<{
    versionName: string;
    versionCode: number;
    channel: string;
    packageName: string;
    databaseVersion: number;
    databaseSchemaCurrent: boolean;
    serviceAlive: boolean;
    heartbeatFresh?: boolean;
    serviceHeartbeatAt: number;
    persistedServiceHeartbeatAt?: number;
    lastUsageEventAt: number;
    state: BlockState;
    persistedBlockState?: BlockState;
    persistedRestSessionPresent?: boolean;
    timingObservation?: 'NO_RECENT_SAMPLE' | 'TIMER_STALLED' | 'TIMER_MOVED' | 'REST_DELAYED' | 'REST_IDLE' | 'REST_PENDING' | 'REST_VERIFIED';
    restCancellationPending?: boolean;
    recentRestInterrupted?: boolean;
    coreRuntimeHealthReason?: string;
    sessionSeconds: number;
    graceUntil: number;
    monitoringConfigured: boolean;
    monitoringEnabled: boolean;
    protectionRuntimeAvailable: boolean;
    targetCount: number;
    eventCount: number;
    usageRowCount: number;
    latestEventAt: number;
    permissions: PermissionState;
    runtimeTracking: RuntimeTrackingDiagnostics;
    protectionIntegrityFailureReason?: string;
    liveUsageQueryFailureCount?: number;
    lastLiveUsageQueryFailureClass?: string;
    lastLiveUsageQuerySucceeded?: boolean;
  }>;
  exportDiagnostics(): Promise<{ json: string }>;
  shareDiagnostics(): Promise<void>;
  migrateLegacyData(options: {
    payload: Record<string, unknown>;
  }): Promise<{ migrated: boolean; version: number }>;
  exportLocalData(options?: { uiData?: Record<string, unknown> }): Promise<{ json: string }>;
  shareLocalData(options?: { uiData?: Record<string, unknown> }): Promise<void>;
  createBackup(options: { profile: Pick<import('./storage').UserProfile, 'name' | 'type' | 'dailyGoal' | 'selectedBackground'> }): Promise<{ cancelled?: boolean; bytes?: number }>;
  chooseBackup(): Promise<{ cancelled: true } | BackupPreview>;
  discardBackup(options: { token: string }): Promise<void>;
  restoreBackup(options: { token: string }): Promise<RestoreResult>;
  acknowledgeBackup(options: { id: string }): Promise<void>;
  reportReady(): Promise<void>;
  openLocalBreak(): Promise<void>;
  openNativeHome(): Promise<void>;
  clearLocalData(): Promise<void>;
  getBuildInfo(): Promise<{
    versionName: string;
    versionCode: number;
    channel: string;
    packageName: string;
  }>;
  consumePendingNavigation(): Promise<{ path: string; interruptedSession?: number }>;
  getCrashLogs(): Promise<{ logs: Array<{ filename: string; timestamp: number; content: string }> }>;
  clearCrashLogs(): Promise<void>;
  addListener(
    eventName: 'permissionsChanged',
    listenerFunc: (info: PermissionState) => void,
  ): Promise<PluginListenerHandle>;
}

export const NativeFlow = registerPlugin<NativeFlowPlugin>('NativeFlow');
