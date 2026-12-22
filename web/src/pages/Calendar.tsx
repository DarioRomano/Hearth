import { useMemo, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { ChevronLeft, ChevronRight, Plus } from 'lucide-react';
import { pb, type User } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import { Dialog, useAction } from '../ui';
import {
  dayKey, endDayOf, formOf, fromKey, movedEnd, REPEATS, storeAllDay, storeTimed, timeOf, useCalendar, type CalendarEvent, type Occurrence,
} from '../lib/calendar';

// Monday first (1 January 2024 was one), in the browser's language like the dates.
const WEEKDAYS = Array.from({ length: 7 }, (_, i) => new Date(2024, 0, 1 + i).toLocaleDateString(undefined, { weekday: 'short' }));

/** The household's calendar: the month at a glance, and what's coming up. */
export function CalendarPage() {
  const act = useAction();
  const navigate = useNavigate();
  const today = dayKey(new Date());
  const [month, setMonth] = useState(() => { const d = new Date(); return new Date(d.getFullYear(), d.getMonth(), 1); });
  const [selected, setSelected] = useState(today);
  const [editing, setEditing] = useState<{ event?: CalendarEvent; day: string } | null>(null);

  // Another month: the day below follows, so "Add" adds to the month you look at.
  const show = (m: Date) => {
    setMonth(m);
    const now = new Date();
    setSelected(m.getFullYear() === now.getFullYear() && m.getMonth() === now.getMonth() ? today : dayKey(m));
  };
  const pick = (d: Date) => {
    setSelected(dayKey(d));
    if (d.getMonth() !== month.getMonth()) setMonth(new Date(d.getFullYear(), d.getMonth(), 1));
  };

  // The grid runs Monday to Sunday, from the week the month starts in.
  const gridStart = useMemo(() => { const d = new Date(month); d.setDate(1 - ((d.getDay() + 6) % 7)); return d; }, [month]);
  const gridEnd = useMemo(() => { const d = new Date(gridStart); d.setDate(d.getDate() + 42); return d; }, [gridStart]);
  const { days } = useCalendar(dayKey(gridStart), dayKey(gridEnd));
  const soonFrom = new Date(); const soonTo = new Date(); soonTo.setDate(soonTo.getDate() + 30);
  const { days: soon } = useCalendar(dayKey(soonFrom), dayKey(soonTo));

  const byDay = useMemo(() => {
    const m = new Map<string, Occurrence[]>();
    for (const o of days ?? []) {
      // A multi-day event shows on each of its days.
      const last = o.until ? fromKey(o.until) : fromKey(o.date);
      for (let d = fromKey(o.date); d <= last; d.setDate(d.getDate() + 1)) {
        const k = dayKey(d);
        m.set(k, [...(m.get(k) ?? []), o]);
      }
    }
    return m;
  }, [days]);

  const cells = Array.from({ length: 42 }, (_, i) => { const d = new Date(gridStart); d.setDate(d.getDate() + i); return d; });
  const open = async (o: Occurrence) => {
    if (o.kind !== 'event') { navigate('/plan'); return; }
    await act(async () => {
      const e = await pb.collection('events').getOne<CalendarEvent>(o.event);
      setEditing({ event: e, day: o.date });
    });
  };

  return (
    <>
      <div className="page-head">
        <h1>Calendar</h1>
        <button className="btn" onClick={() => setEditing({ day: selected })}><Plus size={18} aria-hidden />Add</button>
      </div>
      <div className="cal-layout">
        <section className="sheet" aria-label="Month">
          <div className="row" style={{ marginBottom: 10 }}>
            <button className="btn bare" aria-label="Previous month" onClick={() => show(new Date(month.getFullYear(), month.getMonth() - 1, 1))}><ChevronLeft /></button>
            <h2 className="grow" style={{ textAlign: 'center', margin: 0 }}>
              {month.toLocaleDateString(undefined, { month: 'long', year: 'numeric' })}
            </h2>
            <button className="btn bare" aria-label="Next month" onClick={() => show(new Date(month.getFullYear(), month.getMonth() + 1, 1))}><ChevronRight /></button>
            {(selected !== today || today.slice(0, 7) !== dayKey(month).slice(0, 7)) && (
              <button className="btn quiet small" onClick={() => show(new Date())}>Today</button>
            )}
          </div>
          <div className="cal-grid">
            {WEEKDAYS.map((w) => <div key={w} className="cal-weekday">{w}</div>)}
            {cells.map((d) => {
              const k = dayKey(d);
              const here = byDay.get(k) ?? [];
              return (
                <button key={k} aria-pressed={k === selected}
                  className={'cal-day' + (d.getMonth() !== month.getMonth() ? ' other' : '') + (k === today ? ' today' : '')}
                  onClick={() => pick(d)} onDoubleClick={() => setEditing({ day: k })}
                  aria-label={`${d.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' })}: ${here.map((o) => o.title).join(', ') || 'nothing'}`}>
                  <span className="cal-num">{d.getDate()}</span>
                  <span className="cal-icons">{here.slice(0, 4).map((o, i) => <span key={i} title={o.title}>{o.icon}</span>)}{here.length > 4 && '…'}</span>
                </button>
              );
            })}
          </div>
          <DayList day={selected} today={today} items={byDay.get(selected) ?? []} onOpen={open} onAdd={() => setEditing({ day: selected })} />
        </section>
        <section className="sheet" aria-label="Coming up">
          <h2>Coming up</h2>
          {soon && soon.length === 0 && <p className="muted">Nothing in the next 30 days. Add birthdays, bin days and trips.</p>}
          {groupByDay(soon ?? []).map(([day, items]) => (
            <div key={day} className="cal-agenda-day">
              <div className="small muted">{label(day, today)}</div>
              {items.map((o, i) => <Entry key={i} o={o} onOpen={open} />)}
            </div>
          ))}
        </section>
      </div>
      <Dialog open={!!editing} onClose={() => setEditing(null)}>
        {editing && <EventForm event={editing.event} day={editing.day} onClose={() => setEditing(null)} />}
      </Dialog>
    </>
  );
}

function groupByDay(list: Occurrence[]): [string, Occurrence[]][] {
  const m = new Map<string, Occurrence[]>();
  for (const o of list) m.set(o.date, [...(m.get(o.date) ?? []), o]);
  return [...m.entries()];
}

function label(day: string, today: string): string {
  const d = fromKey(day);
  const t = fromKey(today);
  const diff = Math.round((d.getTime() - t.getTime()) / 86400000);
  if (diff === 0) return 'Today';
  if (diff === 1) return 'Tomorrow';
  return d.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' });
}

function Entry({ o, onOpen }: { o: Occurrence; onOpen: (o: Occurrence) => void }) {
  const when = o.allDay ? (o.until ? `until ${fromKey(o.until).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })}` : '') : timeOf(o.start) + (o.end ? `–${timeOf(o.end)}` : '');
  const who = o.away ? `away: ${o.who.join(', ') || 'everyone'}` : o.who.join(', ');
  return (
    <button className={'cal-entry' + (o.kind === 'dinner' ? ' dinner' : '')} onClick={() => onOpen(o)} title={o.kind === 'dinner' ? 'Open the meal plan' : undefined}>
      <span className="cal-entry-icon" aria-hidden>{o.icon}</span>
      <span className="grow">
        <b>{o.kind === 'dinner' ? `Dinner: ${o.title}` : o.title}</b>
        {(when || who) && (
          <span className="small muted"> {[when, who].filter(Boolean).join(' · ')}</span>
        )}
      </span>
      {o.remind && <span className="small muted" title="Reminder the evening before">🔔</span>}
    </button>
  );
}

function DayList({ day, today, items, onOpen, onAdd }: { day: string; today: string; items: Occurrence[]; onOpen: (o: Occurrence) => void; onAdd: () => void }) {
  return (
    <div style={{ marginTop: 16 }}>
      <div className="row">
        <h3 className="grow" style={{ margin: 0 }}>{label(day, today)}</h3>
        <button className="btn bare small" onClick={onAdd}><Plus size={16} aria-hidden /> Add to this day</button>
      </div>
      {items.length === 0 ? <p className="muted small">Nothing on this day.</p> : items.map((o, i) => <Entry key={i} o={o} onOpen={onOpen} />)}
    </div>
  );
}

/** Adds or changes an event. */
function EventForm({ event, day, onClose }: { event?: CalendarEvent; day: string; onClose: () => void }) {
  const user = useUser()!;
  const act = useAction();
  const { records: members } = useRecords<User>('users', `household = "${user.household}"`, 'name');
  const start = event ? formOf(event) : { day, time: '', endDay: '', endTime: '' };
  const [title, setTitle] = useState(event?.title ?? '');
  const [allDay, setAllDay] = useState(event ? event.all_day : true);
  const [d, setD] = useState(start.day);
  const [time, setTime] = useState(start.time || '09:00');
  const [endDay, setEndDay] = useState(start.endDay);
  const [endTime, setEndTime] = useState(start.endTime);
  const [repeat, setRepeat] = useState<string>(event?.repeat ?? '');
  const [until, setUntil] = useState(event?.until?.slice(0, 10) ?? '');
  const [who, setWho] = useState<string[]>(event?.who ?? []);
  const [away, setAway] = useState(event?.away ?? false);
  const [remind, setRemind] = useState(event?.remind ?? false);
  const [note, setNote] = useState(event?.note ?? '');

  async function save(e: FormEvent) {
    e.preventDefault();
    if (!title.trim()) return;
    const data = {
      title: title.trim(), all_day: allDay, repeat, who, away, remind, note: note.trim(),
      start: allDay ? storeAllDay(d) : storeTimed(d, time),
      end: allDay ? (endDay && endDay > d ? storeAllDay(endDay) : '') : (endTime ? storeTimed(endDayOf(d, time, endTime), endTime) : ''),
      until: repeat && until ? storeAllDay(until) : '',
      // A new title picks a new emoji.
      ...(event && event.title !== title.trim() ? { icon: '' } : {}),
    };
    const ok = await act(() => event
      ? pb.collection('events').update(event.id, data)
      : pb.collection('events').create({ ...data, household: user.household, created_by: user.id }));
    if (ok) onClose();
  }

  return (
    <form className="stack" onSubmit={save}>
      <h2>{event ? `${event.icon} ${event.title}` : 'Add to the calendar'}</h2>
      <input className="field" autoFocus required value={title} onChange={(e) => setTitle(e.target.value)} placeholder="Sam's birthday, bins out, dentist…" aria-label="What" />
      <label className="toggle"><input type="checkbox" className="check" checked={allDay} onChange={(e) => setAllDay(e.target.checked)} /> All day</label>
      <div className="row">
        <input className="field" type="date" required value={d} onChange={(e) => { setEndDay(movedEnd(d, e.target.value, endDay)); setD(e.target.value); }} aria-label="Day" />
        {!allDay && <input className="field" type="time" required value={time} onChange={(e) => setTime(e.target.value)} aria-label="From" />}
        {!allDay && <input className="field" type="time" value={endTime} onChange={(e) => setEndTime(e.target.value)} aria-label="Until" />}
      </div>
      {!allDay && endTime && endTime <= time && <p className="small muted">Ends the next day.</p>}
      {allDay && (
        <label className="small muted row">Until (for more than one day)
          <input className="field" type="date" value={endDay} min={d} onChange={(e) => setEndDay(e.target.value)} style={{ width: 'auto' }} />
        </label>
      )}
      <select className="field" value={repeat} onChange={(e) => setRepeat(e.target.value)} aria-label="Repeats">
        {Object.entries(REPEATS).map(([v, l]) => <option key={v} value={v}>{l}</option>)}
      </select>
      {repeat && (
        <label className="small muted row">Last time on (empty: keeps going)
          <input className="field" type="date" value={until} min={d} onChange={(e) => setUntil(e.target.value)} style={{ width: 'auto' }} />
        </label>
      )}
      <fieldset className="row" style={{ border: 0, padding: 0, flexWrap: 'wrap' }}>
        <legend className="small muted">For</legend>
        {members?.map((m) => (
          <label key={m.id} className="toggle">
            <input type="checkbox" className="check" checked={who.includes(m.id)} onChange={(e) => setWho(e.target.checked ? [...who, m.id] : who.filter((x) => x !== m.id))} /> {m.name}
          </label>
        ))}
      </fieldset>
      <label className="toggle"><input type="checkbox" className="check" checked={away} onChange={(e) => setAway(e.target.checked)} /> Away from home (shown on the meal plan)</label>
      {away && who.length === 0 && <p className="small muted">Nobody chosen: counts for everyone.</p>}
      <label className="toggle"><input type="checkbox" className="check" checked={remind} onChange={(e) => setRemind(e.target.checked)} /> Remind us the evening before</label>
      <textarea className="field" rows={2} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Note" aria-label="Note" />
      <div className="row">
        {event && (
          <button type="button" className="btn bare" onClick={async () => {
            if (confirm(`Delete "${event.title}"${event.repeat ? ' and all its repeats' : ''}?`) && await act(() => pb.collection('events').delete(event.id))) onClose();
          }}>Delete</button>
        )}
        <span className="grow" />
        <button type="button" className="btn quiet" onClick={onClose}>Cancel</button>
        <button className="btn">{event ? 'Save' : 'Add'}</button>
      </div>
    </form>
  );
}
