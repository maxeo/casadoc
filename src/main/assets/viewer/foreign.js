// Una pagina scritta da altri (il corpo di un'email, un capitolo): sta in una cornice senza script, alta quanto il suo contenuto.
export function fitForeign(foreign, showZoomed, tapped) {
  const fit = () => {
    const inside = foreign.contentDocument?.documentElement;
    if (!inside) return;
    if (inside.scrollWidth > innerWidth + 4) showZoomed(inside.scrollWidth);
    // scrollHeight non scende mai sotto la cornice: così si restringe anche quando qualcosa si richiude
    foreign.style.height = `${Math.max(inside.offsetHeight, foreign.contentDocument.body?.scrollHeight ?? 0)}px`;
  };
  const watch = () => {
    fit();
    if (foreign.contentDocument?.body) new ResizeObserver(fit).observe(foreign.contentDocument.body);
    foreign.contentDocument?.addEventListener('click', tapped);
  };
  foreign.addEventListener('load', watch);
  if (foreign.contentDocument?.readyState === 'complete') watch();
}
