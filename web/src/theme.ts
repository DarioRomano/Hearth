import type { Theme } from './lib/pb';

const KEY = 'hearth-theme';

/** Puts a theme on the page; remembered on this device for the sign-in screen. */
export function applyTheme(theme?: Theme | '') {
  const t = theme || (localStorage.getItem(KEY) as Theme | null) || 'fridge';
  document.documentElement.dataset.theme = t;
  localStorage.setItem(KEY, t);
  applyDark();
}

const DARK_KEY = 'hearth-dark';
export type Dark = 'device' | 'always' | 'never';
const night = window.matchMedia('(prefers-color-scheme: dark)');

/** When this browser shows the dark look: following the device unless chosen otherwise. */
export const darkChoice = (): Dark => (localStorage.getItem(DARK_KEY) as Dark | null) || 'device';
export function chooseDark(d: Dark) {
  localStorage.setItem(DARK_KEY, d);
  applyDark();
}
/** Only the fridge door has a dark version, as in the Android app. */
function applyDark() {
  const root = document.documentElement;
  const on = darkChoice() === 'always' || (darkChoice() === 'device' && night.matches);
  root.toggleAttribute('data-dark', on && root.dataset.theme === 'fridge');
}
night.addEventListener('change', applyDark);

export const THEMES: { id: Theme; name: string; desc: string; swatch: string[] }[] = [
  { id: 'fridge', name: 'Fridge door', desc: 'Mint enamel, white paper and magnets.', swatch: ['#bfddd0', '#f7c948', '#c93f22', '#ffffff'] },
  { id: 'ledger', name: 'Ledger', desc: 'Calm and neutral, numbers first.', swatch: ['#1c1d1f', '#3b6fd1', '#e2e2df', '#f6f6f4'] },
  { id: 'strawberry', name: 'Strawberry milkshake', desc: 'Pink, bubbly and sweet.', swatch: ['#e8456f', '#ff8dc7', '#ffe08a', '#fff0f5'] },
];
