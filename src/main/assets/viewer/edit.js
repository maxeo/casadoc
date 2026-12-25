// Correggere un documento di Word o un foglio di Excel: un tocco sceglie il paragrafo o la cella, il testo si scrive nell'app.
// Paragrafi e celle hanno i nomi di WordWork.kt e ExcelWork.kt: il numero in data-p, e «foglio!B7».

/** [page] sono i pezzi di page.js che servono anche qui. */
export function startEditing(root, info, host, page) {
  const paper = info.layout === 'paper';
  let chosen = '';
  document.documentElement.classList.add('editing');

  // prima di tutti gli altri: mentre si corregge i collegamenti non si seguono
  addEventListener('click', e => {
    if (!root.contains(e.target)) return;
    e.preventDefault();
    e.stopPropagation();
    const place = e.target.closest(paper ? '[data-p]' : 'td[data-at]');
    if (place) host.edit(paper ? place.dataset.p : `${page.sheet()}!${place.dataset.at}`);
  }, true);

  // la tastiera che si apre non deve coprire quello che si corregge
  addEventListener('resize', show);

  function show() {
    if (paper) return showParagraph();
    const [index, cell] = chosen.split('!');
    if (cell) return showCell(+index, cell);
    page.mark('');
  }

  function showParagraph() {
    root.querySelectorAll('.chosen').forEach(p => p.classList.remove('chosen'));
    // la riga che si ripete in cima alle pagine di una tabella c'è più volte; -1 è fuori dal testo, come le intestazioni
    const all = chosen && chosen !== '-1' ? [...root.querySelectorAll(`[data-p="${chosen}"]`)] : [];
    all.forEach(p => p.classList.add('chosen'));
    if (all.length && !all.some(inView)) all[0].scrollIntoView({block: all[0].offsetHeight > innerHeight ? 'start' : 'center'});
  }

  function inView(p) {
    const box = p.getBoundingClientRect(), view = visualViewport;
    return box.top >= view.offsetTop && box.bottom <= view.offsetTop + view.height;
  }

  async function showCell(index, cell) {
    if (index !== page.sheet()) await page.openSheet(index);
    await viewer.locate(cell);
  }

  /** Rimette quello che si vede dopo un cambio al file, restando dove si è. */
  async function redraw() {
    if (!paper) {
      await page.measureSheet();
      return page.drawWindow();
    }
    const parts = await Promise.all(info.parts.map((_, i) => page.text(`part/${i}`)));
    const top = scrollY;
    parts.forEach((part, i) => page.fill(root.children[i], part));
    page.ready();
    scrollTo(scrollX, top);
  }

  return {
    choose(id) {
      chosen = id;
      return show();
    },
    async refresh() {
      await redraw();
      await show();
    },
  };
}
