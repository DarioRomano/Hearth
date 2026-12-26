/**
 * Normalises item names so "Tomatoes " and "tomato" match. Keep in step with
 * server/hearth/names.go and the Android app's Names.kt.
 */
export function nameKey(name: string): string {
  return name
    .toLowerCase()
    .replace(/[^\p{L}\p{N} ]/gu, ' ')
    .split(' ')
    .filter(Boolean)
    .map(singular)
    .join(' ');
}

function singular(w: string): string {
  if ([...w].length <= 3) return w;
  if (w.endsWith('ies')) return w.slice(0, -3) + 'y';
  if (w.endsWith('oes')) return w.slice(0, -2);
  if (w.endsWith('ches') || w.endsWith('shes') || w.endsWith('sses')) return w.slice(0, -2);
  if (w.endsWith('ss') || w.endsWith('us')) return w;
  if (w.endsWith('s')) return w.slice(0, -1);
  return w;
}

export function normalizeTag(raw: string): string {
  return raw.trim().toLowerCase().replace(/\s+/g, ' ').replace(/^#/, '');
}

/** Who sent a recipe: "Luca (Away)", or the household's name when the sender has none. */
export function sentBy(r: { sender: string; from_name: string }): string {
  return r.sender ? `${r.sender} (${r.from_name})` : r.from_name;
}

/** "Luca, Sofia and Tom" */
export function nameList(names: string[]): string {
  return names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`;
}
