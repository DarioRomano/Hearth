import { useEffect, useState, type FormEvent } from 'react';
import { SERVER_URL } from '../lib/base';
import { Copy, RefreshCw, TriangleAlert } from 'lucide-react';
import { hearth, pb, relativeTime, type Household, type User } from '../lib/pb';
import { useRecord, useRecords, useUser } from '../lib/hooks';
import { useServerConfig } from '../App';
import { copyText, useAction } from '../ui';
import { THEMES, applyTheme, chooseDark, darkChoice, type Dark } from '../theme';
import { useGame } from '../lib/game';
import { magnet } from '../doodles';
import { dsmLink, dsmStatus, dsmUnlink, encrypted } from '../lib/dsm';
import { DsmFields, DsmNeedsHttps, noCredentials } from './DsmSignIn';
import { FriendsSection } from './Friends';
import { useBackups } from '../lib/backups';
import { fileSize } from '../lib/size';

export function HouseholdPage() {
  const user = useUser()!;
  const act = useAction();
  const config = useServerConfig();
  const household = useRecord<Household>('households', user.household);
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  const [name, setName] = useState<string | null>(null);
  const [dark, setDark] = useState(darkChoice);
  const [myName, setMyName] = useState<string | null>(null);
  if (!household) return null;

  return (
    <div style={{ maxWidth: 720 }}>
      <div className="page-head"><h1>{household.name}</h1></div>
      {config?.serverUpdate && (
        <p className="sheet small" role="status" style={{ marginBottom: 18 }}>
          <b>Hearth {config.serverUpdate} is out.</b> Whoever looks after the NAS can update it in DSM's Package Center
          {' '}(<a href={config.latest?.notes} target="_blank" rel="noreferrer">what's new</a>).
        </p>
      )}
      <div className="stack">
        <section className="sheet stack">
          <h2>Invite someone</h2>
          <p className="muted">They create an account on this Hearth server (or in the Android app) and enter this code.</p>
          <div className="row" style={{ flexWrap: 'wrap' }}>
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

        <FriendsSection />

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
          <h2>Look</h2>
          <div className="theme-picker" role="group" aria-label="Theme">
            {THEMES.map((t) => (
              <button key={t.id} className="theme-option" aria-pressed={(user.theme || 'fridge') === t.id}
                onClick={() => { applyTheme(t.id); act(() => pb.collection('users').update(user.id, { theme: t.id })); }}>
                <span className="swatch" aria-hidden>{t.swatch.map((c) => <span key={c} style={{ background: c }} />)}</span>
                <strong>{t.name}</strong>
                <span className="small muted">{t.desc}</span>
              </button>
            ))}
          </div>
          {(user.theme || 'fridge') === 'fridge' && (
            <label className="row" style={{ flexWrap: 'wrap' }}>
              <span className="grow">Dark mode<br /><span className="small muted">In this browser.</span></span>
              <select className="field" style={{ width: 'auto' }} value={dark} onChange={(e) => { const d = e.target.value as Dark; setDark(d); chooseDark(d); }}>
                <option value="device">Like this device</option>
                <option value="always">Always</option>
                <option value="never">Never</option>
              </select>
            </label>
          )}
          <label className="toggle">
            <input type="checkbox" className="check" checked={!user.hide_pets}
              onChange={(e) => act(() => pb.collection('users').update(user.id, { hide_pets: !e.target.checked }))} />
            <span>Let Haku and Milo roam around<br /><span className="small muted">Only on this account. They never block a button for long.</span></span>
          </label>
        </section>

        <DsmSection />

        <TVSection />

        <BackupSection />

        <section className="sheet stack">
          <h2>Recipe scanning</h2>
          {config?.scanEnabled
            ? <p>On. Photos are read by {config.scanWith || 'Claude'} using the API key set on the server.</p>
            : <p className="muted">Off. Whoever runs Hearth can add an Anthropic or Gemini API key on its admin page (<code>/_/</code>, Collections, settings). The Android app can still read recipes on the phone.</p>}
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

/** Which DSM account signs in to this Hearth account. */
function DsmSection() {
  const act = useAction();
  const config = useServerConfig();
  const [status, setStatus] = useState<{ username: string; canUnlink: boolean } | null>(null);
  const [creds, setCreds] = useState<typeof noCredentials | null>(null);
  const [askCode, setAskCode] = useState(false);
  const [busy, setBusy] = useState(false);
  const on = !!config?.dsmSignIn;
  useEffect(() => { if (on) dsmStatus().then(setStatus).catch(() => {}); }, [on]);
  if (!config || !on || !status) return null;

  const close = () => { setCreds(null); setAskCode(false); };
  async function connect(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    await act(async () => {
      const r = await dsmLink(creds!);
      if ('needsCode' in r) { setAskCode(true); return; }
      close();
      setStatus(await dsmStatus());
    });
    setCreds((c) => c && { ...c, code: '' });
    setBusy(false);
  }
  return (
    <section className="sheet stack">
      <h2>Sign in with DSM</h2>
      {status.username ? (
        <>
          <p>You can sign in to Hearth with your DSM account <strong>{status.username}</strong>, on the web and in the app.</p>
          {status.canUnlink && (
            <div className="row">
              <button className="btn quiet" onClick={() => {
                if (confirm('Disconnect your DSM account? You can still sign in with your email and Hearth password.')) {
                  act(async () => { await dsmUnlink(); setStatus(await dsmStatus()); }, 'DSM account disconnected');
                }
              }}>Disconnect</button>
            </div>
          )}
        </>
      ) : !encrypted ? <DsmNeedsHttps config={config} /> : creds ? (
        <form className="stack" onSubmit={connect}>
          <DsmFields value={creds} onChange={setCreds} askCode={askCode} />
          <div className="row">
            <button className="btn" disabled={busy}>{askCode ? 'Connect' : 'Continue'}</button>
            <button type="button" className="btn bare" onClick={close}>Cancel</button>
          </div>
        </form>
      ) : (
        <>
          <p className="muted">Connect your Synology account once, and use its username and password to sign in to Hearth from then on. Your email keeps working too.</p>
          <div className="row"><button className="btn quiet" onClick={() => setCreds(noCredentials)}>Connect a DSM account</button></div>
        </>
      )}
    </section>
  );
}

/** The nightly backups, for the household the NAS belongs to. */
function BackupSection() {
  const act = useAction();
  const { backups: b, reload } = useBackups();
  if (!b?.mine) return null;
  return (
    <section className="sheet stack" id="backups">
      <h2>Backups</h2>
      {!b.on ? (
        <p>Off. To have everything copied to a folder on the NAS every night, set <code>backup_folder</code> on the admin page (<code>/_/</code>, Collections, settings).</p>
      ) : (
        <>
          {b.error && <p className="backup-warning" role="status"><TriangleAlert size={18} aria-hidden /><span><b>The last backup failed.</b> {b.error}</span></p>}
          <p>{b.last
            ? <>{b.error ? 'Last good backup' : 'Last backup'}: <strong>{relativeTime(b.last)}</strong> ({fileSize(b.size)}).</>
            : 'No backup yet. The first one is made within a few minutes.'}</p>
          <p className="small muted" style={{ overflowWrap: 'anywhere' }}>
            Every night at 03:00, everything in Hearth is copied to <code>{b.folder}</code> on the NAS. The last 7 nights are kept, and one a week for about a month.
          </p>
          <div className="row">
            <button className="btn quiet" disabled={b.running} onClick={() => act(async () => { await hearth('/backups/now'); reload(); })}>
              {b.running ? 'Backing up…' : 'Back up now'}
            </button>
          </div>
        </>
      )}
    </section>
  );
}

/** Connect a TV dashboard (PiDash) to show the household's game. */
function TVSection() {
  const act = useAction();
  const { game, reload } = useGame();
  const [token, setToken] = useState<string | null>(null);
  const server = SERVER_URL;
  return (
    <section className="sheet stack">
      <h2>Show it on the TV</h2>
      <p className="muted">
        PiDash can show your quests, points and how Haku and Milo are doing on the TV, and photo-quiz answers on the TV count towards your quests.
      </p>
      <p>
        The easy way: in PiDash's settings on the TV, under <strong>Hearth</strong>, choose <strong>Connect with the Hearth app</strong>, and
        scan the code it shows with the Hearth app on your phone (Household, Scan the code on the TV). Or make a key here and type it in:
      </p>
      {token ? (
        <>
          <p>In PiDash's settings, under <strong>Hearth</strong>, enter:</p>
          <p>Address: <code>{server}</code></p>
          <p style={{ wordBreak: 'break-all' }}>Key: <code>{token}</code></p>
          <div className="row">
            <button className="btn quiet" onClick={() => act(() => copyText(token), 'Key copied')}><Copy size={18} aria-hidden />Copy key</button>
          </div>
          <p className="small muted">The key is only shown now. Making a new one disconnects the old TV.</p>
        </>
      ) : (
        <div className="row">
          <button className="btn quiet" onClick={() => act(async () => {
            if (game?.tv && !confirm('A TV is already connected. Make a new key? The old one stops working.')) return;
            const r = await hearth<{ token: string }>('/dashboard-token');
            setToken(r.token);
            reload();
          })}>{game?.tv ? 'Make a new key' : 'Make a key to type in'}</button>
          {game?.tv && (
            <button className="btn bare" onClick={() => act(async () => { await hearth('/dashboard-token', { off: true }); reload(); }, 'TV disconnected')}>
              Disconnect the TV
            </button>
          )}
        </div>
      )}
      {game?.tv && !token && <p className="small muted">A TV is connected.</p>}
    </section>
  );
}
