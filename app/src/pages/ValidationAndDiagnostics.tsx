import { useCallback, useEffect, useRef, useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { ArrowLeft, CheckCircle2, ChevronDown, Download, Heart, Info, RefreshCw, ShieldCheck, TriangleAlert } from 'lucide-react';
import { useNavigate } from 'react-router';
import { NativeFlow } from '../backend/nativeFlow';
import { nativeRead } from '../backend/nativeRead';
import { getReflectionCounts, getWeekStats } from '../backend/storage';
import { UNSUPPORTED_DEVICE_DETAIL, UNSUPPORTED_DEVICE_MESSAGE } from '../utils/backgroundStability';
import { timingCheck } from '../utils/timingCheck';
import LocalBreakLink from '../components/LocalBreakLink';

type ValidationSummary = Awaited<ReturnType<typeof NativeFlow.getValidationSummary>>;
type Diagnostics = Awaited<ReturnType<typeof NativeFlow.getDiagnostics>>;

function formatSeconds(seconds: number) {
  return seconds < 60 ? `${seconds} 秒` : `${Math.floor(seconds / 60)} 分钟`;
}

function formatTime(timestamp: number) {
  return timestamp > 0 ? new Date(timestamp).toLocaleString('zh-CN') : '暂无记录';
}

export default function ValidationAndDiagnostics() {
  const navigate = useNavigate();
  const isNative = Capacitor.isNativePlatform();
  const [summary, setSummary] = useState<ValidationSummary | null>(null);
  const [diagnostics, setDiagnostics] = useState<Diagnostics | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [exporting, setExporting] = useState(false);
  const loadingRef = useRef(false);
  const exportingRef = useRef(false);
  const loadVersion = useRef(0);

  const load = useCallback(async () => {
    if (loadingRef.current) return;
    loadingRef.current = true;
    const version = ++loadVersion.current;
    setLoading(true);
    setError('');
    setSummary(null);
    setDiagnostics(null);
    try {
      if (isNative) {
        // These are independent: one failed read must not hide the other result.
        const [validation, runtime] = await Promise.allSettled([
          nativeRead(NativeFlow.getValidationSummary({ days: 7 })),
          nativeRead(NativeFlow.getDiagnostics()),
        ]);
        if (version !== loadVersion.current) return;
        if (validation.status === 'fulfilled') setSummary(validation.value);
        if (runtime.status === 'fulfilled') setDiagnostics(runtime.value);
        if (validation.status === 'rejected' || runtime.status === 'rejected') {
          setError('部分数据暂时无法读取，未读取的项目不会显示为正常或零记录。请刷新重试。');
        }
      } else {
        const week = getWeekStats();
        setSummary({
          days: 7,
          restCount: week.reduce((sum, day) => sum + day.restCount, 0),
          outcomeCount: 0,
          successfulPullbackCount: 0,
          postRestReturnCount: 0,
          postRestTargetSeconds: 0,
          ...getReflectionCounts(7),
        });
      }
    } catch {
      if (version === loadVersion.current) setError('暂时无法读取本地数据，请刷新重试。');
    } finally {
      if (version === loadVersion.current) {
        loadingRef.current = false;
        setLoading(false);
      }
    }
  }, [isNative]);

  useEffect(() => {
    const refresh = () => {
      if (!isNative || document.visibilityState === 'hidden') return;
      // A result requested before the app was hidden belongs to an older snapshot.
      loadingRef.current = false;
      void load();
    };
    void load();
    document.addEventListener('visibilitychange', refresh);
    return () => {
      document.removeEventListener('visibilitychange', refresh);
      loadVersion.current += 1;
      loadingRef.current = false;
    };
  }, [isNative, load]);

  const exportDiagnostics = async () => {
    if (exportingRef.current || !diagnostics) return;
    exportingRef.current = true;
    setExporting(true);
    setError('');
    try {
      await NativeFlow.shareDiagnostics();
    } catch {
      setError('诊断导出失败，请稍后重试。');
    } finally {
      exportingRef.current = false;
      setExporting(false);
    }
  };

  const successRate = summary && summary.outcomeCount > 0
    ? Math.round(summary.successfulPullbackCount * 100 / summary.outcomeCount)
    : null;
  const permissionReady = !!diagnostics && diagnostics.permissions.hasUsageStats && diagnostics.permissions.hasOverlay;
  const supported = diagnostics?.protectionRuntimeAvailable === true && !diagnostics.permissions.unsupportedDevice;
  const monitorThreadHealthy = diagnostics?.runtimeTracking.monitorThreadAlive === true && diagnostics.runtimeTracking.monitorLooperIsMain === false;
  const unavailable = loading ? '读取中' : '暂不可用';
  const metricValue = (value: number | undefined, nativeOnly = false) => loading ? '—' : !summary || (nativeOnly && !isNative) ? '—' : value;
  // Manual rest still needs a live service while everyday protection is paused.
  const restPending = diagnostics?.state === 'RESTING' || diagnostics?.persistedBlockState === 'RESTING'
    || diagnostics?.persistedRestSessionPresent === true;
  const setupPending = diagnostics?.targetCount === 0 || diagnostics?.monitoringConfigured === false;
  const awaitingStart = diagnostics?.protectionRuntimeAvailable && diagnostics.targetCount > 0
    && !diagnostics.monitoringConfigured && !diagnostics.monitoringEnabled;
  const showRuntime = diagnostics && supported && (restPending || diagnostics.serviceAlive
    || diagnostics.runtimeTracking.monitorThreadAlive || !!diagnostics.protectionIntegrityFailureReason
    || (diagnostics.protectionRuntimeAvailable && !setupPending && diagnostics.monitoringEnabled !== false));
  let serviceNote = '';
  if (diagnostics && supported && !diagnostics.protectionIntegrityFailureReason) {
    if (restPending) serviceNote = diagnostics.serviceAlive ? '正在核对休息' : '休息状态待确认';
    else if (awaitingStart) serviceNote = permissionReady
      ? '已选受限应用，请回首页开启保护。' : '已选受限应用，请回首页补齐权限。';
    else if (setupPending) serviceNote = '尚未设置保护';
    else if (diagnostics.monitoringEnabled === false) serviceNote = '日常保护已暂停';
  }
  const check = diagnostics ? timingCheck(diagnostics) : null;
  const diagnosticRows = diagnostics ? [
    ...(showRuntime ? [
      { label: '保护服务', good: diagnostics.serviceAlive, detail: diagnostics.serviceAlive
        ? '检测到服务心跳' : diagnostics.heartbeatFresh ? '有心跳，运行异常' : '未检测到心跳' },
      { label: '监控线程', good: monitorThreadHealthy, detail: monitorThreadHealthy ? '独立线程运行中' : '线程状态需检查' },
    ] : []),
    { label: '拦截能力', good: supported, detail: supported ? '设备支持运行' : '设备暂不支持' },
    ...(supported ? [
      { label: '监控配置', good: diagnostics.monitoringConfigured,
        detail: diagnostics.monitoringConfigured ? '已配置'
          : awaitingStart ? (permissionReady ? '待开启' : '待授权') : '未配置' },
      { label: '关键权限', good: permissionReady, detail: permissionReady ? '已具备' : '需要检查' },
    ] : []),
    { label: '本地数据库', good: diagnostics.databaseSchemaCurrent, detail: `Room v${diagnostics.databaseVersion} · ${diagnostics.databaseSchemaCurrent ? '正常' : '需检查'}` },
    { label: '受限应用', good: diagnostics.targetCount > 0, detail: `${diagnostics.targetCount} 个` },
  ] : [];

  return (
    <div className="flex flex-col pb-12 px-4 min-[360px]:px-5 pt-5 full-screen sm:px-8" data-testid="validation-page" aria-busy={loading}>
      <header className="flex items-center gap-3 mb-5">
        <button onClick={() => navigate('/profile')} data-page-back aria-label="返回个人中心" className="w-11 h-11 shrink-0 rounded-full card flex items-center justify-center text-gray-700"><ArrowLeft size={20} /></button>
        <div className="flex-1 min-w-0"><h1 className="text-[clamp(20px,6vw,24px)] font-bold tracking-tight">效果与运行诊断</h1></div>
        <button data-testid="validation-refresh" aria-label={loading ? '正在刷新诊断' : '刷新诊断'} disabled={loading || exporting} onClick={() => void load()} className="w-11 h-11 shrink-0 rounded-full card flex items-center justify-center text-gray-700 disabled:opacity-50"><RefreshCw size={18} className={loading ? 'animate-spin' : ''} /></button>
      </header>

      {error ? <div role="alert" className="mb-5 rounded-2xl border border-error/20 bg-error/5 p-4 text-[13px] text-error leading-relaxed">{error}</div> : null}
      {!isNative ? <div className="mb-5 rounded-2xl border border-secondary/15 bg-secondary/5 p-4 flex gap-3"><Info size={19} className="text-secondary shrink-0 mt-0.5" /><p className="text-[13px] text-gray-700 leading-relaxed">网页预览只显示本地休息和反馈。请在 Android 上查看保护效果与运行状态。</p></div> : null}

      <section className="rounded-[24px] px-5 pt-5 pb-3 mb-4 bg-primary-dark text-white relative overflow-hidden" aria-labelledby="pullback-heading">
        <div aria-hidden="true" className="absolute -right-12 -top-12 w-48 h-48 rounded-full border-[28px] border-white/5" />
        <p id="pullback-heading" className="text-[14px] text-white/85">近 7 天 · 休息后停止刷屏的比例</p>
        <p className="text-[32px] font-semibold tracking-tight mt-2 leading-tight" data-testid="pullback-rate">{loading ? '—' : !summary ? '暂不可用' : !isNative ? '设备端查看' : successRate === null ? '待积累' : `${successRate}%`}</p>
        {isNative && summary && <p className="text-[14px] text-white/90 mt-2 leading-relaxed">
          {summary.outcomeCount === 0 ? '暂无观察结果。保护开启时，完成引导后最多观察 10 分钟，不会额外延长使用时间。'
            : `已有 ${summary.outcomeCount} 次观察结果，其中 ${summary.successfulPullbackCount} 次停止刷屏。`}
        </p>}
        <details className="mt-3 border-t border-white/20 pt-1">
          <summary className="min-h-11 text-[13px] text-white/85 cursor-pointer flex items-center justify-between gap-3">这个比例怎么计算<ChevronDown size={15} aria-hidden="true" /></summary>
          <p className="text-[13px] text-white/85 leading-relaxed mt-2">休息后有完整记录的 10 分钟内没有打开受限应用，或再次打开后离开所有受限应用满 30 秒，计为一次成功。比例和再次使用时长只统计已结束的观察。</p>
        </details>
      </section>

      <div className={`card grid gap-y-4 p-4 mb-4 ${isNative ? 'grid-cols-2' : 'grid-cols-1'}`}>
        {[
          { label: '完成休息', value: metricValue(summary?.restCount), suffix: '次' },
          { label: '已结束观察', value: metricValue(summary?.outcomeCount, true), suffix: '次' },
          { label: '休息后再次打开', value: metricValue(summary?.postRestReturnCount, true), suffix: '次' },
          { label: '再次使用时长', value: !loading && summary && isNative && summary.outcomeCount > 0 ? formatSeconds(summary.postRestTargetSeconds) : '—', suffix: '' },
        ].filter((_, index) => isNative || index === 0).map(({ label, value, suffix }) => <div key={label} className={isNative ? 'px-1' : 'flex px-1 items-center justify-between gap-2'}><p className="text-[13px] text-gray-600">{isNative ? label : '近 7 天完成休息'}</p><p className="text-[21px] font-semibold tabular-nums mt-1">{value}<span className="text-[13px] font-normal text-gray-600 ml-1">{value === '—' ? '' : suffix}</span></p></div>)}
      </div>

      <section className="card p-5 mb-7" aria-labelledby="reflection-heading">
        <div className="flex items-center gap-2.5"><Heart size={18} className="text-primary" /><h2 id="reflection-heading" className="text-[15px] font-bold">最近 7 天的反馈</h2></div>
        <p className="text-[14px] text-gray-600 mt-2 leading-relaxed">按天统计，未反馈的日期不计入。</p>
        <div className="grid grid-cols-3 gap-1.5 mt-3 text-center text-[13px]">
          <span className="rounded-xl bg-primary/8 text-primary px-1 py-2">有帮助<span className="block mt-1 text-[15px] font-semibold">{metricValue(summary?.helpedDays)} 天</span></span>
          <span className="rounded-xl bg-gray-100 text-gray-700 px-1 py-2">一般<span className="block mt-1 text-[15px] font-semibold">{metricValue(summary?.neutralDays)} 天</span></span>
          <span className="rounded-xl bg-accent/10 text-gray-700 px-1 py-2">没帮助<span className="block mt-1 text-[15px] font-semibold">{metricValue(summary?.notHelpedDays)} 天</span></span>
        </div>
      </section>

      <div className="mb-3 px-1"><h2 className="text-[17px] font-bold">运行诊断</h2><p className="text-[13px] text-gray-600 mt-1">本次读取的状态，不显示所选应用名称。</p></div>
      {check && <section className={`card p-4 mb-3 border ${check.warning ? 'border-accent/30' : 'border-primary/10'}`} aria-labelledby="timing-check">
        <div className="flex gap-2 items-center">
          {check.warning ? <TriangleAlert className="shrink-0 text-accent" size={19} aria-hidden="true" />
            : <Heart className="shrink-0 text-primary" size={19} aria-hidden="true" />}
          <h3 id="timing-check" className="text-[16px] font-bold">{check.title}</h3>
        </div>
        <p className="mt-2 text-[14px] leading-6 text-gray-600">{check.detail}</p>
        <div className="flex flex-wrap justify-between gap-x-4 mt-1 -mb-2 text-primary font-semibold text-[14px]">
          <button type="button" onClick={() => void load()} className="min-h-11" disabled={loading || exporting}>重新检查</button>
          {check.action && <button type="button" className="min-h-11" onClick={() => navigate(check.action!.path)}>{check.action.label}</button>}
        </div>
      </section>}
      {isNative && <LocalBreakLink />}
      {diagnostics ? (
        <div className="card overflow-hidden mb-4">
          {serviceNote && <div role="status" className="flex items-center gap-3 bg-secondary/8 px-4 py-3.5 text-[14px] text-secondary font-medium">
            <Info size={18} className="shrink-0" aria-hidden="true" />
            {serviceNote}
          </div>}
          {diagnosticRows.map(({ label, good, detail }) => (
            <div key={label} className="flex flex-wrap items-center gap-x-2 gap-y-1 px-4 py-3.5 border-b border-gray-200/60 last:border-0">
              {good ? <CheckCircle2 size={18} className="text-primary shrink-0" aria-hidden="true" /> : <TriangleAlert size={18} className="text-accent shrink-0" aria-hidden="true" />}
              <span className="text-[14px] font-medium flex-1 whitespace-nowrap">{label}</span><span className="text-[13px] text-gray-600 text-right ml-auto">{detail}</span>
            </div>
          ))}
          {showRuntime && <p className="px-4 py-3 text-[13px] text-gray-600">最近心跳：{formatTime(diagnostics.serviceHeartbeatAt)}</p>}
        </div>
      ) : <div className="card p-5 mb-4"><div className="w-11 h-11 rounded-2xl bg-secondary/8 text-secondary flex items-center justify-center mb-3"><ShieldCheck size={22} /></div><h3 className="text-[15px] font-semibold">{isNative ? `运行诊断${unavailable}` : '原生诊断仅在 Android 提供'}</h3><p className="text-[14px] text-gray-600 leading-relaxed mt-2">{isNative ? loading ? '正在读取保护服务、关键权限和本地数据库状态。' : '未取得设备状态，请点击右上角刷新。' : '在手机上可查看保护服务、关键权限和最近心跳。'}</p></div>}

      {diagnostics && !supported ? <div role="status" className="mb-4 rounded-2xl bg-secondary/5 p-4 text-[14px] text-secondary"><p className="font-semibold">{UNSUPPORTED_DEVICE_MESSAGE}</p><p className="mt-2 leading-relaxed">{UNSUPPORTED_DEVICE_DETAIL}</p></div> : null}

      <section className="rounded-2xl bg-gray-100/80 p-4 mb-5" aria-labelledby="export-privacy">
        <h3 id="export-privacy" className="flex items-center gap-2 text-[14px] font-semibold mb-2"><ShieldCheck size={17} className="text-primary" />导出前请确认</h3>
        <p className="text-[13px] text-gray-600 leading-relaxed">脱敏诊断包含版本、渠道、FlowBreak 自身包名、设备厂商与支持状态、权限/保护状态、记录数量和导出时间。不含姓名、所选目标包名、视频号派生标记及时间戳、逐条运行追踪或具体使用时间线。请只发给可信的接收人。</p>
      </section>
      <button data-testid="export-diagnostics" disabled={exporting || loading || !diagnostics} onClick={() => void exportDiagnostics()} className="btn-primary w-full flex items-center justify-center gap-2 disabled:opacity-50"><Download size={18} />{exporting ? '正在导出...' : '导出脱敏诊断'}</button>
      {!isNative ? <p className="text-[13px] text-gray-600 text-center mt-3">请在 Android 设备上读取并导出真实诊断。</p> : null}
    </div>
  );
}
