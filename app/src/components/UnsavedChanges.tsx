import { useEffect, useRef, useState } from 'react';

// In the Android WebView system Back can bypass the router entirely.
export function useUnsavedChanges(dirty: boolean, saving: boolean, suspended = false) {
  const [confirming, setConfirming] = useState(false);
  useEffect(() => {
    if (suspended) return;
    const host = window as Window & { __flowbreakHandleBack?: () => boolean };
    const previous = host.__flowbreakHandleBack;
    const handle = () => {
      if (saving) return true;
      if (!dirty) return false;
      setConfirming(open => !open);
      return true;
    };
    host.__flowbreakHandleBack = handle;
    return () => {
      if (host.__flowbreakHandleBack !== handle) return;
      if (previous) host.__flowbreakHandleBack = previous;
      else delete host.__flowbreakHandleBack;
    };
  }, [dirty, saving, suspended]);

  return {
    confirming,
    requestLeave(leave: () => void) {
      if (saving) return;
      if (dirty) setConfirming(true);
      else leave();
    },
    dismiss: () => setConfirming(false),
  };
}

interface Props {
  onSave: () => void;
  onDiscard: () => void;
  onCancel: () => void;
  cannotSave?: boolean;
}

export default function UnsavedChanges({ onSave, onDiscard, onCancel, cannotSave }: Props) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = dialogRef.current!;
    const previous = document.activeElement;
    const overflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    if (dialog.showModal) dialog.showModal();
    else dialog.open = true;
    dialog.querySelector<HTMLButtonElement>('[data-resume]')?.focus();
    return () => {
      dialog.close?.();
      document.body.style.overflow = overflow;
      if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    };
  }, []);

  return (
    <dialog ref={dialogRef} aria-labelledby="unsaved-changes-title" aria-modal="true"
      onCancel={event => { event.preventDefault(); onCancel(); }}
      className="fixed inset-0 m-auto w-[calc(100%-2rem)] max-w-[410px] max-h-[88dvh] rounded-3xl p-5 bg-white text-gray-900 backdrop:bg-[#061d19]/55">
      <h2 id="unsaved-changes-title" className="text-[20px] font-bold mb-2">有未保存的修改</h2>
      <p className="text-[15px] text-gray-600 mb-5 leading-relaxed">
        {cannotSave ? '当前选择无法保存。你可以继续编辑，或放弃修改并返回。' : '离开前要保存这次修改吗？'}
      </p>
      <button onClick={onSave} disabled={cannotSave} className="btn-primary w-full disabled:opacity-50">保存并返回</button>
      <div className="grid grid-cols-2 gap-2 mt-2">
        <button onClick={onDiscard} className="min-h-12 rounded-2xl text-[15px] text-error">放弃修改</button>
        <button data-resume onClick={onCancel} className="min-h-12 rounded-2xl text-[15px] font-medium bg-gray-100">继续编辑</button>
      </div>
    </dialog>
  );
}
