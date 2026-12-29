import { useState, useEffect, useRef } from 'react';

export interface UseRestTimerOptions {
  /** Total rest duration in seconds (used for progress calculation). */
  totalDuration: number;
  /** Initial remaining seconds before native sync. */
  initialSeconds: number;
  /** Remaining milliseconds from the monotonic native clock, or null until synced. */
  nativeRemainingMs: number | null;
  /** Each successful sample has its own anchor, even if its value is repeated. */
  nativeSampleAt?: number;
  /** Whether running on Capacitor native platform. */
  isNative: boolean;
  /** Whether the timer should be ticking (equivalent to !showReward && restReady). */
  active: boolean;
  /** Whether the user pressed pause (web only). */
  isPaused: boolean;
}

export interface UseRestTimerResult {
  timeLeft: number;
  setTimeLeft: React.Dispatch<React.SetStateAction<number>>;
  progress: number;
}

export function useRestTimer(options: UseRestTimerOptions): UseRestTimerResult {
  const {
    totalDuration,
    initialSeconds,
    nativeRemainingMs,
    nativeSampleAt,
    isNative,
    active,
    isPaused,
  } = options;
  const [timeLeft, setTimeLeft] = useState(initialSeconds);
  const webRemainingMs = useRef(initialSeconds * 1000);
  const paused = !isNative && isPaused;

  useEffect(() => {
    if (!active || paused) return;
    const remaining = isNative ? nativeRemainingMs : webRemainingMs.current;
    if (remaining === null || !Number.isFinite(remaining)) return;
    const start = isNative && nativeSampleAt !== undefined ? nativeSampleAt : performance.now();
    const end = start + Math.max(0, remaining);
    let timer: number | undefined;
    const update = () => {
      window.clearTimeout(timer);
      const left = Math.max(0, end - performance.now());
      setTimeLeft(Math.ceil(left / 1000));
      // Wake at the next displayed second. A late callback catches up in one step.
      if (left > 0) timer = window.setTimeout(update, Math.max(1, Math.ceil(left % 1000 || 1000)));
    };
    update();
    window.addEventListener('pageshow', update);
    document.addEventListener('visibilitychange', update);
    return () => {
      if (!isNative) webRemainingMs.current = Math.max(0, end - performance.now());
      window.clearTimeout(timer);
      window.removeEventListener('pageshow', update);
      document.removeEventListener('visibilitychange', update);
    };
  }, [isNative, active, nativeRemainingMs, nativeSampleAt, paused]);

  // A scheduled tick and a rejected native read can land in the same render.
  // Never render the tick from the superseded sample.
  const visibleSeconds = isNative && nativeRemainingMs === null ? 0 : timeLeft;
  const progress = totalDuration > 0 ? Math.min(1, Math.max(0, 1 - visibleSeconds / totalDuration)) : 0;
  return { timeLeft: visibleSeconds, setTimeLeft, progress };
}
