import { useState } from 'react';
import { Cat } from '../cats';
import { DID, petCat, useGame, type Game, type Member, type PetMood } from '../lib/game';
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
      <div className="pet-cards">
        <PetCard cat="haku" mood={game.pets.haku} verb="Bongo Haku" done={reload} />
        <PetCard cat="milo" mood={game.pets.milo} verb="Cuddle Milo" done={reload} />
      </div>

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
            <span className="pts">{f.points ? `+${f.points}` : ''}</span>
          </li>
        ))}
      </ul>
    </>
  );
}

function PetCard({ cat, mood, verb, done }: { cat: 'haku' | 'milo'; mood: PetMood; verb: string; done: () => void }) {
  const act = useAction();
  const [pose, setPose] = useState<'sit' | 'bongo'>('sit');
  const asleep = mood.mood === 'asleep';
  return (
    <div className="sheet pet-card">
      <div className="portrait">
        <Cat name={cat} pose={asleep ? 'sleep' : cat === 'haku' && pose === 'bongo' ? 'bongo' : cat === 'haku' && mood.mood !== 'bongoed' ? 'loaf' : 'sit'} size={140} />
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
