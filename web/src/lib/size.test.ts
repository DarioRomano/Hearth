import { expect, test } from 'vitest';
import { fileSize } from './size';

test('sizes read like sizes', () => {
  expect(fileSize(40_000)).toBe('under 1 MB');
  expect(fileSize(84_400_000)).toBe('84 MB');
  expect(fileSize(1_250_000_000)).toBe('1.3 GB');
});
