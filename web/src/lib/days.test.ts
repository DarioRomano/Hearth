import { expect, it } from 'vitest';
import { agoInWords, endDayOf, movedEnd } from './days';


it('keeps a stay as long when its first day moves', () => {
  expect(movedEnd('2026-12-20', '2026-12-27', '2026-12-23')).toBe('2026-12-30');
  expect(movedEnd('2026-12-20', '2026-12-27', '')).toBe('');
});
it('ends a late event the next day', () => {
  expect(endDayOf('2026-12-31', '21:00', '01:00')).toBe('2027-01-01');
  expect(endDayOf('2026-12-31', '09:00', '10:00')).toBe('2026-12-31');
});

it.each([
  ['2026-12-25', 'today'], ['2026-12-24', 'yesterday'], ['2026-12-12', '13 days ago'], ['2026-12-11', '2 weeks ago'],
  ['2026-10-20', '2 months ago'], ['2025-12-01', 'over a year ago'], ['2024-01-01', '2 years ago'],
])('%s was %s', (day, words) => expect(agoInWords(day, new Date(2026, 11, 25, 1))).toBe(words));
