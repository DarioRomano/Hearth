// Little hand-drawn kitchen doodles for empty states and the sign-in page.
// One stroke style throughout: dark ink outlines, fridge-magnet colour fills.
import type { SVGProps } from 'react';

const ink = { stroke: 'var(--ink)', strokeWidth: 2.5, strokeLinecap: 'round', strokeLinejoin: 'round' } as const;
type P = SVGProps<SVGSVGElement> & { size?: number };
const svg = ({ size = 96, ...rest }: P) => ({ width: size, height: size, viewBox: '0 0 96 96', 'aria-hidden': true, ...rest });

/** Hearth's icon, a cat by the fire: the same drawing as the Android launcher's (ic_launcher_foreground.xml). */
export function HearthIcon({ size = 44 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="18 18 72 72" style={{ borderRadius: '24%' }} aria-hidden>
      <path fill="#ee6a4c" d="M18 18h72v72H18z" />
      <path fill="#f7c948" d="M30 80V55C30 39.5 40.5 29 54 29S78 39.5 78 55V80Z" />
      <path fill="#4b2142" d="M18 78h72v12H18z" />
      <path fill="#4b2142" d="M69.5 80H38.5C37.5 71 41 65 44.5 61.5C41.5 58.5 40.5 55 41 51L41.5 40.5L48.5 45.5C52 44.5 56 44.5 59.5 45.5L66.5 40.5L67 51C67.5 55 66.5 58.5 63.5 61.5C67 65 69.5 70.5 69.6 75.4C72.9 75.4 73.4 71.6 70.6 69.4A2.4 2.4 0 0 1 73.5 65.6C79.8 70.4 78 80 69.5 80Z" />
    </svg>
  );
}

export function Pot(p: P) {
  return (
    <svg {...svg(p)}>
      <path {...ink} className="steam" fill="none" d="M38 30c-4-5 4-8 0-14M50 30c-4-5 4-8 0-14M62 30c-4-5 4-8 0-14" />
      <path {...ink} fill="var(--tomato)" d="M20 42h56v20c0 9-7 16-16 16H36c-9 0-16-7-16-16z" />
      <path {...ink} fill="var(--tomato)" d="M16 38h64v6H16z" />
      <path {...ink} fill="none" d="M20 50h-6M76 50h6" />
      <path stroke="var(--paper)" strokeWidth={3} strokeLinecap="round" fill="none" d="M30 52v10" />
    </svg>
  );
}

export function Carrot(p: P) {
  return (
    <svg {...svg(p)}>
      <path {...ink} fill="var(--leaf)" d="M64 30c2-10 10-14 16-12-2 6-8 12-16 12zM62 28c-6-8-4-16 2-20 4 6 2 14-2 20z" />
      <path {...ink} fill="var(--orange)" d="M66 32c-4-4-12-4-18 2L18 80c-2 3 1 6 4 4l42-34c6-6 6-14 2-18z" />
      <path {...ink} fill="none" d="M44 44l6 4M36 56l5 3M30 66l4 3" />
    </svg>
  );
}

export function Lemon(p: P) {
  return (
    <svg {...svg(p)}>
      <path {...ink} fill="var(--butter)" d="M18 50c0-16 14-28 30-28s30 12 30 28-14 26-30 26-30-10-30-26z" />
      <path {...ink} fill="var(--butter)" d="M76 46l8-4M20 54l-8 4" />
      <path {...ink} fill="var(--leaf)" d="M48 22c2-8 10-12 18-10-2 8-10 12-18 10z" />
      <path stroke="var(--paper)" strokeWidth={3} strokeLinecap="round" fill="none" d="M32 40c3-4 8-7 12-7" />
    </svg>
  );
}

export function Basket(p: P) {
  return (
    <svg {...svg(p)}>
      <path {...ink} fill="none" d="M30 40c0-14 8-22 18-22s18 8 18 22" />
      <circle {...ink} cx="38" cy="38" r="8" fill="var(--tomato)" />
      <circle {...ink} cx="56" cy="36" r="9" fill="var(--butter)" />
      <path {...ink} fill="var(--lilac)" d="M14 42h68l-8 34c-1 3-3 4-6 4H28c-3 0-5-1-6-4z" />
      <path {...ink} fill="none" d="M34 52v18M48 52v18M62 52v18" />
    </svg>
  );
}

export function Notepad(p: P) {
  return (
    <svg {...svg(p)}>
      <path {...ink} fill="var(--radish)" d="M24 16h44l6 6v58H24z" transform="rotate(-6 48 48)" />
      <path {...ink} fill="none" d="M32 34h28M32 46h24M32 58h18" transform="rotate(-6 48 48)" />
      <path {...ink} fill="var(--butter)" d="M62 58l14-26 6 3-14 26-7 4z" />
    </svg>
  );
}

export function Egg(p: P) {
  return (
    <svg {...svg(p)}>
      <path {...ink} fill="var(--surface)" d="M48 14c12 0 24 22 24 38s-11 28-24 28-24-12-24-28 12-38 24-38z" />
      <path stroke="var(--line)" strokeWidth={3} strokeLinecap="round" fill="none" d="M38 34c2-5 5-9 8-11" />
    </svg>
  );
}

export function Strawberry(p: P) {
  return (
    <svg {...svg(p)}>
      <path {...ink} fill="var(--tomato)" d="M48,30 C66,26 80,36 78,52 C76,68 60,84 48,84 C36,84 20,68 18,52 C16,36 30,26 48,30 Z" />
      <path {...ink} fill="var(--leaf)" d="M48,32 L38,20 L46,24 L48,12 L50,24 L58,20 Z" />
      <path stroke="none" fill="var(--butter-soft, #fff3c9)" d="M34,46 l3,4 -3,1 Z M50,44 l3,4 -3,1 Z M62,52 l3,4 -3,1 Z M40,62 l3,4 -3,1 Z M56,66 l3,4 -3,1 Z M30,56 l2,3 -2,1 Z" />
      <path stroke="var(--paper)" strokeWidth={3} strokeLinecap="round" fill="none" d="M28,44 c2,-5 6,-8 10,-9" />
    </svg>
  );
}

/** A doodle, a short heading and a nudge: what an empty page shows. */
export function Empty({ art, title, children }: { art: React.ReactNode; title: string; children?: React.ReactNode }) {
  return (
    <div className="empty">
      <div className="empty-art">{art}</div>
      <div className="stack">
        <h2>{title}</h2>
        {children && <div className="muted">{children}</div>}
      </div>
    </div>
  );
}

const MAGNETS = ['butter', 'tomato', 'radish', 'orange', 'lilac', 'peach'] as const;
export type Magnet = (typeof MAGNETS)[number];

/** A stable fridge-magnet colour for something, from its id or name. */
export function magnet(key: string): Magnet {
  // FNV-1a, then a final mix so similar ids still spread across colours.
  let h = 0x811c9dc5;
  for (let i = 0; i < key.length; i++) h = Math.imul(h ^ key.charCodeAt(i), 0x01000193);
  h ^= h >>> 15; h = Math.imul(h, 0x2c1b3c6d); h ^= h >>> 12;
  return MAGNETS[(h >>> 0) % MAGNETS.length];
}
