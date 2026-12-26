// Display time follows elapsed time. Only a separate action settles a session.

import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { renderHook, act } from '@testing-library/react';
import { useRestTimer } from '../useRestTimer';

beforeEach(() => {
  vi.useFakeTimers();
});

afterEach(() => {
  vi.useRealTimers();
});

describe('useRestTimer — web mode', () => {
  it('catches up after long frame gaps and preserves a fraction across pause', () => {
    const { result, rerender } = renderHook(({ paused }) => useRestTimer({
      totalDuration: 60, initialSeconds: 60, isNative: false, nativeRemainingMs: null,
      active: true, isPaused: paused,
    }), { initialProps: { paused: false } });
    act(() => vi.advanceTimersByTime(12_750));
    expect(result.current.timeLeft).toBe(48);
    rerender({ paused: true });
    act(() => vi.advanceTimersByTime(20_000));
    rerender({ paused: false });
    act(() => vi.advanceTimersByTime(250));
    expect(result.current.timeLeft).toBe(47);
  });
  it('exposes the initial remaining seconds and a derived progress', () => {
    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 60,
        initialSeconds: 60,
        nativeRemainingMs: null,
        isNative: false,
        active: true,
        isPaused: false,
      }),
    );
    expect(result.current.timeLeft).toBe(60);
    // progress = 1 - timeLeft / totalDuration
    expect(result.current.progress).toBeCloseTo(0, 5);
  });

  it('decrements timeLeft by 1 each second when active and not paused', () => {
    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 60,
        initialSeconds: 60,
        nativeRemainingMs: null,
        isNative: false,
        active: true,
        isPaused: false,
      }),
    );
    act(() => {
      vi.advanceTimersByTime(1000);
    });
    expect(result.current.timeLeft).toBe(59);

    act(() => {
      vi.advanceTimersByTime(1000);
    });
    expect(result.current.timeLeft).toBe(58);
  });

  it('does not decrement while paused', () => {
    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 60,
        initialSeconds: 60,
        nativeRemainingMs: null,
        isNative: false,
        active: true,
        isPaused: true,
      }),
    );
    act(() => {
      vi.advanceTimersByTime(5000);
    });
    expect(result.current.timeLeft).toBe(60);
  });

  it('resumes decrementing when pause is cleared', () => {
    const { result, rerender } = renderHook(
      ({ isPaused }) =>
        useRestTimer({
          totalDuration: 60,
          initialSeconds: 60,
          nativeRemainingMs: null,
          isNative: false,
          active: true,
          isPaused,
        }),
      { initialProps: { isPaused: true } },
    );

    // Paused — no movement.
    act(() => vi.advanceTimersByTime(3000));
    expect(result.current.timeLeft).toBe(60);

    // Resume — timer should start ticking again.
    rerender({ isPaused: false });
    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(59);
  });

  it('stops decrementing when active becomes false (showReward)', () => {
    const { result, rerender } = renderHook(
      ({ active }) =>
        useRestTimer({
          totalDuration: 60,
          initialSeconds: 60,
          nativeRemainingMs: null,
          isNative: false,
          active,
          isPaused: false,
        }),
      { initialProps: { active: true } },
    );

    // Advance one tick at a time so the re-armed setTimeout is scheduled
    // within act()'s flush cycle.
    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(59);
    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(58);

    rerender({ active: false });
    act(() => vi.advanceTimersByTime(5000));
    expect(result.current.timeLeft).toBe(58);
  });

  it('does not fire any callback when the timer reaches zero', () => {
    // The original page surfaced a "完成休息" button at timeLeft<=0 and only
    // completed on user click. The hook preserves that contract: no
    // auto-completion side-effect at zero.
    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 2,
        initialSeconds: 2,
        nativeRemainingMs: null,
        isNative: false,
        active: true,
        isPaused: false,
      }),
    );

    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(1);

    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(0);

    // Wait another tick — nothing changes, no callback was registered.
    act(() => vi.advanceTimersByTime(3000));
    expect(result.current.timeLeft).toBe(0);
  });

  it('clamps progress to 1 once the timer reaches zero', () => {
    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 2,
        initialSeconds: 2,
        nativeRemainingMs: null,
        isNative: false,
        active: true,
        isPaused: false,
      }),
    );

    // Tick one second at a time so the re-armed setTimeout is scheduled
    // inside act()'s flush window.
    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(1);
    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(0);
    // progress = 1 - 0/2 = 1
    expect(result.current.progress).toBe(1);
  });

  it('stops ticking after unmount', () => {
    const { result, unmount } = renderHook(() =>
      useRestTimer({
        totalDuration: 60,
        initialSeconds: 60,
        nativeRemainingMs: null,
        isNative: false,
        active: true,
        isPaused: false,
      }),
    );

    unmount();
    // Advancing time after unmount must not throw (no setState on unmounted).
    act(() => vi.advanceTimersByTime(10000));
    // result.current is the last rendered snapshot; it stays at 60.
    expect(result.current.timeLeft).toBe(60);
  });
});

describe('useRestTimer — native mode', () => {
  it('accepts a fresh anchor for an identical sample without drifting', () => {
    const { result, rerender } = renderHook(({ at }) => useRestTimer({
      totalDuration: 60, initialSeconds: 60, isNative: true, nativeRemainingMs: 60_000,
      nativeSampleAt: at, active: true, isPaused: false,
    }), { initialProps: { at: performance.now() } });
    act(() => vi.advanceTimersByTime(2_000));
    expect(result.current.timeLeft).toBe(58);
    rerender({ at: performance.now() });
    expect(result.current.timeLeft).toBe(60);
    act(() => vi.advanceTimersByTime(1_000));
    expect(result.current.timeLeft).toBe(59);
  });
  it('derives remaining seconds from the monotonic native sample', () => {
    const now = Date.now();
    vi.setSystemTime(now);

    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 60,
        initialSeconds: 60,
        nativeRemainingMs: 60_000,
        isNative: true,
        active: true,
        isPaused: false,
      }),
    );

    // On mount the hook anchors the native remaining time to performance.now().
    expect(result.current.timeLeft).toBe(60);

    // Advance both the monotonic timer and the fake clock by 5 seconds.
    act(() => {
      vi.advanceTimersByTime(5000);
    });
    expect(result.current.timeLeft).toBe(55);
  });

  it('ignores a wall-clock jump while the monotonic countdown keeps running', () => {
    const now = Date.now();
    vi.setSystemTime(now);

    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 60,
        initialSeconds: 60,
        nativeRemainingMs: 60_000,
        isNative: true,
        active: true,
        isPaused: false,
      }),
    );

    act(() => vi.advanceTimersByTime(5000));
    expect(result.current.timeLeft).toBe(55);
    vi.setSystemTime(now + 60 * 60_000);
    act(() => vi.advanceTimersByTime(1000));
    expect(result.current.timeLeft).toBe(54);
  });

  it('does not pause on native even if isPaused is true (native has no pause button)', () => {
    const now = Date.now();
    vi.setSystemTime(now);

    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 60,
        initialSeconds: 60,
        nativeRemainingMs: 60_000,
        isNative: true,
        active: true,
        isPaused: true, // ignored on native
      }),
    );

    act(() => {
      vi.advanceTimersByTime(3000);
    });
    expect(result.current.timeLeft).toBe(57);
  });

  it('clamps to zero once the native monotonic duration has passed', () => {
    const now = Date.now();
    vi.setSystemTime(now);

    const { result } = renderHook(() =>
      useRestTimer({
        totalDuration: 10,
        initialSeconds: 10,
        nativeRemainingMs: 10_000,
        isNative: true,
        active: true,
        isPaused: false,
      }),
    );

    act(() => {
      vi.advanceTimersByTime(15_000);
    });
    expect(result.current.timeLeft).toBe(0);
  });
});
