import { useCallback, useEffect, useRef, useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { ArrowLeft, Archive, ArrowUpRight, Check, ChevronDown, Download, FileWarning, HardDrive, LockKeyhole, RefreshCw, ShieldCheck, Trash2 } from 'lucide-react';
import { useNavigate } from 'react-router';
import { NativeFlow } from '../backend/nativeFlow';
import { nativeRead } from '../backend/nativeRead';
import * as storage from '../backend/storage';
import SupportContact from '../components/SupportContact';

type CrashLog = { filename: string; timestamp: number; content: string };
type BuildInfo = Awaited<ReturnType<typeof NativeFlow.getBuildInfo>>;

const privacyPromises = [
  { icon: HardDrive, title: '产品数据保存在本机', detail: '设置、应用选择、使用时长、提醒后离开和休息记录保存在本机。Android 版不申请联网权限。「更多功能与备份」可查看系统记在本应用名下的流量。确认打开扩展功能后会加载系统网页内核，系统可能下载资源并计入应用流量。自动提醒的计时只在内存中处理，所选应用和限额留在本机。主动分享文件或发送邮件时，内容由你选择的其他应用处理。' },
  { icon: LockKeyhole, title: '不用账号，也没有广告', detail: '无需注册。应用没有接入第三方广告或统计服务。' },
  { icon: ShieldCheck, title: '权限有明确的边界', detail: '使用情况访问在本机识别前台应用并计时，不读取页面文字。国内版可选无障碍服务会处理窗口事件中的应用包名及必要的窗口类名。遇到微信时还会在本机保存“是否为视频号页面”的判断值和检测时间，不保存页面文字、聊天或输入内容。Google Play 版不含该服务。' },
];

export default function PrivacyAndData() {
  const navigate = useNavigate();
  const isNative = Capacitor.isNativePlatform();
  const [build, setBuild] = useState<BuildInfo | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [busyAction, setBusyAction] = useState<'export' | 'clear' | ''>('');
  const actionInFlight = useRef(false);
  const clearTriggerRef = useRef<HTMLButtonElement>(null);
  const keepDataRef = useRef<HTMLButtonElement>(null);
  const confirmationWasOpen = useRef(false);
  const [error, setError] = useState('');
  const [crashLogs, setCrashLogs] = useState<CrashLog[]>([]);
  const [crashStatus, setCrashStatus] = useState<'loading' | 'ready' | 'error'>('loading');
  const [expandedCrash, setExpandedCrash] = useState<string | null>(null);
  const [crashBusy, setCrashBusy] = useState(false);
  const [confirmLogs, setConfirmLogs] = useState(false);
  const [crashError, setCrashError] = useState('');

  const refreshCrashLogs = useCallback(async () => {
    if (!isNative) return;
    setCrashStatus('loading');
    try {
      const result = await nativeRead(NativeFlow.getCrashLogs());
      setCrashLogs(result.logs);
      setCrashStatus('ready');
    } catch {
      setCrashStatus('error');
    }
  }, [isNative]);

  useEffect(() => {
    if (!isNative) return;
    let active = true;
    nativeRead(NativeFlow.getBuildInfo()).then(info => { if (active) setBuild(info); }).catch(() => {});
    void refreshCrashLogs();
    return () => { active = false; };
  }, [isNative, refreshCrashLogs]);

  useEffect(() => {
    // The inline confirmation replaces its trigger. Move focus to the safe
    // choice after that render, and restore it when cancellation or a failed
    // clear brings the trigger back. Do not steal focus on initial page load.
    if (confirming) keepDataRef.current?.focus();
    else if (confirmationWasOpen.current) clearTriggerRef.current?.focus();
    confirmationWasOpen.current = confirming;
  }, [confirming]);

  const clearCrashLogs = async () => {
    if (crashBusy || !confirmLogs) return;
    setCrashBusy(true);
    setCrashError('');
    try {
      await NativeFlow.clearCrashLogs();
      setCrashLogs([]);
      setExpandedCrash(null);
      setCrashStatus('ready');
      setConfirmLogs(false);
    } catch {
      setCrashError('清除崩溃日志失败，请重试。');
    } finally {
      setCrashBusy(false);
    }
  };

  const exportData = async () => {
    if (actionInFlight.current) return;
    actionInFlight.current = true;
    setBusyAction('export');
    setError('');
    try {
      if (isNative) {
        await NativeFlow.shareLocalData({ uiData: storage.exportLegacyPayload() });
      } else {
        const json = JSON.stringify(storage.exportLegacyPayload(), null, 2);
        const url = URL.createObjectURL(new Blob([json], { type: 'application/json' }));
        const anchor = document.createElement('a');
        anchor.href = url;
        anchor.download = `flowbreak-export-${new Date().toISOString().slice(0, 10)}.json`;
        anchor.click();
        URL.revokeObjectURL(url);
      }
    } catch {
      setError('数据导出失败，请重试。');
    } finally {
      actionInFlight.current = false;
      setBusyAction('');
    }
  };

  const clearData = async () => {
    if (actionInFlight.current) return;
    if (!confirming) {
      setConfirming(true);
      setError('');
      return;
    }
    actionInFlight.current = true;
    setBusyAction('clear');
    setError('');
    try {
      if (isNative) await NativeFlow.clearLocalData();
      storage.clearAllLocalData();
      window.location.replace('/onboarding');
    } catch {
      setError('本地数据清除失败，界面缓存未清除。请稍后重试。');
      setConfirming(false);
      actionInFlight.current = false;
      setBusyAction('');
    }
  };

  return (
    <div className="full-screen px-4 min-[360px]:px-5 pt-5 pb-10 sm:px-8" data-testid="privacy-page">
      <header className="flex items-center gap-3 mb-5">
        <button onClick={() => (window.history.length > 1 ? navigate(-1) : navigate('/profile'))}
          data-page-back aria-label="返回" className="w-11 h-11 shrink-0 rounded-full card grid place-items-center text-gray-700">
          <ArrowLeft size={20} />
        </button>
        <h1 className="text-[24px] font-bold tracking-tight">隐私与本地数据</h1>
      </header>

      <section aria-label="隐私说明" className="card mb-4 px-4 min-[360px]:px-5 divide-y divide-gray-100">
        {privacyPromises.map(({ icon: Icon, title, detail }, index) => (
          <details key={title} open={index === 0} className="group">
            <summary className="flex min-h-16 items-center gap-3 list-none cursor-pointer py-3">
              <span className="w-9 h-9 rounded-xl bg-primary/10 text-primary grid place-items-center shrink-0"><Icon size={19} aria-hidden="true" /></span>
              <span className="text-[15px] font-semibold flex-1">{title}</span>
              <ChevronDown size={18} className="text-gray-500 transition-transform group-open:rotate-180" aria-hidden="true" />
            </summary>
            <p className="text-[14px] text-gray-600 leading-6 pb-4">{detail}</p>
          </details>
        ))}
      </section>

      <section aria-labelledby="local-data" className="card p-4 min-[360px]:p-5 mb-4">
        <h2 id="local-data" className="text-[17px] font-bold">导出与清除</h2>
        <p className="text-[14px] text-gray-600 mt-2 leading-6">完整导出可能包含昵称、应用选择与使用明细。请妥善保管，只分享给可信任的人。</p>
        {isNative && (
          <button onClick={() => navigate('/backup')} disabled={confirming || busyAction !== ''} className="w-full flex items-center gap-3 py-4 text-left border-b border-gray-200 disabled:opacity-50">
            <span className="w-10 h-10 rounded-xl bg-primary/10 text-primary grid place-items-center shrink-0"><Archive size={19} aria-hidden="true" /></span>
            <span className="flex-1"><span className="block text-[15px] font-semibold">备份与恢复</span><span className="block text-[13px] text-gray-600 mt-0.5">保存一份备份，或在换机后恢复</span></span>
            <ArrowUpRight size={17} className="text-gray-500" aria-hidden="true" />
          </button>
        )}
        <details className="mb-2">
          <summary className="min-h-11 py-3 text-[14px] text-primary font-semibold cursor-pointer">和脱敏诊断有什么区别？</summary>
          <p className="text-[14px] text-gray-600 leading-6">脱敏诊断只包含版本、渠道、FlowBreak 自身包名、设备厂商/支持状态、权限与保护状态、记录数量和导出时间，不含目标应用包名或逐条使用时间线。它仍会暴露设备环境信息。分享前请确认接收方。</p>
        </details>
        <button onClick={() => void exportData()} disabled={confirming || busyAction !== ''} className="w-full flex items-center gap-3 py-4 text-left border-b border-gray-200 disabled:opacity-50">
          <span className="w-10 h-10 rounded-xl bg-secondary/8 text-secondary flex items-center justify-center shrink-0"><Download size={19} /></span>
          <span className="flex-1"><span className="block text-[15px] font-semibold">{busyAction === 'export' ? '正在准备导出...' : '导出 JSON 数据'}</span><span className="block text-[13px] text-gray-600 mt-0.5">分享完整记录，包含运行明细</span></span>
          <ArrowUpRight size={17} className="text-gray-500" aria-hidden="true" />
        </button>
        {!confirming ? (
          <button ref={clearTriggerRef} onClick={() => void clearData()} disabled={busyAction !== ''} className="w-full flex items-center gap-3 pt-4 pb-1 text-left disabled:opacity-50">
            <span className="w-10 h-10 rounded-xl bg-error/8 text-error flex items-center justify-center shrink-0"><Trash2 size={19} /></span>
            <span><span className="block text-[15px] font-semibold text-error">清除全部本地数据</span><span className="block text-[13px] text-gray-600 mt-0.5">停止保护并重新开始设置</span></span>
          </button>
        ) : (
          <div className="mt-4 rounded-2xl border border-error/20 bg-error/5 p-4" role="group" aria-labelledby="clear-data-title" aria-describedby="clear-data-description">
            <h3 id="clear-data-title" className="text-[15px] font-semibold text-error">确定要清除全部数据吗？</h3>
            <p id="clear-data-description" className="mt-2 text-[14px] text-gray-700 leading-relaxed">保护会停止，设置、使用记录、休息与进度将被永久删除，无法撤销。建议先导出需要保留的数据。</p>
            <div className="grid gap-2 mt-4">
              <button data-modal-back ref={keepDataRef} onClick={() => setConfirming(false)} disabled={busyAction !== ''} className="flex-1 min-h-11 rounded-xl border border-gray-300 px-3 text-[14px] font-semibold bg-white disabled:opacity-50">保留数据</button>
              <button onClick={() => void clearData()} disabled={busyAction !== ''} className="flex-1 min-h-11 rounded-xl bg-error text-white px-3 text-[14px] font-semibold disabled:opacity-50">{busyAction === 'clear' ? '正在清除...' : '永久清除并重新设置'}</button>
            </div>
          </div>
        )}
        <p className="text-[13px] text-gray-600 mt-4 leading-relaxed">卸载应用也会删除 FlowBreak 在本机保存的数据。</p>
      </section>
      {error ? <p role="alert" className="rounded-xl border border-error/20 bg-error/5 p-4 text-[13px] text-error mb-6">{error}</p> : null}

      {isNative ? (
        <section className="card p-4 min-[360px]:p-5 mb-4" aria-labelledby="crash-log-title">
          <div className="flex items-center justify-between gap-3 mb-3">
            <h2 id="crash-log-title" className="text-[16px] font-bold">本地崩溃日志</h2>
            {crashStatus === 'ready' && crashLogs.length > 0 && !confirmLogs && (
            <button onClick={() => { setConfirmLogs(true); setCrashError(''); }} className="min-h-11 text-[14px] text-error">
              清除日志
            </button>
          )}
          </div>
          {confirmLogs && <div role="group" aria-label="确认清除日志" className="p-3 bg-gray-50 rounded-xl mb-3">
            <p className="text-[14px] text-gray-700">删除全部崩溃日志后无法恢复，使用记录不受影响。</p>
            <div className="flex gap-3 mt-2">
              <button data-modal-back className="flex-1 min-h-11 bg-white rounded-xl" disabled={crashBusy} onClick={() => setConfirmLogs(false)}>保留日志</button>
              <button className="flex-1 min-h-11 text-error font-semibold" disabled={crashBusy} onClick={() => void clearCrashLogs()}>{crashBusy ? '清除中...' : '确认删除日志'}</button>
            </div>
            {crashError && <p role="alert" className="text-error text-[14px]">{crashError}</p>}
          </div>}
          {crashStatus === 'loading' ? <p role="status" className="text-[14px] text-gray-600">正在读取本机日志...</p> : crashStatus === 'error' ? (
            <div className="rounded-xl bg-gray-50 p-4"><p role="status" className="text-[14px] text-gray-700">暂时无法读取崩溃日志，不能据此判断运行状态。</p><button onClick={() => void refreshCrashLogs()} className="mt-2 min-h-11 text-primary font-semibold text-[14px] flex items-center gap-2"><RefreshCw size={15} />重新读取</button></div>
          ) : crashLogs.length === 0 ? (
            <div className="flex items-center gap-2 text-[14px] text-gray-600"><Check size={17} className="text-primary shrink-0" /><span>本机暂无已保存的崩溃记录。</span></div>
          ) : (
            <div className="space-y-2">{crashLogs.map((log, index) => (
              <div key={log.filename} className="border border-gray-200 rounded-xl overflow-hidden">
                <button onClick={() => setExpandedCrash(expandedCrash === log.filename ? null : log.filename)} aria-expanded={expandedCrash === log.filename} aria-controls={`crash-log-${index}`} className="w-full min-h-12 flex items-center gap-2 px-3 py-3 text-left bg-gray-50">
                  <FileWarning size={16} className="text-error shrink-0" /><span className="text-[13px] font-medium flex-1 truncate">{log.filename}</span><ChevronDown size={16} className={`shrink-0 transition-transform ${expandedCrash === log.filename ? 'rotate-180' : ''}`} />
                </button>
                {expandedCrash === log.filename ? <pre id={`crash-log-${index}`} tabIndex={0} className="text-[13px] text-gray-700 p-3 overflow-auto max-h-56 bg-gray-50 leading-relaxed">{log.content}</pre> : null}
              </div>
            ))}</div>
          )}
        </section>
      ) : null}

      <SupportContact />
      <section className="card p-5" aria-labelledby="about-flowbreak">
        <h2 id="about-flowbreak" className="text-[16px] font-bold mb-3">关于 FlowBreak</h2>
        <div className="rounded-xl bg-gray-50 p-3">
          <p className="text-[14px] text-gray-700">{isNative ? build ? `版本 ${build.versionName} · 渠道 ${build.channel}` : '版本信息暂不可用' : 'Web 界面预览 · Android 原生保护仅在设备上提供'}</p>
          {build ? <p className="text-[13px] text-gray-600 mt-1 break-all">{build.packageName}</p> : null}
        </div>
        <h3 className="text-[15px] font-semibold mt-5 mb-2">感谢开源社区</h3>
        <p className="text-[14px] text-gray-600 leading-relaxed">Capacitor、React、Room、AndroidX、Framer Motion、Lucide、Recharts 和 Zustand 按各自许可使用。完整清单随项目 THIRD_PARTY_NOTICES.md 提供。</p>
      </section>
    </div>
  );
}
