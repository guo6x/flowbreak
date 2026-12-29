import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import Help from '../Help';
import Profile from '../Profile';
import { useStore } from '../../hooks/useStore';
import { NativeFlow } from '../../backend/nativeFlow';
import { useNativePermissions } from '../../hooks/useNativePermissions';

const navigate = vi.fn();
vi.mock('react-router', async () => ({ ...await vi.importActual('react-router'), useNavigate: () => navigate }));
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => false }, registerPlugin: () => ({ getBuildInfo: vi.fn() }) }));
vi.mock('../../hooks/useNativePermissions', () => ({ useNativePermissions: vi.fn(() => ({ isNative: false, permissions: {}, refresh: vi.fn() })) }));

beforeEach(() => {
  navigate.mockClear();
  useStore.setState({ profile: { ...useStore.getState().profile, onboardingDone: true, name: '测试用户', selectedBackground: 0 } });
});

describe('帮助与我的', () => {
  it('提供支持邮箱且不在邮件链接中附带用户数据', () => {
    render(<MemoryRouter><Help /></MemoryRouter>);
    expect(screen.getByRole('link', { name: /15015091629@163.com/ }))
      .toHaveAttribute('href', 'mailto:15015091629@163.com');
    expect(screen.getByText(/不会自动附带诊断或使用记录/)).toBeInTheDocument();
    expect(screen.getByText(/邮件服务及收件方处理/)).toBeInTheDocument();
  });

  it('网页指南明确预览不能识别或阻断其他应用', () => {
    render(<MemoryRouter><Help /></MemoryRouter>);
    expect(screen.getByRole('note')).toHaveTextContent('不能识别或阻断手机上其他应用');
    expect(screen.getByText(/从引导页选择恢复/)).toBeInTheDocument();
    expect(screen.getByText(/不做医疗诊断/)).toBeInTheDocument();
  });

  it('使用指南提供支持范围与准确阈值，并可返回我的或打开诊断', () => {
    render(<MemoryRouter><Help /></MemoryRouter>);
    expect(screen.getByText(/80%.*100%.*120%/)).toBeInTheDocument();
    expect(screen.getByText(/标准模式下锁屏或离开/)).toBeInTheDocument();
    expect(screen.getByText(/同一轮只记一次/)).toBeInTheDocument();
    expect(screen.queryByText(/完成休息后有 10 分钟/)).toBeNull();
    expect(screen.getByText(/vivo.*iQOO.*不支持/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '检查权限与运行状态' }));
    expect(navigate).toHaveBeenLastCalledWith('/validation');
    fireEvent.click(screen.getByRole('button', { name: '返回我的' }));
    expect(navigate).toHaveBeenLastCalledWith('/profile');
  });

  it('从不支持的设备进入指南时显示适用范围并可直接返回', () => {
    render(<MemoryRouter initialEntries={[{ pathname: '/help', state: { fromPermissions: true } }]}><Help /></MemoryRouter>);
    expect(screen.getByText(/vivo.*iQOO.*不支持/).closest('details')).toHaveAttribute('open');
    expect(screen.queryByText('第一次使用')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '返回权限页' }));
    expect(navigate).toHaveBeenCalledWith(-1);
  });

  it('进入我的时立即显示资料卡', () => {
    render(<MemoryRouter><Profile /></MemoryRouter>);
    expect(screen.getByText('测试用户')).toBeVisible();
  });

  it('休息背景预览是键盘可操作且有名称的按钮', () => {
    render(<MemoryRouter><Profile /></MemoryRouter>);
    fireEvent.click(screen.getByRole('button', { name: '更换休息背景，当前森林' }));
    expect(navigate).toHaveBeenLastCalledWith('/profile-preferences#background');
  });

  it('再次查看引导不会清除已经完成的设置状态', () => {
    render(<MemoryRouter><Profile /></MemoryRouter>);
    fireEvent.click(screen.getByRole('button', { name: '重新体验引导' }));
    expect(navigate).toHaveBeenLastCalledWith('/onboarding');
    expect(useStore.getState().profile.onboardingDone).toBe(true);
  });

  it('我的页面有清晰的使用指南入口', () => {
    render(<MemoryRouter><Profile /></MemoryRouter>);
    fireEvent.click(screen.getByRole('button', { name: /使用指南/ }));
    expect(navigate).toHaveBeenLastCalledWith('/help');
  });

  it.each([
    { checking: true, error: '', label: '检测中…' },
    { checking: false, error: '读取失败', label: '重新检测' },
  ])('通知权限未知时显示 $label，不声称未开启', ({ checking, error, label }) => {
    const refresh = vi.fn();
    vi.mocked(useNativePermissions).mockReturnValue({
      isNative: true, permissions: { hasNotification: false }, checking, error, refresh,
    } as never);
    vi.mocked(NativeFlow.getBuildInfo).mockReturnValueOnce(new Promise(() => {}));
    try {
      render(<MemoryRouter><Profile /></MemoryRouter>);
      const button = screen.getByRole('button', { name: /通知权限/ });
      expect(button).toHaveTextContent(label);
      expect(button).not.toHaveTextContent('未开启');
      if (checking) expect(button).toBeDisabled();
      else {
        fireEvent.click(button);
        expect(refresh).toHaveBeenCalledOnce();
      }
    } finally {
      vi.mocked(useNativePermissions).mockReset();
    }
  });

  it('不支持自动保护时也能管理数据，不提示额外通知权限', () => {
    vi.mocked(useNativePermissions).mockReturnValue({
      isNative: true, permissions: { unsupportedDevice: true }, checking: false,
    } as never);
    vi.mocked(NativeFlow.getBuildInfo).mockReturnValueOnce(new Promise(() => {}));
    try {
      render(<MemoryRouter><Profile /></MemoryRouter>);
      expect(screen.queryByRole('button', { name: /通知权限/ })).toBeNull();
      expect(screen.getByRole('button', { name: /隐私与数据/ })).toBeEnabled();
      expect(screen.getByRole('button', { name: /运行诊断/ })).toBeEnabled();
      expect(screen.getByRole('button', { name: /自由休息与后台检查/ })).toBeEnabled();
    } finally {
      vi.mocked(useNativePermissions).mockReset();
    }
  });

  it('我的页面展示安装包真实版本和渠道', async () => {
    vi.mocked(useNativePermissions).mockReturnValue({ isNative: true, permissions: {}, refresh: vi.fn() } as never);
    vi.mocked(NativeFlow.getBuildInfo).mockResolvedValueOnce({
      versionName: 'trial-rest-1234', versionCode: 4, channel: 'domestic', packageName: 'com.flowbreak.app.cn',
    });
    try {
      render(<MemoryRouter><Profile /></MemoryRouter>);
      expect(await screen.findByText('国内版 · trial-rest-1234')).toBeInTheDocument();
    } finally {
      vi.mocked(useNativePermissions).mockReset();
    }
  });
});
