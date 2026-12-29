import { ArrowLeft, ArrowRight, ChevronDown } from 'lucide-react';
import { useNavigate, useLocation } from 'react-router';
import { Capacitor } from '@capacitor/core';
import Landscape from '../components/Landscape';
import SupportContact from '../components/SupportContact';

const questions = [
  ['只提醒和拦截有什么不同？', '只提醒需要使用情况访问和通知权限，不用悬浮窗。到点发通知，可直接开始 2 分钟自由休息。通知后离开所选应用满 30 秒，记录完整才算一次「提醒后停下」。它不拦截，也不累计保护用时。两种模式的名单各自保存。'],
  ['切换应用后，为什么时间还在累计？', '所选应用共用一轮计时。暂停访问前，全部离开或锁屏满 30 秒就从零开始。暂停后，标准模式下锁屏或离开满设定的休息时长，记录完整就自动恢复。严格模式需要完成引导并确认。'],
  ['到达限额就会马上阻断吗？', '以 25 分钟为例，20 分钟轻提醒，25 分钟可以选择休息或收尾，30 分钟暂停访问。分别对应限额的 80%、100% 和 120%。收尾不增加时间。全屏暂停时不再累计。'],
  ['「拦截前停下」是怎么算的？', '标准或严格模式下收到提示后，在暂停访问前离开所选应用满 30 秒，或从提示开始并完成引导。同一轮只记一次。记录不全时不推算。这个数字不代表你放下了手机或节省了多少时间。'],
  ['为什么休息中断了？', '从开始到确认完成前打开受限应用，累计使用满 5 秒会取消本次休息。分几次打开也会累计。休息开始时选定的应用在这次休息内持续生效，暂停保护不会取消这项检查。'],
  ['倒计时结束了，为什么还没恢复？', '引导休息结束后，在休息页确认完成。若仍在核验，请检查使用情况访问权限和系统时间。提前退出不会解除暂停。'],
  ['紧急使用和休息有什么区别？', '完成休息后下一轮从零开始。开启紧急使用后，每天可长按 10 秒获得一次 5 分钟访问窗口。窗口结束后重新计时。'],
  ['提醒延迟或保护停止，怎么处理？', '先去首页查看保护状态。缺少权限时点「去授权」，服务未运行时点「恢复保护」。如果仍有延迟，检查电池优化和厂商后台设置，再查看运行诊断。'],
  ['我的设备支持吗？', 'vivo / iQOO 暂不支持自动拦截，可从首页试用自动提醒，后台受限时可能延迟。自由休息和后台检查无需授权。小米和红米做过部分实测，休息中断仍有待验证的情况。其他品牌尚未逐机型验证。国内版强阻断及微信视频号识别为实验功能。'],
  ['自由休息和引导休息有什么区别？', '自由休息无需授权，锁屏也计时。结束时可自己决定是否记录，不改变保护状态、积分或已有访问窗口。引导休息会核验有没有回到所选应用。两种休息都可以看远处、跟随呼吸或松一松肩颈。'],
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
            {['在首页选出容易刷过头的应用。', '选择只提醒、标准或严格，看看每个时间点会发生什么。', '按提示开启需要的权限，再回首页看运行状态。'].map((step, index) => (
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
