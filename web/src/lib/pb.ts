import PocketBase, { ClientResponseError, type RecordModel } from 'pocketbase';
import { SERVER_URL } from './base';

/** The API is served from where this page is (the NAS), under /hearth behind DSM. */
export const pb = new PocketBase(SERVER_URL);
pb.autoCancellation(false);

export type Theme = 'fridge' | 'ledger' | 'strawberry';
export type User = RecordModel & { name: string; email: string; household: string; theme?: Theme | ''; hide_pets?: boolean };
export type Household = RecordModel & { name: string; invite_code: string };
export type ShoppingList = RecordModel & {
  household: string; name: string; owner: string; shared: boolean; updated: string;
};
export type Item = RecordModel & {
  list: string; name: string; quantity: string; checked: boolean; added_by: string; recipe_title: string; created: string;
  /** Where in a shop it is, worked out by the server from the name. */
  aisle?: string;
};
export type Note = RecordModel & {
  household: string; owner: string; title: string; body: string; shared: boolean; pinned: boolean; updated: string;
};
export type Ingredient = { quantity: string; name: string };
export type Recipe = RecordModel & {
  household: string; title: string; description: string; servings: string;
  ingredients: Ingredient[] | null; steps: string[] | null; tags: string[] | null;
  source: string; created_by: string; photo: string; updated: string;
  /** The household's own health rating; empty: Hearth works it out. */
  health?: 'everyday' | 'sometimes' | 'treat' | '';
};
export type PantryItem = RecordModel & {
  household: string; name: string; key: string; out_of_stock: boolean; flagged_by: string; flagged_at: string;
  /** An emoji to find it by; Hearth picks one from the name, anyone may change it. */
  icon?: string;
};
/** scanWith names what reads recipe photos on the server: "Claude" or "Gemini" ("" when off). */
export type ServerConfig = {
  scanEnabled: boolean; signupEnabled: boolean; scanWith?: string; news?: boolean;
  /** The NAS's Hearth ("1.3.0-0045"), and the newest version when the NAS is behind it. */
  version?: string; serverUpdate?: string; latest?: { version: string; notes: string };
  /** Hearth runs on a Synology NAS and can check a DSM username and password there; and DSM's https port. */
  dsmSignIn?: boolean; dsmHttpsPort?: string;
};

export function currentUser(): User | null {
  return pb.authStore.record as User | null;
}

/** POST to a Hearth route (see server/hearth/routes.go). */
export function hearth<T = unknown>(path: string, body?: unknown): Promise<T> {
  return pb.send<T>(`/api/hearth${path}`, {
    method: 'POST',
    body: body instanceof FormData ? body : JSON.stringify(body ?? {}),
    headers: body instanceof FormData ? undefined : { 'Content-Type': 'application/json' },
  });
}

/** A message a person can act on, from any API failure. */
export function errorMessage(e: unknown): string {
  if (e instanceof ClientResponseError) {
    if (e.status === 0) return "Can't reach the Hearth server. Check that the NAS is on.";
    const fieldErrors = Object.entries((e.response?.data ?? {}) as Record<string, { message?: string }>)
      .map(([field, v]) => `${field}: ${v.message}`);
    if (fieldErrors.length) return fieldErrors.join('. ');
    return e.response?.message || e.message;
  }
  return e instanceof Error ? e.message : 'Something went wrong.';
}

export function photoUrl(r: RecordModel & { photo: string }, thumb?: string): string | null {
  return r.photo ? pb.files.getURL(r, r.photo, thumb ? { thumb } : undefined) : null;
}

export function relativeTime(iso?: string): string {
  if (!iso) return '';
  const minutes = Math.round((Date.now() - new Date(iso.replace(' ', 'T')).getTime()) / 60000);
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${minutes} min ago`;
  if (minutes < 60 * 24) return `${Math.round(minutes / 60)} h ago`;
  if (minutes < 60 * 24 * 7) return `${Math.round(minutes / 1440)} d ago`;
  const then = new Date(iso.replace(' ', 'T'));
  return then.toLocaleDateString(undefined, {
    day: 'numeric', month: 'short', ...(then.getFullYear() === new Date().getFullYear() ? {} : { year: 'numeric' }),
  });
}
