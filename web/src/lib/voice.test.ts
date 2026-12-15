import { describe, expect, it } from 'vitest';
import { spokenItems } from './voice';
import { dayKey, fromKey, storeAllDay } from './days';

describe('adding by voice', () => {
  it('splits what was said into items', () => {
    expect(spokenItems('Milk, eggs and two loaves of bread.')).toEqual(['Milk', 'eggs', 'two loaves of bread']);
    expect(spokenItems('Milch und Eier')).toEqual(['Milch', 'Eier']);
    expect(spokenItems('latte e uova')).toEqual(['latte', 'uova']);
    expect(spokenItems('olive oil')).toEqual(['olive oil']);
  });
});

describe('calendar days', () => {
  it('keeps all-day events on their day', () => {
    expect(storeAllDay('2026-12-24')).toBe('2026-12-24 00:00:00.000Z');
    expect(dayKey(fromKey('2027-02-28'))).toBe('2027-02-28');
  });
});
