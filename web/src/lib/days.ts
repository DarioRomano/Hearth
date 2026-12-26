// Days and times for the calendar, without the server (so they can be tested alone).

/** 2026-12-24 for a local date. */
export function dayKey(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

export function fromKey(s: string): Date {
  const [y, m, d] = s.split('-').map(Number);
  return new Date(y, m - 1, d);
}

/** A day some days later (or earlier). */
export function addDays(day: string, n: number): string {
  const d = fromKey(day);
  d.setDate(d.getDate() + n);
  return dayKey(d);
}

/** The last day of a stay when its first day moves: just as long as before. */
export function movedEnd(from: string, to: string, end: string): string {
  if (!end || !to) return end;
  const days = Math.round((fromKey(end).getTime() - fromKey(from).getTime()) / 86400000);
  return addDays(to, days);
}

/** The day a timed event ends: the same one, or the next when it runs past midnight. */
export function endDayOf(day: string, start: string, end: string): string {
  return end <= start ? addDays(day, 1) : day;
}

/** "15:30" from an occurrence's start (in this device's time zone). */
export function timeOf(iso?: string): string {
  if (!iso) return '';
  const d = new Date(iso);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
}

/**
 * The stored form: all-day events as the day at 00:00 UTC (a day, wherever
 * you are), timed ones as the moment.
 */
export function storeAllDay(day: string): string {
  return `${day} 00:00:00.000Z`;
}

export function storeTimed(day: string, time: string): string {
  const [y, m, d] = day.split('-').map(Number);
  const [hh, mm] = time.split(':').map(Number);
  return new Date(y, m - 1, d, hh, mm).toISOString().replace('T', ' ');
}

/** How long ago a day was: "yesterday", "3 weeks ago". The server says it the same way. */
export function agoInWords(day: string, now = new Date()): string {
  const days = Math.round((fromKey(dayKey(now)).getTime() - fromKey(day).getTime()) / 86400000);
  if (days <= 0) return 'today';
  if (days === 1) return 'yesterday';
  if (days < 14) return `${days} days ago`;
  if (days < 60) return `${Math.floor(days / 7)} weeks ago`;
  if (days < 365) return `${Math.floor(days / 30)} months ago`;
  if (days < 730) return 'over a year ago';
  return `${Math.floor(days / 365)} years ago`;
}
