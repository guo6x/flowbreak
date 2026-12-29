import { useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router";
import { Capacitor } from "@capacitor/core";
import { ArrowLeft, AppWindow, ChevronRight } from "lucide-react";
import { useStore } from "../hooks/useStore";
import { NativeFlow } from "../backend/nativeFlow";
import { nativeRead } from '../backend/nativeRead';
import { translateLimit } from "../utils/protectionStatus";
import RestPolicyChoice from "../components/RestPolicyChoice";

const sessionOptions = [15, 20, 25, 30, 45]; // 分钟
const restOptions = [120, 180, 300]; // 秒 → 2, 3, 5 分钟

export interface SetupDraft {
  session: number;
  restDur: number;
  emergencyUnlock: boolean;
  allowNaturalRest?: boolean;
}

export default function Personalize() {
  const navigate = useNavigate();
  const location = useLocation();
  const draft = (location.state as { setupDraft?: SetupDraft } | null)?.setupDraft;
  const profile = useStore(s => s.profile);
  const updateProfile = useStore(s => s.updateProfile);
  const setMonitoring = useStore(s => s.setMonitoring);
  const isNative = Capacitor.isNativePlatform();
  const setupDraft = useRef({
    session: draft && Number.isInteger(draft.session) && draft.session >= 5 && draft.session <= 90
      && draft.session % 5 === 0 ? draft.session : undefined,
    restDur: draft && restOptions.includes(draft.restDur) ? draft.restDur : undefined,
    emergencyUnlock: typeof draft?.emergencyUnlock === "boolean" ? draft.emergencyUnlock : undefined,
    allowNaturalRest: typeof draft?.allowNaturalRest === "boolean" ? draft.allowNaturalRest : undefined,
  });
  const [session, setSession] = useState(setupDraft.current.session ?? profile.sessionLimit);
  const [restDur, setRestDur] = useState(setupDraft.current.restDur ?? profile.restDuration);
  const [emergencyUnlock, setEmergencyUnlock] = useState(setupDraft.current.emergencyUnlock ?? profile.allowEmergencyUnlock);
  const [standard, setStandard] = useState(setupDraft.current.allowNaturalRest ?? (profile.allowNaturalRest === true));
  const [nativeTargets, setNativeTargets] = useState<string[]>([]);
  const [loading, setLoading] = useState(isNative);
  const [loadFailed, setLoadFailed] = useState(false);
  const [loadAttempt, setLoadAttempt] = useState(0);
  const settingsReady = useRef(!isNative);
  const saveInFlight = useRef(false);
  const [saving, setSaving] = useState(false);
  const [saveState, setSaveState] = useState<"idle" | "saving" | "starting">("idle");
  const [error, setError] = useState("");
  const targetApps = isNative ? nativeTargets : profile.targetApps || [];
  const controlsDisabled = loading || loadFailed || saving;

  useEffect(() => {
    if (!isNative) return;
    let active = true;
    settingsReady.current = false;
    setLoading(true);
    setLoadFailed(false);
    setError("");
    nativeRead(NativeFlow.loadSettings()).then(settings => {
      if (!active) return;
      // A valid round-trip draft contains intentional edits. Otherwise the
      // device, not the browser cache captured during startup, is authoritative.
      setSession(setupDraft.current.session ?? settings.limitMinutes);
      setRestDur(setupDraft.current.restDur ?? settings.restDuration);
      setEmergencyUnlock(setupDraft.current.emergencyUnlock ?? settings.allowEmergencyUnlock);
        setStandard(setupDraft.current.allowNaturalRest ?? (settings.allowNaturalRest === true));
      setNativeTargets([...settings.targetApps]);
      settingsReady.current = true;
    }).catch(() => {
      if (!active) return;
      setLoadFailed(true);
      setError("设备设置读取失败。为避免覆盖已有配置，请先重新读取。");
    }).finally(() => {
      if (active) setLoading(false);
    });
    return () => {
      active = false;
      settingsReady.current = false;
    };
  }, [isNative, loadAttempt]);

  const retryLoad = () => {
    settingsReady.current = false;
    setLoadAttempt(attempt => attempt + 1);
  };

  const chooseApps = () => {
    if (!settingsReady.current || saveInFlight.current) return;
    navigate("/target-apps", {
      state: {
        returnTo: "/personalize",
        setupDraft: { session, restDur, emergencyUnlock, allowNaturalRest: standard },
      },
    });
  };

  const finish = async () => {
    if (!settingsReady.current || loading || loadFailed || saveInFlight.current) return;
    if (targetApps.length === 0) {
      setError("请先选择至少一个受限应用后再完成设置。");
      return;
    }
    saveInFlight.current = true;
    setSaving(true);
    setSaveState("saving");
    setError("");
    let settingsSaved = false;
    try {
      if (isNative) {
        await NativeFlow.saveSettings({
          limitMinutes: session,
          restDuration: restDur,
          allowNaturalRest: standard,
          targetApps,
          allowEmergencyUnlock: emergencyUnlock,
        });
        settingsSaved = true;
        setSaveState("starting");
        await NativeFlow.startService({
          limitMinutes: session,
          apps: targetApps,
          monitoringEnabled: true,
        });
      }
      setMonitoring(true);
      updateProfile({
        name: profile.name,
        type: profile.type,
        dailyGoal: profile.dailyGoal,
        sessionLimit: session,
        restDuration: restDur,
        allowNaturalRest: standard,
        selectedBackground: profile.selectedBackground,
        allowEmergencyUnlock: emergencyUnlock,
        targetApps,
        onboardingDone: true,
      });
      navigate("/dashboard");
    } catch (err) {
      const msg = err instanceof Error ? err.message : "初始化保护服务失败，请检查权限后重试。";
      if (!isNative) {
        setError(msg);
      } else {
        // Saving and starting the foreground service are separate operations.
        // Preserve the draft for retry but only mirror confirmed values to the store.
        try {
          const actual = await nativeRead(NativeFlow.loadSettings());
          updateProfile({
            onboardingDone: useStore.getState().profile.onboardingDone,
            sessionLimit: actual.limitMinutes,
            restDuration: actual.restDuration,
              allowNaturalRest: actual.allowNaturalRest === true,
            allowEmergencyUnlock: actual.allowEmergencyUnlock,
            strongBlockingEnabled: actual.strongBlockingEnabled,
            targetApps: actual.targetApps,
          });
          setNativeTargets([...actual.targetApps]);
          setError(`${settingsSaved ? '规则已保存，保护尚未确认启动。' : ''}${msg}`);
        } catch {
          settingsReady.current = false;
          setupDraft.current = { session, restDur, emergencyUnlock, allowNaturalRest: standard };
          setLoadFailed(true);
          setError(`${msg} 暂时无法确认设备中的最新设置，请重新读取。`);
        }
      }
    } finally {
      saveInFlight.current = false;
      setSaving(false);
      setSaveState("idle");
    }
  };

  const limits = translateLimit(session);
  const choices = sessionOptions.includes(session) ? sessionOptions
    : [...sessionOptions, session].sort((a, b) => a - b);
  const canComplete = targetApps.length > 0;

  return (
    <div className="flex flex-col full-screen px-4 min-[360px]:px-5 pt-5 pb-8 sm:px-8">
      <div className="flex items-center justify-between mb-5">
        <button onClick={() => navigate("/permissions")} disabled={saving} data-page-back aria-label="返回权限设置" className="w-[44px] h-[44px] rounded-full bg-white card flex items-center justify-center disabled:opacity-50">
          <ArrowLeft size={20} />
        </button>
        <span className="inline-flex items-center gap-2 text-[14px] font-semibold text-primary">
          保护设置 <span className="rounded-full bg-primary/10 px-3 py-1 tabular-nums">2 / 2</span>
        </span>
      </div>
      <div className="page-arrive flex flex-col flex-1">
        <h1 className="text-[24px] font-bold tracking-tight text-gray-900 mb-2">设置你的保护规则</h1>
        <p className="text-[15px] text-gray-600 leading-relaxed mb-5">选好应用，设定一次连续使用的时间。以后可以在「我的」里调整。</p>
        {!isNative && <p className="text-[13px] leading-relaxed text-gray-600 bg-secondary/5 rounded-2xl px-4 py-3 mb-4">网页预览仅保存本地配置，不会开启 Android 保护服务。</p>}
        {loading && <p role="status" className="text-[13px] text-gray-600 mb-4">正在读取设备设置，请稍候...</p>}

        <button onClick={chooseApps} disabled={controlsDisabled}
          className="card w-full p-4 mb-4 flex items-center gap-3 text-left disabled:opacity-50">
          <span className="w-11 h-11 rounded-xl bg-primary/10 grid place-items-center shrink-0">
            <AppWindow size={21} className="text-primary" aria-hidden="true" />
          </span>
          <div className="flex-1">
            <p className="text-[16px] font-semibold">{targetApps.length ? '受限应用' : '选择受限应用'}</p>
            <p className="text-[14px] text-gray-600 mt-1">
              {targetApps.length ? `已选择 ${targetApps.length} 个应用` : '至少选择一个应用'}
            </p>
          </div>
          <ChevronRight size={18} className="text-gray-400" aria-hidden="true" />
        </button>

        <section className="card p-4 min-[360px]:p-5 mb-4" aria-labelledby="session-heading">
        <h2 id="session-heading" className="text-[16px] font-semibold text-gray-900 mb-1">连续使用限额</h2>
        <p className="text-[14px] text-gray-600 mb-4">所选应用共享计时，切换应用不会重新计时。</p>
        <div className="grid grid-cols-3 min-[390px]:grid-cols-5 gap-2 mb-4" role="group" aria-label="连续使用限额">
          {choices.map(s => (
            <button
              key={s}
              onClick={() => setSession(s)}
              disabled={controlsDisabled}
              aria-pressed={session === s}
              className={`min-h-[44px] px-1 rounded-xl text-[14px] font-medium transition-colors disabled:opacity-50 ${
                session === s ? "bg-primary text-white" : "bg-gray-100 text-gray-700"
              }`}
            >
              {s}分钟
            </button>
          ))}
        </div>
        <div className="grid grid-cols-3 gap-1.5 text-[13px] text-gray-600 text-center border-t border-gray-100 pt-3" aria-live="polite">
          <p><strong className="block text-[16px] text-primary">{limits.perceptionMinutes} 分</strong>轻提醒</p>
          <p><strong className="block text-[16px] text-secondary">{limits.cognitionMinutes} 分</strong>主动选择</p>
          <p><strong className="block text-[16px] text-accent">{limits.blockedMinutes} 分</strong>暂停访问</p>
        </div>
        </section>

        {/* Rest Duration */}
        <section className="card p-4 min-[360px]:p-5 mb-4" aria-labelledby="rest-heading">
        <h2 id="rest-heading" className="text-[16px] font-semibold text-gray-900 mb-4">休息时长</h2>
        <div className="grid grid-cols-3 gap-2 mb-3" role="group" aria-label="休息时长">
          {restOptions.map(r => (
            <button
              key={r}
              onClick={() => setRestDur(r)}
              disabled={controlsDisabled}
              aria-pressed={restDur === r}
              className={`min-h-[44px] rounded-xl text-[14px] font-medium transition-colors disabled:opacity-50 ${
                restDur === r ? "bg-primary text-white" : "bg-gray-100 text-gray-700"
              }`}
            >
              {r >= 60 ? `${r / 60}分钟` : `${r}秒`}
            </button>
          ))}
        </div>
        <p className="text-[14px] text-gray-600 leading-relaxed">完成并确认后，下一轮从零开始。</p>
        </section>

        <div className="mb-4">
          <RestPolicyChoice standard={standard} seconds={restDur} native={isNative} onChange={setStandard} disabled={controlsDisabled} />
        </div>

        {/* Emergency Unlock Toggle */}
        <div className="card p-4 min-[360px]:p-5 mb-6">
          <button
            onClick={() => setEmergencyUnlock(!emergencyUnlock)}
            disabled={controlsDisabled}
            className="w-full min-h-[52px] flex items-center gap-4 text-left disabled:opacity-50"
            role="switch"
            aria-checked={emergencyUnlock}
            aria-label="允许每日一次紧急使用"
          >
            <div className="flex-1 min-w-0">
              <p className="text-[16px] font-semibold text-gray-900">每日一次紧急使用</p>
              <p className="text-[14px] text-gray-600 mt-1 leading-relaxed">长按 10 秒可临时使用 5 分钟，记录保存在本机。</p>
            </div>
            <span aria-hidden="true" className={`shrink-0 w-12 h-7 rounded-full p-1 transition-colors ${emergencyUnlock ? "bg-primary" : "bg-gray-300"}`}>
              <span className={`block w-5 h-5 rounded-full bg-white transition-transform ${emergencyUnlock ? "translate-x-5" : ""}`} />
            </span>
          </button>
        </div>

        {/* Error */}
        {error && (
          <div role="alert" className="mb-4 p-4 bg-error/5 border border-error/20 rounded-2xl">
            <p className="text-[13px] text-error mb-3">{error}</p>
            <div className="flex gap-2">
              {loadFailed ? (
                <button onClick={retryLoad} disabled={loading} className="flex-1 min-h-[44px] py-2 rounded-xl bg-error/10 text-error min-h-11 text-[14px] font-medium disabled:opacity-50">
                  重新读取设置
                </button>
              ) : error.includes("权限") ? (
                <button onClick={() => navigate("/permissions")} disabled={saving} className="flex-1 min-h-[44px] py-2 rounded-xl bg-error/10 text-error min-h-11 text-[14px] font-medium disabled:opacity-50">
                  前往权限设置
                </button>
              ) : error.includes("应用") ? (
                <button onClick={chooseApps} disabled={controlsDisabled} className="flex-1 min-h-[44px] py-2 rounded-xl bg-error/10 text-error min-h-11 text-[14px] font-medium disabled:opacity-50">
                  前往选择应用
                </button>
              ) : (
                <button onClick={finish} disabled={controlsDisabled} className="flex-1 min-h-[44px] py-2 rounded-xl bg-error/10 text-error min-h-11 text-[14px] font-medium disabled:opacity-50">
                  重试
                </button>
              )}
            </div>
          </div>
        )}

        {/* Submit */}
        <div className="mt-auto">
          <button onClick={finish} disabled={controlsDisabled || !canComplete} className="btn-primary w-full disabled:opacity-50">
            {loading ? "正在读取设置..." : loadFailed ? "请先重新读取设置" : saving
              ? (saveState === "saving" ? "正在保存设置..." : "正在启动保护...")
              : canComplete
                ? "开启保护"
                : "请先选择受限应用"}
          </button>
        </div>
      </div>
    </div>
  );
}
