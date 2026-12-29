// React-layer hook that manages the AmbientPad lifecycle and exposes a
// `stopAmbient` imperative for the completion flow.
//
// The hook creates the AmbientPad inside an effect (not during render) to
// avoid AudioContext leaks under React 18 concurrent rendering, matching
// the original implementation.

import { useEffect, useRef } from 'react';
import { AmbientPad } from './ambientAudio';

export interface UseRestAudioOptions {
  isMuted: boolean;
  isPaused: boolean;
  /** When true (showReward), the ambient pad is fully stopped. */
  stopOnReward: boolean;
}

export interface UseRestAudioResult {
  /** Imperatively stop the ambient pad (used by handleComplete). */
  stopAmbient: () => void;
}

export function useRestAudio(options: UseRestAudioOptions): UseRestAudioResult {
  const { isMuted, isPaused, stopOnReward } = options;
  const ambientPadRef = useRef<AmbientPad | null>(null);

  // No AudioContext or oscillators until the user explicitly unmutes.
  useEffect(() => {
    if (isMuted || stopOnReward || isPaused) return;
    const pad = new AmbientPad();
    ambientPadRef.current = pad;
    pad.start();
    return () => {
      pad.stop();
      if (ambientPadRef.current === pad) ambientPadRef.current = null;
    };
  }, [isMuted, isPaused, stopOnReward]);

  const stopAmbient = () => {
    if (ambientPadRef.current) {
      ambientPadRef.current.stop();
    }
  };

  return { stopAmbient };
}
