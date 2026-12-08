// Haku and Milo, drawn in the app's doodle style.
// Haku: orange tabby with a white chest, muzzle and paws, pink nose; big and chill.
// Milo: silver tabby with dark stripes and an "M" on his forehead, yellow-green
// eyes; slim and busy.
import type { CSSProperties } from 'react';

export type CatName = 'haku' | 'milo';
export type Pose = 'walk' | 'run' | 'sit' | 'sleep' | 'loaf' | 'eat' | 'bongo';

type Coat = { fur: string; dark: string; light: string; nose: string; eye: string };
const COATS: Record<CatName, Coat> = {
  haku: { fur: '#E8913A', dark: '#C46A1E', light: '#FFF9F0', nose: '#F2A0A8', eye: '#B98A2E' },
  milo: { fur: '#B8B2AA', dark: '#5B5551', light: '#ECE6DC', nose: '#D99482', eye: '#C9C34A' },
};

const ink = 'var(--cat-ink, #2b1b24)';
const line = { stroke: ink, strokeWidth: 2.2, strokeLinecap: 'round' as const, strokeLinejoin: 'round' as const };

/** One cat in one pose, facing right. Flip with `facing="left"`. */
export function Cat({ name, pose, size = 96, facing = 'right', blink = true, style, className }: {
  name: CatName; pose: Pose; size?: number; facing?: 'left' | 'right'; blink?: boolean; style?: CSSProperties; className?: string;
}) {
  const c = COATS[name];
  const flip = facing === 'left' ? 'scale(-1,1) translate(-120,0)' : undefined;
  const label = name === 'haku' ? 'Haku' : 'Milo';
  return (
    <svg width={size} height={(size * 80) / 120} viewBox="0 0 120 80" className={`cat cat-${name} pose-${pose} ${className ?? ''}`}
      style={style} role="img" aria-label={label}>
      <g transform={flip}>
        {pose === 'sleep' ? <Sleeping c={c} name={name} />
          : pose === 'loaf' ? <Loaf c={c} name={name} />
            : pose === 'sit' || pose === 'eat' ? <Sitting c={c} name={name} eating={pose === 'eat'} blink={blink} />
              : <Walking c={c} name={name} running={pose === 'run'} bongo={pose === 'bongo'} blink={blink} />}
      </g>
    </svg>
  );
}

function Face({ c, name, x, y, closed, blink }: { c: Coat; name: CatName; x: number; y: number; closed?: boolean; blink?: boolean }) {
  // A head centred on (x, y), radius ~14, looking right-ish.
  return (
    <g>
      {/* ears */}
      <path {...line} fill={c.fur} d={`M${x - 11},${y - 6} L${x - 8},${y - 21} L${x + 1},${y - 12} Z`} />
      <path {...line} fill={c.fur} d={`M${x + 3},${y - 12} L${x + 12},${y - 21} L${x + 13},${y - 5} Z`} />
      <path fill={c.nose} opacity="0.7" d={`M${x - 8},${y - 9} L${x - 7},${y - 17} L${x - 2},${y - 12} Z`} />
      <path fill={c.nose} opacity="0.7" d={`M${x + 6},${y - 12} L${x + 11},${y - 17} L${x + 11},${y - 9} Z`} />
      <ellipse {...line} fill={c.fur} cx={x} cy={y} rx="15" ry="13" />
      {name === 'haku' && (
        <>
          {/* white blaze and muzzle */}
          <path fill={c.light} d={`M${x - 2},${y - 12} C${x - 5},${y - 4} ${x - 11},${y + 2} ${x - 11},${y + 6} C${x - 6},${y + 12} ${x + 6},${y + 12} ${x + 11},${y + 6} C${x + 11},${y + 2} ${x + 5},${y - 4} ${x + 2},${y - 12} Z`} />
          <path stroke={c.dark} strokeWidth="2" strokeLinecap="round" fill="none" d={`M${x - 7},${y - 9} l2,4 M${x + 7},${y - 9} l-2,4`} />
        </>
      )}
      {name === 'milo' && (
        <>
          <ellipse fill={c.light} cx={x} cy={y + 6} rx="9" ry="6" />
          {/* the tabby "M" and cheek stripes */}
          <path stroke={c.dark} strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" fill="none"
            d={`M${x - 5},${y - 5} L${x - 3},${y - 11} L${x},${y - 6} L${x + 3},${y - 11} L${x + 5},${y - 5} M${x - 14},${y + 1} l5,1 M${x - 14},${y + 5} l5,0 M${x + 14},${y + 1} l-5,1 M${x + 14},${y + 5} l-5,0`} />
        </>
      )}
      <ellipse {...line} fill="none" cx={x} cy={y} rx="15" ry="13" />
      {/* eyes */}
      {closed ? (
        <path {...line} fill="none" d={`M${x - 9},${y} q3,3 6,0 M${x + 3},${y} q3,3 6,0`} />
      ) : (
        <g className={blink ? 'cat-eyes' : undefined}>
          <ellipse fill={c.eye} cx={x - 6} cy={y - 1} rx="3.2" ry="3.6" stroke={ink} strokeWidth="1.2" />
          <ellipse fill={c.eye} cx={x + 6} cy={y - 1} rx="3.2" ry="3.6" stroke={ink} strokeWidth="1.2" />
          <ellipse fill={ink} cx={x - 6} cy={y - 1} rx="1.1" ry="2.6" />
          <ellipse fill={ink} cx={x + 6} cy={y - 1} rx="1.1" ry="2.6" />
        </g>
      )}
      <path fill={c.nose} stroke={ink} strokeWidth="1" strokeLinejoin="round" d={`M${x - 2.5},${y + 4} h5 l-2.5,2.6 Z`} />
      <path {...line} strokeWidth="1.4" fill="none" d={`M${x},${y + 6.6} q-2,2.4 -4.5,1 M${x},${y + 6.6} q2,2.4 4.5,1`} />
      {/* whiskers */}
      <path stroke={ink} strokeWidth="0.9" strokeLinecap="round" opacity="0.7" fill="none"
        d={`M${x - 8},${y + 5} l-12,-2 M${x - 8},${y + 7} l-12,2 M${x + 8},${y + 5} l12,-2 M${x + 8},${y + 7} l12,2`} />
    </g>
  );
}

function Stripes({ c, name, d }: { c: Coat; name: CatName; d: string }) {
  return <path stroke={c.dark} strokeWidth={name === 'milo' ? 2.6 : 2.2} strokeLinecap="round" fill="none" opacity={name === 'milo' ? 0.9 : 0.7} d={d} />;
}

function Walking({ c, name, running, bongo, blink }: { c: Coat; name: CatName; running: boolean; bongo: boolean; blink: boolean }) {
  const chubby = name === 'haku';
  const ry = chubby ? 17 : 14;
  const legFill = name === 'haku' ? c.light : c.fur; // Haku has white legs
  return (
    <g className={running ? 'cat-run' : bongo ? 'cat-bongo' : 'cat-walk'}>
      {/* tail */}
      <path className="cat-tail" {...line} fill="none" strokeWidth="7" stroke={ink}
        d={running ? 'M26,44 C12,40 6,34 4,26' : 'M26,44 C14,42 10,30 16,20'} />
      <path className="cat-tail" stroke={c.fur} strokeWidth="4.6" strokeLinecap="round" fill="none"
        d={running ? 'M26,44 C12,40 6,34 4,26' : 'M26,44 C14,42 10,30 16,20'} />
      {/* back legs */}
      <g className="leg leg-a"><rect {...line} fill={legFill} x="30" y="50" width="9" height="22" rx="4.5" /><ellipse fill={name === 'haku' ? c.light : c.fur} stroke={ink} strokeWidth="2" cx="35" cy="71" rx="5.5" ry="3.4" /></g>
      <g className="leg leg-b"><rect {...line} fill={legFill} x="72" y="50" width="9" height="22" rx="4.5" /><ellipse fill={name === 'haku' ? c.light : c.fur} stroke={ink} strokeWidth="2" cx="77" cy="71" rx="5.5" ry="3.4" /></g>
      {/* body */}
      <ellipse {...line} fill={c.fur} cx="55" cy="46" rx={chubby ? 33 : 31} ry={ry} />
      <path fill={c.light} d={`M${chubby ? 36 : 40},${46 + ry - 6} C50,${46 + ry + 2} 72,${46 + ry + 1} 82,${46 + ry - 9} L84,46 C70,54 52,56 ${chubby ? 36 : 40},${46 + ry - 6} Z`} />
      <Stripes c={c} name={name} d={name === 'milo'
        ? 'M40,33 q2,8 -1,14 M50,31 q3,9 0,16 M60,31 q3,9 0,15 M70,33 q2,7 0,12 M32,40 q3,4 2,8'
        : 'M42,32 q3,6 1,10 M52,30 q3,6 1,10 M62,30 q3,6 1,10 M72,32 q2,5 1,8'} />
      <ellipse {...line} fill="none" cx="55" cy="46" rx={chubby ? 33 : 31} ry={ry} />
      {/* front legs */}
      <g className="leg leg-b"><rect {...line} fill={legFill} x="40" y="52" width="9" height="20" rx="4.5" /><ellipse fill={name === 'haku' ? c.light : c.fur} stroke={ink} strokeWidth="2" cx="45" cy="71" rx="5.5" ry="3.4" /></g>
      <g className="leg leg-a"><rect {...line} fill={legFill} x="80" y="52" width="9" height="20" rx="4.5" /><ellipse fill={name === 'haku' ? c.light : c.fur} stroke={ink} strokeWidth="2" cx="85" cy="71" rx="5.5" ry="3.4" /></g>
      {/* chest */}
      {name === 'haku' && <ellipse fill={c.light} cx="84" cy="44" rx="9" ry="10" />}
      <g className="cat-head"><Face c={c} name={name} x={93} y={running ? 34 : 30} blink={blink} closed={bongo} /></g>
      {bongo && (
        <g className="bongo-hands">
          <ellipse className="hand hand-a" fill="#F6D5C0" stroke={ink} strokeWidth="2" cx="48" cy="22" rx="8" ry="5" />
          <ellipse className="hand hand-b" fill="#F6D5C0" stroke={ink} strokeWidth="2" cx="64" cy="22" rx="8" ry="5" />
        </g>
      )}
    </g>
  );
}

function Sitting({ c, name, eating, blink }: { c: Coat; name: CatName; eating: boolean; blink: boolean }) {
  return (
    <g>
      <path {...line} fill="none" strokeWidth="7" d="M44,72 C26,74 18,66 22,56" />
      <path stroke={c.fur} strokeWidth="4.6" strokeLinecap="round" fill="none" d="M44,72 C26,74 18,66 22,56" />
      <path {...line} fill={c.fur} d="M40,74 C34,56 40,36 60,34 C80,36 84,56 78,74 Z" />
      <path fill={c.light} d={name === 'haku' ? 'M50,74 C48,60 52,46 60,44 C68,46 72,60 70,74 Z' : 'M53,74 C52,62 55,50 60,48 C65,50 68,62 67,74 Z'} />
      <Stripes c={c} name={name} d={name === 'milo' ? 'M44,50 q6,3 6,10 M42,62 q6,2 7,9 M76,50 q-6,3 -6,10 M78,62 q-6,2 -7,9' : 'M44,52 q5,3 5,8 M76,52 q-5,3 -5,8'} />
      <path {...line} fill="none" d="M40,74 C34,56 40,36 60,34 C80,36 84,56 78,74 Z" />
      <ellipse fill={name === 'haku' ? c.light : c.fur} stroke={ink} strokeWidth="2" cx="52" cy="74" rx="6" ry="3.6" />
      <ellipse fill={name === 'haku' ? c.light : c.fur} stroke={ink} strokeWidth="2" cx="68" cy="74" rx="6" ry="3.6" />
      <g transform={eating ? 'translate(12,18) rotate(18 60 26)' : undefined} className={eating ? 'cat-nom' : undefined}>
        <Face c={c} name={name} x={60} y={24} closed={eating} blink={blink} />
      </g>
      {eating && (
        <g>
          <path {...line} fill="#9FC9E8" d="M76,70 h30 l-4,9 h-22 Z" />
          <ellipse fill="#C98F5A" cx="91" cy="70" rx="13" ry="2.6" />
        </g>
      )}
    </g>
  );
}

function Loaf({ c, name }: { c: Coat; name: CatName }) {
  return (
    <g className="cat-breathe">
      <path {...line} fill={c.fur} d="M22,74 C18,56 34,44 56,44 C80,44 96,54 96,74 Z" />
      {name === 'haku' && <path fill={c.light} d="M70,74 C72,62 80,56 90,58 C95,62 96,68 96,74 Z" />}
      <Stripes c={c} name={name} d={name === 'milo' ? 'M34,52 q4,6 2,12 M46,47 q4,7 2,14 M58,46 q4,7 2,14' : 'M36,52 q4,5 2,10 M48,48 q4,5 2,10 M60,47 q4,5 2,10'} />
      <path {...line} fill="none" d="M22,74 C18,56 34,44 56,44 C80,44 96,54 96,74 Z" />
      <Face c={c} name={name} x={84} y={42} closed />
    </g>
  );
}

function Sleeping({ c, name }: { c: Coat; name: CatName }) {
  // A curled-up donut, tail over the nose.
  return (
    <g className="cat-breathe">
      <ellipse {...line} fill={c.fur} cx="58" cy="58" rx="40" ry="18" />
      <Stripes c={c} name={name} d={name === 'milo'
        ? 'M30,48 q4,8 2,16 M42,43 q4,9 2,18 M56,41 q4,10 2,19 M70,42 q4,9 2,17'
        : 'M34,48 q4,6 2,12 M48,44 q4,6 2,12 M62,43 q4,6 2,12'} />
      <ellipse {...line} fill="none" cx="58" cy="58" rx="40" ry="18" />
      <g transform="translate(8,6)"><Face c={c} name={name} x={74} y={54} closed /></g>
      <path {...line} fill="none" strokeWidth="7" d="M22,64 C40,78 76,80 96,70" />
      <path stroke={c.fur} strokeWidth="4.6" strokeLinecap="round" fill="none" d="M22,64 C40,78 76,80 96,70" />
      <text x="96" y="24" fontFamily="var(--display)" fontSize="13" fontWeight="800" fill={ink} className="zzz">z z</text>
    </g>
  );
}
