// src/pages/RestMode.tsx
// PRD 2.3.2 + 6.2.3 休息引导全屏页面
//
// Refactored into a thin orchestration layer. Visuals live in
// ./rest-mode/RestActivityView.tsx and ./rest-mode/RestCompleteView.tsx,
// ambient audio in ./rest-mode/ambientAudio.ts + useRestAudio.ts,
// the countdown timer in ./rest-mode/useRestTimer.ts, static activity
// data in ./rest-mode/activities.ts, theme data in ./rest-mode/themeData.ts,
// and pure colour/time helpers in ./rest-mode/colorUtils.ts.
//

import { useState, useEffect, useRef, useMemo } from 'react';
import { MotionConfig } from 'framer-motion';
import { useNavigate, useLocation } from 'react-router';
import { Capacitor } from '@capacitor/core';
import { useStore } from '../hooks/useStore';
import { NativeFlow } from '../backend/nativeFlow';
import { nativeRead } from '../backend/nativeRead';
import { markRestInterruptionSeen, REST_INTERRUPTED_NOTICE } from '../backend/storage';
import { acknowledgeRestInterruption } from '../backend/nativeStateSync';

import { activities, getActivityByIndex } from './rest-mode/activities';
import { themedParticles, calmColor } from './rest-mode/themeData';
import { lerpColor } from './rest-mode/colorUtils';
import { playChime } from './rest-mode/ambientAudio';
import { useRestTimer } from './rest-mode/useRestTimer';
import { useRestAudio } from './rest-mode/useRestAudio';
import RestActivityView from './rest-mode/RestActivityView';
import RestCompleteView from './rest-mode/RestCompleteView';

const NATIVE_BEGIN_CONFIRMATION_TIMEOUT_MS = 30_000;

type NativeRestState = Awaited<ReturnType<typeof NativeFlow.getBlockState>>;

function hasRestClock(state: NativeRestState): state is NativeRestState & { restRemainingMs: number } {
  return state.restClockValid === true && !state.restCancellationPending
    && Number.isFinite(state.restRequiredSeconds) && state.restRequiredSeconds > 0
    && typeof state.restRemainingMs === 'number' && Number.isFinite(state.restRemainingMs)
    && state.restRemainingMs >= 0 && state.restRemainingMs <= state.restRequiredSeconds * 1000;
}

function clockIssue(state: NativeRestState) {
  return state.restCancellationPending
    ? '本次休息已中断，正在同步取消结果。'
    : '休息计时暂时无法确认，正在恢复保护状态。';
}

// State changes also follow permission loss, clock recovery, or a newer
// request. Only a matching native receipt proves why this session ended.
function restEndNotice(state: NativeRestState, sessionId: number | null) {
  if (sessionId && state.interruptedRestSessionId === sessionId) {
    markRestInterruptionSeen(sessionId);
    if (!state.interruptionNoticeSeen) void acknowledgeRestInterruption(sessionId);
    return REST_INTERRUPTED_NOTICE;
  }
  if (sessionId && state.completedRestSessionId === sessionId) {
    return '本次休息已完成，记录已保存。';
  }
  return '本次休息已结束，未确认完成。可以重新开始休息。';
}

/**
 * Vibration is best-effort and must not run in a browser before sticky user
 * activation, because Chromium reports an uncaught console error for it.
 * Older Android WebViews may not expose UserActivation; retain native haptics
 * there, but fail closed in browsers where activation cannot be established.
 */
function vibrateIfActivated(durationMs: number, isNative: boolean): void {
  if (typeof navigator === 'undefined' || typeof navigator.vibrate !== 'function') return;

  const activation = (navigator as Navigator & {
    userActivation?: { hasBeenActive?: boolean } | null;
  }).userActivation;
  const activated = activation == null ? isNative : activation.hasBeenActive === true;
  if (!activated) return;

  try { navigator.vibrate(durationMs); } catch { /* best-effort feedback must not interrupt rest */ }
}

function cancelNativeRestOnce(
  beginRequestToken: string,
  cancelledRestRef: { current: boolean },
  cancellationPromiseRef: { current: Promise<void> | null },
): Promise<void> {
  if (cancelledRestRef.current) return Promise.resolve();
  if (cancellationPromiseRef.current) return cancellationPromiseRef.current;

  const cancellation = NativeFlow.cancelRest({ beginRequestToken });
  cancellationPromiseRef.current = cancellation;
  void cancellation.then(
    () => {
      cancelledRestRef.current = true;
      if (cancellationPromiseRef.current === cancellation) {
        cancellationPromiseRef.current = null;
      }
    },
    () => {
      if (cancellationPromiseRef.current === cancellation) {
        cancellationPromiseRef.current = null;
      }
    },
  );
  return cancellation;
}

interface RestProps {
  onSettled?: () => void;
  onSession?: (id: number) => void;
}

export default function RestMode(props: RestProps = {}) {
  return <MotionConfig reducedMotion="user"><RestSession {...props} /></MotionConfig>;
}

function RestSession({ onSettled, onSession }: RestProps) {
  const navigate = useNavigate();
  const location = useLocation();
  const profile = useStore(s => s.profile);
  const isMonitoring = useStore(s => s.isMonitoring);
  const completeRest = useStore(s => s.completeRestActivity);
  const setBlockState = useStore(s => s.setBlockState);

  const initialActivityIdx = (location.state as { activityIdx?: number })?.activityIdx ?? 0;
  const isNative = Capacitor.isNativePlatform();
  const [nativeDuration, setNativeDuration] = useState<number>();
  const [configuredDuration] = useState(profile.restDuration || 180);
  const totalDuration = nativeDuration ?? configuredDuration;

  // ===== Page state =====
  const [activityIdx, setActivityIdx] = useState(initialActivityIdx);
  const [nativeRemainingMs, setNativeRemainingMs] = useState<number | null>(null);
  const [nativeSampleAt, setNativeSampleAt] = useState<number>();
  const [syncIssue, setSyncIssue] = useState('');
  const [restClockValid, setRestClockValid] = useState(!isNative);
  const [restReady, setRestReady] = useState(!isNative);
  const [nativeRestConfirmed, setNativeRestConfirmed] = useState(false);
  const [nativeRestObserved, setNativeRestObserved] = useState(false);
  const [nativeStartPending, setNativeStartPending] = useState(isNative);
  const [nativeBeginTokenAvailable, setNativeBeginTokenAvailable] = useState(false);
  const [isPaused, setIsPaused] = useState(false);
  const [isMuted, setIsMuted] = useState(false);
  const [activityStartSecond, setActivityStartSecond] = useState(0);
  const [rewardUntil, setRewardUntil] = useState<number | null>(null);
  const showReward = rewardUntil !== null;
  const [slideDirection, setSlideDirection] = useState<1 | -1>(1);
  const [rewardBadgeTitle, setRewardBadgeTitle] = useState<string | null>(null);
  const [rewardContentVisible, setRewardContentVisible] = useState(false);
  const [completing, setCompleting] = useState(false);
  const [operationError, setOperationError] = useState('');
  const [closing, setClosing] = useState(false);
  const [confirmingEarlyExit, setConfirmingEarlyExit] = useState(false);

  // ===== Refs =====
  const completedRestRef = useRef(false);
  // Synchronous re-entrancy guard for the async completion flow. `completing`
  // state is rendered asynchronously and cannot reliably prevent two rapid
  // clicks from both entering `handleComplete` before the state commits.
  // This ref is set synchronously at the entry of `handleComplete` and is
  // only released on the failure path (so the user can retry). On success it
  // stays true for the lifetime of this page instance, paired with
  // `completedRestRef`, to guarantee settlement happens exactly once.
  const completionInFlightRef = useRef(false);
  const closingRef = useRef(false);
  const mounted = useRef(true);
  const readVersion = useRef(0);
  const latestZero = useRef(false);
  // Fanfare timeouts created in handleComplete. Tracked so that unmount
  // during the 300ms chime sequence cannot fire setState on an unmounted
  // component or leak pending callbacks.
  const fanfareTimeoutsRef = useRef<ReturnType<typeof setTimeout>[]>([]);
  const cancelledRestRef = useRef(false);
  const restCancellationPromiseRef = useRef<Promise<void> | null>(null);
  const beginRequestRejectedRef = useRef(false);
  const beginRequestTokenRef = useRef<string | null>(null);
  const restSessionIdRef = useRef<number | null>(null);

  function leaveEndedRest(state: NativeRestState) {
    const session = restSessionIdRef.current;
    cancelledRestRef.current = true;
    setBlockState(state.state, state.graceUntil, state.blockedPackage);
    useStore.setState({ restNotice: restEndNotice(state, session) });
    // The blocker's retry can arrive during this redirect. Only mark a
    // confirmed interruption of this visit, never a completion or a stale ID.
    navigate('/dashboard', session && state.interruptedRestSessionId === session
      ? { replace: true, state: { interruptedFrom: location.key } }
      : { replace: true });
  }

  // ===== Timer hook =====
  const { timeLeft, setTimeLeft, progress } = useRestTimer({
    totalDuration,
    initialSeconds: totalDuration,
    nativeRemainingMs,
    nativeSampleAt,
    isNative,
    active: !showReward && restReady,
    isPaused,
  });

  const guidancePaused = isPaused || !restReady || timeLeft <= 0 || closing || completing || confirmingEarlyExit;
  const { stopAmbient } = useRestAudio({
    isMuted,
    isPaused: guidancePaused,
    stopOnReward: showReward,
  });

  const acceptSample = (state: NativeRestState & { restRemainingMs: number }) => {
    latestZero.current = state.restRemainingMs === 0;
    setNativeDuration(state.restRequiredSeconds);
    setNativeSampleAt(performance.now());
    setNativeRemainingMs(state.restRemainingMs);
    setTimeLeft(Math.ceil(state.restRemainingMs / 1000));
    setRestClockValid(true);
    setRestReady(true);
    setSyncIssue('');
  };

  // ===== Native rest bootstrap =====
  useEffect(() => {
    if (!isNative) return;
    mounted.current = true;
    useStore.setState({ restNotice: '' });
    let active = true;
    let startupFinished = false;
    let observedResting = false;
    let beginRequestToken: string | null = null;
    let cancelWhenBeginResolves = false;
    let startupTimeout: number;
    const finishStartup = () => {
      startupFinished = true;
      window.clearTimeout(startupTimeout);
    };
    const cancelBoundRequest = (token: string) => {
      void cancelNativeRestOnce(
        token,
        cancelledRestRef,
        restCancellationPromiseRef,
      ).catch(() => {});
    };
    startupTimeout = window.setTimeout(() => {
      if (!active || startupFinished) return;
      finishStartup();
      setNativeStartPending(false);
      if (observedResting) {
        // A confirmed RESTING session with an invalid clock is not a failed
        // start. Keep reconciling it and never cancel it just because clock
        // recovery exceeded the startup timeout.
        setOperationError(
          '设备已报告休息进行中，但计时持续无法确认；完成入口仍保持关闭。请等待计时恢复，或确认退出休息。',
        );
        return;
      }
      active = false;
      setOperationError('设备尚未确认休息是否启动，计时没有开始。请返回面板核对保护状态后再试。');
      if (beginRequestToken) cancelBoundRequest(beginRequestToken);
      else cancelWhenBeginResolves = true;
    }, NATIVE_BEGIN_CONFIRMATION_TIMEOUT_MS);
    const restoreOrStartRest = async () => {
      try {
        // beginRest() only enqueues a service command. Its promise resolution
        // (or a stale BLOCKED snapshot) is not evidence that REST has started.
        const begin = await NativeFlow.beginRest();
        beginRequestToken = begin.beginRequestToken;
        if (active) beginRequestTokenRef.current = beginRequestToken;
        if (!active) {
          if (cancelWhenBeginResolves) cancelBoundRequest(beginRequestToken);
          return;
        }
        setNativeBeginTokenAvailable(true);
        let attempt = 0;
        let graceObservedAt: number | null = null;
        let observedInvalidRestClock = false;
        // Monitor work can exceed six seconds while reconciling an Android
        // execution gap. Keep waiting for authoritative RESTING while this
        // page is open, backing off to avoid tight polling.
        while (active) {
          let state = await NativeFlow.getBlockState();
          if (!active) return;
          if (state.restBeginRequestToken
              && state.restBeginRequestToken !== beginRequestToken) {
            finishStartup();
            beginRequestRejectedRef.current = true;
            cancelledRestRef.current = true;
            setNativeStartPending(false);
            setBlockState(state.state, state.graceUntil, state.blockedPackage);
            setRestReady(false);
            setOperationError('当前休息请求已被新的页面请求接管，请返回面板确认最新状态。');
            return;
          }
          if (state.restBeginRequestStatusToken === beginRequestToken
              && state.restBeginRequestStatus === 'REJECTED') {
            finishStartup();
            beginRequestRejectedRef.current = true;
            cancelledRestRef.current = true;
            setNativeStartPending(false);
            setBlockState(state.state, state.graceUntil, state.blockedPackage);
            setRestReady(false);
            const rejectionMessage = state.restBeginRequestErrorCode === 'UNSUPPORTED_DEVICE'
              ? '当前设备不在保护支持范围内，休息模式没有启动。'
              : state.restBeginRequestErrorCode === 'PROTECTION_RUNTIME_UNHEALTHY'
                ? '保护服务状态已变化，休息没有启动。请返回面板检查后重试。'
                : '原生服务未能开始休息，本次状态未改变。请返回面板重试。';
            setOperationError(rejectionMessage);
            return;
          }
          if (state.restBeginRequestStatusToken === beginRequestToken
              && state.restBeginRequestStatus === 'ACCEPTED'
              && state.state !== 'RESTING') {
            // The status receipt and block state are read from separate
            // SharedPreferences keys, so a single snapshot may straddle the
            // session commit. Confirm a second complete snapshot before
            // treating ACCEPTED + non-RESTING as a terminal transition.
            const confirmedState = await NativeFlow.getBlockState();
            if (!active) return;
            if (confirmedState.restBeginRequestToken
                && confirmedState.restBeginRequestToken !== beginRequestToken) {
              finishStartup();
              beginRequestRejectedRef.current = true;
              cancelledRestRef.current = true;
              setNativeStartPending(false);
              setBlockState(
                confirmedState.state,
                confirmedState.graceUntil,
                confirmedState.blockedPackage,
              );
              setRestReady(false);
              setOperationError('当前休息请求已被新的页面请求接管，请返回面板确认最新状态。');
              return;
            }
            if (confirmedState.restBeginRequestStatusToken === beginRequestToken
                && confirmedState.restBeginRequestStatus === 'REJECTED') {
              finishStartup();
              beginRequestRejectedRef.current = true;
              cancelledRestRef.current = true;
              setNativeStartPending(false);
              setBlockState(
                confirmedState.state,
                confirmedState.graceUntil,
                confirmedState.blockedPackage,
              );
              setRestReady(false);
              setOperationError('原生服务未能开始休息，本次状态未改变。请返回面板重试。');
              return;
            }
            state = confirmedState;
            if (state.state !== 'RESTING'
                && state.restBeginRequestStatusToken === beginRequestToken
                && state.restBeginRequestStatus === 'ACCEPTED') {
              finishStartup();
              beginRequestRejectedRef.current = true;
              cancelledRestRef.current = true;
              setNativeStartPending(false);
              setBlockState(state.state, state.graceUntil, state.blockedPackage);
              setRestReady(false);
              setOperationError(
                '原生服务已接受休息请求，但当前休息状态随后结束或发生变化。请返回面板确认保护状态。',
              );
              return;
            }
          }
          if (state.state === 'RESTING') {
            observedResting = true;
            setNativeRestObserved(true);
          }
          if (state.state === 'RESTING' && !hasRestClock(state)) {
            observedInvalidRestClock = true;
            if (state.restSessionId) {
              restSessionIdRef.current = state.restSessionId;
              onSession?.(state.restSessionId);
            }
            setNativeStartPending(false);
            setRestClockValid(false);
            setNativeRemainingMs(null);
            setTimeLeft(0);
            setRestReady(false);
            setOperationError(clockIssue(state));
            await new Promise<void>(resolve => window.setTimeout(resolve, 500));
            continue;
          }
          if (observedInvalidRestClock && state.state !== 'RESTING') {
            finishStartup();
            leaveEndedRest(state);
            return;
          }
          if (state.state === 'RESTING'
              && hasRestClock(state)
              && state.restStartedAt > 0
              && typeof state.restSessionId === 'number'
              && state.restSessionId > 0) {
            finishStartup();
            restSessionIdRef.current = state.restSessionId;
            onSession?.(state.restSessionId);
            setNativeStartPending(false);
            acceptSample(state);
            setOperationError('');
            setNativeRestConfirmed(true);
            return;
          }
          if (state.state === 'GRACE') {
            // BEGIN_REST is asynchronous, so tolerate a short-lived snapshot
            // of the prior GRACE state. If it remains authoritative, leave
            // the rest screen and let the dashboard render the grace window.
            graceObservedAt ??= performance.now();
            if (performance.now() - graceObservedAt >= 6_000) {
              finishStartup();
              setBlockState(state.state, state.graceUntil, state.blockedPackage);
              navigate('/dashboard', { replace: true });
              return;
            }
          } else {
            graceObservedAt = null;
          }
          if (attempt === 24) {
            setOperationError('原生休息仍在启动，正在等待确认。');
          }
          const intervalMs = attempt < 24 ? 250 : 2_000;
          attempt++;
          await new Promise<void>(resolve => window.setTimeout(resolve, intervalMs));
        }
      } catch (error) {
        if (!active) return;
        finishStartup();
        setNativeStartPending(false);
        const requestRejectedBeforeToken = beginRequestToken === null;
        if (requestRejectedBeforeToken) {
          beginRequestRejectedRef.current = true;
          cancelledRestRef.current = true;
          setNativeStartPending(false);
        }
        if (error instanceof Error && error.message.includes('PROTECTION_RUNTIME_UNHEALTHY')) {
          setOperationError('保护服务状态已变化，休息没有启动。请返回面板检查后重试。');
        } else if (requestRejectedBeforeToken) {
          setOperationError('原生服务未接受休息请求，本次休息没有启动。请返回面板检查或重试。');
        } else {
          setOperationError('休息请求已发送，但暂时无法读取原生状态。请返回面板确认；退出时会尝试安全取消。');
        }
      }
    };
    void restoreOrStartRest();
    return () => {
      active = false;
      mounted.current = false;
      window.clearTimeout(startupTimeout);
      if (!completedRestRef.current && !cancelledRestRef.current && !completionInFlightRef.current) {
        if (beginRequestToken) cancelBoundRequest(beginRequestToken);
        else cancelWhenBeginResolves = true;
      }
    };
  }, []);

  // One active read at a time. Expired calls cannot publish a late result.
  // Resume invalidates the previous snapshot and requests one fresh sample.
  useEffect(() => {
    if (!isNative || !nativeRestConfirmed || showReward) return;
    let active = true;
    let checking = false;
    let refreshQueued = false;
    const canRead = () => active && !completedRestRef.current && !completionInFlightRef.current
      && !closingRef.current && !cancelledRestRef.current && document.visibilityState !== 'hidden';
    const suspend = (message: string) => {
      latestZero.current = false;
      setRestClockValid(false);
      setNativeRemainingMs(null);
      setTimeLeft(0);
      setRestReady(false);
      setSyncIssue(message);
    };
    const reconcile = async () => {
      if (!canRead() || checking) return;
      const request = readVersion.current;
      checking = true;
      try {
        const state = await nativeRead(NativeFlow.getBlockState(), 6_000);
        if (!canRead() || request !== readVersion.current) return;
        if (state.state !== 'RESTING') {
          latestZero.current = false;
          leaveEndedRest(state);
        } else if (state.restSessionId !== restSessionIdRef.current
            || (state.restBeginRequestToken && state.restBeginRequestToken !== beginRequestTokenRef.current)) {
          // This page no longer owns the session. In particular its unmount
          // cleanup must not issue CANCEL_REST against the replacement.
          cancelledRestRef.current = true;
          beginRequestRejectedRef.current = true;
          suspend('休息已由其他页面接管，请返回面板查看。');
        } else if (!hasRestClock(state)) {
          suspend(clockIssue(state));
        } else {
          acceptSample(state);
        }
      } catch {
        if (canRead() && request === readVersion.current) {
          suspend('暂时无法确认休息状态，正在重试。');
        }
      } finally {
        checking = false;
        if (refreshQueued) {
          refreshQueued = false;
          void reconcile();
        }
      }
    };
    const refresh = () => {
      readVersion.current++;
      // A previously confirmed zero is stale as soon as we resume. Withdraw
      // the button in the same update so the UI agrees with the submit guard.
      if (latestZero.current && canRead()) setNativeRemainingMs(null);
      latestZero.current = false;
      if (!canRead()) {
        if (document.visibilityState === 'hidden') suspend('');
        return;
      }
      if (checking) refreshQueued = true;
      else void reconcile();
    };
    document.addEventListener('visibilitychange', refresh);
    window.addEventListener('focus', refresh);
    window.addEventListener('pageshow', refresh);
    const timer = window.setInterval(() => { void reconcile(); }, 2_000);
    return () => {
      active = false;
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', refresh);
      window.removeEventListener('focus', refresh);
      window.removeEventListener('pageshow', refresh);
    };
  }, [isNative, nativeRestConfirmed, showReward, navigate, setBlockState]);

  // ===== Static activity & derived visuals =====
  const activity = getActivityByIndex(activityIdx);
  const ambientParticles = useMemo(
    () => (themedParticles[profile.selectedBackground] || themedParticles[0]).map((emoji) => ({
      emoji,
      x: (Math.random() - 0.5) * 60,
      rotate: Math.random() * 360,
      duration: 8 + Math.random() * 7,
      delay: Math.random() * 5,
      left: 8 + Math.random() * 84,
    })),
    [profile.selectedBackground],
  );
  const confetti = useMemo(
    () => Array.from({ length: 25 }, (_, i) => ({
      rotate: 720 + Math.random() * 360,
      duration: 2.5 + Math.random() * 2,
      delay: Math.random() * 0.6,
      left: 8 + Math.random() * 84,
      color: [
        '#247353', '#367C98', '#B7CDBB', '#C9B48D', '#80A69A', '#A4BECB',
      ][i % 6],
    })),
    [],
  );
  const breathColor = useMemo(
    () => lerpColor(activity.color, calmColor, progress),
    [activity.color, progress],
  );

  // Reuse the displayed clock. A late render, pause or return from another app
  // must not start a second, independent timeline for the exercise.
  const elapsedSeconds = Math.max(0, totalDuration - timeLeft);
  const activitySeconds = Math.max(0, elapsedSeconds - activityStartSecond);
  const stepNumber = Math.floor(activitySeconds / 6);
  const stepIdx = stepNumber % activity.steps.length;
  const stepProgress = (activitySeconds % 6) * 100 / 6;

  const lastCue = useRef('');
  useEffect(() => {
    if (showReward || guidancePaused || document.visibilityState === 'hidden') return;
    const cue = `${activity.id}:${stepNumber}`;
    if (cue === lastCue.current) return;
    lastCue.current = cue;
    if (isMuted) return;
    playChime(500 + stepIdx * 40, 0.25);
    vibrateIfActivated(30, isNative);
  }, [activity.id, stepNumber, stepIdx, showReward, isMuted, guidancePaused, isNative]);

  // ===== Reward delay + counting animation =====
  useEffect(() => {
    if (!showReward) return;
    const delay = setTimeout(() => setRewardContentVisible(true), 500);
    return () => clearTimeout(delay);
  }, [showReward]);

  // ===== Fanfare timeout cleanup on unmount =====
  // The chime sequence in handleComplete schedules up to two follow-up
  // timeouts. If the component unmounts mid-sequence (e.g. user navigates
  // away), clear them to avoid leaking pending callbacks.
  useEffect(() => {
    return () => {
      fanfareTimeoutsRef.current.forEach(t => clearTimeout(t));
      fanfareTimeoutsRef.current = [];
    };
  }, []);

  // ===== Completion flow =====
  // Re-entry guard: `completionInFlightRef` is a synchronous ref-based lock
  // that prevents two rapid clicks from both entering the async completion
  // path before the `completing` state has a chance to commit in the UI.
  // `completedRestRef` is the permanent settlement marker — once true, the
  // reward has been credited and no further completion is allowed.
  const handleComplete = async () => {
    if (closingRef.current || confirmingEarlyExit || timeLeft > 0) return;
    if (isNative && (!restClockValid || !restReady || !latestZero.current
        || cancelledRestRef.current || document.visibilityState === 'hidden')) {
      setSyncIssue('休息计时暂时无法确认，保护状态正在恢复。');
      return;
    }
    if (completionInFlightRef.current || completedRestRef.current) {
      return;
    }
    completionInFlightRef.current = true;
    readVersion.current++;
    setCompleting(true);
    setOperationError('');
    let deadline: number;
    if (isNative) {
      try {
        const result = await NativeFlow.completeRestAndUnlock({
          activity: activity.id,
          duration: totalDuration,
          restSessionId: restSessionIdRef.current ?? 0,
        });
        deadline = result.graceUntil;
        setBlockState('GRACE', deadline, '');
        useStore.setState({ points: result.points, streak: result.streak });
        setRewardBadgeTitle(result.achievement === 'health_guardian' ? '健康守护者' : null);
        completedRestRef.current = true;
      } catch (error) {
        // An acknowledgement can be lost after the native commit. The next
        // authoritative read reconciles its receipt without a second award.
        completionInFlightRef.current = false;
        if (!mounted.current) return;
        setOperationError(error instanceof Error && /休息|解锁|使用情况/.test(error.message)
          ? error.message : '未能确认解锁结果，请点击重试。');
        setCompleting(false);
        return;
      }
    } else {
      deadline = Date.now() + 10 * 60 * 1000;
      setBlockState('GRACE', deadline, '');
      const beforeAchievements = useStore.getState().achievements;
      completeRest(activity.id, totalDuration);
      const afterState = useStore.getState();
      const newlyUnlocked = afterState.achievements.find(
        achievement => achievement.unlocked &&
          !beforeAchievements.find(before => before.id === achievement.id)?.unlocked,
      );
      setRewardBadgeTitle(newlyUnlocked?.title ?? null);
      // Web path also marks settlement so re-entry is blocked identically
      // to the native path.
      completedRestRef.current = true;
    }
    if (!mounted.current) return;
    stopAmbient();
    // Play completion fanfare. Track the timeouts so unmount during the
    // 300ms sequence cannot leak pending callbacks.
    if (!isMuted) {
      playChime(523, 0.2);
      fanfareTimeoutsRef.current.push(
        setTimeout(() => playChime(659, 0.2), 150),
      );
      fanfareTimeoutsRef.current.push(
        setTimeout(() => playChime(784, 0.3), 300),
      );
    }
    setRewardUntil(deadline);
    onSettled?.();
    setCompleting(false);
  };

  const handleFinish = () => {
    navigate('/dashboard', { replace: true });
  };

  // ===== Early-exit flow =====
  const handleClose = async () => {
    if (closingRef.current || completionInFlightRef.current || completedRestRef.current) return;
    // 第一次点击：弹出二次确认
    if (!confirmingEarlyExit) {
      setConfirmingEarlyExit(true);
      return;
    }
    closingRef.current = true;
    readVersion.current++;
    setConfirmingEarlyExit(false);
    setClosing(true);
    try {
      if (isNative) {
        if (!beginRequestRejectedRef.current) {
          const beginRequestToken = beginRequestTokenRef.current;
          if (beginRequestToken) {
            await cancelNativeRestOnce(
              beginRequestToken,
              cancelledRestRef,
              restCancellationPromiseRef,
            );
          }
          // If BEGIN_REST has not returned a token yet, navigating away lets
          // the effect cleanup cancel the request as soon as the token arrives.
        }
      }
      navigate('/dashboard', { replace: true });
    } catch (error) {
      if (isNative) {
        const beginRequestToken = beginRequestTokenRef.current;
        if (beginRequestToken) {
          try {
            const nativeState = await nativeRead(NativeFlow.getBlockState(), 6_000);
            if (nativeState.state !== 'RESTING'
                && (!nativeState.restBeginRequestToken
                    || nativeState.restBeginRequestToken === beginRequestToken)
                && nativeState.restBeginRequestStatusToken === beginRequestToken
                && nativeState.restBeginRequestStatus === 'REJECTED') {
              // The service authoritatively rejected this start and confirms
              // there is no REST session to cancel; a stale cancel receipt
              // must not trap the user on the page.
              beginRequestRejectedRef.current = true;
              cancelledRestRef.current = true;
              setBlockState(
                nativeState.state,
                nativeState.graceUntil,
                nativeState.blockedPackage,
              );
              navigate('/dashboard', { replace: true });
              return;
            }
          } catch {
            // Keep the original cancellation error unless native state can
            // positively prove that this request was rejected without REST.
          }
        }
      }
      setOperationError(error instanceof Error ? error.message : '退出休息模式失败，请重试。');
    } finally {
      closingRef.current = false;
      setClosing(false);
    }
  };

  const handleCancelEarlyExit = () => {
    if (closing) return;
    setConfirmingEarlyExit(false);
  };

  const switchActivity = (dir: 1 | -1) => {
    setSlideDirection(dir);
    setActivityIdx(i => (i + dir + activities.length) % activities.length);
    setActivityStartSecond(elapsedSeconds);
  };

  // ===== Render =====
  // The Activity asks the current screen before falling back to system Back.
  // Never leave a stale /rest in history: visiting it would start a new session.
  useEffect(() => {
    const host = window as Window & { __flowbreakHandleBack?: () => boolean };
    const previous = host.__flowbreakHandleBack;
    const handleBack = () => {
      if (showReward) navigate('/dashboard', { replace: true });
      else if (!closingRef.current && !completionInFlightRef.current) {
        setConfirmingEarlyExit(open => !open);
      }
      return true;
    };
    host.__flowbreakHandleBack = handleBack;
    return () => {
      if (host.__flowbreakHandleBack !== handleBack) return;
      if (previous) host.__flowbreakHandleBack = previous;
      else delete host.__flowbreakHandleBack;
    };
  }, [showReward, navigate]);

  if (showReward) {
    return (
      <RestCompleteView
        confetti={confetti}
        selectedBackground={profile.selectedBackground}
        isMonitoring={isMonitoring}
        deadline={rewardUntil}
        sessionId={restSessionIdRef.current}
        rewardContentVisible={rewardContentVisible}
        rewardBadgeTitle={rewardBadgeTitle}
        onFinish={handleFinish}
      />
    );
  }

  return (
    <RestActivityView
      selectedBackground={profile.selectedBackground}
      ambientParticles={ambientParticles}
      activity={activity}
      activityIdx={activityIdx}
      slideDirection={slideDirection}
      timeLeft={timeLeft}
      progress={progress}
      breathColor={breathColor}
      stepIdx={stepIdx}
      stepProgress={stepProgress}
      isMuted={isMuted}
      isPaused={isPaused}
      isNative={isNative}
      restClockValid={restClockValid}
      restTimerReady={restReady}
      nativeReadyToFinish={nativeRemainingMs === 0}
      nativeRestObserved={nativeRestObserved}
      nativeStartPending={nativeStartPending}
      nativeBeginTokenAvailable={nativeBeginTokenAvailable}
      operationError={syncIssue || operationError}
      completing={completing}
      confirmingEarlyExit={confirmingEarlyExit}
      closing={closing}
      onClose={handleClose}
      onToggleMute={() => setIsMuted(!isMuted)}
      onTogglePause={() => setIsPaused(!isPaused)}
      onSwitchActivity={switchActivity}
      onComplete={handleComplete}
      onCancelEarlyExit={handleCancelEarlyExit}
      onConfirmEarlyExit={handleClose}
    />
  );
}
