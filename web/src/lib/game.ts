import { useCallback, useEffect, useRef, useState } from 'react';
import { hearth, pb } from './pb';

export type Quest = {
  id: string; title: string; desc: string; target: number; perMember: boolean;
  pets: ('haku' | 'milo')[]; treat: string; progress: number; goal: number; done: boolean;
};
export type Member = {
  id: string; name: string; xp: number; level: number; title: string; levelFrom: number; levelTo: number;
  weekPoints: number; days: number[]; streak: number; bestStreak: number; counts: Record<string, number>;
};
export type PetMood = { name: string; mood: string; line: string; happiness: number; treats: number; fan?: string };
export type Toy = { id: string; pet: 'haku' | 'milo'; name: string; desc: string; treats: number; unlocked: boolean };
export type Achievement = { id: string; title: string; desc: string; by: string[] };
export type FeedItem = { who: string; kind: string; label: string; points: number; at: string };
export type Game = {
  household: string; weekStart: string; members: Member[]; quests: Quest[];
  pets: { haku: PetMood; milo: PetMood }; toys: Toy[]; achievements: Achievement[]; feed: FeedItem[];
  questsDone: number; tv: boolean; totalPoints: number;
};

/** The household's game, kept up to date as anyone does anything. */
export function useGame(enabled = true): { game: Game | null; reload: () => void } {
  const [game, setGame] = useState<Game | null>(null);
  const timer = useRef<number>(undefined);
  const load = useCallback(() => {
    pb.send<Game>('/api/hearth/game', {}).then(setGame).catch(() => {});
  }, []);
  useEffect(() => {
    if (!enabled) return;
    load();
    const unsubscribe = pb.collection('activity').subscribe('*', () => {
      window.clearTimeout(timer.current);
      timer.current = window.setTimeout(load, 300);
    });
    return () => {
      window.clearTimeout(timer.current);
      unsubscribe.then((fn) => fn()).catch(() => {});
    };
  }, [enabled, load]);
  return { game, reload: load };
}

export function petCat(cat: 'haku' | 'milo') {
  return hearth<{ points: number }>(`/pets/${cat}`);
}

/** What a kind of activity is called in the feed. */
export const DID: Record<string, string> = {
  added: 'added', bought: 'ticked off', list: 'made the list', note: 'wrote', recipe: 'added the recipe',
  scanned: 'scanned', cooked: 'cooked', flagged: 'noticed we ran out of', restocked: 'restocked',
  bongo: 'bongoed', cuddle: 'cuddled', tv_quiz: 'got a photo-quiz question right',
  picked: 'picked for dinner:', picked_everyday: 'picked for dinner:',
};
