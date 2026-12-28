import { beforeEach, describe, expect, it, vi } from 'vitest';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import ValidationAndDiagnostics from '../ValidationAndDiagnostics';

const mocks = vi.hoisted(() => ({ native: vi.fn(() => true), navigate: vi.fn(), summary: vi.fn(), diagnostics: vi.fn(), share: vi.fn(), week: vi.fn(), reflections: vi.fn() }));
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: mocks.native } }));
vi.mock('react-router', () => ({ useNavigate: () => mocks.navigate }));
vi.mock('../../backend/nativeFlow', () => ({ NativeFlow: { getValidationSummary: mocks.summary, getDiagnostics: mocks.diagnostics, shareDiagnostics: mocks.share } }));
vi.mock('../../backend/storage', () => ({ getWeekStats: mocks.week, getReflectionCounts: mocks.reflections }));

const summary = { days: 7, restCount: 3, outcomeCount: 2, successfulPullbackCount: 1, postRestReturnCount: 1, postRestTargetSeconds: 60, helpedDays: 2, neutralDays: 1, notHelpedDays: 0 };
const diagnostics = {
  versionName: '1.1.0', versionCode: 1, channel: 'domestic', packageName: 'com.flowbreak.app.cn',
  databaseVersion: 4, databaseSchemaCurrent: true, serviceAlive: true, serviceHeartbeatAt: 100, state: 'IDLE',
  monitoringConfigured: true, monitoringEnabled: true, protectionRuntimeAvailable: true, targetCount: 2,
  permissions: { hasUsageStats: true, hasOverlay: true },
  runtimeTracking: { monitorThreadAlive: true, monitorLooperIsMain: false },
};

beforeEach(() => {
  vi.clearAllMocks();
  mocks.native.mockReturnValue(true);
  mocks.summary.mockResolvedValue(summary);
  mocks.diagnostics.mockResolvedValue(diagnostics);
  mocks.share.mockResolvedValue(undefined);
  mocks.week.mockReturnValue([{ restCount: 2 }]);
  mocks.reflections.mockReturnValue({ helpedDays: 1, neutralDays: 0, notHelpedDays: 0 });
});

describe('ValidationAndDiagnostics', () => {
  it.each([
    [{ timingObservation: 'NO_RECENT_SAMPLE' }, '等待一次实际使用'],
    [{ timingObservation: 'TIMER_STALLED', serviceAlive: false }, '连续使用时计时没有推进'],
    [{ timingObservation: 'TIMER_MOVED' }, '最近观察到计时推进'],
    [{ state: 'RESTING', persistedBlockState: 'IDLE' }, '休息状态尚未对上'],
    [{ state: 'RESTING', timingObservation: 'REST_VERIFIED' }, '休息进度已核对'],
    [{ state: 'RESTING', timingObservation: 'REST_DELAYED' }, '休息核对有延迟'],
    [{ state: 'RESTING', restCancellationPending: true }, '休息中断，正在保存结果'],
    [{ protectionIntegrityFailureReason: 'CHECKPOINT_WRITE_FAILED' }, '计时记录连续保存失败'],
    [{ state: 'GRACE', timingObservation: 'TIMER_STALLED' }, '正在访问窗口内'],
    [{ state: 'IDLE', recentRestInterrupted: true }, '最近一次休息已中断'],
  ])('根据真实证据判断状态 %o', async (overrides, label) => {
    mocks.diagnostics.mockResolvedValueOnce({ ...diagnostics, ...overrides });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText(label)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重新检查' })).toBeEnabled();
  });

  it.each([true, false])('恢复心跳仍报告近期延迟，不推断历史已经全部补齐 %s', async replayed => {
    mocks.diagnostics.mockResolvedValueOnce({
      ...diagnostics, timingObservation: 'TIMER_MOVED',
      runtimeTracking: { ...diagnostics.runtimeTracking, recentDelayMs: 122574, recentDelayReplayed: replayed },
    });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('后台计时曾有延迟')).toBeInTheDocument();
    expect(screen.getByText(/晚了 123 秒/)).toHaveTextContent(replayed ? '已核对可用的历史记录' : '无法确认');
    expect(screen.queryByText('最近观察到计时推进')).toBeNull();
  });

  it('仍有心跳时，不能把计时停滞说成心跳缺失', async () => {
    mocks.diagnostics.mockResolvedValueOnce({
      ...diagnostics, serviceAlive: false, heartbeatFresh: true, timingObservation: 'TIMER_STALLED',
    });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('连续使用时计时没有推进')).toBeInTheDocument();
    expect(screen.getByText('有心跳，运行异常')).toBeInTheDocument();
    expect(screen.queryByText('未检测到心跳')).toBeNull();
  });

  it('权限恢复后可以复查，状态更新不自动开启保护', async () => {
    mocks.diagnostics.mockResolvedValueOnce({ ...diagnostics, permissions: { hasUsageStats: false, hasOverlay: true } });
    render(<ValidationAndDiagnostics />);
    fireEvent.click(await screen.findByRole('button', { name: '检查权限' }));
    expect(mocks.navigate).toHaveBeenCalledWith('/permissions');
    mocks.diagnostics.mockResolvedValueOnce({ ...diagnostics, serviceAlive: false });
    fireEvent.click(screen.getByRole('button', { name: '重新检查' }));
    fireEvent.click(await screen.findByRole('button', { name: '回首页检查保护' }));
    expect(mocks.navigate).toHaveBeenCalledWith('/dashboard');
  });

  it('never presents fake Android service health in the browser preview', async () => {
    mocks.native.mockReturnValue(false);
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('原生诊断仅在 Android 提供')).toBeInTheDocument();
    expect(screen.getByTestId('pullback-rate')).toHaveTextContent('设备端查看');
    expect(screen.queryByText('检测到服务心跳')).not.toBeInTheDocument();
    expect(screen.queryByText('Room v0')).not.toBeInTheDocument();
    expect(screen.getByTestId('export-diagnostics')).toBeDisabled();
    expect(mocks.diagnostics).not.toHaveBeenCalled();
  });

  it('shows no duration before an observation settles, but keeps a confirmed zero', async () => {
    mocks.summary.mockResolvedValueOnce({
      ...summary, restCount: 1, outcomeCount: 0, successfulPullbackCount: 0, postRestTargetSeconds: 0,
    });
    const { unmount } = render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('待积累')).toBeInTheDocument();
    expect(screen.getByText('再次使用时长').nextElementSibling).toHaveTextContent('—');
    expect(screen.queryByText('0 秒')).not.toBeInTheDocument();
    unmount();

    mocks.summary.mockResolvedValueOnce({ ...summary, postRestReturnCount: 0, postRestTargetSeconds: 0 });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('0 秒')).toBeInTheDocument();
  });

  it('reports Room v4 as healthy when the native schema is current', async () => {
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('Room v4 · 正常')).toBeInTheDocument();
  });

  const sleeping = {
    ...diagnostics, monitoringEnabled: false, serviceAlive: false, serviceHeartbeatAt: 0,
    runtimeTracking: { monitorThreadAlive: false, monitorLooperIsMain: false },
  };

  it('从后台回来时重新检查，旧的正常读数不会覆盖新故障', async () => {
    let finishFirst!: (value: typeof diagnostics) => void;
    mocks.diagnostics.mockReturnValueOnce(new Promise(resolve => { finishFirst = resolve; }))
      .mockResolvedValueOnce({ ...sleeping, monitoringEnabled: true });
    const visible = vi.spyOn(document, 'visibilityState', 'get');
    const { unmount } = render(<ValidationAndDiagnostics />);
    try {
      visible.mockReturnValue('hidden');
      fireEvent(document, new Event('visibilitychange'));
      expect(mocks.diagnostics).toHaveBeenCalledTimes(1);
      visible.mockReturnValue('visible');
      fireEvent(document, new Event('visibilitychange'));
      expect(await screen.findByText('未检测到心跳')).toBeInTheDocument();
      await act(async () => finishFirst(diagnostics));
      expect(screen.queryByText('检测到服务心跳')).toBeNull();
      expect(mocks.diagnostics).toHaveBeenCalledTimes(2);
      unmount();
      fireEvent(document, new Event('visibilitychange'));
      expect(mocks.diagnostics).toHaveBeenCalledTimes(2);
    } finally {
      visible.mockRestore();
    }
  });

  it.each(['IDLE', 'GRACE'])('暂停保护后没有服务属正常状态 (%s)', async state => {
    mocks.diagnostics.mockResolvedValueOnce({ ...sleeping, state });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('日常保护已暂停')).toBeInTheDocument();
    expect(screen.queryByText('未检测到心跳')).toBeNull();
    expect(screen.queryByText('线程状态需检查')).toBeNull();
    expect(screen.queryByText(/最近心跳/)).toBeNull();
    expect(screen.getByText('Room v4 · 正常')).toBeInTheDocument();
    expect(screen.getByTestId('export-diagnostics')).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: '刷新诊断' }));
    expect(await screen.findByText('检测到服务心跳')).toBeInTheDocument();
    expect(screen.queryByText('日常保护已暂停')).toBeNull();
  });

  it.each([
    { monitoringEnabled: true },
    { state: 'RESTING' },
    { persistedRestSessionPresent: true },
    { persistedBlockState: 'RESTING' },
    { protectionIntegrityFailureReason: 'USAGE_QUERY_FAILED' },
  ])('需要保护或休息核对时保留实际服务警告 %o', async overrides => {
    mocks.diagnostics.mockResolvedValueOnce({ ...sleeping, ...overrides });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('未检测到心跳')).toBeInTheDocument();
    expect(screen.getByText('线程状态需检查')).toBeInTheDocument();
    expect(screen.queryByText('日常保护已暂停')).toBeNull();
    expect(screen.queryByText('正在核对休息')).toBeNull();
  });

  it('保护暂时停止但服务仍活跃时保留线程异常信号', async () => {
    mocks.diagnostics.mockResolvedValueOnce({ ...sleeping, serviceAlive: true });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('日常保护已暂停')).toBeInTheDocument();
    expect(screen.getByText('线程状态需检查')).toBeInTheDocument();
    expect(screen.getByText('检测到服务心跳')).toBeInTheDocument();
  });

  it.each([
    [true, '待开启', '已选受限应用，请回首页开启保护。'],
    [false, '待授权', '已选受限应用，请回首页补齐权限。'],
  ] as const)('有受限应用但未启动服务，根据权限显示下一步（%s）', async (granted, badge, note) => {
    mocks.diagnostics.mockResolvedValueOnce({
      ...sleeping, monitoringConfigured: false,
      permissions: { hasUsageStats: true, hasOverlay: granted },
    });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText(note)).toBeInTheDocument();
    expect(screen.getByText(badge)).toBeInTheDocument();
    expect(screen.queryByText('未配置')).toBeNull();
    expect(screen.queryByText('线程状态需检查')).toBeNull();
  });

  it('未选择应用时保留引导，不提示手动暂停', async () => {
    mocks.diagnostics.mockResolvedValueOnce({ ...sleeping, monitoringConfigured: false, targetCount: 0 });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('尚未设置保护')).toBeInTheDocument();
    expect(screen.queryByText('日常保护已暂停')).toBeNull();
    expect(screen.queryByText('线程状态需检查')).toBeNull();
    expect(screen.getByText('0 个')).toBeInTheDocument();
  });

  it('读取实际服务和线程时不把临时休息服务说成日常保护已开启', async () => {
    mocks.diagnostics.mockResolvedValueOnce({ ...diagnostics, monitoringEnabled: false, state: 'RESTING' });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('正在核对休息')).toBeInTheDocument();
    expect(screen.getByText('检测到服务心跳')).toBeInTheDocument();
    expect(screen.getByText('独立线程运行中')).toBeInTheDocument();
    expect(screen.queryByText('日常保护已暂停')).toBeNull();
  });

  it('flags a stale Room schema without hard-coding v3 as healthy', async () => {
    mocks.diagnostics.mockResolvedValueOnce({
      ...diagnostics,
      databaseVersion: 3,
      databaseSchemaCurrent: false,
    });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('Room v3 · 需检查')).toBeInTheDocument();
  });

  it('keeps the real summary when diagnostics cannot be read', async () => {
    mocks.diagnostics.mockRejectedValueOnce(new Error('unavailable'));
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByRole('alert')).toHaveTextContent('部分数据暂时无法读取');
    expect(screen.getByTestId('pullback-rate')).toHaveTextContent('50%');
    expect(screen.getByText('运行诊断暂不可用')).toBeInTheDocument();
    expect(screen.queryByText('未检测到心跳')).not.toBeInTheDocument();
    expect(screen.getByTestId('export-diagnostics')).toBeDisabled();
  });

  it('keeps real runtime data without making failed summary reads look empty', async () => {
    mocks.summary.mockRejectedValueOnce(new Error('unavailable'));
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('检测到服务心跳')).toBeInTheDocument();
    expect(screen.getByTestId('pullback-rate')).toHaveTextContent('暂不可用');
    expect(screen.getByTestId('export-diagnostics')).toBeEnabled();
    expect(screen.queryByText('待积累')).not.toBeInTheDocument();
  });

  it('shows the unsupported-device boundary and lets the user export actual diagnostics', async () => {
    mocks.diagnostics.mockResolvedValueOnce({ ...diagnostics, protectionRuntimeAvailable: false });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('设备暂不支持')).toBeInTheDocument();
    expect(screen.getByText('当前版本暂不支持在此设备上开启保护')).toBeInTheDocument();
    expect(screen.queryByText('关键权限')).toBeNull();
    expect(screen.queryByText('监控配置')).toBeNull();
    expect(screen.queryByText('检测到服务心跳')).toBeNull();
    expect(screen.getByRole('button', { name: /独立计时与后台检查/ })).toBeEnabled();
    fireEvent.click(screen.getByTestId('export-diagnostics'));
    await waitFor(() => expect(mocks.share).toHaveBeenCalledTimes(1));
  });

  it('honours the device restriction when an older runtime snapshot still looks healthy', async () => {
    mocks.diagnostics.mockResolvedValueOnce({
      ...diagnostics,
      permissions: { ...diagnostics.permissions, unsupportedDevice: true, hasOverlay: false },
    });
    render(<ValidationAndDiagnostics />);
    expect(await screen.findByText('设备暂不支持')).toBeInTheDocument();
    expect(screen.queryByText('需要检查')).toBeNull();
    expect(screen.queryByText('设备支持运行')).toBeNull();
    expect(screen.queryByText('已配置')).toBeNull();
  });

  it('shows an actionable export failure and allows another export', async () => {
    mocks.share.mockRejectedValueOnce(new Error('failed'));
    render(<ValidationAndDiagnostics />);
    await screen.findByText('检测到服务心跳');
    fireEvent.click(screen.getByTestId('export-diagnostics'));
    expect(await screen.findByRole('alert')).toHaveTextContent('诊断导出失败');
    expect(screen.getByTestId('export-diagnostics')).toBeEnabled();
  });

  it('refreshes from unavailable to actual native data', async () => {
    mocks.diagnostics.mockRejectedValueOnce(new Error('unavailable'));
    render(<ValidationAndDiagnostics />);
    await screen.findByText('运行诊断暂不可用');
    fireEvent.click(screen.getByRole('button', { name: '刷新诊断' }));
    expect(await screen.findByText('检测到服务心跳')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});
