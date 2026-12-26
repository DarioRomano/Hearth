import { useState } from 'react';
import { Pencil, ThumbsDown, ThumbsUp, X } from 'lucide-react';
import { pb, type Recipe, type User } from '../lib/pb';
import { useUser } from '../lib/hooks';
import { agoInWords, cookedRecipe, rateRecipe, verdictOf, type Cooking, type Memory, type Verdict } from '../lib/memory';
import { parseDay } from '../lib/plan';
import { Dialog, useAction, useToast } from '../ui';
import { cheer } from '../pets';

const DAY = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', year: 'numeric' });

export function FavouriteBadge() {
  return <span className="favourite-badge"><ThumbsUp size={13} aria-hidden />Favourite</span>;
}

/** Everyone's thumbs, and when it was last made. */
export function MemoryLine({ recipe, memory, members }: { recipe: Recipe; memory: Memory | undefined; members: User[] }) {
  const user = useUser()!;
  const act = useAction();
  const mine = verdictOf(memory, user.id);
  const names = (ids: string[] = []) => ids.map((id) => members.find((m) => m.id === id)?.name).filter(Boolean).join(', ');
  const thumb = (v: 'up' | 'down') => {
    const who = memory?.[v] ?? [];
    const label = v === 'up' ? 'I like it' : 'Not for me';
    return (
      <button className={'vote' + (mine === v ? ' mine' : '')} aria-pressed={mine === v} aria-label={label}
        title={who.length ? `${label}. So far: ${names(who)}` : label}
        onClick={() => act(() => rateRecipe(recipe.id, mine === v ? '' : v))}>
        {v === 'up' ? <ThumbsUp size={16} aria-hidden /> : <ThumbsDown size={16} aria-hidden />}{who.length || ''}
      </button>
    );
  };
  return (
    <div className="row memory-line small">
      {thumb('up')}{thumb('down')}
      <span className="muted">
        {memory?.last
          ? <>Last made <b title={DAY.format(parseDay(memory.last))}>{agoInWords(memory.last)}</b>{memory.times > 1 && `, ${memory.times} times so far`}</>
          : 'Not made yet'}
      </span>
    </div>
  );
}

/** What people noted for next time. The times without a note are there to open too. */
export function CookingNotes({ cookings, members }: { cookings: Cooking[]; members: User[] }) {
  const user = useUser()!;
  const act = useAction();
  const [all, setAll] = useState(false);
  const [editing, setEditing] = useState<string | null>(null);
  const [text, setText] = useState('');
  if (cookings.length === 0) return null;
  const brief = cookings.filter((c) => c.note).slice(0, 3);
  const shown = all ? cookings : brief;
  return (
    <section className="cooking-notes" aria-label="Notes from cooking it">
      {shown.length > 0 && <h2>{brief.length ? 'Notes for next time' : 'When it was cooked'}</h2>}
      <ul>
        {shown.map((c) => (
          <li key={c.id}>
            {editing === c.id ? (
              <form className="stack grow" onSubmit={async (e) => {
                e.preventDefault();
                if (await act(() => pb.collection('cookings').update(c.id, { note: text.trim() }))) setEditing(null);
              }}>
                <textarea className="field" rows={2} maxLength={1000} autoFocus value={text} aria-label="Your note"
                  placeholder="Less salt next time" onChange={(e) => setText(e.target.value)} />
                <div className="row">
                  <button className="btn">Save</button>
                  <button type="button" className="btn bare" onClick={() => setEditing(null)}>Cancel</button>
                </div>
              </form>
            ) : (
              <>
                <div className="grow">
                  {c.note && <p className="note-text">{c.note}</p>}
                  <p className="small muted">{[members.find((m) => m.id === c.user)?.name, DAY.format(parseDay(c.day))].filter(Boolean).join(', ')}</p>
                </div>
                {c.user === user.id && (
                  <button className="btn bare" aria-label={c.note ? 'Change your note' : 'Add a note'} title={c.note ? 'Change your note' : 'Add a note'}
                    onClick={() => { setText(c.note); setEditing(c.id); }}><Pencil size={16} /></button>
                )}
                {all && (
                  <button className="btn bare" aria-label={`Remove ${DAY.format(parseDay(c.day))}`} title="Remove this time" onClick={() => {
                    if (confirm(`Forget that it was cooked on ${DAY.format(parseDay(c.day))}${c.note ? ', and the note' : ''}?`)) act(() => pb.collection('cookings').delete(c.id));
                  }}><X size={16} /></button>
                )}
              </>
            )}
          </li>
        ))}
      </ul>
      {(all || cookings.length > brief.length) && (
        <button className="btn bare small" onClick={() => { setAll(!all); setEditing(null); }}>
          {all ? 'Show less' : 'Every time it was cooked'}
        </button>
      )}
    </section>
  );
}

/**
 * How was it? A thumb and a note for next time. `earned` is what cooking it
 * was worth when that's saved already ("I cooked this"); null after cooking
 * mode, where saving here is what says it was cooked.
 */
export function HowWasIt({ recipe, open, earned, verdict, note, onClose }: {
  recipe: Recipe; open: boolean; earned: string | null; verdict: Verdict; note: string; onClose: () => void;
}) {
  return (
    <Dialog open={open} onClose={onClose}>
      <HowWasItForm recipe={recipe} earned={earned} verdict={verdict} note={note} onClose={onClose} />
    </Dialog>
  );
}

function HowWasItForm({ recipe, earned, verdict: before, note: noteBefore, onClose }: {
  recipe: Recipe; earned: string | null; verdict: Verdict; note: string; onClose: () => void;
}) {
  const act = useAction();
  const toast = useToast();
  // Only what's changed here is sent, so nothing given before is lost.
  const [verdict, setVerdict] = useState<Verdict | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const shown = verdict ?? before;
  return (
    <form className="stack how-was-it" onSubmit={async (e) => {
      e.preventDefault();
      const ok = await act(async () => {
        const r = await cookedRecipe(recipe.id, { ...(verdict !== null && { verdict }), ...(note !== null && { note }) });
        if (r.points) cheer(r.points);
        toast(r.points ? cookedMessage(r) : 'Saved for next time');
      });
      if (ok) onClose();
    }}>
      <h2>How was it?</h2>
      {earned && <p className="small muted">{earned}</p>}
      <div className="row">
        {(['up', 'down'] as const).map((v) => (
          <button key={v} type="button" className={'btn quiet grow' + (shown === v ? ' on' : '')} aria-pressed={shown === v}
            onClick={() => setVerdict(shown === v ? '' : v)}>
            {v === 'up' ? <><ThumbsUp size={18} aria-hidden />I like it</> : <><ThumbsDown size={18} aria-hidden />Not for me</>}
          </button>
        ))}
      </div>
      <label className="stack" style={{ gap: 6 }}>A note for next time
        <textarea className="field" rows={3} maxLength={1000} placeholder="Less salt next time" value={note ?? noteBefore}
          onChange={(e) => setNote(e.target.value)} />
      </label>
      <div className="row" style={{ justifyContent: 'flex-end' }}>
        <button type="button" className="btn quiet" onClick={onClose}>{earned ? 'Skip' : "I didn't cook it"}</button>
        <button className="btn" disabled={earned !== null && verdict === null && note === null}>{earned ? 'Save' : 'I cooked this'}</button>
      </div>
    </form>
  );
}

export function cookedMessage(r: { points: number; already?: boolean }): string {
  return r.already ? 'Already counted today. Enjoy it!' : `Cooked! +${r.points} points, and Haku is eyeing the leftovers.`;
}
