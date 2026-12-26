import { isoDay, LEVEL, useHealth, type Level } from '../lib/plan';
import { LevelBadge } from './Plan';
import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { ChefHat, Copy, Pencil, Send, ShoppingBasket, Trash2 } from 'lucide-react';
import { scaleQuantity, servingsOf } from '../lib/cooking';
import { CookMode } from './CookMode';
import { hearth, pb, photoUrl, type PantryItem, type Recipe, type ShoppingList, type User } from '../lib/pb';
import { useRecord, useRecords, useUser } from '../lib/hooks';
import { formatIngredient } from '../lib/ingredients';
import { nameKey } from '../lib/names';
import { recipeTags } from '../lib/search';
import { copyText, Dialog, useAction } from '../ui';
import { cheer } from '../pets';
import { magnet } from '../doodles';
import { SendRecipe } from './Friends';
import { cookedRecipe, useMemory, verdictOf, type Cooking } from '../lib/memory';
import { cookedMessage, CookingNotes, HowWasIt, MemoryLine } from './RecipeMemory';

export function recipeAsText(r: Recipe): string {
  return [
    r.title,
    r.servings ? `Serves ${r.servings}` : '',
    r.description,
    '',
    'Ingredients',
    ...(r.ingredients ?? []).map((i) => `- ${formatIngredient(i)}`),
    '',
    'Method',
    ...(r.steps ?? []).map((s, n) => `${n + 1}. ${s}`),
  ].join('\n').replace(/\n{3,}/g, '\n\n');
}

/** One recipe; a fresh page for each, so ticks and servings don't carry over to the next. */
export function RecipePage() {
  const { id } = useParams();
  return <RecipeView key={id} id={id} />;
}

function RecipeView({ id }: { id: string | undefined }) {
  const user = useUser()!;
  const navigate = useNavigate();
  const act = useAction();
  const recipe = useRecord<Recipe>('recipes', id);
  const { records: pantry } = useRecords<PantryItem>('pantry', `household = "${user.household}"`, 'name');
  const [ticked, setTicked] = useState<Set<number> | null>(null);
  const [adding, setAdding] = useState(false);
  const [cooking, setCooking] = useState(false);
  const [sending, setSending] = useState(false);
  // After cooking: how was it? With what it earned, or null when that isn't saved yet.
  const [asking, setAsking] = useState<{ earned: string | null } | null>(null);
  const memory = useMemory();
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  const { records: cookings } = useRecords<Cooking>('cookings', id ? `recipe = "${id}"` : null, '-day,-created');
  // Cooking for more (or fewer) than the recipe says: every quantity follows.
  const [serves, setServes] = useState<number | null>(null);

  // Ingredients you keep in stock at home start unticked; wait for the pantry before choosing.
  const inStock = useMemo(() => new Set((pantry ?? []).filter((p) => !p.out_of_stock).map((p) => p.key)), [pantry]);
  useEffect(() => {
    if (recipe && pantry && ticked === null) {
      setTicked(new Set((recipe.ingredients ?? []).flatMap((ing, n) => (inStock.has(nameKey(ing.name)) ? [] : [n]))));
    }
  }, [recipe, pantry, ticked, inStock]);

  if (recipe === undefined) return <p className="muted">This recipe was deleted. <Link to="/recipes">Back to recipes</Link></p>;
  if (!recipe) return null;
  const base = servingsOf(recipe.servings);
  const people = serves ?? base;
  const factor = base && people ? people / base : 1;
  const ingredients = (recipe.ingredients ?? []).map((i) => ({ ...i, quantity: scaleQuantity(i.quantity, factor) }));
  const chosen = ingredients.filter((_, n) => ticked?.has(n));
  const photo = photoUrl(recipe);
  const tags = recipeTags(recipe);

  return (
    <article>
      <div className="page-head">
        <h1>{recipe.title || 'Untitled recipe'}</h1>
        <button className="btn bare" aria-label="Copy recipe as text" title="Copy as text"
          onClick={() => act(() => copyText(recipeAsText(recipe)), 'Recipe copied')}><Copy size={18} /></button>
        <button className="btn bare" aria-label="Send to another household" title="Send to another household"
          onClick={() => setSending(true)}><Send size={18} /></button>
        {!!recipe.steps?.some((s) => s.trim()) && (
          <button className="btn" onClick={() => setCooking(true)}><ChefHat size={18} aria-hidden />Start cooking</button>
        )}
        <Link className="btn quiet" to={`/recipes/${recipe.id}/edit`}><Pencil size={18} aria-hidden />Edit</Link>
        <button className="btn bare" aria-label="Delete recipe" title="Delete recipe" onClick={async () => {
          if (confirm(`Delete "${recipe.title}"?`) && await act(() => pb.collection('recipes').delete(recipe.id))) navigate('/recipes');
        }}><Trash2 size={18} /></button>
      </div>
      {(recipe.description || recipe.servings || tags.length > 0) && (
        <div className="stack" style={{ marginBottom: 24, maxWidth: '68ch' }}>
          {recipe.description && <p>{recipe.description}</p>}
          <p className="small muted">
            {recipe.servings && !base && <>Serves {recipe.servings}. </>}
            {tags.map((t) => (
              <Link key={t} to={`/recipes?tag=${encodeURIComponent(t)}`} className={`tag ${magnet(t)}`} style={{ marginRight: 6 }}>{t}</Link>
            ))}
          </p>
        </div>
      )}
      {memory && <MemoryLine recipe={recipe} memory={memory[recipe.id]} members={members ?? []} />}
      <HealthLine recipe={recipe} />
      <CookingNotes cookings={cookings ?? []} members={members ?? []} />
      <div className="spread">
        <section className="ingredients" aria-label="Ingredients">
          <h2>Ingredients</h2>
          {base > 0 && (
            <div className="servings small" style={{ marginBottom: 10 }}>
              Serves
              <button onClick={() => setServes(Math.max(1, people - 1))} aria-label="Fewer people">−</button>
              <b aria-live="polite">{people}</b>
              <button onClick={() => setServes(Math.min(40, people + 1))} aria-label="More people">+</button>
              {people !== base && <button className="btn bare small" style={{ width: 'auto', border: 0 }} onClick={() => setServes(null)}>as written ({base})</button>}
            </div>
          )}
          {ingredients.length === 0 && <p className="muted">No ingredients yet.</p>}
          {ingredients.map((ing, n) => (
            <label key={n} className="ing">
              <input type="checkbox" className="check" checked={ticked?.has(n) ?? false} onChange={() => {
                const next = new Set(ticked ?? []);
                if (next.has(n)) next.delete(n); else next.add(n);
                setTicked(next);
              }} />
              <span className="qty">{ing.quantity}</span>
              <span>{ing.name}{inStock.has(nameKey(ing.name)) && <span className="small muted"> (got it at home)</span>}</span>
            </label>
          ))}
          <button className="btn quiet cook-btn" onClick={() => act(async () => {
            const r = await cookedRecipe(recipe.id);
            cheer(r.points);
            setAsking({ earned: cookedMessage(r) });
          })}>I cooked this</button>
          {ingredients.length > 0 && (
            <button className="btn" style={{ marginTop: 16, width: '100%' }} disabled={!chosen.length} onClick={() => setAdding(true)}>
              <ShoppingBasket size={18} aria-hidden />
              {chosen.length ? `Add ${chosen.length} to a list` : 'Tick what you need to buy'}
            </button>
          )}
        </section>
        <section aria-label="Method">
          {photo && <img className="hero-photo" src={photo} alt={`Photo of ${recipe.title}`} />}
          <h2>Method</h2>
          {recipe.steps?.length ? (
            <ol className="steps">{recipe.steps.map((s, n) => <li key={n}>{s}</li>)}</ol>
          ) : <p className="muted">No steps yet.</p>}
          {recipe.source && <p className="small muted">From {recipe.source}</p>}
        </section>
      </div>
      {cooking && (
        <CookMode recipe={recipe} factor={factor} notes={(cookings ?? []).map((c) => c.note).filter(Boolean).slice(0, 3)}
          onClose={() => setCooking(false)} onDone={() => { setCooking(false); setAsking({ earned: null }); }} />
      )}
      <HowWasIt recipe={recipe} open={asking !== null} earned={asking?.earned ?? null} onClose={() => setAsking(null)}
        verdict={verdictOf(memory?.[recipe.id], user.id)}
        note={cookings?.find((c) => c.user === user.id && c.day === isoDay(new Date()))?.note ?? ''} />
      <Dialog open={adding} onClose={() => setAdding(false)}>
        <AddToList recipe={recipe} ingredients={chosen} onDone={() => setAdding(false)} />
      </Dialog>
      <Dialog open={sending} onClose={() => setSending(false)}>
        <SendRecipe recipe={recipe} onDone={() => setSending(false)} />
      </Dialog>
    </article>
  );
}

function AddToList({ recipe, ingredients, onDone }: { recipe: Recipe; ingredients: Recipe['ingredients'] & object; onDone: () => void }) {
  const user = useUser()!;
  const act = useAction();
  const navigate = useNavigate();
  const { records: lists } = useRecords<ShoppingList>('lists', `household = "${user.household}"`);
  const [choice, setChoice] = useState<string>('');
  const [newName, setNewName] = useState('Shopping');
  const listId = choice || lists?.[0]?.id || 'new';

  async function add() {
    const ok = await act(async () => {
      let id = listId;
      if (id === 'new') {
        id = (await pb.collection('lists').create({ household: user.household, owner: user.id, name: newName.trim() || 'Shopping', shared: true })).id;
      }
      await hearth(`/lists/${id}/add`, { ingredients, recipeTitle: recipe.title });
      navigate(`/lists/${id}`);
    }, `Added ${ingredients.length} ${ingredients.length === 1 ? 'item' : 'items'}`);
    if (ok) onDone();
  }

  return (
    <div className="stack">
      <h2>Add to a list</h2>
      <p className="muted small">Items already on the list are combined, not duplicated.</p>
      {lists?.map((l) => (
        <label key={l.id} className="toggle">
          <input type="radio" name="list" checked={listId === l.id} onChange={() => setChoice(l.id)} />
          {l.name}
        </label>
      ))}
      <label className="toggle">
        <input type="radio" name="list" checked={listId === 'new'} onChange={() => setChoice('new')} />
        New list
      </label>
      {listId === 'new' && <input className="field" value={newName} onChange={(e) => setNewName(e.target.value)} aria-label="New list name" />}
      <div className="row" style={{ justifyContent: 'flex-end' }}>
        <button className="btn quiet" onClick={onDone}>Cancel</button>
        <button className="btn" onClick={add}>Add {ingredients.length} {ingredients.length === 1 ? 'item' : 'items'}</button>
      </div>
    </div>
  );
}

/** How healthy Hearth thinks the recipe is, and the household's own say. */
function HealthLine({ recipe }: { recipe: Recipe }) {
  const health = useHealth()[recipe.id];
  const act = useAction();
  if (!health) return null;
  const why = [...(health.good ?? []), ...(health.watch ?? [])];
  return (
    <div className="row health-line small" style={{ flexWrap: 'wrap', marginBottom: 22 }}>
      <LevelBadge level={health.level} />
      <span className="muted">{health.manual ? 'set by your household' : why.length ? why.join(', ') : 'nothing stood out'}</span>
      <label className="row muted">How healthy is it?
        <select className="field" style={{ width: 'auto', padding: '4px 8px' }} value={recipe.health ?? ''}
          onChange={(e) => act(() => pb.collection('recipes').update(recipe.id, { health: e.target.value }))}>
          <option value="">Let Hearth decide</option>
          {(Object.keys(LEVEL) as Level[]).map((l) => <option key={l} value={l}>{LEVEL[l]}</option>)}
        </select>
      </label>
    </div>
  );
}
