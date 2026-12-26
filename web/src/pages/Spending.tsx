import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Camera, ChevronLeft, ChevronRight, Images, TrendingUp } from 'lucide-react';
import { pb } from '../lib/pb';
import { useLive } from '../lib/hooks';
import { fromKey } from '../lib/days';
import {
  addMonths, amount, axisSteps, compared, money, monthName, thisMonth, type Dearer, type Receipt, type Spending,
} from '../lib/spending';
import { Dialog, useAction, useToast } from '../ui';
import { Basket, Empty } from '../doodles';
import { useServerConfig } from '../App';
import { ReceiptReview } from './ShoppingTools';

const shortDay = (day: string) => new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short' }).format(fromKey(day));

function useSpending(month: string) {
  const [data, setData] = useState<Spending | null>(null);
  const wanted = useRef(month);
  wanted.current = month;
  const load = useCallback(() => {
    pb.send<Spending>('/api/hearth/spending', { query: { month } })
      .then((s) => { if (s.month === wanted.current) setData(s); }).catch(() => {});
  }, [month]);
  useEffect(load, [load]);
  useLive(['receipts'], load);
  return data;
}

/** The one step there is: a photo of the receipt. On a phone the button opens the camera. */
export function PhotographReceipt({ onPhoto }: { onPhoto: (photo: File) => void }) {
  const camera = useRef<HTMLInputElement>(null);
  const photos = useRef<HTMLInputElement>(null);
  const config = useServerConfig();
  const toast = useToast();
  const touch = window.matchMedia('(pointer: coarse)').matches;
  const pick = (input: HTMLInputElement | null) => {
    if (config && !config.scanEnabled) toast('Reading receipts here needs an AI key on the server. The Android app can read them on the phone.');
    else input?.click();
  };
  const input = (ref: typeof camera, capture: boolean) => (
    <input ref={ref} type="file" accept="image/*" capture={capture ? 'environment' : undefined} hidden aria-label="Receipt photo"
      onChange={(e) => { const f = e.target.files?.[0]; if (f) onPhoto(f); e.target.value = ''; }} />
  );
  return (
    <>
      <button className="btn" onClick={() => pick(camera.current)}><Camera size={18} aria-hidden />{touch ? 'Photograph a receipt' : 'Add a receipt photo'}</button>
      {input(camera, touch)}
      {touch && (
        <>
          <button className="btn quiet" onClick={() => pick(photos.current)} aria-label="Choose a photo you already took" title="Choose a photo you already took"><Images size={18} aria-hidden /></button>
          {input(photos, false)}
        </>
      )}
    </>
  );
}

export function SpendingPage() {
  const now = thisMonth();
  const [month, setMonth] = useState(now);
  const data = useSpending(month);
  const [photo, setPhoto] = useState<File | null>(null);
  const [open, setOpen] = useState<Receipt | null>(null);

  return (
    <>
      <div className="page-head">
        <h1>Spending</h1>
        <PhotographReceipt onPhoto={setPhoto} />
      </div>
      {data && !data.first && (
        <Empty art={<Basket />} title="No receipts yet">
          Take a picture of the receipt after shopping. Hearth reads the shop, the day and the prices, and adds it up here.
        </Empty>
      )}
      {data?.first && (
        <div className="spending">
          <section className="sheet" aria-label="The month">
            <div className="row week-switch">
              <button className="btn bare" onClick={() => setMonth(addMonths(month, -1))} disabled={month <= data.first} aria-label="Month before"><ChevronLeft size={20} /></button>
              <span className="week-label">{monthName(month, 'long', true)}</span>
              <button className="btn bare" onClick={() => setMonth(addMonths(month, 1))} disabled={month >= now} aria-label="Month after"><ChevronRight size={20} /></button>
            </div>
            <p className="spent">{money(data.total, data.currency)}{data.soFar && <span className="small muted"> so far</span>}</p>
            <p className="muted">{compared(data)}</p>
            {data.other.length > 0 && <p className="small muted">Not counted: {data.other.map((o) => money(o.total, o.currency)).join(', ')} in another currency.</p>}
            {data.months.length > 1 && <MonthChart data={data} onPick={setMonth} />}
          </section>
          <section className="sheet" aria-label="Got more expensive">
            <h2>Got more expensive</h2>
            {data.dearer.length === 0
              ? <p className="muted" style={{ marginTop: 8 }}>Nothing you bought in {monthName(month)} costs more than before. Hearth compares things you buy again in the same shop.</p>
              : data.dearer.map((d) => <DearerRow key={d.shop + d.text + d.unit} d={d} currency={data.currency} />)}
          </section>
          <section className="sheet" aria-label="Receipts">
            <h2>Receipts</h2>
            {data.receipts.length === 0 && <p className="muted" style={{ marginTop: 8 }}>None in {monthName(month)}.</p>}
            {data.receipts.map((r) => (
              <button key={r.id} className="cal-entry" onClick={() => setOpen(r)}>
                <span className="grow"><strong>{r.shop || 'Receipt'}</strong> <span className="small muted">{shortDay(r.date)}</span></span>
                <span className="amount">{money(r.total, r.currency)}</span>
              </button>
            ))}
          </section>
        </div>
      )}
      <Dialog open={!!photo} onClose={() => setPhoto(null)}>
        {photo && <ReceiptReview file={photo} onClose={() => setPhoto(null)} />}
      </Dialog>
      <Dialog open={!!open} onClose={() => setOpen(null)}>
        {open && <ReceiptDetail key={open.id} receipt={open} onClose={() => setOpen(null)} />}
      </Dialog>
    </>
  );
}

function DearerRow({ d, currency }: { d: Dearer; currency: string }) {
  const per = d.unit === 'kg' ? ' a kilo' : '';
  return (
    <div className="item">
      <span aria-hidden>{d.icon}</span>
      <div className="grow">
        <span className="name">{d.name}</span>
        <div className="small muted">{d.text}, {d.shop}</div>
      </div>
      <div style={{ textAlign: 'right' }}>
        <div className="amount">{money(d.now, currency)}{per}</div>
        <div className="small muted">{money(d.was, currency)} on {shortDay(d.since)}</div>
      </div>
      <span className="up"><TrendingUp size={14} aria-hidden />{d.percent}%</span>
    </div>
  );
}

/** What each month came to: one series, so no legend; the month that's shown stands out and has its amount. */
function MonthChart({ data, onPick }: { data: Spending; onPick: (month: string) => void }) {
  const steps = axisSteps(Math.max(...data.months.map((m) => m.total)));
  const top = steps[steps.length - 1];
  const W = 420, H = 190, L = 46, B = 24, T = 20;
  const bw = (W - L) / data.months.length;
  const w = Math.min(44, bw * 0.6);
  const y = (v: number) => T + (H - T - B) * (1 - Math.max(0, v) / top);
  return (
    <div className="chart" style={{ marginTop: 14 }}>
      <svg viewBox={`0 0 ${W} ${H}`} role="group" aria-label="What each month came to">
        {steps.map((v) => (
          <g key={v}>
            <line className="grid" x1={L} x2={W} y1={y(v)} y2={y(v)} />
            <text className="axis" x={L - 6} y={y(v) + 4} textAnchor="end">{money(v, data.currency, true)}</text>
          </g>
        ))}
        {data.months.map((m, i) => {
          const mid = L + (i + 0.5) * bw;
          const here = m.month === data.month;
          const h = y(0) - y(m.total);
          const r = Math.min(4, h);
          const label = `${monthName(m.month, 'long', true)}: ${money(m.total, data.currency)}`;
          return (
            <g key={m.month} className={'month-bar' + (here ? ' here' : '')} role="button" tabIndex={0} aria-label={label} aria-pressed={here}
              onClick={() => onPick(m.month)} onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onPick(m.month); } }}>
              <rect className="hit" x={L + i * bw} y={0} width={bw} height={H} />
              {h > 0 && <path className="bar" d={`M${mid - w / 2},${y(0)} v${-(h - r)} q0,${-r} ${r},${-r} h${w - 2 * r} q${r},0 ${r},${r} v${h - r} Z`} />}
              <text className="axis bar-amount" x={mid} y={y(m.total) - 5} textAnchor="middle">{money(m.total, data.currency, true)}</text>
              <text className="axis" x={mid} y={H - 6} textAnchor="middle" fontWeight={here ? 800 : 400}>{monthName(m.month, 'short')}</text>
            </g>
          );
        })}
      </svg>
    </div>
  );
}

/** What's on a receipt; the shop, day and total can be put right if they were misread. */
function ReceiptDetail({ receipt: r, onClose }: { receipt: Receipt; onClose: () => void }) {
  const act = useAction();
  const [editing, setEditing] = useState(false);
  const [total, setTotal] = useState(r.total.toFixed(2));
  const value = amount(total);

  async function save(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = new FormData(e.currentTarget);
    if (value === null) return;
    if (await act(() => pb.collection('receipts').update(r.id, { shop: String(form.get('shop')).trim(), day: form.get('day'), total: value }), 'Saved')) onClose();
  }
  async function remove() {
    if (confirm(`Remove this receipt? ${money(r.total, r.currency)} comes off the month.`) && await act(() => pb.collection('receipts').delete(r.id), 'Receipt removed')) onClose();
  }

  if (editing) {
    return (
      <form className="stack" onSubmit={save}>
        <h2>Correct the receipt</h2>
        <label className="label">Shop<input className="field" name="shop" defaultValue={r.shop} maxLength={100} /></label>
        <label className="label">Day<input className="field" type="date" name="day" defaultValue={r.date} required /></label>
        <label className="label">Total ({r.currency})<input className="field" inputMode="decimal" value={total} onChange={(e) => setTotal(e.target.value)} /></label>
        <div className="row" style={{ justifyContent: 'flex-end' }}>
          <button type="button" className="btn quiet" onClick={() => setEditing(false)}>Cancel</button>
          <button className="btn" disabled={value === null}>Save</button>
        </div>
      </form>
    );
  }
  return (
    <div className="stack">
      <h2>{r.shop || 'Receipt'} · {money(r.total, r.currency)}</h2>
      <p className="muted">{shortDay(r.date)}{r.time && `, ${r.time}`}</p>
      <div style={{ maxHeight: '50vh', overflow: 'auto' }}>
        {r.lines?.map((l, i) => (
          <div key={i} className="item">
            <span className="grow">{l.name || l.text} {l.name && <span className="small muted">{l.text}</span>}</span>
            <span className="small amount">{l.price ? money(l.price, r.currency) : ''}</span>
          </div>
        ))}
      </div>
      <div className="row" style={{ justifyContent: 'flex-end', flexWrap: 'wrap' }}>
        <button className="btn bare" onClick={remove}>Remove</button>
        <button className="btn quiet" onClick={() => setEditing(true)}>Correct it</button>
        <button className="btn" onClick={onClose}>Close</button>
      </div>
    </div>
  );
}
