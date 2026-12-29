interface RestPolicyProps {
  standard: boolean;
  seconds: number;
  disabled?: boolean;
  native: boolean;
  onChange: (standard: boolean) => void;
}

export default function RestPolicyChoice({ standard, seconds, disabled, native, onChange }: RestPolicyProps) {
  return (
    <section className="card p-4 min-[360px]:p-5" aria-labelledby="policy-title">
      <h2 id="policy-title" className="text-[16px] font-semibold text-gray-900">暂停后，怎样重新开始？</h2>
      <div role="group" aria-label="休息方式" className="grid grid-cols-2 rounded-2xl bg-primary/5 p-1 mt-3">
        {[true, false].map(value => (
          <button type="button" key={String(value)} disabled={disabled} aria-pressed={value === standard}
            onClick={() => onChange(value)}
            className={`min-h-11 rounded-xl text-[15px] font-semibold disabled:opacity-60 ${value === standard
              ? 'text-white bg-primary' : 'text-gray-600'}`}>
            {value ? '标准' : '严格'}
          </button>
        ))}
      </div>
      <p className="mt-3 text-[14px] text-gray-700 leading-relaxed" aria-live="polite">
        {standard
          ? `锁屏或离开所选应用满 ${seconds / 60} 分钟，记录完整就重新计时。也可以跟着引导休息。`
          : `跟着引导休息 ${seconds / 60} 分钟，结束时确认。只离开应用不会解除暂停。`}
      </p>
      <p className="text-[13px] mt-2 text-gray-500 leading-relaxed">
        {native ? '只想收到通知？在首页暂停保护后，去设置里选「只提醒」。' : '网页仅供预览，锁屏和应用切换由安卓版识别。'}
      </p>
    </section>
  );
}
