import { ArrowLeft, ArrowRight, ChevronDown } from 'lucide-react';
import { useNavigate, useLocation } from 'react-router';
import { Capacitor } from '@capacitor/core';
import Landscape from '../components/Landscape';
import SupportContact from '../components/SupportContact';

const questions = [
  ['只提醒和拦截有什么不同？', '只提醒需要使用情况访问和通知权限。到限额发一次通知，不用悬浮窗，不会拦截或计入保护统计。离开 30 秒、锁屏或重启后重新计时。回到首页暂停后可切换模式，两份名单各自保存。'],
  ['切换应用后，为什么时间还在累计？', '所有受限应用共用一次连续计时。未被阻断时，离开所有受限应用或熄屏满 30 秒会重置连续计时。已经被阻断时，离开或锁屏不能解锁。'],
  ['到达限额就会马上阻断吗？', '达到连续限额的 80% 时轻提醒，100% 时再提醒，120% 时才阻断。比如限额 25 分钟，对应 20、25、30 分钟。停在全屏阻断页时不继续累计。首页的每日目标只作参考。'],
  ['为什么休息中断了？', '从开始到确认完成前打开受限应用，累计使用满 5 秒会取消本次休息。分几次打开也会累计。休息开始时选定的应用在这次休息内持续生效，暂停保护不会取消这项检查。'],
  ['倒计时结束了，为什么还没解锁？', '在休息页等设备确认计时结束，再点「完成休息」。如果界面提示核验中，请检查使用情况访问权限和系统时间。提前退出不会增加访问时间，已有窗口仍按原时间结束。'],
  ['紧急使用和休息有什么区别？', '完成休息后有 10 分钟访问窗口。开启紧急使用后，每天可长按 10 秒获得一次 5 分钟窗口。窗口结束后重新计算连续使用时间。'],
  ['提醒延迟或保护停止，怎么处理？', '先去首页查看保护状态。缺少权限时点「去授权」，服务未运行时点「恢复保护」。如果仍有延迟，检查电池优化和厂商后台设置，再查看运行诊断。'],
  ['我的设备支持吗？', 'vivo / iQOO 暂不支持自动拦截，可从首页试用自动提醒，后台受限时可能延迟。独立计时和后台检查无需授权。小米和红米做过部分实测，休息中断仍有待验证的情况。其他品牌尚未逐机型验证。国内版强阻断及微信视频号识别为实验功能。'],
  ['独立计时和休息模式有什么区别？', '首次打开或从「我的 → 独立计时与后台检查」进入。它只显示倒计时，锁屏也能计时，不发通知、不记积分、不改变已有保护和访问窗口。开启保护后要解除阻断，请在休息模式完成核验。'],
  ['为什么系统显示有流量？', '应用不申请联网权限。首页、选应用、设置、自动提醒、引导休息和本机记录均不加载网页内核。「更多功能与备份」可查看系统记在本应用名下的收发量。继续打开扩展功能后，系统可能下载资源，曾记录约 3 MB。离线使用后重新联网也可能发生。'],
  ['数据会上传吗？能换手机吗？', '使用记录留在本机，无需账号。换机前到「隐私与数据 → 备份与恢复」保存文件，转到新手机后从引导页选择恢复。仅限 Android 版，没有自动云同步。文件未加密，请妥善保管。'],
] as const;

export default function Help() {
  const navigate = useNavigate();
  const fromPermissions = useLocation().state?.fromPermissions === true;
  return (
    <div className="full-screen px-4 min-[360px]:px-5 pt-5 pb-10 sm:px-8">
      <header className="flex items-center gap-3 mb-5">
        <button type="button" data-page-back aria-label={fromPermissions ? '返回权限页' : '返回我的'} onClick={() => fromPermissions ? navigate(-1) : navigate('/profile')} className="w-11 h-11 rounded-full card grid place-items-center">
          <ArrowLeft size={20} aria-hidden="true" />
        </button>
        <h1 className="text-[24px] font-bold tracking-tight">使用指南</h1>
      </header>
      {!fromPermissions && <section className="card mb-4 overflow-hidden">
        <div className="h-28"><Landscape theme={1} /></div>
        <div className="p-4 min-[360px]:p-5">
          <h2 className="text-[18px] font-semibold">第一次使用</h2>
          <ol className="mt-3 space-y-3 text-[14px] leading-6 text-gray-700">
            {['在「受限应用」选出最容易刷过头的应用。', '在「阻断设置」调整连续使用限额和休息时长。', '开启保护，回到首页确认设备显示「已开启」。'].map((step, index) => (
              <li key={step} className="flex items-start gap-2.5">
                <span className="grid place-items-center w-6 h-6 bg-primary/10 shrink-0 text-primary rounded-full font-semibold text-[13px]">{index + 1}</span>
                {step}
              </li>
            ))}
          </ol>
        </div>
      </section>}
      {!Capacitor.isNativePlatform() && <p role="note" className="rounded-2xl bg-secondary/10 p-4 text-[14px] text-gray-700 leading-6 mb-5">网页预览不能识别或阻断手机上其他应用。实际保护需 Android 应用及系统权限。</p>}
      <h2 className="text-[17px] font-bold mb-3">常见问题</h2>
      <div className="card px-4 min-[360px]:px-5 divide-y divide-gray-100 mb-4">
        {questions.map(([question, answer]) => (
          <details key={question} open={fromPermissions && question === '我的设备支持吗？'} className="group">
            <summary className="flex items-center justify-between gap-2 py-4 cursor-pointer text-[15px] font-medium leading-relaxed">
              {question}<ChevronDown size={17} className="shrink-0 text-gray-500 group-open:rotate-180" aria-hidden="true" />
            </summary>
            <p className="text-[14px] text-gray-600 leading-6 pb-4">{answer}</p>
          </details>
        ))}
      </div>
      <p className="text-[13px] text-gray-500 leading-6 mb-5">FlowBreak 用于管理使用习惯，不做医疗诊断。</p>
      <SupportContact />
      {!fromPermissions && <button type="button" onClick={() => navigate('/validation')} className="btn-primary w-full flex items-center justify-center gap-3">检查权限与运行状态<ArrowRight size={18} aria-hidden="true" /></button>}
    </div>
  );
}
