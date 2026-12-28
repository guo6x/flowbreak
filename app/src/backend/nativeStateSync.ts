import { getAppName } from './appNames';
import { NativeFlow, type BlockState } from './nativeFlow';
import type { InterventionLevel } from './fatigueEngine';
import { useStore } from '../hooks/useStore';
import { nativeRead } from './nativeRead';
import { markRestInterruptionSeen, REST_INTERRUPTED_NOTICE } from './storage';

const INTERRUPTION_NOTICE_LIFETIME_MS = 10 * 60_000;

// WebView may lose its marker on process death. A failed or delayed native
// write must not hold up routing or the live counter.
export async function acknowledgeRestInterruption(sessionId: number) {
  if (!Number.isSafeInteger(sessionId) || sessionId <= 0) return;
  try {
    await NativeFlow.acknowledgeRestInterruption({ sessionId });
  } catch {
    // Keep the local marker as the fallback.
  }
}

/** The protection counter has a separate lifetime from the statistics query. */
function applyBlock(
  block: Awaited<ReturnType<typeof NativeFlow.getBlockState>>,
  sessionLimit: number,
  onDashboard: boolean,
): void {
  const levelMap: Partial<Record<BlockState, InterventionLevel>> = {
    PERCEPTION: 'PERCEPTION',
    COGNITION: 'COGNITION',
    BLOCKED: 'ACTION',
  };
  const normalizedScore = Math.min(
    1,
    Math.max(0, block.sessionSeconds / 60 / Math.max(1, sessionLimit)),
  );
  // A process restart can skip RestMode's final read. Recover only an explicit,
  // recent interruption on Home, never guess a cause from a return to IDLE.
  const id = block.interruptedRestSessionId ?? 0;
  const at = block.interruptedRestAt ?? 0;
  const age = Date.now() - at;
  const notify = onDashboard && block.state !== 'RESTING' && block.state !== 'GRACE'
    && !block.restSessionId && id > (block.completedRestSessionId ?? 0)
    && at > 0 && age >= 0 && age <= INTERRUPTION_NOTICE_LIFETIME_MS
    && !block.interruptionNoticeSeen && !useStore.getState().restNotice && markRestInterruptionSeen(id);
  useStore.setState({
    ...(notify ? { restNotice: REST_INTERRUPTED_NOTICE } : {}),
    fatigueScore: normalizedScore,
    fatigueLevel: levelMap[block.state] || 'NONE',
    continuousSessionSeconds: Math.max(0, block.sessionSeconds),
    blockState: block.state,
    graceUntil: block.graceUntil,
    blockedPackage: block.blockedPackage,
  });
  if (notify) void acknowledgeRestInterruption(id);
}

// One current read per lane. A slow statistics query must not delay a
// change to RESTING, BLOCKED, or GRACE. Resume discards stale snapshots.
function pollWhenVisible<T>(
  read: () => Promise<T>,
  apply: (value: T) => void,
  intervalMs: number,
  isCounter = false,
) {
  let active = true;
  let inFlight = false;
  let generation = 0;
  let queued = false;
  const syncNativeState = async () => {
    // A slow bridge must not queue overlapping snapshots that can publish old
    // protection state after a newer read, or accumulate redundant native work.
    if (!active || inFlight || document.hidden) return;
    inFlight = true;
    const requestedAt = generation;
    const before = useStore.getState();
    try {
      const value = await nativeRead(read());
      const current = useStore.getState();
      if (!active || requestedAt !== generation || document.hidden
        || (isCounter && (current.blockState !== before.blockState || current.graceUntil !== before.graceUntil))
        || current.isMonitoring !== before.isMonitoring) return;
      apply(value);
    } catch {
      // Permission and service startup can briefly lag the WebView.
    } finally {
      inFlight = false;
      if (queued) {
        queued = false;
        void syncNativeState();
      }
    }
  };

  const onResume = () => {
    generation++;
    if (document.hidden) return;
    if (inFlight) queued = true;
    else void syncNativeState();
  };
  document.addEventListener('visibilitychange', onResume);
  window.addEventListener('pageshow', onResume);
  window.addEventListener('focus', onResume);
  void syncNativeState();
  const timer = window.setInterval(() => { void syncNativeState(); }, intervalMs);
  return () => {
    active = false;
    window.clearInterval(timer);
    document.removeEventListener('visibilitychange', onResume);
    window.removeEventListener('pageshow', onResume);
    window.removeEventListener('focus', onResume);
  };
}

export function startNativeStatePolling(sessionLimit: number, intervalMs?: number, onDashboard = false): () => void {
  const stopCounter = pollWhenVisible(
    () => NativeFlow.getBlockState(), block => applyBlock(block, sessionLimit, onDashboard), intervalMs ?? 2_000, true,
  );
  const stopSummary = pollWhenVisible(
    // Home handles loading, errors and the visible total in one place.
    async () => Promise.allSettled([NativeFlow.getCurrentApp(), onDashboard ? null : NativeFlow.getUsageStats()]),
    ([app, usage]) => {
      const store = useStore.getState();
      const foreground = app.status === 'fulfilled' ? app.value : undefined;
      const pkg = foreground?.packageName ?? '';
      // The last foreground sample can still point at Home or Settings on resume.
      // Only a selected target belongs in the user's protection summary.
      const name = pkg && store.profile.targetApps.includes(pkg)
        && pkg !== 'com.flowbreak.app' && pkg !== 'com.flowbreak.app.cn'
        ? foreground?.label?.trim() || getAppName(pkg)
        : '';
      if (name !== store.currentAppName) store.setCurrentAppName(name);
      if (usage.status !== 'fulfilled' || !usage.value) return;
      const seconds = Math.max(0, usage.value.screenTimeSeconds);
      if (Number.isFinite(seconds) && seconds !== store.todayStats.totalScreenTime) store.setScreenTime(seconds);
    },
    intervalMs ?? 10_000,
  );
  return () => { stopCounter(); stopSummary(); };
}
