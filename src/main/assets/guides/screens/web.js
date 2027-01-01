/*
 * «Dal computer» (ui/web/WebAccessScreen.kt) e quello che si vede dall'altra parte: la pagina dei file e gli editor di assets/web-access in
 * una finestra del browser, e l'app intera sullo schermo di un altro telefono. Finché si entra, i due schermi si vedono insieme. L'indirizzo è inventato.
 */
'use strict';
(() => {
  const G = CasaGuides, HOST = '192.168.1.20:5731', LONG = 24;
  const own = d => `<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`;
  const SPLIT = 'M12 3v18M8 8l-4 4 4 4M16 8l4 4-4 4', LAYERS = 'M12 3l9 5-9 5-9-5zM3 12.500l9 5 9-5M3 17l9 5 9-5', CROSS = 'M12 3v18M3 12h18M9 6l3-3 3 3M9 18l3 3 3-3M6 9l-3 3 3 3M18 9l3 3-3 3';
  const FILTERS = 'M12 4a5 5 0 1 1 0 10 5 5 0 1 1 0-10M8 10a5 5 0 1 1 0 10 5 5 0 1 1 0-10M16 10a5 5 0 1 1 0 10 5 5 0 1 1 0-10', ADJUST = 'M4 7h9M19 7h1M4 17h1M11 17h9M19 7a3 3 0 1 1-6 0 3 3 0 0 1 6 0M11 17a3 3 0 1 1-6 0 3 3 0 0 1 6 0';
  const dark = () => Object.entries(G.theme.dark).map(([n, c]) => `--${n}:${c}`).join(';');
  const clock = t => `${Math.floor(t / 60)}:${String(Math.round(t % 60)).padStart(2, '0')}`;
  const CSS = `<style>
.wb-win{flex:1;min-height:0;display:flex;flex-direction:column;background:var(--background);color:var(--onBackground);position:relative}
.wb-bar{display:flex;align-items:center;gap:6px;height:40px;padding:0 12px;background:var(--surfaceContainerHighest);flex:none}.wb-bar>i{width:10px;height:10px;border-radius:50%;background:var(--outline)}
.wb-bar input{flex:1;height:28px;margin-left:6px;padding:0 12px!important;border-radius:14px!important;background:var(--surfaceContainerLowest)!important;font-size:14px!important}
.wb-two{flex:1;min-height:0;display:flex;flex-direction:column;align-items:center;gap:14px;padding:14px 0 0;background:var(--surfaceContainer)}
.wb-mon{width:336px;height:292px;display:flex;border:8px solid #17131a;border-radius:14px;overflow:hidden;flex:none}.wb-foot{width:96px;height:20px;margin-top:-14px;background:#17131a;clip-path:polygon(22% 0,78% 0,84% 70%,100% 70%,100% 100%,0 100%,0 70%,16% 70%);flex:none}
.wb-ph{width:304px;flex:1;min-height:0;display:flex;flex-direction:column;border:7px solid #17131a;border-bottom:0;border-radius:26px 26px 0 0;overflow:hidden;background:var(--background)}.wb-ph.b{width:250px;height:316px;flex:none;border-bottom:7px solid #17131a;border-radius:26px}
.wb-door{flex:1;display:grid;place-content:center;justify-items:center;gap:12px;padding:10px 18px;text-align:center;font-size:15px;font-weight:600}.wb-door svg{width:124px!important;height:124px!important;background:#fff;border-radius:8px;padding:8px}
.wb-in{padding:0 14px;display:grid;gap:10px;font-size:14.5px}.wb-addr{font:600 17px monospace;color:var(--primary)}
.wb-tile{display:grid;justify-items:center;align-content:center;gap:8px;min-height:84px;padding:10px 6px!important;border-radius:16px!important;background:var(--surfaceContainer)!important;font-size:13.5px!important;text-align:center!important}.wb-tile svg{color:var(--primary)}
.wb-grid{display:grid;grid-template-columns:1fr 1fr;gap:8px}.wb-h{margin:16px 0 8px;font-size:16px;font-weight:500}
.wb-head{display:flex;align-items:center;gap:8px;padding:8px 8px 8px 12px;border-bottom:1px solid var(--outlineVariant);flex:none}.wb-head>svg{color:var(--primary)}.wb-head>span{flex:1;height:38px;border:1px solid var(--outlineVariant);border-radius:10px;padding:8px 12px;color:var(--onSurfaceVariant)}
.wb-do{display:flex;gap:8px;padding:0 12px 10px;flex:none}.wb-b{display:inline-flex!important;align-items:center;justify-content:center;gap:8px;min-height:42px;padding:0 13px!important;border:1px solid var(--outlineVariant)!important;border-radius:10px!important;font-size:14px!important;font-weight:600!important;white-space:nowrap}
.wb-b.main{background:var(--primary)!important;color:var(--onPrimary)!important;border-color:transparent!important}.wb-b svg{width:20px;height:20px}
.wb-f{border:2px solid transparent!important;border-radius:12px!important;background:var(--surfaceContainerLow)!important;padding:6px 6px 8px!important;min-width:0}.wb-f.on{border-color:var(--primary)!important;background:var(--secondaryContainer)!important}.wb-f.in{animation:cg-in .5s}
.wb-f img,.wb-f>div{width:100%;height:84px;border-radius:8px;object-fit:cover;display:grid;place-items:center;background:var(--primaryContainer);color:var(--onPrimaryContainer);position:relative}.wb-f>div img{position:absolute;inset:0;height:100%}.wb-f>div svg{position:relative}.wb-f>div.v svg{color:#fff;filter:drop-shadow(0 1px 3px #000)}
.wb-f b{display:block;font-size:13.5px;font-weight:500;margin:6px 4px 0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.wb-f small{font-size:12px;margin:0 4px;color:var(--onSurfaceVariant)}
.wb-det{flex:none;padding:12px;background:var(--surfaceContainer);border-top:1px solid var(--outlineVariant)}.wb-det>b{display:block;margin-bottom:10px}.wb-det>div{display:flex;flex-wrap:wrap;gap:8px}
.wb-st{flex:none;display:flex;align-items:center;gap:8px;padding:8px 12px 14px;font-size:12.5px;background:var(--surfaceContainer);border-top:1px solid var(--outlineVariant)}.wb-st i{width:8px;height:8px;border-radius:50%;background:#3FBF6B}
.wb-top{display:flex;align-items:center;gap:6px;padding:6px 10px 6px 2px;border-bottom:1px solid var(--outlineVariant);flex:none}.wb-top>span{flex:1;min-width:0}.wb-top b{display:block;font-size:14.5px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.wb-top small{display:block;font-size:11.5px;color:var(--onSurfaceVariant);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.wb-top .ib{width:38px}
.wb-see{flex:1;min-height:0;background:#000;display:grid;place-items:center;overflow:hidden}.wb-see img{height:100%;max-width:100%;object-fit:contain;display:block;transition:filter .3s}
.wb-tools{display:flex;padding:4px 2px;border-bottom:1px solid var(--outlineVariant);background:var(--surfaceContainer);flex:none}.wb-tools button{flex:1 1 0;min-width:0;min-height:58px;display:grid;justify-items:center;align-content:center;gap:4px;font-size:12px;text-align:center!important;border-radius:10px!important}.wb-tools button.on{background:var(--secondaryContainer)!important;color:var(--primary)!important}
.wb-moods{display:grid;grid-template-columns:repeat(4,1fr);gap:8px;padding:8px 12px 12px}.wb-moods button{min-width:0;font-size:12px!important;text-align:center!important}.wb-moods img{width:100%;height:58px;object-fit:cover;border-radius:10px;display:block;margin-bottom:4px;border:2px solid transparent}.wb-moods .on img{border-color:var(--primary)}.wb-moods span{display:block;overflow:hidden;text-overflow:ellipsis}
.wb-pan{background:var(--surfaceContainer);flex:none;min-height:172px}.wb-pan p{margin:0;padding:10px 12px 2px;font-size:13px;color:var(--onSurfaceVariant)}
.wb-ctl{display:flex;align-items:center;justify-content:center;padding:6px 12px;position:relative;flex:none}.wb-ctl em{position:absolute;left:14px;font-style:normal;font-size:13px}.wb-ctl i{width:46px;height:46px;border-radius:50%;background:var(--primary);color:var(--onPrimary);display:grid;place-items:center}
.wb-line{position:relative;height:148px;background:var(--surfaceContainerLow);flex:none;padding:0 14px 0 40px}.wb-rule{position:relative;display:flex!important;justify-content:space-between;width:100%;height:32px;font-size:11.5px!important;color:var(--onSurfaceVariant)!important}.wb-rule i{position:absolute;left:50%;top:0;width:2px;height:32px}
.wb-lane{display:flex;gap:2px;height:52px;position:relative;margin-bottom:6px;background:var(--surfaceContainer);border-radius:8px}.wb-lane em{position:absolute;left:-32px;top:14px;width:24px;height:24px;border-radius:6px;display:grid;place-items:center;font:700 12px Roboto,system-ui;background:var(--primary);color:var(--onPrimary)}.wb-lane+.wb-lane em{background:var(--tertiary);color:var(--onTertiary)}
.wb-clip{height:52px;border-radius:8px!important;background-size:40px 52px!important;flex:none}.wb-clip.on{outline:3px solid var(--primary)!important;outline-offset:-3px}.wb-at{position:absolute;top:14px;bottom:8px;width:2px;background:var(--onSurface);pointer-events:none}
.wb-key{display:flex;justify-content:space-between;padding:4px 16px 14px;background:var(--surfaceContainer);flex:none}
.wb-lab{font-size:13.5px;margin:10px 0 6px;color:var(--onSurfaceVariant)}.wb-chips{display:flex;flex-wrap:wrap;gap:6px}
</style>`;

  /** Il codice da inquadrare: un disegno che gli somiglia, sempre lo stesso. */
  const code = () => {
    const N = 21, eye = (x, y) => [[0, 0], [14, 0], [0, 14]].map(([a, b]) => [x - a, y - b]).find(([a, b]) => a >= -1 && b >= -1 && a <= 7 && b <= 7);
    let d = '', seed = 7;
    for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
      seed = (seed * 75 + 74) % 65537;
      const e = eye(x, y), r = e && Math.max(Math.abs(e[0] - 3), Math.abs(e[1] - 3));
      if (e ? r == 3 || r < 2 : seed % 2) d += `M${x} ${y}h1v1h-1z`;
    }
    return `<svg viewBox="0 0 21 21" aria-hidden="true"><path d="${d}" fill="#000"/></svg>`;
  };

  /** Una finestra del browser con dentro [inner]; [o.small] è quella di un telefono, senza i tre tondi. */
  const win = (k, address, inner, o = {}) => `<div class="wb-win"${o.style ? ` style="${o.style}"` : ''}><div class="wb-bar">${o.small ? '' : '<i></i><i></i><i></i>'}`
    + `<input data-in="address" data-t="address" value="${k.esc(address)}" autocomplete="off" spellcheck="false" aria-label="${k.w('cloud_field_address')}"></div>${inner}</div>`;

  // ---------------------------------------------------------------- accendere ed entrare

  const tools = k => {
    const tile = (icon, label, act) => `<button class="wb-tile"${k.on(act || 'none', null, { t: act })}>${k.ico(icon)}<b style="font-weight:500">${k.w(label)}</b></button>`;
    return k.status() + `<div class="top" style="padding-left:20px"><b style="font-size:28px;font-weight:400;padding:0">${k.w('tools_title')}</b>${k.btn('none', 'Settings', k.w('common_settings'))}</div><div class="list" style="padding:0 16px 24px">`
      + `<div class="wb-h">${k.w('document_photos_videos')}</div><div class="wb-grid">${tile('Retouch', 'tools_retouch')}${tile('Film', 'studio_title')}</div><div class="wb-h">${k.w('widget_listen')}</div><div class="wb-grid">${tile('Book', 'books_title')}${tile('Wave', 'viewer_read_aloud')}</div>`
      + `<div class="wb-h">${k.w('common_phone')}</div><div class="wb-grid">${tile('Computer', 'web_title', 'web')}${tile('Weight', 'files_cleanup')}${tile('Gallery', 'similar_title')}${tile('Trash', 'common_trash')}</div></div>${k.nav(3)}`;
  };

  const turn = k => k.status() + k.top('leave', k.w('web_title')) + `<div class="list" style="padding:0 16px"><div style="font-size:16px;color:var(--onSurfaceVariant);margin:4px 4px 16px">${k.w('web_about')}</div>`
    + `<button class="btn wide"${k.on('on', null, { t: 'on' })}>${k.w('dev_turn_on')}</button><div class="wb-h" style="margin-top:22px">${k.w('web_entry')}</div>`
    + [['web_entry_code', 'web_entry_code_note', 1], ['files_password', 'web_entry_password_note'], ['web_entry_open', 'web_entry_open_note']].map(([a, b, on]) => `<div class="card" style="display:flex;gap:14px;align-items:center"><i style="width:20px;height:20px;border-radius:50%;flex:none;border:${on ? '6px solid var(--primary)' : '2px solid var(--outline)'}"></i>`
      + `<span><b style="font-weight:500">${k.w(a)}</b><small style="display:block;color:var(--onSurfaceVariant)">${k.w(b)}</small></span></div>`).join('') + '</div>';

  /** I due schermi insieme: in alto chi entra (un computer, o un telefono con [other]), sotto il telefono con CasaDoc. */
  const both = (s, k, other) => {
    const page = s.address == HOST ? `<div class="wb-door">${k.w('web_page_scan')}${code()}</div>` : '';
    const top = other ? `<div class="wb-ph b">${win(k, s.address, page, { small: 1 })}</div>` : `<div class="wb-mon">${win(k, s.address, page)}</div><i class="wb-foot"></i>`;
    return `<div class="wb-two">${top}<div class="wb-ph">${k.top('none', k.w('web_title'))}<div class="wb-in">${k.w('web_how')}<span class="wb-addr">http://${HOST}</span>`
      + `<button class="btn wide"${k.on('scan', null, { t: 'scan' })}>${k.w('web_scan')}</button><button class="btn wide" data-a="none" style="background:none!important;color:var(--primary)!important;border:1px solid var(--outline)">${k.w('web_stop')}</button></div></div></div>`;
  };

  const door = {
    none() {},
    web(s) { s.at = 'turn'; },
    leave(s) { s.at = 'tools'; },
    on(s) { s.at = 'both'; },
    address(s, v) { s.address = v; },
    scan(s, v, k) {
      if (s.address != HOST) return;
      s.at = 'in';
      s.toast = k.w('web_page_connected');
    },
  };

  // ---------------------------------------------------------------- la pagina dei file

  const FILES = { lago: ['lake', 'jpg', 239, 18], faro: ['lighthouse', 'jpg', 213, 16], film: ['lake', 'mp4', 8400, 18], foc: ['recipe', 'md', 0.2, 12], pdf: ['form', 'pdf', 46, 17], prato: ['meadow', 'jpg', 231, 31] };
  const named = (k, id) => `${k.d.names[FILES[id][0]]}.${FILES[id][1]}`;
  const shown = (k, kb) => kb < 1 ? `${kb * 1000} byte` : kb >= 1000 ? `${new Intl.NumberFormat(k.lang, { maximumFractionDigits: 1 }).format(kb / 1000)} MB` : `${kb} kB`;

  const files = (s, k) => {
    const day = d => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, d));
    const tile = id => {
      const [n, x, kb, d] = FILES[id];
      const face = x == 'jpg' ? `<img src="${k.img(n)}" alt="">` : x == 'mp4' ? `<div class="v"><img src="${k.img(n)}" alt="">${k.ico('Play')}</div>` : `<div>${k.ico('Document')}</div>`;
      return `<button class="wb-f${s.sel == id ? ' on' : ''}${s.fresh.includes(id) ? ' in' : ''}"${k.on('choose', id, { t: id })}>${face}<b>${k.esc(named(k, id))}</b><small>${shown(k, kb)} · ${day(d)}</small></button>`;
    };
    const button = (act, sign, label, main) => `<button class="wb-b${main ? ' main' : ''}"${k.on(act, null, { t: act == 'none' ? null : act })}>${k.ico(sign)}${k.w(label)}</button>`;
    const edits = s.sel && ['jpg', 'mp4'].includes(FILES[s.sel][1]);
    return `<div class="wb-head">${k.ico('Document')}<span>${k.w('common_search')}</span><button class="wb-b"${k.on('out', null, { t: 'out' })}>${k.ico('Power')}${k.w('web_disconnect')}</button></div>`
      + `<div class="crumb" style="padding:10px 14px">${k.w('common_phone')} › <b>${k.esc(k.d.names.trip)}</b></div><div class="wb-do">${button('upload', 'Upload', 'web_page_upload', 1)}<button class="wb-b" data-a="none" aria-label="${k.w('web_page_upload_folder')}">${k.ico('Folder')}</button></div>`
      + `<div class="list" style="padding:0 12px 12px"><div class="wb-grid">${s.files.map(tile).join('')}</div></div>`
      + (s.sel ? `<div class="wb-det"><b>${k.esc(named(k, s.sel))}</b><div>${edits ? button('edit', 'Edit', 'common_edit', 1) : ''}${button('none', 'Eye', 'common_open', !edits)}${button('download', 'Save', 'web_page_download')}</div></div>` : '')
      + k.toast(s) + `<div class="wb-st"><i></i>${k.w('web_page_connected')}</div>`;
  };

  const page = {
    choose(s, id) { s.sel = id; },
    download(s, v, k) { s.toast = `${k.w('web_page_download')}: ${k.esc(named(k, s.sel))}`; },
    upload(s, v, k) {
      if (!s.files.includes('prato')) s.files = ['prato', ...s.files];
      Object.assign(s, { fresh: ['prato'], sel: null, toast: k.w('web_page_uploaded', named(k, 'prato')) });
    },
    out(s) { s.at = 'out'; },
  };
  const start = more => () => Object.assign({ at: 'tools', address: '', files: ['lago', 'faro', 'film', 'foc', 'pdf'], sel: null }, more);

  G.screen('web', {
    start: start(),
    act: { ...door, ...page, edit() {} },
    draw: (s, k) => CSS + (s.at == 'tools' ? tools(k) : s.at == 'turn' ? turn(k) : s.at == 'both' ? both(s, k)
      : win(k, HOST, s.at == 'in' ? files(s, k) : `<div class="wb-door">${k.w('web_page_ended')}</div>`)),
  });

  // ---------------------------------------------------------------- la foto

  // i filtri come si vedono nella guida: quelli veri li fa il telefono
  const MOODS = { none: ['photoedit_filter_none', 'none'], vivid: ['photoedit_mood_vivid', 'saturate(1.7) contrast(1.1)'], warm: ['photoedit_mood_warm', 'sepia(.35) saturate(1.5)'], cool: ['photoedit_mood_cold', 'hue-rotate(18deg) saturate(.9) brightness(1.05)'] };
  const question = (k, title, body, no, yes, act) => `<div class="dialog"><div style="width:320px"><h4>${title}</h4>${body}<div class="end"><button class="wb-b"${k.on(no)}>${k.w('common_cancel')}</button><button class="wb-b main"${k.on(act, null, { t: act })}>${yes}</button></div></div></div>`;
  const chips = (all, on) => `<div class="wb-chips">${all.map(x => `<span class="chip${x == on ? ' on' : ''}">${x}</span>`).join('')}</div>`;
  const label = text => `<div class="wb-lab">${text}</div>`;
  const note = text => `<div style="font-size:13px;color:var(--onSurfaceVariant);margin-top:12px">${text}</div>`;

  const photo = (s, k) => {
    const tool = (id, icon, key) => `<button class="${s.tool == id ? 'on' : ''}"${k.on(id == 'filters' ? 'filters' : 'none', null, { t: id })}>${icon}<span>${k.w(key)}</span></button>`;
    const panel = s.tool == 'filters' ? `<p>${k.w('photoedit_filters_detail')}</p><div class="wb-moods">${Object.entries(MOODS).map(([id, [key, css]]) => `<button class="${s.mood == id ? 'on' : ''}"${k.on('mood', id, { t: 'm-' + id })}><img src="${k.img('lake')}" alt="" style="filter:${css}"><span>${k.w(key)}</span></button>`).join('')}</div>` : '';
    const ask = s.ask ? question(k, k.w('photoedit_save_title'), label(k.w('common_name')) + `<div class="chip" style="display:block!important">${k.esc(k.d.names.lake)}</div>` + label(k.w('photoedit_finished')) + chips(['JPG', 'PNG', 'WEBP'], 'JPG')
      + label(k.w('photoedit_keep_layers')) + chips(['PSD', 'ORA', 'PCRAFT'], '') + note(k.w('webedit_save_where')), 'unask', k.w('common_save'), 'save') : '';
    return win(k, HOST, `<div class="wb-top">${k.btn('back', 'Back', k.w('common_back'))}<span><b>${k.esc(k.d.names.lake)}</b><small>1200 × 1600</small></span>${k.btn('undo', 'Undo', k.w('document_undo'), null, { disabled: s.mood == 'none' })}<button class="wb-b main"${k.on('saveas', null, { t: 'saveas' })}>${k.w('photoedit_save_as')}</button></div>`
      + `<div class="wb-see"><img src="${k.img('lake')}" alt="" style="filter:${MOODS[s.mood][1]}"></div><div class="wb-tools">${tool('layers', own(LAYERS), 'photoedit_layers')}${tool('move', own(CROSS), 'photoedit_move')}${tool('filters', own(FILTERS), 'photoedit_filters')}${tool('adjust', own(ADJUST), 'photoedit_adjust')}${tool('text', k.ico('Letter'), 'photoedit_text')}</div>`
      + `<div class="wb-pan">${panel}</div>${k.toast(s)}${ask}`, { style: dark() });
  };

  G.screen('webphoto', {
    start: start({ at: 'in', tool: null, mood: 'none', ask: false }),
    act: {
      ...door, ...page,
      edit(s) { if (FILES[s.sel][1] == 'jpg') Object.assign(s, { at: 'edit', sel: 'lago' }); },
      filters(s) { s.tool = 'filters'; },
      mood(s, v) { s.mood = v; },
      undo(s) { s.mood = 'none'; },
      back(s) { s.at = 'in'; },
      saveas(s) { s.ask = true; },
      unask(s) { s.ask = false; },
      save(s, v, k) { Object.assign(s, { ask: false, toast: k.w('document_saved') }); },
    },
    draw: (s, k) => CSS + (s.at == 'edit' ? photo(s, k) : win(k, HOST, s.at == 'in' ? files(s, k) : `<div class="wb-door">${k.w('web_page_ended')}</div>`)),
  });

  // ---------------------------------------------------------------- il video

  /** [s.clips] sono i secondi di ogni pezzo, [s.pos] è la linea. */
  const video = (s, k) => {
    const total = s.clips.reduce((a, b) => a + b, 0);
    const tool = (act, icon, key, off) => `<button${k.on(act, null, { t: act == 'none' ? null : act, disabled: off })}>${icon}<span>${k.w(key)}</span></button>`;
    const clips = s.clips.map((c, i) => `<button class="wb-clip${s.on == i ? ' on' : ''}"${k.on('piece', i, { t: 'piece' + i })} aria-label="${k.w('studio_status_clip', i + 1, s.clips.length)}" style="width:calc(${c / LONG * 100}% - 2px);background:url('${k.img('lake')}')"></button>`).join('');
    const ask = s.ask ? question(k, k.w('studio_export'), label(k.w('saveas_video')) + chips(['MP4', k.w('saveas_mp4_small'), 'MKV', 'WEBM', 'GIF'], 'MP4') + label(k.w('saveas_sound')) + chips(['M4A', 'MP3', 'OPUS', 'FLAC', 'WAV'], '') + note(k.w('webedit_video_export_where')), 'unask', k.w('studio_export'), 'export') : '';
    return win(k, HOST, `<div class="wb-top">${k.btn('back', 'Back', k.w('common_back'))}<span><b>${k.esc(k.d.names.lake)}</b><small>${clock(total)} · ${k.w('webedit_video_saved_itself')}</small></span><button class="wb-b main"${k.on('ask', null, { t: 'ask' })}>${k.ico('Upload')}${k.w('studio_export')}</button></div>`
      + `<div class="wb-see"><img src="${k.img('lake')}" alt=""></div><div class="wb-ctl"><em>${clock(s.pos)} / ${clock(total)}</em><i>${k.ico('Play')}</i></div>`
      + `<div class="wb-tools">${tool('none', k.ico('Add'), 'studio_add')}${tool('split', own(SPLIT), 'studio_split')}${tool('none', k.ico('Edit'), 'video_clip_edit')}${tool('remove', k.ico('Trash'), 'studio_remove', s.on < 0)}</div>`
      + `<div class="wb-line"><button class="wb-rule"${k.on('seek', LONG / 2, { t: 'rule' })} aria-label="${clock(LONG / 2)}">${[0, 1, 2, 3].map(x => `<span>${clock(x * 8)}</span>`).join('')}</button><div class="wb-lane"><em>A</em>${clips}</div><div class="wb-lane"><em>B</em></div>`
      + `<i class="wb-at" style="left:calc(40px + (100% - 54px) * ${s.pos / LONG})"></i></div>${k.toast(s)}<div class="wb-st"><i></i>${k.w('web_page_connected')}</div>${ask}`, { style: dark() });
  };

  G.screen('webvideo', {
    start: start({ at: 'in', clips: [LONG], pos: 0, on: -1, ask: false }),
    act: {
      ...door, ...page,
      edit(s) { if (FILES[s.sel][1] == 'mp4') s.at = 'edit'; },
      back(s) { s.at = 'in'; },
      seek(s, v) { s.pos = Math.min(+v, s.clips.reduce((a, b) => a + b, 0)); },
      piece(s, i) { s.on = +i; },
      split(s, v, k) {
        let from = 0;
        const i = s.clips.findIndex(c => from + c > s.pos || (from += c, false));
        if (i < 0 || s.pos - from < 1) { s.toast = k.w('studio_split_inside'); return; }
        s.clips = [...s.clips.slice(0, i), s.pos - from, s.clips[i] - (s.pos - from), ...s.clips.slice(i + 1)];
        s.toast = k.w('studio_split_done');
      },
      remove(s, v, k) {
        if (s.clips.length < 2) { s.toast = k.w('studio_delete_all'); return; }
        const gone = s.clips[s.on];
        s.clips = s.clips.filter((c, i) => i != s.on);
        Object.assign(s, { on: -1, pos: 0, toast: k.w('studio_deleted', clock(gone)) });
      },
      ask(s) { s.ask = true; },
      unask(s) { s.ask = false; },
      export(s, v, k) { Object.assign(s, { ask: false, toast: k.w('document_saved') }); },
    },
    draw: (s, k) => CSS + (s.at == 'edit' ? video(s, k) : win(k, HOST, s.at == 'in' ? files(s, k) : `<div class="wb-door">${k.w('web_page_ended')}</div>`)),
  });

  // ---------------------------------------------------------------- l'app da un altro telefono

  /** L'app del telefono nella pagina, e sotto i suoi tasti: indietro e il menu. */
  const app = (s, k) => {
    const list = s.inside ? ['lago', 'faro', 'pdf'].map(id => k.row({ title: k.esc(named(k, id)), sub: shown(k, FILES[id][2]), thumb: FILES[id][1] == 'jpg' ? k.img(FILES[id][0]) : null, icon: 'Document' })).join('')
      : k.row({ t: 'trip', a: 'inside', title: k.esc(k.d.names.trip), sub: k.w('common_folder'), icon: 'Folder' }) + k.row({ title: k.esc(k.d.names.photos), sub: k.w('common_folder'), icon: 'Folder' }) + k.row({ title: k.w('files_downloads'), sub: k.w('common_folder'), icon: 'Save' });
    const menu = s.menu ? `<div class="menu" style="top:auto;bottom:64px"><button data-a="none">${k.ico('Edit', 22)}${k.w('screen_paste')}</button><button${k.on('pages', null, { t: 'pages' })}>${k.ico('Folder', 22)}${k.w('screen_page')}</button></div>` : '';
    return k.top(s.inside ? 'up' : null, s.inside ? k.esc(k.d.names.trip) : k.w('common_phone'), k.btn('none', 'Search', k.w('common_search'))) + `<div class="list">${list}</div>${k.nav(1)}`
      + `<div class="wb-key">${k.btn(s.inside ? 'up' : 'none', 'Back', k.w('common_back'))}${k.btn('more', 'More', k.w('common_more'), null, { t: 'more' })}</div>${k.toast(s)}${menu}`;
  };

  G.screen('webphone', {
    start: start({ app: true, inside: false, menu: false }),
    act: {
      ...door, ...page, edit() {},
      scan(s, v, k) {
        if (s.address != HOST) return;
        s.at = 'in';
        s.toast = k.w('screen_sound');
      },
      inside(s) { s.inside = true; },
      up(s) { s.inside = false; },
      more(s) { s.menu = !s.menu; },
      pages(s) { Object.assign(s, { menu: false, app: false }); },
    },
    draw: (s, k) => CSS + (s.at == 'tools' ? tools(k) : s.at == 'turn' ? turn(k) : s.at == 'both' ? both(s, k, 1)
      : k.status() + win(k, HOST, s.at == 'out' ? `<div class="wb-door">${k.w('web_page_ended')}</div>` : s.app ? app(s, k) : files(s, k), { small: 1 })),
  });
})();
