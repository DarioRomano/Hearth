// What the groceries cost, from the receipts the household photographs (server/hearth/spending.go).

export type ReceiptLine = {
  text: string; name: string; price: number; unit_price?: number; unit?: string;
  match?: { kind: 'item' | 'staple'; id: string; name: string; list?: string };
};
export type Receipt = {
  id: string; shop: string; date: string; time?: string; total: number; currency: string; lines: ReceiptLine[] | null;
  /** It was in the spending already: photographed before. */
  already?: boolean;
  /** No total on the photo: it's the lines added up. */
  estimated?: boolean;
};
export type Dearer = {
  name: string; text: string; icon: string; shop: string; unit: string; was: number; now: number; since: string; percent: number;
};
export type Spending = {
  month: string; currency: string; total: number;
  /** The month before; while this month is still going (soFar), only up to the same day. */
  before: number; soFar: boolean; months: { month: string; total: number }[];
  dearer: Dearer[]; other: { currency: string; total: number }[]; receipts: Receipt[]; first: string;
};

export function money(n: number, currency: string, whole = false): string {
  try {
    return new Intl.NumberFormat(undefined, { style: 'currency', currency, ...(whole ? { maximumFractionDigits: 0 } : {}) }).format(n);
  } catch {
    return `${n.toFixed(whole ? 0 : 2)} ${currency}`; // not a currency the browser knows
  }
}

/** "2026-12" and some months on (or back). */
export function addMonths(month: string, n: number): string {
  const [y, m] = month.split('-').map(Number);
  const at = y * 12 + (m - 1) + n;
  return `${Math.floor(at / 12)}-${String((at % 12) + 1).padStart(2, '0')}`;
}

export function thisMonth(now = new Date()): string {
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
}

export function monthName(month: string, style: 'long' | 'short' = 'long', withYear = false): string {
  const [y, m] = month.split('-').map(Number);
  return new Intl.DateTimeFormat(undefined, { month: style, ...(withYear ? { year: 'numeric' } : {}) }).format(new Date(y, m - 1, 1));
}

/** How the month compares with the one before, in words; "" when there's nothing to compare with. */
export function compared(s: Spending): string {
  if (!s.before) return '';
  const before = monthName(addMonths(s.month, -1));
  const than = s.soFar ? `by this day in ${before}` : `in ${before}`;
  const diff = Math.round((s.total - s.before) * 100) / 100;
  if (Math.abs(diff) < 1) return `About the same as ${than}`;
  return `${money(Math.abs(diff), s.currency)} ${diff > 0 ? 'more' : 'less'} than ${than}`;
}

/** Round numbers for the chart's axis, from 0 to just above the highest. */
export function axisSteps(max: number): number[] {
  if (max <= 0) return [0, 1];
  const rough = max / 3;
  const pow = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 5, 10].map((k) => k * pow).find((s) => s >= rough)!;
  const steps = [0];
  while (steps[steps.length - 1] < max) steps.push(steps.length * step);
  return steps;
}

/** An amount as it's typed: "12,50" and "12.50" are the same. Null when it isn't one. */
export function amount(text: string): number | null {
  const t = text.trim().replace(/[^\d.,-]/g, '');
  const decimal = Math.max(t.lastIndexOf(','), t.lastIndexOf('.'));
  // "1.234" is a thousand and more; "1.23" isn't.
  const cut = decimal >= 0 && t.length - decimal - 1 <= 2 ? decimal : t.length;
  const n = Number(t.slice(0, cut).replace(/[.,]/g, '') + '.' + (t.slice(cut + 1) || '0'));
  return t === '' || !Number.isFinite(n) ? null : n;
}
