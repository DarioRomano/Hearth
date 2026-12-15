// Days and times for the calendar, without the server (so they can be tested alone).

/** 2026-12-24 for a local date. */
export function dayKey(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

export function fromKey(s: string): Date {
  const [y, m, d] = s.split('-').map(Number);
  return new Date(y, m - 1, d);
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

