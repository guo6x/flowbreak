import type { NativeFlow } from '../backend/nativeFlow';

type Diagnostics = Awaited<ReturnType<typeof NativeFlow.getDiagnostics>>;

type Check = {
  title: string;
  detail: string;
  warning?: boolean;
  action?: { path: string; label: string };
};

const home = { path: '/dashboard', label: '回首页检查保护' };
const permissions = { path: '/permissions', label: '检查权限' };

// This is a point-in-time reading. A heartbeat cannot certify elapsed time
// and a paused manual rest still needs its own verification.
export function timingCheck(d: Diagnostics): Check | null {
  if (!d.protectionRuntimeAvailable || d.permissions.unsupportedDevice) return null;
  const observed = d.timingObservation;
  const rest = d.state === 'RESTING' || d.persistedBlockState === 'RESTING' || d.persistedRestSessionPresent;
  if (d.restCancellationPending) return {
    title: '休息中断，正在保存结果', warning: true,
    detail: '本次不能解锁。请检查剩余空间，稍后重新检查。', action: home,
  };
  if (d.protectionIntegrityFailureReason === 'CHECKPOINT_WRITE_FAILED') return {
    title: '计时记录连续保存失败', warning: true,
    detail: '请先腾出存储空间。应用退出后，最近一段计时可能无法恢复。', action: home,
  };
  if (!rest && (!d.targetCount || !d.monitoringConfigured || !d.monitoringEnabled)) {
    if (d.recentRestInterrupted) return { title: '最近一次休息已中断', detail: '休息期间再次使用了受限应用，本次未解锁。', action: home };
    return null;
  }
  if (!d.permissions.hasUsageStats || ((!rest || d.monitoringEnabled) && !d.permissions.hasOverlay)) {
    return { title: '关键权限已失效', warning: true, detail: '请按提示补齐权限，返回后会重新读取状态。', action: permissions };
  }
  if (rest && d.persistedBlockState !== undefined && (
    d.state !== d.persistedBlockState || d.persistedRestSessionPresent === false
  )) return {
    title: '休息状态尚未对上', warning: true,
    detail: '服务和本机记录暂时不一致。先重新检查，再回首页核对，暂不视为休息完成。', action: home,
  };
  if (!rest && (observed === 'TIMER_STALLED' || d.protectionIntegrityFailureReason === 'TIMER_STALLED')
      && d.state !== 'GRACE' && d.state !== 'BLOCKED') return {
    title: '连续使用时计时没有推进', warning: true,
    detail: '最近识别到持续使用受限应用，连续计时却没有增加。请回首页恢复保护，再打开受限应用复查。', action: home,
  };
  if (!d.serviceAlive || d.runtimeTracking.monitorThreadAlive !== true
      || d.runtimeTracking.monitorLooperIsMain !== false || d.protectionIntegrityFailureReason) {
    return {
      title: rest ? '暂时无法核实本次休息' : '计时服务需要检查', warning: true,
      detail: d.coreRuntimeHealthReason === 'HEARTBEAT_MISSING' ? '服务正在启动，请稍后再检查。'
        : rest ? '请回首页检查服务和休息进度，当前不会自动解锁。' : '请回首页查看提示。若显示“恢复保护”，点按后等待系统确认。',
      action: home,
    };
  }
  if (rest) {
    if (observed === 'REST_DELAYED') return {
      title: '休息核对有延迟', warning: true, detail: '请先离开受限应用，稍后重新检查。倒计时归零后仍需确认完成。', action: home,
    };
    if (observed === 'REST_VERIFIED') return {
      title: '休息进度已核对', detail: '最近一段使用记录已核对。倒计时结束后，仍需在休息页确认完成。',
    };
    return { title: '休息计时中', detail: '暂时没有新的核对结果。保持离开受限应用，完成后再确认。' };
  }
  if (d.runtimeTracking.runtimeTargetsMatchPersisted === false) return {
    title: '应用选择尚未同步', detail: '请回首页恢复保护，确认受限应用已生效。', warning: true, action: home,
  };
  if (d.state === 'GRACE') return { title: '正在访问窗口内', detail: '此时不会增加连续计时。窗口结束后将重新累计。' };
  if (d.recentRestInterrupted) return {
    title: '最近一次休息已中断', detail: '休息期间再次使用了受限应用，本次未解锁。', action: home,
  };
  if (d.state === 'BLOCKED') return { title: '已到阻断阶段', detail: '连续计时暂停，完成休息后再继续。', action: home };
  const delay = d.runtimeTracking.recentDelayMs;
  if (delay !== undefined && Number.isFinite(delay) && delay >= 10_000) return {
    title: '后台计时曾有延迟', warning: true,
    detail: `近 5 分钟内有一次检查晚了 ${Math.round(delay / 1000)} 秒。`
      + (d.runtimeTracking.recentDelayReplayed ? '已核对可用的历史记录，但当时的提醒可能延迟。'
        : '无法确认这段时间是否全部计入。请检查系统后台限制。'),
    action: permissions,
  };
  if (observed === 'TIMER_MOVED') return {
    title: '最近观察到计时推进', detail: '过去 90 秒内，受限应用的连续计时有增加。',
  };
  return { title: '等待一次实际使用', detail: '打开受限应用连续使用约 15 秒，再返回这里查看。只打开 FlowBreak 不会累计。' };
}
