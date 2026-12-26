// Le lettere di un pezzo di pagina, cioè i caratteri che non sono spazi, e come si segna quello che si sente. Lo usano il lettore dei
// libri (book.js) e la lettura ad alta voce sugli altri file (read.js). books/Letters.kt conta le lettere allo stesso modo: gli spazi
// devono essere gli stessi.
const SPACES = new Set(' \t\n\r\f\u00a0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u200b\u2028\u2029\u202f\u205f\u3000\ufeff');

function count(text, end) {
  let k = 0;
  for (let i = 0; i < end; i++) if (!SPACES.has(text[i])) k++;
  return k;
}

/** Il documento di una cornice, se è uno dei nostri e si è caricato. */
const inside = frame => frame.contentDocument?.body ? frame.contentDocument : null;

/** Dove sta [range] sullo schermo, anche se è dentro una cornice. */
export function boxOf(range) {
  const box = range.getBoundingClientRect();
  const frame = range.startContainer.ownerDocument.defaultView?.frameElement;
  if (!frame) return box;
  const outer = frame.getBoundingClientRect();
  return new DOMRect(box.left + outer.left + frame.clientLeft, box.top + outer.top + frame.clientTop, box.width, box.height);
}

export function rectOf(node, from, to) {
  const range = node.ownerDocument.createRange();
  range.setStart(node, from);
  range.setEnd(node, to);
  return boxOf(range);
}

/** [skip] dice quali elementi non contano; senza, contano tutti i nodi di testo e non si entra nelle cornici. */
export function lettersOf(skip = null) {
  const counted = new WeakMap();

  function collect(top, nodes) {
    const walk = top.ownerDocument.createTreeWalker(top, skip ? NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT : NodeFilter.SHOW_TEXT,
      skip && (n => n.nodeType === Node.TEXT_NODE || !skip(n) ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_REJECT));
    for (let n = walk.nextNode(); n; n = walk.nextNode()) {
      if (n.nodeType === Node.TEXT_NODE) nodes.push(n);
      else if (n.localName === 'iframe' && inside(n)) collect(inside(n).body, nodes);
    }
  }

  /** I nodi di testo di una parte e quante lettere ci sono prima di ognuno. */
  function letters(section) {
    let known = counted.get(section);
    if (known && (!known.nodes.length || known.nodes[0].isConnected)) return known;
    const all = [], nodes = [], starts = [];
    let total = 0;
    collect(section, all);
    for (const n of all) {
      const k = count(n.data, n.data.length);
      if (!k) continue;
      nodes.push(n);
      starts.push(total);
      total += k;
    }
    known = {nodes, starts, total};
    // una parte non ancora disegnata non si ricorda
    if (section.childElementCount) counted.set(section, known);
    return known;
  }

  /** La lettera [letter] della parte: il nodo e il carattere. */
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

  function rangeOf(section, from, to) {
    const a = point(section, from), b = point(section, to);
    if (!a || !b || a.node.ownerDocument !== b.node.ownerDocument) return null;
    const range = a.node.ownerDocument.createRange();
    range.setStart(a.node, a.offset);
    range.setEnd(b.node, Math.min(b.node.data.length, b.offset + 1));
    return range;
  }

  /** Le lettere una di fila all'altra. */
  const textOf = section => letters(section).nodes.map(n => [...n.data].filter(c => !SPACES.has(c)).join('')).join('');

  return {letters, point, letterOf, letterBelow, rangeOf, textOf};
}

// ---------------------------------------------------------------- il segno

const painted = new Map();   // per ogni nome, la finestra dove sta il segno
let layer;

/** Segna una frase e una parola, senza toccare il testo; null per niente. I colori sono in ::highlight([name]-sentence) e -word. */
export function paint(name, sentence, word) {
  const view = (sentence ?? word)?.startContainer.ownerDocument.defaultView ?? null;
  const before = painted.get(name);
  if (before && before !== view) clear(name, before);
  painted.set(name, view);
  if (!globalThis.CSS?.highlights) return cover([[sentence, 'sentence'], [word, 'word']]);
  if (!view) return;
  if (view !== window) dress(view);
  for (const [range, part] of [[sentence, 'sentence'], [word, 'word']]) {
    if (range) view.CSS.highlights.set(`${name}-${part}`, new view.Highlight(range));
    else view.CSS.highlights.delete(`${name}-${part}`);
  }
}

function clear(name, view) {
  try {
    for (const part of ['sentence', 'word']) view.CSS?.highlights?.delete(`${name}-${part}`);
  } catch { /* la cornice non c'è più */ }
}

// dentro una cornice le regole della pagina non valgono; i suoi colori sono sempre su bianco
const dressed = new WeakSet();

function dress(view) {
  if (dressed.has(view.document)) return;
  dressed.add(view.document);
  const sheet = new view.CSSStyleSheet();
  sheet.replaceSync('::highlight(read-sentence) { background-color: #4285f438; } ::highlight(read-word) { background-color: #1558b0; color: #fff; }');
  view.document.adoptedStyleSheets = [...view.document.adoptedStyleSheets, sheet];
}

// le WebView vecchie non sanno segnare il testo: rettangoli sopra, che non prendono i tocchi
function cover(marks) {
  if (!layer) {
    layer = document.createElement('div');
    layer.className = 'read-cover';
    layer.setAttribute('aria-hidden', 'true');
    document.body.append(layer);
  }
  layer.replaceChildren();
  const from = layer.getBoundingClientRect();
  for (const [range, part] of marks) {
    if (!range) continue;
    const box = boxOf(range), own = range.getBoundingClientRect();
    for (const r of range.getClientRects()) {
      const mark = layer.appendChild(document.createElement('i'));
      mark.className = part;
      mark.style.cssText = `left:${r.left + box.left - own.left - from.left}px;top:${r.top + box.top - own.top - from.top}px;width:${r.width}px;height:${r.height}px`;
    }
  }
}
