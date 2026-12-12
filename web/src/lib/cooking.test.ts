import { describe, expect, it } from 'vitest';
import { byAisle, clock, formatAmount, pastedLines, scaleQuantity, servingsOf, timersIn } from './cooking';

describe('scaling a recipe', () => {
  it('scales every amount and keeps the units', () => {
    expect(scaleQuantity('200g', 1.5)).toBe('300g');
    expect(scaleQuantity('1/2 tsp', 2)).toBe('1 tsp');
    expect(scaleQuantity('1½ cups', 2)).toBe('3 cups');
    expect(scaleQuantity('1-2 tbsp', 2)).toBe('2-4 tbsp');
    expect(scaleQuantity('3 cloves', 0.5)).toBe('1½ cloves');
    expect(scaleQuantity('1 1/2 cups', 2)).toBe('3 cups');
    expect(scaleQuantity('400 ml', 0.75)).toBe('300 ml');
    expect(scaleQuantity('a pinch', 2)).toBe('a pinch');
    expect(scaleQuantity('2', 1)).toBe('2');
  });
  it('writes amounts as a cook would', () => {
    expect(formatAmount(0.333)).toBe('⅓');
    expect(formatAmount(2.5)).toBe('2½');
    expect(formatAmount(1.2)).toBe('1.2');
    expect(formatAmount(12.4)).toBe('12');
  });
  it('reads how many it serves', () => {
    expect(servingsOf('Serves 4-6')).toBe(4);
    expect(servingsOf('2 people')).toBe(2);
    expect(servingsOf('')).toBe(0);
  });
});

describe('timers in steps', () => {
  it('finds times, the longer end of a range', () => {
    expect(timersIn('Simmer for 20-25 minutes, then rest 5 mins.').map((t) => t.seconds)).toEqual([1500, 300]);
    expect(timersIn('Bake for 1 hour.')[0].seconds).toBe(3600);
    expect(timersIn('Leave for half an hour')[0].seconds).toBe(1800);
    expect(timersIn('Boil 90 seconds')[0].seconds).toBe(90);
    expect(timersIn('Serve at once.')).toEqual([]);
  });
  it('shows time left', () => {
    expect(clock(90)).toBe('1:30');
    expect(clock(3725)).toBe('1:02:05');
  });
});

describe('shopping', () => {
  it('groups by aisle in shop order', () => {
    const groups = byAisle([{ aisle: 'Drinks' }, { aisle: 'Fruit & veg' }, { aisle: '' }, { aisle: 'Fruit & veg' }]);
    expect(groups.map(([a, items]) => `${a}:${items.length}`)).toEqual(['Fruit & veg:2', 'Drinks:1', 'Other:1']);
  });
  it('takes pasted lines one by one', () => {
    expect(pastedLines('milk\n\n 2 eggs \r\nbread')).toEqual(['milk', '2 eggs', 'bread']);
  });
});
