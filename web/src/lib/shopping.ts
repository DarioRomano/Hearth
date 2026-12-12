import { useEffect, useState } from 'react';
import { pb, type Item } from './pb';

/** What the household often buys and isn't on this list yet, for one-tap adding. */
export function useFrequent(listId: string, items: Item[] | null): string[] {
  const [names, setNames] = useState<string[]>([]);
  // Asked again whenever what's on the list changes.
  const open = (items ?? []).filter((i) => !i.checked).map((i) => i.name).sort().join('|');
  useEffect(() => {
    let alive = true;
    pb.send<{ name: string }[]>('/api/hearth/frequent', { query: { list: listId } })
      .then((r) => { if (alive) setNames(r.map((f) => f.name).slice(0, 10)); })
      .catch(() => {});
    return () => { alive = false; };
  }, [listId, open]);
  return names;
}
