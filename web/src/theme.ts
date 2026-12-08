import type { Theme } from './lib/pb';

const KEY = 'hearth-theme';

/** Puts a theme on the page; remembered on this device for the sign-in screen. */
export function applyTheme(theme?: Theme | '') {
  const t = theme || (localStorage.getItem(KEY) as Theme | null) || 'fridge';
  document.documentElement.dataset.theme = t;
  localStorage.setItem(KEY, t);
}

export const THEMES: { id: Theme; name: string; desc: string; swatch: string[] }[] = [
  { id: 'fridge', name: 'Fridge door', desc: 'Warm and playful, with sticky notes.', swatch: ['#4b2142', '#f7c948', '#ee6a4c', '#fff6ee'] },
  { id: 'ledger', name: 'Ledger', desc: 'Calm and neutral, numbers first.', swatch: ['#1c1d1f', '#3b6fd1', '#e2e2df', '#f6f6f4'] },
  { id: 'strawberry', name: 'Strawberry milkshake', desc: 'Pink, bubbly and sweet.', swatch: ['#e8456f', '#ff8dc7', '#ffe08a', '#fff0f5'] },
];
