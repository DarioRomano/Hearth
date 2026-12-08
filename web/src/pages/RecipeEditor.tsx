import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { Plus, X } from 'lucide-react';
import { pb, photoUrl, type Ingredient, type Recipe } from '../lib/pb';
import { useRecord, useRecords, useUser } from '../lib/hooks';
import { normalizeTag } from '../lib/names';
import { allTags } from '../lib/search';
import { useAction } from '../ui';

export type RecipeDraft = {
  title: string; description: string; servings: string; ingredients: Ingredient[]; steps: string[]; tags: string[];
  source?: string; photo?: File;
};

// A scanned recipe waiting for review; set by the scan page just before it opens the editor.
let pendingDraft: RecipeDraft | null = null;
export function setScanDraft(d: RecipeDraft) { pendingDraft = d; }

const empty: RecipeDraft = { title: '', description: '', servings: '', ingredients: [{ quantity: '', name: '' }], steps: [''], tags: [] };

export function RecipeEditorPage() {
  const { id } = useParams();
  const existing = useRecord<Recipe>('recipes', id);
  if (id && existing === null) return null;
  if (id && existing === undefined) return <p className="muted">This recipe was deleted. <Link to="/recipes">Back to recipes</Link></p>;
  return <Editor key={id ?? 'new'} existing={existing ?? undefined} />;
}

function Editor({ existing }: { existing?: Recipe }) {
  const user = useUser()!;
  const navigate = useNavigate();
  const act = useAction();
  const { records: recipes } = useRecords<Recipe>('recipes', `household = "${user.household}"`);
  const [scanned] = useState(() => { const d = existing ? null : pendingDraft; pendingDraft = null; return d; });
  const [d, setD] = useState<RecipeDraft>(() => existing ? {
    title: existing.title, description: existing.description, servings: existing.servings, source: existing.source,
    ingredients: existing.ingredients?.length ? existing.ingredients : empty.ingredients,
    steps: existing.steps?.length ? existing.steps : empty.steps, tags: existing.tags ?? [],
  } : scanned ?? empty);
  const [tagInput, setTagInput] = useState('');
  const [busy, setBusy] = useState(false);
  const preview = useMemo(() => (d.photo ? URL.createObjectURL(d.photo) : existing ? photoUrl(existing, '600x0') : null), [d.photo, existing]);
  useEffect(() => () => { if (d.photo && preview) URL.revokeObjectURL(preview); }, [d.photo, preview]);

  const set = <K extends keyof RecipeDraft>(k: K, v: RecipeDraft[K]) => setD((old) => ({ ...old, [k]: v }));
  const suggestions = allTags(recipes ?? []).filter((t) => !d.tags.includes(t) && t.includes(normalizeTag(tagInput))).slice(0, 8);

  function addTag(raw: string) {
    const t = normalizeTag(raw);
    if (t && !d.tags.includes(t)) set('tags', [...d.tags, t]);
    setTagInput('');
  }

  async function save(e: FormEvent) {
    e.preventDefault();
    if (!d.title.trim()) return;
    setBusy(true);
    const form = new FormData();
    form.set('title', d.title.trim());
    form.set('description', d.description.trim());
    form.set('servings', d.servings.trim());
    form.set('source', d.source ?? '');
    form.set('ingredients', JSON.stringify(d.ingredients.filter((i) => i.name.trim()).map((i) => ({ quantity: i.quantity.trim(), name: i.name.trim() }))));
    form.set('steps', JSON.stringify(d.steps.map((s) => s.trim()).filter(Boolean)));
    form.set('tags', JSON.stringify(d.tags));
    if (d.photo) form.set('photo', d.photo);
    let savedId = existing?.id;
    const ok = await act(async () => {
      if (existing) {
        await pb.collection('recipes').update(existing.id, form);
      } else {
        form.set('household', user.household);
        form.set('created_by', user.id);
        savedId = (await pb.collection('recipes').create(form)).id;
      }
    }, 'Recipe saved');
    setBusy(false);
    if (ok) navigate(`/recipes/${savedId}`, { replace: true });
  }

  return (
    <form onSubmit={save}>
      <div className="page-head">
        <h1>{existing ? 'Edit recipe' : scanned ? 'Check the scanned recipe' : 'New recipe'}</h1>
        <button type="button" className="btn quiet" onClick={() => navigate(-1)}>Cancel</button>
        <button className="btn" disabled={busy || !d.title.trim()}>Save recipe</button>
      </div>
      {scanned && <p className="notice">Read from your photo. Check the quantities and steps before saving; handwriting is sometimes misread.</p>}
      <div className="editor-grid">
        <div className="stack">
          <label className="label">Title
            <input className="field" value={d.title} onChange={(e) => set('title', e.target.value)} required autoFocus={!existing} />
          </label>
          <label className="label">Short description
            <textarea className="field" rows={2} value={d.description} onChange={(e) => set('description', e.target.value)} />
          </label>
          <div className="row">
            <label className="label grow">Serves
              <input className="field" value={d.servings} onChange={(e) => set('servings', e.target.value)} placeholder="4" />
            </label>
            <label className="label grow">Source
              <input className="field" value={d.source ?? ''} onChange={(e) => set('source', e.target.value)} placeholder="Book, website or person" />
            </label>
          </div>

          <h2 className="section-title">Ingredients</h2>
          {d.ingredients.map((ing, n) => (
            <div key={n} className="row">
              <input className="field" style={{ width: '9em' }} value={ing.quantity} placeholder="200 g" aria-label={`Quantity ${n + 1}`}
                onChange={(e) => set('ingredients', d.ingredients.map((x, i) => (i === n ? { ...x, quantity: e.target.value } : x)))} />
              <input className="field grow" value={ing.name} placeholder="Ingredient" aria-label={`Ingredient ${n + 1}`}
                onChange={(e) => set('ingredients', d.ingredients.map((x, i) => (i === n ? { ...x, name: e.target.value } : x)))} />
              <button type="button" className="btn bare" aria-label={`Remove ingredient ${n + 1}`}
                onClick={() => set('ingredients', d.ingredients.filter((_, i) => i !== n))}><X size={18} /></button>
            </div>
          ))}
          <button type="button" className="btn quiet" onClick={() => set('ingredients', [...d.ingredients, { quantity: '', name: '' }])}>
            <Plus size={18} aria-hidden />Add ingredient
          </button>

          <h2 className="section-title">Method</h2>
          {d.steps.map((s, n) => (
            <div key={n} className="row" style={{ alignItems: 'flex-start' }}>
              <span className="qty" style={{ paddingTop: 10, minWidth: '1.5em' }}>{n + 1}</span>
              <textarea className="field grow" rows={2} value={s} aria-label={`Step ${n + 1}`}
                onChange={(e) => set('steps', d.steps.map((x, i) => (i === n ? e.target.value : x)))} />
              <button type="button" className="btn bare" aria-label={`Remove step ${n + 1}`}
                onClick={() => set('steps', d.steps.filter((_, i) => i !== n))}><X size={18} /></button>
            </div>
          ))}
          <button type="button" className="btn quiet" onClick={() => set('steps', [...d.steps, ''])}><Plus size={18} aria-hidden />Add step</button>
        </div>

        <div className="stack">
          <h2 className="section-title">Photo</h2>
          {preview && <img className="hero-photo" src={preview} alt="" />}
          <label className="btn quiet">
            {preview ? 'Replace photo' : 'Add a photo'}
            <input type="file" accept="image/*" hidden onChange={(e) => { const f = e.target.files?.[0]; if (f) set('photo', f); }} />
          </label>

          <h2 className="section-title">Tags</h2>
          <div className="tag-row">
            {d.tags.map((t) => (
              <button type="button" key={t} className="tag" aria-pressed="true" aria-label={`Remove tag ${t}`}
                onClick={() => set('tags', d.tags.filter((x) => x !== t))}>{t} <X size={14} aria-hidden /></button>
            ))}
            {d.tags.length === 0 && <span className="small muted">No tags yet</span>}
          </div>
          <input className="field" value={tagInput} placeholder="Add a tag, e.g. vegetarian" aria-label="Add a tag"
            onChange={(e) => setTagInput(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ',') { e.preventDefault(); addTag(tagInput); } }} />
          {suggestions.length > 0 && (
            <div className="tag-row">
              {suggestions.map((t) => <button type="button" key={t} className="tag" aria-pressed="false" onClick={() => addTag(t)}>{t}</button>)}
            </div>
          )}
        </div>
      </div>
    </form>
  );
}
