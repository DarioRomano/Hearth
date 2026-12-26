import type { RecordModel } from 'pocketbase';
import type { Ingredient } from './pb';

/** A recipe read from a scan in the recipe inbox, waiting to be checked (server/hearth/inbox.go). */
export type WaitingRecipe = RecordModel & {
  household: string; title: string; description: string; servings: string;
  ingredients: Ingredient[] | null; steps: string[] | null; tags: string[] | null;
  /** The book: the PDF's or the folder's name. */
  source: string;
  file: string; page: number; last_page: number;
  pictures: string[]; pdf: string;
};

/** A file in the inbox, and how far Hearth got with it. */
export type InboxFile = RecordModel & {
  path: string; pages: number; next_page: number; status: 'waiting' | 'done' | 'failed' | 'gone'; problem: string; recipes: number;
};

export type Inbox = {
  /** Only the first household on a server has the inbox; for others the rest is empty. */
  mine: boolean;
  folder: string; problem: string; scanWith: string; reading: boolean; waiting: number; perNight: number;
};

/** Book by book, in the order of their pages. */
export const DRAFT_ORDER = 'source,file,page,created';

/** "Nonna's book, pages 12 to 13" */
export function whereFrom(d: Pick<WaitingRecipe, 'source' | 'file' | 'page' | 'last_page'>): string {
  const name = d.file.split('/').pop() ?? '';
  if (!/\.pdf$/i.test(name)) return d.source ? `${d.source}, ${name}` : name;
  const pages = d.last_page > d.page ? `pages ${d.page} to ${d.last_page}` : `page ${d.page}`;
  return `${d.source || name}, ${pages}`;
}

/** The draft to check after this one: the next in the list, or else the first. */
export function nextDraft<T extends { id: string }>(drafts: T[], id: string): T | undefined {
  const i = drafts.findIndex((d) => d.id === id);
  const rest = drafts.filter((d) => d.id !== id);
  return i < 0 ? rest[0] : rest[i] ?? rest[0];
}
