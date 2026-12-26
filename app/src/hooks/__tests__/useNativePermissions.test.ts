import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Capacitor } from '@capacitor/core';
import { NativeFlow, PermissionState } from '../../backend/nativeFlow';
import { useNativePermissions } from '../useNativePermissions';

vi.mock('@capacitor/core', () => ({
  Capacitor: { isNativePlatform: vi.fn() },
}));

vi.mock('../../backend/nativeFlow', () => ({
  NativeFlow: {
    checkPermissions: vi.fn(),
    addListener: vi.fn(),
  },
}));

const permissionState: PermissionState = {
  hasUsageStats: false,
  hasOverlay: false,
  isIgnoringBattery: false,
  hasNotification: false,
  hasAccessibility: false,
  isDomestic: true,
  channel: 'domestic',
  manufacturer: 'generic',
  unsupportedDevice: false,
  protectionRuntimeAvailable: true,
};

describe('useNativePermissions', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.mocked(Capacitor.isNativePlatform).mockReturnValue(true);
    vi.mocked(NativeFlow.checkPermissions).mockResolvedValue(permissionState);
    vi.mocked(NativeFlow.addListener).mockResolvedValue({
      remove: vi.fn().mockResolvedValue(undefined),
    } as never);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.clearAllMocks();
  });

  it('keeps the initial loading state but does not flash it for background polling', async () => {
    let resolvePoll: ((value: PermissionState) => void) | undefined;
    vi.mocked(NativeFlow.checkPermissions)
      .mockResolvedValueOnce(permissionState)
      .mockImplementationOnce(() => new Promise(resolve => { resolvePoll = resolve; }));

    const { result, unmount } = renderHook(() => useNativePermissions(true));
    expect(result.current.checking).toBe(true);

    await act(async () => {
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(result.current.checking).toBe(false);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(NativeFlow.checkPermissions).toHaveBeenCalledTimes(2);
    expect(result.current.checking).toBe(false);

    await act(async () => {
      resolvePoll?.(permissionState);
      await Promise.resolve();
    });
    expect(result.current.checking).toBe(false);
    unmount();
  });

  it('a late check cannot overwrite the newer permission event from Android', async () => {
    let answer!: (value: PermissionState) => void;
    vi.mocked(NativeFlow.checkPermissions).mockImplementationOnce(() =>
      new Promise(resolve => { answer = resolve; }));
    const { result, unmount } = renderHook(() => useNativePermissions());
    const receive = vi.mocked(NativeFlow.addListener).mock.calls[0][1];
    await act(async () => { receive({ ...permissionState, hasOverlay: true }); });
    await act(async () => { answer(permissionState); });
    expect(result.current.permissions.hasOverlay).toBe(true);
    expect(result.current.checking).toBe(false);
    unmount();
  });

  it('rechecks on resume even while the old call is still pending', async () => {
    let answer!: (value: PermissionState) => void;
    vi.mocked(NativeFlow.checkPermissions)
      .mockImplementationOnce(() => new Promise(resolve => { answer = resolve; }))
      .mockResolvedValueOnce({ ...permissionState, hasUsageStats: true });
    const { result, unmount } = renderHook(() => useNativePermissions());
    await act(async () => { window.dispatchEvent(new Event('flow-permissions-changed')); });
    await act(async () => { answer(permissionState); });
    expect(result.current.permissions.hasUsageStats).toBe(true);
    unmount();
  });

  it('offers retry after a timeout and removes a listener that arrives after unmount', async () => {
    const remove = vi.fn().mockResolvedValue(undefined);
    let attach!: (value: { remove: typeof remove }) => void;
    vi.mocked(NativeFlow.addListener).mockImplementationOnce(() =>
      new Promise(resolve => { attach = resolve; }));
    vi.mocked(NativeFlow.checkPermissions).mockImplementationOnce(() => new Promise(() => {}));
    const { result, unmount } = renderHook(() => useNativePermissions());
    await act(async () => { await vi.advanceTimersByTimeAsync(8_000); });
    expect(result.current.error).toContain('请重试');
    await act(async () => { await result.current.refresh(); });
    expect(result.current.error).toBe('');
    unmount();
    await act(async () => { attach({ remove }); });
    expect(remove).toHaveBeenCalledTimes(1);
  });
});
