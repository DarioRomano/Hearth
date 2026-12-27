import { useState, type FormEvent } from 'react';
import { dsmConnect, dsmCreate, dsmSignIn, encrypted, secureAddress, type DsmCredentials, type DsmTicket } from '../lib/dsm';
import { errorMessage, type ServerConfig } from '../lib/pb';

/** Shown instead of the password where it would cross the network unencrypted. */
export function DsmNeedsHttps({ config }: { config: ServerConfig }) {
  return (
    <>
      <p>This page isn't encrypted, and your DSM password should only travel encrypted. Open Hearth securely to sign in with DSM:</p>
      <a className="btn" href={secureAddress(config)}>Open the secure page</a>
      <p className="small muted">
        At a home address, the browser warns that it doesn't know the certificate: that's your NAS's own. Through QuickConnect there's no warning.
      </p>
    </>
  );
}

/** The username, password and, once DSM asks for it, the 2-factor code. */
export function DsmFields({ value, onChange, askCode }: {
  value: Required<DsmCredentials>; onChange: (v: Required<DsmCredentials>) => void; askCode: boolean;
}) {
  return askCode ? (
    <label className="label">Verification code
      <input className="field" value={value.code} onChange={(e) => onChange({ ...value, code: e.target.value })} required autoFocus
        inputMode="numeric" autoComplete="one-time-code" />
      <span className="small muted">
        The 6 digits from Synology Secure SignIn or your authenticator app. Approving on the phone works only in DSM itself, not here.
      </span>
    </label>
  ) : (
    <>
      <label className="label">DSM username
        <input className="field" value={value.username} onChange={(e) => onChange({ ...value, username: e.target.value })} required
          autoComplete="username" autoCapitalize="none" spellCheck={false} />
      </label>
      <label className="label">DSM password
        <input className="field" type="password" value={value.password} onChange={(e) => onChange({ ...value, password: e.target.value })} required
          autoComplete="current-password" />
      </label>
    </>
  );
}

export const noCredentials = { username: '', password: '', code: '' };

/** Signing in with DSM: credentials, the code, and the first time, which Hearth account goes with it. */
export function DsmSignIn({ config }: { config: ServerConfig }) {
  const [creds, setCreds] = useState(noCredentials);
  const [askCode, setAskCode] = useState(false);
  const [first, setFirst] = useState<DsmTicket | null>(null);
  const [connecting, setConnecting] = useState(true);
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  function startOver() {
    setCreds({ ...noCredentials, username: creds.username });
    setAskCode(false);
    setFirst(null);
    setError(null);
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      if (first) {
        await (connecting ? dsmConnect(first.ticket, email, password) : dsmCreate(first.ticket, name));
        return;
      }
      const next = await dsmSignIn(creds);
      if (next && 'needsCode' in next) setAskCode(true);
      else if (next) {
        setCreds({ ...noCredentials, username: creds.username });
        setFirst(next);
      }
    } catch (err) {
      setError(errorMessage(err));
      setCreds((c) => ({ ...c, code: '' }));
    } finally {
      setBusy(false);
    }
  }

  if (!encrypted) return <form onSubmit={(e) => e.preventDefault()}><DsmNeedsHttps config={config} /></form>;
  return (
    <form onSubmit={submit}>
      {first ? (
        <>
          <h2>Welcome, {first.username}</h2>
          <p>It's the first time you use this DSM account here. Do you already have a Hearth account?</p>
          <label className="toggle">
            <input type="radio" name="first" checked={connecting} onChange={() => setConnecting(true)} />
            <span>Yes, connect it<br /><span className="small muted">You keep your household, lists and recipes.</span></span>
          </label>
          <label className="toggle">
            <input type="radio" name="first" checked={!connecting} disabled={!first.signupEnabled} onChange={() => setConnecting(false)} />
            <span>No, I'm new<br /><span className="small muted">
              {first.signupEnabled ? 'Then start a household, or join one with its code.' : 'Sign-ups are turned off on this server.'}
            </span></span>
          </label>
          {connecting ? (
            <>
              <label className="label">Hearth email
                <input className="field" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required autoComplete="email" />
              </label>
              <label className="label">Hearth password
                <input className="field" type="password" value={password} onChange={(e) => setPassword(e.target.value)} required autoComplete="off" />
                <span className="small muted">Only this once. From then on, DSM is enough.</span>
              </label>
            </>
          ) : (
            <label className="label">Your name
              <input className="field" value={name} onChange={(e) => setName(e.target.value)} required autoComplete="name" />
            </label>
          )}
        </>
      ) : <DsmFields value={creds} onChange={setCreds} askCode={askCode} />}
      {error && <p className="error" role="alert">{error}</p>}
      <button className="btn" disabled={busy}>
        {first ? (connecting ? 'Connect and sign in' : 'Create account') : askCode ? 'Sign in' : 'Continue'}
      </button>
      {(first || askCode) && <button type="button" className="btn bare" onClick={startOver}>Start over</button>}
      {!first && !askCode && <p className="small muted">Hearth passes these to DSM on your NAS and doesn't keep them.</p>}
    </form>
  );
}
