// The parts of the page that work: the shopping list, the cats and the looks.
const $$ = (sel, from = document) => [...from.querySelectorAll(sel)];
const still = matchMedia('(prefers-reduced-motion: reduce)');
const pick = (xs) => xs[Math.floor(Math.random() * xs.length)];
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/* ---- The cats ---- */
// Where each pose is in img/cats.webp: its columns, how long each shows, and
// its row (none: the row of the outfit the cat is wearing).
const POSES = {
  haku: { sit: [[0]], bongo: [[1, 2], 140], loaf: [[0], 0, 9] },
  milo: { sit: [[3]], loaf: [[4]], run: [[1, 2, 3, 4], 80, 9] },
};
const OUTFITS = [
  ['', 'Just fur'], ['bowtie', 'Plum bow tie'], ['bandana', 'Red bandana'], ['bell', 'Bell collar'], ['flowers', 'Flower crown'],
  ['beret', 'Beret'], ['glasses', 'Reading glasses'], ['scarf', 'Winter scarf'], ['crown', 'Tiny crown'],
];
const SAYS = {
  haku: ['prrt.', '...more.', '*slow blink*', 'bong bong', 'acceptable.', '...again.'],
  milo: ['purrrrr!', 'again! again!', 'mrrp ♥', '*headbutt*', 'best day ever'],
};

const outfitOf = (cat) => Math.max(0, OUTFITS.findIndex(([id]) => id === cat.dataset.fit));

function pose(cat, name) {
  clearInterval(cat.timer);
  const [cols, ms, row = outfitOf(cat)] = POSES[cat.dataset.cat][name];
  let i = 0;
  cat.style.setProperty('--row', row);
  cat.style.setProperty('--col', cols[0]);
  if (ms && !still.matches) cat.timer = setInterval(() => cat.style.setProperty('--col', cols[++i % cols.length]), ms);
}

function say(cat, text, ms = 1600) {
  cat.querySelector('.bubble')?.remove();
  const b = Object.assign(document.createElement('span'), { className: 'bubble', textContent: text });
  b.setAttribute('aria-hidden', 'true');
  cat.append(b);
  setTimeout(() => b.remove(), ms);
}

for (const cat of $$('.cat')) {
  const { cat: name, pose: rest } = cat.dataset;
  cat.addEventListener('click', () => {
    clearTimeout(cat.back);
    pose(cat, name === 'haku' ? 'bongo' : 'loaf');
    say(cat, pick(SAYS[name]));
    cat.back = setTimeout(() => pose(cat, rest), 1600);
  });
}

for (const seat of $$('.seat')) {
  const cat = seat.querySelector('.cat');
  for (const b of $$('[data-turn]', seat)) {
    b.addEventListener('click', () => {
      const [id, name] = OUTFITS[(outfitOf(cat) + Number(b.dataset.turn) + OUTFITS.length) % OUTFITS.length];
      cat.dataset.fit = id;
      cat.style.setProperty('--row', outfitOf(cat));
      seat.querySelector('output').textContent = name;
    });
  }
}

// When the page opens, Milo runs along the top of the door and sits down by Haku.
const [milo, haku] = $$('.ledge .cat');
if (!still.matches) {
  (async () => {
    milo.style.transition = 'none';
    milo.style.translate = `${-Math.min(innerWidth * 0.45, 640)}px 0`;
    await wait(700);
    milo.style.transition = '';
    milo.style.translate = '0 0';
    pose(milo, 'run');
    await wait(1500);
    pose(milo, 'sit');
  })();
}

/* ---- The shopping list ---- */
// A small part of what the app does: "2 l milk" becomes an amount and a name, under its aisle.
const UNITS = new Set(('g kg mg ml l litre litres liter liters dl cl oz lb lbs cup cups tbsp tsp pinch handful clove cloves can cans tin tins ' +
  'jar jars pack packs bunch slice slices piece pieces bottle bottles bag bags').split(' '));
const AISLES = {
  'Fruit & veg': 'apple banana orange lemon lime grape berry strawberry raspberry blueberry pear peach mango pineapple melon kiwi avocado tomato potato onion garlic ginger carrot celery cucumber courgette aubergine pepper chilli broccoli cauliflower cabbage kale spinach lettuce salad leek pea bean mushroom corn pumpkin beetroot herb basil parsley coriander mint fennel fruit veg vegetable',
  Bakery: 'bread loaf baguette roll bun bagel croissant pitta wrap tortilla naan muffin brioche sourdough cake',
  'Dairy & eggs': 'milk cream butter cheese yoghurt yogurt egg mozzarella parmesan cheddar feta ricotta halloumi',
  'Meat & fish': 'chicken beef pork lamb mince sausage bacon ham turkey salami fish salmon tuna cod prawn tofu',
  Cupboard: 'pasta spaghetti penne rice noodle flour sugar salt oil vinegar sauce stock lentil chickpea soup cereal oat honey jam nut spice cumin mustard ketchup',
  Frozen: 'frozen ice',
  'Snacks & sweets': 'crisp chocolate sweet popcorn snack cookie biscuit',
  Drinks: 'water juice coffee tea beer wine lemonade cola',
  Household: 'toilet paper towel foil bin detergent sponge battery bulb candle litter',
  'Personal care': 'shampoo soap toothpaste toothbrush deodorant tissue plaster',
  Other: '',
};
const aisleOf = new Map(Object.entries(AISLES).flatMap(([aisle, words]) => words.split(' ').filter(Boolean).map((w) => [w, aisle])));

function singular(w) {
  if (w.length <= 3 || w.endsWith('ss')) return w;
  if (w.endsWith('ies')) return w.slice(0, -3) + 'y';
  if (w.endsWith('oes') || w.endsWith('ches') || w.endsWith('shes')) return w.slice(0, -2);
  return w.endsWith('s') ? w.slice(0, -1) : w;
}

function read(line) {
  const words = line.trim().split(/\s+/);
  const amount = [];
  if (/^[\d.,/½¼¾]+$/.test(words[0]) && words.length > 1) {
    amount.push(words.shift());
    if (words.length > 1 && UNITS.has(words[0].toLowerCase())) amount.push(words.shift());
  } else {
    const joined = /^[\d.,]+([a-z]+)$/i.exec(words[0]); // "500g"
    if (joined && words.length > 1 && UNITS.has(joined[1].toLowerCase())) amount.push(words.shift());
  }
  if (amount.length && words.length > 1 && words[0].toLowerCase() === 'of') words.shift();
  const name = words.join(' ');
  const known = words.map((w) => aisleOf.get(singular(w.toLowerCase()))).filter(Boolean);
  return { amount: amount.join(' '), name, aisle: known.at(-1) ?? 'Other' };
}

const aisles = document.getElementById('aisles');
const order = Object.keys(AISLES);

function add({ amount, name, aisle }) {
  let head = $$('h3', aisles).find((h) => h.textContent === aisle);
  if (!head) {
    head = Object.assign(document.createElement('h3'), { textContent: aisle });
    const next = $$('h3', aisles).find((h) => order.indexOf(h.textContent) > order.indexOf(aisle));
    aisles.insertBefore(head, next ?? null);
  }
  const row = Object.assign(document.createElement('label'), { className: 'item new' });
  const text = document.createElement('span');
  if (amount) text.append(Object.assign(document.createElement('i'), { textContent: amount }), ' ');
  text.append(name);
  row.append(Object.assign(document.createElement('input'), { type: 'checkbox' }), text);
  let last = head;
  while (last.nextElementSibling?.matches('.item')) last = last.nextElementSibling;
  last.after(row);
  aisles.scrollTo({ top: row.offsetTop - aisles.offsetTop - 60 });
}

document.getElementById('add').addEventListener('submit', (e) => {
  e.preventDefault();
  const box = document.getElementById('thing');
  if (box.value.trim()) add(read(box.value));
  box.value = '';
  box.focus();
});

document.getElementById('demo').addEventListener('change', (e) => {
  if (e.target.type !== 'checkbox' || !e.target.checked) return;
  const left = $$('#demo [type=checkbox]:not(:checked)').length;
  say(left ? pick([milo, haku]) : milo, left ? '+2 points' : 'all done! home time?', left ? 1300 : 3000);
});

/* ---- The looks ---- */
const look = document.getElementById('look');
for (const b of $$('[data-look]')) {
  b.addEventListener('click', () => {
    for (const o of $$('[data-look]')) o.setAttribute('aria-pressed', o === b);
    look.src = `img/look-${b.dataset.look}.webp`;
    look.alt = `A shopping list in the web app, in the ${b.textContent} look`;
  });
}
