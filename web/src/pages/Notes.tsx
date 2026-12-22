import { useEffect, useRef, useState } from 'react';
import { Link, useBlocker, useNavigate, useParams } from 'react-router';
import { Copy, Lock, Pin, PinOff, Plus, Trash2 } from 'lucide-react';
import { pb, relativeTime, type Note } from '../lib/pb';
import { useRecord, useRecords, useUser } from '../lib/hooks';
import { copyText, SharedToggle, useAction } from '../ui';
import { Empty, magnet, Notepad } from '../doodles';

export function NotesPage() {
  const user = useUser()!;
  const { records: notes } = useRecords<Note>('notes', `household = "${user.household}"`, '-pinned,-updated');
  return (
    <>
      <div className="page-head">
        <h1>Notes</h1>
        <Link className="btn" to="/notes/new"><Plus size={18} aria-hidden />New note</Link>
      </div>
      {notes && notes.length === 0 && (
        <Empty art={<Notepad />} title="The fridge door is bare">
          Stick up a meal plan, the plumber's number, or what the kids refuse to eat this week.
        </Empty>
      )}
      <div className="notes-grid">
        {notes?.map((n) => (
          <Link key={n.id} to={`/notes/${n.id}`} className={`note-card ${magnet(n.id)}`}>
            <div className="row">
              <h3 className="grow">{n.title || 'Untitled'}</h3>
              {n.pinned && <Pin size={16} aria-label="Pinned" />}
              {!n.shared && <Lock size={16} aria-label="Private" />}
            </div>
            {n.body && <p className="body">{n.body.length > 400 ? n.body.slice(0, 400) + '…' : n.body}</p>}
            <p className="small muted">{relativeTime(n.updated)}</p>
          </Link>
        ))}
      </div>
    </>
  );
}

export function NotePage() {
  const { id } = useParams();
  const isNew = id === 'new';
  const note = useRecord<Note>('notes', isNew ? undefined : id);
  if (!isNew && note === null) return null;
  if (!isNew && note === undefined) return <p className="muted">This note was deleted. <Link to="/notes">Back to notes</Link></p>;
  return <NoteEditor key={id} note={isNew ? undefined : note!} />;
}

function NoteEditor({ note }: { note?: Note }) {
  const user = useUser()!;
  const navigate = useNavigate();
  const act = useAction();
  const [title, setTitle] = useState(note?.title ?? '');
  const [body, setBody] = useState(note?.body ?? '');
  const [shared, setShared] = useState(note?.shared ?? true);
  const [pinned, setPinned] = useState(note?.pinned ?? false);
  const isOwner = !note || note.owner === user.id;
  const dirty = !note || title !== note.title || body !== note.body || shared !== note.shared || pinned !== note.pinned;

  // Leaving with something unsaved asks first; saving, deleting and "Discard changes" don't.
  const leaving = useRef(false);
  const unsaved = note ? dirty : !!(title.trim() || body.trim());
  const blocker = useBlocker(() => unsaved && !leaving.current);
  useEffect(() => {
    if (blocker.state !== 'blocked') return;
    if (confirm('Leave without saving this note?')) { leaving.current = true; blocker.proceed(); } else blocker.reset();
  }, [blocker]);
  useEffect(() => {
    if (!unsaved) return;
    const ask = (e: BeforeUnloadEvent) => { if (!leaving.current) e.preventDefault(); };
    window.addEventListener('beforeunload', ask);
    return () => window.removeEventListener('beforeunload', ask);
  }, [unsaved]);
  const leave = () => { leaving.current = true; navigate('/notes'); };

  async function save() {
    const fields = { title: title.trim(), body, pinned, ...(isOwner ? { shared } : {}) };
    const ok = await act(() => (note
      ? pb.collection('notes').update(note.id, fields)
      : pb.collection('notes').create({ ...fields, household: user.household, owner: user.id })), 'Note saved');
    if (ok) leave();
  }

  return (
    <div style={{ maxWidth: 760 }}>
      <div className="page-head">
        <h1>{note ? 'Note' : 'New note'}</h1>
        <button className="btn bare" aria-label={pinned ? 'Unpin' : 'Pin to top'} title={pinned ? 'Unpin' : 'Pin to top'}
          aria-pressed={pinned} onClick={() => setPinned(!pinned)}>{pinned ? <PinOff size={18} /> : <Pin size={18} />}</button>
        <button className="btn bare" aria-label="Copy note as text" title="Copy as text"
          onClick={() => act(() => copyText([title, body].filter(Boolean).join('\n\n')), 'Note copied')}><Copy size={18} /></button>
        {note && (
          <button className="btn bare" aria-label="Delete note" title="Delete note" onClick={async () => {
            if (confirm('Delete this note?') && await act(() => pb.collection('notes').delete(note.id))) leave();
          }}><Trash2 size={18} /></button>
        )}
      </div>
      <div className={`stack note-sheet ${note ? magnet(note.id) : 'butter'}`}>
        <input className="note-title" value={title} onChange={(e) => setTitle(e.target.value)} placeholder="Title" aria-label="Title" autoFocus={!note} />
        <textarea className="note-body" value={body} onChange={(e) => setBody(e.target.value)} placeholder="Write something" aria-label="Note" />
        <SharedToggle shared={shared} onChange={setShared} disabled={!isOwner} />
        {note && <p className="small muted">Last changed {relativeTime(note.updated)}</p>}
        <div className="row" style={{ justifyContent: 'flex-end' }}>
          <button className="btn quiet" onClick={leave}>{!note ? 'Cancel' : dirty ? 'Discard changes' : 'Back to notes'}</button>
          <button className="btn" onClick={save} disabled={!dirty || (!title.trim() && !body.trim())}>Save note</button>
        </div>
      </div>
    </div>
  );
}
