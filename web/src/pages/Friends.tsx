import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { Copy, Send } from 'lucide-react';
import { hearth, pb, photoUrl, type Recipe } from '../lib/pb';
import { useFriends, useSentRecipes, type SentRecipe } from '../lib/friends';
import { nameList, sentBy } from '../lib/names';
import { formatIngredient } from '../lib/ingredients';
import { copyText, Dialog, useAction } from '../ui';
import { magnet } from '../doodles';

/** On the Household page: which other households we swap recipes with, and connecting one. */
export function FriendsSection() {
  const act = useAction();
  const { friends, reload } = useFriends();
  const [made, setMade] = useState<{ code: string; until: string } | null>(null);
  const [code, setCode] = useState('');
  // Someone new connected: the code on show has been used.
  const count = friends?.length ?? 0;
  const before = useRef(count);
  useEffect(() => {
    if (count > before.current) setMade(null);
    before.current = count;
  }, [count]);

  async function connect(e: FormEvent) {
    e.preventDefault();
    if (await act(() => hearth('/friends/connect', { code }), 'Connected. You can send each other recipes now.')) {
      setCode('');
      reload();
    }
  }

  return (
    <section className="sheet stack" id="friends">
      <h2>Swap recipes with another household</h2>
      <p className="muted">
        For family and friends who have their own household on this Hearth. You can send each other recipes; they don't see your
        recipe book, lists or anything else.
      </p>
      {friends?.map((f) => (
        <div key={f.id} className="member">
          <span className={`avatar ${magnet(f.id)}`} aria-hidden>{f.name.charAt(0).toUpperCase()}</span>
          <span className="grow"><strong>{f.name}</strong>{f.people.length > 0 && <><br /><span className="small muted">{nameList(f.people)}</span></>}</span>
          <button className="btn bare" onClick={() => {
            if (confirm(`Stop swapping recipes with ${f.name}? Recipes you've kept stay; those still waiting are taken back.`)) {
              act(() => hearth(`/friends/${f.id}/disconnect`), 'Disconnected').then(reload);
            }
          }}>Disconnect</button>
        </div>
      ))}
      {made ? (
        <>
          <p>Give them this code. They enter it here, on their own Household page.</p>
          <div className="row" style={{ flexWrap: 'wrap' }}>
            <span className="invite-code" aria-label="Code for the other household">{made.code}</span>
            <button className="btn quiet" onClick={() => act(() => copyText(made.code), 'Code copied')}><Copy size={18} aria-hidden />Copy</button>
          </div>
          <p className="small muted">
            It works once, until {new Date(made.until).toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' })}.
          </p>
        </>
      ) : (
        <div className="row">
          <button className="btn quiet" onClick={() => act(async () => setMade(await hearth('/friends/code')))}>Make a code for them</button>
        </div>
      )}
      <form className="row" onSubmit={connect}>
        <label className="label grow">Or enter the code they gave you
          <input className="field" value={code} onChange={(e) => setCode(e.target.value)} autoComplete="off" autoCapitalize="characters" placeholder="ABCD-EFGH" />
        </label>
        <button className="btn quiet" disabled={!code.trim()} style={{ alignSelf: 'flex-end' }}>Connect</button>
      </form>
    </section>
  );
}

/** On a recipe's page: pick who gets a copy. */
export function SendRecipe({ recipe, onDone }: { recipe: Recipe; onDone: () => void }) {
  const act = useAction();
  const { friends } = useFriends();
  const [choice, setChoice] = useState('');
  const to = friends?.find((f) => f.id === choice) ?? friends?.[0];
  if (!friends) return <p className="muted">One moment…</p>;
  if (!to) {
    return (
      <div className="stack">
        <h2>Send this recipe</h2>
        <p>You aren't connected with another household yet. It takes one code, on the <Link to="/household">Household page</Link>.</p>
        <div className="row" style={{ justifyContent: 'flex-end' }}><button className="btn quiet" onClick={onDone}>Close</button></div>
      </div>
    );
  }
  return (
    <div className="stack">
      <h2>Send this recipe</h2>
      <p className="muted small">They get a copy, with the photo. Changes you make later stay with you.</p>
      {friends.map((f) => (
        <label key={f.id} className="toggle">
          <input type="radio" name="friend" checked={to.id === f.id} onChange={() => setChoice(f.id)} />
          <span>{f.name}{f.people.length > 0 && <span className="small muted"> ({nameList(f.people)})</span>}</span>
        </label>
      ))}
      <div className="row" style={{ justifyContent: 'flex-end' }}>
        <button className="btn quiet" onClick={onDone}>Cancel</button>
        <button className="btn" onClick={async () => {
          if (await act(() => hearth(`/recipes/${recipe.id}/send`, { to: to.id }), `Sent to ${to.name}`)) onDone();
        }}><Send size={18} aria-hidden />Send</button>
      </div>
    </div>
  );
}

/** On the recipes page: what other households sent, until it's kept or turned down. */
export function SentToYou() {
  const waiting = useSentRecipes();
  const [open, setOpen] = useState<string | null>(null);
  if (!waiting?.length) return null;
  const shown = waiting.find((r) => r.id === open);
  return (
    <section className="sheet sent-recipes" aria-label="Sent to you">
      <h2>Sent to you</h2>
      {waiting.map((r) => {
        const photo = photoUrl(r, '600x0');
        return (
          <button key={r.id} className="sent-recipe" onClick={() => setOpen(r.id)}>
            {photo ? <img src={photo} alt="" /> : <span className={`avatar ${magnet(r.id)}`} aria-hidden>{r.title.trim().charAt(0) || '?'}</span>}
            <span className="grow"><strong>{r.title}</strong><br /><span className="small muted">from {sentBy(r)}</span></span>
            <span className="small">Have a look</span>
          </button>
        );
      })}
      <Dialog open={!!shown} onClose={() => setOpen(null)}>
        {shown && <SentPreview recipe={shown} onClose={() => setOpen(null)} />}
      </Dialog>
    </section>
  );
}

function SentPreview({ recipe: r, onClose }: { recipe: SentRecipe; onClose: () => void }) {
  const act = useAction();
  const navigate = useNavigate();
  const photo = photoUrl(r, '600x0');
  return (
    <div className="stack">
      <h2>{r.title}</h2>
      <p className="small muted">From {sentBy(r)}{r.servings && `. Serves ${r.servings}`}</p>
      <div className="sent-preview stack">
        {photo && <img src={photo} alt={`Photo of ${r.title}`} />}
        {r.description && <p>{r.description}</p>}
        {!!r.ingredients?.length && <ul>{r.ingredients.map((i, n) => <li key={n}>{formatIngredient(i)}</li>)}</ul>}
        {!!r.steps?.length && <ol>{r.steps.map((s, n) => <li key={n}>{s}</li>)}</ol>}
      </div>
      <div className="row" style={{ justifyContent: 'flex-end', flexWrap: 'wrap' }}>
        <button className="btn bare" onClick={onClose}>Later</button>
        <button className="btn quiet" onClick={async () => {
          if (await act(() => pb.collection('sent_recipes').delete(r.id), 'Turned down')) onClose();
        }}>No thanks</button>
        <button className="btn" onClick={() => act(async () => {
          const kept = await hearth<Recipe>(`/sent/${r.id}/keep`);
          onClose();
          navigate(`/recipes/${kept.id}`);
        }, 'Added to your recipe book')}>Keep it</button>
      </div>
    </div>
  );
}
