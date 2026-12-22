import { useCallback, useEffect, useState } from 'react';
import { pb } from './pb';
import { useLive } from './hooks';
import type { RecordModel } from 'pocketbase';
import { dayKey, timeOf } from './days';
export { dayKey, endDayOf, fromKey, movedEnd, storeAllDay, storeTimed, timeOf } from './days';

/** One event on one day (a repeating event has many), or a picked dinner. */
export type Occurrence = {
  event: string; kind: 'event' | 'dinner'; date: string; until?: string; start?: string; end?: string;
  allDay: boolean; title: string; icon: string; who: string[]; away: boolean; remind: boolean; note?: string; repeat?: string;
};

export type CalendarEvent = RecordModel & {
  household: string; title: string; icon: string; start: string; end: string; all_day: boolean;
  repeat: '' | 'weekly' | 'fortnightly' | 'monthly' | 'yearly'; until: string; who: string[];
  away: boolean; remind: boolean; note: string; created_by: string;
};

export const REPEATS: Record<string, string> = {
  '': 'Once', weekly: 'Every week', fortnightly: 'Every two weeks', monthly: 'Every month', yearly: 'Every year',
};



/** The calendar between two days, kept live. */
export function useCalendar(from: string, to: string): { days: Occurrence[] | null; reload: () => void } {
  const [days, setDays] = useState<Occurrence[] | null>(null);
  const load = useCallback(() => {
    pb.send<Occurrence[]>('/api/hearth/calendar', { query: { from, to } }).then(setDays).catch(() => {});
  }, [from, to]);
  useEffect(load, [load]);
  useLive(['events', 'meals'], load);
  return { days, reload: load };
}


/** The day and time an event record starts, as the form shows them. */
export function formOf(e: CalendarEvent): { day: string; time: string; endDay: string; endTime: string } {
  if (e.all_day) {
    return { day: e.start.slice(0, 10), time: '', endDay: e.end ? e.end.slice(0, 10) : '', endTime: '' };
  }
  const s = new Date(e.start.replace(' ', 'T'));
  const en = e.end ? new Date(e.end.replace(' ', 'T')) : null;
  return { day: dayKey(s), time: timeOf(s.toISOString()), endDay: en ? dayKey(en) : '', endTime: en ? timeOf(en.toISOString()) : '' };
}
