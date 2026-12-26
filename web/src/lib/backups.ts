import { useCallback, useEffect, useState } from 'react';
import { pb } from './pb';

/** How the nightly backups are doing (server/hearth/backups.go). Only the household the server belongs to sees more than `mine: false`. */
export type Backups = {
  mine: boolean; on: boolean; running: boolean; folder?: string;
  last?: string; size?: number;
  /** Why the last try failed, in plain words. */
  error?: string;
};

/** Asked on opening, every ten minutes, and every two seconds while one is being made. */
export function useBackups(): { backups: Backups | null; reload: () => void } {
  const [backups, setBackups] = useState<Backups | null>(null);
  const reload = useCallback(() => {
    pb.send<Backups>('/api/hearth/backups', {}).then(setBackups).catch(() => {});
  }, []);
  const running = !!backups?.running;
  useEffect(() => {
    reload();
    const id = window.setInterval(reload, running ? 2000 : 600_000);
    return () => window.clearInterval(id);
  }, [reload, running]);
  return { backups, reload };
}
