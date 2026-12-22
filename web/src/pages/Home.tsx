import { useCallback, useEffect, useMemo, useState } from 'react';
import { Minus, Pencil, Plus, Search } from 'lucide-react';
import { errorMessage, hearth, pb } from '../lib/pb';
import { useLive } from '../lib/hooks';
import { Dialog, useAction, useToast } from '../ui';

/** One of the household's things in Home Assistant (server/hearth/homeassistant.go). */
export type Device = {
  id: string; entity: string; name: string; icon: string; kind: string; text: string;
  on: boolean; available: boolean; action?: 'toggle' | 'run' | ''; target?: number; step?: number;
};
type Home = { enabled: boolean; error?: string; devices: Device[] };

/** Whether the household has Home Assistant: asked once, not every few seconds on every page. */
export function useHasHome(): boolean {
  const [has, setHas] = useState(false);
  useEffect(() => { pb.send<Home>('/api/hearth/home', {}).then((h) => setHas(h.enabled)).catch(() => {}); }, []);
  return has;
}

/** The household's devices, refreshed every few seconds while the page is open. */
export function useHome(): { home: Home | null; reload: () => void } {
  const [home, setHome] = useState<Home | null>(null);
  const load = useCallback(() => {
    pb.send<Home>('/api/hearth/home', {}).then(setHome).catch(() => {});
  }, []);
  useEffect(() => {
    load();
    const id = window.setInterval(() => { if (document.visibilityState === 'visible') load(); }, 5000);
    return () => window.clearInterval(id);
  }, [load]);
  useLive(['devices'], load);
  return { home, reload: load };
}

export function HomePage() {
  const { home, reload } = useHome();
  const act = useAction();
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState<Device | null>(null);
  const [busy, setBusy] = useState<string | null>(null);

  async function tap(d: Device, change?: number) {
    setBusy(d.id);
    await act(() => hearth(`/home/${d.id}/act`, change ? { change } : {}));
    setBusy(null);
    window.setTimeout(reload, 400); // Home Assistant takes a moment to report it
  }

  if (!home) return <div className="page-head"><h1>Home</h1></div>;
  if (!home.enabled) {
    return (
      <>
        <div className="page-head"><h1>Home</h1></div>
        <section className="sheet stack" style={{ maxWidth: '60ch' }}>
          <h2>Lights, heating and sensors, here in Hearth</h2>
          <p>If you use Home Assistant, Hearth can show its sensors and switch its lights, plugs, covers and scenes, so nobody needs the Home Assistant app.</p>
          <p className="small muted">Whoever looks after the NAS sets it up once on Hearth's admin page: Collections, settings, <code>ha_url</code> and <code>ha_token</code> (a long-lived access token from your Home Assistant profile).</p>
        </section>
      </>
    );
  }
  return (
    <>
      <div className="page-head">
        <h1>Home</h1>
        <button className="btn" onClick={() => setAdding(true)}><Plus size={18} aria-hidden />Add devices</button>
      </div>
      {home.error && <p className="sheet small" role="alert">{home.error}</p>}
      {home.devices.length === 0 && !home.error && <p className="muted">Nothing here yet. Add the lights, sensors and switches your household uses.</p>}
      <div className="devices">
        {home.devices.map((d) => (
          <div key={d.id} className={'device' + (d.on ? ' on' : '') + (d.available ? '' : ' gone')}>
            {d.action ? (
              <button className="device-main" disabled={busy === d.id || !d.available} onClick={() => tap(d)}
                aria-pressed={d.action === 'toggle' ? d.on : undefined} title={d.action === 'run' ? `Run ${d.name}` : `Switch ${d.name}`}>
                <span className="device-icon" aria-hidden>{d.icon}</span>
                <span className="device-name">{d.name}</span>
                <span className="device-text">{d.action === 'run' ? 'Tap to run' : d.text}</span>
              </button>
            ) : (
              <div className="device-main">
                <span className="device-icon" aria-hidden>{d.icon}</span>
                <span className="device-name">{d.name}</span>
                <span className="device-text">{d.text}</span>
                {d.target !== undefined && (
                  <span className="row" style={{ gap: 6, justifyContent: 'center' }}>
                    <button className="round" aria-label={`${d.name} down`} disabled={busy === d.id} onClick={() => tap(d, -(d.step || 0.5))}><Minus size={14} /></button>
                    <b>{d.target} °C</b>
                    <button className="round" aria-label={`${d.name} up`} disabled={busy === d.id} onClick={() => tap(d, d.step || 0.5)}><Plus size={14} /></button>
                  </span>
                )}
              </div>
            )}
            <button className="staple-edit" aria-label={`Change ${d.name}`} onClick={() => setEditing(d)}><Pencil size={14} /></button>
          </div>
        ))}
      </div>
      <Dialog open={adding} onClose={() => setAdding(false)}>{adding && <AddDevices have={home.devices} onClose={() => { setAdding(false); reload(); }} />}</Dialog>
      <Dialog open={!!editing} onClose={() => setEditing(null)}>{editing && <EditDevice device={editing} onClose={() => { setEditing(null); reload(); }} />}</Dialog>
    </>
  );
}

function AddDevices({ have, onClose }: { have: Device[]; onClose: () => void }) {
  const act = useAction();
  const [all, setAll] = useState<Device[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [q, setQ] = useState('');
  const [added, setAdded] = useState<Set<string>>(() => new Set(have.map((d) => d.entity)));
  useEffect(() => { pb.send<Device[]>('/api/hearth/home/available', {}).then(setAll).catch((e) => setError(errorMessage(e))); }, []);
  const shown = useMemo(() => (all ?? []).filter((d) => !q || (d.name + ' ' + d.entity).toLowerCase().includes(q.toLowerCase())), [all, q]);
  return (
    <div className="stack">
      <h2>Add devices</h2>
      <div className="search-wrap"><Search size={18} aria-hidden />
        <input className="field search-bar" autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search: lamp, temperature, kitchen…" aria-label="Search devices" />
      </div>
      {error && <p role="alert">{error}</p>}
      {!all && !error && <p className="muted">Asking Home Assistant…</p>}
      {all && shown.length === 0 && <p className="muted">Nothing matches that.</p>}
      <div style={{ maxHeight: '50vh', overflow: 'auto' }}>
        {shown.map((d) => (
          <label key={d.entity} className="item" style={{ cursor: 'pointer' }}>
            <input type="checkbox" className="check" checked={added.has(d.entity)} disabled={added.has(d.entity)}
              onChange={async () => {
                if (await act(() => hearth('/home/devices', { entity: d.entity }))) setAdded((was) => new Set([...was, d.entity]));
              }} />
            <span aria-hidden>{d.icon}</span>
            <span className="grow">{d.name} <span className="small muted">{d.text}</span></span>
          </label>
        ))}
      </div>
      <p className="small muted">Locks and alarm panels stay in Home Assistant. Garage doors and gates only show whether they're open.</p>
      <div className="row" style={{ justifyContent: 'flex-end' }}><button className="btn" onClick={onClose}>Done</button></div>
    </div>
  );
}

function EditDevice({ device, onClose }: { device: Device; onClose: () => void }) {
  const act = useAction();
  const toast = useToast();
  async function remove() {
    if (!await act(() => pb.collection('devices').delete(device.id))) return;
    onClose();
    toast(`Removed ${device.name}`, async () => {
      const r = await hearth<{ id: string }>('/home/devices', { entity: device.entity });
      await pb.collection('devices').update(r.id, { name: device.name, icon: device.icon });
    });
  }
  const [name, setName] = useState(device.name);
  const [icon, setIcon] = useState(device.icon);
  return (
    <form className="stack" onSubmit={async (e) => {
      e.preventDefault();
      if (await act(() => pb.collection('devices').update(device.id, { name: name.trim(), icon: icon.trim() }))) onClose();
    }}>
      <h2>{device.icon} {device.name}</h2>
      <label className="stack small">Name<input className="field" value={name} onChange={(e) => setName(e.target.value)} /></label>
      <label className="stack small">Emoji<input className="field" value={icon} onChange={(e) => setIcon(e.target.value)} maxLength={8} /></label>
      <p className="small muted">{device.entity}</p>
      <div className="row">
        <button type="button" className="btn bare" onClick={remove}>Remove</button>
        <span className="grow" />
        <button type="button" className="btn quiet" onClick={onClose}>Cancel</button>
        <button className="btn">Save</button>
      </div>
    </form>
  );
}
