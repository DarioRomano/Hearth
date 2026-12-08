import { useMemo } from 'react';
import { Link, useSearchParams } from 'react-router';
import { Camera, PenLine, Search } from 'lucide-react';
import { photoUrl, type Recipe } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import { allTags, filterRecipes, recipeTags } from '../lib/search';

export function RecipesPage() {
  const user = useUser()!;
  const { records: recipes } = useRecords<Recipe>('recipes', `household = "${user.household}"`);
  const [params, setParams] = useSearchParams();
  const query = params.get('q') ?? '';
  const selected = useMemo(() => new Set(params.getAll('tag')), [params]);
  const tags = useMemo(() => allTags(recipes ?? []), [recipes]);
  const shown = useMemo(() => filterRecipes(recipes ?? [], query, selected), [recipes, query, selected]);

  function update(q: string, t: Set<string>) {
    const next = new URLSearchParams();
    if (q) next.set('q', q);
    for (const tag of t) next.append('tag', tag);
    setParams(next, { replace: true });
  }
  function toggleTag(tag: string) {
    const t = new Set(selected);
    if (t.has(tag)) t.delete(tag); else t.add(tag);
    update(query, t);
  }

  return (
    <>
      <div className="page-head">
        <h1>Recipes</h1>
        <Link className="btn quiet" to="/recipes/new"><PenLine size={18} aria-hidden />Write a recipe</Link>
        <Link className="btn" to="/recipes/scan"><Camera size={18} aria-hidden />Scan a recipe</Link>
      </div>
      {recipes && recipes.length === 0 ? (
        <div className="stack" style={{ maxWidth: 520 }}>
          <h2>Your recipe book is empty</h2>
          <p className="muted">Photograph a cookbook page or a handwritten card and Hearth reads it for you, or type one in.</p>
        </div>
      ) : (
        <>
          <div className="search-wrap">
            <Search size={20} aria-hidden />
            <input className="field search-bar" type="search" value={query} placeholder="Search titles, ingredients and tags"
              aria-label="Search recipes" onChange={(e) => update(e.target.value, selected)} />
          </div>
          {tags.length > 0 && (
            <div className="tag-row" aria-label="Filter by tag">
              {tags.map((t) => (
                <button key={t} className="tag" aria-pressed={selected.has(t)} onClick={() => toggleTag(t)}>{t}</button>
              ))}
            </div>
          )}
          {recipes && shown.length === 0 && (
            <p className="muted">
              No recipe matches.{' '}
              <button className="btn bare" style={{ padding: 0 }} onClick={() => update('', new Set())}>Clear the search</button>
            </p>
          )}
          <div className="recipe-grid">
            {shown.map((r) => <RecipeCard key={r.id} recipe={r} />)}
          </div>
        </>
      )}
    </>
  );
}

function RecipeCard({ recipe }: { recipe: Recipe }) {
  const photo = photoUrl(recipe, '600x0');
  const tags = recipeTags(recipe);
  return (
    <Link to={`/recipes/${recipe.id}`} className="recipe-card">
      <div className="cover">
        {photo ? <img src={photo} alt="" loading="lazy" /> : <span className="initial" aria-hidden>{recipe.title.trim().charAt(0) || '?'}</span>}
      </div>
      <h3>{recipe.title || 'Untitled recipe'}</h3>
      <p className="small muted">
        {(recipe.ingredients?.length ?? 0)} ingredients{recipe.servings ? `, serves ${recipe.servings}` : ''}
      </p>
      {tags.length > 0 && <p className="small">{tags.slice(0, 4).map((t) => `#${t}`).join('  ')}</p>}
    </Link>
  );
}
