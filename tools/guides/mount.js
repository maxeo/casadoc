/*
 * Le guide animate su una pagina web. Nella pagina, dalla cartella fatta da tools/guides/export.mjs:
 *
 *   <link rel="stylesheet" href="guides/engine.css">
 *   <script src="guides/engine.js"></script><script src="guides/data/base.js"></script><script src="guides/mount.js"></script>
 *
 *   const phone = await CasaGuides.mount(document.querySelector('#telefono'), { lang: 'it', width: 276 });
 *   phone.play('move', state => didascalia.textContent = state.say);   // volendo
 *
 * mount(el, { lang: 'it' | 'en', dark, width, screen }) mette in [el] un telefono da toccare (schermo [screen], di base «files»).
 * play(id, onState) fa partire una guida: onState riceve { n, total, done, mine, paused, still, say } a ogni passo, e quando una mano tocca
 * il telefono la guida si ferma (mine). cmd('play' | 'next' | 'prev') la comanda, stop() la toglie, dark(true) cambia tema.
 * Con «riduci il movimento» il dito non si muove: aspetta sul punto, e si va avanti con cmd('next'). La rotella e le frecce scorrono la
 * pagina come sempre; i tasti del telefono si raggiungono col tabulatore, e il tasto del menu fa la pressione lunga.
 */
'use strict';
(() => {
  const G = CasaGuides;
  G.base = document.currentScript.src.replace(/[^/]*$/, '');
  let loaded;
  G.mount = async (el, o = {}) => {
    loaded ??= G.load();
    await loaded;
    const k = await G.words(o.lang == 'it' ? 'it' : 'en');
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
    let phone, guide;
    const make = screen => { phone = new G.Phone(el, screen, k, { width: o.width || 276, onTouch: () => guide?.take() }); };
    G.paint(el, !!o.dark);
    make(o.screen || 'files');
    return {
      get phone() { return phone; },
      play(id, onState) {
        guide?.kill();
        if (phone.def != G.screens[G.guides[id].screen]) make(G.guides[id].screen);
        guide = new G.Guide(phone, id, g => onState?.(g.state), still);
        return guide;
      },
      cmd: c => guide?.cmd(c),
      stop() { guide?.kill(); guide = null; },
      dark: d => G.paint(el, d),
    };
  };
})();
