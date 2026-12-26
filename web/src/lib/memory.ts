import { useCallback, useEffect, useState } from 'react';
import type { RecordModel } from 'pocketbase';
import { hearth, pb } from './pb';
import { useLive } from './hooks';

export { agoInWords } from './days';

export type Verdict = 'up' | 'down' | '';
/** What the household remembers about a recipe (see server/hearth/memory.go). */
export type Memory = {
  /** The day it was last cooked, and on how many days it was. */
  last?: string; times: number;
  /** Who likes it, and who doesn't. */
  up: string[]; down: string[];
  favourite: boolean;
};
/** One time someone cooked a recipe, with their note for next time. */
export type Cooking = RecordModel & { recipe: string; user: string; day: string; note: string };

/** Every recipe that was cooked or rated, by recipe id; null until the server has answered. */
export function useMemory(): Record<string, Memory> | null {
  const [memory, setMemory] = useState<Record<string, Memory> | null>(null);
  const load = useCallback(() => {
    pb.send<Record<string, Memory>>('/api/hearth/memory', {}).then(setMemory).catch(() => {});
  }, []);
  useEffect(load, [load]);
  useLive(['cookings', 'recipe_ratings'], load);
  return memory;
}

/** Your own thumb for a recipe. */
export function verdictOf(memory: Memory | undefined, user: string): Verdict {
  return memory?.up.includes(user) ? 'up' : memory?.down.includes(user) ? 'down' : '';
}

export function rateRecipe(recipe: string, verdict: Verdict) {
  return hearth(`/recipes/${recipe}/rate`, { verdict });
}

/** Remembers that you cooked it today. Again the same day only changes the note or thumb that's given. */
export function cookedRecipe(recipe: string, more: { note?: string; verdict?: Verdict } = {}) {
  return hearth<{ points: number; already?: boolean }>(`/recipes/${recipe}/cooked`, more);
}
