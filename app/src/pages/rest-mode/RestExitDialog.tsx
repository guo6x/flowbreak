import { useEffect, useRef } from 'react';

import { formatTime } from './colorUtils';

export interface RestExitDialogProps {
  timeLeft: number;
  closing: boolean;
  exitContext?: 'active' | 'unconfirmed' | 'recovering';
  onCancel: () => void;
  onConfirm: () => void;
}

export default function RestExitDialog({ timeLeft, closing, exitContext = 'active', onCancel, onConfirm }: RestExitDialogProps) {
  const activeRest = exitContext === 'active';
  const unconfirmedStart = exitContext === 'unconfirmed';
  const title = activeRest
    ? '提前结束不会解锁'
    : unconfirmedStart ? '设备尚未确认休息' : '计时正在恢复核验';
  const description = activeRest
    ? timeLeft > 0
      ? `还剩 ${formatTime(timeLeft)}。提前结束将恢复之前的保护规则，本次休息不计入完成次数。`
      : '时间到了。返回休息页并点「完成休息」才会记录本次休息，直接退出将放弃本次记录。'
    : unconfirmedStart
      ? '返回时会取消本次启动请求。设备确认前不会开始计时。'
      : '计时恢复前无法完成休息。你可以继续等待，也可以结束本次休息。';

  const resume = useRef<HTMLButtonElement>(null);
  const confirm = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    const previous = document.activeElement;
    resume.current?.focus();
    return () => {
      if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    };
  }, []);

  return (
    <div role="dialog" aria-modal="true" aria-labelledby="rest-exit-title" aria-describedby="rest-exit-description"
      className="fixed inset-0 z-50 bg-[#061d19]/65 flex items-end justify-center overscroll-contain"
      onKeyDown={event => {
        if (closing) return;
        if (event.key === 'Escape') onCancel();
        if (event.key === 'Tab') {
          event.preventDefault();
          (document.activeElement === resume.current ? confirm : resume).current?.focus();
        }
      }}
      onClick={event => { if (event.target === event.currentTarget && !closing) onCancel(); }}>
      <div className="w-full max-w-[520px] max-h-[90dvh] overflow-y-auto bg-white rounded-t-[28px] text-left text-gray-900 p-6"
        style={{ paddingBottom: 'max(1.5rem, env(safe-area-inset-bottom))' }}
        role="group" aria-labelledby="rest-exit-title">
        <h2 id="rest-exit-title" className="text-[21px] font-bold">{title}</h2>
        <p id="rest-exit-description" className="text-[15px] mt-3 leading-relaxed text-gray-600">{description}</p>
        <button ref={resume} onClick={onCancel} disabled={closing} className="btn-primary w-full mt-6">
          {activeRest ? timeLeft <= 0 ? '返回休息页' : '继续休息' : '继续等待'}
        </button>
        <button ref={confirm} onClick={onConfirm} disabled={closing}
          className="w-full text-[15px] font-medium text-gray-700 min-h-12 mt-2 rounded-xl active:bg-gray-100">
          {closing ? '正在退出...' : activeRest ? '确认提前结束' : unconfirmedStart ? '取消启动并返回' : '结束休息并返回'}
        </button>
      </div>
    </div>
  );
}
