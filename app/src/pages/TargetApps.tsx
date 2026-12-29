import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Capacitor } from "@capacitor/core";
import { ArrowLeft, Check, RefreshCw, Search, Shield } from "lucide-react";
import { useLocation, useNavigate } from "react-router";
import { DEFAULT_TARGET_APPS, getAppName } from "../backend/appNames";
import { LaunchableApp, NativeFlow } from "../backend/nativeFlow";
import { nativeRead } from '../backend/nativeRead';
import { useStore } from "../hooks/useStore";
import type { SetupDraft } from "./Personalize";
import { getNativeErrorMessage } from "../utils/nativeError";
import UnsavedChanges, { useUnsavedChanges } from "../components/UnsavedChanges";

function sameSelection(a: string[], b: string[]): boolean {
  if (a.length !== b.length) return false;
  const setA = new Set(a);
  return b.every((pkg) => setA.has(pkg));
}

const webApps: LaunchableApp[] = DEFAULT_TARGET_APPS.map((packageName) => ({
  packageName,
  label: getAppName(packageName),
  iconDataUri: "",
}));

export default function TargetApps() {
  const navigate = useNavigate();
  const location = useLocation();
  const profile = useStore((s) => s.profile);
  const updateProfile = useStore((s) => s.updateProfile);
  const [apps, setApps] = useState<LaunchableApp[]>([]);
  const [selected, setSelected] = useState<string[]>(profile.targetApps || []);
  const [query, setQuery] = useState("");
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [saving, setSaving] = useState(false);
  const saveInFlight = useRef(false);
  const [onlySelected, setOnlySelected] = useState(false);
  const selectedSet = useMemo(() => new Set(selected), [selected]);
  const initialSelected = useRef<string[]>([...selected]);
  const isDirty = useMemo(() => {
    return !sameSelection(initialSelected.current, selected);
  }, [selected]);
  const leave = useUnsavedChanges(isDirty, saving);
  const [channel, setChannel] = useState<"play" | "domestic" | "base">("base");
  const routeState = location.state as { returnTo?: string; setupDraft?: SetupDraft } | null;
  const returnTo =
    routeState?.returnTo === "/personalize"
      ? "/personalize"
      : "/profile";

  const returnToPrevious = (replace = false) => {
    if (returnTo === "/personalize" && routeState?.setupDraft) {
      navigate(returnTo, { replace, state: { setupDraft: routeState.setupDraft } });
    } else if (replace) {
      navigate(returnTo, { replace: true });
    } else {
      navigate(returnTo);
    }
  };

  const load = useCallback(async () => {
    setLoading(true);
    setLoadFailed(false);
    setError("");
    try {
      if (!Capacitor.isNativePlatform()) {
        setApps(webApps);
        const initial = initialSelected.current.length ? initialSelected.current : [...DEFAULT_TARGET_APPS];
        initialSelected.current = [...initial];
        setSelected(initial);
        return;
      }
      const [launchable, settings] = await Promise.all([
        nativeRead(NativeFlow.getLaunchableApps({ includeIcons: false }), 20_000),
        nativeRead(NativeFlow.loadSettings()),
      ]);
      setApps(launchable.apps);
      const initial = [...settings.targetApps];
      initialSelected.current = initial;
      setSelected(initial);
      updateProfile({ targetApps: initial });
      setChannel(
        settings.channel === "play" || settings.channel === "domestic"
          ? settings.channel
          : "base"
      );
      if (launchable.apps.length === 0) {
        setError("没有读取到可启动应用，请重试或检查系统限制。");
      }
    } catch {
      setApps([]);
      setLoadFailed(true);
      setError("无法读取应用列表或已保存设置，请重新读取后再保存。");
    } finally {
      setLoading(false);
    }
  }, [updateProfile]);

  useEffect(() => {
    load();
  }, [load]);

  const reconcileAfterSaveFailure = async (message: string) => {
    if (!Capacitor.isNativePlatform()) {
      setError(message);
      return;
    }
    try {
      const [launchable, settings] = await Promise.all([
        nativeRead(NativeFlow.getLaunchableApps({ includeIcons: false }), 20_000),
        nativeRead(NativeFlow.loadSettings()),
      ]);
      // A failed reload may still have persisted an empty or changed list.
      // Never replace it with suggestions or silently drop a hidden package.
      const actual = [...settings.targetApps];
      setApps(launchable.apps);
      initialSelected.current = [...actual];
      setSelected(actual);
      setChannel(
        settings.channel === "play" || settings.channel === "domestic"
          ? settings.channel
          : "base",
      );
      updateProfile({ targetApps: actual });
      setLoadFailed(false);
      setError(`${message} 已同步设备中的最新受限应用。`);
    } catch {
      setApps([]);
      setLoadFailed(true);
      setError(`${message} 暂时无法读取设备中的最新受限应用，请重新读取后再试。`);
    }
  };

  const filtered = useMemo(() => {
    const keyword = query.trim().toLowerCase();
    // Stable order while checking items prevents a second tap selecting the next row.
    return apps.filter(app =>
      (!onlySelected || selectedSet.has(app.packageName)) &&
      (!keyword || app.label.toLowerCase().includes(keyword) || app.packageName.toLowerCase().includes(keyword))
    );
  }, [apps, query, onlySelected, selectedSet]);

  const list = useRef<HTMLDivElement>(null);
  const [icons, setIcons] = useState<Record<string, string>>({});
  useEffect(() => {
    if (loading || !list.current || !Capacitor.isNativePlatform()
        || typeof IntersectionObserver === 'undefined' || typeof NativeFlow.getAppIcons !== 'function') return;
    let active = true;
    const pending = new Set<string>();
    let fetching = false;
    const flush = async () => {
      if (fetching || !active) return;
      fetching = true;
      while (active && pending.size) {
        const batch = Array.from(pending).slice(0, 12);
        batch.forEach(name => pending.delete(name));
        try {
          const result = await nativeRead(NativeFlow.getAppIcons({ packageNames: batch }));
          if (active) setIcons(current => ({ ...current, ...result }));
        } catch {
          // A placeholder already identifies each row, even after an uninstall.
        }
      }
      fetching = false;
    };
    const observer = new IntersectionObserver(entries => {
      for (const entry of entries) {
        const name = (entry.target as HTMLElement).dataset.icon;
        if (!name) continue;
        if (!entry.isIntersecting) { pending.delete(name); continue; }
        pending.add(name);
        observer.unobserve(entry.target);
      }
      void flush();
    }, { rootMargin: '160px' });
    list.current.querySelectorAll('[data-icon]').forEach(el => observer.observe(el));
    return () => { active = false; observer.disconnect(); };
  }, [filtered, loading]);

  const unavailable = useMemo(() => {
    if (loading || loadFailed) return [];
    const visiblePackages = new Set(apps.map(app => app.packageName));
    return selected.filter(pkg => !visiblePackages.has(pkg));
  }, [apps, selected, loading, loadFailed]);

  const toggle = (packageName: string) => {
    if (saveInFlight.current) return;
    setError("");
    setSelected((current) => {
      if (current.includes(packageName))
        return current.filter((pkg) => pkg !== packageName);
      if (current.length >= 30) {
        setError("最多选择 30 个应用。");
        return current;
      }
      return [...current, packageName];
    });
  };

  const save = async () => {
    if (loading || loadFailed || saveInFlight.current || apps.length === 0) return;
    if (selected.length === 0) {
      setError("至少选择一个应用。");
      return;
    }
    saveInFlight.current = true;
    leave.dismiss();
    setSaving(true);
    setError("");
    try {
      if (Capacitor.isNativePlatform()) {
        await NativeFlow.saveTargetApps({ packageNames: selected });
      }
      updateProfile({ targetApps: selected });
      initialSelected.current = [...selected];
      returnToPrevious(true);
    } catch (cause) {
      await reconcileAfterSaveFailure(
        getNativeErrorMessage(cause, "保存受限应用失败，请重试。"),
      );
    } finally {
      saveInFlight.current = false;
      setSaving(false);
    }
  };

  return (
    <div
      className="full-screen px-4 min-[360px]:px-5 pt-5 sm:px-8"
      style={{
        paddingBottom: error ? "calc(8rem + 22vh + env(safe-area-inset-bottom))" : "calc(6rem + env(safe-area-inset-bottom))",
      }}
    >
      <div className="flex items-center gap-3 mb-5">
        <button
          onClick={() => leave.requestLeave(() => returnToPrevious())}
          disabled={saving}
          data-page-back aria-label="返回"
          className="w-[44px] h-[44px] shrink-0 rounded-full bg-white card flex items-center justify-center"
        >
          <ArrowLeft size={20} />
        </button>
        <div className="flex-1">
          <h1 className="text-[24px] font-bold tracking-tight">受限应用</h1>
          <p className="text-[13px] text-gray-500">
            共享同一连续使用限额 · 已选 {selected.length}/30
          </p>
        </div>
      </div>

      {leave.confirming && (
        <UnsavedChanges onSave={save} onDiscard={() => returnToPrevious()} onCancel={leave.dismiss}
          cannotSave={loading || loadFailed || saving || apps.length === 0 || selected.length === 0} />
      )}

      {!Capacitor.isNativePlatform() && <p className="mb-4 px-4 py-3 rounded-2xl bg-secondary/5 border border-secondary/10 text-[13px] text-gray-600 leading-relaxed">网页仅展示示例应用。请在 Android 上选择手机中的应用。</p>}

      <div className="sticky z-10 bg-[#F4F7F3] py-2" style={{ top: 'env(safe-area-inset-top)' }}>
        <div className="relative">
        <Search
          size={18}
          className="absolute left-4 top-1/2 -translate-y-1/2 text-gray-400"
        />
        <input
          type="search"
          aria-label="搜索应用名称或包名"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          placeholder="搜索应用名称或包名"
          className="w-full min-h-[50px] rounded-2xl bg-white border border-gray-300/60 pl-11 pr-4 py-3.5 outline-none focus:ring-2 focus:ring-primary/30"
        />
        </div>
        <div className="flex flex-wrap gap-1.5 mt-2">
          {(selected.length > 0 || onlySelected) && (
            <button
              onClick={() => setOnlySelected(!onlySelected)}
              aria-pressed={onlySelected}
              className={`text-[13px] min-h-[44px] px-4 rounded-full border font-medium ${
                onlySelected
                  ? "bg-primary/10 border-primary text-primary"
                  : "border-gray-200 text-gray-500"
              }`}
            >
              只看已选
            </button>
          )}
          {selected.length > 0 && <button disabled={saving} onClick={() => { setSelected([]); setError(""); }} className="text-[13px] min-h-[44px] px-4 rounded-full border border-gray-200 text-gray-600 font-medium">清空已选</button>}
          {query && (
            <button
              onClick={() => setQuery("")}
              className="text-[13px] min-h-[44px] px-4 rounded-full border border-gray-200 text-gray-600 font-medium"
            >
              清空搜索
            </button>
          )}
        </div>
      </div>

      {unavailable.length > 0 && (
        <div className="mb-3 rounded-xl bg-amber-50 p-3 text-[14px] leading-relaxed text-amber-900">
          <p>有 {unavailable.length} 个已选应用暂时不在设备列表中。保存时会保留，点下方名称可移除。</p>
          {unavailable.map(pkg => (
            <button key={pkg} onClick={() => toggle(pkg)} disabled={saving}
              className="block max-w-full min-h-11 text-left break-all underline underline-offset-2">移除 {pkg}</button>
          ))}
        </div>
      )}

      {loading && (
        <p role="status" className="text-center text-gray-500 py-12">正在读取应用...</p>
      )}
      {!loading && apps.length === 0 && (
        <button
          onClick={load}
          className="w-full py-4 rounded-2xl bg-gray-100 text-gray-700 flex items-center justify-center gap-2"
        >
          <RefreshCw size={17} />
          重新读取应用列表
        </button>
      )}
      {!loading && apps.length > 0 && (
        <div ref={list} className="card overflow-hidden">
          {filtered.map((app) => {
            const active = selectedSet.has(app.packageName);
            const icon = app.iconDataUri || icons[app.packageName];
            return (
              <button
                key={app.packageName}
                data-icon={icon ? undefined : app.packageName}
                onClick={() => toggle(app.packageName)}
                disabled={saving}
                aria-pressed={active}
                aria-label={app.label}
                className={`w-full min-h-[68px] flex items-center gap-3 px-4 py-3 border-b border-gray-300/30 last:border-b-0 text-left transition-colors ${active ? "bg-primary/[0.04]" : "hover:bg-gray-50"}`}
              >
                {icon ? (
                  <img
                    src={icon}
                    alt="" decoding="async" loading="lazy"
                    className="w-10 h-10 shrink-0 rounded-[14px]"
                  />
                ) : (
                  <div aria-hidden="true" className="w-10 h-10 shrink-0 rounded-[14px] bg-primary/10 flex items-center justify-center text-primary font-bold">
                    {Array.from(app.label)[0]}
                  </div>
                )}
                <div className="flex-1 min-w-0">
                  <p className="text-[15px] font-semibold truncate">
                    {app.label}
                  </p>
                  <p className="text-[13px] text-gray-500 truncate mt-1">
                    {app.packageName}
                  </p>
                </div>
                <div
                  aria-hidden="true"
                  className={`w-6 h-6 shrink-0 rounded-full border-2 flex items-center justify-center ${
                    active ? "bg-primary border-primary" : "border-gray-300"
                  }`}
                >
                  {active && <Check size={14} className="text-white" />}
                </div>
              </button>
            );
          })}
          {filtered.length === 0 && (
            <div className="text-center px-5 py-12">
              <Search size={28} className="text-gray-400 mx-auto mb-3" aria-hidden="true" />
              <p className="text-gray-700 font-medium">没有匹配的应用</p>
              <p className="text-[13px] text-gray-500 mt-2">试试其他名称，或关闭「只看已选」。</p>
            </div>
          )}
        </div>
      )}
      {filtered.length > 0 && (
        <p role="status" className="text-[13px] text-gray-500 mt-3">
          找到 {filtered.length} 个应用
        </p>
      )}

      <div className="mt-4 flex gap-2 text-[13px] text-gray-500 leading-relaxed">
        <Shield size={17} className="text-primary shrink-0 mt-0.5" aria-hidden="true" />
        <div className="space-y-2">
          <p>FlowBreak、桌面、设置、电话、短信和相机已自动排除。</p>
          {channel === "play" && <p>Google Play 版无法可靠区分微信聊天和视频号，不会为此阻断整个微信。</p>}
          {channel === "domestic" && <p>国内版开启「无障碍强阻断」后可尝试识别微信视频号。该实验能力尚未经真机专项验证，效果受系统和微信版本影响。</p>}
        </div>
      </div>
      <div
        className="app-fixed-bottom fixed left-0 right-0 bottom-0 px-4 py-3 bg-white border-t border-gray-200 z-20"
        style={{ paddingBottom: "max(.75rem, env(safe-area-inset-bottom))" }}
      >
        {error && <p role="alert" className="text-error text-[14px] mb-2 rounded-xl bg-red-50 px-3 py-2 max-h-[22dvh] overflow-y-auto">{error}</p>}
        <button
          onClick={save}
          disabled={
            selected.length === 0 || loading || loadFailed || saving || apps.length === 0
          }
          className="btn-primary w-full disabled:opacity-50"
        >
          {saving ? "正在保存..." : "保存更改"}
          {selected.length > 0 && !saving && <span aria-hidden="true" className="ml-2 text-white/85">· {selected.length}</span>}
        </button>
      </div>
    </div>
  );
}
