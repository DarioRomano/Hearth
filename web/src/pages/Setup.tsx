import { useState, type FormEvent } from 'react';
import { errorMessage, hearth, pb } from '../lib/pb';
import { useUser } from '../lib/hooks';

export function SetupPage() {
  const user = useUser();
  const [name, setName] = useState('');
  const [code, setCode] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function run(e: FormEvent, fn: () => Promise<unknown>) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await fn();
      await pb.collection('users').authRefresh(); // picks up the new household
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth">
      <div className="side">
        <div className="word">hearth</div>
        <p>Everything in Hearth belongs to a household: the people you cook and shop with.</p>
      </div>
      <div className="panel">
        <h2>Welcome, {user?.name || 'there'}</h2>
        <form className="stack" onSubmit={(e) => run(e, () => hearth('/household', { name }))}>
          <h3>Start a household</h3>
          <input className="field" placeholder="Name, e.g. The Romanos" value={name} onChange={(e) => setName(e.target.value)} required aria-label="Household name" />
          <button className="btn" disabled={busy}>Create household</button>
        </form>
        <form className="stack" onSubmit={(e) => run(e, () => hearth('/join', { code }))}>
          <h3>Join one</h3>
          <p className="muted small">Ask someone in the household for the invite code on their Household page.</p>
          <input className="field" placeholder="Invite code" value={code} onChange={(e) => setCode(e.target.value.toUpperCase())}
            required minLength={6} maxLength={8} aria-label="Invite code" />
          <button className="btn quiet" disabled={busy}>Join household</button>
        </form>
        {error && <p className="error" role="alert">{error}</p>}
        <button className="btn bare" onClick={() => pb.authStore.clear()}>Sign out</button>
      </div>
    </div>
  );
}
