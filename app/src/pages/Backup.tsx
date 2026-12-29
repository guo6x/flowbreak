import { useEffect, useRef, useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { Archive, ArrowLeft, CheckCircle2, FolderOpen, LockKeyhole } from 'lucide-react';
import { useNavigate } from 'react-router';
import { NativeFlow, type BackupPreview, type RestoreResult } from '../backend/nativeFlow';
import { acceptRestore } from '../backend/restoreProfile';
import { useStore } from '../hooks/useStore';

export default function Backup() {
  const profile = useStore(s => s.profile);
  const monitoring = useStore(s => s.isMonitoring);
  const [preview, setPreview] = useState<BackupPreview | null>(null);
  const [working, setWorking] = useState('');
  const [success, setSuccess] = useState('');
  const [error, setError] = useState('');
  const [restored, setRestored] = useState(false);
  const [pending, setPending] = useState<RestoreResult | null>(null);
  const previewTitle = useRef<HTMLHeadingElement>(null);
  const choose = useRef<HTMLButtonElement>(null);
  const feedback = useRef<HTMLDivElement>(null);
  const token = useRef('');
  const busy = useRef(false);
  const mounted = useRef(false);
  const navigate = useNavigate();
  const native = Capacitor.isNativePlatform();

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      if (token.current) void NativeFlow.discardBackup({ token: token.current }).catch(() => {});
    };
  }, []);

  useEffect(() => {
    if (working) return;
    if (error || success) feedback.current?.focus();
    else if (preview) previewTitle.current?.focus();
  }, [working, error, success, preview]);

  function discard() {
    if (token.current) void NativeFlow.discardBackup({ token: token.current }).catch(() => {});
    token.current = '';
    setPreview(null);
    setError('');
    requestAnimationFrame(() => choose.current?.focus());
  }

  function back() {
    if (busy.current) return;
    if (preview) return discard();
    if (restored) navigate('/dashboard', { replace: true });
    else if (window.history.length > 1) navigate(-1);
    else navigate(profile.onboardingDone ? '/privacy' : '/onboarding', { replace: true });
  }

  async function run(action: 'save' | 'choose' | 'apply' | 'retry') {
    if (busy.current || !native) return;
    busy.current = true;
    setWorking({ save: '正在保存备份…', choose: '正在选择和检查文件…', apply: '正在合并记录，请勿退出…', retry: '正在同步设置…' }[action]);
    setSuccess('');
    setError('');
    try {
      if (action === 'save') {
        const { name, type, dailyGoal, selectedBackground } = profile;
        const result = await NativeFlow.createBackup({ profile: { name, type, dailyGoal, selectedBackground } });
        if (!result.cancelled) setSuccess('备份已保存。请将文件放在安全的位置。');
      } else if (action === 'choose') {
        const result = await NativeFlow.chooseBackup();
        if ('cancelled' in result) return;
        if (!mounted.current) {
          void NativeFlow.discardBackup({ token: result.token }).catch(() => {});
          return;
        }
        token.current = result.token;
        setPreview(result);
      } else {
        let result = pending;
        if (action === 'apply' && preview) {
          token.current = '';
          result = await NativeFlow.restoreBackup({ token: preview.token });
        }
        if (!result) return;
        try {
          await acceptRestore(result);
        } catch {
          setPending(result);
          throw new Error('记录已合并，个人设置尚待同步。请检查剩余空间，重试同步或重新打开应用。');
        }
        setPending(null);
        setRestored(true);
        setSuccess(result.profile.targetApps.length
          ? '恢复完成，保护尚未开启。请到首页核对应用和权限，再手动开启。'
          : '恢复完成。请先选择受限应用，再开启保护。');
      }
    } catch (cause) {
      setError(cause instanceof Error && cause.message ? cause.message : '操作未完成，请检查文件和本机空间后重试。');
    } finally {
      if (action === 'apply') setPreview(null);
      busy.current = false;
      setWorking('');
    }
  }

  return (
    <main className="full-screen px-4 min-[360px]:px-5 pt-5 pb-10 sm:px-8">
      <header className="flex items-center gap-3 mb-6">
        <button data-page-back aria-label="返回" onClick={back} disabled={!!working}
          className="h-11 w-11 shrink-0 rounded-full grid place-items-center bg-white"><ArrowLeft size={21} /></button>
        <h1 className="page-heading">备份与恢复</h1>
      </header>
      {!native ? <p>请在 Android 应用内使用备份与恢复。</p> : <>
        {working && <p className="card mb-4 p-4 text-primary" role="status">{working}</p>}
        {(error || success) && <div tabIndex={-1} ref={feedback} role={error ? 'alert' : 'status'}
          className={'card p-5 mb-5 text-[15px] leading-6 ' + (error ? 'text-error' : 'text-primary')}>
          {success && <CheckCircle2 className="mb-3" aria-hidden="true" />}
          {error || success}
          {pending && <button className="btn-primary w-full mt-4" disabled={!!working}
            onClick={() => void run('retry')}>重试同步设置</button>}
          {restored && <button className="btn-primary w-full mt-4" onClick={back}>前往首页</button>}
        </div>}
        {!restored && !pending && !preview && <>
          <section className="card p-5 mb-4">
            <FolderOpen className="text-primary mb-4" size={27} aria-hidden="true" />
            <h2 className="text-[19px] font-bold">从文件恢复</h2>
            <p className="text-gray-600 mt-2 mb-4 text-[15px] leading-6">选择备份或以前从 Android 版导出的完整 JSON 文件。你可以先预览，再决定要不要恢复。</p>
            {monitoring ? <>
              <p className="mb-3 text-[14px] text-accent">请先暂停保护，等休息或访问窗口结束后再恢复。</p>
              <button disabled={!!working} className="btn-primary w-full" onClick={() => navigate('/dashboard')}>回首页管理保护</button>
            </> : <button ref={choose} disabled={!!working} className="btn-primary w-full" onClick={() => void run('choose')}>选择备份文件</button>}
          </section>
          {profile.onboardingDone && <section className="card p-5 mb-4">
            <h2 className="text-[17px] font-bold flex items-center gap-2"><Archive className="text-primary" size={20} aria-hidden="true" />保存本机备份</h2>
            <p className="text-gray-600 mt-2 mb-4 text-[15px] leading-6">备份包含个人偏好、应用选择、时长与休息规则、使用与停下记录、休息和积分。不会迁移系统权限、强阻断或临时解锁。</p>
            <button disabled={!!working} className="min-h-12 bg-primary/10 text-primary font-semibold rounded-2xl w-full px-4 py-3" onClick={() => void run('save')}>保存到文件</button>
          </section>}
        </>}
        {preview && <section className="card p-5 mb-4" aria-labelledby="backup-preview">
          <h2 className="text-[19px] font-bold" tabIndex={-1} ref={previewTitle} id="backup-preview">确认恢复内容</h2>
          <p className={'text-[14px] my-3 ' + (preview.checked ? 'text-primary' : 'text-accent')}>
            {preview.channel === 'domestic' ? '国内版' : 'Google Play 版'} · {preview.checked ? '文件校验通过' : '旧版导出，没有完整性校验'}
          </p>
          <dl className="py-2 border-y border-gray-200 text-[15px]">
            {[
              ['可用应用', preview.apps + ' 个'], ['使用记录', preview.usage + ' 条'],
              ['每日汇总', preview.days + ' 天'], ['事件记录', preview.events + ' 条'],
              ['连续使用限额', preview.limitMinutes + ' 分钟'], ['休息时长', preview.restDuration / 60 + ' 分钟'],
            ].map(([title, value]) => <div className="flex gap-2 justify-between py-2" key={title}>
              <dt className="text-gray-600">{title}</dt><dd className="font-semibold">{value}</dd>
            </div>)}
          </dl>
          {preview.skipped > 0 && <p className="text-accent text-[14px] mt-3">将跳过 {preview.skipped} 个本机未安装、受保护或当前版本不支持的应用，保留历史用时。</p>}
          <p className="mt-4 text-[14px] leading-6">将替换个人偏好、应用选择与时长设置。同日同应用用时和各项计数取较大值，不累加。每日感受保留较新的记录。恢复后需手动开启保护，强阻断关闭。</p>
          <button type="button" disabled={!!working} className="min-h-12 w-full text-primary mt-3 font-semibold" onClick={discard}>取消，保留现状</button>
          <button disabled={!!working} className="btn-primary w-full mt-1" onClick={() => void run('apply')}>确认合并并恢复</button>
        </section>}
        {!restored && <p className="flex gap-2 items-start px-2 text-gray-600 text-[13px] leading-6">
          <LockKeyhole className="shrink-0 mt-1" size={15} aria-hidden="true" />
          文件未加密，仅恢复自己保存的文件，最大 4 MiB。选择云盘时，文件将由该服务处理。清除本机数据不会删除已保存的文件。
        </p>}
      </>}
    </main>
  );
}
