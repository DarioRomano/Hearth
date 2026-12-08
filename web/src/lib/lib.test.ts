import { describe, expect, test } from 'vitest';
import { nameKey } from './names';
import { parseIngredient } from './ingredients';
import { allTags, filterRecipes } from './search';
import type { Recipe } from './pb';

describe('nameKey', () => {
  test('matches the server and Android rules', () => {
    expect(nameKey('Tomatoes ')).toBe('tomato');
    expect(nameKey('berries')).toBe('berry');
    expect(nameKey('Peaches!')).toBe('peach');
    expect(nameKey('Olive oil')).toBe('olive oil');
    expect(nameKey('glass')).toBe('glass');
  });
});

describe('parseIngredient', () => {
  test.each([
    ['2 l milk', '2 l', 'milk'],
    ['2 1/2 cups plain flour, sifted', '2 1/2 cups', 'plain flour, sifted'],
    ['200g butter', '200g', 'butter'],
    ['½ tsp salt', '½ tsp', 'salt'],
    ['1 pinch of nutmeg', '1 pinch', 'nutmeg'],
    ['• 3 eggs', '3', 'eggs'],
    ['milk', '', 'milk'],
  ])('%s', (line, quantity, name) => expect(parseIngredient(line)).toEqual({ quantity, name }));
});

describe('recipe search', () => {
  const r = (id: string, title: string, tags: string[], ingredients: string[] = [], description = '') =>
    ({ id, title, tags, description, ingredients: ingredients.map((name) => ({ quantity: '', name })) }) as unknown as Recipe;
  const recipes = [
    r('1', 'Chicken curry', ['Dinner', 'indian'], ['chicken']),
    r('2', 'Pancakes', ['breakfast', 'quick'], ['eggs']),
    r('3', 'Dal', ['dinner', 'vegetarian', 'indian'], [], 'Lentil comfort'),
  ];
  test('filters by every selected tag', () => {
    expect(filterRecipes(recipes, '', new Set(['dinner', 'vegetarian'])).map((x) => x.id)).toEqual(['3']);
  });
  test('matches title, description, tags and ingredients', () => {
    expect(filterRecipes(recipes, 'eggs', new Set()).map((x) => x.id)).toEqual(['2']);
    expect(filterRecipes(recipes, 'lentil', new Set()).map((x) => x.id)).toEqual(['3']);
    expect(filterRecipes(recipes, '#quick', new Set()).map((x) => x.id)).toEqual(['2']);
  });
  test('orders tags by use', () => {
    expect(allTags(recipes)).toEqual(['dinner', 'indian', 'breakfast', 'quick', 'vegetarian']);
  });
});
