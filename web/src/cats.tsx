// Haku and Milo as animated pictures (drawn by inkcats.ts).
import { useEffect, useState, type CSSProperties } from 'react';
import { drawCat, drawToy, FRAMES, H, SHOP_TOYS, TOY_H, TOY_W, W, type CatName, type Outfit, type Pose, type ShopToy } from './inkcats';

export type { CatName, Outfit, Pose, ShopToy };

const cache = new Map<string, string>();

/** An SVG as a data URL, drawn once and kept. */
function pictureUrl(key: string, draw: () => string): string {
  let url = cache.get(key);
  if (!url) {
    url = `data:image/svg+xml,${encodeURIComponent(draw())}`;
    cache.set(key, url);
  }
  return url;
}

function frameUrl(name: CatName, pose: Pose, frame: number, outfit?: string | null): string {
  return pictureUrl(`${name}-${pose}-${frame}-${outfit ?? ''}`, () => drawCat(name, pose, frame, (outfit || null) as Outfit | null));
}

/** A toy from the cats' shop. */
export function ToyPic({ toy, size = 48, className }: { toy: string; size?: number; className?: string }) {
  if (!(SHOP_TOYS as string[]).includes(toy)) return null;
  const url = pictureUrl(`toy-${toy}`, () => drawToy(toy as ShopToy));
  return <img src={url} width={size} height={(size * TOY_H) / TOY_W} alt="" className={className} draggable={false} />;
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
      className={`cat cat-${name} pose-${pose} ${className ?? ''}`}
      style={{ transform: facing === 'left' ? 'scaleX(-1)' : undefined, ...style }}
      draggable={false}
    />
  );
}
