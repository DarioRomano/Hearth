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
 * Calls `load` again whenever something in one of `collections` changes, when
 * the live connection comes back after a drop (changes made meanwhile were
 * missed), and when the page is looked at again. Changes in quick succession
 * make one call, `delay` ms after the last.
 */
export function useLive(collections: string[], load: () => void, delay = 120, enabled = true) {
  const key = collections.join(',');
  useEffect(() => {
    if (!enabled) return;
    let timer: number | undefined;
    const again = () => { window.clearTimeout(timer); timer = window.setTimeout(load, delay); };
    const subs = key.split(',').map((c) => pb.collection(c).subscribe('*', again));
    // PB_CONNECT comes on the first connect too; only the ones after it matter.
    let connected = false;
    const reconnect = pb.realtime.subscribe('PB_CONNECT', () => { if (connected) again(); connected = true; });
    const onVisible = () => { if (document.visibilityState === 'visible') again(); };
    window.addEventListener('focus', again);
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener('focus', again);
      document.removeEventListener('visibilitychange', onVisible);
      [...subs, reconnect].forEach((s) => s.then((fn) => fn()).catch(() => {}));
    };
  }, [key, load, delay, enabled]);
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
  }, [load]);
  useLive([collection], load, 80, filter !== null);

  return { records, error, reload: load };
}

/** One record, kept live. Null while loading; undefined once it's gone. */
export function useRecord<T extends RecordModel>(collection: string, id: string | undefined): T | null | undefined {
  const [record, setRecord] = useState<T | null | undefined>(null);
  useEffect(() => {
    if (!id) return;
    setRecord(null);
    let alive = true;
    // Gone only when the server says so: a dropped connection isn't a deletion,
    // and it is tried again when the connection is back.
    const load = () =>
      pb.collection(collection).getOne<T>(id)
        .then((r) => alive && setRecord(r))
        .catch((e) => { if (alive && (e?.status === 404 || e?.status === 403)) setRecord(undefined); });
    load();
    const unsubscribe = pb.collection(collection).subscribe(id, (e) => {
      if (!alive) return;
      if (e.action === 'delete') setRecord(undefined); else setRecord(e.record as T);
    });
    let connected = false;
    const reconnect = pb.realtime.subscribe('PB_CONNECT', () => { if (connected) load(); connected = true; });
    return () => {
      alive = false;
      [unsubscribe, reconnect].forEach((s) => s.then((fn) => fn()).catch(() => {}));
    };
  }, [collection, id]);
  return record;
}
