// La lettura dei libri dentro il lettore dell'app (ui/books): qui solo il testo. Indice, segnalibri, aspetto e ascolto stanno nell'app,
// che parla con la pagina con «reader» (BookBridge.kt) e la comanda con window.book. Un punto del libro è il capitolo e quanto se n'è
// passato, contato sui caratteri che non sono spazi (books/Letters.kt li conta allo stesso modo: gli spazi devono essere gli stessi).
import texts from './texts.js';

const html = document.documentElement;
const EDGE = 12;
const SPACES = new Set(' \t\n\r\f\u00a0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u200b\u2028\u2029\u202f\u205f\u3000\ufeff');
// senza l'app (l'anteprima sul PC) si legge e basta
const reader = window.reader ?? {start: () => '{}', place() {}, tapped() {}};

let root, book, width = 0, here = null, moving = 0, queued = false, returnTo = null, back, touched = 0, marked = null;

const frame = () => new Promise(resolve => {
  const timer = setTimeout(resolve, 100);
  requestAnimationFrame(() => setTimeout(() => {
    clearTimeout(timer);
    resolve();
  }));
});

export async function ready(where) {
  root = where;
  book = await fetch('res/book.json').then(r => r.json());
  // il punto lasciato dalla pagina di prima (book.places), da portare nel segno unico dell'app
  let legacy = '';
  try {
    legacy = JSON.stringify(JSON.parse(localStorage.getItem('book.places'))?.[book.id] ?? '');
  } catch { /* senza memoria non c'è niente da portare */ }
  const start = JSON.parse(reader.start(legacy) || '{}');
  look(start.size ?? 18, start.theme ?? 'light');
  back = Object.assign(document.createElement('button'), {type: 'button', className: 'back', textContent: texts.back, hidden: true, onclick: goBack});
  back.setAttribute('aria-label', texts.backLabel);
  document.body.append(back);
  if (start.part !== undefined) await go(start.part, start.at ?? 0);
  else report();

  width = innerWidth;
  addEventListener('scroll', later, {passive: true});
  addEventListener('resize', turned);
  for (const type of ['touchstart', 'wheel']) addEventListener(type, () => touched = performance.now(), {passive: true});
  root.addEventListener('click', clicked);
  window.book = {go, goId, look, mark};
}

// ---------------------------------------------------------------- aspetto

/** Grandezza in pixel e colori: light, dark, sepia, black. */
function look(size, theme) {
  const place = here;
  html.dataset.theme = theme;
  html.style.setProperty('--size', `${size}px`);
  // quanto sarà alto un capitolo non ancora disegnato, perché la barra di scorrimento non salti
  const line = root.clientWidth / (size * 0.5);
  [...root.children].forEach((section, i) => {
    section.style.containIntrinsicSize = `auto ${Math.round(200 + (book.sizes[i] ?? 0) / line * size * 1.6)}px`;
  });
  if (place && !moving) go(place.part, place.at);
}

// ---------------------------------------------------------------- lettere

const counted = new WeakMap();

/** I nodi di testo di un capitolo e quante lettere ci sono prima di ognuno. */
function letters(section) {
  let known = counted.get(section);
  if (known && (!known.nodes.length || known.nodes[0].isConnected)) return known;
  const nodes = [], starts = [];
  let total = 0;
  const walk = document.createTreeWalker(section, NodeFilter.SHOW_TEXT);
  for (let n = walk.nextNode(); n; n = walk.nextNode()) {
    const k = count(n.data, n.data.length);
    if (!k) continue;
    nodes.push(n);
    starts.push(total);
    total += k;
  }
  known = {nodes, starts, total};
  // un capitolo non ancora disegnato non si ricorda
  if (section.childElementCount) counted.set(section, known);
  return known;
}

function count(text, end) {
  let k = 0;
  for (let i = 0; i < end; i++) if (!SPACES.has(text[i])) k++;
  return k;
}

/** La lettera [letter] del capitolo: il nodo e il carattere. */
function point(section, letter) {
  const {nodes, starts} = letters(section);
  if (!nodes.length) return null;
  let low = 0, high = nodes.length - 1;
  while (low < high) {
    const middle = low + high + 1 >> 1;
    if (starts[middle] <= letter) low = middle;
    else high = middle - 1;
  }
  const node = nodes[low];
  let left = letter - starts[low];
  for (let i = 0; i < node.data.length; i++) if (!SPACES.has(node.data[i]) && left-- === 0) return {node, offset: i};
  return {node, offset: node.data.length};
}

function letterOf(section, node, offset) {
  const {nodes, starts} = letters(section);
  const i = nodes.indexOf(node);
  if (i >= 0) return starts[i] + count(node.data, offset);
  // fra due nodi: il primo dopo
  const after = nodes.findIndex(n => node.compareDocumentPosition(n) & Node.DOCUMENT_POSITION_FOLLOWING);
  return after < 0 ? Math.max(0, letters(section).total - 1) : starts[after];
}

const rectOf = (node, from, to) => {
  const range = document.createRange();
  range.setStart(node, from);
  range.setEnd(node, to);
  return range.getBoundingClientRect();
};

/** La prima lettera che si vede sotto la riga [y]. */
function letterBelow(section, y) {
  const {nodes, starts, total} = letters(section);
  if (!nodes.length) return 0;
  let low = 0, high = nodes.length - 1;
  while (low < high) {
    const middle = low + high >> 1;
    if (rectOf(nodes[middle], 0, nodes[middle].data.length).bottom > y) high = middle;
    else low = middle + 1;
  }
  const node = nodes[low];
  let a = 0, b = node.data.length;
  while (a < b) {
    const middle = a + b >> 1;
    if (rectOf(node, middle, middle + 1).bottom > y) b = middle;
    else a = middle + 1;
  }
  return Math.min(total - 1, starts[low] + count(node.data, a));
}

// ---------------------------------------------------------------- dove si è

function firstBelow(items, y) {
  let low = 0, high = items.length - 1;
  while (low < high) {
    const middle = low + high >> 1;
    if (items[middle].getBoundingClientRect().bottom > y) high = middle;
    else low = middle + 1;
  }
  return low;
}

function current() {
  const part = firstBelow(root.children, EDGE);
  const section = root.children[part];
  if (!section) return null;
  const {total} = letters(section);
  if (!total) return {part, at: 0, letter: 0, total: 0};
  const letter = innerHeight + scrollY >= html.scrollHeight - 4 && part === root.children.length - 1 ? total - 1 : letterBelow(section, EDGE);
  return {part, letter, total, at: (letter + 0.5) / total};
}

function later() {
  if (queued) return;
  queued = true;
  requestAnimationFrame(() => {
    queued = false;
    if (!moving) report();
  });
}

let reporting;

function report() {
  here = current();
  clearTimeout(reporting);
  reporting = setTimeout(() => {
    if (!here || moving) return;
    const section = root.children[here.part];
    const {total} = letters(section);
    // quello che si vede del capitolo, per i segnalibri, e il testo da cui si comincia
    const bottom = section.getBoundingClientRect().bottom < innerHeight ? total - 1 : letterBelow(section, innerHeight - 4);
    const at = point(section, here.letter);
    const text = at ? (at.node.data.slice(at.offset) + ' ' + (letters(section).nodes[letters(section).nodes.indexOf(at.node) + 1]?.data ?? '')).replace(/\s+/g, ' ').trim().slice(0, 120) : '';
    // in fondo al libro la cima della pagina non arriva alle ultime righe: si è alla fine, e il libro è finito
    const last = root.children[root.children.length - 1];
    if (scrollY + innerHeight >= document.documentElement.scrollHeight - 2 && last.getBoundingClientRect().bottom <= innerHeight + 2) {
      const end = letters(last).total;
      if (end) return reader.place(root.children.length - 1, end - 1, end, 1, text);
    }
    reader.place(here.part, here.letter, total, total ? (bottom + 0.5) / total : 0, text);
  }, 250);
}

// girando il telefono si resta sulla stessa riga
async function turned() {
  if (innerWidth === width) return;
  width = innerWidth;
  if (here) await go(here.part, here.at);
  if (marked) mark(...marked);
}

// ---------------------------------------------------------------- spostarsi

/** Porta in cima il punto [at] (da 0 a 1) del capitolo [part]. */
async function go(part, at) {
  await reach(part, section => {
    const {total} = letters(section);
    const spot = total ? point(section, Math.min(total - 1, Math.floor(at * total))) : null;
    return spot ? rectOf(spot.node, spot.offset, Math.min(spot.node.data.length, spot.offset + 1)).top : section.getBoundingClientRect().top;
  });
}

async function goId(part, id) {
  await reach(part, section => {
    const target = document.getElementById(id);
    // un segnaposto vuoto o nascosto non ha posto: vale quello del capitolo
    return (target?.getClientRects().length ? target : section).getBoundingClientRect().top;
  });
}

async function reach(part, top) {
  const section = root.children[part];
  if (!section) return;
  const mine = moving = performance.now();
  section.scrollIntoView();
  // un capitolo lungo su un telefono lento può metterci qualche secondo
  for (const end = performance.now() + 15000; !section.childElementCount && moving === mine && performance.now() < end;) await frame();
  // mentre si disegna quello che c'è attorno le altezze cambiano: si corregge finché sta fermo
  for (let i = 0; i < 8 && moving === mine; i++) {
    const shift = top(section) - EDGE;
    if (i > 1 && Math.abs(shift) < 1) break;
    scrollBy(0, shift);
    await frame();
  }
  if (moving !== mine) return;
  moving = 0;
  report();
}

function clicked(e) {
  const link = e.target.closest('a[data-part]');
  if (link) {
    e.preventDefault();
    returnTo = here;
    back.hidden = false;
    goId(+link.dataset.part, link.getAttribute('href').slice(1));
    return;
  }
  if (e.target.closest('a[href]') || !getSelection().isCollapsed) return;
  // una frase toccata: l'app decide se ripartire da lì
  const caret = document.caretRangeFromPoint?.(e.clientX, e.clientY);
  const section = caret && e.target.closest('.part');
  if (!section || caret.startContainer.nodeType !== Node.TEXT_NODE) return;
  reader.tapped(+section.dataset.index, letterOf(section, caret.startContainer, caret.startOffset), letters(section).total);
}

function goBack() {
  back.hidden = true;
  if (returnTo) go(returnTo.part, returnTo.at);
  returnTo = null;
}

// ---------------------------------------------------------------- quello che si sente

const highlights = globalThis.CSS?.highlights;

function rangeOf(section, from, to) {
  const a = point(section, from), b = point(section, to);
  if (!a || !b) return null;
  const range = document.createRange();
  range.setStart(a.node, a.offset);
  range.setEnd(b.node, Math.min(b.node.data.length, b.offset + 1));
  return range;
}

/**
 * Segna la frase (lettere da [from] a [to]) e la parola ([wordFrom]…[wordTo]) che si sentono nel capitolo [part]; -1 per niente.
 * Con [follow] le porta in vista, se chi legge non sta scorrendo da sé.
 */
async function mark(part, from, to, wordFrom = -1, wordTo = -1, follow = false) {
  marked = part < 0 ? null : [part, from, to, wordFrom, wordTo, false];
  if (!highlights) return;
  highlights.delete('book-sentence');
  highlights.delete('book-word');
  const section = root.children[part];
  if (!section || from < 0) return;
  if (!section.childElementCount) {
    if (!follow) return;
    await reach(part, s => s.getBoundingClientRect().top);
    if (!section.childElementCount) return;
  }
  const sentence = rangeOf(section, from, to);
  if (!sentence) return;
  highlights.set('book-sentence', new Highlight(sentence));
  const word = wordFrom >= 0 ? rangeOf(section, wordFrom, wordTo) : null;
  if (word) highlights.set('book-word', new Highlight(word));
  if (!follow || moving || performance.now() - touched < 5000) return;
  const box = (word ?? sentence).getBoundingClientRect();
  if (box.top < EDGE || box.bottom > innerHeight * 0.85) scrollBy({top: box.top - innerHeight * 0.3, behavior: 'smooth'});
}
