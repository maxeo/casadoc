// Testi, dati e codice: gli interruttori in cima alla pagina e i rami degli alberi che si caricano quando si aprono.
import texts from './texts.js';

let root;

// per cercare e stampare un Markdown a pezzi si disegna solo il primo: di più, la pagina passa i 600 MB
export let most;

export function ready(page) {
  root = page;
  most = root.querySelector('article[data-long]') ? 1 : undefined;
  const shown = root.querySelector('.switch [data-view][aria-pressed=true]');
  if (shown) root.dataset.view = shown.dataset.view;
}

const get = name => fetch(`res/${name}`).then(r => r.text());

async function show(button) {
  const bar = button.closest('.switch');
  bar.querySelectorAll('[data-view]').forEach(b => b.setAttribute('aria-pressed', b === button));
  const {view, load} = button.dataset;
  // una vista a sé, che si chiede solo quando serve e si mette sotto gli interruttori
  if (load && !root.querySelector(`[data-only="${view}"]`)) {
    const only = document.createElement('div');
    only.dataset.only = view;
    only.innerHTML = `<p class="note">${texts.loading}</p>`;
    bar.after(only);
    get(load).then(html => only.innerHTML = html);
  }
  root.dataset.view = view;
  root.classList.toggle('only', !!load);
  root.querySelectorAll('[data-only]').forEach(x => x.hidden = x.dataset.only !== view);
  scrollTo(0, 0);
}

document.addEventListener('click', e => {
  const button = e.target.closest?.('.switch button');
  if (button?.dataset.view) show(button);
  else if (button?.dataset.toggle) button.setAttribute('aria-pressed', !root.classList.toggle(button.dataset.toggle));
});

async function fill(branch) {
  const name = branch.dataset.load;
  branch.removeAttribute('data-load');
  const html = await get(name);
  branch.lastElementChild.innerHTML = html;
  return html.length;
}

// «toggle» non risale: si prende mentre scende
document.addEventListener('toggle', e => {
  if (e.target.open && e.target.dataset.load) fill(e.target);
}, true);

/** Per la ricerca e la stampa: i rami dell'albero non ancora caricati, fino a un limite. */
export async function drawAll(left) {
  if (root.dataset.view !== 'tree') return true;
  for (let branch; left > 0 && (branch = root.querySelector('details[data-load]'));) left -= await fill(branch);
  return left > 0;
}
