/*
 * L'editor video: l'elenco dei progetti (ui/studio/ProjectsScreen.kt) e il montaggio (ui/studio/VideoEditorScreen.kt), con la striscia che
 * scorre sotto l'indicatore fermo. Un video è un'immagine di prova ripetuta.
 */
'use strict';
(() => {
  const G = CasaGuides, WIDE = 520, LONG = 24;
  const own = d => `<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`;
  const SPLIT = 'M12 3v18M8 8l-4 4 4 4M16 8l4 4-4 4', SPARK = 'M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 3v4M17 5h4', RANGE = 'M6 4H3v16h3M18 4h3v16h-3M8 12h8', TRACK = 'M4 4h16v6H4zM4 15h9M12 12v8M8 17l4 4 4-4';
  const dark = () => Object.entries(G.theme.dark).map(([n, c]) => `--${n}:${c}`).join(';');
  const clock = t => `${Math.floor(t / 60)}:${String(Math.round(t % 60)).padStart(2, '0')}`;
  const CSS = `<style>
.st-dark{position:absolute;inset:0;display:flex;flex-direction:column;background:var(--background);color:var(--onBackground)}
.st-top{display:flex;align-items:center;min-height:60px;padding:0 8px 0 4px;flex:none}.st-top>span{flex:1;min-width:0}.st-top b{display:block;font-size:15.5px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.st-top small{font-size:12px;color:var(--onSurfaceVariant)}.st-top .ib{width:42px}
.st-see{flex:1;min-height:0;background:#000;display:grid;place-items:center;overflow:hidden}.st-see img{height:100%;max-width:100%;object-fit:contain;display:block}
.st-ctl{display:flex;align-items:center;justify-content:center;gap:10px;padding:8px 12px;flex:none;position:relative}.st-ctl>em{position:absolute;left:14px;font-style:normal;font-size:13px}.st-ctl .go{width:56px;height:56px;border-radius:50%!important;background:var(--primary)!important;color:var(--onPrimary)!important;display:grid;place-items:center}
.st-strip{position:relative;height:112px;overflow:hidden;flex:none;background:var(--surfaceContainerLow)}.st-run{position:absolute;top:26px;height:64px;display:flex;gap:2px}
.st-clip{height:64px;border-radius:8px!important;overflow:hidden;background-size:48px 64px!important;flex:none}.st-clip.on{outline:3px solid var(--primary)!important;outline-offset:-3px}
.st-head{position:absolute;left:179px;top:8px;bottom:8px;width:2px;background:#fff;pointer-events:none}.st-at{position:absolute;width:1px;height:1px;top:58px}
.st-tools{display:flex;background:var(--surfaceContainer);padding:4px 2px 24px;flex:none}.st-tools button{flex:1 1 0;min-width:0;min-height:60px;display:grid;justify-items:center;align-content:center;gap:4px;font-size:11.5px;color:var(--primary);text-align:center!important;line-height:1.15}
.st-row{display:flex!important;width:100%;align-items:center;gap:18px;padding:10px 24px!important;min-height:64px}.st-row>span{display:grid;gap:1px}.st-row b{font-weight:500;font-size:16px}.st-row small{font-size:13.5px;color:var(--onSurfaceVariant)}.st-row svg{color:var(--primary)}
</style>`;

  const list = (s, k) => k.top('none', k.w('studio_title'), `<button class="btn"${k.on('add', null, { t: 'add' })} style="margin-right:8px">${k.w('studio_new')}</button>`)
    + `<div style="padding:24px;flex:1;color:var(--onSurfaceVariant)">${k.w('studio_projects_empty')}</div>`
    + (s.sheet ? `<div class="sheet"><div><h4 style="margin:4px 24px 10px">${k.w('studio_new_title')}</h4>${[['phone', 'Film', 'studio_from_phone', 'studio_from_phone_detail'], ['none', 'Photo', 'studio_record_now', 'studio_record_detail']]
      .map(([a, i, t, d]) => `<button class="st-row"${k.on(a, null, { t: a == 'none' ? null : a })}>${k.ico(i)}<span><b>${k.w(t)}</b><small>${k.w(d)}</small></span></button>`).join('')}</div></div>` : '');

  const picker = (s, k) => {
    const day = new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, 18));
    return k.top('unphone', k.w('studio_title'), k.btn('none', 'Search', k.w('common_search')))
      + `<div class="list">${[['lake', 'pick', '8,4'], ['aurora', 'none', '4,1']].map(([n, a, mb]) => k.row({ t: a == 'pick' ? 'video' : null, a, title: `${k.d.names[n]}.mp4`, sub: `${mb} MB · ${day}`, thumb: k.img(n) })).join('')}</div>`;
  };

  /** L'editor: [s.clips] sono { img, long } in secondi, [s.pos] è l'indicatore. */
  const editor = (s, k) => {
    const total = s.clips.reduce((n, c) => n + c.long, 0), px = t => t / LONG * WIDE;
    let sum = 0;
    const now = s.clips.find(c => (sum += c.long) > s.pos) || s.clips[s.clips.length - 1];
    const clips = s.clips.map((c, i) => `<button class="st-clip${s.on == i ? ' on' : ''}"${k.on('choose', i, { t: 'clip' + i })} aria-label="${k.w('studio_status_clip', i + 1, s.clips.length)}" style="width:${px(c.long) - 2}px;background:url('${k.img(c.img)}')"></button>`).join('');
    const tool = (a, icon, label) => `<button${k.on(a, null, { t: a == 'none' ? null : a })}>${icon}<span>${k.w(label)}</span></button>`;
    const tools = s.on >= 0 ? tool('split', own(SPLIT), 'studio_split') + tool('none', k.ico('Edit'), 'video_clip_edit') + tool('none', own(TRACK), 'over_move') + tool('none', k.ico('Copy'), 'studio_copy') + tool('remove', k.ico('Trash'), 'studio_remove')
        + tool('none', own(SPARK), 'studio_effects') + tool('leave', k.ico('Close'), 'studio_leave')
      : tool('split', own(SPLIT), 'studio_split') + tool('none', own(RANGE), 'studio_mark') + tool('none', k.ico('Letter'), 'studio_text') + tool('none', own(SPARK), 'studio_effects') + tool('none', k.ico('Wave'), 'studio_audio') + tool('none', k.ico('Add'), 'studio_add');
    const day = new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'long' }).format(new Date(2026, 11, 26));
    const sheet = s.out ? `<div class="sheet"><div style="padding:10px 24px 32px"><h4 style="margin:4px 0 12px">${k.w('studio_export')}</h4><div style="font-size:14px;margin-bottom:8px">${k.w('studio_quality')}</div><div style="display:flex;gap:8px;margin-bottom:14px"><span class="chip">720p</span><span class="chip on">1080p</span></div>`
      + `<div style="font-size:14px;color:var(--onSurfaceVariant);margin-bottom:16px">${k.w('studio_export_detail', clock(total), `${Math.round(total * 1.3)} MB`)}</div><button class="btn wide" data-a="none">${k.w('studio_export')}</button></div></div>` : '';
    return `${CSS}<div class="st-dark" style="${dark()}">${k.status()}<div class="st-top">${k.btn('none', 'Close', k.w('common_close'))}<span><b>${k.w('studio_new_name', day)}</b><small>${k.n('studio_clips', s.clips.length)} · ${k.w('studio_saved')}</small></span>`
      + `${k.btn('none', 'Undo', k.w('document_undo'))}${k.btn('none', 'Redo', k.w('document_redo'), null, { disabled: true })}<button class="btn"${k.on('out', null, { t: 'out' })}>${k.w('studio_export')}</button></div>`
      + `<div class="st-see"><img src="${k.img(now.img)}" alt=""></div><div class="st-ctl"><em>${clock(s.pos)} / ${clock(total)}</em><button class="go" data-a="none" aria-label="${k.w('common_play')}">${k.ico('Play')}</button></div>`
      + `<div class="st-strip" data-drag><div class="st-run" style="left:${180 - px(s.pos)}px">${clips}</div><i class="st-head"></i><span class="st-at" data-t="from" style="left:320px"></span><span class="st-at" data-t="to" style="left:${320 - WIDE / 2}px"></span></div>`
      + `<div class="st-tools">${tools}</div>${k.toast(s)}${sheet}</div>`;
  };

  G.screen('studio', {
    start: () => ({ at: 'list', sheet: false, clips: [{ img: 'lake', long: LONG }], pos: 0, on: -1, out: false }),
    act: {
      none() {},
      add(s) { s.sheet = true; },
      phone(s) { Object.assign(s, { sheet: false, at: 'pick' }); },
      unphone(s) { s.at = 'list'; },
      pick(s) { s.at = 'edit'; },
      seek(s, v) { s.pos = v; },
      split(s, v, k) {
        let start = 0;
        const i = s.clips.findIndex(c => start + c.long > s.pos || (start += c.long, false)), at = s.pos - start;
        if (i < 0 || at < 1) { s.toast = k.w('studio_split_inside'); return; }
        const c = s.clips[i];
        s.clips = [...s.clips.slice(0, i), { img: c.img, long: at }, { img: c.img, long: c.long - at }, ...s.clips.slice(i + 1)];
        s.toast = k.w('studio_split_done');
      },
      choose(s, i) { s.on = +i; },
      leave(s) { s.on = -1; },
      remove(s, v, k) {
        if (s.clips.length < 2) { s.toast = k.w('studio_delete_all'); return; }
        const gone = s.clips[s.on].long;
        s.clips = s.clips.filter((c, i) => i != s.on);
        s.pos = Math.min(s.pos, s.clips.reduce((n, c) => n + c.long, 0));
        s.on = -1;
        s.toast = k.w('studio_deleted', clock(gone));
      },
      out(s) { s.out = true; },
    },
    draw: (s, k) => s.at == 'edit' ? editor(s, k) : CSS + k.status() + (s.at == 'list' ? list(s, k) : picker(s, k)),
  });
  /** Per il video pronto, che continua qui: un montaggio con un pezzo per foto. */
  G.studio = { editor, of: (photos, k) => ({ toast: '', clips: photos.map(img => ({ img, long: LONG / photos.length })), pos: 4, on: -1 }) };
})();
