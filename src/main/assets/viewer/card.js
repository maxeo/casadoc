// L'indice delle schede: porta alla parte scelta (page.js mette ogni parte in una sezione).
export function ready(root) {
  root.onclick = e => {
    const button = e.target.closest?.('[data-go]');
    if (button) root.children[+button.dataset.go]?.querySelector('h1')?.scrollIntoView();
  };
}
