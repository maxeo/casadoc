/*
 * L'editor audio (ui/soundedit/SoundEditorScreen.kt e SoundSheets.kt): si parte dall'ascolto, col menu aperto. L'onda scorre sotto la
 * linea ferma; è inventata, e sempre la stessa.
 */
'use strict';
(() => {
  const G = CasaGuides, LONG = 24, PX = 30;
  const own = d => `<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`;
  const SPLIT = 'M12 3v18M8 8l-4 4 4 4M16 8l4 4-4 4', RANGE = 'M6 4H3v16h3M18 4h3v16h-3M8 12h8', EDIT = 'M3 9v5M7 5v13M11 8v7M15 4v8M19 7v3M13 21l.800-3.200 5.700-5.700 2.400 2.400-5.700 5.700z';
  const dark = () => Object.entries(G.theme.dark).map(([n, c]) => `--${n}:${c}`).join(';');
  const clock = t => `${Math.floor(t / 60)}:${String(Math.round(t % 60)).padStart(2, '0')}`;
  const wave = (() => {
    let d = '';
    for (let x = 2; x < LONG * PX; x += 5) {
      const h = Math.max(3, 70 * Math.abs(Math.sin(x / 47) * Math.sin(x / 13 + 1) * .8 + Math.sin(x / 5) * .2));
      d += `M${x} ${80 - h}V${80 + h}`;
    }
    return `<svg viewBox="0 0 ${LONG * PX} 160" aria-hidden="true" preserveAspectRatio="none" style="width:${LONG * PX}px;height:160px"><path d="${d}" stroke="currentColor" stroke-width="3" stroke-linecap="round"/></svg>`;
  })();
  const CSS = `<style>
.sd{position:absolute;inset:0;display:flex;flex-direction:column;background:var(--background);color:var(--onBackground)}
.sd-c{flex:1;display:grid;place-content:center;justify-items:center;gap:20px;text-align:center}.sd-c>div{width:220px;height:220px;border-radius:24px;background:var(--primaryContainer);color:var(--onPrimaryContainer);display:grid;place-items:center}.sd-c>div svg{width:80px;height:80px}.sd-c b{font-size:20px;font-weight:500}
.sd-go{display:flex;align-items:center;justify-content:center;gap:18px;padding:10px 0 20px;flex:none}.sd-go i{width:64px;height:64px;border-radius:50%;background:var(--primary);color:var(--onPrimary);display:grid;place-items:center}
.sd-strip{position:relative;height:184px;overflow:hidden;background:var(--surfaceContainerLow);flex:none}.sd-run{position:absolute;top:12px;height:160px;color:var(--primary);background:var(--surfaceContainerHigh);border-radius:8px;overflow:hidden}.sd-run>svg{width:auto;position:absolute;top:0}
.sd-head{position:absolute;left:179px;top:0;bottom:0;width:2px;background:#fff;pointer-events:none}.sd-at{position:absolute;width:1px;height:1px;top:92px}.sd-mark{position:absolute;top:12px;height:160px;border:2px solid #F2B33D;background:#F2B33D44;border-radius:6px}
.sd-tools{display:flex;background:var(--surfaceContainer);padding:4px 2px 24px;flex:none}.sd-tools button{flex:1 1 0;min-width:0;min-height:64px;display:grid;justify-items:center;align-content:center;gap:4px;font-size:12px;color:var(--primary);text-align:center!important;line-height:1.15}
.menu button svg{width:22px;height:22px;flex:none}
</style>`;

  const listen = (s, k) => {
    const entry = (act, icon, text) => `<button${k.on(act, null, { t: act == 'none' ? null : act })}>${icon}${text}</button>`;
    return k.status() + k.top('none', k.esc(k.d.names.song), k.btn('menu', 'More', k.w('common_more'))) + `<div class="sd-c"><div>${k.ico('Music')}</div><b>${k.esc(k.d.names.song)}</b></div>`
      + `<div class="sd-go"><i>${k.ico('Play')}</i></div>${s.menu ? `<div class="menu">${entry('none', k.ico('Share', 22), k.w('common_share'))}${entry('cut', own(EDIT), k.w('sound_edit'))}${entry('none', k.ico('Convert', 22), k.w('convert_action'))}</div>` : ''}`;
  };

  /** [s.pos], [s.a] e [s.b] sono secondi del pezzo che resta, che va da [s.from] per [s.long]. */
  const editor = (s, k) => {
    const tool = (act, icon, key) => `<button${k.on(act, null, { t: act == 'none' ? null : act })}>${icon}<span>${k.w(key)}</span></button>`;
    const tools = s.b != null ? tool('keep', own(RANGE), 'sound_keep_span') + tool('none', k.ico('Copy'), 'studio_copy') + tool('none', k.ico('Trash'), 'studio_remove') + tool('clear', k.ico('Close'), 'studio_leave')
      : tool('none', own(SPLIT), 'studio_split') + tool('mark', own(RANGE), s.a != null ? 'studio_mark_end' : 'studio_mark') + tool('none', k.ico('Add'), 'studio_add') + tool('none', k.ico('Edit'), 'sound_overview');
    const end = s.b ?? s.pos, left = 180 - s.pos * PX;
    const mark = s.a != null ? `<i class="sd-mark" style="left:${left + Math.min(s.a, end) * PX}px;width:${Math.max(2, Math.abs(end - s.a) * PX)}px"></i>` : '';
    const name = `${k.esc(k.d.names.song)} (${k.w('sound_suffix')})`;
    const sheet = s.sheet ? `<div class="sheet"><div style="padding:10px 24px 32px"><h4 style="margin:4px 0 14px">${k.w('saveas_title')}</h4><div style="display:flex;gap:6px;flex-wrap:wrap">${['M4A', 'MP3', 'OPUS', 'FLAC', 'WAV'].map((x, i) => `<span class="chip${i ? '' : ' on'}">${x}</span>`).join('')}</div>`
      + `<div style="border:1px solid var(--outline);border-radius:10px;padding:14px;margin:16px 0 10px">${name}</div><div style="font-size:14px;color:var(--onSurfaceVariant);margin-bottom:16px">${k.w('sound_save_detail', clock(s.long), '134 kB')}</div>`
      + `<button class="btn wide"${k.on('save', null, { t: 'save' })}>${k.w('common_save')}</button></div></div>` : '';
    return `<div class="sd" style="${dark()}">${k.status()}<div class="top">${k.btn('back', 'Back', k.w('common_back'))}<b style="font-size:16px">${k.esc(k.d.names.song)}</b>${k.btn('none', 'Undo', k.w('document_undo'))}<button class="btn" style="margin-right:8px"${k.on('ask', null, { t: 'ask' })}>${k.w('common_save')}</button></div>`
      + `<div style="flex:1;display:flex;flex-direction:column;justify-content:center;gap:12px"><div style="padding:0 16px;font-size:16px">${clock(s.pos)} / ${clock(s.long)}</div><div class="sd-strip" data-drag><div class="sd-run" style="left:${left}px;width:${s.long * PX}px"><span style="position:absolute;left:${-s.from * PX}px">${wave}</span></div>${mark}<i class="sd-head"></i>`
      + `<span class="sd-at" data-t="right" style="left:320px"></span><span class="sd-at" data-t="near" style="left:140px"></span><span class="sd-at" data-t="far" style="left:80px"></span></div><div style="padding:0 16px;font-size:14px;color:var(--onSurfaceVariant)">${k.w('sound_hint')}</div></div>`
      + `<div class="sd-go"><i>${k.ico('Play')}</i></div><div class="sd-tools">${tools}</div>${k.toast(s)}${sheet}</div>`;
  };

  G.screen('sound', {
    start: () => ({ at: 'listen', menu: true, pos: 0, from: 0, long: LONG, a: null, b: null, sheet: false }),
    act: {
      none() {},
      menu(s) { s.menu = !s.menu; },
      cut(s) { s.at = 'edit'; },
      back(s) { s.at = 'listen'; s.menu = false; },
      seek(s, v) { s.pos = v; },
      mark(s, v, k) {
        if (s.a == null) s.a = s.pos;
        else if (Math.abs(s.pos - s.a) < 1) s.toast = k.w('studio_mark_move');
        else s.b = s.pos;
      },
      clear(s) { s.a = s.b = null; },
      keep(s) { Object.assign(s, { from: s.from + Math.min(s.a, s.b), long: Math.abs(s.b - s.a), pos: 0, a: null, b: null }); },
      ask(s) { s.sheet = true; },
      save(s, v, k) { Object.assign(s, { sheet: false, toast: k.w('document_saved') }); },
    },
    draw: (s, k) => CSS + (s.at == 'edit' ? editor(s, k) : listen(s, k)),
  });
})();
