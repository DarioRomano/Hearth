import { expect, it } from 'vitest';
import { endDayOf, movedEnd } from './days';


it('keeps a stay as long when its first day moves', () => {
  expect(movedEnd('2026-12-20', '2026-12-27', '2026-12-23')).toBe('2026-12-30');
  expect(movedEnd('2026-12-20', '2026-12-27', '')).toBe('');
});
it('ends a late event the next day', () => {
  expect(endDayOf('2026-12-31', '21:00', '01:00')).toBe('2027-01-01');
  expect(endDayOf('2026-12-31', '09:00', '10:00')).toBe('2026-12-31');
});
