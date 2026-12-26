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
  // fermata dall'app quando non si vede: ritornando riparte solo se andava
  let held = false;
  window.app = {
    cmd: c => guide.cmd(c),
    hide() { if (!guide.o.paused && !guide.done && !guide.mine) { held = true; guide.pause(true); } },
    show() { if (held) { held = false; guide.pause(false); } },
    dark: d => G.paint(document.body, d),
  };
})();
