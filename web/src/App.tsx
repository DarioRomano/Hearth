import { useEffect, useState } from 'react';
import { BASE } from './lib/base';
import { createBrowserRouter, Navigate, NavLink, Outlet, RouterProvider, useLocation } from 'react-router';
import { BookOpen, CalendarDays, Cat as CatIcon, Ellipsis, House, ListChecks, NotebookPen, PackageOpen, ReceiptText, TriangleAlert, Users, Utensils } from 'lucide-react';
import { HearthIcon, Strawberry } from './doodles';
import { Pets } from './pets';
import { petCat, useGame } from './lib/game';
import { useBackups } from './lib/backups';
import { applyTheme } from './theme';
import { CatsPage } from './pages/Cats';
import { pb, type Household, type PantryItem, type ServerConfig } from './lib/pb';
import { useRecord, useRecords, useUser } from './lib/hooks';
import { useSentRecipes } from './lib/friends';
import { Dialog, ToastProvider } from './ui';
import { AuthPage } from './pages/Auth';
import { SetupPage } from './pages/Setup';
import { ListsPage } from './pages/Lists';
import { RecipesPage } from './pages/Recipes';
import { RecipePage } from './pages/Recipe';
import { DraftEditorPage, RecipeEditorPage } from './pages/RecipeEditor';
import { ScanPage } from './pages/Scan';
import { DraftsPage } from './pages/Drafts';
import { RanOutPage } from './pages/RanOut';
import { NotesPage, NotePage } from './pages/Notes';
import { HouseholdPage } from './pages/Household';
import { SpendingPage } from './pages/Spending';
import { PlanPage } from './pages/Plan';
import { CalendarPage } from './pages/Calendar';
import { HomePage, useHasHome } from './pages/Home';

let configPromise: Promise<ServerConfig> | null = null;
export function serverConfig(): Promise<ServerConfig> {
  configPromise ??= pb.send<ServerConfig>('/api/hearth/config', {}).catch(() => {
    configPromise = null;
    return { scanEnabled: false, signupEnabled: true };
  });
  return configPromise;
}

export function useServerConfig(): ServerConfig | null {
  const [config, setConfig] = useState<ServerConfig | null>(null);
  useEffect(() => { serverConfig().then(setConfig); }, []);
  return config;
}

/** Signed-in, in a household: the app with its sidebar. */
function Shell() {
  const user = useUser()!;
  const household = useRecord<Household>('households', user.household);
  const { records: pantry } = useRecords<PantryItem>('pantry', `household = "${user.household}" && out_of_stock = true`, 'name');
  const ranOut = pantry?.length ?? 0;
  const sent = useSentRecipes()?.length ?? 0;
  const { game } = useGame();
  const toys = new Set((game?.toys ?? []).filter((t) => t.unlocked).map((t) => t.id));
  const hasHome = useHasHome();
  const { backups } = useBackups();
  const [more, setMore] = useState(false);
  const { pathname } = useLocation();
  useEffect(() => applyTheme(user.theme), [user.theme]);

  // On a phone the first four are tabs at the bottom, as in the Android app; the rest are under More.
  const links: { to: string; label: string; icon: typeof House; color: string; count?: number; counts?: string; tab?: boolean }[] = [
    { to: '/lists', label: 'Lists', icon: ListChecks, color: 'butter', tab: true },
    { to: '/recipes', label: 'Recipes', icon: BookOpen, color: 'tomato', count: sent, counts: 'sent to you', tab: true },
    { to: '/plan', label: 'Meal plan', icon: Utensils, color: 'leaf', tab: true },
    { to: '/calendar', label: 'Calendar', icon: CalendarDays, color: 'lilac', tab: true },
    { to: '/ran-out', label: 'Ran out', icon: PackageOpen, color: 'orange', count: ranOut, counts: 'ran out' },
    { to: '/spending', label: 'Spending', icon: ReceiptText, color: 'leaf' },
    { to: '/notes', label: 'Notes', icon: NotebookPen, color: 'radish' },
    ...(hasHome ? [{ to: '/home', label: 'Home', icon: House, color: 'butter' }] : []),
    { to: '/cats', label: 'Haku & Milo', icon: CatIcon, color: 'peach' },
    { to: '/household', label: 'Household', icon: Users, color: 'lilac' },
  ];
  const underMore = links.some((l) => !l.tab && pathname.startsWith(l.to));
  return (
    <div className="shell">
      <nav className="sidebar" aria-label="Main">
        <div className="brand">
          {user.theme === 'strawberry' ? <Strawberry size={44} /> : <HearthIcon size={44} />}
          <div>
            <div className="word">hearth</div>
            <div className="house">{household?.name ?? ''}</div>
          </div>
        </div>
        {links.map(({ to, label, icon: Icon, color, count, counts, tab }) => (
          <NavLink key={to} to={to} className={({ isActive }) => 'nav-link' + (isActive ? ' active' : '') + (tab ? '' : ' not-tab')}>
            <span className={`chip ${color}`}><Icon size={18} aria-hidden /></span>
            {label}
            {!!count && <span className="nav-count" aria-label={`${count} ${counts}`}>{count}</span>}
          </NavLink>
        ))}
        <button className={'nav-link more-tab' + (underMore ? ' active' : '')} aria-haspopup="dialog" onClick={() => setMore(true)}>
          <span className="chip peach"><Ellipsis size={18} aria-hidden /></span>
          More
          {ranOut > 0 && <span className="nav-count" aria-label={`${ranOut} ran out`}>{ranOut}</span>}
        </button>
      </nav>
      <Dialog open={more} onClose={() => setMore(false)}>
        <div className="stack">
          <h2>{household?.name ?? 'More'}</h2>
          <div className="more-links">
            {links.filter((l) => !l.tab).map(({ to, label, icon: Icon, count, counts }) => (
              <NavLink key={to} to={to} className="btn quiet" onClick={() => setMore(false)}>
                <Icon size={18} aria-hidden /><span className="grow">{label}</span>
                {!!count && <span className="nav-count" aria-label={`${count} ${counts}`}>{count}</span>}
              </NavLink>
            ))}
          </div>
          <div className="row" style={{ justifyContent: 'flex-end' }}><button className="btn bare" onClick={() => setMore(false)}>Close</button></div>
        </div>
      </Dialog>
      <main className="main">
        {backups?.error && !pathname.startsWith('/household') && (
          <p className="sheet small backup-warning" role="status">
            <TriangleAlert size={18} aria-hidden /><span><b>The last backup failed.</b> <NavLink to="/household">See why</NavLink></span>
          </p>
        )}
        <Outlet />
      </main>
      <Pets hidden={!!user.hide_pets} toys={toys} wardrobe={game?.wardrobe} onPet={(cat) => { petCat(cat).catch(() => {}); }} />
    </div>
  );
}

function Gate() {
  const user = useUser();
  // Pick up household changes made elsewhere (another device joined or left).
  useEffect(() => {
    if (pb.authStore.isValid) pb.collection('users').authRefresh().catch(() => pb.authStore.clear());
  }, []);
  if (!user) return <AuthPage />;
  if (!user.household) return <SetupPage />;
  return <Shell />;
}

const router = createBrowserRouter([
  {
    path: '/',
    element: <Gate />,
    children: [
      { index: true, element: <Navigate to="/lists" replace /> },
      { path: 'lists', element: <ListsPage /> },
      { path: 'lists/:id', element: <ListsPage /> },
      { path: 'recipes', element: <RecipesPage /> },
      { path: 'recipes/new', element: <RecipeEditorPage /> },
      { path: 'recipes/scan', element: <ScanPage /> },
      { path: 'recipes/drafts', element: <DraftsPage /> },
      { path: 'recipes/drafts/:id', element: <DraftEditorPage /> },
      { path: 'recipes/:id', element: <RecipePage /> },
      { path: 'recipes/:id/edit', element: <RecipeEditorPage /> },
      { path: 'plan', element: <PlanPage /> },
      { path: 'calendar', element: <CalendarPage /> },
      { path: 'home', element: <HomePage /> },
      { path: 'ran-out', element: <RanOutPage /> },
      { path: 'spending', element: <SpendingPage /> },
      { path: 'notes', element: <NotesPage /> },
      { path: 'notes/:id', element: <NotePage /> },
      { path: 'household', element: <HouseholdPage /> },
      { path: 'cats', element: <CatsPage /> },
      { path: '*', element: <Navigate to="/lists" replace /> },
    ],
  },
], { basename: BASE || undefined });

export function App() {
  return (
    <ToastProvider>
      <RouterProvider router={router} />
    </ToastProvider>
  );
}
