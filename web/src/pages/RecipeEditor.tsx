import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { Plus, X } from 'lucide-react';
import { nextDraft, whereFrom, type WaitingRecipe } from '../lib/drafts';
import { useDrafts } from './Drafts';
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

/** A recipe from the inbox, next to its scan. Saving it, or discarding it, goes on to the next one. */
export function DraftEditorPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const draft = useRecord<WaitingRecipe>('recipe_drafts', id);
  const { records: drafts } = useDrafts();
  // While it's being saved the draft goes away: keep showing it until the next page opens.
  const [shown, setShown] = useState<WaitingRecipe | null>(null);
  useEffect(() => { if (draft && draft.id === id) setShown(draft); }, [draft, id]);
  const waiting = shown?.id === id ? shown : null;
  if (!waiting) {
    return draft === undefined ? <p className="muted">Someone already checked this one. <Link to="/recipes/drafts">Back to the others</Link></p> : null;
  }
  const next = drafts ? nextDraft(drafts, waiting.id) : undefined;
  return (
    <Editor key={waiting.id} waiting={waiting} left={drafts?.length ?? 1}
      onChecked={() => navigate(next ? `/recipes/drafts/${next.id}` : '/recipes/drafts', { replace: true })} />
  );
}

function Editor({ existing, waiting, left = 0, onChecked }: { existing?: Recipe; waiting?: WaitingRecipe; left?: number; onChecked?: () => void }) {
  const user = useUser()!;
  const navigate = useNavigate();
  const act = useAction();
  const { records: recipes } = useRecords<Recipe>('recipes', `household = "${user.household}"`);
  const [scanned] = useState(() => { if (existing || waiting) return null; const d = pendingDraft; pendingDraft = null; return d; });
  const from = existing ?? waiting;
  const scans = waiting?.pictures ?? [];
  const [keepScan, setKeepScan] = useState(true);
  const [d, setD] = useState<RecipeDraft>(() => from ? {
    title: from.title, description: from.description, servings: from.servings, source: from.source,
    ingredients: from.ingredients?.length ? from.ingredients : empty.ingredients,
    steps: from.steps?.length ? from.steps : empty.steps, tags: from.tags ?? [],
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
    let savedId = existing?.id;
    const ok = await act(async () => {
      if (d.photo) {
        form.set('photo', d.photo);
      } else if (waiting && keepScan && scans.length) {
        const res = await fetch(pb.files.getURL(waiting, scans[0]));
        if (!res.ok) throw new Error("Couldn't copy the scan. Try again.");
        form.set('photo', new File([await res.blob()], 'photo.jpg', { type: 'image/jpeg' }));
      }
      if (existing) {
        await pb.collection('recipes').update(existing.id, form);
      } else {
        form.set('household', user.household);
        form.set('created_by', user.id);
        savedId = (await pb.collection('recipes').create(form)).id;
      }
      // Saved is what counts: a draft that lingers can be discarded.
      if (waiting) await pb.collection('recipe_drafts').delete(waiting.id).catch(() => {});
    }, 'Recipe saved');
    setBusy(false);
    if (!ok) return;
    if (onChecked) onChecked(); else navigate(`/recipes/${savedId}`, { replace: true });
  }

  async function discard() {
    if (!waiting || !confirm(`Discard "${waiting.title}"? The scan stays in the folder, but Hearth won't read it again.`)) return;
    if (await act(() => pb.collection('recipe_drafts').delete(waiting.id), 'Discarded')) onChecked?.();
  }

  return (
    <form onSubmit={save}>
      <div className="page-head">
        <h1>{existing ? 'Edit recipe' : scanned || waiting ? 'Check the scanned recipe' : 'New recipe'}</h1>
        {waiting && <button type="button" className="btn bare" onClick={discard}>Discard</button>}
        <button type="button" className="btn quiet" onClick={() => (waiting ? navigate('/recipes/drafts') : navigate(-1))}>{waiting ? 'Later' : 'Cancel'}</button>
        <button className="btn" disabled={busy || !d.title.trim()}>{waiting && left > 1 ? 'Save, next recipe' : 'Save recipe'}</button>
      </div>
      {scanned && <p className="notice">Read from your photo. Check the quantities and steps before saving; handwriting is sometimes misread.</p>}
      {waiting && <p className="notice">Read from {whereFrom(waiting)}. Compare the quantities and steps with the scan before saving{left > 1 ? `. ${left} recipes left to check` : ''}.</p>}
      <div className={'editor-grid' + (waiting ? ' with-scan' : '')}>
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

        {waiting && (
            <div className="stack">
              <h2 className="section-title">{scans.length > 1 ? 'The pages' : 'The page'}</h2>
              {scans.map((s, n) => (
                <a key={s} href={pb.files.getURL(waiting, s)} target="_blank" rel="noreferrer">
                  <img className="scan-page" src={pb.files.getURL(waiting, s)} alt={`Scan, page ${n + 1} of ${scans.length}`} />
                </a>
              ))}
              {!scans.length && waiting.pdf && <iframe className="scan-page scan-pdf" src={pb.files.getURL(waiting, waiting.pdf)} title="The scanned pages" />}
              {waiting.pdf && <a className="small" href={pb.files.getURL(waiting, waiting.pdf)} target="_blank" rel="noreferrer">Open as a PDF</a>}
            </div>
        )}

        <div className="stack">
          <h2 className="section-title">Photo</h2>
          {scans.length > 0 && !d.photo && (
            <label className="toggle">
              <input type="checkbox" className="check" checked={keepScan} onChange={(e) => setKeepScan(e.target.checked)} />
              <span>Keep the {scans.length > 1 ? 'first page' : 'page'} as the recipe's photo</span>
            </label>
          )}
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
