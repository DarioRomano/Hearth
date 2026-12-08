// Renders Haku and Milo (src/cats.tsx) to the PNG frames the Android app uses.
//   npx esbuild scripts/cats-for-android.tsx --bundle --platform=node --jsx=automatic --outfile=/tmp/cats.cjs
//   node /tmp/cats.cjs > /tmp/cats.html, then screenshot each frame (see README, "Develop").
import { renderToStaticMarkup } from 'react-dom/server';
import { Cat, type CatName, type Pose } from '../src/cats';

// [file name, pose, CSS that freezes the animation at one moment]
const frames: [string, Pose, string][] = [
  ['walk_1', 'walk', '.leg-a{transform:rotate(-16deg)}.leg-b{transform:rotate(16deg)}'],
  ['walk_2', 'walk', '.leg-a{transform:rotate(16deg)}.leg-b{transform:rotate(-16deg)}'],
  ['run_1', 'run', '.leg-a{transform:rotate(-26deg)}.leg-b{transform:rotate(26deg)}'],
  ['run_2', 'run', '.leg-a{transform:rotate(26deg)}.leg-b{transform:rotate(-26deg)}'],
  ['sit', 'sit', ''],
  ['eat', 'eat', ''],
  ['loaf', 'loaf', ''],
  ['sleep', 'sleep', ''],
  ['bongo_1', 'bongo', '.hand-a{transform:translateY(-6px)}.hand-b{transform:translateY(3px)}'],
  ['bongo_2', 'bongo', '.hand-a{transform:translateY(3px)}.hand-b{transform:translateY(-6px)}'],
];

const html = (['haku', 'milo'] as CatName[]).flatMap((name) => frames.map(([file, pose, css]) =>
  `<div class="frame" data-file="cat_${name}_${file}"><style>.frame[data-file="cat_${name}_${file}"] ${css.replace(/}(?=.)/g, '} .frame[data-file="cat_' + name + '_' + file + '"] ')}</style>` +
  renderToStaticMarkup(<Cat name={name} pose={pose} size={240} blink={false} />) + '</div>')).join('');

process.stdout.write(`<!doctype html><html><head><style>
  body{margin:0;background:transparent} .frame{width:240px;height:160px;display:inline-block}
  .cat *{animation:none!important} .cat .leg,.cat .hand{transform-box:fill-box;transform-origin:50% 10%}
  .cat .hand{transform-origin:center} text{font-family:sans-serif}
</style></head><body>${html}</body></html>`);
