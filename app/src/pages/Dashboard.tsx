import { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { ChartNoAxesColumn, Moon, Clock, Shield, ChevronRight, Pause, Play, ArrowUpRight, X, Info } from 'lucide-react';
import { BrandMark } from '../components/Brand';
import Landscape from '../components/Landscape';
import LocalBreakLink from '../components/LocalBreakLink';
import { useStore } from '../hooks/useStore';
import { DailyReflection, getTodayActivities, getTodayReflection, saveTodayReflection } from '../backend/storage';
import { Capacitor } from '@capacitor/core';
import { NativeFlow, NativeProtectionStatus, type PauseCounts } from '../backend/nativeFlow';
import { nativeRead } from '../backend/nativeRead';
import { syncNativeMonitoring } from '../backend/nativeMonitoring';
import { useNativePermissions } from '../hooks/useNativePermissions';
import { getProtectionViewModel, formatRemainingTime, formatCountdown } from '../utils/protectionStatus';
import { formatUsageTime, nonNegativeNumber } from '../utils/statistics';
import {
  UNSUPPORTED_DEVICE_DETAIL,
  UNSUPPORTED_DEVICE_MESSAGE,
} from '../utils/backgroundStability';

function formatDuration(seconds: number) {
  if (seconds >= 60) return `${Math.floor(seconds / 60)}分钟`;
  return `${seconds}秒`;
}

function formatGoal(minutes: number) {
  if (minutes < 60) return `${minutes}分钟`;
  const hours = minutes / 60;
  if (Number.isInteger(hours)) return `${hours}小时`;
  return `${hours.toFixed(1)}小时`;
}

function describeBudget(used: number, budget: number) {
  if (budget <= 0) return '未设置目标';
  const difference = budget - used;
  if (difference === 0) return '今日额度已用完';
  if (Math.abs(difference) < 60) return difference > 0 ? '剩余不足1分钟' : '刚超过每日目标';
  const time = formatUsageTime(Math.round(Math.abs(difference) / 60) * 60);
  return difference > 0 ? `还剩约 ${time}` : `已超出约 ${time}`;
}

const NATIVE_STATUS_LABELS: Record<NativeProtectionStatus['status'], string> = {
  PAUSED: '已暂停',
  UNCONFIGURED: '未配置',
  UNSUPPORTED: '设备不支持',
  STARTING_OR_UNCONFIRMED: '正在确认',
  ACTIVE: '已开启',
  DEGRADED: '保护降级',
};

const NATIVE_STATUS_CLASSES: Record<NativeProtectionStatus['status'], string> = {
  PAUSED: 'bg-gray-100 text-gray-500',
  UNCONFIGURED: 'bg-amber-100 text-amber-700',
  UNSUPPORTED: 'bg-red-100 text-red-700',
  STARTING_OR_UNCONFIRMED: 'bg-amber-100 text-amber-700',
  ACTIVE: 'bg-green-100 text-green-700',
  DEGRADED: 'bg-red-100 text-red-700',
};

function nativeStatusDisplayKey(
  status: NativeProtectionStatus | null
): NativeProtectionStatus['status'] | null {
  if (!status) return null;
  // The core boolean is authoritative. A malformed or racing ACTIVE response
  // must never make the UI claim that protection is currently operational.
  if (status.status === 'ACTIVE' && status.coreProtectionOperational !== true) {
    return 'STARTING_OR_UNCONFIRMED';
  }
  return status.status;
}

function nativeStatusReason(reason: string) {
  const labels: Record<string, string> = {
    USAGE_ACCESS_MISSING: '使用情况访问权限已失效',
    OVERLAY_MISSING: '悬浮窗权限已失效',
    SERVICE_NOT_RUNNING: '保护服务当前未运行，保护尚未生效',
    MONITOR_THREAD_NOT_ALIVE: '保护监控线程当前不可用，保护尚未生效',
    HEARTBEAT_STALE: '保护服务心跳已过期，保护尚未生效',
    HEARTBEAT_MISSING: '正在等待设备确认计时服务已启动',
    TIMER_STALLED: '已识别连续使用，但计时没有推进。请恢复保护后再试。',
    CHECKPOINT_WRITE_FAILED: '计时记录连续保存失败。请检查手机剩余空间，再恢复保护。',
    HEARTBEAT_FROM_FUTURE: '设备时间已变化，正在重新确认计时状态',
    REST_CLOCK_INVALIDATION_CANCEL_FAILED: '休息时间无法核实，请检查设备时间后重试',
    REST_TARGET_SNAPSHOT_MISSING: '未能读取本次休息的应用列表，请重新开始休息',
    HISTORICAL_GAP_RECONCILIATION_INCOMPLETE: '设备使用记录不完整，暂时无法确认计时',
    ACCESSIBILITY_MISSING: '无障碍强阻断不可用，仅保留核心悬浮窗保护',
    ACCESSIBILITY_SERVICE_NOT_CONNECTED: '无障碍强阻断尚未运行，核心悬浮窗保护仍有效',
    MONITORING_DISABLED: '保护监控当前已暂停',
    NO_TARGETS: '尚未配置受限应用',
    NOT_CONFIGURED: '尚未完成保护配置',
    TARGET_SET_MISMATCH: '受限应用配置与保护服务不一致，当前保护未生效，请重新开启保护以同步设置',
    MONITORING_STATE_MISMATCH: '保护开关状态与系统服务不一致，当前保护未生效，请重新开启保护',
    LIMIT_MINUTES_MISMATCH: '单次使用时长与保护服务不一致，当前保护未生效，请重新开启保护以同步设置',
    UNSUPPORTED_DEVICE: UNSUPPORTED_DEVICE_MESSAGE,
  };
  return labels[reason] || (reason ? '暂时无法确认保护状态，请检查权限和运行诊断' : '保护尚未确认');
}

function nativePermissionsMissing(status: NativeProtectionStatus) {
  return !status.permissions.hasUsageStats
    || !status.permissions.hasOverlay
    || status.reason === 'USAGE_ACCESS_MISSING'
    || status.reason === 'OVERLAY_MISSING';
}

function nativeStatusRecoverable(status: NativeProtectionStatus | null) {
  return status !== null
    && status.monitoringConfigured
    && status.monitoringEnabled
    && status.targetCount > 0
    && status.protectionRuntimeAvailable
    && status.permissions.protectionRuntimeAvailable !== false
    && status.permissions.unsupportedDevice !== true
    && !status.coreProtectionOperational
    && status.status !== 'PAUSED'
    && status.status !== 'UNCONFIGURED'
    && status.status !== 'UNSUPPORTED'
    && !nativePermissionsMissing(status);
}


function ProtectionStatusCard({
  now,
  isNative,
  nativeStatus,
  missingPermissions,
  runtimeStatusNeedsAttention,
  missingPermissionLabel,
  currentAppName,
  unsupportedDevice,
  canRecover,
  onRecover,
  operationBusy,
  recovering,
  recoveryPending,
}: {
  now: number;
  isNative: boolean;
  nativeStatus: NativeProtectionStatus | null;
  missingPermissions: boolean;
  runtimeStatusNeedsAttention: boolean;
  missingPermissionLabel: string;
  currentAppName: string;
  unsupportedDevice: boolean;
  canRecover: boolean;
  onRecover: () => void;
  operationBusy: boolean;
  recovering: boolean;
  recoveryPending: boolean;
}) {
  const navigate = useNavigate();
  const isMonitoring = useStore(s => s.isMonitoring);
  const serviceError = useStore(s => s.serviceError);
  const graceUntil = useStore(s => s.graceUntil);
  const profile = useStore(s => s.profile);
  const setMonitoring = useStore(s => s.setMonitoring);
  const blockState = useStore(s => s.blockState);
  const continuousSessionSeconds = useStore(s => s.continuousSessionSeconds);

  const handleRetry = () => setMonitoring(true);

  const noTargetApps = (profile.targetApps || []).length === 0;
  const localProtectionActive = isMonitoring && !noTargetApps && !unsupportedDevice;
  const protectionActive = isNative
    ? nativeStatus?.coreProtectionOperational === true
    : localProtectionActive;
  const nativeUnsupported = nativeStatus?.status === 'UNSUPPORTED';
  const displayedUnsupported = unsupportedDevice || nativeUnsupported;
  const nativeStatusKey = nativeStatusDisplayKey(nativeStatus);
  const settingUp = nativeStatusKey === 'UNCONFIGURED' && missingPermissions;
  const targetsReady = nativeStatusKey === 'UNCONFIGURED' && nativeStatus
    && !nativeStatus.monitoringEnabled && nativeStatus.targetCount > 0 && !noTargetApps;

  const vm = getProtectionViewModel({
    isMonitoring: protectionActive,
    serviceError,
    blockState,
    sessionSeconds: continuousSessionSeconds,
    limitMinutes: profile.sessionLimit,
    graceUntil, now,
    missingPermissions,
    noTargetApps,
    missingPermissionLabel,
    currentAppName,
  });
  const hasServiceError = isNative ? !!serviceError : vm.hasError;

  const badgeLabel = displayedUnsupported ? '设备不支持'
    : targetsReady ? (missingPermissions ? '待授权' : '待开启')
    : isNative ? nativeStatusKey ? NATIVE_STATUS_LABELS[nativeStatusKey] : '正在确认'
    : noTargetApps ? '未配置' : isMonitoring ? '已开启' : '已暂停';
  const badgeClass = displayedUnsupported ? 'bg-red-100 text-red-800'
    : isNative ? nativeStatusKey ? NATIVE_STATUS_CLASSES[nativeStatusKey] : 'bg-amber-100 text-amber-800'
    : noTargetApps ? 'bg-amber-100 text-amber-800'
    : isMonitoring ? 'bg-green-100 text-green-800' : 'bg-gray-100 text-gray-600';

  return (
    <section className="mb-4" aria-label="保护状态">
      <div className="flex items-center justify-between mb-4">
        <h2 className="flex items-center gap-2 text-[16px] font-semibold"><Shield size={19} className="text-primary" aria-hidden="true" />保护状态</h2>
        <span className={`px-3 py-1 rounded-full text-[13px] font-medium ${badgeClass}`}>
          {badgeLabel}
        </span>
      </div>
      {displayedUnsupported && (
        <div className="bg-red-50 border border-red-200 rounded-xl p-4 mb-3" role="alert">
          <p className="text-[14px] leading-relaxed text-red-700 font-medium">{UNSUPPORTED_DEVICE_MESSAGE}</p>
          <p className="text-[14px] leading-relaxed text-red-700 mt-1 leading-relaxed">{UNSUPPORTED_DEVICE_DETAIL}</p>
        </div>
      )}
      {hasServiceError && !displayedUnsupported && (
        <div className="bg-red-50 border border-red-200 rounded-xl p-4 mb-3" role="alert">
          <p className="text-[14px] leading-relaxed text-red-700">{isNative ? serviceError : vm.errorMessage}</p>
          <div className="flex gap-2 mt-2">
            <button onClick={() => navigate('/permissions')} className="text-[14px] min-h-11 text-red-700 font-semibold underline underline-offset-4">
              检查权限
            </button>
            {!isNative && <button onClick={handleRetry} disabled={operationBusy} className="text-[14px] min-h-11 text-red-700 font-semibold underline underline-offset-4">
              重试开启
            </button>}
          </div>
        </div>
      )}
      {!displayedUnsupported && (missingPermissions || runtimeStatusNeedsAttention) && (
        <div className={`border rounded-xl p-4 mb-3 ${settingUp
          ? 'bg-primary/5 border-primary/20 text-primary-dark' : 'bg-red-50 border-red-200 text-red-700'}`}
          role={settingUp ? 'status' : 'alert'}>
          <p className="text-[14px] leading-relaxed">{missingPermissionLabel}</p>
          {missingPermissions && (
            <div className="flex gap-2 mt-2">
              <button onClick={() => navigate('/permissions')} className="text-[14px] min-h-11 font-semibold underline underline-offset-4">
                去授权
              </button>
            </div>
          )}
          {canRecover && (
            <button
              onClick={onRecover}
              disabled={operationBusy}
              aria-label="恢复保护"
              aria-busy={recovering}
              className="mt-2 text-[14px] min-h-11 text-red-700 font-semibold underline underline-offset-4 disabled:opacity-50"
            >
              {recovering ? '正在请求恢复...' : '恢复保护'}
            </button>
          )}
        </div>
      )}
      {recoveryPending && !protectionActive && (
        <p className="text-[13px] text-amber-700 mb-3" role="status">恢复请求已发送，正在等待设备心跳确认。</p>
      )}
      {isNative && nativeStatus?.strongBlockingRequested && !nativeStatus.strongBlockingOperational && (
        <div className="bg-amber-50 border border-amber-200 rounded-xl p-4 mb-3" role="alert">
          <p className="text-[13px] text-amber-700">{nativeStatusReason(nativeStatus.strongBlockingDegradedReason)}</p>
        </div>
      )}
      <div className="space-y-2.5 text-[14px]">
        {!displayedUnsupported && !noTargetApps && (protectionActive || blockState === 'RESTING' ? (
          <div className="flex justify-between gap-3">
            <span className="text-gray-500">当前状态</span>
            <span className="font-medium text-right">{blockState === 'RESTING' ? '正在休息'
              : blockState === 'GRACE' && vm.graceRemainingSeconds <= 0 ? '访问窗口已结束' : vm.stateLabel}</span>
          </div>
        ) : (
          <button type="button" onClick={() => navigate('/target-apps')}
            className="w-full flex min-h-11 items-center justify-between gap-3 text-gray-600">
            <span>{isNative && nativeStatusKey === null ? '等待设备确认' : '已选受限应用'}</span>
            <span className="font-medium text-primary inline-flex items-center gap-1">{profile.targetApps.length} 个<ChevronRight size={17} aria-hidden="true" /></span>
          </button>
        ))}
        {protectionActive && blockState !== 'BLOCKED' && blockState !== 'RESTING' && blockState !== 'GRACE' && (
          <div className="flex justify-between">
            <span className="text-gray-500">连续使用</span>
            <span className="font-semibold tabular-nums">{formatCountdown(vm.sessionSeconds)}</span>
          </div>
        )}
        {protectionActive && blockState !== 'BLOCKED' && blockState !== 'RESTING' && blockState !== 'GRACE' && !vm.nextThreshold.blocked && (
          <div className="flex justify-between gap-3">
            <span className="text-gray-500 shrink-0">下一阶段</span>
            <span className="font-medium text-primary text-right">{formatRemainingTime(vm.nextThreshold.remainingSeconds)} 后{vm.nextThreshold.label}</span>
          </div>
        )}
        {protectionActive && blockState !== 'RESTING' && blockState !== 'GRACE' && currentAppName && (
          <div className="flex justify-between">
            <span className="text-gray-500">最近识别</span>
            <span className="font-medium truncate text-right max-w-[62%]">{currentAppName}</span>
          </div>
        )}
        {noTargetApps && !displayedUnsupported && (
          <p className="text-[14px] text-gray-600">先选出容易刷过头的应用，再开启保护。</p>
        )}
      </div>
    </section>
  );
}

export default function Dashboard() {
  const navigate = useNavigate();
  const profile = useStore(s => s.profile);
  const stats = useStore(s => s.todayStats);
  const isMonitoring = useStore(s => s.isMonitoring);
  const setMonitoring = useStore(s => s.setMonitoring);
  const setServiceError = useStore(s => s.setServiceError);
  const blockState = useStore(s => s.blockState);
  const currentAppName = useStore(s => s.currentAppName);
  const resting = blockState === 'RESTING';
  const inGrace = blockState === 'GRACE';
  const restNotice = useStore(s => s.restNotice);
  const graceUntil = useStore(s => s.graceUntil);
  const [now, setNow] = useState(Date.now());
  const [summary, setSummary] = useState<PauseCounts & {
    blockCount: number; restCount: number; reflectionValue: number;
  }>({ blockCount: 0, restCount: 0, reflectionValue: 0 });
  const [reflection, setReflection] = useState<DailyReflection | ''>(getTodayReflection());
  const [reflectionError, setReflectionError] = useState('');
  const [summaryError, setSummaryError] = useState(false);
  const [summaryLoaded, setSummaryLoaded] = useState(!Capacitor.isNativePlatform());
  const [nativeScreenSeconds, setNativeScreenSeconds] = useState<number | null>(null);
  const [nativeTimeError, setNativeTimeError] = useState(false);
  const [toggling, setToggling] = useState(false);
  const [recovering, setRecovering] = useState(false);
  const [recoveryPending, setRecoveryPending] = useState(false);
  const monitoringOperation = useRef(false);
  const statusRequest = useRef(0);
  const { isNative, permissions, checking: checkingPermissions, error: permissionError } = useNativePermissions();
  const [nativeProtectionStatus, setNativeProtectionStatus] = useState<NativeProtectionStatus | null>(null);
  const noTargetApps = profile.targetApps.length === 0;
  const reminders = isNative && nativeProtectionStatus?.reminderEnabled === true;
  const remindersPaused = isNative && !reminders && nativeProtectionStatus?.reminderChosen === true;
  const reminderMode = reminders || remindersPaused;
  const [homeError, setHomeError] = useState(false);
  const unsupportedDevice = isNative && (
    permissions.unsupportedDevice === true
    || nativeProtectionStatus?.status === 'UNSUPPORTED'
  );
  const localProtectionActive = isMonitoring && !noTargetApps && !unsupportedDevice;
  const protectionActive = isNative
    ? nativeProtectionStatus?.coreProtectionOperational === true
    : localProtectionActive;
  const nativeMonitoringEnabled = nativeProtectionStatus?.monitoringEnabled ?? isMonitoring;
  const missingPermission = isNative && nativeProtectionStatus
    ? nativePermissionsMissing(nativeProtectionStatus)
    : false;
  const missingCritical = isNative && !nativeProtectionStatus && localProtectionActive
    && !checkingPermissions && !permissionError
    && (!permissions.hasUsageStats || !permissions.hasOverlay);
  const missingCriticalLabel = !permissions.hasUsageStats
    ? '使用情况访问权限已失效'
    : !permissions.hasOverlay
      ? '悬浮窗权限已失效'
      : '保护权限已失效';

  useEffect(() => {
    if (!isNative) {
      setNativeProtectionStatus(null);
      return;
    }
    let active = true;
    let pending = false;
    const refresh = () => {
      if (pending || document.hidden || monitoringOperation.current) return;
      pending = true;
      const request = ++statusRequest.current;
      nativeRead(NativeFlow.getProtectionStatus()).then(status => {
        if (!active || request !== statusRequest.current) return;
        setNativeProtectionStatus(status);
        if (status?.coreProtectionOperational) setRecoveryPending(false);
      }).catch(() => {
        if (active && request === statusRequest.current) setNativeProtectionStatus(null);
      }).finally(() => { pending = false; });
    };
    window.addEventListener('focus', refresh);
    document.addEventListener('visibilitychange', refresh);
    refresh();
    const timer = window.setInterval(refresh, 2_000);
    return () => {
      active = false;
      window.removeEventListener('focus', refresh);
      document.removeEventListener('visibilitychange', refresh);
      window.clearInterval(timer);
    };
  }, [isNative]);

  const runtimeStatusNeedsAttention = isNative
    && nativeProtectionStatus !== null
    && !nativeProtectionStatus.coreProtectionOperational
    && nativeProtectionStatus.status !== 'PAUSED'
    && nativeProtectionStatus.status !== 'UNCONFIGURED'
    && nativeProtectionStatus.status !== 'UNSUPPORTED';
  const setupPermissionLabel = !nativeProtectionStatus?.permissions.hasUsageStats
    ? !nativeProtectionStatus?.permissions.hasOverlay
      ? '开启保护前，请先授权使用情况访问和悬浮窗。' : '开启保护前，请先授权使用情况访问。'
    : '开启保护前，请先授权悬浮窗。';
  const statusIssueLabel = nativeProtectionStatus?.status === 'UNCONFIGURED' && missingPermission
    ? setupPermissionLabel : nativeProtectionStatus
    ? nativeStatusReason(missingPermission
      ? !nativeProtectionStatus.permissions.hasUsageStats || nativeProtectionStatus.reason === 'USAGE_ACCESS_MISSING'
        ? 'USAGE_ACCESS_MISSING' : 'OVERLAY_MISSING'
      : nativeProtectionStatus.reason)
    : missingCriticalLabel;
  const monitoringIntent = isNative ? nativeMonitoringEnabled : isMonitoring;
  const canRecover = isNative && isMonitoring && profile.onboardingDone
    && !noTargetApps && !unsupportedDevice && nativeStatusRecoverable(nativeProtectionStatus);
  const operationBusy = toggling || recovering;

  useEffect(() => {
    if (!restNotice) return;
    const clear = () => {
      if (useStore.getState().restNotice === restNotice) useStore.setState({ restNotice: '' });
    };
    const timeout = window.setTimeout(clear, 15_000);
    return () => window.clearTimeout(timeout);
  }, [restNotice]);

  useEffect(() => {
    const refreshClock = () => { if (!document.hidden) setNow(Date.now()); };
    refreshClock();
    document.addEventListener('visibilitychange', refreshClock);
    const timer = setInterval(refreshClock, inGrace ? 1000 : 60_000);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', refreshClock);
    };
  }, [inGrace]);

  useEffect(() => {
    let active = true;
    let summaryVersion = 0;
    const refreshSummary = () => {
      if (Capacitor.isNativePlatform()) {
        if (document.visibilityState === 'hidden') return;
        const version = ++summaryVersion;
        const isCurrent = () => active && version === summaryVersion;
        const before = useStore.getState();
        nativeRead(NativeFlow.getUsageStats()).then(result => {
          if (!isCurrent()) return;
          const seconds = nonNegativeNumber(result.screenTimeSeconds);
          setNativeScreenSeconds(seconds);
          const store = useStore.getState();
          if (seconds !== store.todayStats.totalScreenTime) store.setScreenTime(seconds);
          setNativeTimeError(false);
        }).catch(() => {
          if (!isCurrent()) return;
          setNativeScreenSeconds(null);
          setNativeTimeError(true);
        });
        nativeRead(NativeFlow.getDashboardSummary()).then(result => {
          if (!isCurrent()) return;
          setSummary(result);
          setSummaryError(false);
          setSummaryLoaded(true);
          const current = useStore.getState();
          if (current.points === before.points && current.streak === before.streak
              && Number.isFinite(result.points) && Number.isFinite(result.streak)) {
            useStore.setState({ points: result.points, streak: result.streak });
          }
        }).catch(() => {
          if (isCurrent()) {
            setSummaryError(true);
            setSummaryLoaded(false);
          }
        });
      }
    };
    refreshSummary();
    document.addEventListener('visibilitychange', refreshSummary);
    const summaryTimer = Capacitor.isNativePlatform()
      ? setInterval(refreshSummary, 15_000)
      : undefined;
    return () => {
      active = false;
      document.removeEventListener('visibilitychange', refreshSummary);
      if (summaryTimer) clearInterval(summaryTimer);
    };
  }, []);

  useEffect(() => {
    if (!Capacitor.isNativePlatform() || summary.reflectionValue === 0) return;
    setReflection(summary.reflectionValue === 3 ? 'helped' : summary.reflectionValue === 2 ? 'neutral' : 'not_helped');
  }, [summary.reflectionValue]);

  const submitReflection = async (value: DailyReflection) => {
    setReflection(value);
    setSummary(current => ({
      ...current,
      reflectionValue: value === 'helped' ? 3 : value === 'neutral' ? 2 : 1,
    }));
    setReflectionError('');
    saveTodayReflection(value);
    if (!Capacitor.isNativePlatform()) return;
    try {
      await NativeFlow.saveDailyReflection({ value });
    } catch {
      setReflectionError('反馈暂时未写入本机，请再点一次。');
    }
  };

  const handleToggleMonitoring = async () => {
    if (monitoringOperation.current) return;
    if (noTargetApps || unsupportedDevice) return;
    const nextMonitoring = !monitoringIntent;
    monitoringOperation.current = true;
    statusRequest.current++;
    setToggling(true);
    setRecoveryPending(false);
    try {
      if (isNative) {
        await syncNativeMonitoring(nextMonitoring, profile.sessionLimit, profile.targetApps);
        setMonitoring(nextMonitoring);
        setServiceError('');
        setNativeProtectionStatus(null);
        const status = await nativeRead(NativeFlow.getProtectionStatus()).catch(() => null);
        setNativeProtectionStatus(status);
        if (status) setMonitoring(status.monitoringEnabled);
      } else {
        setMonitoring(nextMonitoring);
        await new Promise(r => setTimeout(r, 300));
      }
    } catch (error) {
      const message = error instanceof Error && error.message
        ? error.message
        : nextMonitoring ? '保护服务启动失败，请检查权限后重试。' : '保护服务停止失败，请重试。';
      setServiceError(message);
      if (isNative) {
        // The write may have succeeded before Android rejected the command.
        const status = await nativeRead(NativeFlow.getProtectionStatus()).catch(() => null);
        setNativeProtectionStatus(status);
        if (status) setMonitoring(status.monitoringEnabled);
      }
    } finally {
      monitoringOperation.current = false;
      setToggling(false);
    }
  };

  const handleRecoverMonitoring = async () => {
    if (monitoringOperation.current || !canRecover) return;
    monitoringOperation.current = true;
    statusRequest.current++;
    setRecovering(true);
    setRecoveryPending(false);
    try {
      // Recheck both native and local intent after the asynchronous preflight.
      // A stale card must never turn a newly paused or unconfigured service on.
      const status = await nativeRead(NativeFlow.getProtectionStatus());
      setNativeProtectionStatus(status);
      const latest = useStore.getState();
      if (!latest.isMonitoring || !latest.profile.onboardingDone || latest.profile.targetApps.length === 0) return;
      if (status && nativePermissionsMissing(status)) {
        navigate('/permissions');
        return;
      }
      if (!nativeStatusRecoverable(status)) return;

      // Only an explicit action retries a stale service. Never change the owner's intent.
      let recoveryFailure = '';
      try {
        await syncNativeMonitoring(true, latest.profile.sessionLimit, latest.profile.targetApps);
      } catch (error) {
        recoveryFailure = error instanceof Error && error.message
          ? error.message
          : '恢复保护失败，请检查权限和后台设置后重试。';
      }
      if (!useStore.getState().isMonitoring) {
        // A rejected start can already have persisted native enabled=true.
        // Reconcile a newer pause even after failure, without losing its cause.
        try {
          await syncNativeMonitoring(false, latest.profile.sessionLimit, latest.profile.targetApps);
        } catch (error) {
          const pauseFailure = error instanceof Error && error.message
            ? error.message : '停止保护服务失败，请重试。';
          throw new Error(`${recoveryFailure ? `${recoveryFailure}；` : ''}暂停保护失败：${pauseFailure}`);
        }
      }
      if (recoveryFailure) throw new Error(recoveryFailure);
      const confirmed = await nativeRead(NativeFlow.getProtectionStatus());
      setNativeProtectionStatus(confirmed);
      setServiceError('');
      setRecoveryPending(useStore.getState().isMonitoring && confirmed?.coreProtectionOperational !== true);
    } catch (error) {
      setServiceError(error instanceof Error && error.message
        ? error.message
        : '恢复保护失败，请检查权限和后台设置后重试。');
    } finally {
      monitoringOperation.current = false;
      setRecovering(false);
    }
  };

  const goalSeconds = profile.dailyGoal * 60;
  const dailyScreenSeconds = isNative ? nativeScreenSeconds : stats.totalScreenTime;
  const progress = goalSeconds > 0 && dailyScreenSeconds !== null ? Math.min(1, Math.max(0, dailyScreenSeconds / goalSeconds)) : 0;
  const graceSeconds = inGrace && !unsupportedDevice && !noTargetApps ? Math.max(0, Math.ceil((graceUntil - now) / 1000)) : 0;
  const duration = formatDuration(profile.restDuration);
  const restHint = resting ? '返回正在进行的休息'
    : protectionActive && blockState === 'BLOCKED' ? `完成${duration}休息并确认，下一轮从零开始`
    : protectionActive && blockState === 'COGNITION' ? `已到连续使用限额，休息${duration}吧`
    : protectionActive && blockState === 'PERCEPTION' ? '快到连续使用限额了'
    : `${duration}，放松一下眼睛和身体`;
  const summaryUnavailable = isNative && (!summaryLoaded || summaryError);
  const displayedRestCount = summaryUnavailable ? '--' : isNative ? summary.restCount : stats.restCount;
  const quietOverview = isNative && (unsupportedDevice || reminderMode);
  const measured = (value?: number) => !summaryUnavailable && value !== undefined && Number.isSafeInteger(value) && value >= 0 ? value : '--';
  const displayedInterventionCount = isNative ? measured(summary.blockCount) : stats.interventionCount;

  const timeline = useMemo(() => {
    const activities = getTodayActivities();
    return activities
      .slice(-8)
      .reverse()
      .map(item => ({
        time: new Date(item.at).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' }),
        app: item.app,
        duration: formatDuration(item.durationSec),
        color:
          item.type === 'rest' ? '#367C98' :
          item.type === 'intervention' ? '#A77A48' :
          '#247353',
      }));
  }, [stats.totalScreenTime, stats.restCount, stats.interventionCount]);

  return (
    <div className="flex flex-col pb-28 px-4 min-[360px]:px-5 sm:px-8 pt-6 full-screen">
      <header className="flex items-center justify-between gap-2 mb-5">
        <div>
          <p className="text-[14px] text-gray-500 mb-1">{new Date(now).toLocaleDateString('zh-CN', { month: 'long', day: 'numeric', weekday: 'short' })}</p>
          <h1 className="page-heading"><span className="inline-block">把时间，</span><span className="inline-block">留给自己</span></h1>
        </div>
        <BrandMark />
      </header>

      {restNotice && (
        <div className="card mb-4 py-2 pl-4 pr-1.5 flex gap-2.5 items-center text-[14px] leading-relaxed text-primary" role="status">
          <Info size={18} className="shrink-0" aria-hidden="true" />
          <p className="flex-1">{restNotice}</p>
          <button type="button" aria-label="关闭休息提示" className="shrink-0 w-11 h-11 grid place-items-center rounded-full"
            onClick={() => useStore.setState({ restNotice: '' })}><X size={17} /></button>
        </div>
      )}

      <section className="card-lg overflow-hidden mb-4" aria-label="今日概览">
        {quietOverview ? (
          <div className="relative bg-primary-dark text-white">
            <div className="absolute inset-0"><Landscape home /></div>
            <div className="relative p-5">
              <p className="text-sm">今天 · 只提醒</p>
              <div className="mt-5 grid grid-cols-2 gap-3 tabular-nums">
                <div className="flex flex-col justify-between"><p className="text-[13px] text-balance">提醒后停下</p><p className="text-[30px] font-semibold">{measured(summary.reminderStopCount)}<span className="ml-1 text-sm">次</span></p></div>
                <div className="flex flex-col justify-between"><p className="text-[13px] text-balance">自由休息</p><p className="text-[30px] font-semibold">{measured(summary.localBreakCount)}<span className="ml-1 text-sm">次</span></p></div>
              </div>
              <p className="mt-4 text-[13px] leading-relaxed">通知后离开满 30 秒才计一次。自由休息由你主动保存。</p>
            </div>
          </div>
        ) : (<>
          <div className="relative bg-primary-dark text-white">
            <div className="absolute inset-0"><Landscape home /></div>
            <div className="relative p-5">
              <p className="text-[14px] font-medium">今日受限应用用时</p>
              <h2 className="text-[clamp(30px,9vw,40px)] font-bold tabular-nums mt-1 mb-6" data-testid="dashboard-total-time">
                {dailyScreenSeconds === null ? '--' : formatUsageTime(dailyScreenSeconds)}
              </h2>
              <div className="flex items-end justify-between flex-wrap gap-x-3 gap-y-1 text-[13px] font-medium mb-2">
                <span>{dailyScreenSeconds === null ? nativeTimeError ? '暂时无法读取设备记录' : '正在读取设备记录'
                  : describeBudget(dailyScreenSeconds, goalSeconds)}</span>
                {goalSeconds > 0 && <span>每日目标 {formatGoal(profile.dailyGoal)}</span>}
              </div>
              <div className="w-full h-1.5 bg-white/30 rounded-full overflow-hidden" role="progressbar" aria-label="今日目标应用使用时间占每日目标" aria-valuemin={0} aria-valuemax={100} aria-valuenow={dailyScreenSeconds === null ? undefined : Math.round(progress * 100)} aria-valuetext={dailyScreenSeconds === null ? '设备记录尚未读取' : undefined}>
                <div style={{ width: `${progress * 100}%` }}
                  className={`goal-progress h-full rounded-full ${progress >= 1 ? 'bg-[#ffdb9b]' : 'bg-[#bff5d5]'}`}
                />
              </div>
            </div>
          </div>
          <div className="grid grid-cols-[1.14fr_1fr_1fr] py-4 divide-x divide-gray-200 text-center tabular-nums">
              <div className="flex flex-col justify-between">
                <p className="text-[13px] text-gray-600 text-balance">拦截前停下</p>
                <p className="text-[21px] font-semibold text-primary mt-1">{measured(summary.earlyStopCount)}<span className="ml-1 text-[13px] font-normal">次</span></p>
              </div>
            <div className="flex flex-col justify-between">
              <p className="text-[13px] text-gray-600 text-balance">完成休息</p>
              <p className="text-[21px] font-semibold mt-1">{displayedRestCount}<span className="ml-1 text-[13px] font-normal">次</span></p>
            </div>
            <div className="flex flex-col justify-between">
              <p className="text-[13px] text-gray-600 text-balance">{isNative ? '今日阻断' : '预览干预'}</p>
              <p className="text-[21px] font-semibold mt-1">{displayedInterventionCount}<span className="ml-1 text-[13px] font-normal">次</span></p>
            </div>
            </div>
            {graceSeconds > 0 && <p className="text-center pb-3 text-sm text-primary"><span>访问窗口</span> · <span>{formatCountdown(graceSeconds)}</span></p>}
            {!isNative && <p className="text-center px-3 pb-3 text-[13px] text-gray-500">浏览器预览无法识别实际离开次数</p>}
        </>)}
      </section>

      {summaryError ? <p className="-mt-2 mb-4 text-[12px] text-gray-500" role="status">今日计数暂未读取成功，稍后会自动重试。</p> : null}

      {quietOverview && (
        <div className="card p-4 mb-4">
          <h2 className="text-[16px] font-semibold">{reminders ? '已选择自动提醒' : remindersPaused ? '自动提醒已暂停' : '可以试用自动提醒'}</h2>
          <p className="text-[14px] leading-relaxed mt-1 text-gray-600">
            {reminders ? '通知里可以直接开始 2 分钟自由休息。只提醒不拦截，也不累计保护用时。'
              : remindersPaused ? '只提醒无需悬浮窗。回到首页即可调整时长、选择应用或重新开启。'
              : '按所选应用的使用时长发通知。后台受限时，提醒可能延迟。'}
          </p>
          <button type="button" className="btn-primary w-full mt-3"
            onClick={() => { void NativeFlow.openNativeHome().catch(() => setHomeError(true)); }}>
            回到首页管理提醒
          </button>
          {homeError && <p role="alert" className="text-sm text-error mt-2">请通过系统返回键回到首页。</p>}
        </div>
      )}
      {!reminderMode && <div className="card p-4 min-[360px]:p-5 mb-4">
        <ProtectionStatusCard
          now={now}
          isNative={isNative}
          nativeStatus={nativeProtectionStatus}
          missingPermissions={missingCritical || missingPermission}
          runtimeStatusNeedsAttention={runtimeStatusNeedsAttention}
          missingPermissionLabel={statusIssueLabel}
          currentAppName={currentAppName}
          unsupportedDevice={unsupportedDevice}
          canRecover={canRecover}
          onRecover={() => void handleRecoverMonitoring()}
          operationBusy={operationBusy}
          recovering={recovering}
          recoveryPending={recoveryPending && isMonitoring && monitoringIntent}
        />
        {noTargetApps && !unsupportedDevice ? (
          <button onClick={() => navigate('/target-apps')} className="btn-primary w-full flex items-center justify-center gap-1">
            选择受限应用 <ChevronRight size={17} aria-hidden="true" />
          </button>
        ) : (
          <button
            onClick={handleToggleMonitoring}
            disabled={operationBusy || unsupportedDevice}
            className={`w-full min-h-12 flex items-center justify-center gap-2 rounded-2xl px-3 py-3 text-[15px] font-semibold transition-colors ${
              unsupportedDevice ? 'bg-gray-100 text-gray-500' : monitoringIntent ? 'bg-gray-100 text-gray-700' : 'bg-primary text-white'
            }`}
            aria-label={unsupportedDevice ? UNSUPPORTED_DEVICE_MESSAGE : monitoringIntent ? '暂停保护' : '开启保护'}
            aria-busy={operationBusy}
          >
            {!unsupportedDevice && (monitoringIntent ? <Pause size={17} aria-hidden="true" /> : <Play size={17} aria-hidden="true" />)}
            {unsupportedDevice ? '自动拦截暂不可用' : toggling ? (monitoringIntent ? '正在暂停…' : '正在开启…') : (monitoringIntent ? '暂停保护' : '开启保护')}
          </button>
        )}
      </div>}

      {unsupportedDevice || reminderMode ? <LocalBreakLink /> : (
        <button
          onClick={() => navigate('/rest')}
          className="rest-action w-full rounded-[20px] bg-[#dcefe3] text-primary-dark flex items-center gap-3 px-4 py-4 text-left mb-4"
        >
          <span className="shrink-0 w-11 h-11 rounded-full bg-primary text-white grid place-items-center">
            <Moon size={22} aria-hidden="true" />
          </span>
          <div className="flex-1">
            <p className="text-[17px] font-semibold">{resting ? '继续休息' : '开始休息'}</p>
            <p className="mt-0.5 text-[13px] leading-relaxed">{restHint}</p>
          </div>
          <ArrowUpRight size={21} aria-hidden="true" />
        </button>
      )}

      <section className="card p-4 min-[360px]:p-5 mb-4" data-testid="daily-reflection" aria-labelledby="reflection-heading">
        <h2 id="reflection-heading" className="text-[16px] font-semibold text-gray-900">今天的提醒，对你有帮助吗？</h2>
        <p className="text-[13px] leading-relaxed text-gray-500 mt-1.5">仅在本机保存，今天可以随时修改。</p>
        <div className="grid grid-cols-3 gap-2 mt-3">
          {([
            ['helped', '有帮助'],
            ['neutral', '一般'],
            ['not_helped', '没帮助'],
          ] as const).map(([value, label]) => (
            <button
              key={value}
              data-testid={`reflection-${value}`}
              onClick={() => void submitReflection(value)}
              aria-pressed={reflection === value}
              className={`min-h-11 rounded-xl py-2.5 text-[14px] font-medium border transition-colors ${
                reflection === value
                  ? 'bg-primary text-white border-primary'
                  : 'bg-white text-gray-600 border-gray-200'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
        {reflectionError && <p className="text-[12px] text-error mt-2" role="alert">{reflectionError}</p>}
      </section>

      {isNative ? (
        <button type="button" onClick={() => navigate('/stats')}
          className="card w-full flex items-center text-left gap-3 p-4 active:scale-[0.99]">
          <span className="grid place-items-center w-10 h-10 rounded-2xl bg-primary/10 text-primary shrink-0">
            <ChartNoAxesColumn size={22} aria-hidden="true" />
          </span>
          <span className="flex-1 min-w-0">
            <span className="block text-[16px] font-semibold">{quietOverview ? '停下来几次' : '使用趋势'}</span>
            <span className="block text-[13px] text-gray-500 mt-1">{quietOverview ? '提醒后的离开和自由休息记录' : '各应用用时与近 7 天变化'}</span>
          </span>
          <ChevronRight size={18} aria-hidden="true" className="shrink-0 text-gray-500" />
        </button>
      ) : (
        <div className="flex items-center justify-between mb-2">
          <h2 className="text-[16px] font-semibold">今日活动</h2>
          <button onClick={() => navigate('/stats')} className="flex items-center gap-1 min-h-11 text-[14px] font-semibold text-primary">
            查看统计 <ChevronRight size={16} aria-hidden="true" />
          </button>
        </div>
      )}

      {!isNative && <div className="card p-4">
        {timeline.length === 0 ? (
          <div className="flex items-center gap-3 text-gray-500">
            <Clock size={20} className="shrink-0" aria-hidden="true" />
            <p className="text-[14px] leading-relaxed">
              {protectionActive ? '使用与休息记录会出现在这里。' : '还没有今日活动'}
            </p>
          </div>
        ) : timeline.map((item, i) => (
          <div key={`${item.time}-${i}`} className="flex items-center gap-3 py-3 border-b border-gray-100 last:border-b-0">
            <span className="text-[13px] text-gray-500 w-11 shrink-0 tabular-nums">{item.time}</span>
            <div className="w-1.5 h-1.5 rounded-full shrink-0" style={{ backgroundColor: item.color }} aria-hidden="true" />
            <span className="text-[14px] text-gray-900 flex-1 truncate">{item.app}</span>
            <span className="text-[13px] text-gray-500">{item.duration}</span>
          </div>
        ))}
      </div>}
    </div>
  );
}
