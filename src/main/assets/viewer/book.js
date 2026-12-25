// La lettura dei libri: aspetto del testo, indice, avanzamento e punto dove si era arrivati. L'indice, le lunghezze dei capitoli e
// l'identificativo del libro stanno in res/book.json (Book.kt). Un capitolo può non essere ancora nella pagina: chi ci va lo aspetta.
import texts from './texts.js';

const html = document.documentElement;
const EDGE = 12;
const SIZES = [14, 15, 16, 17, 18, 20, 22, 24, 27, 30, 34];
const CHOICES = [
  ['face', texts.face, [['serif', texts.faceSerif], ['sans', texts.faceSans]]],
  ['leading', texts.leading, [['1.4', texts.leadingNarrow], ['1.6', texts.leadingMedium], ['1.9', texts.leadingWide]]],
  ['margin', texts.margins, [['12px', texts.marginsNarrow], ['22px', texts.marginsMedium], ['38px', texts.marginsWide]]],
  ['theme', texts.theme, [['light', texts.themeLight], ['sepia', texts.themeSepia], ['dark', texts.themeDark]]],
];
const look = {size: 18, face: 'serif', leading: '1.6', margin: '22px', theme: 'light'};
const MAX_BOOKS = 300;

let root, host, book, total, before, bar, contents, settings;
let here = {part: 0, block: 0, at: 0}, moving = 0, queued = false, width = 0, returnTo = null, saving;

// senza memoria (una finestra privata) si legge lo stesso
const recall = key => {
  try {
    return JSON.parse(localStorage.getItem(key));
  } catch {
    return null;
  }
};
const keep = (key, value) => {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch { /* vedi sopra */ }
};
const frame = () => new Promise(resolve => {
  const timer = setTimeout(resolve, 100);
  requestAnimationFrame(() => setTimeout(() => {
    clearTimeout(timer);
    resolve();
  }));
});
const make = (tag, props = {}, ...inside) => {
  const e = Object.assign(document.createElement(tag), props);
  e.append(...inside);
  return e;
};
const button = (text, label, onclick, className = '') => {
  const e = make('button', {type: 'button', textContent: text, className, onclick});
  if (label) e.setAttribute('aria-label', label);
  return e;
};

export async function ready(where, info, app) {
  [root, host] = [where, app];
  book = await fetch('res/book.json').then(r => r.json());
  before = [0];
  for (const size of book.sizes) before.push(before.at(-1) + size);
  total = before.at(-1);

  const saved = recall('book.look');
  if (saved) for (const key in look) if (typeof saved[key] === typeof look[key]) look[key] = saved[key];
  apply();
  buildBar();
  const last = recall('book.places')?.[book.id];
  if (last) await go(last);
  update();

  width = innerWidth;
  addEventListener('scroll', later, {passive: true});
  addEventListener('resize', turned);
  addEventListener('pagehide', remember);
  document.addEventListener('visibilitychange', remember);
  root.addEventListener('click', followLink);
}

// ---------------------------------------------------------------- aspetto

function apply() {
  look.size = SIZES.includes(look.size) ? look.size : 18;
  for (const [key, , values] of CHOICES) if (!values.some(([v]) => v === look[key])) look[key] = values[0][0];
  html.dataset.theme = look.theme;
  html.dataset.face = look.face;
  html.style.setProperty('--size', `${look.size}px`);
  html.style.setProperty('--leading', look.leading);
  html.style.setProperty('--margin', look.margin);
  // quanto sarà alto un capitolo non ancora disegnato, perché la barra di scorrimento non salti
  const line = root.clientWidth / (look.size * 0.5);
  [...root.children].forEach((section, i) => {
    section.style.containIntrinsicSize = `auto ${Math.round(200 + (book.sizes[i] ?? 0) / line * look.size * look.leading)}px`;
  });
}

async function change(key, value) {
  const place = here;
  look[key] = value;
  apply();
  keep('book.look', look);
  showSettings();
  await go(place);
}

// ---------------------------------------------------------------- dove si è

const leaves = new WeakMap();

/** I capoversi di un capitolo, in ordine: il punto di lettura si ricorda con quelli, che non cambiano con la grandezza del testo. */
function blocks(section) {
  let known = leaves.get(section);
  if (!known || !known.length || !known[0].isConnected) {
    const all = [...section.querySelectorAll('p, h1, h2, h3, h4, h5, h6, li, dt, dd, pre, tr, img, hr')];
    // fuori quelli che ne contengono altri: il primo dentro viene subito dopo
    known = all.filter((e, i) => !(all[i + 1] && e.contains(all[i + 1])));
    leaves.set(section, known);
  }
  return known;
}

function firstBelow(items) {
  let low = 0, high = items.length - 1;
  while (low < high) {
    const middle = low + high >> 1;
    if (items[middle].getBoundingClientRect().bottom > EDGE) high = middle;
    else low = middle + 1;
  }
  return low;
}

const inside = (box, y) => box.height ? Math.min(1, Math.max(0, (y - box.top) / box.height)) : 0;

function current() {
  const part = firstBelow(root.children);
  const section = root.children[part];
  if (!section) return here;
  const all = blocks(section);
  const block = all.length ? firstBelow(all) : 0;
  return {part, block, at: all.length ? inside(all[block].getBoundingClientRect(), EDGE) : 0};
}

/** La riga dell'indice in cui si sta leggendo; un capitolo del file può contenerne tante. */
function entry() {
  let now = -1;
  for (const [i, c] of book.contents.entries()) {
    if (c.part > here.part) continue;
    if (c.part === here.part && document.getElementById(c.id)?.getBoundingClientRect().top > innerHeight / 3) break;
    now = i;
  }
  return now;
}

function progress() {
  if (innerHeight + scrollY >= html.scrollHeight - 4) return 1;
  const section = root.children[here.part];
  return section ? (before[here.part] + inside(section.getBoundingClientRect(), EDGE) * (book.sizes[here.part] ?? 0)) / total : 0;
}

function later() {
  if (queued) return;
  queued = true;
  requestAnimationFrame(() => {
    queued = false;
    if (!moving) update();
  });
}

function update() {
  here = current();
  bar.where.textContent = book.contents[entry()]?.title ?? '';
  bar.percent.textContent = (Math.floor(progress() * 100) / 100).toLocaleString(texts.language, {style: 'percent'});
  clearTimeout(saving);
  saving = setTimeout(remember, 500);
}

function remember() {
  if (moving) return;
  const places = recall('book.places') ?? {};
  delete places[book.id];
  places[book.id] = here;
  // si dimenticano i libri aperti meno di recente
  const names = Object.keys(places);
  for (const name of names.slice(0, Math.max(0, names.length - MAX_BOOKS))) delete places[name];
  keep('book.places', places);
}

// girando il telefono si resta sulla stessa riga
async function turned() {
  if (innerWidth === width) return;
  width = innerWidth;
  const place = here;
  apply();
  await go(place);
}

// ---------------------------------------------------------------- spostarsi

/** Porta in cima il punto [place]: un capoverso, o l'elemento con l'id dato. */
async function go(place) {
  const section = root.children[place.part];
  if (!section) return;
  const mine = moving = performance.now();
  section.scrollIntoView();
  // un capitolo lungo su un telefono lento può metterci qualche secondo
  for (const end = performance.now() + 15000; !section.childElementCount && moving === mine && performance.now() < end;) await frame();
  // mentre si disegna quello che c'è attorno le altezze cambiano: si corregge finché sta fermo
  for (let i = 0; i < 8 && moving === mine; i++) {
    const shift = aim(section, place) - EDGE;
    if (i > 1 && Math.abs(shift) < 1) break;
    scrollBy(0, shift);
    await frame();
  }
  if (moving !== mine) return;
  moving = 0;
  update();
}

function aim(section, place) {
  const target = place.id ? document.getElementById(place.id) : blocks(section)[place.block];
  // un segnaposto vuoto o nascosto non ha posto: vale quello del capitolo
  const box = (target?.getClientRects().length ? target : section).getBoundingClientRect();
  return place.id || !target ? box.top : box.top + box.height * place.at;
}

function followLink(e) {
  const link = e.target.closest('a[data-part]');
  if (!link) return;
  e.preventDefault();
  returnTo = here;
  bar.back.hidden = false;
  go({part: +link.dataset.part, id: link.getAttribute('href').slice(1)});
}

function goBack() {
  bar.back.hidden = true;
  if (returnTo) go(returnTo);
  returnTo = null;
}

// ---------------------------------------------------------------- barra e pannelli

function buildBar() {
  const where = make('span', {className: 'where'});
  const percent = make('span', {className: 'percent'});
  const index = button('☰', texts.contents, () => showContents());
  index.hidden = !book.contents.length;
  const back = button(texts.back, texts.backLabel, goBack, 'back');
  back.hidden = true;
  const element = make('div', {id: 'reading'}, index, back, where, percent, button('Aa', texts.look, () => showSettings(settings.hidden)));
  bar = {where, percent, back};
  contents = make('div', {className: 'panel contents', hidden: true});
  settings = make('div', {className: 'panel settings', hidden: true});
  // un tocco qui non deve anche nascondere le barre dell'app
  for (const e of [element, contents, settings]) e.addEventListener('click', x => x.stopPropagation());
  document.body.append(element, contents, settings);
  // toccando il testo il pannello si chiude e basta
  root.addEventListener('click', e => {
    if (settings.hidden) return;
    e.stopPropagation();
    e.preventDefault();
    closePanel();
  }, true);
}

/** Uno solo per volta; l'app deve sapere se ce n'è uno aperto, per il tasto Indietro. */
function openPanel(panel) {
  for (const each of [contents, settings]) each.hidden = each !== panel;
  host.panel?.(!!panel);
}

export const closePanel = () => openPanel(null);

function showContents() {
  const now = entry();
  const list = make('ol', {}, ...book.contents.map((c, i) => {
    const row = button(c.title, '', () => {
      closePanel();
      go(c);
    });
    row.style.setProperty('--level', Math.min(c.level, 5));
    if (i === now) row.setAttribute('aria-current', 'true');
    return make('li', {}, row);
  }));
  contents.replaceChildren(make('header', {}, texts.contents, button('✕', texts.closeContents, closePanel)), list);
  openPanel(contents);
  list.querySelector('[aria-current]')?.scrollIntoView({block: 'center'});
}

function showSettings(shown = true) {
  openPanel(shown ? settings : null);
  if (!shown) return;
  const step = SIZES.indexOf(look.size);
  const row = (name, ...inside) => make('div', {className: 'row'}, name, make('div', {}, ...inside));
  const resize = (text, label, to) => Object.assign(button(text, label, () => change('size', to)), {disabled: to === undefined});
  settings.replaceChildren(
    row(texts.size, resize('A−', texts.smaller, SIZES[step - 1]), make('span', {className: 'size'}, `${look.size}`), resize('A+', texts.larger, SIZES[step + 1])),
    ...CHOICES.map(([key, name, values]) => row(name, ...values.map(([value, text]) => {
      const b = button(text, '', () => change(key, value));
      b.setAttribute('aria-pressed', look[key] === value);
      return b;
    }))));
}
