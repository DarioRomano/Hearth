import { useMemo, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { errorMessage, hearth, pb, type Ingredient, type PantryItem } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import { setScanDraft } from './RecipeEditor';

type Imported = { title: string; description: string; servings: string; ingredients: Ingredient[]; steps: string[]; tags: string[]; photo: string };

/** A recipe from a web page: Hearth reads the recipe the page carries for search engines, then the editor opens. */
export function ImportFromLink({ onClose }: { onClose: () => void }) {
  const navigate = useNavigate();
  const [url, setUrl] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function go(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const r = await hearth<Imported>('/import', { url: url.trim() });
      let photo: File | undefined;
      if (r.photo) {
        const blob = await (await fetch(r.photo)).blob();
        photo = new File([blob], 'photo.jpg', { type: 'image/jpeg' });
      }
      let source = '';
      try { source = new URL(url.trim()).hostname.replace(/^www\./, ''); } catch { /* left empty */ }
      setScanDraft({
        title: r.title, description: r.description, servings: r.servings,
        ingredients: r.ingredients?.length ? r.ingredients : [{ quantity: '', name: '' }],
        steps: r.steps?.length ? r.steps : [''], tags: r.tags ?? [], source: source.slice(0, 50), photo,
      });
      onClose();
      navigate('/recipes/new');
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="stack" onSubmit={go}>
      <h2>Recipe from a link</h2>
      <p className="small muted">Paste the address of a recipe page. Most recipe sites work; you check it before it's saved.</p>
      <input className="field" type="url" required autoFocus value={url} onChange={(e) => setUrl(e.target.value)}
        placeholder="https://…" aria-label="Recipe page address" />
      {error && <p className="small" role="alert" style={{ color: 'var(--danger, #c0392b)' }}>{error}</p>}
      <div className="row" style={{ justifyContent: 'flex-end' }}>
        <button type="button" className="btn quiet" onClick={onClose}>Cancel</button>
        <button className="btn" disabled={busy || !url.trim()}>{busy ? 'Reading the page…' : 'Get the recipe'}</button>
      </div>
    </form>
  );
}

type Idea = { id: string; title: string; uses: string[]; missing: string[] };

/** "What can I make with…": recipes from the book that use what's at home. */
export function UseItUp({ onClose }: { onClose: () => void }) {
  const user = useUser()!;
  const { records: pantry } = useRecords<PantryItem>('pantry', `household = "${user.household}" && out_of_stock = false`, 'name');
  const [have, setHave] = useState('');
  const [ideas, setIdeas] = useState<Idea[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const words = useMemo(() => have.split(',').map((w) => w.trim()).filter(Boolean), [have]);

  async function look(e?: FormEvent) {
    e?.preventDefault();
    if (!words.length) return;
    setError(null);
    try {
      setIdeas(await pb.send<Idea[]>('/api/hearth/use-up', { query: { have: words.join(',') } }));
    } catch (err) {
      setError(errorMessage(err));
    }
  }
  const toggle = (name: string) => {
    const has = words.some((w) => w.toLowerCase() === name.toLowerCase());
    setHave((has ? words.filter((w) => w.toLowerCase() !== name.toLowerCase()) : [...words, name]).join(', '));
  };

  return (
    <div className="stack">
      <h2>Use it up</h2>
      <p className="small muted">What needs using? Hearth finds recipes in your book that use it.</p>
      <form className="row" onSubmit={look}>
        <input className="field" autoFocus value={have} onChange={(e) => setHave(e.target.value)} placeholder="spinach, eggs, feta" aria-label="What you have" />
        <button className="btn" disabled={!words.length}>Find</button>
      </form>
      {!!pantry?.length && (
        <div className="quick-add" aria-label="At home">
          {pantry.slice(0, 16).map((p) => (
            <button key={p.id} aria-pressed={words.some((w) => w.toLowerCase() === p.name.toLowerCase())} onClick={() => toggle(p.name)}>{p.name}</button>
          ))}
        </div>
      )}
      {error && <p className="small" role="alert">{error}</p>}
      {ideas && (ideas.length === 0
        ? <p className="muted">Nothing in your book uses that yet.</p>
        : (
          <ul className="stack" style={{ listStyle: 'none', padding: 0, maxHeight: '50vh', overflow: 'auto' }}>
            {ideas.map((i) => (
              <li key={i.id}>
                <Link to={`/recipes/${i.id}`} onClick={onClose}><b>{i.title}</b></Link>
                <div className="small muted">
                  Uses {i.uses.join(', ')}{i.missing.length ? `. Also needs ${i.missing.slice(0, 5).join(', ')}${i.missing.length > 5 ? '…' : ''}` : '. Nothing else needed!'}
                </div>
              </li>
            ))}
          </ul>
        ))}
      <div className="row" style={{ justifyContent: 'flex-end' }}>
        <button className="btn quiet" onClick={onClose}>Close</button>
      </div>
    </div>
  );
}
