import type { Ingredient } from './pb';

const UNITS = new Set([
  'g', 'gr', 'gram', 'grams', 'kg', 'kilo', 'kilos', 'kilogram', 'kilograms', 'mg', 'ml', 'l', 'litre', 'litres',
  'liter', 'liters', 'dl', 'cl', 'oz', 'ounce', 'ounces', 'lb', 'lbs', 'pound', 'pounds', 'cup', 'cups', 'c',
  'tbsp', 'tbs', 'tbl', 'tablespoon', 'tablespoons', 'el', 'tsp', 'teaspoon', 'teaspoons', 'tl', 'pinch',
  'pinches', 'dash', 'dashes', 'handful', 'handfuls', 'clove', 'cloves', 'can', 'cans', 'tin', 'tins', 'jar',
  'jars', 'pack', 'packs', 'packet', 'packets', 'bunch', 'bunches', 'slice', 'slices', 'piece', 'pieces', 'pc',
  'pcs', 'stick', 'sticks', 'sprig', 'sprigs', 'pint', 'pints', 'quart', 'quarts', 'gallon', 'gallons', 'head',
  'heads', 'large', 'medium', 'small',
]);
const NUMBER = /^(\d+([.,]\d+)?|\d+\/\d+|\d+-\d+|[¼½¾⅓⅔⅛⅜⅝⅞]|\d+[¼½¾⅓⅔⅛⅜⅝⅞])$/;
const NUMBER_WITH_UNIT = /^(\d+([.,]\d+)?)([a-zA-Z]+)$/;
const BULLET = /^\s*([-•*·▪●◦]|\d+[.)])\s+/;

/** "2 1/2 cups flour" → { quantity: "2 1/2 cups", name: "flour" }. Same rules as the Android app. */
export function parseIngredient(line: string): Ingredient {
  const cleaned = line.replace(BULLET, '').trim();
  if (!cleaned) return { quantity: '', name: '' };
  const tokens = cleaned.split(/\s+/);
  let i = 0;
  const qty: string[] = [];
  while (i < tokens.length && NUMBER.test(tokens[i])) qty.push(tokens[i++]);
  if (!qty.length && i < tokens.length) {
    const m = NUMBER_WITH_UNIT.exec(tokens[i]);
    if (m && UNITS.has(m[3].toLowerCase())) qty.push(tokens[i++]);
  }
  if (qty.length) {
    while (i < tokens.length && UNITS.has(tokens[i].toLowerCase().replace(/\.$/, ''))) qty.push(tokens[i++]);
    if (i < tokens.length && tokens[i].toLowerCase() === 'of') i++;
  }
  const name = tokens.slice(i).join(' ');
  return name ? { quantity: qty.join(' '), name } : { quantity: '', name: cleaned };
}

export function formatIngredient(i: Ingredient): string {
  return [i.quantity, i.name].filter((s) => s.trim()).join(' ');
}
