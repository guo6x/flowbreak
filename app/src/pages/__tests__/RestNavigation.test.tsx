import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AppRouter } from '../../App';
import { NativeFlow } from '../../backend/nativeFlow';
import { useStore } from '../../hooks/useStore';

vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => true } }));
vi.mock('../../backend/nativeFlow', () => ({
  NativeFlow: {
    consumePendingNavigation: vi.fn(),
    loadSettings: vi.fn().mockRejectedValue(new Error('no settings')),
    migrateLegacyData: vi.fn().mockResolvedValue(undefined),
    getDashboardSummary: vi.fn().mockRejectedValue(new Error('no summary')),
    getBlockState: vi.fn().mockResolvedValue({ state: 'IDLE', sessionSeconds: 0, graceUntil: 0 }),
    getCurrentApp: vi.fn().mockResolvedValue({ packageName: '' }),
    getUsageStats: vi.fn().mockResolvedValue({ screenTimeSeconds: 0 }),
  },
}));
vi.mock('../Dashboard', () => ({ default: () => <h1>Dashboard</h1> }));
vi.mock('../RestMode', async () => {
  const { useState, useLayoutEffect } = await import('react');
  const { useLocation, useNavigate } = await import('react-router');
  return {
    default: ({ onSettled, onSession }: { onSettled?: () => void; onSession?: (id: number) => void }) => {
      const route = useLocation();
      const navigate = useNavigate();
      const [complete, setComplete] = useState(false);
      useLayoutEffect(() => { onSession?.(31); }, [onSession]);
      if (complete) return <h1>Completed</h1>;
      return <button onDoubleClick={() => navigate('/dashboard', { replace: true, state: { interruptedFrom: route.key } })}
        onClick={() => { setComplete(true); onSettled?.(); }}>Active rest</button>;
    },
  };
});

const consume = vi.mocked(NativeFlow.consumePendingNavigation);
const initial = useStore.getState();
beforeEach(() => {
  consume.mockReset().mockResolvedValue({ path: '' });
});
afterEach(() => useStore.setState(initial));

async function openRest() {
  render(<MemoryRouter initialEntries={['/rest']}><AppRouter /></MemoryRouter>);
  await screen.findByRole('button', { name: 'Active rest' });
  await waitFor(() => expect(consume).toHaveBeenCalledTimes(1));
}

async function send(path: string) {
  consume.mockResolvedValueOnce({ path });
  await act(async () => { window.dispatchEvent(new Event('flow-navigate')); });
}

it('preserves an active rest and accepts the next validated block after completion', async () => {
  await openRest();
  const active = screen.getByRole('button');
  await send('/dashboard');
  await send('/rest');
  expect(screen.getByRole('button')).toBe(active);
  fireEvent.click(active);
  expect(screen.getByText('Completed')).toBeInTheDocument();
  await send('/rest');
  const next = await screen.findByRole('button', { name: 'Active rest' });
  await send('/rest');
  await send('/dashboard');
  expect(screen.getByRole('button')).toBe(next);
  fireEvent.click(next);
  await send('/dashboard');
  expect(await screen.findByText('Dashboard')).toBeInTheDocument();
});

it('never replays an in-flight notification from the old rest after settlement', async () => {
  await openRest();
  let resolve!: (value: { path: string }) => void;
  consume.mockReturnValueOnce(new Promise(done => { resolve = done; }));
  window.dispatchEvent(new Event('flow-navigate'));
  fireEvent.click(screen.getByRole('button'));
  await act(async () => { resolve({ path: '/rest' }); });
  expect(screen.getByText('Completed')).toBeInTheDocument();
});

it('only remounts a stale rest when a new tap carries its interruption receipt', async () => {
  await openRest();
  const original = screen.getByRole('button');
  const retry = async (id: number) => {
    consume.mockResolvedValueOnce({ path: '/rest', interruptedSession: id });
    await act(async () => { window.dispatchEvent(new Event('flow-navigate')); });
  };
  await retry(30);
  expect(screen.getByRole('button')).toBe(original);
  await retry(31);
  await waitFor(() => expect(screen.getByRole('button')).not.toBe(original));
});

it.each([31, 32, undefined])('keeps a blocker tap tied to its own session across a dashboard redirect (%s)', async id => {
  await openRest();
  let resolve!: (value: { path: string; interruptedSession?: number }) => void;
  consume.mockReturnValueOnce(new Promise(done => { resolve = done; }));
  window.dispatchEvent(new Event('flow-navigate'));
  fireEvent.doubleClick(screen.getByRole('button', { name: 'Active rest' }));
  await screen.findByText('Dashboard');
  await act(async () => { resolve({ path: '/rest', interruptedSession: id }); });
  if (id === 31) expect(await screen.findByText('Active rest')).toBeInTheDocument();
  else expect(screen.getByText('Dashboard')).toBeInTheDocument();
});
