import { useCallback, useEffect, useRef, useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { NativeFlow, PermissionState } from '../backend/nativeFlow';
import { nativeRead } from '../backend/nativeRead';

const EMPTY_PERMISSIONS: PermissionState = {
  hasUsageStats: false,
  hasOverlay: false,
  isIgnoringBattery: false,
  hasNotification: false,
  hasAccessibility: false,
  isDomestic: false,
  channel: 'base',
  manufacturer: '',
  unsupportedDevice: false,
  protectionRuntimeAvailable: true,
};

export function useNativePermissions(poll = false) {
  const isNative = Capacitor.isNativePlatform();
  const [permissions, setPermissions] = useState<PermissionState>(EMPTY_PERMISSIONS);
  const [checking, setChecking] = useState(isNative);
  const [error, setError] = useState('');
  const pending = useRef<Promise<void> | null>(null);
  const revision = useRef(0);
  const hasCompletedInitialCheckRef = useRef(false);

  const refresh = useCallback((showLoading = true) => {
    if (!isNative) return Promise.resolve();
    if (pending.current) return pending.current;
    const request = ++revision.current;
    if (showLoading || !hasCompletedInitialCheckRef.current) setChecking(true);
    const read = nativeRead(NativeFlow.checkPermissions()).then(next => {
      if (request !== revision.current) return;
      setPermissions(next);
      setError('');
    }).catch(() => {
      if (request === revision.current) setError('无法读取系统权限状态，请重试。');
    }).finally(() => {
      if (request !== revision.current) return;
      pending.current = null;
      hasCompletedInitialCheckRef.current = true;
      setChecking(false);
    });
    pending.current = read;
    return read;
  }, [isNative]);

  useEffect(() => {
    if (!isNative) return;
    let active = true;
    void refresh(false);

    const onResume = () => {
      // Returning from system settings invalidates a read started before leaving.
      if (document.hidden) return;
      pending.current = null;
      void refresh(false);
    };
    const interval = poll ? window.setInterval(() => {
      if (!document.hidden) void refresh(false);
    }, 1000) : undefined;
    window.addEventListener('focus', onResume);
    window.addEventListener('pageshow', onResume);
    window.addEventListener('flow-permissions-changed', onResume);
    document.addEventListener('visibilitychange', onResume);

    let listener: { remove: () => Promise<void> } | undefined;
    NativeFlow.addListener('permissionsChanged', next => {
      if (!active) return;
      revision.current++;
      pending.current = null;
      hasCompletedInitialCheckRef.current = true;
      setPermissions(next);
      setError('');
      setChecking(false);
    }).then(handle => {
      if (!active) return handle.remove();
      listener = handle;
    }).catch(() => {});

    return () => {
      active = false;
      revision.current++;
      pending.current = null;
      if (interval !== undefined) window.clearInterval(interval);
      window.removeEventListener('focus', onResume);
      window.removeEventListener('pageshow', onResume);
      window.removeEventListener('flow-permissions-changed', onResume);
      document.removeEventListener('visibilitychange', onResume);
      listener?.remove().catch(() => {});
    };
  }, [isNative, poll, refresh]);

  return { isNative, permissions, checking, error, refresh };
}
