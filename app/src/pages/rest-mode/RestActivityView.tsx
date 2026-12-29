// Presentational rest experience. Timing, native validation, and settlement
// remain in RestMode and useRestTimer.
import { motion, useReducedMotion } from 'framer-motion';
import { Moon, X, Check, Play, Pause, Volume2, VolumeX } from 'lucide-react';
import type { RestActivity } from './types';
import { themeGlows } from './themeData';
import { formatTime } from './colorUtils';
import RestExitDialog from './RestExitDialog';
import Landscape from '../../components/Landscape';

const modes = [
  { id: 'eye', label: '看远处' },
  { id: 'stretch', label: '松肩颈' },
  { id: 'breathe', label: '深呼吸' },
] as const;

function Exercise({ id, theme, second, active, color }: {
  id: string; theme: number; second: number; active: boolean; color: string;
}) {
  const reduced = useReducedMotion();
  // The same elapsed second drives both the voice-free text and the next motion segment.
  const amplitude = (t: number) => (1 - Math.cos(Math.PI * (t < 4 ? t / 4 : (10 - t) / 6))) / 2;
  const still = !!reduced || !active;
  const at = (n: number) => reduced ? .55 : amplitude(n);
  const wave = at(still ? second : second + 1);
  const animation = { duration: still ? 0 : 1, ease: 'linear' as const };
  return (
    <div className="relative grid w-full h-[clamp(136px,26dvh,235px)] place-items-center overflow-hidden rounded-[28px]">
      <div aria-hidden="true" className="absolute inset-0"><Landscape theme={theme} /></div>
      {id !== 'eye' && <div className="absolute inset-0 bg-[#05251e]/40" />}
      {id === 'breathe' && (
        <div role="img" aria-label="呼吸光圈，变大时吸气，变小时呼气" className="relative grid aspect-square h-[90%] place-items-center">
          <motion.div aria-hidden="true" className="absolute inset-0 rounded-full border border-white/50 bg-white/15 p-[8%]"
            initial={{ scale: .57 + .4 * at(second) }} animate={{ scale: .57 + .4 * wave }} transition={animation}>
            <div className="h-full rounded-full bg-white/20 p-[11%]">
              <div className="h-full rounded-full bg-[#e2f6e8]" style={{ boxShadow: '0 0 24px ' + color }} />
            </div>
          </motion.div>
          <span className="relative text-[16px] font-semibold text-[#173f33]">{reduced ? '呼吸' : second < 4 ? '吸气' : '呼气'}</span>
        </div>
      )}
      {id === 'stretch' && (
        <svg role="img" aria-label="轻轻提肩，呼气时慢慢放松" viewBox="0 0 220 172" fill="none"
          stroke="currentColor" strokeWidth="4.5" strokeLinecap="round" className="relative h-[94%] max-w-full">
          <circle cx="110" cy="51" r="25" />
          {[1, -1].map(sign => (
            <g key={sign} transform={sign === 1 ? undefined : 'translate(220,0) scale(-1,1)'}>
              <motion.path initial={false} animate={{ d: `M96 82 C95 ${121 - 35 * wave} 47 ${90 - 40 * wave} 47 148` }} transition={animation} />
              <motion.g initial={false} animate={{ y: -25 * wave }} transition={animation} strokeWidth="3.5">
                <path d="M30 118 V88" />
                <path d={second < 4 ? 'M22 96 L30 87 L38 96' : 'M22 110 L30 119 L38 110'} />
              </motion.g>
            </g>
          ))}
        </svg>
      )}
    </div>
  );
}


export interface RestActivityViewProps {
  selectedBackground: number;
  activity: RestActivity;
  activityIdx: number;
  phaseSeconds?: number;
  guiding?: boolean;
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

export default function RestActivityView({ selectedBackground, activity, activityIdx, slideDirection, phaseSeconds = 0, guiding = true, timeLeft, progress, breathColor, stepIdx, stepProgress, isMuted, isPaused, isNative, restClockValid = true, restTimerReady = !isNative, nativeReadyToFinish = true, nativeRestObserved = false, nativeStartPending = false, nativeBeginTokenAvailable = false, operationError, completing, confirmingEarlyExit, closing, onClose, onToggleMute, onTogglePause, onSwitchActivity, onComplete, onCancelEarlyExit, onConfirmEarlyExit }: RestActivityViewProps) {
  const reduceMotion = useReducedMotion();
  const selectedTheme = themeGlows[selectedBackground] || themeGlows[0];
  const busy = completing || closing;
  const canComplete = !isNative || (restTimerReady && restClockValid && nativeReadyToFinish);
  const nativeRestUnconfirmed = isNative && !restTimerReady;
  const nativeStartupTitle = nativeStartPending
    ? nativeBeginTokenAvailable ? '等待设备确认休息已启动' : '正在连接设备保护服务'
    : nativeRestObserved ? '正在恢复休息计时' : '休息尚未确认';
  const nativeStartupDescription = nativeStartPending
    ? '设备确认后才会开始计时。'
    : nativeRestObserved
      ? '正在核对剩余时间，确认后可以继续。'
      : '请返回面板核对保护状态。';
  const exitContext = !nativeRestUnconfirmed ? 'active'
    : nativeStartPending || !nativeRestObserved ? 'unconfirmed' : 'recovering';
  const percent = timeLeft <= 0 ? 100 : Math.min(99, Math.round(progress * 100));

  return (
    <div className="fixed inset-0 z-[100] text-white overflow-y-auto overscroll-contain"
      style={{ background: selectedTheme.baseBg }} data-testid="rest-activity-view">
      <div aria-hidden="true" className="pointer-events-none fixed inset-0 bg-gradient-to-b from-black/10 to-[#061e1b]/80" />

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
              {timeLeft > 0 && <Exercise key={activity.id} id={activity.id} theme={selectedBackground} second={phaseSeconds}
                active={guiding && !isPaused && !confirmingEarlyExit} color={breathColor} />}

              {timeLeft <= 0 ? (
                <section className="w-full text-center">
                  <div className="overflow-hidden rounded-[26px] mb-6 h-[clamp(112px,25dvh,212px)]"><Landscape theme={selectedBackground} /></div>
                  <h1 className="text-[23px] font-semibold">放松一下，慢慢回来</h1>
                  <p className="mt-3 text-[15px] leading-relaxed text-white/90">
                    {canComplete ? isNative ? '确认后会核对休息记录，下一轮从零计时。' : '记下这次休息，下一轮从零开始。'
                      : '正在等待设备确认。'}
                  </p>
                </section>
              ) : (
                <div className="w-full">
                  <h1 className="text-[23px] font-semibold">{activity.title}</h1>
                  <p className="text-[15px] text-white/85 mt-1">{activity.desc}</p>
                  <div className="grid grid-cols-3 gap-1.5 my-4" role="group" aria-label="休息方式">
                    {modes.map((mode, index) => (
                      <button key={mode.id} aria-pressed={index === activityIdx} disabled={busy}
                        onClick={() => { if (index !== activityIdx) onSwitchActivity((index - activityIdx + 3) % 3 === 1 ? 1 : -1); }}
                        className={`min-h-12 px-1 py-2 rounded-2xl text-[15px] font-semibold ${index === activityIdx ? 'bg-white text-[#153b31]' : 'bg-white/15 text-white'}`}>
                        {mode.label}
                      </button>
                    ))}
                  </div>
                  <div className="rounded-3xl bg-black/20 p-4">
                    <motion.p key={`${activity.id}-${stepIdx}`} className="text-[17px] font-medium leading-snug"
                      initial={reduceMotion ? false : { opacity: .7, x: slideDirection * 6 }}
                      animate={{ opacity: 1, x: 0 }} transition={{ duration: reduceMotion ? 0 : 0.15 }}>
                      {activity.steps[stepIdx]}
                    </motion.p>
                    <div className="flex items-center gap-3 mt-2 px-1 text-[13px] text-white/85">
                      <span>{activity.id === 'eye' ? '放松目光' : activity.id === 'stretch' ? '轻柔伸展' : '跟随呼吸'}</span>
                      <div aria-hidden="true" className="h-1 flex-1 rounded-full bg-white/20 overflow-hidden">
                        <div className="h-full bg-white/80 rounded-full origin-left" style={{ transform: `scaleX(${stepProgress / 100})` }} />
                      </div>
                    </div>
                  </div>
                  <p className="mt-3 text-[13px] text-white/85">
                    {activity.id === 'eye' ? '可以把手机放到一边。'
                      : activity.id === 'stretch' ? '按舒服的幅度活动。'
                      : reduceMotion ? '跟随文字，缓缓吸气，慢慢呼气。' : '光圈变大时吸气，变小时呼气。'}
                  </p>
                </div>
              )}
              {timeLeft > 0 && <span role="timer" aria-label="剩余休息时间" aria-live="off"
                className="text-[21px] tabular-nums text-white/90 tracking-tight">
                <span className="text-[14px]">{isPaused ? '已暂停' : '还剩'}</span> {formatTime(timeLeft)}
              </span>}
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
                  <Check size={20} />{completing ? '正在确认…' : operationError ? '重新确认' : isNative ? '完成休息，回到桌面' : '完成休息'}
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
