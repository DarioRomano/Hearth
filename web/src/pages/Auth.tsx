import { useState, type FormEvent } from 'react';
import { errorMessage, pb } from '../lib/pb';
import { useServerConfig } from '../App';
import { DsmSignIn } from './DsmSignIn';
import { Basket, Carrot, Egg, Lemon, Pot } from '../doodles';

export function AuthPage() {
  const config = useServerConfig();
  const [mode, setMode] = useState<'signin' | 'register' | 'dsm'>('signin');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const registering = mode === 'register';

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      if (registering) {
        await pb.collection('users').create({ name, email, password, passwordConfirm: password });
      }
      await pb.collection('users').authWithPassword(email, password);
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
        <p>Recipes, shopping lists and notes for everyone you cook and shop with.</p>
      </div>
      <div className="panel">
        <div className="tabs" role="tablist">
          <button type="button" role="tab" aria-selected={mode === 'signin'} onClick={() => setMode('signin')}>Sign in</button>
          {config?.dsmSignIn && (
            <button type="button" role="tab" aria-selected={mode === 'dsm'} onClick={() => setMode('dsm')}>With DSM</button>
          )}
          {config?.signupEnabled !== false && (
            <button type="button" role="tab" aria-selected={registering} onClick={() => setMode('register')}>Sign up</button>
          )}
        </div>
        {mode === 'dsm' && config ? <DsmSignIn config={config} /> : (
        <form onSubmit={submit}>
        {registering && (
          <label className="label">Your name
            <input className="field" value={name} onChange={(e) => setName(e.target.value)} required autoComplete="name" />
          </label>
        )}
        <label className="label">Email
          <input className="field" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required autoComplete="email" />
        </label>
        <label className="label">Password
          <input className="field" type="password" value={password} onChange={(e) => setPassword(e.target.value)} required
            minLength={8} autoComplete={registering ? 'new-password' : 'current-password'} />
          {registering && <span className="small muted">At least 8 characters</span>}
        </label>
        {error && <p className="error" role="alert">{error}</p>}
        <button className="btn" disabled={busy}>{registering ? 'Create account' : 'Sign in'}</button>
        </form>
        )}
      </div>
    </div>
  );
}
