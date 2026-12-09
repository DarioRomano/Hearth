import { useCallback, useEffect, useRef, useState } from 'react';
import { hearth, pb } from './pb';

export type Level = 'everyday' | 'sometimes' | 'treat';
export type Health = { level: Level; good?: string[]; watch?: string[]; manual?: boolean; score: number };
export type PlanMeal = {
  id: string; title: string; recipe?: string; note?: string; addedBy: string; picked: boolean; votes: string[]; health?: Health;
};
export type PlanDay = { date: string; meals: PlanMeal[]; chosen: string };
export type Alternative = { recipe: string; title: string; level: Level; why: string };
export type Hint = {
  id: string; tone: 'watch' | 'good'; text: string; meals?: string[]; tips?: string[]; alternatives?: Alternative[]; instead?: string;
};
export type WeekGoals = {
  picked: number; treats: number; everyday: number; balanced: boolean; fish: boolean; beans: boolean; fishBeans: boolean;
  balancedPaws: number; fishBeansPaws: number; swapsLeft: number; swapPaws: number; everydayPaws: number; sometimesPaws: number;
};
export type PickResult = { meal?: string; points: number; paws: number; bonuses: string[] };
export type Plan = {
  from: string; days: PlanDay[]; hints: Hint[]; ideas: Alternative[]; goals: WeekGoals;
  summary: { planned: number; everyday: number; sometimes: number; treat: number; redMeat: number; fish: number; legumes: number; unrated: number };
};

/** What each rating is called. Friendly words: it's a nudge, not a verdict. */
export const LEVEL: Record<Level, string> = { everyday: 'Everyday', sometimes: 'Now and then', treat: 'Treat' };

/** The date as the server writes it, in local time: 2026-12-08. */
export function isoDay(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

export function mondayOf(d: Date): Date {
  const m = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  m.setDate(m.getDate() - ((m.getDay() + 6) % 7));
  return m;
}

export function parseDay(s: string): Date {
  const [y, m, d] = s.split('-').map(Number);
  return new Date(y, m - 1, d);
}

/** A week of the meal plan, kept live as anyone suggests, votes or picks. */
export function usePlan(from: string): { plan: Plan | null; reload: () => void } {
  const [plan, setPlan] = useState<Plan | null>(null);
  const generation = useRef(0);
  const load = useCallback(() => {
    const mine = ++generation.current;
    pb.send<Plan>('/api/hearth/plan', { query: { from } })
      .then((p) => { if (mine === generation.current) setPlan(p); })
      .catch(() => {});
  }, [from]);
  useEffect(() => {
    setPlan(null);
    load();
    let timer: number | undefined;
    const again = () => { window.clearTimeout(timer); timer = window.setTimeout(load, 120); };
    const subs = ['meals', 'meal_votes', 'recipes'].map((c) => pb.collection(c).subscribe('*', again));
    window.addEventListener('focus', load);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener('focus', load);
      subs.forEach((s) => s.then((fn) => fn()).catch(() => {}));
    };
  }, [load]);
  return { plan, reload: load };
}

/** Every recipe's rating, for badges in the recipe book. */
export function useHealth(): Record<string, Health> {
  const [health, setHealth] = useState<Record<string, Health>>({});
  useEffect(() => {
    const load = () => pb.send<Record<string, Health>>('/api/hearth/health', {}).then(setHealth).catch(() => {});
    load();
    const sub = pb.collection('recipes').subscribe('*', () => load());
    return () => { sub.then((fn) => fn()).catch(() => {}); };
  }, []);
  return health;
}

export async function suggestMeal(household: string, user: string, day: string, title: string, recipe?: string) {
  return pb.collection('meals').create({ household, added_by: user, day, title, recipe: recipe ?? '' });
}

export function pickMeal(meal: string, picked = true) {
  return hearth<PickResult>('/plan/pick', { meal, picked });
}

/** Puts a lighter recipe on the plan instead of a meal (or on an open day), picked. */
export function swapMeal(recipe: string, instead?: string, day?: string) {
  return hearth<PickResult>('/plan/swap', { recipe, instead: instead ?? '', day: day ?? '' });
}

/** What picking earned, in words. */
export function earned(r: PickResult): string {
  const parts = [r.paws > 0 ? `+${r.paws} paw points for the cats` : '', ...r.bonuses].filter(Boolean);
  return parts.join('. ');
}

export async function toggleVote(household: string, user: string, meal: PlanMeal) {
  if (meal.votes.includes(user)) {
    const mine = await pb.collection('meal_votes').getFirstListItem(`meal = "${meal.id}" && user = "${user}"`);
    await pb.collection('meal_votes').delete(mine.id);
  } else {
    await pb.collection('meal_votes').create({ household, meal: meal.id, user });
  }
}

export function shopWeek(from: string, list: string) {
  return hearth<{ meals: number }>('/plan/shop', { from, list });
}
