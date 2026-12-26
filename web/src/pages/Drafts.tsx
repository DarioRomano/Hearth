import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router';
import { FolderOpen, RotateCw } from 'lucide-react';
import { hearth, pb } from '../lib/pb';
import { useLive, useRecords, useUser } from '../lib/hooks';
import { DRAFT_ORDER, whereFrom, type Inbox, type InboxFile, type WaitingRecipe } from '../lib/drafts';
import { useAction } from '../ui';
import { Empty, magnet, Pot } from '../doodles';

export function useDrafts() {
  const user = useUser()!;
  return useRecords<WaitingRecipe>('recipe_drafts', `household = "${user.household}"`, DRAFT_ORDER);
}

/** The state of the inbox, kept live while something is being read. */
function useInbox(): { inbox: Inbox | null; reload: () => void } {
  const [inbox, setInbox] = useState<Inbox | null>(null);
  const reload = useCallback(() => { pb.send<Inbox>('/api/hearth/inbox', {}).then(setInbox).catch(() => {}); }, []);
  useEffect(reload, [reload]);
  useLive(['inbox_files'], reload, 300);
  // The end of a reading changes no record.
  const reading = !!inbox?.reading;
  useEffect(() => {
    if (!reading) return;
    const timer = window.setInterval(reload, 4000);
    return () => window.clearInterval(timer);
  }, [reading, reload]);
  return { inbox, reload };
}

/** On the recipes page: how many wait to be checked. */
export function DraftsWaiting() {
  const { records } = useDrafts();
  if (!records?.length) return null;
  const n = records.length;
  return (
    <Link className="notice drafts-waiting" to="/recipes/drafts">
      <span className="grow"><strong>{n === 1 ? '1 recipe' : `${n} recipes`} from your scans</strong> {n === 1 ? 'is' : 'are'} waiting to be checked.</span>
      <span className="btn small">Check {n === 1 ? 'it' : 'them'}</span>
    </Link>
  );
}

export function DraftsPage() {
  const user = useUser()!;
  const act = useAction();
  const { records: drafts } = useDrafts();
  const { inbox, reload } = useInbox();
  const { records: problems } = useRecords<InboxFile>('inbox_files', `household = "${user.household}" && problem != "" && status != "gone"`, 'path');

  return (
    <>
      <div className="page-head"><h1>From your scans</h1></div>
      {inbox && <InboxCard inbox={inbox} onRead={() => act(() => hearth('/inbox/read')).then(reload)} />}
      {!!drafts?.length && (
        <>
          <h2 className="section-title">{drafts.length === 1 ? '1 recipe' : `${drafts.length} recipes`} to check</h2>
          <div className="recipe-grid">
            {drafts.map((d) => <DraftCard key={d.id} draft={d} onDiscard={() => {
              if (confirm(`Discard "${d.title}"? The scan stays in the folder, but Hearth won't read it again.`)) {
                act(() => pb.collection('recipe_drafts').delete(d.id), 'Discarded');
              }
            }} />)}
          </div>
        </>
      )}
      {drafts && drafts.length === 0 && inbox?.mine && inbox.folder && !inbox.reading && !inbox.waiting && !inbox.problem && (
        <Empty art={<Pot />} title="Nothing to check">
          Put scans of a cookbook in the folder, and their recipes are here in the morning.
        </Empty>
      )}
      {!!problems?.length && (
        <section className="stack" style={{ marginTop: 32, maxWidth: '75ch' }}>
          <h2 className="section-title">Couldn't be read</h2>
          <ul className="inbox-problems">
            {problems.map((f) => (
              <li key={f.id}>
                <div className="grow"><strong>{f.path}</strong><br /><span className="small">{f.problem}</span></div>
                {f.status === 'failed' && !/\.hei[cf]$/i.test(f.path) && (
                  <button className="btn quiet small" onClick={() => act(() => hearth(`/inbox/${f.id}/again`), "Hearth tries it again the next time it reads").then(reload)}>
                    <RotateCw size={16} aria-hidden />Try again
                  </button>
                )}
              </li>
            ))}
          </ul>
        </section>
      )}
    </>
  );
}

function InboxCard({ inbox, onRead }: { inbox: Inbox; onRead: () => Promise<unknown> }) {
  const [busy, setBusy] = useState(false);
  if (!inbox.mine) {
    return <p className="notice" style={{ maxWidth: '75ch' }}>The recipe inbox belongs to the first household on this Hearth server. You can still scan recipes one photo at a time.</p>;
  }
  if (!inbox.folder || !inbox.scanWith) {
    return (
      <div className="notice stack" style={{ maxWidth: '75ch' }}>
        <p><strong>Hearth can read whole cookbooks from a folder on the NAS.</strong> Drop in PDFs or photos of the pages, and the next morning their recipes are here to check.</p>
        {!inbox.scanWith && <p>It needs an Anthropic or a Gemini API key, which whoever runs Hearth adds on its admin page (<code>/_/</code>, Collections, settings).</p>}
        {!inbox.folder && <p>It also needs a folder: on the admin page, set <code>recipe_inbox</code> to one Hearth may read.</p>}
      </div>
    );
  }
  const files = inbox.waiting === 1 ? '1 file has' : `${inbox.waiting} files have`;
  return (
    <section className="sheet stack inbox-card">
      <div className="row" style={{ alignItems: 'flex-start' }}>
        <FolderOpen size={24} aria-hidden style={{ flex: 'none' }} />
        <div className="grow stack" style={{ gap: 6 }}>
          <p><strong>Put scans in {inbox.folder}</strong></p>
          <p className="small">
            PDFs, or photos of the pages. Give a book of photos its own folder: its name becomes the recipes' source, and the
            pages are read in the order of their names. Hearth reads up to {inbox.perNight} pages a night at 2:00 with {inbox.scanWith}, which
            costs a little per page, and never changes your files.
          </p>
          {inbox.problem && <p className="error" role="alert">{inbox.problem}</p>}
          <p role="status">
            {inbox.reading ? <strong>Reading now. Recipes turn up below as they're found.</strong>
              : inbox.waiting ? `${files} pages waiting to be read.` : 'Everything in it has been read.'}
          </p>
        </div>
      </div>
      {!inbox.reading && inbox.waiting > 0 && (
        <div className="row" style={{ justifyContent: 'flex-end' }}>
          <button className="btn" disabled={busy} onClick={() => { setBusy(true); onRead().finally(() => setBusy(false)); }}>
            Read up to {inbox.perNight} pages now
          </button>
        </div>
      )}
    </section>
  );
}

function DraftCard({ draft, onDiscard }: { draft: WaitingRecipe; onDiscard: () => void }) {
  const picture = draft.pictures?.[0];
  return (
    <div className="recipe-card draft-card">
      <Link to={`/recipes/drafts/${draft.id}`}>
        <div className={'cover' + (picture ? '' : ` ${magnet(draft.id)}`)}>
          {picture
            ? <img src={pb.files.getURL(draft, picture, { thumb: '600x0' })} alt="" loading="lazy" />
            : <span className="initial" aria-hidden>{draft.title.trim().charAt(0) || '?'}</span>}
        </div>
        <h3>{draft.title}</h3>
      </Link>
      <p className="small muted">{whereFrom(draft)}</p>
      <div className="row">
        <Link className="btn small" to={`/recipes/drafts/${draft.id}`}>Check</Link>
        <button className="btn bare small" onClick={onDiscard}>Discard</button>
      </div>
    </div>
  );
}
