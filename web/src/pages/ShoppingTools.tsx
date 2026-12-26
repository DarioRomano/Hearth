import { useEffect, useRef, useState, type FormEvent } from 'react';
import { errorMessage, hearth, pb } from '../lib/pb';
import { money, monthName, type Receipt, type ReceiptLine } from '../lib/spending';
import { useAction, useToast } from '../ui';
import { cheer } from '../pets';

// After shopping and when something runs out: a receipt photo is kept for the
// spending and ticks off what was bought; a barcode flags a staple.

/**
 * Reads a receipt photo. It's in the household's spending as soon as it is
 * read; what it also found on a list or the Ran out list can be ticked off.
 */
export function ReceiptReview({ listId, file, onClose }: { listId?: string; file: File; onClose: () => void }) {
  const act = useAction();
  const [receipt, setReceipt] = useState<Receipt | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [chosen, setChosen] = useState<Set<number>>(new Set());
  useEffect(() => {
    const form = new FormData();
    form.set('photo', file);
    if (listId) form.set('list', listId);
    hearth<Receipt>('/receipt', form)
      .then((r) => { setReceipt(r); setChosen(new Set(r.lines?.flatMap((l, i) => (l.match ? [i] : [])))); })
      .catch((e) => setError(errorMessage(e)));
  }, [file, listId]);

  if (error) return <div className="stack"><h2>Receipt</h2><p role="alert">{error}</p><div className="row" style={{ justifyContent: 'flex-end' }}><button className="btn" onClick={onClose}>Close</button></div></div>;
  if (!receipt) return <div className="stack"><h2>Reading the receipt…</h2><p className="muted">This takes a few seconds, and it's saved by itself.</p></div>;

  const lines = receipt.lines ?? [];
  const found = lines.some((l) => l.match);
  async function apply() {
    const ticked = lines.filter((l, i) => chosen.has(i) && l.match);
    const ok = await act(async () => {
      for (const { match } of ticked) {
        if (match!.kind === 'item') await pb.collection('items').update(match!.id, { checked: true });
        await hearth('/pantry/bought', { name: match!.name });
      }
    }, `Ticked off ${ticked.length} ${ticked.length === 1 ? 'thing' : 'things'}`);
    if (ok) { cheer(2 * ticked.length); onClose(); }
  }
  const row = (l: ReceiptLine, i: number) => {
    const body = (
      <>
        <span className="grow">
          {l.name} <span className="small muted">{l.text}</span>
          {l.match && <div className="small">{l.match.kind === 'item' ? `ticks off "${l.match.name}"` : `${l.match.name} back in stock`}</div>}
        </span>
        <span className="small muted">{l.price ? money(l.price, receipt.currency) : ''}</span>
      </>
    );
    if (!l.match) return <div key={i} className="item">{body}</div>;
    return (
      <label key={i} className="item" style={{ cursor: 'pointer' }}>
        <input type="checkbox" className="check" checked={chosen.has(i)}
          onChange={() => { const n = new Set(chosen); if (n.has(i)) n.delete(i); else n.add(i); setChosen(n); }} />
        {body}
      </label>
    );
  };
  const order = lines.map((_, i) => i).sort((a, b) => Number(!!lines[b].match) - Number(!!lines[a].match));
  return (
    <div className="stack">
      <h2>{receipt.shop || 'Receipt'} · {money(receipt.total, receipt.currency)}</h2>
      <p>{receipt.already ? 'This receipt was in Spending already, so it counts once.' : `Saved to Spending, ${monthName(receipt.date.slice(0, 7))}.`}
        {receipt.estimated && ' There was no total to read, so Hearth added up the lines.'}</p>
      {found && <p className="small muted">These were on a list or had run out. Check, then tick them off.</p>}
      <div style={{ maxHeight: '45vh', overflow: 'auto' }}>{order.map((i) => row(lines[i], i))}</div>
      <div className="row" style={{ justifyContent: 'flex-end' }}>
        <button className={found ? 'btn quiet' : 'btn'} onClick={onClose}>Done</button>
        {found && <button className="btn" disabled={chosen.size === 0} onClick={apply}>Tick off {chosen.size}</button>}
      </div>
    </div>
  );
}

type Barcode = { code: string; known: boolean; name: string; product?: string; icon: string };
type Detector = { detect(src: HTMLVideoElement): Promise<{ rawValue: string }[]> };

/** Flags a staple by its barcode: the camera reads it where the browser can, or type the number. */
export function BarcodeFlag({ onClose }: { onClose: () => void }) {
  const act = useAction();
  const toast = useToast();
  const video = useRef<HTMLVideoElement>(null);
  const [code, setCode] = useState('');
  const [found, setFound] = useState<Barcode | null>(null);
  const [name, setName] = useState('');
  const [camera, setCamera] = useState<'off' | 'on' | 'none'>('off');

  // The camera, where the browser can read barcodes (Chrome on Android, Edge, …).
  useEffect(() => {
    const W = window as unknown as { BarcodeDetector?: new (o: { formats: string[] }) => Detector };
    if (!W.BarcodeDetector || !navigator.mediaDevices?.getUserMedia) { setCamera('none'); return; }
    let stream: MediaStream | null = null;
    let stop = false;
    const detector = new W.BarcodeDetector({ formats: ['ean_13', 'ean_8', 'upc_a', 'upc_e'] });
    navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } }).then(async (s) => {
      stream = s;
      if (!video.current) return;
      video.current.srcObject = s;
      await video.current.play();
      setCamera('on');
      while (!stop) {
        const hits = await detector.detect(video.current).catch(() => []);
        if (hits[0]?.rawValue) { lookUp(hits[0].rawValue); break; }
        await new Promise((r) => setTimeout(r, 250));
      }
    }).catch(() => setCamera('none'));
    return () => { stop = true; stream?.getTracks().forEach((t) => t.stop()); };
  }, []);

  async function lookUp(c: string) {
    const clean = c.replace(/\D/g, '');
    setCode(clean);
    try {
      const b = await pb.send<Barcode>(`/api/hearth/barcode/${clean}`, {});
      // Linked before: straight to Ran out.
      if (b.known) {
        await hearth('/barcode', { code: b.code, name: b.name });
        toast(`${b.name} goes on every list`);
        onClose();
        return;
      }
      setFound(b);
      setName(b.name);
    } catch (e) {
      act(() => Promise.reject(e));
    }
  }

  async function flag(e: FormEvent) {
    e.preventDefault();
    if (!name.trim() || !found) return;
    if (await act(() => hearth('/barcode', { code: found.code, name: name.trim() }), `${name.trim()} goes on every list`)) onClose();
  }

  return (
    <div className="stack">
      <h2>Scan what ran out</h2>
      {!found && (
        <>
          {camera !== 'none' && <video ref={video} className="barcode-video" muted playsInline />}
          {camera === 'none' && <p className="small muted">This browser can't read barcodes with the camera; the Android app can. Or type the number under the barcode.</p>}
          <form className="row" onSubmit={(e) => { e.preventDefault(); if (code.trim()) lookUp(code); }}>
            <input className="field" inputMode="numeric" value={code} onChange={(e) => setCode(e.target.value)} placeholder="Barcode number" aria-label="Barcode number" />
            <button className="btn quiet" disabled={!code.trim()}>Look it up</button>
          </form>
        </>
      )}
      {found && (
        <form className="stack" onSubmit={flag}>
          <p>{found.product ? `It's ${found.product}. What do you call it on your lists?` : "Hearth doesn't know this one. What is it?"}</p>
          <input className="field" autoFocus value={name} onChange={(e) => setName(e.target.value)} placeholder="oat milk" aria-label="Staple name" />
          <p className="small muted">Next time this barcode flags it straight away.</p>
          <div className="row" style={{ justifyContent: 'flex-end' }}>
            <button type="button" className="btn quiet" onClick={onClose}>Cancel</button>
            <button className="btn" disabled={!name.trim()}>Ran out</button>
          </div>
        </form>
      )}
      {!found && <div className="row" style={{ justifyContent: 'flex-end' }}><button className="btn quiet" onClick={onClose}>Close</button></div>}
    </div>
  );
}
