import { useCallback, useEffect, useRef, useState } from 'react';
import { errorMessage, hearth, pb, type ShoppingList } from '../lib/pb';
import { useLive, useRecords, useUser } from '../lib/hooks';
import { isTicked, parseDay, previewShop, shopWeek, type ShopMeal, type WeekItem, type WeekShop } from '../lib/plan';
import { byAisle } from '../lib/cooking';
import { useAction } from '../ui';
import { cheer } from '../pets';

const WEEKDAY = new Intl.DateTimeFormat(undefined, { weekday: 'short' });
const NEW = 'new';

/** The week's shopping, to check before it goes on a list: for how many each dinner is, and what's really needed. */
export function WeekShopping({ from, onDone }: { from: string; onDone: () => void }) {
  const user = useUser()!;
  const act = useAction();
  const { records: lists } = useRecords<ShoppingList>('lists', `household = "${user.household}"`);
  const [choice, setChoice] = useState('');
  const [newName, setNewName] = useState('Shopping');
  const [people, setPeople] = useState<Record<string, number>>({});
  const [byHand, setByHand] = useState<Record<string, boolean>>({});
  const [week, setWeek] = useState<WeekShop | null>(null);
  const [failed, setFailed] = useState('');
  const [working, setWorking] = useState(false);
  const [adding, setAdding] = useState(false);
  const listId = choice || (lists && (lists[0]?.id ?? NEW)) || '';
  const generation = useRef(0);

  const load = useCallback(() => {
    if (!listId) return;
    const mine = ++generation.current;
    setWorking(true);
    previewShop(from, listId === NEW ? '' : listId, people)
      .then((w) => { if (mine === generation.current) { setWeek(w); setFailed(''); setWorking(false); } })
      .catch((e) => { if (mine === generation.current) { setFailed(errorMessage(e)); setWorking(false); } });
  }, [from, listId, people]);
  useEffect(load, [load]);
  // Someone may be ticking things off, or changing the plan, meanwhile.
  useLive(['meals', 'meal_votes', 'recipes', 'pantry', 'events', 'items'], load, 300, !adding);

  const chosen = (week?.items ?? []).filter((i) => isTicked(i, byHand));
  const add = async () => {
    setAdding(true);
    const ok = await act(async () => {
      let id = listId;
      if (id === NEW) {
        id = (await pb.collection('lists').create({ household: user.household, owner: user.id, name: newName.trim() || 'Shopping', shared: true })).id;
        setChoice(id); // if adding fails, trying again uses the list just made
      }
      await shopWeek(from, id, chosen);
      cheer(5);
    }, `The week's shopping is on ${lists?.find((l) => l.id === listId)?.name ?? (newName.trim() || 'Shopping')}`);
    setAdding(false);
    if (ok) onDone();
  };
  const keep = (item: WeekItem) => act(async () => {
    await hearth('/pantry/staple', { name: item.name });
    setByHand(({ [item.key]: _, ...rest }) => rest);
    load();
  }, `From now on Hearth knows you have ${item.name} at home`);

  const row = (item: WeekItem) => {
    const ticked = isTicked(item, byHand);
    return (
      <div key={item.key} className={'need' + (ticked ? ' ticked' : '')}>
        <label className="ing">
          <input type="checkbox" className="check" checked={ticked}
            onChange={() => setByHand({ ...byHand, [item.key]: !ticked })} />
          <span className="grow">
            <strong>{item.name}</strong>{item.quantity && <span className="qty"> {item.quantity}</span>}
            <br /><span className="small muted">{item.recipes.join(', ')}</span>
          </span>
        </label>
        {item.state === 'buy' && !ticked && (
          <button className="btn quiet small" onClick={() => keep(item)} aria-label={`Always have ${item.name} at home`}>Always have it</button>
        )}
      </div>
    );
  };
  const group = (state: WeekItem['state']) => (week?.items ?? []).filter((i) => i.state === state);
  const buy = group('buy'), home = group('home'), listed = group('listed');

  return (
    <div className="week-shop">
      <header className="stack" style={{ gap: 10 }}>
        <h2>Shop for the week</h2>
        {lists && (
          <label className="row small">Put it on
            <select className="field" value={listId} onChange={(e) => setChoice(e.target.value)} style={{ flex: 1, maxWidth: 'none' }}>
              {lists.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
              <option value={NEW}>A new list</option>
            </select>
          </label>
        )}
        {listId === NEW && <input className="field" value={newName} onChange={(e) => setNewName(e.target.value)} aria-label="New list name" />}
      </header>
      <div className="scroll" aria-busy={working}>
        {failed && <p role="alert">{failed} <button className="btn quiet small" onClick={load}>Try again</button></p>}
        {!week ? !failed && <p className="muted">Working it out…</p> : (
          <>
            <h3>Who's eating</h3>
            {week.meals.length === 0 && <p className="muted">No dinners from the recipe book are left this week.</p>}
            {week.meals.map((m) => (
              <Dinner key={m.id} meal={m} people={people[m.id] ?? m.people} onChange={(n) => setPeople({ ...people, [m.id]: n })} />
            ))}
            <div className={working ? 'working' : undefined}>
              {byAisle(buy).map(([aisle, items]) => (
                <section key={aisle} aria-label={aisle}><h3>{aisle}</h3>{items.map(row)}</section>
              ))}
              {week.meals.length > 0 && buy.length === 0 && <p className="muted">Nothing left to buy.</p>}
              {home.length > 0 && <section aria-label="You have this at home"><h3>You have this at home</h3>{home.map(row)}</section>}
              {listed.length > 0 && <section aria-label="Added before"><h3>Added to this list before</h3>{listed.map(row)}</section>}
            </div>
          </>
        )}
      </div>
      <footer>
        <button className="btn quiet" onClick={onDone}>Cancel</button>
        <button className="btn" disabled={!chosen.length || working || adding || !!failed} onClick={add}>
          {chosen.length ? `Add ${chosen.length} ${chosen.length === 1 ? 'thing' : 'things'}` : 'Tick what you need'}
        </button>
      </footer>
    </div>
  );
}

/** One dinner and how many it's for; unticked, it's left out. */
function Dinner({ meal, people, onChange }: { meal: ShopMeal; people: number; onChange: (people: number) => void }) {
  const day = WEEKDAY.format(parseDay(meal.date));
  const notes = [
    meal.away.length > 0 && (meal.home === 0 ? 'Nobody home' : `${meal.away.join(', ')} away`),
    meal.serves === 0 && people > 0 && "Doesn't say how many it serves, so as written",
  ].filter(Boolean);
  return (
    <div className={'dinner' + (people ? '' : ' out')}>
      <input type="checkbox" className="check" checked={people > 0} aria-label={`Shop for ${meal.title} on ${day}`}
        onChange={() => onChange(people ? 0 : Math.max(1, meal.home))} />
      <span className="grow">
        <span className="dinner-title"><strong>{day}</strong> {meal.title}</span>
        {notes.length > 0 && <><br /><span className="small muted">{notes.join('. ')}</span></>}
      </span>
      {people > 0 && meal.serves > 0 && (
        <span className="servings">
          <button onClick={() => onChange(Math.max(1, people - 1))} disabled={people <= 1} aria-label={`Fewer people for ${meal.title}`}>−</button>
          <b aria-live="polite" aria-label={`${people} ${people === 1 ? 'person' : 'people'}`}>{people}</b>
          <button onClick={() => onChange(Math.min(40, people + 1))} aria-label={`More people for ${meal.title}`}>+</button>
        </span>
      )}
    </div>
  );
}
