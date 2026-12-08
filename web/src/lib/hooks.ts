import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import type { RecordModel } from 'pocketbase';
import { pb, type User } from './pb';

/** The signed-in user, kept in step with the auth store. */
// authStore.record re-reads localStorage on every access, returning a new
// object each time, so keep one snapshot and replace it only on change.
let userSnapshot = pb.authStore.record as User | null;
pb.authStore.onChange(() => { userSnapshot = pb.authStore.record as User | null; });

export function useUser(): User | null {
  return useSyncExternalStore(
    (onChange) => pb.authStore.onChange(onChange),
    () => userSnapshot,
  );
}

/**
 * All records of a collection matching `filter`, kept live: any realtime
 * change in the collection triggers a refetch. Returns null while loading.
 */
export function useRecords<T extends RecordModel>(
  collection: string,
  filter: string | null,
  sort = '-updated',
): { records: T[] | null; error: string | null; reload: () => void } {
  const [records, setRecords] = useState<T[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const generation = useRef(0);

  const load = useCallback(() => {
    if (filter === null) return;
    const mine = ++generation.current;
    pb.collection(collection)
      .getFullList<T>({ filter, sort })
      .then((r) => { if (mine === generation.current) { setRecords(r); setError(null); } })
      .catch((e) => { if (mine === generation.current) setError(String(e?.message ?? e)); });
  }, [collection, filter, sort]);

  useEffect(() => {
    setRecords(null);
    load();
    if (filter === null) return;
    let timer: number | undefined;
    const unsubscribe = pb.collection(collection).subscribe('*', () => {
      window.clearTimeout(timer);
      timer = window.setTimeout(load, 80);
    });
    const onFocus = () => load();
    window.addEventListener('focus', onFocus);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener('focus', onFocus);
      unsubscribe.then((fn) => fn()).catch(() => {});
    };
  }, [collection, filter, load]);

  return { records, error, reload: load };
}

/** One record, kept live. Null while loading; undefined once it's gone. */
export function useRecord<T extends RecordModel>(collection: string, id: string | undefined): T | null | undefined {
  const [record, setRecord] = useState<T | null | undefined>(null);
  useEffect(() => {
    if (!id) return;
    setRecord(null);
    let alive = true;
    const load = () =>
      pb.collection(collection).getOne<T>(id)
        .then((r) => alive && setRecord(r))
        .catch(() => alive && setRecord(undefined));
    load();
    const unsubscribe = pb.collection(collection).subscribe(id, (e) => {
      if (!alive) return;
      if (e.action === 'delete') setRecord(undefined); else setRecord(e.record as T);
    });
    return () => { alive = false; unsubscribe.then((fn) => fn()).catch(() => {}); };
  }, [collection, id]);
  return record;
}
