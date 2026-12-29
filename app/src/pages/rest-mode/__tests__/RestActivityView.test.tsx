import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, within } from '@testing-library/react';
import RestActivityView, { type RestActivityViewProps } from '../RestActivityView';
import { activities } from '../activities';

function renderActivity(overrides: Partial<RestActivityViewProps> = {}) {
  const props: RestActivityViewProps = {
    selectedBackground: 0, activity: activities[0], activityIdx: 0, slideDirection: 1,
    timeLeft: 60, progress: 0.5, breathColor: '#B9D8C3', stepIdx: 0, stepProgress: 30,
    isMuted: false, isPaused: false, isNative: false, operationError: '', completing: false, confirmingEarlyExit: false, closing: false,
    onClose: vi.fn(), onToggleMute: vi.fn(), onTogglePause: vi.fn(), onSwitchActivity: vi.fn(), onComplete: vi.fn(), onCancelEarlyExit: vi.fn(), onConfirmEarlyExit: vi.fn(), ...overrides,
  };
  render(<RestActivityView {...props} />);
  return props;
}

describe('RestActivityView accessible controls', () => {
  it('names icon controls and exposes progress without announcing every timer tick', () => {
    const props = renderActivity();
    const choices = screen.getByRole('group', { name: '休息方式' });
    expect(within(choices).getAllByRole('button').map(b => b.textContent)).toEqual(['看远处', '深呼吸', '松肩颈']);
    expect(screen.getByRole('timer', { name: '剩余休息时间' })).toHaveAttribute('aria-live', 'off');
    expect(screen.getByRole('progressbar', { name: '休息进度' })).toHaveAttribute('aria-valuenow', '50');
    fireEvent.click(screen.getByRole('button', { name: '松肩颈' }));
    expect(props.onSwitchActivity).toHaveBeenCalledWith(1);
    fireEvent.click(screen.getByRole('button', { name: '退出休息模式' }));
    expect(props.onClose).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '暂停休息计时' }));
    expect(props.onTogglePause).toHaveBeenCalledTimes(1);
  });

  it('never offers a pause control for the native timestamp-based timer', () => {
    renderActivity({ isNative: true, restTimerReady: true });
    expect(screen.queryByRole('button', { name: /休息计时/ })).not.toBeInTheDocument();
    expect(screen.getByText('完成前累计使用受限应用满 5 秒会中断')).toBeInTheDocument();
  });

  it('lets users jump directly between a landscape, a breathing guide and a shoulder illustration', () => {
    const props = renderActivity({ activity: activities[2], activityIdx: 2 });
    expect(screen.getByRole('img', { name: /呼吸光圈/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '深呼吸' })).toHaveAttribute('aria-pressed', 'true');
    fireEvent.click(screen.getByRole('button', { name: '松肩颈' }));
    expect(props.onSwitchActivity).toHaveBeenCalledWith(-1);
    expect(screen.getByRole('button', { name: '看远处' })).toBeInTheDocument();
  });

  it('shows how to lift and release the shoulders', () => {
    renderActivity({ activity: activities[1], activityIdx: 1 });
    expect(screen.getByRole('img', { name: /轻轻提肩/ })).toBeInTheDocument();
  });

  it('keeps 100 percent for the end of the last second', () => {
    renderActivity({ timeLeft: 1, progress: 299 / 300 });
    expect(screen.getByRole('progressbar')).toHaveAttribute('aria-valuenow', '99');
  });

  it('replaces the exercise with a clear next action at zero', () => {
    renderActivity({ isNative: true, restTimerReady: true, timeLeft: 0, progress: 1 });
    expect(screen.queryByText(/步骤/)).toBeNull();
    expect(screen.queryByRole('button', { name: '松肩颈' })).toBeNull();
    expect(screen.getByRole('heading', { name: '放松一下，慢慢回来' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '完成休息，回到桌面' })).toBeEnabled();
    expect(screen.getByRole('progressbar')).toHaveAttribute('aria-valuenow', '100');
  });

  it('does not offer an unlock before the device confirms the last second', () => {
    renderActivity({ isNative: true, restTimerReady: true, nativeReadyToFinish: false, timeLeft: 0, progress: 1 });
    expect(screen.queryByRole('button', { name: '完成休息，回到桌面' })).toBeNull();
    expect(screen.queryByText(/步骤/)).toBeNull();
    expect(screen.getByRole('status')).toHaveTextContent('休息计时正在重新核验');
  });

  it('blocks exit while completion is being settled', () => {
    const props = renderActivity({ completing: true, timeLeft: 0, progress: 1 });
    const exit = screen.getByRole('button', { name: '退出休息模式' });
    expect(exit).toBeDisabled();
    fireEvent.click(exit);
    expect(props.onClose).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '正在确认…' })).toBeDisabled();
  });

  it('keeps early-exit consequences visible and both choices available', () => {
    const props = renderActivity({ confirmingEarlyExit: true });
    expect(screen.getByRole('group', { name: '提前结束不会解锁' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '继续休息' }));
    expect(props.onCancelEarlyExit).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '确认提前结束' }));
    expect(props.onConfirmEarlyExit).toHaveBeenCalledTimes(1);
  });
});
