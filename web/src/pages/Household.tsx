import { useState } from 'react';
import { Copy, RefreshCw } from 'lucide-react';
import { hearth, pb, type Household, type User } from '../lib/pb';
import { useRecord, useRecords, useUser } from '../lib/hooks';
import { useServerConfig } from '../App';
import { copyText, useAction } from '../ui';
import { magnet } from '../doodles';

export function HouseholdPage() {
  const user = useUser()!;
  const act = useAction();
  const config = useServerConfig();
  const household = useRecord<Household>('households', user.household);
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  const [name, setName] = useState<string | null>(null);
  const [myName, setMyName] = useState<string | null>(null);
  if (!household) return null;

  return (
    <div style={{ maxWidth: 720 }}>
      <div className="page-head"><h1>{household.name}</h1></div>
      <div className="stack">
        <section className="sheet stack">
          <h2>Invite someone</h2>
          <p className="muted">They create an account on this Hearth server (or in the Android app) and enter this code.</p>
          <div className="row">
            <span className="invite-code" aria-label="Invite code">{household.invite_code}</span>
            <button className="btn quiet" onClick={() => act(() => copyText(household.invite_code), 'Invite code copied')}>
              <Copy size={18} aria-hidden />Copy
            </button>
            <button className="btn bare" onClick={() => {
              if (confirm('Make a new code? The old one will stop working.')) act(() => hearth('/invite-code'), 'New invite code made');
            }}><RefreshCw size={18} aria-hidden />New code</button>
          </div>
        </section>

        <section className="sheet stack">
          <h2>People</h2>
          {members?.map((m) => (
            <div key={m.id} className="member">
              <span className={`avatar ${magnet(m.id)}`} aria-hidden>{(m.name || m.email).charAt(0).toUpperCase()}</span>
              <span className="grow"><strong>{m.name || m.email}</strong>{m.id === user.id && <span className="muted"> (you)</span>}</span>
              <span className="small muted">{m.email}</span>
            </div>
          ))}
        </section>

        <section className="sheet stack">
          <h2>Names</h2>
          <form className="row" onSubmit={(e) => { e.preventDefault(); if (name?.trim()) act(() => pb.collection('households').update(household.id, { name: name.trim() }), 'Household renamed').then(() => setName(null)); }}>
            <label className="label grow">Household
              <input className="field" value={name ?? household.name} onChange={(e) => setName(e.target.value)} />
            </label>
            <button className="btn quiet" disabled={name === null || !name.trim()} style={{ alignSelf: 'flex-end' }}>Rename</button>
          </form>
          <form className="row" onSubmit={(e) => { e.preventDefault(); if (myName?.trim()) act(() => pb.collection('users').update(user.id, { name: myName.trim() }), 'Name changed').then(() => setMyName(null)); }}>
            <label className="label grow">Your name
              <input className="field" value={myName ?? user.name} onChange={(e) => setMyName(e.target.value)} />
            </label>
            <button className="btn quiet" disabled={myName === null || !myName.trim()} style={{ alignSelf: 'flex-end' }}>Change</button>
          </form>
        </section>

        <section className="sheet stack">
          <h2>Recipe scanning</h2>
          {config?.scanEnabled
            ? <p>On. Photos are read by Claude using the API key set on the server.</p>
            : <p className="muted">Off. Whoever runs Hearth can add an Anthropic API key on its admin page (<code>/_/</code>, Collections, settings). The Android app can still read recipes on the phone.</p>}
        </section>

        <div className="row">
          <button className="btn quiet" onClick={() => pb.authStore.clear()}>Sign out</button>
          <span className="grow" />
          <button className="btn danger" onClick={() => {
            if (confirm(`Leave ${household.name}? You'll lose access to its lists, recipes and notes.`)) {
              act(async () => { await hearth('/leave'); await pb.collection('users').authRefresh(); });
            }
          }}>Leave household</button>
        </div>
      </div>
    </div>
  );
}
