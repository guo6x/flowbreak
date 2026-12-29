import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, fireEvent, render, screen } from '@testing-library/react';
import InterventionOverlay from '../InterventionOverlay';

const navigate = vi.hoisted(() => vi.fn());
vi.mock('react-router', () => ({ useNavigate: () => navigate }));
beforeEach(() => { navigate.mockReset(); });
afterEach(() => { vi.useRealTimers(); });
describe('InterventionOverlay', () => {
  it('shows elapsed time and the actual remaining interval without intercepting touches', () => {
    vi.useFakeTimers();
    const dismiss = vi.fn();
    render(<InterventionOverlay level="PERCEPTION" elapsed={240} limit={5} rest={120} onDismiss={dismiss} />);
    expect(screen.getByRole('status')).toHaveTextContent('已用 4 分钟 · 还有 1 分钟');
    expect(screen.queryByRole('button')).toBeNull();
    act(() => vi.advanceTimersByTime(6000));
    expect(screen.queryByRole('status')).toBeNull();
    expect(dismiss).not.toHaveBeenCalled();
  });

  it('offers a real rest and the exact remaining time without snoozing or changing the session', () => {
    const dismiss = vi.fn();
    const view = render(<InterventionOverlay level="COGNITION" elapsed={300} limit={5} rest={120} onDismiss={dismiss} />);
    expect(screen.getByRole('heading')).toHaveTextContent('5 分钟到了');
    expect(screen.getByRole('button', { name: '现在休息 2 分钟' })).toBeInTheDocument();
    view.rerender(<InterventionOverlay level="COGNITION" elapsed={325} limit={5} rest={120} onDismiss={dismiss} />);
    fireEvent.click(screen.getByRole('button', { name: '用最后 35 秒收尾' }));
    expect(dismiss).toHaveBeenCalledTimes(1);
    expect(navigate).not.toHaveBeenCalled();
    view.rerender(<InterventionOverlay level="ACTION" elapsed={360} limit={5} rest={120} onDismiss={dismiss} />);
    expect(screen.getByRole('dialog')).toHaveTextContent('下一轮从零');
    expect(screen.getByRole('dialog')).not.toHaveTextContent('10 分钟');
  });

  it('starts a rest on a single tap before the block and never fakes completion', () => {
    const dismiss = vi.fn();
    render(<InterventionOverlay level="COGNITION" elapsed={1500} limit={25} rest={300} onDismiss={dismiss} />);
    const button = screen.getByRole('button', { name: '现在休息 5 分钟' });
    fireEvent.click(button);
    fireEvent.click(button);
    expect(navigate).toHaveBeenCalledTimes(1);
    expect(navigate).toHaveBeenCalledWith('/rest');
  });

  it('keeps the choice available while the user is navigating it with the keyboard', () => {
    vi.useFakeTimers();
    render(<InterventionOverlay level="COGNITION" elapsed={1500} onDismiss={vi.fn()} />);
    const button = screen.getByRole('button', { name: '现在休息 3 分钟' });
    act(() => button.focus());
    act(() => vi.advanceTimersByTime(21000));
    expect(button).toHaveFocus();
    act(() => button.blur());
    act(() => vi.advanceTimersByTime(20000));
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('keeps action-dialog focus within its choices and has no dismiss shortcut', () => {
    render(<InterventionOverlay level="ACTION" elapsed={1800} onDismiss={vi.fn()} />);
    expect(screen.getByRole('dialog', { name: '先在这里停一下' })).toHaveAttribute('aria-modal', 'true');
    expect(screen.queryByRole('button', { name: '关闭提示' })).not.toBeInTheDocument();
    const first = screen.getByRole('button', { name: /眼部放松/ });
    const last = screen.getByRole('button', { name: '开始休息 3 分钟' });
    expect(first).toHaveFocus();
    first.focus();
    fireEvent.keyDown(first, { key: 'Tab', shiftKey: true });
    expect(last).toHaveFocus();
    fireEvent.keyDown(last, { key: 'Tab' });
    expect(first).toHaveFocus();
  });

  it('uses the native ordering while keeping the existing breathing route', () => {
    render(<InterventionOverlay level="ACTION" elapsed={1800} onDismiss={vi.fn()} />);
    const choices = screen.getAllByRole('button');
    expect(choices[1]).toHaveAccessibleName(/深呼吸/);
    fireEvent.click(choices[1]);
    expect(navigate).toHaveBeenCalledWith('/rest', { state: { activityIdx: 2 } });
  });

  it('preserves selected activity routing from the blocking action', () => {
    const dismiss = vi.fn();
    render(<InterventionOverlay level="ACTION" elapsed={1800} onDismiss={dismiss} />);
    fireEvent.click(screen.getByRole('button', { name: /身体拉伸/ }));
    expect(dismiss).toHaveBeenCalledTimes(1);
    expect(navigate).toHaveBeenCalledWith('/rest', { state: { activityIdx: 1 } });
  });
});
