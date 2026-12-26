import { useMemo, useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { Check, ChevronLeft, ChevronRight, Heart, Plus, ShoppingBasket, X } from 'lucide-react';
import { pb, type Recipe, type ShoppingList, type User } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import {
  earned, isoDay, LEVEL, mondayOf, parseDay, pickMeal, shopWeek, suggestMeal, swapMeal, toggleVote, usePlan,
  type Alternative, type Hint, type Level, type Plan, type PlanDay, type PlanMeal,
} from '../lib/plan';
import { magnet } from '../doodles';
import { Dialog, useAction, useToast } from '../ui';
import { cheer } from '../pets';
import { FavouriteBadge } from './RecipeMemory';

const WEEKDAY = new Intl.DateTimeFormat(undefined, { weekday: 'short' });
const DAYMONTH = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short' });

/** Dinners for the week, chosen together, with an eye on how healthy the week is. */
export function PlanPage() {
  const user = useUser()!;
  const [from, setFrom] = useState(() => isoDay(mondayOf(new Date())));
  const { plan, reload } = usePlan(from);
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  const { records: recipes } = useRecords<Recipe>('recipes', `household = "${user.household}"`, 'title');
  const thisWeek = isoDay(mondayOf(new Date()));
  const move = (weeks: number) => {
    const d = parseDay(from);
    d.setDate(d.getDate() + 7 * weeks);
    setFrom(isoDay(d));
  };
  const last = parseDay(from);
  last.setDate(last.getDate() + 6);

  return (
    <>
      <div className="page-head">
        <h1>Meal plan</h1>
        <div className="row week-switch">
          <button className="btn bare" onClick={() => move(-1)} aria-label="Week before"><ChevronLeft size={20} /></button>
          <span className="week-label">{DAYMONTH.format(parseDay(from))} to {DAYMONTH.format(last)}</span>
          <button className="btn bare" onClick={() => move(1)} aria-label="Week after"><ChevronRight size={20} /></button>
          {from !== thisWeek && <button className="btn quiet" onClick={() => setFrom(thisWeek)}>This week</button>}
        </div>
      </div>
      <p className="muted plan-intro">
        Suggest dinners for the days ahead, vote for the ones you fancy, and pick one for each day. Hearth keeps an eye on
        how the week adds up.
      </p>
      {!plan ? <p className="muted">Loading the week…</p> : (
        <>
          <Balance plan={plan} />
          <Goals plan={plan} />
          {plan.hints.length > 0 && (
            <div className="hints">
              {plan.hints.map((h) => <HintCard key={h.id} hint={h} plan={plan} done={reload} />)}
            </div>
          )}
          <div className="plan-days">
            {plan.days.map((d) => (
              <DayCard key={d.date} day={d} members={members ?? []} recipes={recipes ?? []} done={reload} />
            ))}
          </div>
          <Ideas plan={plan} done={reload} />
          <ShopWeek plan={plan} />
        </>
      )}
    </>
  );
}

/** The week at a glance: one square per day, coloured by its dinner. */
function Balance({ plan }: { plan: Plan }) {
  const s = plan.summary;
  const levelOf = (d: PlanDay): Level | 'unrated' | 'open' => {
    const m = d.meals.find((x) => x.id === d.chosen);
    if (!m) return 'open';
    return m.health?.level ?? 'unrated';
  };
  const parts = [
    s.everyday && `${s.everyday} everyday`,
    s.sometimes && `${s.sometimes} now and then`,
    s.treat && `${s.treat} ${s.treat === 1 ? 'treat' : 'treats'}`,
    s.unrated && `${s.unrated} not from the book`,
  ].filter(Boolean);
  return (
    <section className="balance" aria-label="How the week adds up">
      <div className="balance-days">
        {plan.days.map((d) => {
          const l = levelOf(d);
          const m = d.meals.find((x) => x.id === d.chosen);
          return (
            <div key={d.date} className={`balance-day ${l}`}
              title={`${WEEKDAY.format(parseDay(d.date))}: ${m ? `${m.title} (${l === 'open' || l === 'unrated' ? 'not rated' : LEVEL[l]})` : 'nothing planned yet'}`}>
              <span>{WEEKDAY.format(parseDay(d.date)).slice(0, 2)}</span>
            </div>
          );
        })}
      </div>
      <p className="small">
        {s.planned === 0
          ? 'Nothing planned yet.'
          : <><strong>{s.planned} of 7 days planned</strong>{parts.length > 0 && `: ${parts.join(', ')}.`}</>}
      </p>
      <ul className="balance-key small muted" aria-hidden>
        <li><span className="dot everyday" />Everyday</li>
        <li><span className="dot sometimes" />Now and then</li>
        <li><span className="dot treat" />Treat</li>
      </ul>
    </section>
  );
}

export function LevelBadge({ level, title }: { level: Level; title?: string }) {
  return <span className={`level ${level}`} title={title}><span className={`dot ${level}`} />{LEVEL[level]}</span>;
}

function DayCard({ day, members, recipes, done }: { day: PlanDay; members: User[]; recipes: Recipe[]; done: () => void }) {
  const user = useUser()!;
  const act = useAction();
  const [adding, setAdding] = useState(false);
  const [text, setText] = useState('');
  const date = parseDay(day.date);
  const today = day.date === isoDay(new Date());
  const past = day.date < isoDay(new Date());
  const listId = `recipes-${day.date}`;

  const add = (e: FormEvent) => {
    e.preventDefault();
    const title = text.trim();
    if (!title) return;
    const recipe = recipes.find((r) => r.title.toLowerCase() === title.toLowerCase());
    void act(async () => {
      await suggestMeal(user.household, user.id, day.date, recipe?.title ?? title, recipe?.id);
      setText('');
      setAdding(false);
      done();
    });
  };

  return (
    <section className={'day-card' + (today ? ' today' : '') + (past ? ' past' : '')} aria-label={`${WEEKDAY.format(date)} ${DAYMONTH.format(date)}`}>
      <header>
        <h2>{WEEKDAY.format(date)}</h2>
        <span className="muted small">{DAYMONTH.format(date)}</span>
        {today && <span className="today-tag">Today</span>}
      </header>
      {!!day.away?.length && <p className="small muted">✈️ {day.away.join(', ')} away</p>}
      {day.meals.length === 0 && !adding && <p className="muted small">No ideas yet.</p>}
      <ul className="meals">
        {day.meals.map((m) => (
          <MealRow key={m.id} meal={m} chosen={m.id === day.chosen} members={members} done={done} />
        ))}
      </ul>
      {adding ? (
        <form onSubmit={add} className="stack" style={{ gap: 6 }}>
          <input className="field" list={listId} autoFocus value={text} onChange={(e) => setText(e.target.value)}
            placeholder="A recipe, or anything" aria-label={`Idea for ${WEEKDAY.format(date)}`} />
          <datalist id={listId}>{recipes.map((r) => <option key={r.id} value={r.title} />)}</datalist>
          <div className="row">
            <button className="btn" disabled={!text.trim()}>Suggest</button>
            <button type="button" className="btn bare" onClick={() => { setAdding(false); setText(''); }}>Cancel</button>
          </div>
        </form>
      ) : (
        <button className="btn bare add-idea" onClick={() => setAdding(true)}><Plus size={16} aria-hidden />Suggest a dinner</button>
      )}
    </section>
  );
}

function MealRow({ meal, chosen, members, done }: { meal: PlanMeal; chosen: boolean; members: User[]; done: () => void }) {
  const user = useUser()!;
  const act = useAction();
  const toast = useToast();
  const mine = meal.votes.includes(user.id);
  const nameOf = (id: string) => members.find((m) => m.id === id)?.name ?? '';
  const voters = meal.votes.map(nameOf).filter(Boolean);
  return (
    <li className={'meal' + (meal.picked ? ' picked' : '') + (chosen && !meal.picked ? ' leading' : '')}>
      <div className="meal-title">
        {meal.recipe ? <Link to={`/recipes/${meal.recipe}`}>{meal.title}</Link> : <span>{meal.title}</span>}
        {meal.health && <LevelBadge level={meal.health.level} title={[...(meal.health.good ?? []), ...(meal.health.watch ?? [])].join(', ')} />}
      </div>
      <div className="meal-actions">
        <button className={'vote' + (mine ? ' mine' : '')} aria-pressed={mine}
          aria-label={mine ? `Take back your vote for ${meal.title}` : `Vote for ${meal.title}`}
          title={voters.length ? `Votes: ${voters.join(', ')}` : 'Vote for it'}
          onClick={() => act(async () => { await toggleVote(user.household, user.id, meal); done(); })}>
          <Heart size={15} aria-hidden fill={mine ? 'currentColor' : 'none'} />{meal.votes.length || ''}
        </button>
        <span className="voters" aria-hidden>
          {meal.votes.slice(0, 4).map((v) => <span key={v} className={`avatar mini ${magnet(v)}`}>{nameOf(v).charAt(0).toUpperCase()}</span>)}
        </span>
        {meal.picked ? (
          <button className="btn quiet pick picked" onClick={() => act(async () => { await pickMeal(meal.id, false); done(); })}
            aria-label={`Unpick ${meal.title}`}><Check size={15} aria-hidden />Picked</button>
        ) : (
          <button className="btn quiet pick" onClick={() => act(async () => {
            const r = await pickMeal(meal.id);
            if (r.paws > 0 || r.bonuses.length) { cheer(r.paws); toast(earned(r)); }
            done();
          })}>Pick</button>
        )}
        {meal.addedBy === user.id && (
          <button className="btn bare" aria-label={`Remove ${meal.title}`}
            onClick={() => act(async () => { await pb.collection('meals').delete(meal.id); done(); })}><X size={15} /></button>
        )}
      </div>
    </li>
  );
}

/** A nudge about the week, with lighter tips and recipes to swap in. */
function HintCard({ hint, plan, done }: { hint: Hint; plan: Plan; done: () => void }) {
  const act = useAction();
  const insteadDay = plan.days.find((d) => d.meals.some((m) => m.id === hint.instead));
  const insteadMeal = insteadDay?.meals.find((m) => m.id === hint.instead);
  const today = isoDay(new Date());
  const openDay = plan.days.find((d) => !d.chosen && d.date >= today);
  const toast = useToast();
  const use = (a: Alternative) => act(async () => {
    const day = insteadDay ?? openDay;
    if (!day) return;
    const r = await swapMeal(a.recipe, insteadDay ? hint.instead : undefined, insteadDay ? undefined : day.date);
    toast(`${a.title} is on for ${WEEKDAY.format(parseDay(day.date))}` + (earned(r) ? `. ${earned(r)}` : ''));
    if (r.paws > 0) cheer(r.paws);
    done();
  });
  return (
    <aside className={`hint ${hint.tone}`}>
      <p className="hint-text">{hint.text}</p>
      {hint.tips && hint.tips.length > 0 && (
        <>
          <p className="small"><strong>{insteadMeal ? `To make ${insteadMeal.title} lighter:` : 'Lighter:'}</strong></p>
          <ul className="tips small">{hint.tips.map((t) => <li key={t}>{t}</li>)}</ul>
        </>
      )}
      {hint.alternatives && hint.alternatives.length > 0 && (insteadDay || openDay) && (
        <>
          <p className="small"><strong>{insteadMeal ? `Or instead of ${insteadMeal.title}:` : 'From your book:'}</strong></p>
          <ul className="alts">
            {hint.alternatives.map((a) => (
              <li key={a.recipe}>
                <div>
                  <Link to={`/recipes/${a.recipe}`}>{a.title}</Link> <LevelBadge level={a.level} />
                  <div className="small muted">{a.why}</div>
                </div>
                <button className="btn quiet" onClick={() => use(a)}>
                  {insteadDay ? 'Swap it in' : `Add to ${WEEKDAY.format(parseDay(openDay!.date))}`}
                </button>
              </li>
            ))}
          </ul>
        </>
      )}
    </aside>
  );
}

/** Lighter recipes from the book for the days still open. */
function Ideas({ plan, done }: { plan: Plan; done: () => void }) {
  const user = useUser()!;
  const act = useAction();
  const today = isoDay(new Date());
  const open = plan.days.filter((d) => !d.chosen && d.date >= today);
  const [day, setDay] = useState('');
  const target = day || open[0]?.date || '';
  if (plan.ideas.length === 0 || open.length === 0) return null;
  return (
    <section className="sheet ideas" aria-label="Ideas for the open days">
      <div className="row" style={{ flexWrap: 'wrap' }}>
        <h2 style={{ flex: 1 }}>Ideas for open days</h2>
        <label className="small row">For
          <select className="field" value={target} onChange={(e) => setDay(e.target.value)} style={{ width: 'auto' }}>
            {open.map((d) => <option key={d.date} value={d.date}>{WEEKDAY.format(parseDay(d.date))} {DAYMONTH.format(parseDay(d.date))}</option>)}
          </select>
        </label>
      </div>
      <p className="small muted">A few favourites you haven't had lately, then everyday meals, longest ago first.</p>
      <ul className="idea-list">
        {plan.ideas.map((i) => (
          <li key={i.recipe}>
            <button className="idea" onClick={() => act(async () => {
              await suggestMeal(user.household, user.id, target, i.title, i.recipe);
              done();
            }, `${i.title} suggested for ${WEEKDAY.format(parseDay(target))}`)}>
              <span className={`dot ${i.level}`} />
              <span><strong>{i.title}</strong> {i.favourite && <FavouriteBadge />}<span className="small muted"> {i.why}</span></span>
              <Plus size={16} aria-hidden />
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}

/** The week's chosen recipes onto a shopping list. */
function ShopWeek({ plan }: { plan: Plan }) {
  const user = useUser()!;
  const act = useAction();
  const [open, setOpen] = useState(false);
  const { records: lists } = useRecords<ShoppingList>('lists', open ? `household = "${user.household}"` : null);
  const fromBook = useMemo(
    () => plan.days.filter((d) => d.meals.some((m) => m.id === d.chosen && m.recipe)).length,
    [plan],
  );
  if (fromBook === 0) return null;
  return (
    <div className="shop-week">
      <button className="btn" onClick={() => setOpen(true)}><ShoppingBasket size={18} aria-hidden />Shop for the week</button>
      <span className="small muted">Adds what the {fromBook} {fromBook === 1 ? 'recipe' : 'recipes'} on the plan need to a list, merged with what's on it.</span>
      {open && (
        <Dialog open={open} onClose={() => setOpen(false)}>
          <h2>Shop for the week</h2>
          <p className="small muted">Which list should it go on?</p>
          {!lists ? <p className="muted">Loading lists…</p> : lists.length === 0 ? (
            <p>Make a list first, on the Lists page.</p>
          ) : (
            <div className="stack">
              {lists.map((l) => (
                <button key={l.id} className="btn quiet" onClick={() => act(async () => {
                  const r = await shopWeek(plan.from, l.id);
                  setOpen(false);
                  cheer(5);
                  return r;
                }, `The week's shopping is on ${l.name}`)}>{l.name}</button>
              ))}
            </div>
          )}
        </Dialog>
      )}
    </div>
  );
}

/** Paw points for the cats: how this week's plan is doing on its bonuses. */
function Goals({ plan }: { plan: Plan }) {
  const g = plan.goals;
  if (!g) return null;
  const tick = (ok: boolean) => <span className={'goal-tick' + (ok ? ' ok' : '')} aria-hidden>{ok ? '✓' : ''}</span>;
  return (
    <section className="goals" aria-label="Paw points this week">
      <div className="goal">
        <h3>Balanced week {g.balanced ? <span className="goal-done">+{g.balancedPaws} earned</span> : <span className="small muted">+{g.balancedPaws} paw points</span>}</h3>
        <ul className="small">
          <li>{tick(g.picked >= 5)}{Math.min(g.picked, 5)} of 5 dinners picked</li>
          <li>{tick(g.treats <= 1)}{g.treats} {g.treats === 1 ? 'treat' : 'treats'} (1 at most)</li>
          <li>{tick(g.everyday >= 3)}{Math.min(g.everyday, 3)} of 3 everyday dinners</li>
        </ul>
      </div>
      <div className="goal">
        <h3>Fish and beans {g.fishBeans ? <span className="goal-done">+{g.fishBeansPaws} earned</span> : <span className="small muted">+{g.fishBeansPaws} paw points</span>}</h3>
        <ul className="small">
          <li>{tick(g.fish)}A fish dinner</li>
          <li>{tick(g.beans)}Beans, lentils or chickpeas</li>
        </ul>
      </div>
      <p className="small muted goal-note">
        Everyday dinners earn {g.everydayPaws} paw points when picked, lighter swaps {g.swapPaws}
        {g.swapsLeft < 3 && ` (${g.swapsLeft} more this week)`}. Spend them on the cats on the <Link to="/cats">Haku &amp; Milo</Link> page.
      </p>
    </section>
  );
}
