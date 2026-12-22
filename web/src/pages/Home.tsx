import { useCallback, useEffect, useMemo, useState } from 'react';
import { ArrowDown, ArrowLeft, ArrowRight, ArrowUp, Minus, Pencil, Plus, Search } from 'lucide-react';
import { errorMessage, hearth, pb } from '../lib/pb';
import { useLive } from '../lib/hooks';
import { byRoom, moveDevice, moveRoom } from '../lib/rooms';
import { Dialog, useAction, useToast } from '../ui';

/** One of the household's things in Home Assistant (server/hearth/homeassistant.go). */
export type Device = {
  id: string; entity: string; name: string; icon: string; kind: string; text: string;
  on: boolean; available: boolean; action?: 'toggle' | 'run' | ''; target?: number; step?: number; room?: string;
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
  const [arranging, setArranging] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);

  async function tap(d: Device, change?: number) {
    setBusy(d.id);
    await act(() => hearth(`/home/${d.id}/act`, change ? { change } : {}));
    setBusy(null);
    window.setTimeout(reload, 400); // Home Assistant takes a moment to report it
  }

  async function order(ids: string[]) {
    setBusy('order');
    await act(() => hearth('/home/order', { ids }));
    setBusy(null);
    reload();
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
  const rooms = byRoom(home.devices);
  return (
    <>
      <div className="page-head">
        <h1>Home</h1>
        {home.devices.length > 1 && (
          <button className="btn quiet" aria-pressed={arranging} onClick={() => setArranging(!arranging)}>{arranging ? 'Done' : 'Arrange'}</button>
        )}
        <button className="btn" onClick={() => setAdding(true)}><Plus size={18} aria-hidden />Add devices</button>
      </div>
      {home.error && <p className="sheet small" role="alert">{home.error}</p>}
      {home.devices.length === 0 && !home.error && <p className="muted">Nothing here yet. Add the lights, sensors and switches your household uses.</p>}
      {arranging && <p className="small muted" style={{ marginBottom: 14 }}>Move devices and rooms with the arrows. The pencil on a device puts it in a room.</p>}
      {rooms.map(({ room, devices }, n) => (
        <section key={room} className="room" aria-label={room || 'Other devices'}>
          {(rooms.length > 1 || room) && (
            <div className="row room-head">
              <h2>{room || 'Other'}</h2>
              {arranging && room && (
                <>
                  <button className="round" aria-label={`${room} up`} disabled={n === 0 || busy === 'order'} onClick={() => order(moveRoom(home.devices, room, -1))}><ArrowUp size={16} /></button>
                  <button className="round" aria-label={`${room} down`} disabled={!rooms[n + 1]?.room || busy === 'order'} onClick={() => order(moveRoom(home.devices, room, 1))}><ArrowDown size={16} /></button>
                </>
              )}
            </div>
          )}
          <div className="devices">
            {devices.map((d, at) => (
          <div key={d.id} className={'device' + (d.on ? ' on' : '') + (d.available ? '' : ' gone')}>
            {d.action && !arranging ? (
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
                {d.target !== undefined && !arranging && (
                  <span className="row" style={{ gap: 6, justifyContent: 'center' }}>
                    <button className="round" aria-label={`${d.name} down`} disabled={busy === d.id} onClick={() => tap(d, -(d.step || 0.5))}><Minus size={14} /></button>
                    <b>{d.target} °C</b>
                    <button className="round" aria-label={`${d.name} up`} disabled={busy === d.id} onClick={() => tap(d, d.step || 0.5)}><Plus size={14} /></button>
                  </span>
                )}
              </div>
            )}
            {arranging ? (
              <span className="device-move">
                <button className="round" aria-label={`${d.name} earlier`} disabled={at === 0 || busy === 'order'} onClick={() => order(moveDevice(home.devices, d.id, -1))}><ArrowLeft size={16} /></button>
                <button className="round" aria-label={`${d.name} later`} disabled={at === devices.length - 1 || busy === 'order'} onClick={() => order(moveDevice(home.devices, d.id, 1))}><ArrowRight size={16} /></button>
              </span>
            ) : (
              <button className="staple-edit" aria-label={`Change ${d.name}`} onClick={() => setEditing(d)}><Pencil size={14} /></button>
            )}
          </div>
        ))}
      </div>
        </section>
      ))}
      <Dialog open={adding} onClose={() => setAdding(false)}>{adding && <AddDevices have={home.devices} onClose={() => { setAdding(false); reload(); }} />}</Dialog>
      <Dialog open={!!editing} onClose={() => setEditing(null)}>{editing && <EditDevice device={editing} rooms={rooms.map((r) => r.room).filter(Boolean)} onClose={() => { setEditing(null); reload(); }} />}</Dialog>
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

function EditDevice({ device, rooms, onClose }: { device: Device; rooms: string[]; onClose: () => void }) {
  const act = useAction();
  const toast = useToast();
  async function remove() {
    if (!await act(() => pb.collection('devices').delete(device.id))) return;
    onClose();
    toast(`Removed ${device.name}`, async () => {
      const r = await hearth<{ id: string }>('/home/devices', { entity: device.entity });
      await pb.collection('devices').update(r.id, { name: device.name, icon: device.icon, room: device.room ?? '' });
    });
  }
  const [name, setName] = useState(device.name);
  const [icon, setIcon] = useState(device.icon);
  const [room, setRoom] = useState(device.room ?? '');
  return (
    <form className="stack" onSubmit={async (e) => {
      e.preventDefault();
      if (await act(() => pb.collection('devices').update(device.id, { name: name.trim(), icon: icon.trim(), room: room.trim() }))) onClose();
    }}>
      <h2>{device.icon} {device.name}</h2>
      <label className="stack small">Name<input className="field" value={name} onChange={(e) => setName(e.target.value)} /></label>
      <label className="stack small">Room
        <input className="field" value={room} onChange={(e) => setRoom(e.target.value)} maxLength={60} list="rooms" placeholder="Kitchen, upstairs…" />
      </label>
      <datalist id="rooms">{rooms.map((r) => <option key={r} value={r} />)}</datalist>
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
