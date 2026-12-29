import { beforeEach, describe, it, expect, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import Backup from '../Backup';
import { useStore } from '../../hooks/useStore';
import * as storage from '../../backend/storage';

const mock = vi.hoisted(() => ({
  save: vi.fn(), choose: vi.fn(), restore: vi.fn(), discard: vi.fn(), ack: vi.fn(),
  native: vi.fn(), navigate: vi.fn(),
}));
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: mock.native } }));
vi.mock('react-router', () => ({ useNavigate: () => mock.navigate }));
vi.mock('../../backend/nativeFlow', () => ({ NativeFlow: {
  createBackup: mock.save, chooseBackup: mock.choose, restoreBackup: mock.restore,
  discardBackup: mock.discard, acknowledgeBackup: mock.ack,
} }));
const initial = useStore.getState().profile;
const incoming = { ...initial, name: '小林', targetApps: ['com.example.app'], onboardingDone: true };
const staged = { token: 'local-only', channel: 'play', checked: true, apps: 1, skipped: 2, usage: 7, events: 4, days: 5, limitMinutes: 25, restDuration: 120 };
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));
// React moves focus in an effect after rendering the message. Wait for both.

beforeEach(() => {
  vi.clearAllMocks();
  localStorage.clear();
  useStore.setState({ profile: { ...initial, onboardingDone: true }, isMonitoring: false });
  mock.native.mockReturnValue(true);
  mock.save.mockResolvedValue({ bytes: 256 });
  mock.choose.mockResolvedValue(staged);
  mock.discard.mockResolvedValue(undefined);
  mock.restore.mockResolvedValue({ id: 'r1', profile: incoming, points: 15, streak: 2 });
  mock.ack.mockResolvedValue(undefined);
});

describe('备份与恢复', () => {
  it('系统选择器取消不提示成功，不提交设置', async () => {
    mock.choose.mockResolvedValueOnce({ cancelled: true });
    render(<Backup />);
    click('选择备份文件');
    await waitFor(() => expect(screen.queryByRole('status')).toBeNull());
    expect(screen.queryByRole('alert')).toBeNull();
    expect(mock.restore).not.toHaveBeenCalled();
  });

  it('只向系统保存白名单资料，不传 Web 缓存或权限', async () => {
    render(<Backup />);
    click('保存到文件');
    await waitFor(() => expect(screen.getByText(/备份已保存/)).toHaveFocus());
    expect(mock.save).toHaveBeenCalledWith({ profile: {
      name: initial.name, type: initial.type, selectedBackground: initial.selectedBackground, dailyGoal: initial.dailyGoal,
    } });
  });

  it('预览和取消不触碰本机数据，从标题开始阅读，避免直接跳到确认操作', async () => {
    mock.choose.mockResolvedValueOnce({ ...staged, checked: false });
    render(<Backup />);
    click('选择备份文件');
    expect(await screen.findByText(/没有完整性校验/)).toBeInTheDocument();
    expect(screen.getByText(/将跳过 2 个/)).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('heading', { name: '确认恢复内容' })).toHaveFocus());
    expect(screen.getByText(/取消，保留/)).toBeEnabled();
    click('返回');
    expect(mock.discard).toHaveBeenCalledWith({ token: staged.token });
    expect(mock.restore).not.toHaveBeenCalled();
    expect(mock.navigate).not.toHaveBeenCalled();
  });

  it('完成换机后保持暂停，保存后才确认回执，不能双击合并', async () => {
    useStore.setState({ profile: { ...initial, onboardingDone: false } });
    mock.ack.mockImplementationOnce(async () => {
      expect(storage.getProfile()).toEqual(incoming);
      expect(storage.getMonitoringEnabled()).toBe(false);
    });
    render(<Backup />);
    expect(screen.queryByText('保存到文件')).toBeNull();
    click('选择备份文件');
    const submit = await screen.findByText('确认合并并恢复');
    fireEvent.click(submit);
    fireEvent.click(submit);
    await waitFor(() => expect(screen.getByText(/恢复完成，保护尚未开启/)).toHaveFocus());
    expect(mock.restore).toHaveBeenCalledTimes(1);
    expect(mock.ack).toHaveBeenCalledWith({ id: 'r1' });
    expect(useStore.getState().isMonitoring).toBe(false);
    expect(useStore.getState().points).toBe(15);
    click('前往首页');
    expect(mock.navigate).toHaveBeenCalledWith('/dashboard', { replace: true });
  });
  it('恢复后没有可用目标时，先引导选择应用', async () => {
    mock.restore.mockResolvedValueOnce({ id: 'r2', profile: { ...incoming, targetApps: [] } });
    render(<Backup />);
    click('选择备份文件');
    fireEvent.click(await screen.findByText('确认合并并恢复'));
    await waitFor(() => expect(screen.getByText(/请先选择受限应用/)).toHaveFocus());
    expect(useStore.getState().isMonitoring).toBe(false);
  });


  it('旧成功提示不会盖过新错误，损坏文件不显示确认', async () => {
    mock.choose.mockRejectedValueOnce(new Error('校验失败'));
    render(<Backup />);
    click('保存到文件');
    await screen.findByText(/备份已保存/);
    click('选择备份文件');
    expect(await screen.findByRole('alert')).toHaveTextContent('校验失败');
    expect(screen.queryByText(/备份已保存/)).toBeNull();
    expect(screen.queryByText(/确认合并/)).toBeNull();
  });

  it('回执失败后如实报告已合并，不宣称原数据未改变', async () => {
    mock.ack.mockRejectedValueOnce(new Error('storage'));
    render(<Backup />);
    click('选择备份文件');
    fireEvent.click(await screen.findByText('确认合并并恢复'));
    expect(await screen.findByRole('alert')).toHaveTextContent('记录已合并');
    expect(screen.queryByText(/恢复完成/)).toBeNull();
    expect(screen.queryByText('选择备份文件')).toBeNull();
    click('重试同步设置');
    await waitFor(() => expect(screen.getByText(/恢复完成/)).toHaveFocus());
    expect(mock.restore).toHaveBeenCalledTimes(1);
    expect(mock.ack).toHaveBeenCalledTimes(2);
  });

  it('本地偏好首次写入失败时保留待同步回执，重试不重新合并数据库', async () => {
    render(<Backup />);
    click('选择备份文件');
    const confirm = await screen.findByText('确认合并并恢复');
    const save = vi.spyOn(Storage.prototype, 'setItem').mockImplementationOnce(() => {
      throw new Error('storage full');
    });
    try {
      fireEvent.click(confirm);
      expect(await screen.findByRole('alert')).toHaveTextContent('记录已合并');
      expect(mock.ack).not.toHaveBeenCalled();
      click('重试同步设置');
      await waitFor(() => expect(screen.getByText(/恢复完成/)).toHaveFocus());
      expect(storage.getProfile()).toEqual(incoming);
      expect(mock.restore).toHaveBeenCalledTimes(1);
      expect(mock.ack).toHaveBeenCalledTimes(1);
    } finally {
      save.mockRestore();
    }
  });

  it('保护仍运行时不提供覆盖入口，浏览器不伪造原生功能', () => {
    useStore.setState({ isMonitoring: true });
    const view = render(<Backup />);
    expect(screen.queryByText('选择备份文件')).toBeNull();
    click('回首页管理保护');
    expect(mock.navigate).toHaveBeenCalledWith('/dashboard');
    mock.native.mockReturnValue(false);
    view.rerender(<Backup />);
    expect(screen.getByText(/请在 Android/)).toBeInTheDocument();
    expect(screen.queryByText('保存到文件')).toBeNull();
  });
});
