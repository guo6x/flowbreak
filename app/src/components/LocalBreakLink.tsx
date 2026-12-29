import { useRef, useState } from 'react';
import { ArrowUpRight, Timer } from 'lucide-react';
import { NativeFlow } from '../backend/nativeFlow';

export default function LocalBreakLink() {
  const opening = useRef(false);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const open = async () => {
    if (opening.current) return;
    opening.current = true;
    setBusy(true);
    setFailed(false);
    try {
      await NativeFlow.openLocalBreak();
    } catch {
      setFailed(true);
    } finally {
      opening.current = false;
      setBusy(false);
    }
  };
  return (
    <div className="mb-4">
      <button type="button" onClick={open} disabled={busy}
        className="w-full flex items-center gap-3 p-4 text-left rounded-[20px] bg-[#dcefe3] text-primary-dark">
        <Timer size={22} aria-hidden="true" className="shrink-0" />
        <span className="flex-1">
          <span className="block text-[16px] font-semibold">自由休息与后台检查</span>
          <span className="block mt-1 text-[13px] leading-relaxed">无需授权，结束后可选择保存，不改变保护状态</span>
        </span>
        <ArrowUpRight size={19} aria-hidden="true" className="shrink-0" />
      </button>
      {failed && <p role="alert" className="text-[14px] text-error mt-2">暂时无法打开自由休息，请稍后重试。</p>}
    </div>
  );
}
