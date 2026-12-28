/*
 * L'editor di foto a livelli (ui/photoedit/PhotoEditorScreen.kt, FilterPanel.kt, DrawPanels.kt), aperto dal ritocco (ui/retouch/PhotoRetouchScreen.kt):
 * un filtro, un testo sulla foto e il salvataggio.
 */
'use strict';
(() => {
  const G = CasaGuides;
  const own = d => `<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`;
  // le icone che stanno in ui/photoedit e in ui/retouch/RetouchParts.kt, e non in Icons.kt
  const CROP = 'M7 2v13q0 2 2 2h13M2 7h13q2 0 2 2v13', COLORS = 'M4 7h9M19 7h1M4 17h1M11 17h9M19 7a3 3 0 1 1-6 0 3 3 0 1 1 6 0M11 17a3 3 0 1 1-6 0 3 3 0 1 1 6 0';
  const LAYERS = 'M12 3 3 8l9 5 9-5zM3 12.500l9 5 9-5M3 17l9 5 9-5', MOVE = 'M12 3v18M3 12h18M9 6l3-3 3 3M9 18l3 3 3-3M6 9l-3 3 3 3M18 9l3 3-3 3';
  const FILTERS = 'M16 9a5 5 0 1 1-10 0 5 5 0 1 1 10 0M12.500 15.500a5 5 0 1 0 5-5M6.500 10.500a5 5 0 1 0 5 5', TEXT = 'M5 7V4h14v3M12 4v16M9 20h6';
  const TOOLS = [['layers', LAYERS, 'photoedit_layers'], ['move', MOVE, 'photoedit_move'], ['filters', FILTERS, 'photoedit_filters'], ['adjust', COLORS, 'photoedit_adjust'], ['text', TEXT, 'photoedit_text']];
  // i filtri che si vedono nella striscia, imitati coi filtri CSS
  const MOODS = [['', 'photoedit_filter_none', 'none'], ['vivid', 'photoedit_mood_vivid', 'saturate(1.6) contrast(1.08)'], ['golden', 'photoedit_mood_golden', 'sepia(.45) saturate(1.7) brightness(1.06)'],
    ['mono', 'photoedit_mood_mono', 'grayscale(1) contrast(1.1)'], ['faded', 'photoedit_mood_faded', 'saturate(.55) contrast(.8) brightness(1.12)']];
  const dark = () => Object.entries(G.theme.dark).map(([n, c]) => `--${n}:${c}`).join(';');
  const picture = s => `<img src="${s.img}" alt="" style="filter:${MOODS.find(m => m[0] == s.mood)[2]}">`;

  const top = (s, k, title) => `<div class="pe-top">${k.btn('none', 'Back', k.w('common_close'))}<b>${title}</b>${k.btn('none', 'Undo', k.w('document_undo'), null, { disabled: !s.mood && !s.words })}`
    + `${k.btn('none', 'Redo', k.w('document_redo'), null, { disabled: true })}<button class="btn"${k.on('save', null, { disabled: !s.mood && !s.words, t: 'save' })}>${k.w('common_save')}</button></div>`;

  function simple(s, k) {
    const chip = (on, icon, key) => `<span class="chip${on ? ' on' : ''}">${own(icon)}${k.w(key)}</span>`;
    return top(s, k, k.w('retouch_photo')) + `<div class="pe-area"><div class="pe-photo">${picture(s)}</div></div>`
      + `<div class="pe-panel"><button class="btn pe-adv"${k.on('advanced', null, { t: 'advanced' })}>${own(LAYERS)}${k.w('photoedit_advanced')}</button>`
      + `<div class="pe-row">${chip(1, CROP, 'retouch_crop')}${chip(0, FILTERS, 'photoedit_filters')}${chip(0, COLORS, 'retouch_colors')}</div></div>`;
  }

  function advanced(s, k) {
    const words = s.words ? `<div class="pe-words">${k.esc(s.words)}</div>` : '';
    const spot = s.tool == 'text' && !s.words ? `<button class="pe-spot"${k.on('spot', null, { t: 'spot' })} aria-label="${k.w('photoedit_text_new')}"></button>` : '';
    const panel = s.tool == 'filters'
      ? `<small>${k.w('photoedit_filters_detail')}</small><div class="pe-strip">${MOODS.map(([id, label, f]) => `<button class="${s.mood == id ? 'on' : ''}"${k.on('mood', id, { t: 'm-' + id })}><img src="${s.img}" alt="" style="filter:${f}"><span>${k.w(label)}</span></button>`).join('')}</div>`
      : s.tool == 'text' ? `<small>${k.w('photoedit_text_detail')}</small><div class="pe-row"><button class="btn" data-a="spot">${k.w('photoedit_text_new')}</button></div>` : `<small>${k.w('photoedit_layers_detail')}</small>`;
    const tools = TOOLS.map(([id, icon, label]) => `<button class="${s.tool == id ? 'on' : ''}"${k.on('tool', id, { t: id })}>${own(icon)}<span>${k.w(label)}</span></button>`).join('');
    const ask = s.ask ? `<div class="dialog"><div><h4>${k.w('photoedit_text_new')}</h4><div class="pe-field" data-t="field">${k.esc(s.typing) || `<i>${k.w('photoedit_text')}</i>`}</div>`
      + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb"${k.on('done', null, { disabled: !s.typing })}>${k.w('common_done')}</button></div></div></div>` : '';
    return top(s, k, k.esc(k.d.names.lighthouse)) + `<div class="pe-area"><div class="pe-photo">${picture(s)}${words}${spot}</div></div><div class="pe-panel">${panel}</div><div class="pe-tools">${tools}</div>` + ask;
  }

  const saving = (s, k) => `<div class="dialog"><div><h4>${k.w('photoedit_save_title')}</h4><small>${k.w('photoedit_finished')}</small><div class="pe-row flat"><span class="chip">JPG</span><span class="chip">PNG</span><span class="chip">WebP</span></div>`
    + `<small>${k.w('photoedit_with_layers')}</small><div class="pe-pick on"><b>PSD</b><small>${k.w('photoedit_format_psd_detail')}</small></div>`
    + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb"${k.on('saved')}>${k.w('common_save')}</button></div></div></div>`;

  const STYLE = `<style>
.pe-black{position:absolute;inset:0;display:flex;flex-direction:column;background:#000;color:#fff}
.pe-black .dialog>div{background:var(--surfaceContainerHigh);color:var(--onSurface)}.pe-black small{display:block;font-size:13.5px;line-height:1.4;color:var(--onSurfaceVariant)}
.pe-top{display:flex;align-items:center;gap:2px;padding:4px 12px 4px 4px}.pe-top b{flex:1;min-width:0;font-size:17px;font-weight:500;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.pe-area{flex:1;position:relative;min-height:0}.pe-photo{position:absolute;top:8px;bottom:8px;left:50%;transform:translateX(-50%);aspect-ratio:3/4;overflow:hidden}
.pe-photo>img{width:100%;height:100%;object-fit:cover;display:block;transition:filter .3s}
.pe-words{position:absolute;left:0;right:0;top:14%;padding:0 8px;text-align:center;font-size:26px;font-weight:700;line-height:1.15;color:#fff;text-shadow:0 1px 5px #000a}
.pe-spot{position:absolute!important;left:50%;top:18%;width:64px;height:64px;margin:-32px 0 0 -32px;background:none!important}
.pe-panel{flex:none;padding:12px 16px 10px;background:var(--surfaceContainer);display:grid;gap:10px}.pe-row{display:flex;gap:8px;flex-wrap:wrap}.pe-row .chip svg{width:18px;height:18px}
.pe-adv{justify-self:start;display:flex!important;align-items:center;gap:8px}.pe-adv svg{width:20px;height:20px}
.pe-strip{display:flex;gap:8px;overflow:hidden}.pe-strip button{flex:0 0 74px;padding:3px!important;border-radius:14px;border:2px solid transparent;font-size:12px;text-align:center!important}.pe-strip .on{border-color:var(--primary);color:var(--primary)}
.pe-strip img{width:100%;height:68px;object-fit:cover;border-radius:10px;display:block}.pe-strip span{display:block;margin-top:4px;line-height:1.2;overflow:hidden;text-overflow:ellipsis}
.pe-tools{flex:none;display:flex;padding:4px 4px 22px;background:var(--surfaceContainerHigh)}.pe-tools button{flex:1 1 0;min-width:0;min-height:56px;font-size:12px;text-align:center!important;color:var(--onSurface);overflow:hidden}
.pe-tools svg{display:block;width:24px;height:24px;margin:0 auto 3px}.pe-tools .on{color:var(--primary)}.pe-tools span{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.pe-field{margin-top:8px;min-height:56px;padding:14px;border:2px solid var(--primary);border-radius:8px;font-size:17px}.pe-field i{color:var(--onSurfaceVariant);font-style:normal}
.pe-pick{margin:6px 0 12px;padding:10px 12px;border-radius:14px;background:var(--secondaryContainer);color:var(--onSecondaryContainer)}.pe-row.flat{margin-top:6px}
</style>`;

  G.screen('photo-editor', {
    start: k => ({ view: 'simple', tool: 'layers', mood: '', words: '', typing: '', ask: 0, saving: 0, img: k.img('lighthouse') }),
    draw: (s, k) => `${STYLE}<div class="pe-black" style="${dark()}">${k.status()}${s.view == 'simple' ? simple(s, k) : advanced(s, k)}${s.saving ? saving(s, k) : ''}${k.toast(s)}</div>`,
    act: {
      advanced(s) { s.view = 'advanced'; },
      tool(s, id) { s.tool = id; },
      mood(s, id) { s.mood = id; },
      spot(s) { Object.assign(s, { ask: 1, typing: '' }); },
      field(s, v) { s.typing = v; },
      done(s) { Object.assign(s, { ask: 0, words: s.typing }); },
      cancel(s) { Object.assign(s, { ask: 0, saving: 0 }); },
      save(s) { s.saving = 1; },
      saved(s, v, k) { Object.assign(s, { saving: 0, toast: k.w('library_copy_saved_original_kept') }); },
      none() {},
    },
  });
})();
