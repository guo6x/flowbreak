// src/App.tsx
import { lazy, Suspense, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { BrowserRouter, Routes, Route, Navigate, Outlet, useNavigate, useLocation } from 'react-router';
import { Capacitor } from '@capacitor/core';
import { useStore } from './hooks/useStore';
import { getLevelByPercent, InterventionLevel } from './backend/fatigueEngine';
import { NativeFlow } from './backend/nativeFlow';
import { nativeRead } from './backend/nativeRead';
import { startNativeStatePolling } from './backend/nativeStateSync';
import { exportLegacyPayload } from './backend/storage';
import { acceptRestore } from './backend/restoreProfile';
import BottomNav from './components/BottomNav';
import Brand from './components/Brand';
import Onboarding from './pages/Onboarding';
import Dashboard from './pages/Dashboard';
import './App.css';

// Web-only reminders must not load the animation runtime at Android startup.
const InterventionOverlay = lazy(() => import('./components/InterventionOverlay'));
const Backup = lazy(() => import('./pages/Backup'));
const Permissions = lazy(() => import('./pages/Permissions'));
const Personalize = lazy(() => import('./pages/Personalize'));
const ProfilePreferences = lazy(() => import('./pages/ProfilePreferences'));
const Statistics = lazy(() => import('./pages/Statistics'));
const Profile = lazy(() => import('./pages/Profile'));
const loadRestMode = () => import('./pages/RestMode');
const RestMode = lazy(loadRestMode);
const TargetApps = lazy(() => import('./pages/TargetApps'));
const BlockingSettings = lazy(() => import('./pages/BlockingSettings'));
const PrivacyAndData = lazy(() => import('./pages/PrivacyAndData'));
const ValidationAndDiagnostics = lazy(() => import('./pages/ValidationAndDiagnostics'));
const Help = lazy(() => import('./pages/Help'));

function LoadingPage() {
  return (
    <div role="status" className="min-h-dvh flex flex-col gap-6 items-center justify-center">
      <Brand />
      <p className="text-[14px] text-gray-500">正在打开…</p>
    </div>
  );
}

// 设置/引导页面路径——在这些页面上不累加连续使用时长
const SETTINGS_PATHS = ['/profile', '/target-apps', '/blocking-settings', '/privacy', '/backup', '/validation', '/help', '/permissions', '/personalize', '/login', '/onboarding', '/settings', '/profile-preferences'];

// ============================================================
// GlobalMonitor — runs screen time tracking, fatigue detection,
// and intervention overlay across ALL pages (not just Dashboard)
// ============================================================
function GlobalMonitor() {
  const location = useLocation();
  const isMonitoring = useStore(s => s.isMonitoring);
  const profile = useStore(s => s.profile);
  const snoozeUntil = useStore(s => s.snoozeUntil);
  const logIntervention = useStore(s => s.logIntervention);
  const setFatigue = useStore(s => s.setFatigue);
  const setSnoozeUntil = useStore(s => s.setSnoozeUntil);
  const continuousSeconds = useStore(s => s.continuousSessionSeconds);
  const incrementContinuousSession = useStore(s => s.incrementContinuousSession);
  const resetContinuousSession = useStore(s => s.resetContinuousSession);
  const snoozeContinuousSession = useStore(s => s.snoozeContinuousSession);
  const graceUntil = useStore(s => s.graceUntil);

  const lastActiveTimeRef = useRef(Date.now());
  const [isDocumentVisible, setIsDocumentVisible] = useState(true);
  const exitTimerRef = useRef<any>(null);

  // Web fallback: activity detection & page visibility
  useEffect(() => {
    if (Capacitor.isNativePlatform()) return;

    const handleVisibility = () => setIsDocumentVisible(!document.hidden);
    const updateActivity = () => {
      lastActiveTimeRef.current = Date.now();
    };

    document.addEventListener('visibilitychange', handleVisibility);
    window.addEventListener('mousemove', updateActivity);
    window.addEventListener('keydown', updateActivity);
    window.addEventListener('mousedown', updateActivity);
    window.addEventListener('touchstart', updateActivity);

    return () => {
      document.removeEventListener('visibilitychange', handleVisibility);
      window.removeEventListener('mousemove', updateActivity);
      window.removeEventListener('keydown', updateActivity);
      window.removeEventListener('mousedown', updateActivity);
      window.removeEventListener('touchstart', updateActivity);
    };
  }, []);

  // Web fallback: 30 seconds pause grace period for anti-cheat reset
  useEffect(() => {
    if (Capacitor.isNativePlatform()) return;

    const isOnSettingsPage = SETTINGS_PATHS.includes(location.pathname);
    const isInTargetScenario = isMonitoring && location.pathname !== '/rest' && !isOnSettingsPage;

    if (location.pathname === '/rest') {
      // Opening the rest page does not settle the current session.
      if (exitTimerRef.current) {
        clearTimeout(exitTimerRef.current);
        exitTimerRef.current = null;
      }
      return;
    }

    if (!isInTargetScenario) {
      if (!exitTimerRef.current) {
        exitTimerRef.current = setTimeout(() => {
          resetContinuousSession();
          exitTimerRef.current = null;
        }, 30000);
      }
    } else {
      if (exitTimerRef.current) {
        clearTimeout(exitTimerRef.current);
        exitTimerRef.current = null;
      }
    }
  }, [isMonitoring, location.pathname, resetContinuousSession]);

  useEffect(() => {
    return () => {
      if (exitTimerRef.current) {
        clearTimeout(exitTimerRef.current);
      }
    };
  }, []);

  const prevLevelRef = useRef<InterventionLevel>('NONE');
  const [now, setNow] = useState(Date.now());

  // Tick now every 10s to reactivate overlay after snooze
  useEffect(() => {
    if (Capacitor.isNativePlatform()) return;
    const timer = setInterval(() => setNow(Date.now()), 10000);
    return () => clearInterval(timer);
  }, []);

  // Only an explicit user action writes Android's monitoring intent. On
  // remount, a stale WebView preference must never stop an active manual REST.
  useEffect(() => {
    if (!Capacitor.isNativePlatform() && profile.onboardingDone && isMonitoring) {
      useStore.getState().startSession();
    }
  }, [isMonitoring, profile.onboardingDone]);

  // Native owns UsageEvents scanning. The WebView only reads its persisted
  // state so the UI never starts a second competing usage tracker.
  useEffect(() => {
    if (Capacitor.isNativePlatform()) {
      // The launcher, introduction and setup screens have no live counter.
      // Pending notification routes and backup recovery are handled separately.
      if (!['/', '/rest', '/login', '/onboarding', '/permissions', '/personalize', '/backup'].includes(location.pathname)) {
        return startNativeStatePolling(profile.sessionLimit, undefined, location.pathname === '/dashboard');
      }
      return;
    }

    // Web fallback
    const isOnSettingsPage = SETTINGS_PATHS.includes(location.pathname);
    const isInTargetScenario = isMonitoring && location.pathname !== '/rest' && !isOnSettingsPage;

    if (!isInTargetScenario || !isDocumentVisible) return;
    let anchor = performance.now();
    let remainder = 0;
    const timer = setInterval(() => {
      const current = performance.now();
      const delta = Math.max(0, current - anchor);
      anchor = current;
      if (document.hidden || Date.now() - lastActiveTimeRef.current > 60_000) return;
      remainder += Math.min(delta, 10_000);
      const seconds = Math.floor(remainder / 1000);
      if (seconds <= 0) return;
      remainder -= seconds * 1000;
      useStore.getState().addScreenTime(seconds, '浏览器');
      if (Date.now() >= graceUntil) incrementContinuousSession(seconds);
    }, 5_000);
    return () => clearInterval(timer);
  }, [
    graceUntil,
    isMonitoring,
    location.pathname,
    incrementContinuousSession,
    isDocumentVisible,
    profile.sessionLimit,
    setFatigue,
  ]);

  // Compute fatigue from continuous session time (NOT total screen time)
  // Web-only logic: Native uses polling from getCurrentFatigueLevel above
  useEffect(() => {
    if (Capacitor.isNativePlatform()) return;
    if (!isMonitoring) {
      setFatigue(0, 'NONE');
      prevLevelRef.current = 'NONE';
      return;
    }
    const mins = continuousSeconds / 60;
    const limit = profile.sessionLimit || 60;
    const percent = (mins / limit) * 100;
    const l = getLevelByPercent(percent);
    const s = Math.min(1, Math.max(0, mins / limit));
    setFatigue(s, l);
  }, [isMonitoring, continuousSeconds, profile.sessionLimit, setFatigue]);

  const level = useStore(s => s.fatigueLevel);

  // Intervention notifications
  useEffect(() => {
    if (Capacitor.isNativePlatform()) {
      prevLevelRef.current = level;
      return;
    }
    if (level === 'NONE') {
      prevLevelRef.current = level;
      return;
    }
    if (now < snoozeUntil) return;
    if (prevLevelRef.current !== level) {
      logIntervention(level);
      if (typeof Notification !== 'undefined' && Notification.permission === 'granted') {
        const msg =
          level === 'ACTION' ? '连续使用已达到阻断阶段，先放下屏幕，休息一下。' :
          level === 'COGNITION' ? '连续使用已达到设定限额，给注意力一个短暂的休息。' :
          '快到连续使用限额了，可以准备休息一下。';
        new Notification('FlowBreak 提醒', { body: msg });
      }
      prevLevelRef.current = level;
    }
  }, [level, snoozeUntil, now, logIntervention]);

  const showOverlay = !Capacitor.isNativePlatform()
    && isMonitoring
    && level !== 'NONE'
    && now >= Math.max(snoozeUntil, graceUntil)
    && location.pathname !== '/rest';

  if (!showOverlay) return null;

  return (
    <Suspense fallback={null}>
      <InterventionOverlay
        level={level}
        elapsed={continuousSeconds}
        onDismiss={() => setSnoozeUntil(Date.now() + 10 * 60 * 1000)}
        onSnooze={() => {
          const snoozeLimit = 10 * 60 * 1000;
          setSnoozeUntil(Date.now() + snoozeLimit);
          snoozeContinuousSession(600);
        }}
      />
    </Suspense>
  );
}

function MainLayout() {
  return (
    <div className="relative min-h-dvh">
      <Outlet />
      <BottomNav />
    </div>
  );
}

export function AppRouter() {
  const done = useStore(s => s.profile.onboardingDone);
  const updateProfile = useStore(s => s.updateProfile);
  const navigate = useNavigate();
  const { pathname, key, state } = useLocation();
  const currentRoute = useRef({ pathname, key, navigate, state });
  const settledRest = useRef<string | null>(null);
  const restSession = useRef<{ key: string; id: number } | null>(null);
  useLayoutEffect(() => { currentRoute.current = { pathname, key, navigate, state }; }, [pathname, key, navigate, state]);
  useLayoutEffect(() => { settledRest.current = null; }, [key]);

  useLayoutEffect(() => {
    if (window.scrollY > 0) window.scrollTo(0, 0);
  }, [pathname]);

  // Use the visible screen's own back action, including its draft and return route.
  // A modal takes precedence. System Back on the home tab is left to Android.
  useEffect(() => {
    const host = window as Window & { __flowbreakNavigateBack?: () => boolean };
    const back = () => {
      const button = document.querySelector<HTMLButtonElement>('[data-modal-back]')
        ?? document.querySelector<HTMLButtonElement>('[data-page-back]');
      if (button) {
        button.click();
        return true;
      }
      const route = currentRoute.current;
      if (route.pathname === '/stats' || route.pathname === '/profile') {
        route.navigate('/dashboard', { replace: true });
        return true;
      }
      return false;
    };
    host.__flowbreakNavigateBack = back;
    return () => { if (host.__flowbreakNavigateBack === back) delete host.__flowbreakNavigateBack; };
  }, []);

  useEffect(() => {
    if (!Capacitor.isNativePlatform()) return;
    let active = true;
    const before = useStore.getState();
    // Migration touches statistics only. A delayed or failed migration must never
    // leave the dashboard using cached monitoring settings from a previous run.
    const hydrate = async () => {
      const settings = await nativeRead(NativeFlow.loadSettings()).catch(() => null);
      if (!active) return;
      const current = useStore.getState();
      if (settings && current.profile === before.profile && current.isMonitoring === before.isMonitoring) {
        if (settings.restored) {
          try {
            await acceptRestore(settings.restored);
            if (active && currentRoute.current.pathname === '/onboarding') {
              currentRoute.current.navigate('/dashboard', { replace: true });
            }
          } catch {
            if (active) useStore.setState({ serviceError: '记录已恢复，请检查本机空间并重新打开，同步个人设置。' });
          }
        } else {
          updateProfile({
            sessionLimit: settings.limitMinutes,
            restDuration: settings.restDuration,
            targetApps: settings.targetApps,
            allowEmergencyUnlock: settings.allowEmergencyUnlock,
            strongBlockingEnabled: settings.strongBlockingEnabled,
          });
          current.setMonitoring(current.profile.onboardingDone && settings.monitoringEnabled
            && settings.targetApps.length > 0);
        }
      }
      if (settings && !settings.migrated) {
        await NativeFlow.migrateLegacyData({ payload: exportLegacyPayload() }).catch(() => {});
      }
      // Home refreshes progress with its visible counters. Re-read after a
      // migration, which may have committed after the first screen rendered.
      if (!active || currentRoute.current.pathname === '/onboarding'
        || (settings?.migrated && ['/', '/dashboard'].includes(currentRoute.current.pathname))) return;
      void nativeRead(NativeFlow.getDashboardSummary()).then(summary => {
        const current = useStore.getState();
        if (active && current.points === before.points && current.streak === before.streak) {
          useStore.setState({ points: summary.points, streak: summary.streak });
        }
      }).catch(() => {});
    };
    void hydrate();
    return () => { active = false; };
  }, [updateProfile]);

  // Load the rest screen from the APK before the first tap on a blocker.
  // This only fetches the module. The native timer starts on an explicit visit.
  useEffect(() => {
    if (!done || !Capacitor.isNativePlatform()) return;
    const timer = window.setTimeout(() => { void loadRestMode().catch(() => {}); }, 1500);
    return () => window.clearTimeout(timer);
  }, [done]);

  useEffect(() => {
    if (!Capacitor.isNativePlatform()) return;
    let active = true;
    const consumePendingNavigation = async () => {
      try {
        const from = currentRoute.current;
        const canLeave = from.pathname !== '/rest' || settledRest.current === from.key;
        const session = restSession.current;
        const { path, interruptedSession } = await NativeFlow.consumePendingNavigation();
        const route = currentRoute.current;
        if (!active || (path !== '/rest' && path !== '/dashboard')) return;
        if (!canLeave) {
          // On resume the blocker tap can race the old page's redirect. Only
          // replace a page whose own session has already been interrupted.
          if (path !== '/rest' || !interruptedSession || session?.key !== from.key
              || session.id !== interruptedSession || settledRest.current === from.key) return;
          const redirected = route.pathname === '/dashboard'
            && route.state?.interruptedFrom === from.key;
          if (route.key !== from.key && !redirected) return;
          if (restSession.current !== session) return;
          restSession.current = null;
          route.navigate('/rest', { replace: true });
          return;
        }
        if (route.pathname === '/rest' || from.pathname === '/rest') {
          // Never interrupt a live rest. A validated tap may replace a completed
          // screen, but it must belong to this visit and can only be used once.
          if (from.key !== route.key || settledRest.current !== route.key) return;
          settledRest.current = null;
        } else if (path === route.pathname) return;
        route.navigate(path, { replace: true });
      } catch {
        // Navigation is a convenience path; the native blocker remains active
        // if a bridge call cannot be made during startup.
      }
    };
    const handler = () => { void consumePendingNavigation(); };
    window.addEventListener('flow-navigate', handler);
    // StrictMode may immediately discard the first effect before the bridge replies.
    queueMicrotask(() => { if (active) void consumePendingNavigation(); });
    return () => {
      active = false;
      window.removeEventListener('flow-navigate', handler);
    };
  }, []);

  return (
    <Suspense fallback={<LoadingPage />}>
      <GlobalMonitor />
      <ReadySignal />
      <Routes>
        <Route path="/onboarding" element={<Onboarding />} />
        <Route path="/login" element={<Navigate to="/permissions" replace />} />
        <Route path="/permissions" element={<Permissions />} />
        <Route path="/personalize" element={<Personalize />} />
        <Route path="/backup" element={<Backup />} />

        <Route element={<MainLayout />}>
          <Route path="/dashboard" element={<Dashboard />} />
          <Route path="/stats" element={<Statistics />} />
          <Route path="/profile" element={<Profile />} />
          <Route path="/profile-preferences" element={<ProfilePreferences />} />
          <Route path="/target-apps" element={<TargetApps />} />
          <Route path="/blocking-settings" element={<BlockingSettings />} />
          <Route path="/privacy" element={<PrivacyAndData />} />
          <Route path="/validation" element={<ValidationAndDiagnostics />} />
          <Route path="/help" element={<Help />} />
        </Route>

        <Route path="/rest" element={<RestMode key={key}
          onSession={id => { restSession.current = { key, id }; }}
          onSettled={() => { settledRest.current = key; }} />} />
        <Route path="*" element={(
          <>
            <LoadingPage />
            <Navigate to={done ? '/dashboard' : '/onboarding'} replace />
          </>
        )} />
      </Routes>
    </Suspense>
  );
}

// This component commits inside Suspense. Report the first usable route, not
// the redirect, the splash, or the time when the WebView was constructed.
function ReadySignal() {
  const { pathname } = useLocation();
  const sent = useRef(false);
  useEffect(() => {
    if (sent.current || !Capacitor.isNativePlatform() || pathname === '/' || pathname === '/login') return;
    if (typeof NativeFlow.reportReady !== 'function') return;
    // An attached, initially invisible WebView can defer requestAnimationFrame.
    // Android waits for this DOM update to be drawable before reporting it.
    sent.current = true;
    void NativeFlow.reportReady().catch(() => {});
  }, [pathname]);
  return null;
}

export default function App() {
  return (
    <div className="app-shell">
      <BrowserRouter>
        <AppRouter />
      </BrowserRouter>
    </div>
  );
}
