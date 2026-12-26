// La lettura dei libri dentro il lettore dell'app (ui/books): qui solo il testo. Indice, segnalibri, aspetto e ascolto stanno nell'app,
// che parla con la pagina con «reader» (BookBridge.kt) e la comanda con window.book. Un punto del libro è il capitolo e quanto se n'è
// passato, contato sui caratteri che non sono spazi (letters.js; books/Letters.kt li conta allo stesso modo).
import {lettersOf, paint, rectOf} from './letters.js';
import texts from './texts.js';

const html = document.documentElement;
const EDGE = 12;
const {letters, point, letterOf, letterBelow, rangeOf} = lettersOf();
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

/**
 * Segna la frase (lettere da [from] a [to]) e la parola ([wordFrom]…[wordTo]) che si sentono nel capitolo [part]; -1 per niente.
 * Con [follow] le porta in vista, se chi legge non sta scorrendo da sé.
 */
async function mark(part, from, to, wordFrom = -1, wordTo = -1, follow = false) {
  marked = part < 0 ? null : [part, from, to, wordFrom, wordTo, false];
  paint('book', null, null);
  const section = root.children[part];
  if (!section || from < 0) return;
  if (!section.childElementCount) {
    if (!follow) return;
    await reach(part, s => s.getBoundingClientRect().top);
    if (!section.childElementCount) return;
  }
  const sentence = rangeOf(section, from, to);
  if (!sentence) return;
  const word = wordFrom >= 0 ? rangeOf(section, wordFrom, wordTo) : null;
  paint('book', sentence, word);
  if (!follow || moving || performance.now() - touched < 5000) return;
  const box = (word ?? sentence).getBoundingClientRect();
  if (box.top < EDGE || box.bottom > innerHeight * 0.85) scrollBy({top: box.top - innerHeight * 0.3, behavior: 'smooth'});
}
