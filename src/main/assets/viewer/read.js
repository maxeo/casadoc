// La lettura ad alta voce sul file com'è impaginato: la voce sta nell'app (ui/PageReading.kt), qui si danno le lettere di una parte, si
// segna quello che si sente e lo si tiene in vista. Dall'app arrivano solo numeri, e all'app vanno solo lettere e numeri.
import {boxOf, lettersOf, paint, rectOf} from './letters.js';

const SKIPPED = new Set(['script', 'style', 'head', 'title', 'svg', 'button', 'nav', 'select', 'textarea', 'noscript', 'template', 'object', 'audio', 'video', 'canvas', 'rt', 'rp']);
const EDGE = 8;

// quello che non si vede non si legge nemmeno
const hidden = e => SKIPPED.has(e.localName) || e.ownerDocument.defaultView.getComputedStyle(e).display === 'none';
const {letters, letterOf, letterBelow, rangeOf, textOf} = lettersOf(hidden);

export function startReading(root, info, host, {draw, frame}) {
  const over = new AbortController();
  const listen = (type, run, target = window) => target.addEventListener(type, run, {capture: true, passive: true, signal: over.signal});
  const view = visualViewport;
  let marked = null, paragraph = null, word = null, playing = false;
  // [following]: chi legge non ha scorso altrove; [gesture] e [moving]: fino a quando si sta muovendo la pagina, col dito o da sola
  let following = true, touching = false, gesture = 0, moving = 0, away = false;

  // ---------------------------------------------------------------- le lettere

  async function ready(part) {
    // la pagina di un sito, non il suo codice
    if (root.dataset.view && root.dataset.view !== 'page') root.querySelector('.switch [data-view=page]')?.click();
    const section = root.children[part];
    if (!section) return null;
    if (section.dataset.index) await draw(section);
    // un archivio di email tiene chiusa ognuna
    section.querySelectorAll(':scope > details.entry').forEach(entry => entry.open = true);
    await Promise.all([...section.querySelectorAll('iframe[data-foreign]')].map(loaded));
    await frame();
    return section;
  }

  function loaded(foreign) {
    const done = () => foreign.contentDocument?.readyState === 'complete' && foreign.contentDocument.URL !== 'about:blank';
    if (done()) return;
    foreign.loading = 'eager';
    return new Promise(resolve => {
      foreign.addEventListener('load', resolve, {once: true});
      setTimeout(resolve, 10000);
    });
  }

  /** Da dove si guarda, in lettere: 0 se la parte comincia più giù, -1 se è già passata. */
  function top(section) {
    const y = view.offsetTop + EDGE, box = section.getBoundingClientRect();
    if (box.bottom <= y) return -1;
    return box.top > y || info.layout === 'slides' ? 0 : letterBelow(section, y);
  }

  let given = -1;   // la parte di cui l'app ha avuto le lettere

  async function give(part) {
    given = part;
    const section = await ready(part);
    if (over.signal.aborted) return;
    host.letters(part, section ? textOf(section) : '', section && letters(section).total ? top(section) : -1);
  }

  // ---------------------------------------------------------------- il segno, e tenerlo in vista

  function mark(part, from, to, wordFrom, wordTo, plays) {
    const first = !marked;
    const before = marked?.join();
    marked = part < 0 ? null : [part, from, to, wordFrom, wordTo];
    playing = plays;
    const section = root.children[part];
    paragraph = section?.childElementCount ? rangeOf(section, from, to) : null;
    word = paragraph && wordFrom >= 0 ? rangeOf(section, wordFrom, wordTo) : null;
    paint('read', paragraph, word);
    // aprendo non ci si sposta: si resta su quello che si guardava, finché non si comincia o ci si muove coi comandi
    check(plays || !first && before !== marked?.join());
  }

  const line = () => word ?? rectRange(paragraph);

  // di un paragrafo conta dove comincia
  function rectRange(range) {
    const start = range.cloneRange();
    start.setEnd(range.startContainer, Math.min(range.startContainer.length, range.startOffset + 1));
    return start;
  }

  const screen = () => ({left: view.offsetLeft, top: view.offsetTop, right: view.offsetLeft + view.width, bottom: view.offsetTop + view.height});

  function seen(box, all = screen()) {
    return box.top >= all.top - 1 && box.bottom <= all.bottom + 1 && box.right > all.left && box.left < all.right;
  }

  function check(follow = playing) {
    if (!paragraph) return tell(false);
    const now = performance.now();
    if (now < moving) return;
    const range = line(), idle = !touching && now > gesture;
    if (follow && following && idle) aside(range);
    const visible = seen(boxOf(range));
    if (!visible && follow && following && idle) return go();
    tell(!visible && !(follow && following));
  }

  function tell(next) {
    if (away !== next) host.away(away = next);
  }

  // una tabella o una riga di codice che scorre di lato
  function aside(range) {
    for (let e = range.startContainer.parentElement; e && e !== root && e !== e.ownerDocument.body; e = e.parentElement) {
      if (e.scrollWidth <= e.clientWidth + 1 || !/auto|scroll/.test(e.ownerDocument.defaultView.getComputedStyle(e).overflowX)) continue;
      const box = range.getBoundingClientRect(), own = e.getBoundingClientRect();
      if (box.left < own.left || box.right > own.right) e.scrollLeft += box.left - own.left - own.width / 5;
    }
  }

  async function go() {
    const mine = marked;
    const target = () => {
      const all = paragraph.getBoundingClientRect(), box = boxOf(line());
      // il paragrafo intero, se ci sta
      return all.height < view.height * 0.65 ? boxOf(paragraph).top : box.top;
    };
    const shift = () => target() - view.offsetTop - view.height * 0.2;
    tell(false);
    if (view.scale > 1.02) {
      const box = boxOf(line());
      const left = box.left < view.offsetLeft || box.right > view.offsetLeft + view.width ? Math.max(0, box.left + scrollX - view.width * 0.1) : view.pageLeft;
      moving = performance.now() + 450;
      host.scroll(left, Math.max(0, view.pageTop + shift()));
    } else if (Math.abs(shift()) < view.height * 3) {
      moving = performance.now() + 600;
      scrollBy({top: shift(), behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth'});
    } else {
      // lontano: quello che c'è in mezzo prende la sua altezza vera solo quando ci si arriva
      moving = Infinity;
      for (let i = 0; i < 8 && paragraph && marked?.[0] === mine[0]; i++) {
        const by = shift();
        if (i > 1 && Math.abs(by) < 2) break;
        scrollBy(0, by);
        await frame();
      }
      moving = 0;
    }
    setTimeout(() => over.signal.aborted || check(), 650);
  }

  // ---------------------------------------------------------------- chi legge si muove da sé

  let startY = 0, startX = 0, pinched = false;
  const touch = e => {
    touching = e.touches.length > 0;
    if (e.type === 'touchstart') [startX, startY, pinched] = [e.touches[0].clientX, e.touches[0].clientY, e.touches.length > 1];
    else if (e.type === 'touchmove' && (pinched || Math.hypot(e.touches[0].clientX - startX, e.touches[0].clientY - startY) > 8)) moved();
  };
  function moved() {
    moving = 0;
    gesture = performance.now() + 250;
  }
  function scrolled() {
    const now = performance.now();
    // lo slancio va avanti anche tolto il dito
    if (!touching && now > gesture || !paragraph) return update();
    gesture = now + 250;
    following = seen(boxOf(line()));
    tell(!following);
  }
  let updating = 0;
  const update = () => updating ||= setTimeout(() => {
    updating = 0;
    if (!over.signal.aborted) check();
  }, 150);

  const watch = target => {
    for (const type of ['touchstart', 'touchmove', 'touchend', 'touchcancel']) listen(type, touch, target);
    listen('wheel', moved, target);
  };
  watch(window);
  listen('scroll', scrolled);
  listen('scroll', scrolled, view);
  listen('resize', scrolled, view);
  // girando il telefono la pagina torna da sé dov'era (hold, in page.js): poi si guarda
  listen('resize', () => {
    moving = performance.now() + 500;
    if (!globalThis.CSS?.highlights) paint('read', paragraph, word);
    setTimeout(() => over.signal.aborted || check(), 600);
  });

  // ---------------------------------------------------------------- comandi

  return {
    letters: give,
    /** Le parti da non svuotare: quella che si sente e quella che si sta per segnare. */
    keeps: part => part === marked?.[0] || part === given,
    mark,
    /** Torna dove si legge. */
    back() {
      following = true;
      gesture = 0;
      if (paragraph) go();
    },
    /** Ci si è spostati per un altro motivo: una parte scelta dall'indice, un risultato della ricerca. */
    leave() {
      following = false;
      update();
    },
    stop() {
      over.abort();
      paint('read', null, null);
    },
    /** Un tocco: vero se è su un paragrafo, da cui si comincia a leggere. */
    tapped(e) {
      const page = e.target.ownerDocument;
      if (!page.getSelection().isCollapsed) return false;
      const caret = page.caretRangeFromPoint?.(e.clientX, e.clientY);
      const node = caret?.startContainer;
      if (node?.nodeType !== Node.TEXT_NODE) return false;
      const outer = page.defaultView.frameElement;
      const section = (outer ?? e.target).closest('[data-index]');
      if (!section || section.parentElement !== root) return false;
      // accanto al testo il browser dà quello più vicino, anche se è lontano
      const box = rectOf(node, Math.max(0, Math.min(caret.startOffset, node.length - 1)), Math.min(node.length, caret.startOffset + 1));
      const y = e.clientY + (outer ? outer.getBoundingClientRect().top + outer.clientTop : 0);
      if (y < box.top - 12 || y > box.bottom + 12 || !letters(section).nodes.includes(node)) return false;
      following = true;
      host.reading(+section.dataset.index, letterOf(section, node, caret.startOffset));
      return true;
    },
  };
}
