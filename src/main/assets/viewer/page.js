// La pagina che mostra un file. Il contenuto lo dà PageServer.kt (open, part/N, res/nome, sheet, window, find, goto, locate, search); l'app dà i
// comandi con «viewer» e riceve le notizie con «host». Qui sta solo quello che vale per ogni formato: il resto è in <stile>.css e <stile>.js.
import {fitForeign} from './foreign.js';
import texts from './texts.js';

const root = document.getElementById('root');
const html = document.documentElement;
html.lang = texts.language;
const host = window.host ?? {opened: console.log, hits: console.log, tap() {}, attachment: console.log, drawn() {}};
let info, format;

const showZoomed = width => document.querySelector('meta[name=viewport]').content = width ? `width=${Math.round(width)}` : 'width=device-width';
const frame = () => new Promise(resolve => requestAnimationFrame(() => setTimeout(resolve)));
const text = path => fetch(path).then(async r => {
  // una parte che non si riesce a leggere arriva come {error}, già nella lingua dell’app
  if (r.headers.get('content-type')?.includes('json')) throw Object.assign(new Error((await r.json()).error), {shown: true});
  return r.text();
});
const json = (path, query = {}) => fetch(`${path}?${new URLSearchParams(query)}`).then(r => r.json());

async function start() {
  info = await json('open');
  const read = performance.now();
  if (!info.error) {
    html.className = `${info.layout} ${info.style}`;
    await style(info.style);
    if (info.script) format = await import(`./${info.style}.js`);
    const warnings = document.getElementById('warnings');
    warnings.textContent = info.warnings.join('\n');
    warnings.hidden = info.warnings.length === 0;
    const kept = host.begin?.(info.layout, info.ownReading);
    await {flow: openFlow, paper: openPaper, slides: openSlides, sheet: openSheet, canvas: openFlow}[info.layout]();
    await format?.ready?.(root, info, host);
    await frame();
    if (kept) await restore(JSON.parse(kept));
    watchPlace();
  }
  console.log(`lettura ${Math.round(read)} ms, pagina ${Math.round(performance.now() - read)} ms`);
  host.opened(JSON.stringify(info));
}

const style = name => new Promise(resolve => {
  const link = document.head.appendChild(document.createElement('link'));
  link.rel = 'stylesheet';
  link.onload = link.onerror = resolve;
  link.href = `${name}.css`;
});

// ---------------------------------------------------------------- testi e pagine

// Un testo in più parti le carica quando si avvicinano; le pagine di un documento servono tutte subito.
async function openFlow() {
  const sections = info.parts.map((_, i) => {
    const section = document.createElement('section');
    section.className = 'part';
    section.dataset.index = i;
    return section;
  });
  root.replaceChildren(...sections);
  if (info.layout === 'flow' && sections.length > 1) return drawNear();
  const parts = await Promise.all(sections.map((_, i) => text(`part/${i}`)));
  parts.forEach((part, i) => fill(sections[i], part));
}

async function openPaper() {
  showZoomed(info.width + 16);
  await openFlow();
}

// ---------------------------------------------------------------- parti e slide che si disegnano quando si avvicinano

const drawn = new WeakMap();   // quanto testo c'è in ogni parte disegnata
let drawing = Promise.resolve();
// i blocchi che il browser dispone solo vicino allo schermo, e quanto erano alti nelle parti svuotate
const blocksOf = part => part.querySelectorAll('.code, .log');
const heights = new WeakMap();

function fill(part, content) {
  part.innerHTML = content;
  // tornano alti com'erano: con l'altezza presunta la parte cambierebbe misura sopra chi legge, e il testo salterebbe
  const old = heights.get(part);
  if (old) blocksOf(part).forEach((block, i) => block.style.containIntrinsicHeight = `auto ${old[i]}px`);
  part.style.minHeight = '';
  drawn.set(part, part.textContent.length);
  full.add(part);
  part.querySelectorAll('iframe[data-foreign]').forEach(foreign => fitForeign(foreign, showZoomed, tapped));
}

const draw = part => drawing = drawing.catch(() => {}).then(async () => {
  if (drawn.has(part)) return;
  let above = null;   // dov'è il suo fondo, se la parte comincia sopra lo schermo e sotto di lei c'è quello che si legge
  try {
    const content = await text(`part/${part.dataset.index}`), box = part.getBoundingClientRect();
    if (box.top < 0 && box.bottom < innerHeight) above = box.bottom;
    fill(part, content);
  } catch (e) {
    // le altre si vedono lo stesso
    const missing = info.layout === 'slides' ? texts.slideFailed : texts.partFailed;
    part.replaceChildren(Object.assign(document.createElement('p'), {className: 'note', textContent: e.shown ? e.message : missing}));
    drawn.set(part, 0);
  }
  // le parti di un testo sono alte più o meno uguali
  if (info.layout === 'flow' && part.offsetHeight > innerHeight) root.style.setProperty('--part', `${Math.min(part.offsetHeight, tallest())}px`);
  // cambiando altezza non deve spostare quello che si legge, e l'ancoraggio del browser non sempre ci pensa
  const shift = above === null ? 0 : part.getBoundingClientRect().bottom - above;
  if (Math.abs(shift) > 1) scrollBy(0, shift);
  if (found.length) paintHits();
  farLater();
  await frame();
});

function drawNear() {
  near = new IntersectionObserver(entries => {
    for (const x of entries) if (x.isIntersecting) {
      near.unobserve(x.target);
      draw(x.target);
    }
  }, {rootMargin: '100% 0px'});
  root.childNodes.forEach(part => near.observe(part));
  if (info.layout === 'flow') addEventListener('scroll', farLater, {passive: true});
  return root.firstChild && draw(root.firstChild);
}

// ---------------------------------------------------------------- le parti lontane si svuotano: scorrendo a lungo la pagina non cresce

const FAR = 6;   // schermi
const full = new Set();   // le parti che hanno il loro testo
let near, sweeping = 0, keeping = false;   // la stampa e la ricerca della WebView le vogliono tutte

/** Il browser non dispone pagine più alte di circa 30 milioni di pixel veri, e le ultime parti non si raggiungerebbero: nei file
 *  lunghissimi i posti vuoti si tengono più bassi. */
const tallest = () => 30e6 / devicePixelRatio / info.parts.length;

function farLater() {
  if (info.layout === 'flow') sweeping ||= setTimeout(sweep, 300);
}

/** Quello che non si può rifare uguale, o che serve anche lontano dallo schermo. La prima parte ha gli interruttori in cima. */
function held(part) {
  const selection = getSelection();
  return part === root.firstChild || !part.getClientRects().length || part.querySelector('details[open]')
    || !selection.isCollapsed && selection.containsNode(part, true)
    || found[current]?.[0] === +part.dataset.index || reader?.keeps(+part.dataset.index);
}

function sweep() {
  sweeping = 0;
  if (keeping || !near) return;
  const far = FAR * innerHeight;
  let emptied = false;
  for (const part of full) {
    const box = part.getBoundingClientRect();
    if (box.bottom > -far && box.top < innerHeight + far || held(part)) continue;
    // resta alta com'era, se ci sta, e torna a disegnarsi quando ci si avvicina
    part.style.minHeight = `${Math.min(box.height, tallest())}px`;
    heights.set(part, Array.from(blocksOf(part), block => block.offsetHeight));
    part.replaceChildren();
    drawn.delete(part);
    full.delete(part);
    near.observe(part);
    emptied = true;
  }
  // i segni tengono in memoria il testo che segnavano
  if (emptied && found.length) paintHits();
}

// ---------------------------------------------------------------- ricerca nei testi lunghi: cerca il lettore, la pagina segna

const MOST_HITS = 10000, MOST_MARKS = 2000;
// [found]: parte, riga, colonna e lunghezza; [perPart] gli stessi col loro numero; [seeking] e [going] dicono qual è l'ultima richiesta
let found = [], perPart = new Map(), current = -1, seeking = 0, going = 0, busy = false;

// negli alberi, nelle pagine impaginate e nei filtri del log cerca la WebView
const textView = () => !root.classList.contains('only') && !['tree', 'page'].includes(root.dataset.view);

async function seek(query) {
  const mine = ++seeking;
  going++;
  found = [];
  perPart = new Map();
  current = -1;
  busy = false;
  paintHits();
  if (!query) return void (keeping = false);
  if (!textView()) return host.browser();
  keeping = false;
  const here = partAt(visualViewport.offsetTop);
  busy = true;
  for (let from = 0; from >= 0;) {
    const step = await json('search', {text: query, from});
    if (mine !== seeking) return;
    if (!step.hits) break;   // il file non si legge più: resta quello trovato
    for (const hit of step.hits.slice(0, MOST_HITS - found.length)) {
      if (!perPart.has(hit[0])) perPart.set(hit[0], []);
      perPart.get(hit[0]).push([found.push(hit) - 1, hit]);
    }
    from = found.length < MOST_HITS ? step.next : -1;
    // il primo risultato dalla parte che si guarda in poi; se dopo non ce n'è, alla fine il primo di tutti
    let jump = current < 0 ? found.findIndex(hit => hit[0] >= here) : -1;
    if (jump < 0 && current < 0 && from < 0 && found.length) jump = 0;
    if (jump >= 0) {
      current = jump;
      await go();
      if (mine !== seeking) return;
    } else if (step.hits.length) paintHits();
    if (from >= 0 && found.length) host.searching(Math.max(current, 0), found.length);
  }
  busy = false;
  host.hits(Math.max(current, 0), found.length);
}

const linesOf = part => part.querySelectorAll(':scope > pre > .l, :scope > .log > .r');

/** I pezzi dei nodi di testo, dentro [line], che fanno il risultato. */
function segments(line, [, , column, length]) {
  const walk = document.createTreeWalker(line, NodeFilter.SHOW_TEXT), pieces = [];
  let at = 0;
  for (let node; at < column + length && (node = walk.nextNode()); at += node.length) {
    if (at + node.length > column) pieces.push([node, Math.max(0, column - at), Math.min(node.length, column + length - at)]);
  }
  return pieces;
}

function between(pieces) {
  const range = document.createRange(), last = pieces.at(-1);
  range.setStart(pieces[0][0], pieces[0][1]);
  range.setEnd(last[0], last[2]);
  return range;
}

/** Segna i risultati delle parti disegnate, quello scelto in un altro colore; dà dov'è quello scelto. */
function paintHits() {
  const native = globalThis.CSS?.highlights;
  if (native) {
    CSS.highlights.delete('find');
    CSS.highlights.delete('find-now');
  } else root.querySelectorAll('mark.find').forEach(m => m.replaceWith(...m.childNodes));
  const others = [];
  let chosen = null, marks = 0;
  for (const part of full) {
    const hits = perPart.get(+part.dataset.index);
    if (!hits) continue;
    const lines = linesOf(part);
    for (const [number, hit] of hits) {
      if (marks >= MOST_MARKS && number !== current) continue;
      const pieces = lines[hit[1]] ? segments(lines[hit[1]], hit) : [];
      if (!pieces.length) continue;
      marks++;
      if (native) {
        if (number === current) chosen = between(pieces);
        else others.push(between(pieces));
        continue;
      }
      // il segno divide i nodi di testo: si mette subito, prima di cercare il risultato dopo
      for (const [node, from, to] of pieces) {
        const range = document.createRange(), mark = document.createElement('mark');
        mark.className = number === current ? 'find now' : 'find';
        range.setStart(node, from);
        range.setEnd(node, to);
        range.surroundContents(mark);
        if (number === current) chosen ??= range;
      }
    }
  }
  if (!native) return chosen;
  if (others.length) CSS.highlights.set('find', new Highlight(...others));
  if (chosen) CSS.highlights.set('find-now', new Highlight(chosen));
  return chosen;
}

/** Disegna la parte del risultato scelto, lo segna e lo porta in vista. */
async function go() {
  const mine = ++going, part = root.children[found[current][0]];
  reader?.leave();
  await draw(part);
  if (mine !== going) return;
  const range = paintHits();
  if (!range) return;
  const element = range.startContainer.parentElement;
  for (let e = element.closest('details'); e; e = e.parentElement.closest('details')) e.open = true;
  // prima la riga, che così il browser dispone; poi il punto, che in una riga lunga può stare lontano dal suo centro
  element.scrollIntoView({block: 'center'});
  for (let i = 0; i < 8; i++) {
    await frame();
    if (mine !== going) return;
    const box = range.getBoundingClientRect(), view = visualViewport;
    // senza a capo automatico la parte scorre di lato
    if (part.scrollWidth > part.clientWidth) {
      const own = part.getBoundingClientRect();
      if (box.left < own.left || box.right > own.right) part.scrollLeft += box.left - own.left - own.width / 5;
    }
    const shift = box.top - view.offsetTop - view.height * 0.4;
    if (i > 1 && Math.abs(shift) < 2) break;
    scrollBy(0, shift);
  }
}

/** Fa disporre una volta anche quello che sta fuori dallo schermo: finché il browser ne stima l'altezza, chi cerca finisce nel punto sbagliato. */
async function measureAll() {
  root.classList.add('whole');
  // le misure vere il browser le ricorda solo dopo aver disegnato un fotogramma
  await frame();
  await frame();
  root.classList.remove('whole');
  await frame();
}

// oltre, la pagina non starebbe nella memoria del telefono
const MOST = 20e6;
let limited = false;   // si è già detto

async function drawAll() {
  keeping = true;
  let left = MOST;
  for (const part of root.querySelectorAll(':scope > [data-index]')) {
    if (!part.getClientRects().length) continue;   // in una vista che adesso non si vede
    if (MOST - left >= format?.most) left = 0;   // un formato può volerne disegnare meno
    if (left <= 0) break;
    await draw(part);
    left -= drawn.get(part);
  }
  const complete = left > 0 && await format?.drawAll?.(left) !== false;
  await measureAll();
  if (complete) return;
  if (limited) return;
  limited = true;
  const warnings = document.getElementById('warnings');
  // nei testi lunghi si cerca comunque in tutto il file
  warnings.textContent = [warnings.textContent, info.searchable && textView() ? texts.longPrint : texts.longFile].filter(Boolean).join('\n');
  warnings.hidden = false;
}

function openSlides() {
  showZoomed(info.width + 16);
  root.replaceChildren(...info.parts.map((title, i) => {
    const slide = document.createElement('section');
    slide.className = 'slide';
    slide.dataset.index = i;
    slide.setAttribute('aria-label', `${i + 1}: ${title}`);
    slide.style.cssText = `width:${info.width}px;height:${info.height}px`;
    return slide;
  }));
  return drawNear();
}

// ---------------------------------------------------------------- fogli: si disegna solo il pezzo che si guarda

let scroll, sizer, sheet = 0, zoom = 1, range = '', queued = false, asked = 0, marked = '';

async function openSheet(index = 0) {
  if (!scroll) {
    // le celle, di qualunque formato sia il foglio, si disegnano allo stesso modo
    if (info.style !== 'excel') await style('excel');
    root.innerHTML = '<div id="elsewhere" hidden></div><div id="scroll" class="sky-xlsx-scroll"><div class="sky-xlsx-sizer"></div></div><div id="cell" hidden></div>';
    scroll = root.querySelector('#scroll');
    sizer = scroll.firstChild;
    scroll.addEventListener('scroll', refresh, {passive: true});
    addEventListener('resize', refresh);
    pinch();
    scroll.addEventListener('click', e => showCell(e.target.closest('td')));
  }
  sheet = index;
  await measureSheet();
  showCell(null);
  marked = '';
  showElsewhere();
  scroll.scrollTo(0, 0);
  await drawWindow();
}

async function measureSheet() {
  const size = await json('sheet', {index: sheet});
  sizer.style.width = `${size.width}px`;
  sizer.style.height = `${size.height}px`;
  range = '';
}

function refresh() {
  if (queued) return;
  queued = true;
  requestAnimationFrame(async () => {
    await drawWindow();
    queued = false;
  });
}

async function drawWindow() {
  const mine = ++asked;
  const view = {left: scroll.scrollLeft / zoom, top: scroll.scrollTop / zoom, width: scroll.clientWidth / zoom, height: scroll.clientHeight / zoom, range};
  const part = await json('window', view);
  if (mine !== asked) return;
  if (part) {
    range = part.range;
    sizer.innerHTML = part.html;
    markCell();
  }
  // mentre si disegnava si è scorso ancora
  if (Math.abs(scroll.scrollTop / zoom - view.top) > view.height / 4 || Math.abs(scroll.scrollLeft / zoom - view.left) > view.width / 4) await drawWindow();
}

function setZoom(next, x, y) {
  next = Math.min(3, Math.max(0.4, next));
  const [left, top] = [(scroll.scrollLeft + x) / zoom, (scroll.scrollTop + y) / zoom];
  zoom = next;
  sizer.style.zoom = zoom;
  scroll.scrollTo(left * zoom - x, top * zoom - y);
  refresh();
}

function pinch() {
  let from = 0, base = 1;
  const span = t => Math.hypot(t[0].clientX - t[1].clientX, t[0].clientY - t[1].clientY);
  scroll.addEventListener('touchstart', e => {
    if (e.touches.length === 2) [from, base] = [span(e.touches), zoom];
  }, {passive: true});
  scroll.addEventListener('touchmove', e => {
    if (e.touches.length !== 2) return;
    e.preventDefault();
    const box = scroll.getBoundingClientRect(), [a, b] = e.touches;
    setZoom(base * span(e.touches) / from, (a.clientX + b.clientX) / 2 - box.left, (a.clientY + b.clientY) / 2 - box.top);
  }, {passive: false});
}

// la cella cercata per nome resta segnata anche quando il pezzo di foglio si ridisegna
function markCell() {
  sizer.querySelector('.sky-xlsx-active')?.classList.remove('sky-xlsx-active');
  const cell = marked && sizer.querySelector(`td[data-at="${CSS.escape(marked)}"]`);
  if (cell) cell.classList.add('sky-xlsx-active');
  return cell || null;
}

async function reveal({left, top, width, height}) {
  const [w, h] = [scroll.clientWidth / zoom, scroll.clientHeight / zoom];
  const [x, y] = [scroll.scrollLeft / zoom, scroll.scrollTop / zoom];
  if (left < x || left + width > x + w - 46 || top < y || top + height > y + h - 22) scroll.scrollTo(Math.max(0, left - w / 3) * zoom, Math.max(0, top - h / 3) * zoom);
  await drawWindow();
}

// le celle sul telefono sono strette: quella toccata si legge intera qui sotto
function showCell(cell) {
  const strip = document.getElementById('cell');
  // mentre si corregge la cella intera sta nel campo dell'app
  if (editing) return strip.hidden = true;
  // la nota di una cella, che col dito non si vedrebbe, sta nel title
  const words = [cell?.textContent, cell?.title].filter(Boolean).join('\n\n');
  strip.hidden = !words;
  if (words) strip.replaceChildren(Object.assign(document.createElement('b'), {textContent: cell.dataset.at}), words);
}

// ---------------------------------------------------------------- nelle altre parti

// per i file divisi in parti: dove altro c'è il testo cercato, man mano che si guarda
let others = {found: [], done: true}, soughtElsewhere = '', finding = 0;

async function searchElsewhere(text) {
  const mine = ++finding;
  soughtElsewhere = text;
  for (;;) {
    const state = await json('elsewhere', {text});
    if (mine !== finding) return;
    others = state;
    showElsewhere();
    if (state.done) return;
    await new Promise(resolve => setTimeout(resolve, 500));
    if (mine !== finding) return;
  }
}

function showElsewhere() {
  const bar = document.getElementById('elsewhere');
  if (!bar) return;
  if (!bar.firstChild) {
    const [before, after = ''] = texts.elsewhere.split('%1$s');
    bar.setAttribute('role', 'region');
    bar.setAttribute('aria-label', before.trim().replace(/[:：]$/, ''));
    for (const [name, words] of [['before', before], ['parts', ''], ['after', after], ['state', '']]) {
      bar.append(Object.assign(document.createElement('span'), {className: name, textContent: words}));
    }
  }
  const [before, list, after, state] = bar.children;
  const rows = others.found.filter(([index]) => index !== sheet);
  // i bottoni che ci sono già restano dove sono: rifarli porterebbe via il fuoco a TalkBack mentre ne arrivano altri
  const old = new Map([...list.children].map(button => [+button.dataset.sheet, button]));
  rows.forEach(([index, count], at) => {
    let button = old.get(index);
    old.delete(index);
    if (!button) {
      button = Object.assign(document.createElement('button'), {type: 'button', onclick: () => openFound(index)});
      button.dataset.sheet = index;
    }
    const words = `${info.parts[index]} (${count})`;
    if (button.textContent !== words) button.textContent = words;
    if (list.children[at] !== button) list.insertBefore(button, list.children[at] ?? null);
  });
  old.forEach(button => button.remove());
  const note = !others.done ? texts.loading : others.failed ? texts.partFailed : '';
  if (state.textContent !== note) state.textContent = note;
  before.hidden = after.hidden = !rows.length;
  bar.hidden = !rows.length && !note;
}

async function openFound(index) {
  await openSheet(index);
  note();
  await window.viewer.find(soughtElsewhere);
}

// ---------------------------------------------------------------- dove si è arrivati

// «anchor» è il pezzo in cima allo schermo: quando il testo cambia larghezza o grandezza si torna lì
let anchor, holding = 0, noting = 0, width = 0, aimed = -1;

function watchPlace() {
  width = html.clientWidth;
  note();
  // anche quello che scorre dentro la pagina, come i fogli
  addEventListener('scroll', noteSoon, {capture: true, passive: true});
  visualViewport.addEventListener('scroll', noteSoon);
  visualViewport.addEventListener('resize', noteSoon);
  addEventListener('resize', () => {
    if (mode) fitMode();
    else if (info.ownReading) width = html.clientWidth;   // al punto di prima ci torna il modulo del formato
    else if (html.clientWidth !== width) hold();
  });
}

function noteSoon() {
  noting ||= setTimeout(note, 150);
}

function note() {
  noting = 0;
  if (holding || mode) return;
  if (info.layout === 'sheet') return host.place?.(sheet, JSON.stringify({sheet, left: scroll.scrollLeft / zoom, top: scroll.scrollTop / zoom, zoom}));
  // girato lo schermo, prima si torna al punto di prima e poi si riprende a segnare
  if (info.layout === 'canvas' || !root.children.length || html.clientWidth !== width) return;
  const view = visualViewport;
  const element = document.elementFromPoint(view.offsetLeft + view.width / 2, view.offsetTop + 8) ?? root;
  anchor = {element, at: inside(element)};
  const part = partAt(view.offsetTop);
  host.place?.(partShown(part), JSON.stringify({part, at: inside(root.children[part]), read: textBefore(root.children[part]),
    left: view.pageLeft, zoom: html.clientWidth / view.width, fluid: html.classList.contains('fluid')}));
}

/** A che punto di [element], da 0 a 1, sta la cima dello schermo. */
function inside(element) {
  const box = element.getBoundingClientRect();
  return box.height ? Math.min(1, (visualViewport.offsetTop - box.top) / box.height) : 0;
}

/** Quanto del testo di [part], da 0 a 1, sta sopra lo schermo: le altezze di quello che non si è ancora disposto sono stimate. */
function textBefore(part) {
  const view = visualViewport, all = part.textContent.length;
  const top = document.caretRangeFromPoint(view.offsetLeft + view.width / 2, view.offsetTop + 8);
  if (!all || !top || !part.contains(top.startContainer) || part.querySelector('iframe')) return undefined;
  const before = document.createRange();
  before.setStart(part, 0);
  before.setEnd(top.startContainer, top.startOffset);
  return before.toString().length / all;
}

/** La parte che si sta guardando, se in cima allo schermo c'è [first]. */
function partShown(first) {
  const view = visualViewport, height = view.offsetTop + view.height;
  // una parte scelta dall'indice, se è corta e sta in fondo, non arriva in cima
  if (aimed >= 0 && root.children[aimed]?.getBoundingClientRect().top < height) return aimed;
  if (view.pageTop + view.height >= html.scrollHeight - 4) return root.children.length - 1;
  const box = root.children[first].getBoundingClientRect();
  return box.bottom - view.offsetTop < Math.min(box.height, view.height) / 2 ? Math.min(first + 1, root.children.length - 1) : first;
}

/** L'ultima parte che comincia prima di [y]. */
function partAt(y) {
  let low = 0, high = root.children.length - 1;
  while (low < high) {
    const middle = low + high + 1 >> 1;
    if (root.children[middle].getBoundingClientRect().top <= y) low = middle;
    else high = middle - 1;
  }
  return low;
}

async function hold(kept = anchor, frames = 12) {
  if (!kept?.element.isConnected) return;
  holding++;
  for (let i = 0; i < frames; i++) {
    await frame();
    const box = kept.element.getBoundingClientRect();
    scrollBy(0, box.top + kept.at * box.height);
  }
  holding--;
  width = html.clientWidth;
  noteSoon();
}

async function restore(place) {
  if (info.layout === 'sheet') {
    if (!(place.sheet < info.parts.length)) return;
    if (place.sheet) await openSheet(place.sheet);
    if (place.zoom !== 1) setZoom(place.zoom, 0, 0);
    scroll.scrollTo(place.left * zoom, place.top * zoom);
    return drawWindow();
  }
  if (place.fluid && info.layout === 'paper') viewer.fluid(true);
  const element = root.children[place.part];
  if (!element) return;
  await viewer.part(place.part);
  await hold({element, at: place.at}, 3);
  if (place.zoom > 1.02) host.zoom?.(place.zoom, place.left, scrollY);
}

// ---------------------------------------------------------------- miniature e presentazione

let mode = '', shown = 0;

/** [name]: «overview» per le miniature, «presenting» per una slide alla volta, vuoto per tornare a scorrerle; [index] è la slide su cui stare. */
async function setMode(name, index) {
  if (name === mode) return;
  holding++;
  if (mode) html.classList.remove(mode);
  if (name) html.classList.add(name);
  mode = name;
  anchor = {element: root.children[index], at: 0};
  aimed = index;
  showZoomed(name ? 0 : info.width + 16);
  select(index);
  await fitMode();
  if (!name) await hold();
  holding--;
  noteSoon();
}

function select(index) {
  root.children[shown]?.classList.remove('current');
  shown = index;
  root.children[shown].classList.add('current');
}

async function fitMode() {
  if (mode === 'overview') {
    // non innerWidth, che conta anche quello che sporge
    const columns = Math.max(2, Math.floor(html.clientWidth / 230));
    html.style.setProperty('--columns', columns);
    html.style.setProperty('--thumb', (html.clientWidth - 12 * (columns + 1)) / columns / info.width);
  } else if (mode) html.style.setProperty('--fit', Math.min(html.clientWidth / info.width, html.clientHeight / info.height));
  await frame();
  if (mode === 'overview') root.children[shown].scrollIntoView({block: 'center'});
  else if (mode) await turn(0);
}

async function turn(by) {
  const next = shown + by;
  if (!root.children[next]) return;
  await draw(root.children[next]);
  // intanto si può essere usciti, o andati avanti ancora
  if (mode !== 'presenting' || next !== shown + by) return;
  select(next);
  host.place?.(next, JSON.stringify({part: next, at: 0, left: 0, zoom: 1}));
  if (root.children[next + 1]) draw(root.children[next + 1]);
}

let touched = 0;
addEventListener('touchstart', e => {
  touched = e.touches[0].clientX;
  if (!mode) aimed = -1;
}, {passive: true});
addEventListener('touchend', e => {
  const by = e.changedTouches[0].clientX - touched;
  if (mode === 'presenting' && Math.abs(by) > 40) turn(by < 0 ? 1 : -1);
}, {passive: true});

// ---------------------------------------------------------------- comandi dell'app

let hits = 0, hit = 0, editing, reading, reader;

window.viewer = {
  async sheet(index) {
    await openSheet(index);
    note();
  },
  fluid(on) {
    html.classList.toggle('fluid', on);
    showZoomed(on ? 0 : info.width + 16);
    format?.ready?.(root, info, host);
    hold();
  },
  /** Porta in vista una parte: un capitolo o una slide. */
  async part(index) {
    aimed = index;
    reader?.leave();
    const part = root.children[index];
    if (part?.dataset.index) await draw(part);
    part?.scrollIntoView();
  },
  // la ricerca della WebView vede solo quello che è disegnato
  async drawAll() {
    if (info.layout !== 'sheet' && info.layout !== 'canvas') await drawAll();
    host.drawn();
  },
  async find(text) {
    if (info.searchable) return seek(text);
    if (info.layout !== 'sheet') return void (keeping &&= !!text);
    hits = await json('find', {text});
    hit = 0;
    // senza aspettarla: intanto si va al primo risultato di qui
    searchElsewhere(text);
    if (hits) return this.step(0);
    await drawWindow();
    host.hits(0, 0);
  },
  async step(by) {
    if (info.searchable) {
      if (!found.length) return;
      current = (current + by + found.length) % found.length;
      await go();
      return busy ? host.searching(current, found.length) : host.hits(current, found.length);
    }
    if (!hits) return;
    hit = (hit + by + hits) % hits;
    await reveal(await json('goto', {hit}));
    host.hits(hit, hits);
  },
  /** Porta in vista una cella da come la scrive una persona: la cella unita, se ci sta dentro. */
  async locate(reference) {
    const box = await json('locate', {reference});
    if (!box?.width || !box.height) return host.missing(!!box && !box.error);
    marked = box.cell;
    await reveal(box);
    // la può disegnare lo scorrimento, un attimo dopo
    for (let i = 0; i < 20 && !markCell(); i++) await frame();
    showCell(markCell());
  },
  mode: setMode,
  /** Da qui in poi un tocco sceglie che cosa correggere: edit.js. */
  edit() {
    editing ??= import('./edit.js').then(module => module.startEditing(root, info, host, {
      text, fill, ready: () => format?.ready?.(root, info, host), sheet: () => sheet, openSheet, measureSheet, drawWindow,
      mark: cell => (marked = cell, markCell()),
    }));
  },
  choose: async id => (await editing)?.choose(id),
  refresh: async () => (await editing)?.refresh(),
  /** Un comando per la lettura ad alta voce sulla pagina: read.js. */
  read(command, ...values) {
    if (command === 'stop') {
      reading?.then(r => r.stop());
      return reading = reader = undefined;
    }
    if (!reading) {
      const mine = reading = import('./read.js').then(module => {
        const started = module.startReading(root, info, host, {draw, frame});
        // intanto si può aver già smesso
        if (reading === mine) reader = started;
        return started;
      });
    }
    reading.then(r => r[command](...values));
  },
  /** Ci si sposta per cercare: la lettura ad alta voce non deve riportare indietro. */
  leave: () => reader?.leave(),
  /** Il testo sta per cambiare grandezza: resta in vista quello che si leggeva. */
  hold: () => hold(),
  /** Il tasto Indietro, quando il modulo del formato ha detto con host.panel che c'è un suo pannello aperto. */
  closePanel: () => format?.closePanel?.(),
};

function tapped(e) {
  if (mode === 'overview') {
    const slide = e.target.closest?.('.slide');
    return slide && host.picked(+slide.dataset.index);
  }
  if (mode === 'presenting') return e.target.closest?.('a') ? undefined : turn(e.clientX < html.clientWidth / 4 ? -1 : 1);
  const attachment = e.target.closest?.('[data-attachment]');
  if (attachment) host.attachment(+attachment.dataset.attachment);
  else if (reader && !e.target.closest?.('a, button, summary, input, select') && reader.tapped(e)) return;
  else if (info && (info.layout === 'flow' || info.layout === 'paper' || info.layout === 'slides') && !e.target.closest?.('a, button, summary, input, select') && getSelection().isCollapsed) host.tap();
}
addEventListener('click', tapped);

start().catch(e => {
  console.error(e);
  host.opened(JSON.stringify({error: e.shown ? e.message : texts.fileFailed}));
});
