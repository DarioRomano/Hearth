import { expect, test } from 'vitest';
import { nameList, sentBy } from './names';

test('who a recipe is from', () => {
  expect(sentBy({ sender: 'Luca', from_name: 'Away' })).toBe('Luca (Away)');
  expect(sentBy({ sender: '', from_name: 'Away' })).toBe('Away');
});

test('who lives in a household', () => {
  expect(nameList([])).toBe('');
  expect(nameList(['Luca'])).toBe('Luca');
  expect(nameList(['Luca', 'Sofia', 'Tom'])).toBe('Luca, Sofia and Tom');
});
