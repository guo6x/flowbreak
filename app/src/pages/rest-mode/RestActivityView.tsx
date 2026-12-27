// Presentational rest experience. Timing, native validation, and settlement
// remain in RestMode and useRestTimer.
import { motion, AnimatePresence, useReducedMotion } from 'framer-motion';
import { Moon, X, Eye, StretchHorizontal, Wind, ChevronLeft, ChevronRight, Check, Play, Pause, Volume2, VolumeX } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import type { RestActivity, AmbientParticle } from './types';
import { themeGlows } from './themeData';
import { formatTime } from './colorUtils';
import RestExitDialog from './RestExitDialog';
import Landscape from '../../components/Landscape';

const iconMap: Record<string, LucideIcon> = { eye: Eye, stretch: StretchHorizontal, breathe: Wind };

export interface RestActivityViewProps {
  selectedBackground: number;
  ambientParticles: AmbientParticle[];
  activity: RestActivity;
  activityIdx: number;
  slideDirection: 1 | -1;
  timeLeft: number;
  progress: number;
  breathColor: string;
  stepIdx: number;
  stepProgress: number;
  isMuted: boolean;
  isPaused: boolean;
  isNative: boolean;
  restClockValid?: boolean;
  restTimerReady?: boolean;
  nativeReadyToFinish?: boolean;
  nativeRestObserved?: boolean;
  nativeStartPending?: boolean;
  nativeBeginTokenAvailable?: boolean;
  operationError: string;
  completing: boolean;
  confirmingEarlyExit: boolean;
  closing: boolean;
  onClose: () => void;
  onToggleMute: () => void;
  onTogglePause: () => void;
  onSwitchActivity: (dir: 1 | -1) => void;
  onComplete: () => void;
  onCancelEarlyExit: () => void;
  onConfirmEarlyExit: () => void;
}

export default function RestActivityView({ selectedBackground, ambientParticles, activity, activityIdx, slideDirection, timeLeft, progress, breathColor, stepIdx, stepProgress, isMuted, isPaused, isNative, restClockValid = true, restTimerReady = !isNative, nativeReadyToFinish = true, nativeRestObserved = false, nativeStartPending = false, nativeBeginTokenAvailable = false, operationError, completing, confirmingEarlyExit, closing, onClose, onToggleMute, onTogglePause, onSwitchActivity, onComplete, onCancelEarlyExit, onConfirmEarlyExit }: RestActivityViewProps) {
  const reduceMotion = useReducedMotion();
  const selectedTheme = themeGlows[selectedBackground] || themeGlows[0];
  const Icon = iconMap[activity.iconKey] || Eye;
  const busy = completing || closing;
  const canComplete = !isNative || (restTimerReady && restClockValid && nativeReadyToFinish);
  const nativeRestUnconfirmed = isNative && !restTimerReady;
  const nativeStartupTitle = nativeStartPending
    ? nativeBeginTokenAvailable ? '等待设备确认休息已启动' : '正在连接设备保护服务'
    : nativeRestObserved ? '正在恢复休息计时' : '休息尚未确认';
  const nativeStartupDescription = nativeStartPending
    ? '设备确认后才会开始计时。'
    : nativeRestObserved
      ? '正在核对剩余时间。核对完成前不能解锁。'
      : '请返回面板核对保护状态。';
  const exitContext = !nativeRestUnconfirmed ? 'active'
    : nativeStartPending || !nativeRestObserved ? 'unconfirmed' : 'recovering';
  const percent = timeLeft <= 0 ? 100 : Math.min(99, Math.round(progress * 100));

  return (
    <div className="fixed inset-0 z-[100] text-white overflow-y-auto overscroll-contain"
      style={{ background: selectedTheme.baseBg }} data-testid="rest-activity-view">
      <div className="pointer-events-none fixed inset-0 overflow-hidden" aria-hidden="true">
        <div className="absolute w-full top-[29%] aspect-[1.55] max-h-[58%] opacity-85"
          style={{ WebkitMaskImage: 'linear-gradient(transparent, black 28%, black 72%, transparent)',
            maskImage: 'linear-gradient(transparent, black 28%, black 72%, transparent)' }}>
          <Landscape theme={selectedBackground} />
        </div>
        <div className="absolute inset-0 bg-gradient-to-b from-transparent via-black/10 to-black/75" />
        {!reduceMotion ? ambientParticles.slice(0, 5).map((particle, index) => <motion.div key={index} animate={{ y: ['110vh', '-10vh'], x: [0, particle.x], opacity: [0, 0.22, 0] }} transition={{ duration: particle.duration + 10, repeat: Infinity, delay: particle.delay, ease: 'linear' }} className="absolute w-1 h-1 rounded-full bg-white" style={{ left: `${particle.left}%` }} />) : null}
      </div>

      <div className="relative z-10 min-h-dvh flex flex-col w-full max-w-[540px] mx-auto px-4 min-[360px]:px-6 [&_button:focus-visible]:outline-white"
        inert={confirmingEarlyExit} aria-hidden={confirmingEarlyExit || undefined}>
        <header className="flex justify-between items-center" style={{ paddingTop: 'max(.75rem, env(safe-area-inset-top))' }}>
          <button onClick={onClose} disabled={busy} aria-label="退出休息模式" className="rounded-full bg-white/10 grid place-items-center w-11 h-11"><X size={21} /></button>
          <span className="text-[15px] font-medium">{isPaused ? '计时已暂停' : '休息片刻'}</span>
          <button onClick={onToggleMute} aria-label={isMuted ? '取消静音' : '静音'} aria-pressed={isMuted}
            className="rounded-full bg-white/10 grid place-items-center w-11 h-11">
            {isMuted ? <VolumeX size={20} /> : <Volume2 size={20} />}
          </button>
        </header>

        <main className="flex-1 flex flex-col text-center items-center justify-evenly gap-4 py-4">
          {nativeRestUnconfirmed ? (
            <div role="status" aria-live="polite" className="max-w-[340px] rounded-3xl p-6 bg-black/35">
              <Moon size={32} className="mx-auto mb-5 text-white/90" aria-hidden="true" />
              <h1 className="text-[20px] font-semibold">{nativeStartupTitle}</h1>
              {!operationError && <p className="mt-3 text-[15px] leading-relaxed text-white/90">{nativeStartupDescription}</p>}
            </div>
          ) : (
            <>
              <div className="relative grid place-items-center h-[clamp(144px,26dvh,222px)] w-[clamp(144px,26dvh,222px)]">
                {!reduceMotion && !isPaused && timeLeft > 0 && (
                  <motion.div aria-hidden="true" className="absolute inset-0 rounded-full"
                    animate={{ scale: [1, 1.12, 1], opacity: [0.08, 0.18, 0.08] }}
                    transition={{ duration: 7, repeat: Infinity, ease: 'easeInOut' }} style={{ background: breathColor }} />
                )}
                <svg aria-hidden="true" className="absolute inset-0 w-full h-full -rotate-90" viewBox="0 0 100 100" fill="none" strokeWidth="2.25">
                  <circle cx="50" cy="50" r="48" stroke="white" strokeOpacity=".18" />
                  <circle cx="50" cy="50" r="48" pathLength="100" stroke="#e7ffe5" strokeLinecap="round"
                    strokeDasharray="100" strokeDashoffset={100 - progress * 100} />
                </svg>
                <div className="relative">
                  <p className="text-[13px] text-white/90">{timeLeft <= 0 ? canComplete ? '可以完成休息了' : '正在核验时间' : isPaused ? '已暂停' : '剩余休息时间'}</p>
                  <span role="timer" aria-label="剩余休息时间" aria-live="off"
                    className="block mt-1 font-medium tabular-nums text-[clamp(32px,5.6dvh,48px)] tracking-tight leading-tight">
                    {formatTime(timeLeft)}
                  </span>
                </div>
              </div>

              {timeLeft <= 0 ? (
                <section className="w-full rounded-[26px] bg-[#081e21]/65 px-5 py-6">
                  <h1 className="text-[20px] font-semibold">放松一下，慢慢回来</h1>
                  <p className="mt-2 text-[15px] leading-relaxed text-white/90">
                    {isNative ? '等看到休息完成的提示，再打开受限应用。' : '点击下方按钮，记录这次休息。'}
                  </p>
                </section>
              ) : (
                <div className="w-full rounded-[26px] bg-[#081e21]/65 p-3 min-[360px]:p-5">
                  <div className="flex gap-1 items-center">
                    <button onClick={() => onSwitchActivity(-1)} disabled={busy} aria-label="上一个休息活动" className="grid place-items-center w-11 h-11 shrink-0 rounded-full bg-white/10"><ChevronLeft size={21} /></button>
                    <div className="flex-1">
                      <h1 className="flex items-center justify-center gap-2 text-[20px] font-semibold">
                        <Icon size={21} aria-hidden="true" />{activity.title}
                      </h1>
                      <p className="text-[13px] text-white/85 mt-1">{activity.desc}</p>
                    </div>
                    <button onClick={() => onSwitchActivity(1)} disabled={busy} aria-label="下一个休息活动" className="grid place-items-center w-11 h-11 shrink-0 rounded-full bg-white/10"><ChevronRight size={21} /></button>
                  </div>
                  <div className="flex justify-center gap-1.5 my-3" aria-label={`第 ${activityIdx + 1} 个休息活动，共 3 个`}>
                    {[0, 1, 2].map(index => <span key={index} className={`h-1 rounded-full ${index === activityIdx ? 'w-4 bg-white' : 'w-1 bg-white/45'}`} />)}
                  </div>
                  <div className="pt-3 border-t border-white/15">
                    <AnimatePresence mode="wait" initial={false}>
                      <motion.p key={`${activity.id}-${stepIdx}`} className="text-[17px] font-medium leading-snug"
                        initial={{ opacity: 0, x: reduceMotion ? 0 : slideDirection * 9 }} animate={{ opacity: 1, x: 0 }}
                        exit={{ opacity: 0 }} transition={{ duration: reduceMotion ? 0 : 0.15 }}>
                        {activity.steps[stepIdx]}
                      </motion.p>
                    </AnimatePresence>
                    <div className="flex items-center gap-3 mt-2 px-1 text-[13px] text-white/85">
                      <span>步骤 {stepIdx + 1}/{activity.steps.length}</span>
                      <div aria-hidden="true" className="h-1 flex-1 rounded-full bg-white/20 overflow-hidden">
                        <motion.div key={`${activity.id}-${stepIdx}`} className="h-full bg-white/80 rounded-full origin-left"
                          initial={{ scaleX: stepProgress / 100 }}
                          animate={{ scaleX: Math.min(1, stepProgress / 100 + (isPaused || reduceMotion ? 0 : 1 / 6)) }}
                          transition={{ duration: isPaused || reduceMotion ? 0 : 1, ease: 'linear' }} />
                      </div>
                    </div>
                  </div>
                  <p className="mt-2 text-[13px] text-white/85">按自己的节奏进行，不适时停止动作。</p>
                </div>
              )}
            </>
          )}
        </main>

        <footer style={{ paddingBottom: 'max(1rem, env(safe-area-inset-bottom))' }}>
          {!nativeRestUnconfirmed && (
            <div className="flex items-center gap-3 mb-2">
              <div role="progressbar" aria-label="休息进度" aria-valuemin={0} aria-valuemax={100} aria-valuenow={percent}
                className="flex-1 flex items-center justify-between text-[13px] text-white/95">
                <span>{isNative ? '完成前累计使用受限应用满 5 秒会中断' : 'Web 预览计时'}</span><span className="ml-2 tabular-nums">{percent}%</span>
              </div>
              {!isNative && timeLeft > 0 && (
                <button onClick={onTogglePause} disabled={busy} aria-label={isPaused ? '继续休息计时' : '暂停休息计时'} aria-pressed={isPaused}
                  className="flex items-center gap-1 px-3 h-11 rounded-full bg-white/15 text-[14px]">
                  {isPaused ? <><Play size={16} />继续</> : <><Pause size={16} />暂停</>}
                </button>
              )}
            </div>
          )}
          {operationError && <p role="alert" className="mb-3 rounded-xl bg-black/40 p-3 text-center text-[14px] leading-relaxed">{operationError}</p>}
          {!nativeRestUnconfirmed && timeLeft <= 0 ? (
            canComplete
              ? <button onClick={onComplete} disabled={busy} className="w-full min-h-13 rounded-2xl bg-white text-primary-dark font-bold text-[16px] flex items-center justify-center gap-2">
                  <Check size={20} />{completing ? '正在解锁...' : operationError ? '重试解锁' : '完成休息'}
                </button>
              : <p role="status" className="text-center text-[14px] py-3">休息计时正在重新核验，请稍候。</p>
          ) : (
            <button onClick={onClose} disabled={busy} className="w-full min-h-12 py-3 px-3 rounded-2xl border border-white/30 bg-black/15 text-[15px] text-center leading-relaxed">
              {closing ? '正在退出...' : !nativeRestUnconfirmed ? '提前结束（不会解锁）'
                : nativeStartPending ? '取消启动并返回' : nativeRestObserved ? '结束休息并返回' : '返回面板'}
            </button>
          )}
        </footer>
      </div>
      {confirmingEarlyExit && <RestExitDialog timeLeft={timeLeft} closing={closing} exitContext={exitContext}
        onCancel={onCancelEarlyExit} onConfirm={onConfirmEarlyExit} />}
    </div>
  );
}
