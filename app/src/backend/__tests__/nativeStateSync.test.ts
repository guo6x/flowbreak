import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { NativeFlow } from '../nativeFlow';
import { startNativeStatePolling } from '../nativeStateSync';
import { useStore } from '../../hooks/useStore';
import { clearAllLocalData, exportLegacyPayload } from '../storage';

vi.mock('../nativeFlow', () => ({
  NativeFlow: {
    getCurrentApp: vi.fn(),
    getUsageStats: vi.fn(),
    getBlockState: vi.fn(),
    acknowledgeRestInterruption: vi.fn().mockResolvedValue(undefined),
  },
}));

function resetStore() {
  const current = useStore.getState();
  useStore.setState({
    profile: {
      ...current.profile,
      onboardingDone: false,
      sessionLimit: 15,
      targetApps: ['tv.danmaku.bili'],
    },
    isMonitoring: false,
    todayStats: { ...current.todayStats, totalScreenTime: 0 },
    currentAppName: '',
    continuousSessionSeconds: 0,
    fatigueScore: 0,
    fatigueLevel: 'NONE',
    blockState: 'IDLE',
    graceUntil: 0,
    blockedPackage: '',
    serviceError: '',
    restNotice: '',
  });
}

describe('native state polling', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.clearAllMocks();
    localStorage.clear();
    resetStore();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  const interrupted = {
    state: 'IDLE' as const, sessionSeconds: 0, graceUntil: 0, blockedPackage: '',
    restStartedAt: 0, restRequiredSeconds: 0, interruptedRestSessionId: 77,
  };

  it('lets the mounted dashboard own usage reads without losing block or foreground updates', async () => {
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({ ...interrupted, sessionSeconds: 18 });
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({ packageName: 'tv.danmaku.bili', label: '示例' });
    const stop = startNativeStatePolling(15, 1000, true);
    try {
      await vi.advanceTimersByTimeAsync(1000);
      expect(useStore.getState().continuousSessionSeconds).toBe(18);
      expect(useStore.getState().currentAppName).toBe('示例');
      expect(NativeFlow.getUsageStats).not.toHaveBeenCalled();
    } finally {
      stop();
    }
  });

  it('recovers a recent interruption once on Home, including after a restart', async () => {
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({ packageName: '' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 7 });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({ ...interrupted, interruptedRestAt: Date.now() - 30_000 });
    const away = startNativeStatePolling(15, 1000, false);
    try {
      await vi.advanceTimersByTimeAsync(0);
      expect(useStore.getState().restNotice).toBe('');
    } finally {
      away();
    }
    const home = startNativeStatePolling(15, 1000, true);
    try {
      await vi.advanceTimersByTimeAsync(0);
      expect(useStore.getState().restNotice).toMatch(/累计使用受限应用满 5 秒/);
      expect(useStore.getState().isMonitoring).toBe(false);
      expect(useStore.getState().graceUntil).toBe(0);
      resetStore();
      await vi.advanceTimersByTimeAsync(1000);
      expect(useStore.getState().restNotice).toBe('');
    } finally {
      home();
    }
    expect(JSON.stringify(exportLegacyPayload())).not.toContain('fb_last_rest_interruption');
    expect(localStorage.getItem('fb_last_rest_interruption')).toBe('77');
    const reopened = startNativeStatePolling(15, 1_000, true);
    await vi.advanceTimersByTimeAsync(0);
    reopened();
    expect(useStore.getState().restNotice).toBe('');
    clearAllLocalData();
    expect(localStorage.getItem('fb_last_rest_interruption')).toBeNull();
  });

  it('respects the native receipt after losing WebView storage and still announces the next interruption', async () => {
    const block = { ...interrupted, interruptedRestAt: Date.now(), interruptionNoticeSeen: true };
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue(block);
    const stop = startNativeStatePolling(15, 1000, true);
    try {
      await vi.advanceTimersByTimeAsync(0);
      expect(useStore.getState().restNotice).toBe('');
      expect(NativeFlow.acknowledgeRestInterruption).not.toHaveBeenCalled();
      vi.mocked(NativeFlow.acknowledgeRestInterruption).mockRejectedValueOnce(new Error('unavailable'));
      vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
        ...block, interruptedRestSessionId: 78, interruptionNoticeSeen: false, sessionSeconds: 24,
      });
      await vi.advanceTimersByTimeAsync(1000);
      expect(useStore.getState().restNotice).toMatch(/本次休息已中断/);
      expect(useStore.getState().continuousSessionSeconds).toBe(24);
      expect(NativeFlow.acknowledgeRestInterruption).toHaveBeenCalledWith({ sessionId: 78 });
      resetStore();
      await vi.advanceTimersByTimeAsync(1000);
      expect(useStore.getState().restNotice).toBe('');
      expect(NativeFlow.acknowledgeRestInterruption).toHaveBeenCalledTimes(1);
    } finally {
      stop();
    }
  });

  it('ignores stale, future, unbound, active and superseded interruption receipts', async () => {
    const now = Date.now();
    const recent = { ...interrupted, interruptedRestAt: now };
    for (const block of [interrupted, { ...recent, interruptedRestAt: now - 11 * 60_000 },
      { ...recent, interruptedRestAt: now + 1 }, { ...recent, interruptedRestSessionId: 0 },
      { ...recent, state: 'RESTING' as const }, { ...recent, completedRestSessionId: 78 },
      { ...recent, state: 'GRACE' as const, graceUntil: now + 1_000 }]) {
      vi.mocked(NativeFlow.getBlockState).mockResolvedValue(block);
      const stop = startNativeStatePolling(15, 1000, true);
      await vi.advanceTimersByTimeAsync(0);
      stop();
      expect(useStore.getState().restNotice).toBe('');
    }
    expect(localStorage.getItem('fb_last_rest_interruption')).toBeNull();
  });

  it('keeps the native counter authoritative when the notice receipt cannot be stored', async () => {
    const write = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('full'); });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      ...interrupted, state: 'BLOCKED', sessionSeconds: 360, interruptedRestAt: Date.now(),
    });
    const stop = startNativeStatePolling(5, 1_000, true);
    try {
      await vi.advanceTimersByTimeAsync(0);
      expect(useStore.getState().blockState).toBe('BLOCKED');
      expect(useStore.getState().continuousSessionSeconds).toBe(360);
      expect(useStore.getState().restNotice).toBe('');
    } finally {
      stop();
      write.mockRestore();
    }
  });

  it('drops a pre-resume read and immediately reads the current state once', async () => {
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({ packageName: '' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 42 });
    const block = { state: 'IDLE' as const, sessionSeconds: 0, graceUntil: 0,
      blockedPackage: '', restStartedAt: 0, restRequiredSeconds: 0 };
    let finish!: (value: Awaited<ReturnType<typeof NativeFlow.getBlockState>>) => void;
    vi.mocked(NativeFlow.getBlockState).mockReturnValueOnce(new Promise(resolve => { finish = resolve; }))
      .mockResolvedValue({ ...block, state: 'GRACE', graceUntil: 100 });
    const seen: string[] = [];
    const unsubscribe = useStore.subscribe(s => { seen.push(s.blockState); });
    const stop = startNativeStatePolling(15);
    window.dispatchEvent(new Event('focus'));
    window.dispatchEvent(new Event('pageshow'));
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(1);
    finish({ ...block, state: 'BLOCKED' });
    await vi.advanceTimersByTimeAsync(0);
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(2);
    expect(useStore.getState().blockState).toBe('GRACE');
    expect(seen).not.toContain('BLOCKED');
    unsubscribe();
    stop();
    window.dispatchEvent(new Event('focus'));
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(2);
  });

  it('does not overlap slow bridge reads or apply their result after polling stops', async () => {
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({ packageName: 'tv.danmaku.bili' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 42 });
    const blocked = {
      state: 'BLOCKED' as const, sessionSeconds: 123, graceUntil: 0,
      blockedPackage: 'tv.danmaku.bili', restStartedAt: 0, restRequiredSeconds: 0,
    };
    let finishRead!: (value: typeof blocked) => void;
    vi.mocked(NativeFlow.getBlockState).mockReturnValueOnce(new Promise(resolve => { finishRead = resolve; }));

    const stopPolling = startNativeStatePolling(15, 1_000);
    await vi.advanceTimersByTimeAsync(5_000);
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(1);

    stopPolling();
    finishRead(blocked);
    await vi.advanceTimersByTimeAsync(2_000);
    expect(useStore.getState().blockState).toBe('IDLE');
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(1);
  });

  it('recovers from a lost bridge reply and ignores the expired counter', async () => {
    const snapshot = { state: 'IDLE' as const, sessionSeconds: 17, graceUntil: 0,
      blockedPackage: '', restStartedAt: 0, restRequiredSeconds: 0 };
    let finish!: (value: typeof snapshot) => void;
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({ packageName: '' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 0 });
    vi.mocked(NativeFlow.getBlockState).mockReturnValueOnce(new Promise(done => { finish = done; }))
      .mockResolvedValue(snapshot);
    const stop = startNativeStatePolling(15, 1000);
    try {
      await vi.advanceTimersByTimeAsync(9_000);
      expect(useStore.getState().continuousSessionSeconds).toBe(17);
      finish({ ...snapshot, sessionSeconds: 2 });
      await vi.advanceTimersByTimeAsync(0);
      expect(useStore.getState().continuousSessionSeconds).toBe(17);
    } finally {
      stop();
    }
  });

  it('releases a failed read so the next interval can recover', async () => {
    vi.mocked(NativeFlow.getCurrentApp).mockRejectedValueOnce(new Error('bridge unavailable'))
      .mockResolvedValue({ packageName: 'tv.danmaku.bili' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 42 });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      state: 'PERCEPTION', sessionSeconds: 123, graceUntil: 0,
      blockedPackage: '', restStartedAt: 0, restRequiredSeconds: 0,
    });

    const stopPolling = startNativeStatePolling(15, 1_000);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(NativeFlow.getCurrentApp).toHaveBeenCalledTimes(2);
    expect(useStore.getState().continuousSessionSeconds).toBe(123);
    expect(useStore.getState().todayStats.totalScreenTime).toBe(42);
    stopPolling();
  });

  it('keeps applying the device clock while a statistics read is delayed', async () => {
    let finishUsage!: (value: { screenTimeSeconds: number }) => void;
    vi.mocked(NativeFlow.getCurrentApp).mockRejectedValueOnce(new Error('bridge unavailable'))
      .mockResolvedValue({ packageName: 'tv.danmaku.bili' });
    vi.mocked(NativeFlow.getUsageStats).mockReturnValueOnce(new Promise(resolve => {
      finishUsage = resolve;
    })).mockResolvedValue({ screenTimeSeconds: 49 });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      state: 'PERCEPTION', sessionSeconds: 123, graceUntil: 0,
      blockedPackage: '', restStartedAt: 0, restRequiredSeconds: 0,
    });

    const stopPolling = startNativeStatePolling(15, 1_000);
    await vi.advanceTimersByTimeAsync(5_000);
    expect(NativeFlow.getCurrentApp).toHaveBeenCalledTimes(1);
    expect(NativeFlow.getUsageStats).toHaveBeenCalledTimes(1);
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(6);
    expect(useStore.getState().blockState).toBe('PERCEPTION');
    expect(useStore.getState().continuousSessionSeconds).toBe(123);
    expect(useStore.getState().todayStats.totalScreenTime).toBe(0);

    finishUsage({ screenTimeSeconds: 42 });
    await vi.advanceTimersByTimeAsync(0);
    expect(useStore.getState().todayStats.totalScreenTime).toBe(42);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(NativeFlow.getUsageStats).toHaveBeenCalledTimes(2);
    expect(useStore.getState().todayStats.totalScreenTime).toBe(49);
    stopPolling();
  });

  it('shows the Android label only while the reported package is a selected app', async () => {
    const packageName = 'com.google.android.deskclock';
    useStore.setState({ profile: { ...useStore.getState().profile, targetApps: [packageName] } });
    vi.mocked(NativeFlow.getCurrentApp)
      .mockResolvedValueOnce({ packageName, label: ' Clock ' })
      .mockResolvedValue({ packageName: 'com.android.settings', label: 'Settings' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 33 });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue(interrupted);
    const stop = startNativeStatePolling(15, 1_000);
    try {
      await vi.advanceTimersByTimeAsync(0);
      expect(useStore.getState().currentAppName).toBe('Clock');
      await vi.advanceTimersByTimeAsync(1_000);
      expect(useStore.getState().currentAppName).toBe('');
    } finally {
      stop();
    }
  });

  it('does not show the launcher or an unrelated app from the last foreground sample', async () => {
    useStore.setState({ currentAppName: 'B站' });
    vi.mocked(NativeFlow.getCurrentApp)
      .mockResolvedValueOnce({ packageName: 'com.google.android.apps.nexuslauncher' })
      .mockResolvedValue({ packageName: 'com.android.settings' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 15 });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      state: 'IDLE', sessionSeconds: 0, graceUntil: 0,
      blockedPackage: '', restStartedAt: 0, restRequiredSeconds: 0,
    });
    const stop = startNativeStatePolling(15, 1_000);
    try {
      await vi.advanceTimersByTimeAsync(0);
      expect(useStore.getState().currentAppName).toBe('');
      await vi.advanceTimersByTimeAsync(1_000);
      expect(useStore.getState().currentAppName).toBe('');
    } finally {
      stop();
    }
  });

  it('refreshes the clock without showing FlowBreak as the current target on a statistics failure', async () => {
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({ packageName: 'com.flowbreak.app.cn' });
    vi.mocked(NativeFlow.getUsageStats).mockRejectedValue(new Error('stats failed'));
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      state: 'RESTING', sessionSeconds: 37, graceUntil: 0,
      blockedPackage: '', restStartedAt: 25, restRequiredSeconds: 120,
    });
    const stop = startNativeStatePolling(15);
    await vi.advanceTimersByTimeAsync(2_100);
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(2);
    expect(NativeFlow.getUsageStats).toHaveBeenCalledTimes(1);
    expect(useStore.getState().blockState).toBe('RESTING');
    expect(useStore.getState().currentAppName).toBe('');
    stop();
  });

  it('continues polling and applies recovered native state when local monitoring is false', async () => {
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({
      packageName: 'tv.danmaku.bili',
    });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({
      screenTimeSeconds: 42,
    });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      state: 'BLOCKED',
      sessionSeconds: 123,
      graceUntil: 0,
      blockedPackage: 'tv.danmaku.bili',
      restStartedAt: 0,
      restRequiredSeconds: 0,
    });

    const stopPolling = startNativeStatePolling(15, 10_000);
    await vi.waitFor(() => {
      const state = useStore.getState();
      expect(state.isMonitoring).toBe(false);
      expect(state.currentAppName).toBe('B站');
      expect(state.todayStats.totalScreenTime).toBe(42);
      expect(state.continuousSessionSeconds).toBe(123);
      expect(state.blockState).toBe('BLOCKED');
      expect(state.blockedPackage).toBe('tv.danmaku.bili');
      expect(state.fatigueLevel).toBe('ACTION');
    });

    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 49 });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      state: 'IDLE',
      sessionSeconds: 0,
      graceUntil: 0,
      blockedPackage: '',
      restStartedAt: 0,
      restRequiredSeconds: 0,
    });
    await vi.advanceTimersByTimeAsync(10_000);
    await vi.waitFor(() => {
      expect(useStore.getState().todayStats.totalScreenTime).toBe(49);
      expect(useStore.getState().continuousSessionSeconds).toBe(0);
      expect(useStore.getState().blockState).toBe('IDLE');
      expect(useStore.getState().fatigueLevel).toBe('NONE');
    });

    expect(NativeFlow.getCurrentApp).toHaveBeenCalledTimes(2);
    expect(NativeFlow.getUsageStats).toHaveBeenCalledTimes(2);
    expect(NativeFlow.getBlockState).toHaveBeenCalledTimes(2);
    stopPolling();
  });

  it('keeps a paused native snapshot paused and does not start the service', async () => {
    vi.mocked(NativeFlow.getCurrentApp).mockResolvedValue({ packageName: '' });
    vi.mocked(NativeFlow.getUsageStats).mockResolvedValue({ screenTimeSeconds: 7 });
    vi.mocked(NativeFlow.getBlockState).mockResolvedValue({
      state: 'IDLE',
      sessionSeconds: 0,
      graceUntil: 0,
      blockedPackage: '',
      restStartedAt: 0,
      restRequiredSeconds: 0,
    });

    const stopPolling = startNativeStatePolling(15, 10_000);
    await vi.waitFor(() => {
      expect(useStore.getState().blockState).toBe('IDLE');
      expect(useStore.getState().isMonitoring).toBe(false);
      expect(useStore.getState().fatigueLevel).toBe('NONE');
    });
    stopPolling();
  });
});
