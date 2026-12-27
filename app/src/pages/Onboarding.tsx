// src/pages/Onboarding.tsx
import { useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { useNavigate } from 'react-router';
import { motion, useReducedMotion } from 'framer-motion';
import { ChevronRight, LockKeyhole } from 'lucide-react';
import Brand from '../components/Brand';
import Landscape from '../components/Landscape';

const slides = [
  {
    theme: 0,
    color: '#1A704F',
    title: '刷了多久，心里有数',
    desc: '选出你想少刷一点的应用，设定连续使用时长。快到时间时，FlowBreak 会轻轻提醒你。',
  },
  {
    theme: 1,
    color: '#276784',
    title: '先提醒，再停下来',
    desc: '达到限额时会再次提醒。连续使用到限额的 120% 时阻断目标应用，完成休息后可以继续使用。',
  },
  {
    theme: 4,
    color: '#925534',
    title: '留几分钟给自己',
    desc: '用 2 到 5 分钟望向远处、伸展身体，或放慢呼吸。你也可以随时从首页主动开始休息。',
  },
];

export default function Onboarding() {
  const [current, setCurrent] = useState(0);
  const navigate = useNavigate();
  const reduceMotion = useReducedMotion();

  const next = () => {
    if (current < slides.length - 1) {
      setCurrent(value => Math.min(value + 1, slides.length - 1));
    } else {
      navigate('/permissions');
    }
  };

  const skip = () => {
    navigate('/permissions', { replace: true });
  };

  const slide = slides[current];

  return (
    <div className="full-screen flex flex-col px-5 pt-5 pb-6 sm:px-8">
      <div className="flex items-center justify-between gap-2 min-[360px]:gap-4">
        <Brand compact />
        <button onClick={skip} className="min-h-[44px] shrink-0 whitespace-nowrap px-2 min-[360px]:px-4 rounded-full text-[14px] font-medium text-gray-600 hover:bg-white">跳过</button>
      </div>

      <div className="flex-1 flex flex-col items-center justify-center pt-6 pb-3">
        <motion.div
          key={current}
          initial={reduceMotion || current === 0 ? false : { opacity: 0.75, y: 8 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.2 }}
          aria-live="polite"
          className="w-full"
        >
          <div className="overflow-hidden rounded-[28px] aspect-[1.65] max-h-[32dvh] mb-7">
            <Landscape theme={slide.theme} />
          </div>
          <h1 className="page-heading">{slide.title}</h1>
          <p className="text-[16px] leading-[1.85] text-gray-600 mt-3 min-h-[5.55em]">{slide.desc}</p>
        </motion.div>
      </div>

      <div className="flex flex-col items-center gap-3">
        <div className="flex items-center gap-1" aria-label="引导进度">
          {slides.map((_, i) => (
            <button
              key={i}
              onClick={() => setCurrent(i)}
              aria-label={`跳转到第 ${i + 1} 页`}
              aria-current={i === current ? 'step' : undefined}
              className="w-[44px] h-[44px] flex items-center justify-center rounded-full"
            >
              <span className={`block h-1.5 rounded-full transition-all ${i === current ? 'w-6' : 'w-1.5'}`} style={{ backgroundColor: i === current ? slide.color : '#CFDAD1' }} />
            </button>
          ))}
        </div>

        <button
          onClick={next}
          className="w-full flex items-center justify-center gap-2 btn-primary"
        >
          <span>{current === slides.length - 1 ? '开始使用' : '下一步'}</span>
          <ChevronRight size={18} aria-hidden="true" />
        </button>
        {Capacitor.isNativePlatform() && current === 0 ? (
          <button className="min-h-11 px-4 text-[14px] font-medium text-primary" onClick={() => navigate('/backup')}>
            换了手机？从备份恢复
          </button>
        ) : (
          <p className="text-[13px] text-gray-500 flex items-center gap-1.5">
            <LockKeyhole size={14} aria-hidden="true" />
            {current === slides.length - 1 ? '仅支持 Android · 无需账号' : '无需登录，使用记录保存在本机'}
          </p>
        )}
      </div>
    </div>
  );
}
