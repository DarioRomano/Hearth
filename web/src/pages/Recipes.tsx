import { useHealth, type Level } from '../lib/plan';
import { agoInWords, useMemory, type Memory } from '../lib/memory';
import { FavouriteBadge } from './RecipeMemory';
import { LevelBadge } from './Plan';
import { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { Camera, Link2, PenLine, Search, Sparkles, ThumbsUp } from 'lucide-react';
import { Dialog } from '../ui';
import { SentToYou } from './Friends';
import { DraftsWaiting } from './Drafts';
import { ImportFromLink, UseItUp } from './RecipeTools';
import { photoUrl, type Recipe } from '../lib/pb';
import { useRecords, useUser } from '../lib/hooks';
import { allTags, filterRecipes, recipeTags } from '../lib/search';
import { Empty, magnet, Pot } from '../doodles';

export function RecipesPage() {
  const user = useUser()!;
  const { records: recipes } = useRecords<Recipe>('recipes', `household = "${user.household}"`);
  const [params, setParams] = useSearchParams();
  const query = params.get('q') ?? '';
  const health = useHealth();
  const memory = useMemory();
  const favourites = params.has('favourites');
  const anyFavourites = favourites || !!recipes?.some((r) => memory?.[r.id]?.favourite);
  const selected = useMemo(() => new Set(params.getAll('tag')), [params]);
  const tags = useMemo(() => allTags(recipes ?? []), [recipes]);
  const shown = useMemo(
    () => filterRecipes(recipes ?? [], query, selected).filter((r) => !favourites || memory?.[r.id]?.favourite),
    [recipes, query, selected, favourites, memory],
  );
  const [tool, setTool] = useState<'link' | 'use' | null>(null);

  function update(q: string, t: Set<string>, fav = favourites) {
    const next = new URLSearchParams();
    if (q) next.set('q', q);
    for (const tag of t) next.append('tag', tag);
    if (fav) next.set('favourites', '1');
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
        <button className="btn quiet" onClick={() => setTool('link')}><Link2 size={18} aria-hidden />From a link</button>
        <Link className="btn" to="/recipes/scan"><Camera size={18} aria-hidden />Scan a recipe</Link>
      </div>
      <SentToYou />
      <DraftsWaiting />
      {!!recipes?.length && (
        <button className="btn bare small" style={{ marginBottom: 12 }} onClick={() => setTool('use')}>
          <Sparkles size={16} aria-hidden /> Use it up: what can I make with what's at home?
        </button>
      )}
      <Dialog open={tool !== null} onClose={() => setTool(null)}>
        {tool === 'link' && <ImportFromLink onClose={() => setTool(null)} />}
        {tool === 'use' && <UseItUp onClose={() => setTool(null)} />}
      </Dialog>
      {recipes && recipes.length === 0 ? (
        <Empty art={<Pot />} title="Your recipe book is empty">
          Snap a cookbook page or grandma's handwritten card and Hearth copies it out for you. Or type one in.
        </Empty>
      ) : (
        <>
          <div className="search-wrap">
            <Search size={20} aria-hidden />
            <input className="field search-bar" type="search" value={query} placeholder="Search titles, ingredients and tags"
              aria-label="Search recipes" onChange={(e) => update(e.target.value, selected)} />
          </div>
          {(tags.length > 0 || anyFavourites) && (
            <div className="tag-row" aria-label="Filter by tag">
              {anyFavourites && (
                <button className="tag radish favourites-tag" aria-pressed={favourites} onClick={() => update(query, selected, !favourites)}>
                  <ThumbsUp size={14} aria-hidden />Favourites
                </button>
              )}
              {tags.map((t) => (
                <button key={t} className={`tag ${magnet(t)}`} aria-pressed={selected.has(t)} onClick={() => toggleTag(t)}>{t}</button>
              ))}
            </div>
          )}
          {recipes && shown.length === 0 && (
            <p className="muted">
              Nothing matches that. Maybe it's time to invent it?{' '}
              <button className="btn bare" style={{ padding: 0 }} onClick={() => update('', new Set(), false)}>Clear the search</button>
            </p>
          )}
          <div className="recipe-grid">
            {shown.map((r) => <RecipeCard key={r.id} recipe={r} level={health[r.id]?.level} memory={memory?.[r.id]} />)}
          </div>
        </>
      )}
    </>
  );
}

function RecipeCard({ recipe, level, memory }: { recipe: Recipe; level?: Level; memory?: Memory }) {
  const photo = photoUrl(recipe, '600x0');
  const tags = recipeTags(recipe);
  return (
    <Link to={`/recipes/${recipe.id}`} className="recipe-card">
      <div className={'cover' + (photo ? '' : ` ${magnet(recipe.id)}`)}>
        {photo ? <img src={photo} alt="" loading="lazy" /> : <span className="initial" aria-hidden>{recipe.title.trim().charAt(0) || '?'}</span>}
      </div>
      <h3>{recipe.title || 'Untitled recipe'}</h3>
      {(level || memory?.favourite) && (
        <div className="row" style={{ gap: 10 }}>{level && <LevelBadge level={level} />}{memory?.favourite && <FavouriteBadge />}</div>
      )}
      <p className="small muted">
        {(recipe.ingredients?.length ?? 0)} ingredients{recipe.servings ? `, serves ${recipe.servings}` : ''}
        {memory?.last && <><br />Last made {agoInWords(memory.last)}</>}
      </p>
      {tags.length > 0 && (
        <div className="row" style={{ flexWrap: 'wrap', gap: 5 }}>
          {tags.slice(0, 3).map((t) => <span key={t} className={`tag ${magnet(t)}`} style={{ cursor: 'inherit' }}>{t}</span>)}
        </div>
      )}
    </Link>
  );
}
