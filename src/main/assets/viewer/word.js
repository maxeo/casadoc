// Tabulazioni di Word: ogni tab (.sky-docx-tab) diventa largo quanto serve per arrivare al tab stop successivo, misurato dal bordo sinistro
// della colonna di testo. I tab stop personalizzati del paragrafo sono in data-tabs ("posizione:allineamento:riempitivo;..."), quelli predefiniti
// ogni data-default-tab pixel (solo dopo l'ultimo personalizzato, come in Word). Allineamenti: left, right, center, decimal.
// Le misure sono in pixel della pagina originale: la superficie e' scalata con un solo scale(), qui si divide per quel fattore.
import texts from './texts.js';

const Gap = 0.5;
const DefaultTab = 48;

/**
 * Allinea tutte le tabulazioni del documento, quando i caratteri sono pronti (le larghezze dipendono dal carattere).
 * @param {HTMLElement} root contenitore del documento
 */
export function layoutTabs(root) {
  if (!root) return;

  const run = () => {
    try {
      layoutAll(root);
    } catch {
      // Una misura non riuscita lascia le tabulazioni alla larghezza fissa del CSS.
    }
  };

  if (document.fonts && document.fonts.ready) document.fonts.ready.then(run, run);
  else run();
}

function layoutAll(root) {
  const paragraphs = new Set();
  root.querySelectorAll('.sky-docx-tab').forEach(tab => {
    const paragraph = tab.closest('.sky-docx-p');
    if (paragraph) paragraphs.add(paragraph);
  });

  paragraphs.forEach(paragraph => layoutParagraph(paragraph));
}

function stopsOf(paragraph) {
  const text = paragraph.dataset.tabs;
  if (!text) return [];

  return text.split(';')
    .map(item => {
      const parts = item.split(':');
      return {pos: parseFloat(parts[0]), align: parts[1] || 'left', leader: parts[2] || 'none'};
    })
    .filter(stop => !isNaN(stop.pos))
    .sort((a, b) => a.pos - b.pos);
}

function layoutParagraph(paragraph) {
  if (paragraph.offsetWidth === 0) return;

  const doc = paragraph.closest('.sky-docx-doc');
  const defaultTab = (doc && parseFloat(doc.dataset.defaultTab)) || DefaultTab;
  const scale = scaleOf(doc || paragraph);
  const stops = stopsOf(paragraph);
  // col testo adattato la riga è più corta della pagina: i numeri dell'indice stanno al bordo
  if (document.documentElement.classList.contains('fluid')) {
    const width = paragraph.clientWidth - parseFloat(getComputedStyle(paragraph).paddingRight);
    stops.forEach(stop => stop.pos = Math.min(stop.pos, width));
  }
  const tabs = Array.from(paragraph.querySelectorAll('.sky-docx-tab')).filter(tab => tab.closest('.sky-docx-p') === paragraph);

  // Si riparte da zero: ogni tab si misura dopo che quelli prima di lui hanno preso la loro larghezza.
  tabs.forEach(tab => {
    tab.style.width = '0px';
    tab.className = 'sky-docx-tab';
  });

  for (let i = 0; i < tabs.length; i++) {
    const tab = tabs[i];
    const x = (tab.getBoundingClientRect().left - originOf(paragraph, tab)) / scale;
    let stop = stops.find(s => s.pos > x + Gap);
    if (!stop) stop = {pos: (Math.floor((x + Gap) / defaultTab) + 1) * defaultTab, align: 'left', leader: 'none'};

    let width = stop.pos - x;
    if (stop.align !== 'left') {
      const following = followingWidth(paragraph, tab, tabs[i + 1], stop.align === 'decimal') / scale;
      width -= stop.align === 'center' ? following / 2 : following;
    }

    tab.style.width = Math.max(0, width) + 'px';
    if (stop.leader !== 'none') tab.classList.add('sky-docx-lead-' + stop.leader);
  }
}

function scaleOf(element) {
  const width = element.offsetWidth;
  return width > 0 ? element.getBoundingClientRect().width / width || 1 : 1;
}

// Bordo sinistro della colonna di testo: il paragrafo (in un testo a colonne il pezzo di paragrafo che contiene il tab).
function originOf(paragraph, tab) {
  const tabBox = tab.getBoundingClientRect();
  const boxes = Array.from(paragraph.getClientRects());
  const box = boxes.find(b => tabBox.left >= b.left - 1 && tabBox.left <= b.right + 1 && tabBox.top >= b.top - 1 && tabBox.top <= b.bottom + 1) || boxes[0];
  return box ? box.left + paragraph.clientLeft * scaleOf(paragraph) : 0;
}

// Larghezza del testo tra il tab e il tab successivo (o la fine del paragrafo), solo sulla stessa riga; con decimal fino al separatore decimale.
function followingWidth(paragraph, tab, next, decimal) {
  const range = document.createRange();
  range.setStartAfter(tab);
  if (next) range.setEndBefore(next);
  else range.setEnd(paragraph, paragraph.childNodes.length);

  if (decimal) cutAtDecimal(paragraph, range);

  const rects = Array.from(range.getClientRects()).filter(r => r.width > 0);
  if (rects.length === 0) return 0;

  const first = rects[0];
  let left = Infinity;
  let right = -Infinity;
  for (const rect of rects) {
    if (rect.top >= first.bottom || rect.bottom <= first.top) continue;

    left = Math.min(left, rect.left);
    right = Math.max(right, rect.right);
  }

  return right > left ? right - left : 0;
}

function cutAtDecimal(paragraph, range) {
  const walker = document.createTreeWalker(paragraph, NodeFilter.SHOW_TEXT);
  let node;
  while ((node = walker.nextNode())) {
    if (!range.intersectsNode(node)) continue;

    const start = node === range.startContainer ? range.startOffset : 0;
    const index = node.data.slice(start).search(/[.,]/);
    if (index < 0) continue;

    const offset = start + index;
    if (range.comparePoint(node, offset) === 0) {
      range.setEnd(node, offset);
      return;
    }
  }
}

// Un'immagine che non si riesce a leggere diventa un riquadro che lo dice.
function replaceBroken(root) {
  const replace = image => {
    const note = document.createElement('span');
    note.className = 'sky-docx-placeholder';
    note.style.cssText = image.style.cssText;
    note.textContent = texts.imageUnreadable;
    image.replaceWith(note);
  };
  root.querySelectorAll('img').forEach(image => {
    if (!image.complete) image.onerror = () => replace(image);
    else if (!image.naturalWidth) replace(image);
  });
}

// Una sezione che continua la pagina non sa quanto sono alte quelle prima: chi si misura dal bordo del foglio (vedi Placement.kt) lo legge qui.
function placeSections(root) {
  const heights = [...root.querySelectorAll('.sky-docx-body')].flatMap(body => {
    const top = body.getBoundingClientRect().top;
    return [...body.querySelectorAll(':scope > .sky-docx-section + .sky-docx-section')].map(s => [s, (s.getBoundingClientRect().top - top) / scaleOf(body)]);
  });
  heights.forEach(([section, above]) => section.style.setProperty('--above', `${above}px`));
}

// Un'immagine o una casella fuori dal testo non allunga il foglio: se arriva più in basso del testo si allunga qui.
function makeRoom(root) {
  const floats = [...root.querySelectorAll('.sky-docx-float')].filter(f => f.style.zIndex !== '-1');
  // prima si misura tutto e poi si cambia: a turno il browser rifarebbe i conti ogni volta
  const heights = new Map();
  for (const f of floats) {
    const page = f.closest('.sky-docx-page');
    const box = page.getBoundingClientRect();
    const needed = Math.min((f.getBoundingClientRect().bottom - box.top) / scaleOf(page), 20000);
    if (needed > Math.max(page.offsetHeight, heights.get(page) ?? 0)) heights.set(page, needed);
  }
  heights.forEach((height, page) => page.style.minHeight = `${Math.ceil(height)}px`);
}

// Col testo adattato gli sfondi dietro al testo non ci sono: quello scritto in chiaro, se non ha uno sfondo suo, si segna per scurirlo.
function markPale(root) {
  const pale = color => {
    const [r, g, b] = color.match(/[\d.]+/g)?.map(Number) ?? [0, 0, 0];
    return 0.299 * r + 0.587 * g + 0.114 * b > 200;
  };
  const Text = '.sky-docx-t, .sky-docx-marker';
  const inside = element => {
    for (let e = element; e && e !== root; e = e.parentElement) if (e.style.backgroundColor) return !pale(getComputedStyle(e).backgroundColor);
    return false;
  };
  for (const colored of root.querySelectorAll('[style*="color:"]')) {
    if (!colored.style.color || !pale(getComputedStyle(colored).color)) continue;
    for (const t of colored.matches(Text) ? [colored] : colored.querySelectorAll(Text)) if (pale(getComputedStyle(t).color) && !inside(t)) t.classList.add('sky-docx-pale');
  }
}

// I collegamenti a un segnalibro si seguono qui: per la WebView sarebbero un altro indirizzo.
function follow(e) {
  const link = e.target.closest?.('a.sky-docx-jump');
  if (!link) return;
  e.preventDefault();
  document.getElementById(link.getAttribute('href').slice(1))?.scrollIntoView();
}

// La pagina del visore chiama questa quando ha disegnato il documento, e di nuovo quando cambia larghezza.
export function ready(root) {
  root.onclick = follow;
  replaceBroken(root);
  if (document.documentElement.classList.contains('fluid')) markPale(root);
  else {
    placeSections(root);
    makeRoom(root);
  }
  layoutTabs(root);
}
