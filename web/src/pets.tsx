// Haku and Milo wander around the app. Haku is chill: he loafs, naps, and
// now and then wanders over to eat Milo's food; click him for a bongo.
// Milo is busy: he runs, climbs onto whatever is on screen, chases Haku and
// curls up next to him; click him for a cuddle.
import { useCallback, useEffect, useRef, useState } from 'react';
import { Cat, ToyPic, type CatName, type Pose } from './cats';
import type { Wardrobe } from './lib/game';

type CatState = {
  x: number; // left, px from the viewport's left edge
  y: number; // bottom, px from the viewport's bottom edge (0 = the floor)
  pose: Pose;
  facing: 'left' | 'right';
  ms: number; // how long the current move takes
  bubble?: string;
  hearts?: number;
};

const reduced = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;
const rand = (a: number, b: number) => a + Math.random() * (b - a);
const pick = <T,>(xs: T[]) => xs[Math.floor(Math.random() * xs.length)];
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

const HAKU_BONGO = ['prrt.', '...more.', '*slow blink*', 'bong bong', 'acceptable.', '...again.'];
const MILO_CUDDLE = ['purrrrr!', 'again! again!', 'mrrp ♥', '*headbutt*', 'best day ever'];

function bounds() {
  const main = document.querySelector('.main')?.getBoundingClientRect();
  const left = main ? main.left + 12 : 12;
  const right = (main ? main.right : window.innerWidth) - 12;
  return { left, right, size: window.innerWidth < 700 ? 64 : 84 };
}

/** Somewhere on screen for Milo to climb onto: the top of a heading or card. */
function perch(size: number): { x: number; y: number } | null {
  const spots = [...document.querySelectorAll<HTMLElement>('.main h1, .sheet, .recipe-card .cover, .note-card, .spread .ingredients, .card')]
    .map((el) => el.getBoundingClientRect())
    .filter((r) => r.top > 90 && r.top < window.innerHeight - 160 && r.width > size * 1.5);
  if (!spots.length) return null;
  const r = pick(spots);
  return { x: rand(r.left, r.right - size), y: window.innerHeight - r.top - 4 };
}

export function Pets({ hidden, onPet, toys, wardrobe }: {
  hidden: boolean; onPet: (cat: CatName) => void; toys: Set<string>;
  /** What each cat wears, and its favourite toy (bought with paw points). */
  wardrobe?: Wardrobe | null;
}) {
  const [haku, setHaku] = useState<CatState>(() => ({ x: bounds().right - 110, y: 0, pose: 'loaf', facing: 'left', ms: 0 }));
  const [milo, setMilo] = useState<CatState>(() => ({ x: bounds().right - 210, y: 0, pose: 'sleep', facing: 'right', ms: 0 }));
  const hakuRef = useRef(haku);
  const miloRef = useRef(milo);
  hakuRef.current = haku;
  miloRef.current = milo;
  const busy = useRef({ haku: false, milo: false });

  const home = () => bounds().right - bounds().size - 24;
  const bowl = () => bounds().left + 30;

  // Walk or run a cat to (x, y); resolves when it gets there.
  const move = useCallback(async (name: CatName, x: number, y: number, pose: Pose = 'walk') => {
    const set = name === 'haku' ? setHaku : setMilo;
    const from = (name === 'haku' ? hakuRef : miloRef).current;
    const speed = pose === 'run' ? 0.5 : name === 'haku' ? 0.09 : 0.16; // px per ms
    const dist = Math.hypot(x - from.x, (y - from.y) * 0.6);
    const ms = Math.max(300, dist / speed);
    set({ ...from, x, y, pose, ms, facing: x < from.x ? 'left' : 'right', bubble: undefined, hearts: undefined });
    await sleep(ms);
  }, []);

  const say = (name: CatName, pose: Pose, bubble?: string, hearts?: number) => {
    (name === 'haku' ? setHaku : setMilo)((s) => ({ ...s, pose, bubble, hearts, ms: 0 }));
  };

  // Haku's day: mostly loafing, sometimes a snack that isn't his.
  useEffect(() => {
    if (hidden || reduced()) return;
    let stop = false;
    (async () => {
      await sleep(rand(4000, 9000));
      while (!stop) {
        if (!busy.current.haku && !document.hidden) {
          const night = new Date().getHours() >= 22 || new Date().getHours() < 6;
          const r = Math.random();
          if (r < 0.25 && !night) {
            busy.current.haku = true;
            await move('haku', bowl() + 50, 0);
            say('haku', 'eat', pick(['nom.', '*definitely his own bowl*', 'nom nom.']));
            // Milo notices.
            if (!busy.current.milo && miloRef.current.y === 0) {
              busy.current.milo = true;
              await move('milo', bowl() + 150, 0, 'run');
              say('milo', 'sit', 'hey! that\'s mine!');
              await sleep(4500);
              busy.current.milo = false;
            } else {
              await sleep(5000);
            }
            await move('haku', home(), 0);
            say('haku', 'loaf');
            busy.current.haku = false;
          } else if (r < 0.4) {
            say('haku', 'sit');
            await sleep(rand(5000, 9000));
            say('haku', 'loaf');
          } else {
            say('haku', night || Math.random() < 0.5 ? 'sleep' : 'loaf');
          }
        }
        await sleep(rand(22000, 50000));
      }
    })();
    return () => { stop = true; };
  }, [hidden, move]);

  // Milo's day: zoomies, climbing, chasing, cuddling up to Haku.
  useEffect(() => {
    if (hidden || reduced()) return;
    let stop = false;
    (async () => {
      await sleep(rand(2500, 5000));
      while (!stop) {
        if (!busy.current.milo && !document.hidden) {
          busy.current.milo = true;
          const { left, right, size } = bounds();
          const r = Math.random();
          if (r < 0.35) {
            await move('milo', rand(left, right - size), 0, Math.random() < 0.6 ? 'run' : 'walk');
            say('milo', 'sit');
          } else if (r < 0.6) {
            const spot = perch(size);
            if (spot) {
              await move('milo', spot.x, spot.y, 'run');
              say('milo', 'sit', Math.random() < 0.3 ? pick(['I can see everything!', 'up here!', 'mrrp?']) : undefined);
              await sleep(rand(5000, 9000));
              await move('milo', rand(left, right - size), 0, 'run');
              say('milo', 'sit');
            }
          } else if (r < 0.78 && !busy.current.haku) {
            // Chase! Haku runs off, Milo after him, then they make up.
            busy.current.haku = true;
            const hx = hakuRef.current.x;
            const target = hx > (left + right) / 2 ? left + 10 : right - size - 10;
            void move('haku', target, 0, 'run');
            await move('milo', target + (target < hx ? size * 0.9 : -size * 0.9), 0, 'run');
            say('haku', 'sit', pick(['...fine.', '*huff*']));
            say('milo', 'sit', 'tag!');
            await sleep(3500);
            await Promise.all([move('haku', home(), 0), move('milo', home() - size + 10, 0)]);
            say('haku', 'loaf');
            say('milo', 'loaf', 'cuddle time');
            busy.current.haku = false;
            await sleep(rand(8000, 15000));
          } else if (!busy.current.haku) {
            await move('milo', hakuRef.current.x - size + 12, 0);
            say('milo', 'sleep');
            await sleep(rand(12000, 25000));
          }
          busy.current.milo = false;
        }
        await sleep(rand(5000, 12000));
      }
    })();
    return () => { stop = true; };
  }, [hidden, move]);

  // Leave a card Milo is sitting on when the page scrolls.
  useEffect(() => {
    const down = () => { if (miloRef.current.y > 0) setMilo((s) => ({ ...s, y: 0, ms: 400, pose: 'run' })); };
    window.addEventListener('scroll', down, true);
    window.addEventListener('resize', down);
    return () => { window.removeEventListener('scroll', down, true); window.removeEventListener('resize', down); };
  }, []);

  // A little celebration when someone earns points (see cheer()).
  useEffect(() => {
    const onCheer = (e: Event) => {
      if (busy.current.milo || hidden) return;
      const points = (e as CustomEvent<number>).detail;
      say('milo', 'sit', points > 0 ? `+${points}!` : 'for me?! ♥', 3);
      setTimeout(() => setMilo((s) => ((s.bubble?.startsWith('+') || s.bubble?.startsWith('for me')) ? { ...s, bubble: undefined, hearts: undefined } : s)), 1800);
    };
    window.addEventListener('hearth:cheer', onCheer);
    return () => window.removeEventListener('hearth:cheer', onCheer);
  }, [hidden]);

  if (hidden) return null;

  const click = async (name: CatName) => {
    onPet(name);
    if (name === 'haku') {
      say('haku', 'bongo', pick(HAKU_BONGO));
      await sleep(2600);
      if (!busy.current.haku) say('haku', 'loaf');
    } else {
      say('milo', 'sit', pick(MILO_CUDDLE), 6);
      await sleep(2400);
      if (!busy.current.milo) setMilo((s) => ({ ...s, bubble: undefined, hearts: undefined }));
    }
  };

  const { size } = bounds();
  return (
    <div className="pets" aria-hidden={false}>
      <MiloBowl x={bowl()} size={size} />
      {toys.has('cushion') && <Cushion x={home() - 8} size={size} />}
      {wardrobe?.haku?.toy && <span className="pet-prop toy-prop" style={{ left: home() - size * 0.55 }}><ToyPic toy={wardrobe.haku.toy} size={size * 0.42} /></span>}
      {wardrobe?.milo?.toy && <span className="pet-prop toy-prop" style={{ left: bowl() + size * 0.75 }}><ToyPic toy={wardrobe.milo.toy} size={size * 0.42} /></span>}
      {(['milo', 'haku'] as const).map((name) => {
        const s = name === 'haku' ? haku : milo;
        return (
          <button
            key={name}
            className={`pet pet-${name}`}
            style={{
              left: s.x, bottom: s.y + (toys.has('cushion') && name === 'haku' && s.y === 0 && s.x > home() - 30 ? 10 : 0),
              width: size, transition: `left ${s.ms}ms linear, bottom ${s.ms}ms cubic-bezier(.3,1.5,.5,1)`,
            }}
            onClick={() => click(name)}
            title={name === 'haku' ? 'Bongo Haku' : 'Cuddle Milo'}
            aria-label={name === 'haku' ? 'Bongo Haku' : 'Cuddle Milo'}
          >
            {s.bubble && <span className="bubble">{s.bubble}</span>}
            {!!s.hearts && <span className="hearts" aria-hidden>{'♥'.repeat(s.hearts)}</span>}
            <Cat name={name} pose={s.pose} facing={s.facing} size={size} outfit={wardrobe?.[name]?.outfit} />
          </button>
        );
      })}
    </div>
  );
}

function MiloBowl({ x, size }: { x: number; size: number }) {
  const w = size * 0.55;
  return (
    <svg className="pet-prop" style={{ left: x, width: w }} viewBox="0 0 60 26" aria-hidden>
      <path d="M4,8 h52 l-7,15 h-38 Z" fill="var(--lilac, #c3a3ee)" stroke="var(--cat-ink, #2b1b24)" strokeWidth="2.2" strokeLinejoin="round" />
      <ellipse cx="30" cy="8" rx="23" ry="3.6" fill="#C98F5A" stroke="var(--cat-ink, #2b1b24)" strokeWidth="1.6" />
      <text x="30" y="20" textAnchor="middle" fontSize="8" fontWeight="800" fontFamily="var(--display)" fill="var(--cat-ink, #2b1b24)">MILO</text>
    </svg>
  );
}

function Cushion({ x, size }: { x: number; size: number }) {
  return (
    <svg className="pet-prop" style={{ left: x, width: size * 1.15 }} viewBox="0 0 100 24" aria-hidden>
      <rect x="3" y="3" width="94" height="18" rx="9" fill="var(--butter, #f7c948)" stroke="var(--cat-ink, #2b1b24)" strokeWidth="2.2" />
      <path d="M20,8 v8 M50,8 v8 M80,8 v8" stroke="var(--cat-ink, #2b1b24)" strokeWidth="1.4" opacity="0.4" />
    </svg>
  );
}

/** Tell the cats someone just earned points. */
export function cheer(points: number) {
  if (points > 0) window.dispatchEvent(new CustomEvent('hearth:cheer', { detail: points }));
}
