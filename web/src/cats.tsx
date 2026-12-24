// Haku and Milo, as pixel-art sprites (drawn by pixelcats.ts).
import { useEffect, useState, type CSSProperties } from 'react';
import { drawCat, drawToy, FRAMES, H, TOY_H, TOY_W, W, type CatName, type Outfit, type Pose, type ShopToy } from './pixelcats';

export type { CatName, Outfit, Pose, ShopToy };

const cache = new Map<string, string>();

/** A data URL for one frame, drawn once and kept. */
function frameUrl(name: CatName, pose: Pose, frame: number, outfit?: string | null): string {
  const key = `${name}-${pose}-${frame}-${outfit ?? ''}`;
  let url = cache.get(key);
  if (!url) {
    url = pixelsUrl(drawCat(name, pose, frame, (outfit || null) as Outfit | null), W, H, 4);
    cache.set(key, url);
  }
  return url;
}

/**
 * A picture as a data URL, each pixel `zoom` wide. Zoomed in, the browser can
 * shrink it smoothly to any size and the pixels stay even; stretched straight
 * from the grid, some would come out twice as wide as others.
 */
function pixelsUrl(px: Uint8ClampedArray, w: number, h: number, zoom = 1): string {
  const canvas = document.createElement('canvas');
  canvas.width = w;
  canvas.height = h;
  canvas.getContext('2d')!.putImageData(new ImageData(px as Uint8ClampedArray<ArrayBuffer>, w, h), 0, 0);
  if (zoom === 1) return canvas.toDataURL();
  const big = document.createElement('canvas');
  big.width = w * zoom;
  big.height = h * zoom;
  const ctx = big.getContext('2d')!;
  ctx.imageSmoothingEnabled = false;
  ctx.drawImage(canvas, 0, 0, big.width, big.height);
  return big.toDataURL();
}

/** A toy from the cats' shop, as pixel art. */
export function ToyPic({ toy, size = 48, className }: { toy: string; size?: number; className?: string }) {
  const key = `toy-${toy}`;
  let url = cache.get(key);
  if (!url) {
    url = pixelsUrl(drawToy(toy as ShopToy), TOY_W, TOY_H);
    cache.set(key, url);
  }
  return <img src={url} width={size} height={(size * TOY_H) / TOY_W} alt="" className={`pixel ${className ?? ''}`} draggable={false} />;
}

// How long each frame shows, per pose.
const FRAME_MS: Record<Pose, number> = { walk: 150, run: 80, bongo: 140, eat: 320, sleep: 1400, sit: 0, loaf: 0 };

/** One cat in one pose, facing right unless told otherwise; animated where the pose has frames. */
export function Cat({ name, pose, size = 96, facing = 'right', style, className, outfit }: {
  name: CatName; pose: Pose; size?: number; facing?: 'left' | 'right'; blink?: boolean; style?: CSSProperties; className?: string;
  /** What the cat is wearing, from the household's wardrobe. */
  outfit?: string | null;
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
      src={frameUrl(name, pose, frame % FRAMES[pose], outfit)}
      width={size}
      height={(size * H) / W}
      alt={name === 'haku' ? 'Haku' : 'Milo'}
      className={`cat pixel cat-${name} pose-${pose} ${className ?? ''}`}
      style={{ transform: facing === 'left' ? 'scaleX(-1)' : undefined, ...style }}
      draggable={false}
    />
  );
}
