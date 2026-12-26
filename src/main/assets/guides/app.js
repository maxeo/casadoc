/*
 * La guida dentro l'app (ui/guides/GuidePlayer.kt): qui c'è solo il telefono, testo e comandi li disegna l'app. Il ponte è «host»: start()
 * dà lingua, tema e guida, state() riceve lo stato a ogni cambiamento. Aperta nel browser legge le stesse cose dall'indirizzo, per provarla.
 */
'use strict';
(async () => {
  const G = CasaGuides, host = window.host;
  const q = new URLSearchParams(location.search);
  const cfg = host ? JSON.parse(host.start()) : { lang: q.get('lang') || 'it', guide: q.get('guide') || 'move', dark: q.get('dark') == '1', still: q.get('still') == '1' };
  const el = document.getElementById('phone');
  G.paint(document.body, cfg.dark);
  await G.load();
  const k = await G.words(cfg.lang);
  // la WebView prende la misura giusta qualche fotogramma dopo il caricamento: si parte quando è ferma, per non mostrare un telefono tagliato
  const frame = () => new Promise(r => requestAnimationFrame(r));
  for (let i = 0, same = 0, last = ''; i < 40 && same < 3; i++) {
    await frame();
    const now = innerWidth + 'x' + innerHeight;
    same = innerHeight > 0 && now == last ? same + 1 : 0;
    last = now;
  }
  // il telefono più grande che sta nella finestra, cornice compresa
  const width = () => Math.max(120, Math.min(innerWidth - 12, (innerHeight - 12) * 360 / 760));
  let guide;
  const phone = new G.Phone(el, G.guides[cfg.guide].screen, k, { width: width(), onTouch: () => guide?.take() });
  const send = g => {
    const s = g.state;
    if (host) host.state(JSON.stringify(s));
    else console.log('guida', JSON.stringify(s));
  };
  // la WebView può cambiare misura dopo il primo disegno (girando lo schermo, anche solo in altezza): si segue la finestra
  addEventListener('resize', () => phone.resize(width()));
  // la guida (e il testo del passo nell'app) parte quando il telefono si vede già
  await frame();
  await frame();
  guide = new G.Guide(phone, cfg.guide, send, cfg.still);
  // col dito di lato si cambia passo anche qui, col telefono che lo segue; dove di lato si trascina davvero il gesto resta di quello
  const css = document.createElement('style');
  css.textContent = 'body,#phone *{touch-action:pan-y}#phone .dc-tb,#phone .dc-tb *{touch-action:auto}#phone [data-slide],#phone [data-drag]{touch-action:none}';
  document.head.append(css);
  let from = null, swiped = 0;
  const across = e => { const x = e.clientX - from.x, y = e.clientY - from.y; return Math.abs(x) > 12 && Math.abs(x) > 1.5 * Math.abs(y) ? x : 0; };
  const back = () => { from = null; el.style.transition = 'transform .2s'; el.style.transform = ''; };
  addEventListener('pointerdown', e => {
    if (!e.isPrimary) return from && back();
    from = e.target.closest?.('[data-slide],[data-drag],[data-track],.dc-tb,input,textarea') ? null : { x: e.clientX, y: e.clientY };
    el.style.transition = 'none';
  }, true);
  addEventListener('pointermove', e => { if (from && e.isPrimary) el.style.transform = `translateX(${across(e) * .5}px)`; });
  addEventListener('pointerup', e => {
    if (!from || !e.isPrimary) return;
    const x = across(e);
    back();
    if (Math.abs(x) < 48) return;
    swiped = performance.now();
    guide.cmd(x < 0 ? 'next' : 'prev');
  });
  addEventListener('pointercancel', () => from && back());
  // alla fine dello swipe il dito non ha toccato niente
  addEventListener('click', e => { if (performance.now() - swiped < 80) { e.stopPropagation(); e.preventDefault(); } }, true);
  // fermata dall'app quando non si vede: ritornando riparte solo se andava
  let held = false;
  window.app = {
    cmd: c => guide.cmd(c),
    hide() { if (!guide.o.paused && !guide.done && !guide.mine) { held = true; guide.pause(true); } },
    show() { if (held) { held = false; guide.pause(false); } },
    dark: d => G.paint(document.body, d),
  };
})();
