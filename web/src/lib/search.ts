import type { Recipe } from './pb';
import { normalizeTag } from './names';

export function recipeTags(r: Recipe): string[] {
  return [...new Set((r.tags ?? []).map(normalizeTag).filter(Boolean))];
}

/** Recipes carrying every selected tag and matching every word of the query. */
export function filterRecipes(recipes: Recipe[], query: string, tags: Set<string>): Recipe[] {
  const words = query.toLowerCase().split(/\s+/).filter(Boolean).map((w) => w.replace(/^#/, ''));
  return recipes
    .filter((r) => {
      const own = new Set(recipeTags(r));
      for (const t of tags) if (!own.has(t)) return false;
      if (!words.length) return true;
      const hay = [r.title, r.description, ...own, ...(r.ingredients ?? []).map((i) => i.name)].join('\n').toLowerCase();
      return words.every((w) => hay.includes(w));
    })
    .sort((a, b) => a.title.localeCompare(b.title));
}

/** Every tag in use, most used first. */
export function allTags(recipes: Recipe[]): string[] {
  const count = new Map<string, number>();
  for (const r of recipes) for (const t of recipeTags(r)) count.set(t, (count.get(t) ?? 0) + 1);
  return [...count.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])).map(([t]) => t);
}
