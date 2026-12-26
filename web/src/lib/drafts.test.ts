import { describe, expect, it } from 'vitest';
import { nextDraft, whereFrom } from './drafts';

describe('recipes waiting to be checked', () => {
  it('says where they are from', () => {
    expect(whereFrom({ source: "Nonna's book", file: 'old/Nonna.pdf', page: 12, last_page: 13 })).toBe("Nonna's book, pages 12 to 13");
    expect(whereFrom({ source: 'Nonna', file: 'Nonna.pdf', page: 4, last_page: 4 })).toBe('Nonna, page 4');
    expect(whereFrom({ source: 'Zia Rosa', file: 'Zia Rosa/IMG_2.jpg', page: 1, last_page: 1 })).toBe('Zia Rosa, IMG_2.jpg');
    expect(whereFrom({ source: '', file: 'card.jpg', page: 1, last_page: 1 })).toBe('card.jpg');
  });
  it('goes on to the next, and back to those that were left', () => {
    const all = [{ id: 'a' }, { id: 'b' }, { id: 'c' }];
    expect(nextDraft(all, 'a')?.id).toBe('b');
    expect(nextDraft(all, 'c')?.id).toBe('a');
    expect(nextDraft([{ id: 'a' }], 'a')).toBeUndefined();
  });
});
