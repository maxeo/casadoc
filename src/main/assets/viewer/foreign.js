// Una pagina scritta da altri (il corpo di un'email, un capitolo): sta in una cornice senza script, alta quanto il suo contenuto.
export function fitForeign(foreign, showZoomed, tapped) {
  const tall = height => {
    foreign.style.height = `${height}px`;
    // scrollHeight non scende mai sotto la cornice, e senza doctype nemmeno body: per questo si misura con la cornice chiusa
    return Math.max(foreign.contentDocument.documentElement.offsetHeight, foreign.contentDocument.body?.scrollHeight ?? 0);
  };
  const fit = () => {
    const inside = foreign.contentDocument?.documentElement;
    if (!inside) return;
    if (inside.scrollWidth > innerWidth + 4) showZoomed(inside.scrollWidth);
    // mentre si misura la pagina intorno resta alta uguale, se no perderebbe il punto a cui si è arrivati
    foreign.style.marginBottom = `${foreign.offsetHeight}px`;
    const own = tall(0);
    // cresce con la cornice (height: 100% più i margini): inseguirla non finirebbe mai. Ha lo schermo, e il resto le scorre dentro
    if (!own || tall(own) > own) tall(Math.max(own, document.documentElement.clientHeight));
    foreign.style.marginBottom = '';
  };
  const resized = new ResizeObserver(fit);
  const watch = () => {
    fit();
    // prima del caricamento c'è una pagina vuota: a osservarla anche dopo, il browser dà un errore a ogni fotogramma
    resized.disconnect();
    if (foreign.contentDocument?.body) resized.observe(foreign.contentDocument.body);
    foreign.contentDocument?.addEventListener('click', tapped);
  };
  foreign.addEventListener('load', watch);
  if (foreign.contentDocument?.readyState === 'complete') watch();
}
