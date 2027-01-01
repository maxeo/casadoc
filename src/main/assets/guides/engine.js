/*
 * Il motore delle guide animate: un telefono finto con un dito che si muove da solo. Lo usano l'app (index.html, in una WebView senza rete)
 * e il sito (tools/guides/export.mjs). Niente librerie.
 *
 * Uno schermo (screens/*.js) è uno stato, una funzione che lo disegna in HTML e delle azioni che lo cambiano. Una guida (guides/*.js) è
 * fatta di dati: per ogni passo il gesto, il bersaglio e l'azione. «Indietro» rifà i passi dall'inizio, così lo stato è sempre quello giusto.
 * I testi vengono dalle risorse dell'app (data/words/<lingua>.json, fatto da tools/guides/build.mjs): mai scritti qui.
 */
'use strict';
(() => {
  const G = globalThis.CasaGuides = { screens: {}, guides: {}, order: [], base: '' };
  /** Gli argomenti, nell'ordine dell'elenco. */
  G.topics = ['files', 'documents', 'scan', 'pdf', 'media', 'listen', 'data'];

  /** Uno schermo: { start(k) → stato, draw(s, k) → HTML, act: { nome(s, valore, k) } }. */
  G.screen = (name, def) => { G.screens[name] = def; };
  /** Una guida: { topic, screen, icon, tool?, steps: [...] }. I testi sono guide_<id>, guide_<id>_detail, guide_<id>_<n>, guide_<id>_end. */
  G.guide = (id, def) => { G.guides[id] = Object.assign({ id }, def); G.order.push(id); };

  // i gesti dei passi; [names] sono le chiavi dei testi da mettere nei segnaposto della frase (%1$s…), di solito il nome di un tasto
  G.tap = (at, act, arg, more) => Object.assign({ do: 'tap', at, act, arg }, more);
  /** Un tocco fatto col mouse, in una pagina aperta dal computer: cambia solo la scritta accanto al dito. */
  G.click = (at, act, arg, more) => G.tap(at, act, arg, Object.assign({ say: 'guides_do_click' }, more));
  G.hold = (at, act, arg, more) => Object.assign({ do: 'hold', at, act, arg }, more);
  /** Tocca il campo e scrive [text] una lettera alla volta: [act] riceve il testo scritto fin lì, quindi deve solo impostarlo. */
  G.type = (at, act, text, more) => Object.assign({ do: 'type', at, act, arg: text }, more);
  /** Trascina da [at] a [to]; con [from] numerico l'azione riceve i valori di mezzo mentre il dito si muove. */
  G.drag = (at, to, act, arg, more) => Object.assign({ do: 'drag', at, to, act, arg }, more);
  /** Scorre di [px] l'elemento con data-scroll="[key]". */
  G.scroll = (key, px, more) => Object.assign({ do: 'scroll', at: `[data-scroll="${key}"]`, key, arg: px }, more);
  /** I selettori dei bersagli: per nome (data-t) o per azione (data-a). */
  G.T = t => `[data-t="${t}"]`;
  G.A = a => `[data-a="${a}"]`;

  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  G.esc = esc;

  /** Un'icona di ui/Icons.kt, presa da data/base.js. */
  const ico = (name, size) => {
    const i = G.icons[name];
    if (!i) throw Error('manca l\'icona ' + name);
    const [kind, d, w] = i;
    return `<svg viewBox="0 0 24 24" aria-hidden="true"${size ? ` style="width:${size}px;height:${size}px"` : ''} ${kind == 'stroke'
      ? `fill="none" stroke="currentColor" stroke-width="${w}" stroke-linecap="round" stroke-linejoin="round"` : 'fill="currentColor"'}><path d="${d}"/></svg>`;
  };

  /**
   * Quello che serve agli schermi per disegnare: i testi dell'app (w, n), i dati di prova (d), le icone, e i pezzi che ogni schermata di
   * CasaDoc ha uguali. Tutto quello che esce da qui è già HTML sicuro.
   */
  G.context = ({ lang, words, demo }) => {
    const rules = new Intl.PluralRules(lang), num = new Intl.NumberFormat(lang);
    // come String.format di Android con %d: cifre senza separatori
    const value = v => esc(v ?? '');
    // i segnaposto di Android: %1$s, %2$d, %%
    const fill = (t, a) => esc(t).replace(/%(?:(\d+)\$)?([sd%])/g, (m, i, c) => c == '%' ? '%' : value(a[(i || 1) - 1]));
    const k = {
      lang, d: demo, ico, esc,
      has: key => key in words,
      /** Il testo [key] delle risorse, con i segnaposto riempiti. */
      w(key, ...a) {
        const t = words[key];
        if (typeof t != 'string') throw Error('manca il testo ' + key);
        return fill(t, a);
      },
      /** Un plurale: [count] è il primo segnaposto. */
      n(key, count, ...a) {
        const t = words[key];
        if (!t || typeof t != 'object') throw Error('manca il plurale ' + key);
        return fill(t[rules.select(count)] ?? t.other, [count, ...a]);
      },
      /** Un'immagine di prova (img/<name>.webp, da tools/guides/media.py). */
      img: name => `${G.base}img/${name}.webp`,
      /** Gli attributi di un elemento che si tocca: azione, valore, pressione lunga, nome per i bersagli. */
      on(act, v, o = {}) {
        let a = act ? ` data-a="${act}"` : '';
        if (v != null) a += ` data-v="${esc(v)}"`;
        if (o.hold) a += ` data-h="${o.hold}"`;
        if (o.t != null) a += ` data-t="${esc(o.t)}"`;
        if (o.disabled) a += ' disabled';
        return a;
      },
      status: () => '<div class="st">9:30<i></i></div>',
      /** Un tasto rotondo con l'icona; [label] è già un testo (k.w). */
      btn: (act, icon, label, v, o = {}) => `<button class="ib"${k.on(act, v, o)} aria-label="${label}">${ico(icon)}</button>`,
      /** La barra in alto: Indietro (se c'è [back]: un'azione, o l'HTML di un altro tasto), il titolo, i tasti. */
      top: (back, title, buttons = '', cls = '') => `<div class="top${cls ? ' ' + cls : ''}">${!back ? '<span style="width:12px"></span>' : back[0] == '<' ? back : k.btn(back, 'Back', k.w('common_back'))}<b>${title}</b>${buttons}</div>`,
      /** La barra in basso delle parti dell'app; [at] è quella accesa (0 Documenti … 3 Strumenti). */
      nav: at => `<div class="nav">${[['Document', 'common_documents'], ['Phone', 'common_phone'], ['App', 'common_apps'], ['Tool', 'tools_title']]
        .map(([i, l], x) => `<div class="${x == at ? 'me' : ''}"><div class="p">${ico(i)}</div>${k.w(l)}</div>`).join('')}</div>`,
      /** Una riga di un elenco: { t, a, v, h, icon | thumb, kind (a, g), title, sub, on, fresh, end }. */
      row: r => `<button class="row${r.on ? ' on' : ''}${r.fresh ? ' in' : ''}"${k.on(r.a, r.v, { hold: r.h, t: r.t })}>${r.on ? `<div class="ic">${ico('Check')}</div>`
        : r.thumb ? `<img class="ic" src="${r.thumb}" alt="">` : `<div class="ic${r.kind ? ' ' + r.kind : ''}">${ico(r.icon || 'File')}</div>`}<span><b>${r.title}</b>${r.sub ? `<small>${r.sub}</small>` : ''}</span>${r.end || ''}</button>`,
      toast: s => s.toast ? `<div class="toast" role="status">${s.toast}</div>` : '',
      /** Una tastiera finta, solo da guardare. */
      keyboard: () => `<div class="kb" aria-hidden="true">${['qwertyuiop', 'asdfghjkl', 'zxcvbnm'].map(r => `<div>${[...r].map(c => `<i>${c}</i>`).join('')}</div>`).join('')}<div><i>,</i><i class="w"></i><i>.</i></div></div>`,
    };
    return k;
  };

  /** Il nome del gesto, scritto accanto al dito: senza, un tocco si confonde col dito che si sposta. */
  const GESTURES = { tap: 'guides_do_tap', type: 'guides_do_tap', hold: 'guides_do_hold', drag: 'guides_do_drag', scroll: 'guides_do_scroll' };

  /** Il telefono finto: uno stato, un disegno e le azioni dello schermo [screen]. Lo toccano il dito delle guide e le dita vere. */
  class Phone {
    constructor(host, screen, k, o = {}) {
      this.def = G.screens[screen];
      if (!this.def) throw Error('manca lo schermo ' + screen);
      Object.assign(this, { k, onTouch: o.onTouch, onDo: o.onDo });
      host.innerHTML = '<div class="cg-frame"><div class="cg-fit"><div class="cg-scr"><div data-body></div><div class="finger"><i class="dot"></i><svg class="ring" viewBox="0 0 64 64" aria-hidden="true"><circle cx="32" cy="32" r="29"/><circle cx="32" cy="32" r="29" pathLength="100"/></svg></div><div class="tip" aria-hidden="true"></div></div></div></div>';
      this.fit = host.querySelector('.cg-fit');
      this.el = host.querySelector('.cg-scr');
      this.body = this.el.firstChild;
      this.f = this.el.querySelector('.finger');
      this.tip = this.el.lastChild;
      this.resize(o.width || 288);
      this.reset();
      this.draw();
      this.listen();
    }

    resize(width) {
      this.z = width / 360;
      this.fit.style.cssText = `width:${width}px;height:${760 * this.z}px`;
      this.el.style.transform = `scale(${this.z})`;
    }

    reset() {
      this.s = Object.assign({ toast: '', fresh: [], scroll: {} }, this.def.start(this.k));
    }

    /** Esegue l'azione [a]: le prende dallo schermo, più «scroll» che sposta un elenco. */
    apply(a, v) {
      this.s.toast = '';
      this.s.fresh = [];
      if (a == 'scroll') {
        this.s.scroll[v[0]] = Math.max(0, (this.s.scroll[v[0]] || 0) + v[1]);
        return;
      }
      const f = this.def.act[a];
      if (!f) throw Error('manca l\'azione ' + a);
      f.call(this.def.act, this.s, v, this.k);
    }

    do(a, v) {
      this.apply(a, v);
      this.draw();
      clearTimeout(this.tt);
      if (this.s.toast) this.tt = setTimeout(() => { this.s.toast = ''; this.s.fresh = []; this.draw(); }, 2600);
      this.onDo?.();
    }

    draw() {
      // lo scorrimento è già nello stato: lo tiene aggiornato l'ascolto di «scroll», e rifacendo i passi lo rimette chi scorre
      const fo = document.activeElement, mine = this.body.contains(fo) && fo;
      const key = mine && (mine.dataset.in ? `[data-in="${mine.dataset.in}"]` : mine.dataset.t ? G.T(mine.dataset.t)
        : mine.dataset.a ? `[data-a="${mine.dataset.a}"]${mine.dataset.v != null ? `[data-v="${CSS.escape(mine.dataset.v)}"]` : ''}` : null);
      this.body.innerHTML = this.def.draw(this.s, this.k);
      for (const l of this.body.querySelectorAll('[data-scroll]')) l.scrollTop = this.s.scroll[l.dataset.scroll] || 0;
      const back = key && this.body.querySelector(key);
      if (back) {
        back.focus({ preventScroll: true });
        if (back.setSelectionRange) back.setSelectionRange(back.value.length, back.value.length);
      }
    }

    /** Il punto in cui il dito tocca [q], nelle misure dello schermo finto (360 di larghezza). */
    where(q, low) {
      const t = this.body.querySelector(q);
      if (!t) throw Error('manca il bersaglio ' + q);
      const r = t.getBoundingClientRect(), o = this.el.getBoundingClientRect(), z = o.width / 360;
      return [(r.left + Math.min(r.width / 2, 130 * z) - o.left) / z, (r.top + r.height * (low ? 0.75 : 0.5) - o.top) / z];
    }

    /** Mette il dito in [x, y]; l'etichetta gli sta sopra, o sotto quando in alto non c'è posto, senza uscire dallo schermo. */
    point([x, y]) {
      this.at = [x, y];
      this.f.style.transform = `translate(${x}px,${y}px)`;
      const half = this.tip.offsetWidth / 2 + 8, h = this.tip.offsetHeight;
      this.tip.style.transform = `translate(${Math.min(360 - half, Math.max(half, x))}px,${y < h + 70 ? y + 42 : y - h - 42}px) translateX(-50%)`;
    }

    /** L'etichetta del gesto del passo [step] (o [step.say], se ne ha una sua); senza, la toglie. */
    label(step) {
      if (step) {
        this.tip.textContent = G.plain(this.k.w(step.say ?? GESTURES[step.do]));
        this.point(this.at);
      }
      this.tip.classList.toggle('on', !!step);
    }

    /** Il dito sparisce, con la sua etichetta. */
    lift() {
      this.body.querySelector('.hit')?.classList.remove('hit');
      this.f.className = 'finger';
      this.f.style.opacity = 0;
      this.label();
    }

    // le dita vere: toccare, tenere premuto (o il tasto del menu, col mouse il destro), trascinare, scrivere
    listen() {
      let timer, held = 0, x, y, from;
      const stop = () => clearTimeout(timer);
      const el = this.el;
      el.addEventListener('pointerdown', e => {
        if (!e.isTrusted) return;
        this.onTouch?.();
        held = 0; x = e.clientX; y = e.clientY;
        stop();
        const h = e.target.closest('[data-h]');
        from = e.target.closest('[data-drag],[data-slide]');
        if (h) timer = setTimeout(() => { held = 1; this.do(h.dataset.h, h.dataset.v); }, 450);
        if (from?.dataset.slide) el.setPointerCapture(e.pointerId);
      });
      el.addEventListener('pointermove', e => {
        if (Math.hypot(e.clientX - x, e.clientY - y) > 9) stop();
        if (from?.dataset.slide && e.buttons) {
          const r = (from.closest('[data-track]') || from.parentNode).getBoundingClientRect();
          this.do(from.dataset.slide, Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)));
          held = 1;
        }
      });
      el.addEventListener('pointerup', e => {
        stop();
        if (from?.dataset.drag && Math.hypot(e.clientX - x, e.clientY - y) > 9) {
          const to = document.elementFromPoint(e.clientX, e.clientY)?.closest('[data-drop]');
          if (to) { held = 1; this.do(from.dataset.drag, [from.dataset.v, to.dataset.drop]); }
        }
        from = null;
      });
      for (const n of ['pointercancel', 'pointerleave']) el.addEventListener(n, () => { stop(); });
      el.addEventListener('contextmenu', e => {
        e.preventDefault();
        const h = e.target.closest('[data-h]');
        if (h && !held) { this.onTouch?.(); held = e.button >= 0 && e.pointerType ? 1 : 0; this.do(h.dataset.h, h.dataset.v); }
      });
      el.addEventListener('click', e => {
        this.onTouch?.();
        if (held) { held = 0; return; }
        const r = e.target.closest('[data-a]');
        if (r && !r.disabled) this.do(r.dataset.a, r.dataset.v);
      });
      el.addEventListener('input', e => { const i = e.target.closest('[data-in]'); if (i) this.do(i.dataset.in, i.value); });
      el.addEventListener('scroll', e => { const l = e.target.dataset?.scroll; if (l) this.s.scroll[l] = e.target.scrollTop; }, true);
    }
  }
  G.Phone = Phone;

  // un'attesa che si ferma con la pausa e muore con la guida; senza schermo requestAnimationFrame tace, e l'animazione aspetta
  const wait = (ms, o) => new Promise((ok, no) => {
    let spent = 0, last = performance.now();
    const f = now => {
      if (o.dead) return no('stop');
      if (!o.paused) spent += now - last;
      last = now;
      o.tick?.(Math.min(1, spent / ms));
      spent >= ms ? ok() : requestAnimationFrame(f);
    };
    requestAnimationFrame(f);
  });
  const ease = t => t < .5 ? 2 * t * t : 1 - (2 - 2 * t) ** 2 / 2;

  /**
   * La frase del passo [n] di [g], o quella della fine (guide_<id>_end, coi nomi di [g.endNames]). I nomi riempiono i segnaposto: una chiave
   * dei testi dell'app, o una funzione che riceve il contesto, per un nome che ha a sua volta un segnaposto (una funzione del contesto che chiama k.w con la chiave e il valore).
   */
  G.sentence = (k, g, n) => {
    const names = (n >= g.steps.length ? g.endNames : g.steps[n].names) || [];
    return k.w(n >= g.steps.length ? `guide_${g.id}_end` : `guide_${g.id}_${n + 1}`, ...names.map(x => typeof x == 'function' ? G.plain(x(k)) : G.plain(k.w(x))));
  };
  // i nomi entrano nella frase come testo: k.w li dà già in HTML, e la frase li ripasserebbe da esc
  G.plain = html => html.replace(/&(amp|lt|gt|quot|#39);/g, (m, e) => ({ amp: '&', lt: '<', gt: '>', quot: '"', '#39': "'" })[e]);

  /** Il valore di un passo: una funzione riceve il contesto, per i testi che cambiano con la lingua dei dati di prova. */
  const value = (step, k) => typeof step.arg == 'function' ? step.arg(k) : step.arg;

  /** Una guida che gira su [phone]. [show] riceve la guida a ogni cambiamento; con [still] il dito non si muove: si va avanti a mano. */
  class Guide {
    constructor(phone, id, show, still) {
      this.g = G.guides[id];
      if (!this.g) throw Error('manca la guida ' + id);
      Object.assign(this, { p: phone, show, still: !!still, n: 0 });
      this.N = this.g.steps.length;
      phone.el.classList.toggle('cg-still', this.still);
      this.run(0);
    }

    say(n = this.n) { return G.sentence(this.p.k, this.g, n); }

    // fa il passo senza farlo vedere
    quietly(st) {
      const v = value(st, this.p.k);
      if (st.do == 'scroll' && !st.act) this.p.apply('scroll', [st.key, v]);
      else if (st.act) this.p.apply(st.act, v);
    }

    /** Riparte dal passo [n]: rifà i precedenti senza farli vedere. */
    run(n) {
      if (this.o) this.o.dead = 1;
      const o = this.o = { paused: this.o?.paused && !this.mine };
      Object.assign(this, { mine: 0, n, done: 0 });
      const p = this.p;
      clearTimeout(p.tt);
      p.reset();
      for (const st of this.g.steps.slice(0, n)) this.quietly(st);
      p.s.toast = '';
      p.s.fresh = [];
      p.draw();
      p.lift();
      this.play(o).catch(e => { if (e != 'stop') throw e; });
    }

    async play(o) {
      const p = this.p, f = p.f, k = p.k;
      if (this.still) {
        // senza animazioni il dito aspetta già sul punto del passo
        if (this.n < this.N) {
          const st = this.g.steps[this.n];
          p.point(p.where(st.at, st.do == 'scroll'));
          p.label(st);
          f.style.opacity = 1;
        } else this.done = 1;
        return this.show(this);
      }
      let at = this.at || [190, 640];
      const go = async (to, ms, live) => {
        const from = at;
        o.tick = t => {
          const e = ease(t);
          p.point([from[0] + (to[0] - from[0]) * e, from[1] + (to[1] - from[1]) * e]);
          live?.(e);
        };
        await wait(ms, o);
        o.tick = null;
        at = this.at = to;
      };
      for (; this.n < this.N; this.n++) {
        this.show(this);
        const st = this.g.steps[this.n], v = value(st, k);
        await wait(700, o);
        f.style.opacity = 1;
        await go(p.where(st.at, st.do == 'scroll'), 850);
        // arriva, dice che gesto fa, preme: tre momenti staccati, così il tocco non si perde nel movimento
        p.label(st);
        await wait(450, o);
        // un tocco è leggero, la pressione lunga si fa sentire
        f.classList.toggle('light', st.do == 'tap' || st.do == 'type');
        f.classList.add('press');
        const hit = st.do != 'scroll' && p.body.querySelector(st.at);
        if (hit) hit.classList.add('hit');
        // l'onda dice quando avviene il tocco: subito per chi tocca, alla fine dell'anello per chi tiene premuto; trascinando non c'è
        if (st.do == 'tap' || st.do == 'type') f.classList.add('wave');
        if (st.do == 'hold') {
          f.classList.add('hold');
          const ring = f.querySelector('circle+circle');
          o.tick = t => { ring.style.strokeDashoffset = 100 - t * 100; };
          await wait(800, o);
          o.tick = null;
          f.classList.remove('hold');
        } else if (st.do == 'drag') {
          await wait(200, o);
          await go(p.where(st.to), 950, typeof st.from == 'number' ? e => p.do(st.act, st.from + (v - st.from) * e) : null);
        } else if (st.do == 'scroll') {
          const l = p.body.querySelector(st.at), start = l.scrollTop, to = [at[0], at[1] - Math.min(Math.abs(v), l.clientHeight * .5) * Math.sign(v)];
          await go(to, 900, e => { l.scrollTop = start + v * e; });
          p.s.scroll[st.key] = l.scrollTop;
        } else await wait(380, o);
        f.classList.remove('press');
        if (st.do == 'hold') f.classList.add('wave');
        if (hit) hit.classList.remove('hit');
        // il dito si alza, e solo dopo si vede che cosa ha fatto
        if (st.do == 'tap' || st.do == 'type') await wait(160, o);
        if (st.do == 'type') {
          p.do(st.act, '');
          await wait(450, o);
          p.lift();
          for (let i = 1; i <= v.length; i++) {
            p.do(st.act, v.slice(0, i));
            await wait(110, o);
          }
          await wait(500, o);
        } else if (st.act) p.do(st.act, v);
        await wait(500, o);
        p.label();
        await wait(600, o);
        f.classList.remove('wave');
      }
      p.lift();
      this.done = 1;
      this.show(this);
    }

    pause(v) { this.o.paused = v; this.show(this); }

    /** Una mano vera tocca il telefono: la guida si ferma e lascia fare. */
    take() {
      if (this.mine) return;
      this.mine = 1;
      this.o.dead = 1;
      this.p.lift();
      this.show(this);
    }

    kill() { this.o.dead = 1; }

    /** I comandi: play (ferma, riprende, rivede), next, prev. */
    cmd(c) {
      const last = this.N - 1;
      if (c == 'play') {
        if (this.done) this.run(0);
        else if (this.mine) this.run(Math.min(this.n, last));
        else if (this.still) this.run(this.n + 1);
        else this.pause(!this.o.paused);
      } else if (c == 'prev') this.run(Math.max(0, Math.min(this.n, this.N) - 1));
      else if (c == 'next') this.run(Math.min(this.n + 1, this.N));
    }

    /** Lo stato da mostrare fuori dal telefono. */
    get state() {
      const t = document.createElement('i');
      t.innerHTML = this.say();
      return { n: this.n, total: this.N, done: !!this.done, mine: !!this.mine, paused: !!this.o?.paused, still: this.still, say: t.textContent };
    }
  }
  G.Guide = Guide;

  /** Dà a [el] i colori del tema chiaro o scuro (data/base.js, da ui/Theme.kt). */
  G.paint = (el, dark) => {
    for (const [n, c] of Object.entries(G.theme[dark ? 'dark' : 'light'])) el.style.setProperty('--' + n, c);
  };

  /** Carica i moduli di schermi e guide (data/base.js li elenca), uno dopo l'altro. */
  // si scaricano tutti insieme; async = false li fa eseguire comunque nell'ordine dell'elenco
  G.load = () => Promise.all(G.parts.map(part => new Promise((ok, no) => {
    const s = document.createElement('script');
    s.src = G.base + part;
    s.async = false;
    s.onload = ok;
    s.onerror = () => no(Error('non si carica ' + part));
    document.head.append(s);
  })));

  /** I testi e i dati di prova di una lingua: i dati ci sono in italiano e in inglese. */
  G.words = async lang => {
    const get = async p => (await fetch(G.base + p)).json();
    const [words, demo] = await Promise.all([get(`data/words/${lang}.json`), get(`data/demo/${lang == 'it' ? 'it' : 'en'}.json`)]);
    return G.context({ lang, words, demo });
  };

  /** Le guide di un argomento, nell'ordine in cui sono scritte. */
  G.of = topic => G.order.filter(id => G.guides[id].topic == topic);
})();
