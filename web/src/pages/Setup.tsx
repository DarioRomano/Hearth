import { useState, type FormEvent } from 'react';
import { errorMessage, hearth, pb } from '../lib/pb';
import { useUser } from '../lib/hooks';
import { Basket, Carrot, Egg, Lemon, Pot } from '../doodles';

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
        <div className="magnets">
          <Lemon size={110} style={{ top: '9%', left: '10%', transform: 'rotate(-12deg)' }} />
          <Carrot size={130} style={{ top: '14%', right: '12%', transform: 'rotate(18deg)' }} />
          <Pot size={120} style={{ top: '38%', left: '38%', transform: 'rotate(6deg)' }} />
          <Egg size={70} style={{ top: '6%', left: '48%', transform: 'rotate(20deg)' }} />
          <Basket size={100} style={{ top: '44%', right: '6%', transform: 'rotate(-8deg)' }} />
        </div>
        <div className="word">hearth</div>
        <p>Everything in Hearth belongs to a household: the people you cook and shop with.</p>
      </div>
      <div className="panel">
        <h2>Welcome, {user?.name || 'there'}</h2>
        <form className="stack" onSubmit={(e) => run(e, () => hearth('/household', { name }))}>
          <h3>Start a household</h3>
          <input className="field" placeholder="Name, e.g. Maple Street" value={name} onChange={(e) => setName(e.target.value)} required aria-label="Household name" />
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
