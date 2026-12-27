import { useEffect, useState } from 'react';
import { NativeFlow } from '../../backend/nativeFlow';
import { nativeRead } from '../../backend/nativeRead';
import { formatCountdown } from '../../utils/protectionStatus';
import { motion, useReducedMotion } from 'framer-motion';
import { ArrowRight, Check } from 'lucide-react';
import Landscape from '../../components/Landscape';
import type { ConfettiPiece } from './types';

export interface RestCompleteViewProps {
  confetti: ConfettiPiece[];
  selectedBackground: number;
  isMonitoring: boolean;
  deadline: number;
  sessionId: number | null;
  rewardContentVisible: boolean;
  rewardBadgeTitle: string | null;
  onFinish: () => void;
}

// The native receipt supplies the deadline. Reconcile it on resume and
// whenever wall time diverges from the time elapsed in this WebView.
function useAccessWindow(deadline: number, sessionId: number | null, enabled: boolean) {
  const [seconds, setSeconds] = useState<number | null>(null);
  useEffect(() => {
    if (!enabled) return;
    let generation = 0;
    let timer: number | undefined;
    let end = deadline;
    let offset = Date.now() - performance.now();
    let ended = false;

    function finish() {
      ended = true;
      setSeconds(0);
      window.clearTimeout(timer);
    }

    function tick() {
      if (document.hidden || ended) return;
      const now = Date.now();
      const shift = now - performance.now() - offset;
      if (Math.abs(shift) > 1_000) {
        if (sessionId) return void refresh();
        end += shift;
        offset += shift;
      }
      const remaining = end - now;
      if (!Number.isFinite(remaining)) return setSeconds(null);
      if (remaining <= 0) return finish();
      setSeconds(Math.ceil(remaining / 1000));
      timer = window.setTimeout(tick, remaining % 1000 || 1000);
    }

    async function refresh() {
      const request = ++generation;
      window.clearTimeout(timer);
      if (ended) return;
      if (!sessionId) return tick();
      setSeconds(null);
      if (document.hidden) return;
      try {
        const state = await nativeRead(NativeFlow.getBlockState());
        if (request !== generation || document.hidden) return;
        if (state.state !== 'GRACE' || state.completedRestSessionId !== sessionId
            || (state.graceRestSessionId ?? sessionId) !== sessionId) return finish();
        end = state.graceUntil;
        offset = Date.now() - performance.now();
        tick();
      } catch {
        if (request === generation && !document.hidden) timer = window.setTimeout(refresh, 5_000);
      }
    }

    tick();
    document.addEventListener('visibilitychange', refresh);
    window.addEventListener('pageshow', refresh);
    window.addEventListener('focus', refresh);
    return () => {
      generation++;
      window.clearTimeout(timer);
      document.removeEventListener('visibilitychange', refresh);
      window.removeEventListener('pageshow', refresh);
      window.removeEventListener('focus', refresh);
    };
  }, [deadline, sessionId, enabled]);
  return seconds;
}

export default function RestCompleteView({
  confetti, selectedBackground, isMonitoring, deadline, sessionId,
  rewardContentVisible, rewardBadgeTitle, onFinish,
}: RestCompleteViewProps) {
  const reduceMotion = useReducedMotion();
  const remaining = useAccessWindow(deadline, sessionId, isMonitoring);
  return (
    <div className="fixed inset-0 z-[100] bg-[#F4F7F3] overflow-y-auto text-center">
      {!reduceMotion ? <div className="fixed inset-0 overflow-hidden pointer-events-none" aria-hidden="true">{confetti.slice(0, 14).map((item, index) => <motion.div key={index} initial={{ y: -80, opacity: 0.7, rotate: 0 }} animate={{ y: '100vh', rotate: item.rotate, opacity: 0 }} transition={{ duration: item.duration + 1, delay: item.delay }} className="absolute w-2 h-3 rounded-sm" style={{ backgroundColor: item.color, left: `${item.left}%` }} />)}</div> : null}
      <main className="relative min-h-dvh flex flex-col items-center justify-center px-6 py-12 w-full max-w-[460px] mx-auto">
        {rewardContentVisible ? <motion.div initial={reduceMotion ? false : { opacity: 0, y: 16 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.35 }} className="w-full">
          <div className="relative mb-12">
            <div className="overflow-hidden rounded-[28px] aspect-[1.8] max-h-[30dvh]">
              <Landscape theme={selectedBackground} />
            </div>
            <span className="absolute -bottom-7 inset-x-0 mx-auto w-16 h-16 rounded-full border-[5px] border-[#f4f7f3] bg-primary grid place-items-center text-white">
              <Check size={28} strokeWidth={2.5} aria-hidden="true" />
            </span>
          </div>
          <h1 className="page-heading mb-3">休息完成！</h1>
          {!isMonitoring ? (
            <p className="text-[16px] text-gray-600 leading-relaxed">这次休息已记录。保护仍处于暂停状态，可以回到首页重新开启。</p>
          ) : remaining === null ? (
            <p role="status" className="text-[16px] text-gray-600 leading-relaxed">休息已记录。暂时无法确认访问时间，请回首页查看。</p>
          ) : remaining === 0 ? (
            <p role="status" className="text-[16px] text-gray-600 leading-relaxed">这次休息的访问窗口已结束。回首页查看当前保护状态。</p>
          ) : (
            <>
              <p className="inline-flex items-center gap-2 rounded-full bg-primary/10 px-4 py-2 text-[15px] font-medium text-primary-dark">
                访问窗口剩余
                <span role="timer" aria-label="访问窗口剩余时间" className="tabular-nums text-[19px] font-semibold leading-none">
                  {formatCountdown(remaining)}
                </span>
              </p>
              <p className="mt-3 text-[15px] text-gray-600 leading-relaxed">窗口结束后，连续用时重新计算。</p>
            </>
          )}
          {rewardBadgeTitle && <p className="text-[15px] font-medium text-primary bg-primary/10 p-3 rounded-2xl mt-4">获得新徽章 · {rewardBadgeTitle}</p>}
          <button onClick={onFinish} className="btn-primary w-full mt-8 flex items-center justify-center gap-2">
            返回首页 <ArrowRight size={18} aria-hidden="true" />
          </button>
        </motion.div> : <p role="status" className="text-[14px] text-primary">休息已完成，正在整理记录...</p>}
      </main>
    </div>
  );
}
