// Haku and Milo, as pixel-art sprites (drawn by pixelcats.ts).
import { useEffect, useState, type CSSProperties } from 'react';
import { drawCat, FRAMES, H, W, type CatName, type Pose } from './pixelcats';

export type { CatName, Pose };

const cache = new Map<string, string>();

/** A data URL for one frame, drawn once and kept. */
function frameUrl(name: CatName, pose: Pose, frame: number): string {
  const key = `${name}-${pose}-${frame}`;
  let url = cache.get(key);
  if (!url) {
    const canvas = document.createElement('canvas');
    canvas.width = W;
    canvas.height = H;
    canvas.getContext('2d')!.putImageData(new ImageData(drawCat(name, pose, frame) as Uint8ClampedArray<ArrayBuffer>, W, H), 0, 0);
    url = canvas.toDataURL();
    cache.set(key, url);
  }
  return url;
}

// How long each frame shows, per pose.
const FRAME_MS: Record<Pose, number> = { walk: 150, run: 80, bongo: 140, eat: 320, sleep: 1400, sit: 0, loaf: 0 };

/** One cat in one pose, facing right unless told otherwise; animated where the pose has frames. */
export function Cat({ name, pose, size = 96, facing = 'right', style, className }: {
  name: CatName; pose: Pose; size?: number; facing?: 'left' | 'right'; blink?: boolean; style?: CSSProperties; className?: string;
}) {
  const [frame, setFrame] = useState(0);
  useEffect(() => {
    setFrame(0);
    if (FRAMES[pose] < 2 || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const id = window.setInterval(() => setFrame((f) => (f + 1) % FRAMES[pose]), FRAME_MS[pose]);
    return () => window.clearInterval(id);
  }, [pose]);
  return (
    <img
      src={frameUrl(name, pose, frame % FRAMES[pose])}
      width={size}
      height={(size * H) / W}
      alt={name === 'haku' ? 'Haku' : 'Milo'}
      className={`cat pixel cat-${name} pose-${pose} ${className ?? ''}`}
      style={{ transform: facing === 'left' ? 'scaleX(-1)' : undefined, ...style }}
      draggable={false}
    />
  );
}
