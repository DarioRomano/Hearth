import { useCallback, useEffect, useState } from 'react';
import { hearth, pb } from './pb';
import { useLive } from './hooks';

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
export type FeedItem = { who: string; kind: string; label: string; points: number; paws?: number; at: string };
export type Paws = { balance: number; earned: number; spent: number; week: number };
export type ShopItem = { id: string; kind: 'outfit' | 'toy'; name: string; desc: string; price: number; owned: boolean; wornBy?: 'haku' | 'milo' };
export type Wardrobe = Partial<Record<'haku' | 'milo', { outfit: string; toy: string }>>;
export type Game = {
  household: string; weekStart: string; members: Member[]; quests: Quest[];
  pets: { haku: PetMood; milo: PetMood }; toys: Toy[]; achievements: Achievement[]; feed: FeedItem[];
  questsDone: number; tv: boolean; totalPoints: number;
  paws: Paws; shop: ShopItem[]; wardrobe: Wardrobe | null;
  /** How last week went; absent before there was one. */
  recap?: Recap;
};

export type Recap = {
  week: string; dinners: number; everyday: number; treats: number; healthiest?: string;
  cooked: number; bought: number; ranOut: number; points: number; paws: number; star?: string; starPoints?: number;
};

export function buyItem(item: string) {
  return hearth<{ balance: number }>('/shop/buy', { item });
}

/** Puts an outfit on a cat or gives it a favourite toy; item "" takes it off. */
export function wearItem(cat: 'haku' | 'milo', item: string, kind?: 'outfit' | 'toy') {
  return hearth('/shop/wear', { cat, item, kind });
}

/** The household's game, kept up to date as anyone does anything. */
export function useGame(enabled = true): { game: Game | null; reload: () => void } {
  const [game, setGame] = useState<Game | null>(null);
  const load = useCallback(() => {
    pb.send<Game>('/api/hearth/game', {}).then(setGame).catch(() => {});
  }, []);
  useEffect(() => {
    if (enabled) load();
  }, [enabled, load]);
  // Purchases spend paw points; the household's wardrobe is what the cats wear.
  useLive(['activity', 'purchases', 'households', 'users'], load, 300, enabled);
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
  picked: 'picked for dinner:', picked_everyday: 'picked for dinner:', swapped: 'swapped in something lighter:',
  balanced_week: 'planned a balanced week:', fish_beans: 'got fish and beans into', shopped: 'bought the cats',
};
