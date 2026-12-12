import { useState } from 'react';
import { Link } from 'react-router';
import { Cat, ToyPic } from '../cats';
import { buyItem, DID, petCat, useGame, wearItem, type Game, type Member, type PetMood, type Recap, type ShopItem } from '../lib/game';
import { relativeTime, type User } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import { magnet } from '../doodles';
import { cheer } from '../pets';
import { useAction } from '../ui';

const DAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

export function CatsPage() {
  const { game, reload } = useGame();
  const user = useUser()!;
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  if (!game) return <div className="page-head"><h1>Haku &amp; Milo</h1></div>;
  const nameOf = (id: string) => members?.find((m) => m.id === id)?.name ?? '';

  return (
    <>
      <div className="page-head"><h1>Haku &amp; Milo</h1></div>
      {game.recap && <RecapCard recap={game.recap} />}
      <div className="pet-cards">
        <PetCard cat="haku" mood={game.pets.haku} verb="Bongo Haku" done={reload} outfit={game.wardrobe?.haku?.outfit} toy={game.wardrobe?.haku?.toy} />
        <PetCard cat="milo" mood={game.pets.milo} verb="Cuddle Milo" done={reload} outfit={game.wardrobe?.milo?.outfit} toy={game.wardrobe?.milo?.toy} />
      </div>

      <PawShop game={game} done={reload} />

      <h2 className="section-title" style={{ fontSize: '1.5rem', marginBottom: 14 }}>This week's quests</h2>
      <div className="quests">
        {game.quests.map((q) => (
          <div key={q.id} className={'sheet quest' + (q.done ? ' done' : '')}>
            <h3>{q.title}</h3>
            <p>{q.desc}</p>
            <div className="meter butter" role="progressbar" aria-valuemin={0} aria-valuemax={q.goal} aria-valuenow={q.progress}
              aria-label={`${q.title}: ${q.progress} of ${q.goal}`}>
              <span style={{ width: `${(100 * q.progress) / Math.max(1, q.goal)}%` }} />
            </div>
            <p className="small">
              <strong>{q.progress} of {q.goal}</strong>{q.perMember ? ' people' : ''}{q.done ? ', done!' : ''}
            </p>
            <p className="reward">
              Treat for {q.pets.map((p) => (p === 'haku' ? 'Haku' : 'Milo')).join(' and ')}: {q.treat}
            </p>
          </div>
        ))}
      </div>

      <div className="game-grid">
        <section className="sheet" aria-label="Leaderboard">
          <h2>This week</h2>
          <p className="small muted" style={{ marginBottom: 10 }}>
            {game.questsDone} quests finished so far, {game.totalPoints} points all told.
          </p>
          <Board members={game.members} me={user.id} />
        </section>
        <section className="sheet" aria-label="Points per day">
          <h2>Points per day</h2>
          <p className="small muted" style={{ marginBottom: 14 }}>The whole household, this week.</p>
          <DayChart game={game} />
        </section>
      </div>

      <h2 className="section-title" style={{ fontSize: '1.5rem', marginBottom: 6 }}>Toys</h2>
      <p className="muted small" style={{ marginBottom: 14 }}>
        Every finished quest earns a treat. Haku has had {game.pets.haku.treats}, Milo {game.pets.milo.treats}.
      </p>
      <div className="toys">
        {game.toys.map((t) => (
          <div key={t.id} className={'toy' + (t.unlocked ? '' : ' locked')}>
            <h3>{t.name}</h3>
            <p className="small">{t.unlocked ? t.desc : `For ${t.pet === 'haku' ? 'Haku' : 'Milo'}, after ${t.treats} ${t.treats === 1 ? 'treat' : 'treats'}.`}</p>
          </div>
        ))}
      </div>

      <h2 className="section-title" style={{ fontSize: '1.5rem', marginBottom: 14 }}>Achievements</h2>
      <div className="achievements">
        {game.achievements.map((a) => {
          const who = a.by.includes('household') ? 'Everyone' : a.by.map(nameOf).filter(Boolean).join(', ');
          return (
            <div key={a.id} className={'achievement' + (a.by.length ? '' : ' locked')}>
              <h3>{a.title}</h3>
              <p className="small">{a.desc}</p>
              {who && <p className="small"><strong>{who}</strong></p>}
            </div>
          );
        })}
      </div>

      <h2 className="section-title" style={{ fontSize: '1.5rem', marginBottom: 10 }}>Lately</h2>
      {game.feed.length === 0 && <p className="muted">Nothing yet. Tick something off a list and the cats will notice.</p>}
      <ul className="feed sheet" style={{ maxWidth: 720 }}>
        {game.feed.map((f, i) => (
          <li key={i}>
            <span><strong>{f.who}</strong> {DID[f.kind] ?? f.kind} {f.label && !['bongo', 'cuddle', 'tv_quiz'].includes(f.kind) ? f.label : f.kind === 'bongo' ? 'Haku' : f.kind === 'cuddle' ? 'Milo' : ''}</span>
            <span className="small muted">{relativeTime(f.at)}</span>
            <span className="pts">{f.points ? `+${f.points}` : ''}{f.paws ? <span className="paw-pts"> +{f.paws} paws</span> : null}</span>
          </li>
        ))}
      </ul>
    </>
  );
}

function PetCard({ cat, mood, verb, done, outfit, toy }: {
  cat: 'haku' | 'milo'; mood: PetMood; verb: string; done: () => void; outfit?: string; toy?: string;
}) {
  const act = useAction();
  const [pose, setPose] = useState<'sit' | 'bongo'>('sit');
  const asleep = mood.mood === 'asleep';
  return (
    <div className="sheet pet-card">
      <div className="portrait">
        <Cat name={cat} pose={asleep ? 'sleep' : cat === 'haku' && pose === 'bongo' ? 'bongo' : cat === 'haku' && mood.mood !== 'bongoed' ? 'loaf' : 'sit'} size={140} outfit={outfit} />
        {toy && <span className="portrait-toy" title="Favourite toy"><ToyPic toy={toy} size={44} /></span>}
      </div>
      <div className="stack" style={{ gap: 8 }}>
        <h2>{mood.name}</h2>
        <p>{mood.line}</p>
        <div className="meter" role="meter" aria-valuemin={0} aria-valuemax={100} aria-valuenow={mood.happiness} aria-label={`${mood.name}'s happiness`}>
          <span style={{ width: `${mood.happiness}%` }} />
        </div>
        <p className="small muted">
          Happiness {mood.happiness}%. {mood.treats} {mood.treats === 1 ? 'treat' : 'treats'} so far.
          {mood.fan && <> Favourite person this week: {mood.fan}.</>}
        </p>
        <button className="btn quiet" onClick={async () => {
          if (cat === 'haku') { setPose('bongo'); setTimeout(() => setPose('sit'), 2400); }
          await act(async () => { const r = await petCat(cat); cheer(r.points); done(); });
        }}>{verb}</button>
      </div>
    </div>
  );
}

function Board({ members, me }: { members: Member[]; me: string }) {
  return (
    <table className="board">
      <thead>
        <tr><th>Who</th><th>Level</th><th style={{ textAlign: 'right' }}>This week</th><th style={{ textAlign: 'right' }}>Streak</th></tr>
      </thead>
      <tbody>
        {members.map((m) => (
          <tr key={m.id}>
            <td>
              <div className="who">
                <span className={`avatar ${magnet(m.id)}`} aria-hidden>{m.name.charAt(0).toUpperCase()}</span>
                <span><strong>{m.name}</strong>{m.id === me && <span className="muted"> (you)</span>}</span>
              </div>
            </td>
            <td>
              <div className="small"><strong>{m.level}</strong> {m.title}</div>
              <div className="meter lilac" style={{ height: 8, marginTop: 4 }} role="progressbar" aria-valuemin={m.levelFrom}
                aria-valuemax={m.levelTo} aria-valuenow={m.xp} aria-label={`${m.name}: ${m.xp} of ${m.levelTo} points to the next level`}>
                <span style={{ width: `${(100 * (m.xp - m.levelFrom)) / Math.max(1, m.levelTo - m.levelFrom)}%` }} />
              </div>
            </td>
            <td className="num">{m.weekPoints}</td>
            <td className="num">{m.streak ? `${m.streak} d` : '–'}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** Household points per day this week: one series, so one colour and no legend. */
function DayChart({ game }: { game: Game }) {
  const [tip, setTip] = useState<{ x: number; y: number; text: string } | null>(null);
  const totals = DAYS.map((_, d) => game.members.reduce((s, m) => s + (m.days[d] ?? 0), 0));
  const today = (new Date().getDay() + 6) % 7;
  const max = Math.max(10, ...totals);
  const step = max > 60 ? 20 : max > 30 ? 10 : 5;
  const top = Math.ceil(max / step) * step;
  const W = 420, H = 200, L = 32, B = 26, T = 8;
  const bw = (W - L) / 7;
  const y = (v: number) => T + (H - T - B) * (1 - v / top);
  return (
    <div className="chart" onMouseLeave={() => setTip(null)}>
      <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label={`Points per day: ${totals.map((t, i) => `${DAYS[i]} ${t}`).join(', ')}`}>
        {Array.from({ length: top / step + 1 }, (_, i) => i * step).map((v) => (
          <g key={v}>
            <line className="grid" x1={L} x2={W} y1={y(v)} y2={y(v)} />
            <text className="axis" x={L - 6} y={y(v) + 4} textAnchor="end">{v}</text>
          </g>
        ))}
        {totals.map((t, i) => {
          const x = L + i * bw + bw * 0.2;
          const h = y(0) - y(t);
          return (
            <g key={i}
              onMouseEnter={() => setTip({ x: ((x + bw * 0.3) / W) * 100, y: (y(t) / H) * 100, text: `${DAYS[i]}: ${t} points` })}>
              <rect className="hit" x={L + i * bw} y={T} width={bw} height={H - T - B} />
              {t > 0 && <path className="bar" d={roundedTop(x, y(t), bw * 0.6, h)} />}
              <text className="axis" x={x + bw * 0.3} y={H - 8} textAnchor="middle" fontWeight={i === today ? 800 : 400}>
                {i === today ? 'Today' : DAYS[i]}
              </text>
            </g>
          );
        })}
      </svg>
      {tip && <div className="chart-tip" style={{ left: `${tip.x}%`, top: `${tip.y}%` }}>{tip.text}</div>}
    </div>
  );
}

/** A bar with 4px rounded top corners, flat on the baseline. */
function roundedTop(x: number, y: number, w: number, h: number) {
  const r = Math.min(4, h, w / 2);
  return `M${x},${y + h} V${y + r} Q${x},${y} ${x + r},${y} H${x + w - r} Q${x + w},${y} ${x + w},${y + r} V${y + h} Z`;
}

/** Paw points: earned by healthy meal planning, spent on the cats. */
function PawShop({ game, done }: { game: Game; done: () => void }) {
  const act = useAction();
  const { paws, shop } = game;
  const outfits = shop.filter((i) => i.kind === 'outfit');
  const toys = shop.filter((i) => i.kind === 'toy');
  return (
    <section className="paw-shop" aria-label="Paw points and the cats' shop">
      <div className="paw-head">
        <div className="paw-balance">
          <span className="paw-number">{paws.balance}</span>
          <span>paw points<span className="small muted"> to spend{paws.week > 0 && `, ${paws.week} earned this week`}</span></span>
        </div>
        <div className="paw-earn small">
          <strong>Earned by planning healthy dinners together</strong> on the <Link to="/plan">meal plan</Link>:
          <ul>
            <li>Pick an everyday dinner: <strong>3</strong>, a now-and-then one: <strong>1</strong></li>
            <li>Swap in something lighter from a hint: <strong>5</strong></li>
            <li>A balanced week (5 dinners, at most 1 treat, 3 everyday): <strong>15</strong></li>
            <li>Fish and beans in the same week: <strong>5</strong>. Cooking an everyday recipe: <strong>3</strong></li>
          </ul>
        </div>
      </div>
      <h2 className="section-title" style={{ fontSize: '1.3rem' }}>Outfits</h2>
      <div className="shop-grid">
        {outfits.map((item, i) => <ShopCard key={item.id} item={item} balance={paws.balance} preview={item.wornBy ?? (i % 2 ? 'haku' : 'milo')} act={act} done={done} />)}
      </div>
      <h2 className="section-title" style={{ fontSize: '1.3rem' }}>Toys</h2>
      <div className="shop-grid">
        {toys.map((item) => <ShopCard key={item.id} item={item} balance={paws.balance} act={act} done={done} />)}
      </div>
    </section>
  );
}

function ShopCard({ item, balance, preview, act, done }: {
  item: ShopItem; balance: number; preview?: 'haku' | 'milo'; act: ReturnType<typeof useAction>; done: () => void;
}) {
  const short = item.price - balance;
  const name = (c: 'haku' | 'milo') => (c === 'haku' ? 'Haku' : 'Milo');
  return (
    <div className={'shop-card' + (item.owned ? ' owned' : '')}>
      <div className="shop-pic">
        {item.kind === 'outfit'
          ? <Cat name={preview ?? 'milo'} pose="sit" size={96} outfit={item.id} />
          : <ToyPic toy={item.id} size={72} />}
      </div>
      <h3>{item.name}</h3>
      <p className="small muted">{item.desc}</p>
      {item.owned ? (
        <div className="row" style={{ flexWrap: 'wrap', gap: 6 }}>
          {(['haku', 'milo'] as const).map((c) => item.wornBy === c ? (
            <button key={c} className="btn quiet on" onClick={() => act(async () => { await wearItem(c, '', item.kind); done(); })}>
              {item.kind === 'outfit' ? `Take off ${name(c)}` : `Take from ${name(c)}`}
            </button>
          ) : (
            <button key={c} className="btn quiet" onClick={() => act(async () => { await wearItem(c, item.id); done(); },
              item.kind === 'outfit' ? `${name(c)} is wearing the ${item.name.toLowerCase()}` : `${name(c)} has a new favourite`)}>
              {item.kind === 'outfit' ? `Put on ${name(c)}` : `Give ${name(c)}`}
            </button>
          ))}
        </div>
      ) : (
        <button className="btn" disabled={short > 0} onClick={() => act(async () => { await buyItem(item.id); cheerShop(); done(); }, `Bought: ${item.name}`)}>
          {short > 0 ? `${item.price} paws (${short} to go)` : `Buy for ${item.price} paws`}
        </button>
      )}
    </div>
  );
}

function cheerShop() {
  window.dispatchEvent(new CustomEvent('hearth:cheer', { detail: 0 }));
}

/** Last week in a few numbers, and who earned the most. */
function RecapCard({ recap }: { recap: Recap }) {
  const lines = [
    recap.star && `${recap.star} was the week's star with ${recap.starPoints} points.`,
    recap.healthiest && `Healthiest pick: ${recap.healthiest}.`,
  ].filter(Boolean);
  return (
    <section className="sheet" aria-label="Last week" style={{ marginBottom: 20 }}>
      <h2 style={{ marginBottom: 2 }}>Last week</h2>
      <p className="small muted">{recap.week[0].toUpperCase() + recap.week.slice(1)}</p>
      <div className="recap">
        <div><b>{recap.dinners}</b>dinners planned{recap.dinners > 0 && <span className="small muted"> ({recap.everyday} everyday, {recap.treats} {recap.treats === 1 ? 'treat' : 'treats'})</span>}</div>
        <div><b>{recap.cooked}</b>cooked</div>
        <div><b>{recap.bought}</b>bought</div>
        <div><b>{recap.points}</b>points</div>
        <div><b>{recap.paws}</b>paw points</div>
      </div>
      {lines.length > 0 && <p style={{ marginTop: 10 }}>{lines.join(' ')}</p>}
    </section>
  );
}
