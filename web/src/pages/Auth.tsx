import { useState, type FormEvent } from 'react';
import { errorMessage, pb } from '../lib/pb';
import { useServerConfig } from '../App';

export function AuthPage() {
  const config = useServerConfig();
  const [mode, setMode] = useState<'signin' | 'register'>('signin');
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
        <div className="word">hearth</div>
        <p>Recipes, shopping lists and notes for everyone you cook and shop with.</p>
      </div>
      <form onSubmit={submit}>
        <div className="tabs" role="tablist">
          <button type="button" role="tab" aria-selected={!registering} onClick={() => setMode('signin')}>Sign in</button>
          {config?.signupEnabled !== false && (
            <button type="button" role="tab" aria-selected={registering} onClick={() => setMode('register')}>Create account</button>
          )}
        </div>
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
    </div>
  );
}
