import { useMemo, useState, type FormEvent } from 'react';
import { Barcode, Pencil, Trash2 } from 'lucide-react';
import { BarcodeFlag } from './ShoppingTools';
import { hearth, pb, relativeTime, type PantryItem, type User } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import { Dialog, useAction, useToast } from '../ui';
import { isEmoji, STAPLE_EMOJI } from '../lib/emoji';
import { nameKey } from '../lib/names';
import { Egg } from '../doodles';

export function RanOutPage() {
  const user = useUser()!;
  const act = useAction();
  const { records: pantry } = useRecords<PantryItem>('pantry', `household = "${user.household}"`, 'name');
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  const [name, setName] = useState('');
  const [editing, setEditing] = useState<PantryItem | null>(null);
  const [scanning, setScanning] = useState(false);
  const out = pantry?.filter((p) => p.out_of_stock) ?? [];
  // Typing what ran out also finds it among the staples.
  const typed = nameKey(name);
  const home = useMemo(
    () => (pantry ?? []).filter((p) => !p.out_of_stock && (!typed || p.key.includes(typed) || nameKey(p.name).includes(typed))),
    [pantry, typed],
  );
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
        <button className="btn" disabled={!name.trim()}>Ran out</button>
        <button type="button" className="btn quiet" onClick={() => setScanning(true)} title="Scan its barcode"><Barcode size={18} aria-hidden />Scan</button>
      </form>
      <Dialog open={scanning} onClose={() => setScanning(false)}>{scanning && <BarcodeFlag onClose={() => setScanning(false)} />}</Dialog>
      <div className="pantry-cols">
        <section className="ran-out" aria-label="Needs buying">
          <h2>Needs buying</h2>
          <p className="small">These show at the top of every shopping list until someone buys them.</p>
          {pantry && out.length === 0 && (
            <div className="row" style={{ gap: 14 }}><Egg size={56} /><p>Nothing has run out. The cupboards are suspiciously well stocked.</p></div>
          )}
          {out.map((p) => (
            <div key={p.id} className="row" style={{ padding: '6px 0' }}>
              <span className="staple-emoji" aria-hidden>{p.icon}</span>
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
          <p className="small muted">Tap one when it runs out. Typing above finds it too.</p>
          {pantry && home.length === 0 && (
            <p className="muted" style={{ marginTop: 8 }}>{typed ? `No staple called "${name.trim()}" yet: Ran out adds it.` : 'Anything you flag stays here once it\'s bought.'}</p>
          )}
          {typed && home.length === 0 && (
            <button className="btn bare" style={{ marginTop: 6 }}
              onClick={() => act(() => hearth('/pantry/staple', { name: name.trim() }), `${name.trim()} is a staple now`).then((ok) => ok && setName(''))}>
              Just add it as a staple
            </button>
          )}
          <div className="staples">
            {home.map((p) => (
              <div key={p.id} className="staple">
                <button className="staple-flag" title={`${p.name} ran out`}
                  onClick={() => act(() => hearth('/pantry/flag', { name: p.name }), `${p.name} goes on every list`).then(() => setName(''))}>
                  <span className="staple-emoji" aria-hidden>{p.icon || '🛒'}</span>
                  <span className="staple-name">{p.name}</span>
                </button>
                <button className="staple-edit" aria-label={`Change ${p.name}`} title="Change the emoji, or forget it" onClick={() => setEditing(p)}>
                  <Pencil size={14} />
                </button>
              </div>
            ))}
          </div>
        </section>
        <Dialog open={!!editing} onClose={() => setEditing(null)}>
          {editing && (
            <StapleEditor item={editing} onClose={() => setEditing(null)} />
          )}
        </Dialog>
      </div>
    </>
  );
}

/** Picks a staple's emoji, or forgets the staple. */
function StapleEditor({ item, onClose }: { item: PantryItem; onClose: () => void }) {
  const act = useAction();
  const toast = useToast();
  async function forget() {
    if (!await act(() => pb.collection('pantry').delete(item.id))) return;
    onClose();
    toast(`Forgot ${item.name}`, async () => {
      const r = await hearth<{ id: string }>('/pantry/staple', { name: item.name });
      if (item.icon) await pb.collection('pantry').update(r.id, { icon: item.icon });
    });
  }
  const [own, setOwn] = useState('');
  const choose = (icon: string) => act(() => pb.collection('pantry').update(item.id, { icon })).then((ok) => ok && onClose());
  return (
    <div className="stack">
      <h2>{item.icon} {item.name}</h2>
      <p className="small muted">Choose an emoji to find it by.</p>
      <div className="emoji-grid">
        {STAPLE_EMOJI.map((e) => (
          <button key={e} aria-pressed={item.icon === e} onClick={() => choose(e)} aria-label={`Use ${e}`}>{e}</button>
        ))}
      </div>
      <form className="row" onSubmit={(e) => { e.preventDefault(); if (isEmoji(own)) choose(own.trim()); }}>
        <input className="field" value={own} onChange={(e) => setOwn(e.target.value)} placeholder="Or type any emoji" aria-label="Your own emoji" />
        <button className="btn quiet" disabled={!isEmoji(own)}>Use it</button>
      </form>
      <div className="row">
        <button className="btn bare" onClick={forget}>
          <Trash2 size={16} aria-hidden /> Forget this staple
        </button>
        <span className="grow" />
        <button className="btn quiet" onClick={onClose}>Done</button>
      </div>
    </div>
  );
}
