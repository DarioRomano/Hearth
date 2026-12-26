import { describe, expect, it } from 'vitest';
import { addMonths, amount, axisSteps, compared, money, thisMonth, type Spending } from './spending';

const month = (s: Partial<Spending>): Spending => ({
  month: '2026-12', currency: 'EUR', total: 100, before: 80, soFar: false, months: [], dearer: [], other: [], receipts: [], first: '2026-10', ...s,
});

describe('spending', () => {
  it('counts months over the new year', () => {
    expect(addMonths('2026-12', 1)).toBe('2027-01');
    expect(addMonths('2027-01', -1)).toBe('2026-12');
    expect(addMonths('2026-03', -14)).toBe('2025-01');
    expect(thisMonth(new Date(2026, 0, 31))).toBe('2026-01');
  });
  it('compares with the month before', () => {
    expect(compared(month({}))).toMatch(/20.00 more than in November/);
    expect(compared(month({ total: 50, soFar: true }))).toMatch(/30.00 less than by this day in November/);
    expect(compared(month({ total: 80.4 }))).toBe('About the same as in November');
    expect(compared(month({ before: 0 }))).toBe('');
  });
  it('has round numbers on the axis', () => {
    expect(axisSteps(312)).toEqual([0, 200, 400]);
    expect(axisSteps(90)).toEqual([0, 50, 100]);
    expect(axisSteps(0)).toEqual([0, 1]);
  });
  it('reads an amount as it is typed', () => {
    expect(['12,50', '12.50', '€ 1.234,5', '1,234.50', '1.234', '-3', '7'].map(amount)).toEqual([12.5, 12.5, 1234.5, 1234.5, 1234, -3, 7]);
    expect([amount(''), amount('abc')]).toEqual([null, null]);
  });
  it('shows a currency nobody knows', () => {
    expect(money(3, 'X1')).toBe('3.00 X1');
  });
});
