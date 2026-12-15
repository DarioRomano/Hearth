import { useEffect, useState } from 'react';
import { BASE } from './lib/base';
import { createBrowserRouter, Navigate, NavLink, Outlet, RouterProvider } from 'react-router';
import { BookOpen, CalendarDays, CalendarHeart, Cat as CatIcon, House, Lightbulb, ListChecks, NotebookPen, PackageOpen } from 'lucide-react';
import { Pot, Strawberry } from './doodles';
import { Pets } from './pets';
import { petCat, useGame } from './lib/game';
import { applyTheme } from './theme';
import { CatsPage } from './pages/Cats';
import { pb, type Household, type PantryItem, type ServerConfig } from './lib/pb';
import { useRecord, useRecords, useUser } from './lib/hooks';
import { ToastProvider } from './ui';
import { AuthPage } from './pages/Auth';
import { SetupPage } from './pages/Setup';
import { ListsPage } from './pages/Lists';
import { RecipesPage } from './pages/Recipes';
import { RecipePage } from './pages/Recipe';
import { RecipeEditorPage } from './pages/RecipeEditor';
import { ScanPage } from './pages/Scan';
import { RanOutPage } from './pages/RanOut';
import { NotesPage, NotePage } from './pages/Notes';
import { HouseholdPage } from './pages/Household';
import { PlanPage } from './pages/Plan';
import { CalendarPage } from './pages/Calendar';
import { HomePage, useHome } from './pages/Home';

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
  const { game } = useGame();
  const toys = new Set((game?.toys ?? []).filter((t) => t.unlocked).map((t) => t.id));
  const { home } = useHome();
  useEffect(() => applyTheme(user.theme), [user.theme]);

  const links = [
    { to: '/lists', label: 'Lists', icon: ListChecks, color: 'butter' },
    { to: '/recipes', label: 'Recipes', icon: BookOpen, color: 'tomato' },
    { to: '/plan', label: 'Meal plan', icon: CalendarDays, color: 'leaf' },
    { to: '/calendar', label: 'Calendar', icon: CalendarHeart, color: 'lilac' },
    { to: '/ran-out', label: 'Ran out', icon: PackageOpen, color: 'orange', count: ranOut },
    { to: '/notes', label: 'Notes', icon: NotebookPen, color: 'radish' },
    ...(home?.enabled ? [{ to: '/home', label: 'Home', icon: Lightbulb, color: 'butter' }] : []),
    { to: '/cats', label: 'Haku & Milo', icon: CatIcon, color: 'peach' },
    { to: '/household', label: 'Household', icon: House, color: 'lilac' },
  ];
  return (
    <div className="shell">
      <nav className="sidebar" aria-label="Main">
        <div className="brand">
          {user.theme === 'strawberry' ? <Strawberry size={44} /> : <Pot size={44} />}
          <div>
            <div className="word">hearth</div>
            <div className="house">{household?.name ?? ''}</div>
          </div>
        </div>
        {links.map(({ to, label, icon: Icon, color, count }) => (
          <NavLink key={to} to={to} className={({ isActive }) => 'nav-link' + (isActive ? ' active' : '')}>
            <span className={`chip ${color}`}><Icon size={18} aria-hidden /></span>
            {label}
            {!!count && <span className="nav-count" aria-label={`${count} ran out`}>{count}</span>}
          </NavLink>
        ))}
      </nav>
      <main className="main">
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
      { path: 'recipes/:id', element: <RecipePage /> },
      { path: 'recipes/:id/edit', element: <RecipeEditorPage /> },
      { path: 'plan', element: <PlanPage /> },
      { path: 'calendar', element: <CalendarPage /> },
      { path: 'home', element: <HomePage /> },
      { path: 'ran-out', element: <RanOutPage /> },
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
