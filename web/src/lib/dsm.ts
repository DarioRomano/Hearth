import type { RecordAuthResponse, RecordModel } from 'pocketbase';
import { hearth, pb, type ServerConfig } from './pb';

/** Signing in with a Synology (DSM) account; see server/hearth/dsm.go. */
export type DsmCredentials = { username: string; password: string; code?: string };
/** The first time a DSM account is used: proof that it's theirs, to connect it with. */
export type DsmTicket = { ticket: string; username: string; signupEnabled: boolean };
type Session = RecordAuthResponse<RecordModel>;
type NeedsCode = { needsCode: true };

/** A DSM password may only be typed where it travels encrypted (or doesn't travel). */
export const encrypted = window.location.protocol === 'https:' || ['localhost', '127.0.0.1'].includes(window.location.hostname);

/** The same Hearth through DSM's own web server, which speaks https. */
export function secureAddress(config: ServerConfig): string {
  return `https://${window.location.hostname}:${config.dsmHttpsPort || '5001'}/hearth/`;
}

/** Signs in and returns null, or says what's still needed. */
export async function dsmSignIn(c: DsmCredentials): Promise<NeedsCode | DsmTicket | null> {
  const r = await hearth<Session | NeedsCode | DsmTicket>('/dsm/sign-in', c);
  if (!('token' in r)) return r;
  pb.authStore.save(r.token, r.record);
  return null;
}

/** Makes a new Hearth account for the DSM account, and signs in. */
export async function dsmCreate(ticket: string, name: string) {
  const r = await hearth<Session>('/dsm/create', { ticket, name });
  pb.authStore.save(r.token, r.record);
}

/** Connects a DSM account to a Hearth account that has been here longer, and signs in. */
export async function dsmConnect(ticket: string, email: string, password: string) {
  // Not signed in on this page until it's connected, or the page would move on.
  const r = await pb.send<Session>('/api/collections/users/auth-with-password', { method: 'POST', body: { identity: email, password } });
  await pb.send('/api/hearth/dsm/link', { method: 'POST', body: { ticket }, headers: { Authorization: r.token } });
  pb.authStore.save(r.token, r.record);
}

export const dsmLink = (c: DsmCredentials) => hearth<{ username: string } | NeedsCode>('/dsm/link', c);
export const dsmUnlink = () => hearth('/dsm/unlink');
export const dsmStatus = () => pb.send<{ username: string; canUnlink: boolean }>('/api/hearth/dsm', {});
