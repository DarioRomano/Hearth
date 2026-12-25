import { useRef, useState, type ClipboardEvent, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { Copy, Lock, Mic, Pencil, Plus, ReceiptText, Settings2, ShoppingCart, Trash2, Users, X } from 'lucide-react';
import { canListen, listen, spokenItems } from '../lib/voice';
import { ReceiptReview } from './ShoppingTools';
import { hearth, pb, relativeTime, type Item, type PantryItem, type ShoppingList } from '../lib/pb';
import { useRecord, useRecords, useUser } from '../lib/hooks';
import { parseIngredient } from '../lib/ingredients';
import { copyText, Dialog, SharedToggle, useAction, useToast } from '../ui';
import { byAisle, pastedLines } from '../lib/cooking';
import { useFrequent } from '../lib/shopping';
import { useServerConfig } from '../App';
import { Basket, Empty } from '../doodles';
import { cheer } from '../pets';

export function ListsPage() {
  const user = useUser()!;
  const { id } = useParams();
  const navigate = useNavigate();
  const act = useAction();
  const { records: lists } = useRecords<ShoppingList>('lists', `household = "${user.household}"`);
  const [creating, setCreating] = useState(false);

  // Open the most recent list when none is chosen.
  const openId = id ?? lists?.[0]?.id;

  async function create(name: string, shared: boolean) {
    await act(async () => {
      const list = await pb.collection('lists').create<ShoppingList>({ household: user.household, owner: user.id, name, shared });
      setCreating(false);
      navigate(`/lists/${list.id}`);
    });
  }

  return (
    <>
      <div className="page-head">
        <h1>Shopping lists</h1>
        <button className="btn" onClick={() => setCreating(true)}><Plus size={18} aria-hidden />New list</button>
      </div>
      {lists && lists.length === 0 ? (
        <Empty art={<Basket />} title="No lists yet">
          Start one for the weekly shop. Shared lists show up for everyone in the household, so whoever's
          at the shop can tick things off.
        </Empty>
      ) : (
        <div className="two-pane">
          <nav className="list-index" aria-label="Lists">
            {lists?.map((l) => (
              <Link key={l.id} to={`/lists/${l.id}`} className={'list-link' + (l.id === openId ? ' active' : '')}
                aria-current={l.id === openId ? 'page' : undefined}>
                {l.shared ? <Users size={16} aria-label="Shared" /> : <Lock size={16} aria-label="Private" />}
                <span className="grow">{l.name}</span>
                <span className="small muted">{relativeTime(l.updated)}</span>
              </Link>
            ))}
          </nav>
          {openId && <ListView key={openId} id={openId} />}
        </div>
      )}
      <Dialog open={creating} onClose={() => setCreating(false)}>
        <ListForm title="New list" submitLabel="Create list" onSubmit={create} onCancel={() => setCreating(false)} />
      </Dialog>
    </>
  );
}

function ListForm(props: {
  title: string; submitLabel: string; initialName?: string; initialShared?: boolean; canChangeSharing?: boolean;
  onSubmit: (name: string, shared: boolean) => void; onCancel: () => void;
}) {
  const [name, setName] = useState(props.initialName ?? '');
  const [shared, setShared] = useState(props.initialShared ?? true);
  return (
    <form className="stack" onSubmit={(e) => { e.preventDefault(); props.onSubmit(name.trim(), shared); }}>
      <h2>{props.title}</h2>
      <label className="label">Name
        <input className="field" value={name} onChange={(e) => setName(e.target.value)} required autoFocus />
      </label>
      <SharedToggle shared={shared} onChange={setShared} disabled={props.canChangeSharing === false} />
      <div className="row" style={{ justifyContent: 'flex-end' }}>
        <button type="button" className="btn quiet" onClick={props.onCancel}>Cancel</button>
        <button className="btn">{props.submitLabel}</button>
      </div>
    </form>
  );
}

export function listAsText(name: string, items: Item[], ranOut: PantryItem[]): string {
  const line = (box: string, i: { quantity?: string; name: string }) => `${box} ${[i.quantity, i.name].filter(Boolean).join(' ')}`;
  return [
    name,
    ...ranOut.map((p) => `☐ ${p.name} (ran out)`),
    ...items.filter((i) => !i.checked).map((i) => line('☐', i)),
    ...items.filter((i) => i.checked).map((i) => line('☑', i)),
  ].join('\n');
}

function ListView({ id }: { id: string }) {
  const user = useUser()!;
  const navigate = useNavigate();
  const act = useAction();
  const list = useRecord<ShoppingList>('lists', id);
  const { records: items } = useRecords<Item>('items', `list = "${id}"`, 'created');
  const { records: ranOut } = useRecords<PantryItem>('pantry', `household = "${user.household}" && out_of_stock = true`, 'name');
  const [text, setText] = useState('');
  const [editingList, setEditingList] = useState(false);
  const [editing, setEditing] = useState<string | null>(null);
  const toast = useToast();
  const [order, setOrder] = useState(() => localStorage.getItem('hearth.listOrder') ?? 'aisle');
  const quick = useFrequent(id, items);
  const [listening, setListening] = useState(false);
  const [receipt, setReceipt] = useState<File | null>(null);
  const config = useServerConfig();
  const receiptFile = useRef<HTMLInputElement>(null);

  if (list === undefined) return <p className="muted">This list was deleted.</p>;
  if (!list) return null;
  const toBuy = items?.filter((i) => !i.checked) ?? [];
  const inCart = items?.filter((i) => i.checked) ?? [];

  async function add(e: FormEvent) {
    e.preventDefault();
    const parsed = parseIngredient(text);
    if (!parsed.name) return;
    setText('');
    await act(() => hearth(`/lists/${id}/add`, { ingredients: [parsed] }));
  }

  // A whole list pasted at once: one item per line.
  function paste(e: ClipboardEvent<HTMLInputElement>) {
    const lines = pastedLines(e.clipboardData.getData('text'));
    if (lines.length < 2) return;
    e.preventDefault();
    const ingredients = lines.map(parseIngredient).filter((p) => p.name);
    act(() => hearth(`/lists/${id}/add`, { ingredients }), `Added ${ingredients.length} items`);
  }

  // Taken off by mistake? Put back as it was.
  const putBack = (gone: Item[]) => () => Promise.all(gone.map((i) => pb.collection('items').create({
    list: i.list, name: i.name, quantity: i.quantity, checked: i.checked, recipe_title: i.recipe_title, added_by: i.added_by,
  })));
  async function remove(gone: Item[]) {
    if (!gone.length) return;
    const ok = await act(() => Promise.all(gone.map((i) => pb.collection('items').delete(i.id))));
    if (ok) toast(gone.length === 1 ? `Removed ${gone[0].name}` : `Cleared ${gone.length} items`, putBack(gone));
  }

  // Say it: "milk, eggs and bread" becomes three items.
  function speak() {
    setListening(true);
    listen(
      (said) => {
        const ingredients = spokenItems(said).map(parseIngredient).filter((p) => p.name);
        if (ingredients.length) act(() => hearth(`/lists/${id}/add`, { ingredients }), `Added ${ingredients.map((i) => i.name).join(', ')}`);
      },
      (why) => toast(why),
      () => setListening(false),
    );
  }

  async function atShop() {
    await act(async () => {
      const r = await hearth<{ sent: boolean; why?: string }>('/at-shop', { list: id });
      toast(r.sent ? 'Told the household you are at the shop' : r.why ?? 'Not sent');
    });
  }

  function setOrderTo(o: string) {
    localStorage.setItem('hearth.listOrder', o);
    setOrder(o);
  }

  async function toggle(item: Item) {
    await act(async () => {
      await pb.collection('items').update(item.id, { checked: !item.checked });
      if (!item.checked) cheer(2);
      // Buying something flagged as run out puts it back in stock.
      if (!item.checked) await hearth('/pantry/bought', { name: item.name });
    });
  }

  const row = (item: Item) => (
    <div key={item.id} className={'item' + (item.checked ? ' done' : '')}>
      <input type="checkbox" className="check" checked={item.checked} onChange={() => toggle(item)} aria-label={`${item.name} bought`} />
      <div className="grow">
        {editing === item.id ? (
          <form onSubmit={(e) => {
            e.preventDefault();
            const value = new FormData(e.currentTarget).get('line') as string;
            const p = parseIngredient(value);
            setEditing(null);
            if (p.name) act(() => pb.collection('items').update(item.id, p));
          }}>
            <input name="line" className="inline-edit" aria-label={`Change ${item.name}`} defaultValue={[item.quantity, item.name].filter(Boolean).join(' ')} autoFocus
              onBlur={(e) => e.currentTarget.form?.requestSubmit()} onKeyDown={(e) => e.key === 'Escape' && setEditing(null)} />
          </form>
        ) : (
          <button className="btn bare item-name" onClick={() => toggle(item)} tabIndex={-1}>
            {item.quantity && <span className="qty">{item.quantity}</span>}
            <span className="name">{item.name}</span>
          </button>
        )}
        {item.recipe_title && <div className="small muted">for {item.recipe_title}</div>}
      </div>
      {editing !== item.id && (
        <button className="btn bare del" onClick={() => setEditing(item.id)} aria-label={`Edit ${item.name}`} title="Edit"><Pencil size={16} /></button>
      )}
      <button className="btn bare del" onClick={() => remove([item])} aria-label={`Remove ${item.name}`} title="Remove">
        <X size={18} />
      </button>
    </div>
  );

  return (
    <section className="sheet" aria-label={list.name}>
      <div className="row">
        <h2 className="grow">{list.name}</h2>
        {list.shared && config?.news && (
          <button className="btn bare" title="Tell the household you're at the shop" aria-label="I'm at the shop" onClick={atShop}>
            <ShoppingCart size={18} />
          </button>
        )}
        <button className="btn bare" title="Photograph the receipt: saves what it cost and ticks off what you bought" aria-label="Photograph the receipt" onClick={() => {
          if (config && !config.scanEnabled) toast('Reading receipts here needs an AI key on the server. The Android app can read them on the phone.');
          else receiptFile.current?.click();
        }}><ReceiptText size={18} /></button>
        <input ref={receiptFile} type="file" accept="image/*" hidden aria-label="Receipt photo"
          onChange={(e) => { const f = e.target.files?.[0]; if (f) setReceipt(f); e.target.value = ''; }} />
        <button className="btn bare" title="Copy as text" aria-label="Copy list as text"
          onClick={() => act(() => copyText(listAsText(list.name, items ?? [], ranOut ?? [])), 'List copied')}><Copy size={18} /></button>
        <button className="btn bare" title="Rename or change sharing" aria-label="List settings" onClick={() => setEditingList(true)}><Settings2 size={18} /></button>
        <button className="btn bare" title="Delete list" aria-label="Delete list" onClick={async () => {
          if (confirm(`Delete "${list.name}" and everything on it?`) && await act(() => pb.collection('lists').delete(id))) navigate('/lists');
        }}><Trash2 size={18} /></button>
      </div>
      <p className="small muted">{list.shared ? 'Shared with the household' : 'Private'}</p>

      <form className="row" onSubmit={add} style={{ marginTop: 16 }}>
        <input className="field" value={text} onChange={(e) => setText(e.target.value)} onPaste={paste}
          placeholder='Add an item, e.g. "2 l milk", or paste a whole list' aria-label="Add an item" />
        {canListen() && !text.trim() && (
          <button type="button" className={'btn quiet' + (listening ? ' listening' : '')} onClick={speak} disabled={listening}
            aria-label="Add by voice" title="Say what to add: milk, eggs and bread">
            <Mic size={18} />
          </button>
        )}
        <button className="btn" disabled={!text.trim()} aria-label="Add"><Plus size={18} aria-hidden /><span className="wide-only">Add</span></button>
      </form>
      {quick.length > 0 && (
        <div className="quick-add" aria-label="Often bought">
          {quick.map((q) => (
            <button key={q} onClick={() => act(() => hearth(`/lists/${id}/add`, { ingredients: [{ quantity: '', name: q }] }))}>+ {q}</button>
          ))}
        </div>
      )}

      {!!ranOut?.length && (
        <div className="ran-out">
          <h3>Ran out at home</h3>
          <p className="small" style={{ marginBottom: 4 }}>Tick when it's in the basket.</p>
          {ranOut.map((p) => (
            <label key={p.id} className="row" style={{ padding: '3px 0', cursor: 'pointer' }}>
              <input type="checkbox" className="check" checked={false}
                onChange={() => act(async () => { await hearth('/pantry/bought', { name: p.name }); cheer(2); })} />
              {p.icon && <span aria-hidden>{p.icon}</span>}
              {p.name}
            </label>
          ))}
        </div>
      )}

      {toBuy.length > 0 && (
        <div className="row">
          <div className="section-title grow">To buy</div>
          <label className="small muted row" style={{ gap: 6 }}>
            <select className="field" style={{ width: 'auto', padding: '3px 8px' }} value={order} onChange={(e) => setOrderTo(e.target.value)} aria-label="Order">
              <option value="aisle">By aisle</option>
              <option value="added">As added</option>
            </select>
          </label>
        </div>
      )}
      {order === 'aisle'
        ? byAisle(toBuy).map(([aisle, its]) => (
          <div key={aisle}>
            <div className="aisle-title">{aisle}</div>
            {its.map(row)}
          </div>
        ))
        : toBuy.map(row)}
      {items && toBuy.length === 0 && !ranOut?.length && (
        <p className="muted" style={{ padding: '16px 0' }}>{inCart.length ? 'All done. Off you go!' : 'Nothing on here yet. Add the first thing above.'}</p>
      )}
      {inCart.length > 0 && (
        <>
          <div className="row">
            <div className="section-title grow">In the cart</div>
            <button className="btn bare small" onClick={() => remove(inCart)}>
              Clear ticked items
            </button>
          </div>
          {inCart.map(row)}
        </>
      )}

      <Dialog open={!!receipt} onClose={() => setReceipt(null)}>
        {receipt && <ReceiptReview listId={id} file={receipt} onClose={() => setReceipt(null)} />}
      </Dialog>
      <Dialog open={editingList} onClose={() => setEditingList(false)}>
        <ListForm title="List settings" submitLabel="Save" initialName={list.name} initialShared={list.shared}
          canChangeSharing={list.owner === user.id}
          onCancel={() => setEditingList(false)}
          onSubmit={async (name, shared) => {
            const change = list.owner === user.id ? { name, shared } : { name };
            if (await act(() => pb.collection('lists').update(id, change))) setEditingList(false);
          }} />
      </Dialog>
    </section>
  );
}
