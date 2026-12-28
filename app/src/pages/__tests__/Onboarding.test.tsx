import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { BrowserRouter, MemoryRouter } from "react-router";
import Onboarding from "../Onboarding";
import { AppRouter } from "../../App";
import { Capacitor } from "@capacitor/core";
import { NativeFlow } from "../../backend/nativeFlow";
import { useStore } from "../../hooks/useStore";

vi.mock("@capacitor/core", () => ({
  Capacitor: { isNativePlatform: vi.fn(() => false) },
}));

vi.mock("../../backend/nativeFlow", () => ({
  NativeFlow: {
    acknowledgeBackup: vi.fn().mockResolvedValue(undefined),
    migrateLegacyData: vi.fn().mockResolvedValue(undefined),
    loadSettings: vi.fn().mockResolvedValue({ limitMinutes: 15, restDuration: 120, targetApps: [], allowEmergencyUnlock: false, strongBlockingEnabled: false }),
    getDashboardSummary: vi.fn().mockResolvedValue({ blockCount: 0, restCount: 0, unlockSeconds: 0, pullbackOutcomeCount: 0, successfulPullbackCount: 0, postRestReturnCount: 0, postRestTargetSeconds: 0, reflectionValue: 0, points: 0, streak: 0 }),
    consumePendingNavigation: vi.fn().mockResolvedValue({ path: "" }),
    reportReady: vi.fn().mockResolvedValue(undefined),
    getUsageStats: vi.fn().mockResolvedValue({ screenTimeSeconds: 0 }),
    getCurrentApp: vi.fn().mockResolvedValue({ packageName: "" }),
    getBlockState: vi.fn().mockResolvedValue({ state: "IDLE", sessionSeconds: 0, graceUntil: 0, blockedPackage: "" }),
    startService: vi.fn(),
    stopService: vi.fn(),
    addListener: vi.fn().mockResolvedValue({ remove: vi.fn() }),
  },
}));

const mockNavigate = vi.fn();
vi.mock("react-router", async () => {
  const actual = await vi.importActual("react-router");
  return { ...actual, useNavigate: () => mockNavigate };
});

function renderOnboarding() {
  return render(
    <BrowserRouter><Onboarding /></BrowserRouter>
  );
}

describe("Onboarding", () => {
  beforeEach(() => mockNavigate.mockClear());

  it("首次渲染时直接显示引导内容，无需等待动画", () => {
    renderOnboarding();
    expect(screen.getByText("刷了多久，心里有数")).toBeVisible();
  });

  it("第一页点击跳过直接进入permissions", () => {
    renderOnboarding();
    fireEvent.click(screen.getByText("跳过"));
    expect(mockNavigate).toHaveBeenCalledWith("/permissions", { replace: true });
  });

  it("下一步切换到下一页", async () => {
    renderOnboarding();
    expect(screen.getByText("刷了多久，心里有数")).toBeInTheDocument();
    fireEvent.click(screen.getByText("下一步"));
    await waitFor(() => {
      expect(screen.getByText("先提醒，再停下来")).toBeInTheDocument();
    });
  });

  it("引导切页与快速跳页复用当前插画，不先卸载仍可见的图", () => {
    const { container } = renderOnboarding();
    const artwork = container.querySelector("img.landscape");
    expect(artwork).toHaveAttribute("src", "/scenes/0.webp");
    fireEvent.click(screen.getByText("下一步"));
    expect(container.querySelector("img.landscape")).toBe(artwork);
    expect(artwork).toHaveAttribute("src", "/scenes/1.webp");
    fireEvent.click(screen.getByRole("button", { name: "跳转到第 3 页" }));
    expect(container.querySelector("img.landscape")).toBe(artwork);
    expect(artwork).toHaveAttribute("src", "/scenes/4.webp");
    expect(screen.getByText("留几分钟给自己")).toBeVisible();
  });

  it("第二页点击跳过直接进入permissions", () => {
    renderOnboarding();
    fireEvent.click(screen.getByText("下一步"));
    fireEvent.click(screen.getByText("跳过"));
    expect(mockNavigate).toHaveBeenCalledWith("/permissions", { replace: true });
  });

  it("最后一页点击开始使用进入permissions", () => {
    renderOnboarding();
    fireEvent.click(screen.getByText("下一步"));
    fireEvent.click(screen.getByText("下一步"));
    fireEvent.click(screen.getByText("开始使用"));
    expect(mockNavigate).toHaveBeenCalledWith("/permissions");
  });

  it("进度支持键盘可达按钮并标记当前步骤", () => {
    renderOnboarding();
    expect(screen.getByRole("button", { name: "跳转到第 1 页" })).toHaveAttribute("aria-current", "step");
    fireEvent.click(screen.getByRole("button", { name: "跳转到第 3 页" }));
    expect(screen.getByText("留几分钟给自己")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "跳转到第 3 页" })).toHaveAttribute("aria-current", "step");
    expect(screen.getByText(/仅支持 Android/)).toBeInTheDocument();
  });

  it("渐进说明明确达到120%时阻断而非承诺永不打断", () => {
    renderOnboarding();
    fireEvent.click(screen.getByRole("button", { name: "跳转到第 2 页" }));
    expect(screen.getByText(/120% 时阻断目标应用/)).toBeInTheDocument();
  });
});

describe("Login路由重定向-使用生产AppRouter", () => {
  it("访问/login渲染Permissions而非旧Login页面", () => {
    render(
      <MemoryRouter initialEntries={["/login"]}>
        <AppRouter />
      </MemoryRouter>
    );
    // Navigate redirects to /permissions; Permissions renders "继续设置保护"
    // and should not render old Login content
    expect(screen.queryByText("先认识一下你")).toBeNull();
  });
});

it("新安装的引导页保留设置恢复路径，不轮询保护与统计", async () => {
  vi.clearAllMocks();
  vi.mocked(Capacitor.isNativePlatform).mockReturnValue(true);
  const page = render(<MemoryRouter initialEntries={["/onboarding"]}><AppRouter /></MemoryRouter>);
  try {
    await screen.findByText("刷了多久，心里有数");
    await waitFor(() => expect(NativeFlow.loadSettings).toHaveBeenCalled());
    expect(NativeFlow.consumePendingNavigation).toHaveBeenCalled();
    expect(NativeFlow.reportReady).toHaveBeenCalledTimes(1);
    expect(NativeFlow.getBlockState).not.toHaveBeenCalled();
    expect(NativeFlow.getUsageStats).not.toHaveBeenCalled();
    expect(NativeFlow.getDashboardSummary).not.toHaveBeenCalled();
  } finally {
    page.unmount();
    vi.mocked(Capacitor.isNativePlatform).mockReturnValue(false);
  }
});

it("启动补交恢复后的个人资料并保持暂停，已迁移数据不再全量读取", async () => {
  const before = useStore.getState();
  vi.clearAllMocks();
  vi.mocked(Capacitor.isNativePlatform).mockReturnValue(true);
  vi.mocked(NativeFlow.loadSettings).mockResolvedValueOnce({
    limitMinutes: 15, restDuration: 120, allowEmergencyUnlock: true,
    strongBlockingEnabled: false, monitoringEnabled: false, targetApps: ["example.app"], channel: "play",
    migrated: true, restored: { id: 'r1', profile: { ...before.profile, name: '小林', onboardingDone: true } },
  });
  const page = render(<MemoryRouter initialEntries={["/onboarding"]}><AppRouter /></MemoryRouter>);
  try {
    await waitFor(() => expect(NativeFlow.acknowledgeBackup).toHaveBeenCalledWith({ id: 'r1' }));
    expect(useStore.getState().profile.name).toBe('小林');
    expect(useStore.getState().isMonitoring).toBe(false);
    expect(NativeFlow.migrateLegacyData).not.toHaveBeenCalled();
    expect(NativeFlow.startService).not.toHaveBeenCalled();
  } finally {
    page.unmount();
    useStore.setState(before);
    vi.mocked(Capacitor.isNativePlatform).mockReturnValue(false);
  }
});

it("统计迁移无回应也恢复 Android 设置，网页旧开关不会覆盖已有保护", async () => {
  const before = useStore.getState();
  useStore.setState({ profile: { ...before.profile, onboardingDone: true }, isMonitoring: false });
  vi.mocked(Capacitor.isNativePlatform).mockReturnValue(true);
  vi.mocked(NativeFlow.migrateLegacyData).mockImplementationOnce(() => new Promise(() => {}));
  vi.mocked(NativeFlow.loadSettings).mockResolvedValueOnce({
    limitMinutes: 37, restDuration: 120, allowEmergencyUnlock: true,
    strongBlockingEnabled: false, monitoringEnabled: true, targetApps: ["example.app"], channel: "play",
  });
  const page = render(<MemoryRouter initialEntries={["/onboarding"]}><AppRouter /></MemoryRouter>);
  try {
    await waitFor(() => expect(useStore.getState().profile.sessionLimit).toBe(37));
    expect(useStore.getState().isMonitoring).toBe(true);
    expect(NativeFlow.startService).not.toHaveBeenCalled();
    expect(NativeFlow.stopService).not.toHaveBeenCalled();
  } finally {
    page.unmount();
    useStore.setState(before);
    vi.mocked(Capacitor.isNativePlatform).mockReturnValue(false);
  }
});

it.each([true, false])("首次进入扩展界面保留原生设置，不会因提醒配置 %s 重启服务", async reminderEnabled => {
  const before = useStore.getState();
  vi.clearAllMocks();
  useStore.setState({ profile: { ...before.profile, onboardingDone: false }, isMonitoring: false });
  vi.mocked(Capacitor.isNativePlatform).mockReturnValue(true);
  vi.mocked(NativeFlow.loadSettings).mockResolvedValueOnce({
    limitMinutes: 5, restDuration: 120, nativeSetup: true, reminderEnabled, allowEmergencyUnlock: true,
    strongBlockingEnabled: false, monitoringEnabled: true, targetApps: ["example.app"], channel: "play", migrated: true,
  });
  const page = render(<MemoryRouter initialEntries={["/onboarding"]}><AppRouter /></MemoryRouter>);
  try {
    await waitFor(() => expect(useStore.getState().profile.onboardingDone).toBe(true));
    expect(useStore.getState().isMonitoring).toBe(!reminderEnabled);
    expect(useStore.getState().profile.targetApps).toEqual(["example.app"]);
    expect(mockNavigate).toHaveBeenCalledWith("/dashboard", { replace: true });
    expect(NativeFlow.startService).not.toHaveBeenCalled();
    expect(NativeFlow.stopService).not.toHaveBeenCalled();
  } finally {
    page.unmount();
    useStore.setState(before);
    vi.mocked(Capacitor.isNativePlatform).mockReturnValue(false);
  }
});
