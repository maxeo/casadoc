/* «Nascondi i dati» (ui/hide/HideScreen.kt), dal menu di una foto aperta. La foto è un foglio con dati inventati. */
'use strict';
(() => {
  const G = CasaGuides;
  const own = d => `<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`;
  const HIDE = 'M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M7 10h10v4H7z';
  const dark = () => Object.entries(G.theme.dark).map(([n, c]) => `--${n}:${c}`).join(';');
  const CSS = `<style>
.hd{position:absolute;inset:0;display:flex;flex-direction:column;background:#000;color:#fff}.hd .top b{font-size:17px}.hd .dialog>div,.hd .menu{background:var(--surfaceContainerHigh);color:var(--onSurface)}
.hd-area{flex:1;min-height:0;display:grid;place-items:center}.hd-photo{position:relative;width:300px;height:320px;background:linear-gradient(150deg,#9c7a55,#6e5236);overflow:hidden}
.hd-paper{position:absolute;left:24px;top:24px;width:252px;height:272px;background:#fbfaf6;color:#2b2b2b;box-shadow:0 6px 18px #0006;font-size:16px}.hd-paper h5{position:absolute;left:18px;top:16px;margin:0;font-size:19px}.hd-paper p{position:absolute;left:18px;margin:0}
.hd-box{position:absolute!important;border:2px solid var(--primary)!important;background:transparent!important}.hd-box.on{background:#000!important}.hd-pt{position:absolute;width:1px;height:1px}
.hd-panel{flex:none;background:var(--surfaceContainer);color:var(--onSurface);padding:12px 16px 26px;display:grid;gap:10px;font-size:15px}.hd-panel small{font-size:13.5px;color:var(--onSurfaceVariant)}
.hd-row{display:flex;flex-wrap:wrap;gap:8px}.hd-row .chip{min-height:42px;border-color:var(--outline)!important;font-size:14px}.hd-row .chip.on{border-color:transparent!important}.hd-row .chip svg{width:18px;height:18px}
.hd-add{justify-self:start;display:flex!important;align-items:center;gap:8px;min-height:44px;padding:0 18px!important;border:1px solid var(--outline)!important;border-radius:99px!important;color:var(--primary)!important;font-weight:500}.hd-add.on{background:var(--secondaryContainer)!important;color:var(--onSecondaryContainer)!important}
</style>`;
  const LINES = [['Anna', 62], ['555 0142', 96], ['anna@example.com', 130], ['Via dei Fari 12', 186]];
  // i riquadri: [sinistra, alto, larghezza, altezza] nella foto
  const FOUND = { phone: ['hide_phone', 36, 116, 82, 28], email: ['hide_email', 36, 150, 152, 28] }, DRAWN = [34, 204, 132, 34];

  const photo = (s, k, boxes) => {
    const box = (id, [x, y, w, h], on) => `<button class="hd-box${on ? ' on' : ''}"${k.on('toggle', id, { t: 'box-' + id })} style="left:${x}px;top:${y}px;width:${w}px;height:${h}px" aria-label="${id}"></button>`;
    return `<div class="hd-photo"${boxes ? ' data-drag' : ''}><div class="hd-paper"><h5>${k.esc(k.d.names.trip)}</h5>${LINES.map(([t, y]) => `<p style="top:${y}px">${t}</p>`).join('')}</div>`
      + (boxes ? Object.entries(FOUND).map(([id, f]) => box(id, f.slice(1), !s.shown.includes(id))).join('') + (s.drawn ? box('drawn', DRAWN, true) : '') + `<span class="hd-pt" data-t="from" style="left:${DRAWN[0]}px;top:${DRAWN[1]}px"></span><span class="hd-pt" data-t="to" style="left:${DRAWN[0] + DRAWN[2]}px;top:${DRAWN[1] + DRAWN[3]}px"></span>` : '') + '</div>';
  };

  G.screen('hide', {
    start: () => ({ at: 'photo', menu: false, shown: [], drawn: false, adding: false, ask: false }),
    act: {
      none() {},
      more(s) { s.menu = !s.menu; },
      hide(s) { Object.assign(s, { at: 'hide', menu: false }); },
      back(s) { s.at = 'photo'; },
      toggle(s, id) { if (FOUND[id]) s.shown = s.shown.includes(id) ? s.shown.filter(x => x != id) : [...s.shown, id]; },
      add(s) { s.adding = !s.adding; },
      draw(s) { Object.assign(s, { drawn: true, adding: false }); },
      save(s) { s.ask = true; },
      cancel(s) { s.ask = false; },
      saved(s, v, k) { Object.assign(s, { ask: false, at: 'photo', toast: k.w('hide_saved') }); },
    },
    draw(s, k) {
      if (s.at == 'photo') return `${CSS}<div class="hd" style="${dark()}">${k.status()}<div class="top">${k.btn('none', 'Back', k.w('common_back'))}<b>${k.esc(k.d.names.trip)}.jpg</b>${k.btn('none', 'Share', k.w('common_share'))}${k.btn('more', 'More', k.w('common_more'), null, { t: 'more' })}</div>`
        + `<div class="hd-area">${photo(s, k)}</div>${s.menu ? `<div class="menu"><button data-a="none">${k.ico('Retouch', 22)}${k.w('retouch_photo')}</button><button${k.on('hide', null, { t: 'hide' })}>${own(HIDE)}${k.w('hide_data')}</button><button data-a="none">${k.ico('Print', 22)}${k.w('common_print')}</button></div>` : ''}${k.toast(s)}</div>`;
      const chip = (id, label, icon, on) => `<button class="chip${on ? ' on' : ''}"${k.on(id == 'drawn' ? 'none' : 'toggle', id, { t: id })}>${k.ico(icon)}${k.w(label)}</button>`;
      return `${CSS}<div class="hd" style="${dark()}">${k.status()}<div class="top">${k.btn('back', 'Back', k.w('common_close'))}<b>${k.w('hide_data')}</b>${k.btn('none', 'Undo', k.w('document_undo'))}<button class="btn"${k.on('save', null, { t: 'save' })} style="margin-right:8px">${k.w('common_save')}</button></div>`
        + `<div class="hd-area">${photo(s, k, true)}</div><div class="hd-panel"><div>${k.w('hide_found', 2)}</div><div class="hd-row"><span class="chip on">${k.w('hide_solid')}</span><span class="chip">${k.w('hide_pixels')}</span><span class="chip">${k.w('hide_blur')}</span></div>`
        + `<div class="hd-row">${Object.entries(FOUND).map(([id, f]) => chip(id, f[0], s.shown.includes(id) ? 'Eye' : 'EyeOff', !s.shown.includes(id))).join('')}${s.drawn ? chip('drawn', 'hide_drawn', 'Edit', false) : ''}</div><small>${s.adding ? k.w('hide_draw') : k.w('hide_hint')}</small>`
        + `<button class="hd-add${s.adding ? ' on' : ''}"${k.on('add', null, { t: 'add' })}>${k.ico('Add', 20)}${k.w('hide_add')}</button></div>`
        + (s.ask ? `<div class="dialog"><div><h4>${k.w('retouch_save_title')}</h4><div style="font-size:14.5px;line-height:1.4">${k.w('hide_save_text')}</div><div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb"${k.on('saved', null, { t: 'saved' })}>${k.w('common_save')}</button></div></div></div>` : '') + '</div>';
    },
  });
})();
