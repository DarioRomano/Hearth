import { useCallback, useEffect, useRef, useState } from 'react';
import { ChevronLeft, ChevronRight, X } from 'lucide-react';
import type { Ingredient, Recipe } from '../lib/pb';
import { clock, scaleQuantity, timersIn } from '../lib/cooking';

type Timer = { id: number; label: string; endsAt: number; total: number; done: boolean };

// Browsers only let a page make sound it was allowed to by a tap: the sound
// is set up when a timer is started (a tap) and used when it rings.
let audio: AudioContext | null = null;
function allowSound() {
  try {
    audio ??= new AudioContext();
    if (audio.state === 'suspended') void audio.resume();
  } catch { /* no sound here */ }
}

/** A short ring, made here rather than loaded, so it works without a sound file. */
function ring() {
  try {
    const ctx = audio;
    if (!ctx) throw new Error('no sound');
    for (let i = 0; i < 3; i++) {
      const o = ctx.createOscillator(), g = ctx.createGain();
      o.frequency.value = 880;
      o.connect(g).connect(ctx.destination);
      const t = ctx.currentTime + i * 0.45;
      g.gain.setValueAtTime(0.0001, t);
      g.gain.exponentialRampToValueAtTime(0.4, t + 0.02);
      g.gain.exponentialRampToValueAtTime(0.0001, t + 0.35);
      o.start(t);
      o.stop(t + 0.4);
    }
  } catch { /* no sound here */ }
  navigator.vibrate?.([300, 150, 300, 150, 300]);
}

/**
 * Cooking: one step at a time in large type, the screen kept on, and the
 * times in a step ("simmer for 20 minutes") one tap from a timer.
 */
export function CookMode({ recipe, factor, notes, onClose, onDone }: {
  recipe: Recipe; factor: number;
  /** What people noted the last times, shown before the first step. */
  notes: string[];
  onClose: () => void;
  /** The last step is done, rather than cooking stopped halfway. */
  onDone: () => void;
}) {
  const steps = recipe.steps?.filter((s) => s.trim()) ?? [];
  const ingredients: Ingredient[] = (recipe.ingredients ?? []).map((i) => ({ ...i, quantity: scaleQuantity(i.quantity, factor) }));
  // -1: what you need; then the steps.
  const [at, setAt] = useState(ingredients.length ? -1 : 0);
  const [timers, setTimers] = useState<Timer[]>([]);
  const [, tick] = useState(0);
  const nextId = useRef(1);

  useEffect(() => {
    document.body.classList.add('cooking');
    return () => document.body.classList.remove('cooking');
  }, []);

  // The screen stays on while cooking (where the browser allows it).
  useEffect(() => {
    let lock: { release: () => Promise<void> } | null = null;
    const keep = async () => {
      try { lock = await (navigator as Navigator & { wakeLock?: { request: (t: 'screen') => Promise<typeof lock> } }).wakeLock?.request('screen') ?? null; } catch { /* not allowed */ }
    };
    keep();
    const again = () => { if (document.visibilityState === 'visible') keep(); };
    document.addEventListener('visibilitychange', again);
    return () => { document.removeEventListener('visibilitychange', again); lock?.release().catch(() => {}); };
  }, []);

  // Timers count down, and ring when they're done.
  useEffect(() => {
    if (!timers.some((t) => !t.done)) return;
    const id = window.setInterval(() => {
      const now = Date.now();
      setTimers((ts) => ts.map((t) => {
        if (!t.done && t.endsAt <= now) { ring(); return { ...t, done: true }; }
        return t;
      }));
      tick((n) => n + 1);
    }, 500);
    return () => window.clearInterval(id);
  }, [timers]);

  const go = useCallback((d: number) => setAt((a) => Math.min(steps.length - 1, Math.max(ingredients.length ? -1 : 0, a + d))), [steps.length, ingredients.length]);
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      // Space on a focused button presses that button; only elsewhere is it "next".
      if (e.key === ' ' && (e.target as HTMLElement | null)?.closest('button, input, a')) return;
      if (e.key === 'ArrowRight' || e.key === ' ') { e.preventDefault(); go(1); }
      if (e.key === 'ArrowLeft') go(-1);
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', key);
    return () => window.removeEventListener('keydown', key);
  }, [go, onClose]);

  function start(label: string, seconds: number) {
    allowSound();
    setTimers((ts) => [...ts, { id: nextId.current++, label, total: seconds, endsAt: Date.now() + seconds * 1000, done: false }]);
  }

  const step = at >= 0 ? steps[at] : null;
  return (
    <div className="cook-mode" role="dialog" aria-label={`Cooking ${recipe.title}`}>
      <div className="row">
        <div className="grow">
          <div className="cook-count">{step === null ? 'You need' : `Step ${at + 1} of ${steps.length}`}</div>
          <h2 style={{ margin: 0 }}>{recipe.title}</h2>
        </div>
        <button className="btn bare" onClick={onClose} aria-label="Stop cooking"><X size={26} /></button>
      </div>
      <div className="cook-step">
        {at === (ingredients.length ? -1 : 0) && notes.length > 0 && (
          <div className="cook-notes">
            <h3>From last time</h3>
            <ul>{notes.map((n, i) => <li key={i}>{n}</li>)}</ul>
          </div>
        )}
        {step === null ? (
          <ul className="stack" style={{ fontSize: '1.3rem', listStyle: 'none', padding: 0 }}>
            {ingredients.map((i, n) => <li key={n}><b>{i.quantity}</b> {i.name}</li>)}
          </ul>
        ) : (
          <>
            <p>{step}</p>
            {timersIn(step).length > 0 && (
              <div className="timers">
                {timersIn(step).map((t, n) => (
                  <button key={n} className="timer-chip" onClick={() => start(t.label, t.seconds)}>Start {t.label} timer</button>
                ))}
              </div>
            )}
          </>
        )}
        {timers.length > 0 && (
          <div className="timers" aria-live="polite">
            {timers.map((t) => (
              <button key={t.id} className={'timer-chip ' + (t.done ? 'done' : 'running')}
                title={t.done ? 'Done: tap to dismiss' : 'Tap to stop'}
                onClick={() => setTimers((ts) => ts.filter((x) => x.id !== t.id))}>
                {t.done ? `${t.label}: done!` : `${t.label}: ${clock((t.endsAt - Date.now()) / 1000)}`}
              </button>
            ))}
          </div>
        )}
      </div>
      <div className="cook-nav">
        <button className="btn quiet" onClick={() => go(-1)} disabled={at <= (ingredients.length ? -1 : 0)}><ChevronLeft size={20} />Back</button>
        {at < steps.length - 1
          ? <button className="btn" onClick={() => go(1)}>Next<ChevronRight size={20} /></button>
          : <button className="btn" onClick={onDone}>Done</button>}
      </div>
    </div>
  );
}
