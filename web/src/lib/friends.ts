import { useCallback, useEffect, useState } from 'react';
import type { RecordModel } from 'pocketbase';
import { pb, type Recipe } from './pb';
import { useLive, useRecords, useUser } from './hooks';

/** A household on the same server that we swap recipes with (server/hearth/friends.go). */
export type Friend = { id: string; name: string; people: string[] };

/** A copy of a recipe another household sent, waiting to be kept or turned down. */
export type SentRecipe = RecordModel & Pick<Recipe, 'title' | 'description' | 'servings' | 'ingredients' | 'steps' | 'tags' | 'source' | 'photo'> & {
  household: string; from_name: string; sender: string; created: string;
};

/** The households we're connected with, kept live. Null while loading. */
export function useFriends(): { friends: Friend[] | null; reload: () => void } {
  const [friends, setFriends] = useState<Friend[] | null>(null);
  const load = useCallback(() => {
    pb.send<Friend[]>('/api/hearth/friends', {}).then(setFriends).catch(() => {});
  }, []);
  useEffect(load, [load]);
  useLive(['friendships'], load);
  return { friends, reload: load };
}

export function useSentRecipes(): SentRecipe[] | null {
  const user = useUser()!;
  return useRecords<SentRecipe>('sent_recipes', `household = "${user.household}"`, '-created').records;
}
