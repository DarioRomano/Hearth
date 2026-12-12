// Small helpers for shopping and cooking: scaling a recipe's quantities,
// finding the timers in its steps, and the order of a shop's aisles.
// The Android app has the same rules (data/Cooking.kt).

const FRACTIONS: Record<string, number> = { '¼': 0.25, '½': 0.5, '¾': 0.75, '⅓': 1 / 3, '⅔': 2 / 3, '⅛': 0.125, '⅜': 0.375, '⅝': 0.625, '⅞': 0.875 };
const NICE: [number, string][] = [[0.25, '¼'], [1 / 3, '⅓'], [0.5, '½'], [2 / 3, '⅔'], [0.75, '¾']];

// One amount: "2", "1.5", "1,5", "1/2", "½", "1½", "1 1/2".
const AMOUNT = /(\d+\s+\d+\/\d+|\d+\/\d+|\d*[¼½¾⅓⅔⅛⅜⅝⅞]|\d+(?:[.,]\d+)?)/g;

function value(s: string): number {
  const t = s.trim();
  const mixed = /^(\d+)\s+(\d+)\/(\d+)$/.exec(t);
  if (mixed) return +mixed[1] + +mixed[2] / +mixed[3];
  const frac = /^(\d+)\/(\d+)$/.exec(t);
  if (frac) return +frac[1] / +frac[2];
  const uni = /^(\d*)([¼½¾⅓⅔⅛⅜⅝⅞])$/.exec(t);
  if (uni) return (uni[1] ? +uni[1] : 0) + FRACTIONS[uni[2]];
  return parseFloat(t.replace(',', '.'));
}

/** A number as a cook writes it: 1½, ⅓, 250, 0.3. */
export function formatAmount(n: number): string {
  if (n >= 10) return String(Math.round(n));
  const whole = Math.floor(n);
  const rest = n - whole;
  for (const [f, s] of NICE) if (Math.abs(rest - f) < 0.04) return (whole ? String(whole) : '') + s;
  if (rest < 0.04) return String(whole);
  if (rest > 0.96) return String(whole + 1);
  return String(Math.round(n * 10) / 10);
}

/** Scales every amount in a quantity: ("200g", 1.5) → "300g", ("1-2 tbsp", 2) → "2-4 tbsp". */
export function scaleQuantity(quantity: string, factor: number): string {
  if (!quantity || factor === 1 || !Number.isFinite(factor) || factor <= 0) return quantity;
  return quantity.replace(AMOUNT, (m) => {
    const v = value(m);
    return Number.isFinite(v) ? formatAmount(v * factor) : m;
  });
}

/** How many a recipe serves, from its text ("4", "Serves 4-6", "2 people"); 0 when it doesn't say. */
export function servingsOf(text: string): number {
  const m = /(\d+)/.exec(text ?? '');
  return m ? +m[1] : 0;
}

export type StepTimer = { label: string; seconds: number };

const TIME = /(\d+(?:[.,]\d+)?|[½¼¾]|an?|one|half an?)(?:\s*(?:-|–|to)\s*(\d+(?:[.,]\d+)?))?\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\b/gi;

/** The times in a step ("simmer for 20-25 minutes") as timers, the longer end of a range. */
export function timersIn(step: string): StepTimer[] {
  const out: StepTimer[] = [];
  for (const m of step.matchAll(TIME)) {
    const word = m[1].toLowerCase();
    let n = m[2] ? value(m[2]) : word === 'a' || word === 'an' || word === 'one' ? 1 : word.startsWith('half') ? 0.5 : value(m[1]);
    if (!Number.isFinite(n) || n <= 0) continue;
    const unit = m[3].toLowerCase();
    n *= unit.startsWith('h') ? 3600 : unit.startsWith('m') ? 60 : 1;
    if (n > 0 && n <= 24 * 3600) out.push({ label: m[0], seconds: Math.round(n) });
  }
  return out;
}

/** 90 → "1:30", 3725 → "1:02:05". */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.round(seconds));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), r = s % 60;
  const two = (n: number) => String(n).padStart(2, '0');
  return h ? `${h}:${two(m)}:${two(r)}` : `${m}:${two(r)}`;
}

/** Aisles in the order a shop is usually walked through (as the server names them). */
export const AISLES = ['Fruit & veg', 'Bakery', 'Dairy & eggs', 'Meat & fish', 'Cupboard', 'Frozen', 'Snacks & sweets', 'Drinks', 'Household', 'Personal care', 'Other'];

/** Groups items by aisle, in shop order, keeping each aisle's own order. */
export function byAisle<T extends { aisle?: string }>(items: T[]): [string, T[]][] {
  const groups = new Map<string, T[]>();
  for (const it of items) {
    const a = AISLES.includes(it.aisle ?? '') ? it.aisle! : 'Other';
    groups.set(a, [...(groups.get(a) ?? []), it]);
  }
  return AISLES.filter((a) => groups.has(a)).map((a) => [a, groups.get(a)!]);
}

/** Lines pasted or typed at once: one item per line, bullets and blanks left out. */
export function pastedLines(text: string): string[] {
  return text.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
}
