import { motion, useReducedMotion } from 'framer-motion';
import { ArrowRight, Check } from 'lucide-react';
import Landscape from '../../components/Landscape';
import type { ConfettiPiece } from './types';

export interface RestCompleteViewProps {
  confetti: ConfettiPiece[];
  selectedBackground: number;
  isMonitoring: boolean;
  rewardContentVisible: boolean;
  rewardBadgeTitle: string | null;
  onFinish: () => void;
}

export default function RestCompleteView({ confetti, selectedBackground, isMonitoring, rewardContentVisible, rewardBadgeTitle, onFinish }: RestCompleteViewProps) {
  const reduceMotion = useReducedMotion();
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
          <p className="text-[16px] text-gray-600 leading-relaxed">
            {isMonitoring ? '这次休息已记录。10 分钟访问窗口结束后，将恢复原有的连续使用限额。'
              : '这次休息已记录。保护仍处于暂停状态，可以回到首页重新开启。'}
          </p>
          {rewardBadgeTitle && <p className="text-[15px] font-medium text-primary bg-primary/10 p-3 rounded-2xl mt-4">获得新徽章 · {rewardBadgeTitle}</p>}
          <button onClick={onFinish} className="btn-primary w-full mt-8 flex items-center justify-center gap-2">
            继续使用 <ArrowRight size={18} aria-hidden="true" />
          </button>
        </motion.div> : <p role="status" className="text-[14px] text-primary">休息已完成，正在整理记录...</p>}
      </main>
    </div>
  );
}
