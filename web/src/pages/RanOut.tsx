import { useState, type FormEvent } from 'react';
import { Trash2 } from 'lucide-react';
import { hearth, pb, relativeTime, type PantryItem, type User } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import { useAction } from '../ui';
import { Egg } from '../doodles';

export function RanOutPage() {
  const user = useUser()!;
  const act = useAction();
  const { records: pantry } = useRecords<PantryItem>('pantry', `household = "${user.household}"`, 'name');
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  const [name, setName] = useState('');
  const out = pantry?.filter((p) => p.out_of_stock) ?? [];
  const home = pantry?.filter((p) => !p.out_of_stock) ?? [];
  const who = (id: string) => (id === user.id ? 'you' : members?.find((m) => m.id === id)?.name || 'someone');

  async function flag(e: FormEvent) {
    e.preventDefault();
    const n = name.trim();
    if (!n) return;
    setName('');
    await act(() => hearth('/pantry/flag', { name: n }), `${n} goes on every list`);
  }
  const restock = (p: PantryItem) => act(() => hearth('/pantry/bought', { name: p.name }));

  return (
    <>
      <div className="page-head"><h1>Ran out</h1></div>
      <form className="row flag-form" onSubmit={flag}>
        <input className="field" value={name} onChange={(e) => setName(e.target.value)} placeholder="Uh oh, what ran out? e.g. olive oil" aria-label="What ran out?" />
        <button className="btn" disabled={!name.trim()}>Flag it</button>
      </form>
      <div className="pantry-cols">
        <section className="ran-out" aria-label="Needs buying">
          <h2>Needs buying</h2>
          <p className="small">These show at the top of every shopping list until someone buys them.</p>
          {pantry && out.length === 0 && (
            <div className="row" style={{ gap: 14 }}><Egg size={56} /><p>Nothing has run out. The cupboards are suspiciously well stocked.</p></div>
          )}
          {out.map((p) => (
            <div key={p.id} className="row" style={{ padding: '6px 0' }}>
              <div className="grow">
                <strong>{p.name}</strong>
                <div className="small">Flagged by {who(p.flagged_by)} {relativeTime(p.flagged_at)}</div>
              </div>
              <button className="btn quiet" onClick={() => restock(p)}>Got it</button>
            </div>
          ))}
        </section>
        <section aria-label="Staples at home">
          <h2>Staples at home</h2>
          <p className="small muted">Things you've flagged before. One click when they run out again. Recipes leave these unticked.</p>
          {pantry && home.length === 0 && <p className="muted">Anything you flag stays here once it's bought.</p>}
          {home.map((p) => (
            <div key={p.id} className="item">
              <span className="grow">{p.name}</span>
              <button className="chip-btn" onClick={() => act(() => hearth('/pantry/flag', { name: p.name }))}>Ran out</button>
              <button className="btn bare del" aria-label={`Forget ${p.name}`} title="Forget this staple"
                onClick={() => act(() => pb.collection('pantry').delete(p.id))}><Trash2 size={18} /></button>
            </div>
          ))}
        </section>
      </div>
    </>
  );
}
