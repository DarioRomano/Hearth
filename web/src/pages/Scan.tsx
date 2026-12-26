import { useState, type DragEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { Lemon } from '../doodles';
import { errorMessage, hearth, type Ingredient } from '../lib/pb';
import { useServerConfig } from '../App';
import { setScanDraft } from './RecipeEditor';

type Scanned = { title: string; description: string; servings: string; ingredients: Ingredient[]; steps: string[]; tags: string[] };

export function ScanPage() {
  const config = useServerConfig();
  const navigate = useNavigate();
  const [over, setOver] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function scan(file: File) {
    if (!file.type.startsWith('image/')) { setError('That file is not an image. Choose a photo (JPEG, PNG or WebP).'); return; }
    setBusy(true);
    setError(null);
    try {
      const form = new FormData();
      form.set('photo', file);
      const r = await hearth<Scanned>('/scan', form);
      setScanDraft({
        title: r.title, description: r.description, servings: r.servings,
        ingredients: r.ingredients?.length ? r.ingredients : [{ quantity: '', name: '' }],
        steps: r.steps?.length ? r.steps : [''], tags: r.tags ?? [], photo: file,
      });
      navigate('/recipes/new', { replace: true });
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  }

  function drop(e: DragEvent) {
    e.preventDefault();
    setOver(false);
    const f = e.dataTransfer.files[0];
    if (f) scan(f);
  }

  if (config && !config.scanEnabled) {
    return (
      <>
        <div className="page-head"><h1>Scan a recipe</h1></div>
        <div className="notice stack" style={{ maxWidth: '68ch' }}>
          <p><strong>Recipe scanning isn't set up on this server.</strong></p>
          <p>
            Scanning sends the photo to Claude or Gemini, which needs an Anthropic or a Gemini API key. Whoever runs Hearth can add one on its admin page (<code>/_/</code>, Collections, settings).
          </p>
          <p>Until then you can type recipes in, or scan with the Android app, which reads text on the phone.</p>
        </div>
      </>
    );
  }

  return (
    <>
      <div className="page-head"><h1>Scan a recipe</h1></div>
      <label className={'dropzone' + (over ? ' over' : '')} onDragOver={(e) => { e.preventDefault(); setOver(true); }}
        onDragLeave={() => setOver(false)} onDrop={drop} aria-busy={busy}>
        <Lemon size={80} />
        {busy ? (
          <p><strong>Reading the recipe… squinting at the handwriting…</strong><br /><span className="muted small">This usually takes 10 to 30 seconds.</span></p>
        ) : (
          <p>
            <strong>Drop a photo of a recipe here, or click to choose one.</strong><br />
            <span className="muted small">A cookbook page, a card or a handwritten note. You'll check everything before it's saved.</span>
          </p>
        )}
        <input type="file" accept="image/*" hidden disabled={busy} onChange={(e) => { const f = e.target.files?.[0]; if (f) scan(f); }} />
      </label>
      {error && <p className="error" role="alert">{error}</p>}
      <p className="muted" style={{ marginTop: 16 }}>A whole cookbook to scan? <Link to="/recipes/drafts">Put it in the recipe inbox</Link>, and Hearth reads it overnight.</p>
    </>
  );
}
