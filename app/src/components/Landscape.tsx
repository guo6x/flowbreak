import { memo } from 'react';

export default memo(function Landscape({ theme = 0, className = '', preview = false, home = false }: {
  theme?: number;
  className?: string;
  preview?: boolean;
  home?: boolean;
}) {
  const scene = Number.isInteger(theme) && theme >= 0 && theme < 5 ? theme : 0;
  return (
    <img alt="" aria-hidden="true" draggable={false} className={`landscape ${className}`}
      src={home ? '/scenes/home-800.webp' : `/scenes/${scene}${preview ? '-small' : ''}.webp`}
      srcSet={home ? '/scenes/home-800.webp 800w, /scenes/home-1440.webp 1440w' : undefined}
      sizes={home ? '(min-width: 600px) 560px, calc(100vw - 36px)' : undefined}
      decoding={home ? 'auto' : 'async'}
      style={{ objectPosition: preview ? 'right center' : 'center' }} />
  );
});
