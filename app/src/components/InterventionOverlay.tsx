import { motion, useReducedMotion } from 'framer-motion';
import { useNavigate } from 'react-router';
import type { InterventionLevel } from '../backend/fatigueEngine';
import { ArrowRight, Eye, StretchHorizontal, Wind } from 'lucide-react';
import { BrandMark } from './Brand';
import { activities, guideChoices } from '../pages/rest-mode/activities';
import Landscape from "./Landscape";
import { useEffect, useRef, useState } from 'react';
import type { KeyboardEvent } from 'react';

interface Props {
  level: InterventionLevel;
  elapsed: number;
  limit?: number;
  rest?: number;
  onDismiss: () => void;
}

const suggestedActivities = guideChoices.map(({ id, index }) => {
  const activity = activities[index];
  const stretch = id === 'stretch';
  return {
    index,
    label: activity.title,
    icon: { eye: Eye, stretch: StretchHorizontal, breathe: Wind }[id],
    detail: activity.desc,
    color: stretch ? 'text-secondary' : 'text-primary',
    background: stretch ? 'bg-secondary/8' : 'bg-primary/8',
  };
});

function duration(seconds: number) {
  const left = Math.max(0, Math.ceil(seconds));
  const minutes = Math.floor(left / 60);
  return (minutes ? `${minutes} 分钟` : '') + (left % 60 || !minutes ? `${minutes ? ' ' : ''}${left % 60} 秒` : '');
}

export default function InterventionOverlay({ level, elapsed, limit = 25, rest = 180, onDismiss }: Props) {
  const navigate = useNavigate();
  const reduceMotion = useReducedMotion();
  const [dismissed, setDismissed] = useState(false);
  const actionRef = useRef<HTMLDivElement>(null);

  const [focused, setFocused] = useState(false);
  useEffect(() => {
    setDismissed(false);
    setFocused(false);
  }, [level]);

  useEffect(() => {
    if (dismissed || focused || level === 'NONE' || level === 'ACTION') return;
    const timer = window.setTimeout(() => setDismissed(true), level === 'PERCEPTION' ? 6_000 : 20_000);
    return () => window.clearTimeout(timer);
  }, [dismissed, focused, level]);

  useEffect(() => {
    if (level !== 'ACTION' || dismissed) return;
    const previousFocus = document.activeElement;
    actionRef.current?.querySelector<HTMLButtonElement>('button')?.focus();
    return () => { if (previousFocus instanceof HTMLElement && previousFocus.isConnected) previousFocus.focus(); };
  }, [level, dismissed]);

  const keepActionFocus = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.key !== 'Tab') return;
    const buttons = actionRef.current?.querySelectorAll<HTMLButtonElement>('button:not(:disabled)');
    if (!buttons?.length) return;
    const first = buttons[0];
    const last = buttons[buttons.length - 1];
    if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
    else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
  };

  if (level === 'NONE' || dismissed) return null;
  const elapsedMin = Math.floor(elapsed / 60);

  if (level === 'PERCEPTION') return (
    <div className="pointer-events-none fixed inset-0 z-[61]">
      <div aria-hidden="true" className="time-hint-edge" />
      <div role="status" className="mx-auto mt-[max(3.5rem,env(safe-area-inset-top))] w-fit max-w-[92%] rounded-full border border-white/40 bg-[#114536] px-5 py-3 text-center text-[15px] font-semibold leading-snug text-white shadow-md">
        已用 {elapsedMin} 分钟 · 还有 {duration(limit * 60 - elapsed)}
      </div>
    </div>
  );

  if (level === 'COGNITION') {
    const left = duration(limit * 72 - elapsed);
    return (
      <motion.section aria-labelledby="choice-title"
        initial={reduceMotion ? false : { y: 24, opacity: 0 }} animate={{ y: 0, opacity: 1 }}
        onFocus={() => setFocused(true)} onBlur={event => {
          if (!event.currentTarget.contains(event.relatedTarget)) setFocused(false);
        }}
        className="fixed bottom-[max(1rem,env(safe-area-inset-bottom))] left-3 right-3 z-[62] mx-auto max-h-[85dvh] max-w-[420px] overflow-y-auto rounded-[26px] border border-white bg-[#f5f8f4] p-5 shadow-xl">
        <div className="flex items-center gap-2 text-sm font-semibold text-primary-dark">
          <BrandMark className="!w-7 !h-7" />FlowBreak
        </div>
        <h2 id="choice-title" className="mt-3 text-[21px] font-bold leading-snug text-gray-900">{limit} 分钟到了，歇一下吗？</h2>
        <p className="mb-4 mt-1.5 text-[15px] text-gray-600">再用 {left}，将暂停访问。</p>
        <button className="btn-primary w-full" onClick={() => { setDismissed(true); navigate('/rest'); }}>
          现在休息 {duration(rest)}
        </button>
        <button className="mt-2 min-h-12 w-full rounded-2xl bg-[#dfefe6] px-3 py-3 text-[16px] font-semibold text-primary-dark"
          onClick={() => { setDismissed(true); onDismiss(); }}>
          用最后 {left}收尾
        </button>
      </motion.section>
    );
  }

  return (
    <motion.div ref={actionRef} initial={reduceMotion ? false : { opacity: 0 }} animate={{ opacity: 1 }} className="fixed inset-0 z-[70] bg-[#F4F7F3] overflow-y-auto overscroll-contain" role="dialog" aria-modal="true" aria-labelledby="action-title" aria-describedby="action-description" onKeyDown={keepActionFocus}>
      <div className="min-h-dvh flex flex-col justify-center px-4 py-6 w-full max-w-[440px] mx-auto">
        <div className="w-full h-[clamp(72px,17dvh,152px)] rounded-3xl mb-5 overflow-hidden"><Landscape theme={0} preview /></div>
        <h2 id="action-title" className="text-[26px] font-bold text-gray-900 tracking-tight">先在这里停一下</h2>
        <p id="action-description" className="text-[15px] text-gray-600 leading-relaxed mt-2 mb-4">这轮用了 {elapsedMin} 分钟。选一种舒服的方式歇一歇，完成后下一轮从零计时。</p>
        <div className="flex flex-col gap-2 mb-4">{suggestedActivities.map(({ icon: Icon, label, detail, color, background, index }) => <button key={label} onClick={() => { onDismiss(); navigate('/rest', { state: { activityIdx: index } }); }} className="card flex items-center gap-3 p-3 text-left"><span className={`w-11 h-11 rounded-2xl flex items-center justify-center shrink-0 ${background}`}><Icon size={21} className={color} aria-hidden="true" /></span><span className="flex-1"><span className="block text-[16px] font-semibold text-gray-900">{label}</span><span className="block text-[13px] text-gray-600 mt-1">{detail}</span></span><ArrowRight size={17} className="text-gray-500" aria-hidden="true" /></button>)}</div>
        <button onClick={() => { onDismiss(); navigate('/rest'); }} className="btn-primary w-full">开始休息 {duration(rest)}</button>
      </div>
    </motion.div>
  );
}
