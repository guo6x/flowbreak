import { memo } from 'react';

export default memo(function Landscape({ theme = 0, className = '', preview = false }: {
  theme?: number;
  className?: string;
  preview?: boolean;
}) {
  const scene = Number.isInteger(theme) && theme >= 0 && theme < 5 ? theme : 0;
  return (
    <img alt="" aria-hidden="true" draggable={false} className={`landscape ${className}`}
      src={`/scenes/${scene}${preview ? '-small' : ''}.webp`} decoding="async"
      style={{ objectPosition: preview ? 'right center' : 'center' }} />
  );
});
