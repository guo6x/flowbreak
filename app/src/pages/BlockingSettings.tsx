import { useCallback, useEffect, useRef, useState } from 'react';
import { ArrowLeft, RefreshCw } from 'lucide-react';
import RestPolicyChoice from '../components/RestPolicyChoice';
import UnsavedChanges, { useUnsavedChanges } from '../components/UnsavedChanges';
import { useNavigate } from 'react-router';
import { NativeFlow } from '../backend/nativeFlow';
import { nativeRead } from '../backend/nativeRead';
import AccessibilityDisclosureDialog from '../components/AccessibilityDisclosureDialog';
import { useStore } from '../hooks/useStore';
import { useNativePermissions } from '../hooks/useNativePermissions';
import { translateLimit } from '../utils/protectionStatus';
import { UNSUPPORTED_DEVICE_MESSAGE } from '../utils/backgroundStability';
import { getNativeErrorMessage } from '../utils/nativeError';

export default function BlockingSettings() {
  const navigate = useNavigate();
  const profile = useStore(s => s.profile);
  const updateProfile = useStore(s => s.updateProfile);
  const [limit, setLimit] = useState(profile.sessionLimit);
  const [restDuration, setRestDuration] = useState(profile.restDuration);
  const [standard, setStandard] = useState(profile.allowNaturalRest === true);
  const [cue, setCue] = useState(profile.restFinishCue === true);
  const [emergency, setEmergency] = useState(profile.allowEmergencyUnlock);
  const [strong, setStrong] = useState(profile.strongBlockingEnabled);
  const { isNative, permissions, checking, error: permissionError, refresh } = useNativePermissions();
  const [loading, setLoading] = useState(isNative);
  const [loadFailed, setLoadFailed] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [accessibilityDisclosureOpen, setAccessibilityDisclosureOpen] = useState(false);
  const [accessibilityBusy, setAccessibilityBusy] = useState(false);
  const unsupportedDevice = isNative && permissions.unsupportedDevice === true;
  const permissionsUnknown = isNative && (checking || !!permissionError);
  const needsStrongCheck = permissionsUnknown && !unsupportedDevice && strong && !profile.strongBlockingEnabled;
  const cannotSave = loading || loadFailed || saving || needsStrongCheck;
  const savingRef = useRef(false);
  const dirty = limit !== profile.sessionLimit || restDuration !== profile.restDuration
    || standard !== (profile.allowNaturalRest === true) || cue !== (profile.restFinishCue === true)
    || strong !== profile.strongBlockingEnabled || emergency !== profile.allowEmergencyUnlock;
  const leave = useUnsavedChanges(dirty, saving, accessibilityDisclosureOpen);
  const goBack = () => window.history.length > 1 ? navigate(-1) : navigate('/profile');

  const times = translateLimit(limit);

  const applyNativeSettings = useCallback((settings: Awaited<ReturnType<typeof NativeFlow.loadSettings>>) => {
    setLimit(settings.limitMinutes);
    setRestDuration(settings.restDuration);
    setStandard(settings.allowNaturalRest === true);
    setCue(settings.restFinishCue === true);
    setEmergency(settings.allowEmergencyUnlock);
    setStrong(settings.strongBlockingEnabled);
    updateProfile({
      sessionLimit: settings.limitMinutes,
      restDuration: settings.restDuration,
      allowNaturalRest: settings.allowNaturalRest === true,
      restFinishCue: settings.restFinishCue === true,
      allowEmergencyUnlock: settings.allowEmergencyUnlock,
      strongBlockingEnabled: settings.strongBlockingEnabled,
      ...(Array.isArray(settings.targetApps) ? { targetApps: settings.targetApps } : {}),
    });
  }, [updateProfile]);

  const loadSettings = useCallback(async () => {
    if (!isNative) return;
    setLoading(true);
    setLoadFailed(false);
    setError('');
    try {
      const settings = await nativeRead(NativeFlow.loadSettings());
      applyNativeSettings(settings);
    } catch {
      setLoadFailed(true);
      setError('阻断设置读取失败。为避免覆盖未读取的设置，请先重新读取。');
    } finally {
      setLoading(false);
    }
  }, [applyNativeSettings, isNative]);

  const reconcileAfterSaveFailure = async (message: string) => {
    try {
      const settings = await nativeRead(NativeFlow.loadSettings());
      applyNativeSettings(settings);
      setLoadFailed(false);
      setError(`${message} 已同步设备中的最新设置。`);
    } catch {
      setLoadFailed(true);
      setError(`${message} 暂时无法读取设备中的最新设置，请重新读取后再试。`);
    }
  };

  useEffect(() => {
    void loadSettings();
  }, [loadSettings]);

  const save = async () => {
    if (cannotSave || savingRef.current) return;
    leave.dismiss();
    if (permissions.isDomestic && !unsupportedDevice && strong && !permissionsUnknown && !permissions.hasAccessibility) {
      setError('开启强阻断前，请先授权无障碍服务。');
      return;
    }
    savingRef.current = true;
    setSaving(true);
    setError('');
    try {
      if (isNative) {
        await NativeFlow.saveSettings({
          limitMinutes: limit,
          restDuration,
          allowNaturalRest: standard,
          restFinishCue: cue,
          allowEmergencyUnlock: emergency,
          strongBlockingEnabled: strong,
        });
      }
      updateProfile({
        sessionLimit: limit,
        restDuration,
        allowNaturalRest: standard,
        restFinishCue: cue,
        allowEmergencyUnlock: emergency,
        strongBlockingEnabled: strong,
      });
      navigate('/profile');
    } catch (cause) {
      const message = getNativeErrorMessage(cause, '保存设置失败，请重试。');
      if (isNative) await reconcileAfterSaveFailure(message);
      else setError(message);
    } finally {
      savingRef.current = false;
      setSaving(false);
    }
  };

  const openAccessibility = () => {
    if (!isNative || !permissions.isDomestic || unsupportedDevice) return;
    setError('');
    setAccessibilityDisclosureOpen(true);
  };

  const confirmAccessibilityDisclosure = async () => {
    if (accessibilityBusy || !isNative || !permissions.isDomestic || unsupportedDevice) return;
    setError('');
    setAccessibilityBusy(true);
    try {
      await NativeFlow.requestAccessibilityPermission();
      // useNativePermissions refreshes on resume. Opening Settings does not grant permission.
      setAccessibilityDisclosureOpen(false);
    } catch {
      setError('无法打开无障碍设置，请重试或稍后从系统设置中手动进入。');
    } finally {
      setAccessibilityBusy(false);
    }
  };

  return (
    <div className="full-screen px-4 min-[360px]:px-5 pt-5 pb-10 sm:px-8">
      <div className="flex items-center gap-3 mb-5">
        <button onClick={() => leave.requestLeave(goBack)} disabled={saving} data-page-back aria-label="返回" className="w-11 h-11 shrink-0 rounded-full card grid place-items-center"><ArrowLeft size={20} /></button>
        <h1 className="text-[24px] font-bold tracking-tight">阻断设置</h1>
      </div>
      {leave.confirming && <UnsavedChanges onSave={save} onDiscard={goBack} onCancel={leave.dismiss}
        cannotSave={cannotSave} />}

      {unsupportedDevice && <div role="status" className="mb-5 p-4 rounded-2xl bg-warning/10 border border-warning/20 text-[13px] text-gray-700 leading-relaxed"><p className="font-semibold mb-1">{UNSUPPORTED_DEVICE_MESSAGE}</p>这里保存的拦截规则与首页的自动提醒分开。历史记录仍在本机。</div>}

      <fieldset disabled={loading || loadFailed || saving} aria-busy={loading} className={`space-y-4 border-0 p-0 min-w-0 ${loading || loadFailed ? 'opacity-60' : ''}`}>
        <section className="card p-4 min-[360px]:p-5" aria-labelledby="blocking-limit-label">
          <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
            <label id="blocking-limit-label" htmlFor="blocking-limit" className="text-[16px] font-semibold">共享连续限额</label>
            <span className="text-primary text-[20px] font-bold tabular-nums whitespace-nowrap">{limit} 分钟</span>
          </div>
          <p className="text-[14px] text-gray-600 mt-2">所有受限应用共享计时，切换应用不重置。</p>
          <input id="blocking-limit" aria-describedby="blocking-limit-help" aria-valuetext={`${limit} 分钟`} type="range" min="5" max="90" step="5" value={limit} onChange={e => setLimit(Number(e.target.value))} className="w-full h-[44px] mt-2 accent-primary cursor-pointer" />
          <div className="flex justify-between text-[13px] text-gray-500 mb-4"><span>5 分钟</span><span>90 分钟</span></div>
          <p id="blocking-limit-help" className="text-[13px] text-gray-600 mb-3">到点可以休息，也可以留一点时间收尾。</p>
          <div className="grid grid-cols-3 gap-1 min-[360px]:gap-2">
            <div role="group" aria-label="轻提醒时间" className="rounded-xl bg-primary/5 px-1 py-3 text-primary text-center">
              <p className="text-[18px] font-semibold">{times.perceptionMinutes}<span className="text-[12px] font-normal ml-0.5 inline-block">分钟</span></p>
              <p className="text-[13px] mt-1">轻提醒</p>
            </div>
            <div role="group" aria-label="主动选择时间" className="rounded-xl bg-secondary/5 px-1 py-3 text-[#24647d] text-center">
              <p className="text-[18px] font-semibold">{times.cognitionMinutes}<span className="text-[12px] font-normal ml-0.5 inline-block">分钟</span></p>
              <p className="text-[13px] mt-1">主动选择</p>
            </div>
            <div role="group" aria-label="暂停访问时间" className="rounded-xl bg-accent/10 px-1 py-3 text-gray-700 text-center">
              <p className="text-[18px] font-semibold">{times.blockedMinutes}<span className="text-[12px] font-normal ml-0.5 inline-block">分钟</span></p>
              <p className="text-[13px] mt-1">暂停访问</p>
            </div>
          </div>
        </section>

        <section className="card p-4 min-[360px]:p-5" aria-labelledby="blocking-rest-label">
          <label id="blocking-rest-label" htmlFor="blocking-rest" className="text-[16px] font-semibold">引导休息时长</label>
          <select id="blocking-rest" value={restDuration} onChange={e => setRestDuration(Number(e.target.value))} aria-describedby="blocking-rest-help" className="w-full min-h-[48px] mt-3 border border-gray-200 bg-gray-50 rounded-xl px-3 py-3 focus:ring-2 focus:ring-primary/30">
            {[120, 180, 300].map(value => <option key={value} value={value}>{value / 60} 分钟</option>)}
          </select>
          <p id="blocking-rest-help" className="text-[14px] text-gray-600 mt-3 leading-relaxed">完成并确认后，下一轮从零开始。提前退出不会解除暂停。</p>
        </section>

        {!unsupportedDevice && <RestPolicyChoice standard={standard} seconds={restDuration} native={isNative} onChange={setStandard} />}
        {isNative && <section className="card p-4 min-[360px]:p-5">
          <Toggle label="结束时轻振一下" description="引导休息到时可轻振。自由休息需停留在休息页。" value={cue} onChange={setCue} />
        </section>}

        <section className="card p-4 min-[360px]:p-5">
        <Toggle label="允许每日一次紧急使用" description="长按 10 秒后开放 5 分钟，并记录本地事件。" value={emergency} onChange={setEmergency} />
        </section>

        {permissions.isDomestic && !unsupportedDevice && (
          <section className="card p-4 min-[360px]:p-5">
            <Toggle label="无障碍强阻断" description="命中已阻断应用时返回桌面并显示阻断页，不读取页面内容。" value={strong} onChange={setStrong} />
            <button onClick={permissionError ? () => void refresh() : openAccessibility} disabled={checking} className="mt-4 w-full min-h-[48px] py-3 rounded-xl bg-secondary/10 text-secondary text-[13px] font-medium disabled:opacity-60">
              {checking ? '正在检测…' : permissionError ? '重新检测权限' : permissions.hasAccessibility ? '无障碍服务已授权' : '前往授权无障碍服务'}
            </button>
            <div className="mt-4 p-4 rounded-xl bg-gray-50 text-[13px] text-gray-600 leading-relaxed space-y-2">
              <p>· 仅监听「窗口切换」事件，用于判断前台应用是否为已阻断的目标。</p>
              <p>· 不读取页面文字、聊天或输入内容；窗口包名、必要类名及视频号判断值和最近检测时间只在设备内用于识别，不自动上传。</p>
              <p>· 仅在进入阻断状态且打开受限应用时尝试返回桌面。</p>
              <p>· 可随时在系统设置中关闭，关闭后仅回退到悬浮窗阻断。</p>
            </div>
          </section>
        )}
      </fieldset>

      <AccessibilityDisclosureDialog
        open={accessibilityDisclosureOpen && isNative && permissions.isDomestic && !unsupportedDevice}
        busy={accessibilityBusy}
        onDecline={() => setAccessibilityDisclosureOpen(false)}
        onConfirm={() => void confirmAccessibilityDisclosure()}
        error={error}
      />
      {error && !accessibilityDisclosureOpen && <p role="alert" className="text-[14px] text-error bg-red-50 p-3 rounded-xl mt-4">{error}</p>}
      {permissionError && !unsupportedDevice && (
        <div className="text-[14px] text-error bg-red-50 p-3 rounded-xl mt-4">
          <p role="alert">{permissionError}</p>
          {!permissions.isDomestic && <button onClick={() => void refresh()} disabled={checking} className="min-h-11 font-semibold text-secondary disabled:opacity-60">重新检测权限</button>}
        </div>
      )}
      {loadFailed && <button onClick={loadSettings} className="flex items-center justify-center gap-2 w-full min-h-[48px] mt-4 rounded-2xl bg-secondary/10 text-secondary text-[14px] font-medium"><RefreshCw size={17} aria-hidden="true" />重新读取设置</button>}
      <button onClick={save} disabled={cannotSave} className="btn-primary w-full mt-5 disabled:opacity-50">
        {saving ? '正在保存...' : '保存设置'}
      </button>
    </div>
  );
}

function Toggle({ label, description, value, onChange }: {
  label: string;
  description: string;
  value: boolean;
  onChange: (value: boolean) => void;
}) {
  return (
    <button onClick={() => onChange(!value)} className="w-full min-h-[52px] flex items-center gap-4 text-left" role="switch" aria-checked={value} aria-label={label}>
      <div className="flex-1">
        <p className="text-[16px] font-semibold">{label}</p>
        <p className="text-[14px] text-gray-500 mt-1 leading-relaxed">{description}</p>
      </div>
      <div aria-hidden="true" className={`w-12 h-7 shrink-0 rounded-full p-1 transition-colors ${value ? 'bg-primary' : 'bg-gray-300'}`}>
        <div className={`w-5 h-5 rounded-full bg-white transition-transform ${value ? 'translate-x-5' : ''}`} />
      </div>
    </button>
  );
}
