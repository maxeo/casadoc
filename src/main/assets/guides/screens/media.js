/*
 * Foto, video e altro: la parte «Strumenti» (ui/ToolsScreen.kt), la scelta del file (ui/files/PickerScreen.kt), il ritocco di una foto
 * (ui/retouch/PhotoRetouchScreen.kt, CropView.kt), il taglio di un video (ui/retouch/VideoTrimScreen.kt, FrameStrip.kt), «Converti»
 * (ui/files/ConvertScreen.kt) e il visore dei modelli 3D (view/model/ModelPage.kt con assets/viewer/model.js e model.css).
 */
'use strict';
(() => {
  const G = CasaGuides;

  // le voci di Strumenti, nell'ordine dell'app: icona, testo e colore del riquadro (BadgeIcon)
  const TOOLS = {
    photoPdf: ['Gallery', 'edit_photo_pdf', 'p'], record: ['Mic', 'document_record', 'p'], recordVideo: ['Film', 'tools_record_video', 'p'],
    convert: ['Convert', 'convert_action', 't'],
    fill: ['Sign', 'tools_fill', 'e'], merge: ['Merge', 'pdftools_merge_action', 'e'], split: ['Split', 'pdftools_split', 'e'],
    compress: ['Archive', 'pdftools_compress', 'e'], password: ['Lock', 'pdftools_password', 'e'],
    retouch: ['Retouch', 'tools_retouch', 's'], trim: ['Film', 'tools_trim', 's'], ocr: ['Letter', 'tools_ocr', 's'],
    books: ['Book', 'books_title', 'p'], read: ['Wave', 'viewer_read_aloud', 'p'], export: ['Save', 'tools_export', 'p'],
    clean: ['Weight', 'files_cleanup', 's'], similar: ['Gallery', 'similar_title', 's'], trash: ['Trash', 'common_trash', 's'], backup: ['Restore', 'backup_title', 's'],
  };
  // gli strumenti che le guide di qui aprono
  const MINE = ['retouch', 'trim', 'convert'];

  // le foto e i video che la scelta mostra fra i recenti, dal più nuovo: immagine, peso, giorno di dicembre, se stanno nella cartella Foto
  const PHOTOS = { lago: { n: 'lake', kb: 239, day: 18 }, faro: { n: 'lighthouse', kb: 213, day: 16 }, dune: { n: 'dunes', kb: 188, day: 15, sub: 1 }, notte: { n: 'aurora', kb: 201, day: 15, sub: 1 } };
  const VIDEOS = { vlake: { n: 'lake', kb: 8400, day: 18, s: 24 }, vnight: { n: 'aurora', kb: 4100, day: 15, s: 12, sub: 1 } };
  // le foto di prova sono 1200 × 1600 (tools/guides/media.py)
  const W = 1200, H = 1600;

  // i %d di Android non mettono i separatori delle migliaia: quei numeri si passano a k.w come testo
  const num = (k, n, d = 0) => new Intl.NumberFormat(k.lang, { minimumFractionDigits: d, maximumFractionDigits: d }).format(n);
  const day = (k, d) => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, d));
  const size = (k, kb) => kb >= 1000 ? `${new Intl.NumberFormat(k.lang, { maximumFractionDigits: 1 }).format(kb / 1000)} MB` : `${Math.round(kb)} kB`;
  const fileOf = id => PHOTOS[id] || VIDEOS[id];
  const name = (k, id) => k.d.names[fileOf(id).n] + (VIDEOS[id] ? '.mp4' : '.jpg');
  const clamp = (v, a, b) => Math.min(b, Math.max(a, +v));
  // i colori del tema scuro: ritocco e taglio li usano sempre (CasadocTheme(dark = true))
  const dark = () => Object.entries(G.theme.dark).map(([n, c]) => `--${n}:${c}`).join(';');
  // le icone che stanno in ui/retouch/RetouchParts.kt e non in Icons.kt
  const own = d => `<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`;
  const CROP = 'M7 2v13q0 2 2 2h13M2 7h13q2 0 2 2v13', COLORS = 'M4 7h9M19 7h1M4 17h1M11 17h9M19 7a3 3 0 1 1-6 0 3 3 0 1 1 6 0M11 17a3 3 0 1 1-6 0 3 3 0 1 1 6 0';
  const MIRROR = 'M12 3v18M9 7v10H3zM15 7v10h6z', FLIP = 'M4 9h7v11H4zM14 13h6v7h-6M9 4h6q4 0 4 5m-2.500-2L19 9.500 21.500 7';

  // ---------------------------------------------------------------- Strumenti e la scelta del file

  const tile = (k, id) => {
    const [icon, label, c] = TOOLS[id], mine = MINE.includes(id);
    return `<button class="md-tile${id == 'fill' || id == 'ocr' ? ' w' : ''}"${k.on(mine ? 'tool' : 'none', mine ? id : null, { t: id })}><span class="md-badge ${c}">${k.ico(icon)}</span><b>${k.w(label)}</b></button>`;
  };
  const heading = (k, key) => `<div class="md-h">${k.w(key)}</div>`;

  function tools(s, k) {
    const convert = `<button class="md-tile conv"${k.on('tool', 'convert', { t: 'convert' })}><span class="md-badge t">${k.ico('Convert')}</span><span><b>${k.w('convert_action')}</b><small>${k.w('convert_home_detail')}</small></span></button>`;
    const grid = ids => `<div class="md-tiles">${ids.map(id => tile(k, id)).join('')}</div>`;
    return k.status() + `<div class="top" style="padding-left:20px"><b style="font-size:28px;font-weight:400;padding:0">${k.w('tools_title')}</b>${k.btn('none', 'Settings', k.w('common_settings'))}</div>`
      + `<div class="list md-tools" data-scroll="tools"><div class="md-card g">${k.ico('Play')}<span><b>${k.w('guides_title')}</b><small>${k.w('guides_tools_detail')}</small></span>${k.ico('Right')}</div>`
      + heading(k, 'common_create') + `<div class="md-card p">${k.ico('Scan')}<span><b>${k.w('tools_scan')}</b><small>${k.w('tools_detail')}</small></span></div>`
      + grid(['photoPdf', 'record', 'recordVideo']) + convert
      + heading(k, 'widget_new_pdf') + grid(['fill', 'merge', 'split', 'compress', 'password']) + heading(k, 'document_photos_videos') + grid(['retouch', 'trim', 'ocr'])
      + heading(k, 'widget_listen') + grid(['books', 'read', 'export']) + heading(k, 'common_phone') + grid(['clean', 'similar', 'trash', 'backup']) + '</div>'
      + k.toast(s) + k.nav(3);
  }

  // la scelta: si parte dai recenti, coi soli file che lo strumento accetta; uno si sceglie toccandolo
  function picker(s, k) {
    const video = s.tool == 'trim', list = video ? VIDEOS : PHOTOS;
    const chips = [['Clock', 'files_recent'], [video ? 'Film' : 'Gallery', video ? 'common_videos' : 'files_pictures'], ['Save', 'files_downloads'], ['Phone', 'files_internal_storage']]
      .map(([i, l], x) => `<span class="chip${x ? '' : ' on'}">${k.ico(i, 18)}${k.w(l)}</span>`).join('');
    const rows = Object.keys(list).map(id => {
      const f = list[id];
      return k.row({ t: id, a: 'pick', v: id, on: s.sel.includes(id), thumb: k.img(f.n), title: k.esc(name(k, id)),
        sub: `${size(k, f.kb)} · ${day(k, f.day)}</small><small>${k.esc(f.sub ? k.d.names.photos : k.d.names.trip)}` });
    }).join('');
    // «Converti» ne prende più d'uno: si toccano, e si va avanti col pulsante in basso
    const n = s.sel.length, foot = n ? `<div class="md-foot"><button class="btn wide" data-a="add">${k.w('library_add_count', n)}</button></div>` : '';
    return k.status() + (n ? k.top(k.btn('clear', 'Close', k.w('common_clear_selection')), k.n('common_selected_count', n), k.btn('none', 'Search', k.w('files_search_here')), 'sel')
      : k.top('pback', k.w(TOOLS[s.tool][1]), k.btn('none', 'Search', k.w('files_search_here')) + k.btn('none', 'More', k.w('common_more'))))
      + `<div class="md-chips">${chips}</div><div class="list md-pick" data-scroll="pick">${rows}</div>` + foot;
  }

  // ---------------------------------------------------------------- il ritocco

  /** Quanto è ritagliata la foto: si tiene la parte in basso a destra, come trascinando l'angolo in alto a sinistra. */
  const cropOf = s => ({ left: s.cx, top: s.cx * 1.43, w: Math.round(W * (1 - s.cx)), h: Math.round(H * (1 - s.cx * 1.43)) });
  const looked = s => s.cx > 0 || Object.values(s.look).some(v => v);
  const filter = l => `filter:brightness(${1 + l.light * .55}) contrast(${1 + l.contrast * .6}) saturate(${1 + l.saturation}) sepia(${Math.max(0, l.warmth) * .4})`;

  function slider(k, act, t, value, label, shown) {
    const at = (value + 1) / 2 * 100;
    return `<div class="md-vl"><span>${label}</span><span>${shown}</span></div><div class="md-sl" data-track><i style="width:${at}%"></i>`
      + `<b data-t="${t}" data-slide="${act}" style="left:${at}%"></b><span data-t="${t}-to" style="left:${(0.35 + 1) / 2 * 100}%"></span></div>`;
  }

  function retouch(s, k) {
    const c = cropOf(s), changed = looked(s), img = k.img('lighthouse');
    const view = s.cropping
      ? `<div class="md-photo" data-track><img src="${img}" alt="" style="${filter(s.look)}"><div class="md-frame" style="left:${c.left * 100}%;top:${c.top * 100}%"><i></i><i></i><i></i><i></i></div>`
        + `<span class="md-grip" data-t="grip" data-slide="grip" style="left:${c.left * 100}%;top:${c.top * 100}%"></span><span class="md-grip" data-t="grip-to" style="left:14%;top:20%;pointer-events:none"></span></div>`
      : `<div class="md-photo cut" style="aspect-ratio:${c.w}/${c.h}"><img src="${img}" alt="" style="width:${100 / (1 - c.left)}%;height:${100 / (1 - c.top)}%;${filter(s.look)}"></div>`;
    // tenendo premuto «Prima» si vede la foto com'era, tutta e senza colori
    const peek = s.peek ? `<div class="md-peek"><div class="md-photo cut" style="aspect-ratio:3/4"><img src="${img}" alt=""></div></div>` : '';
    s.peek = 0;
    const chip = (on, a, icon, key) => `<button class="chip${on ? ' on' : ''}" data-a="${a}">${own(icon)}${k.w(key)}</button>`;
    const shapes = [['retouch_shape_free', 1], ['retouch_shape_original'], ['1:1'], ['3:4'], ['9:16']]
      .map(([l, on]) => `<button class="chip${on ? ' on' : ''}" data-a="none">${l.includes(':') ? l : k.w(l)}</button>`).join('');
    const panel = s.cropping
      ? `<div class="md-row md-scr">${shapes}</div><div class="md-row" style="padding:0 8px">${k.btn('none', 'Rotate', k.w('retouch_turn'))}<button class="ib" data-a="none" aria-label="${k.w('retouch_mirror')}">${own(MIRROR)}</button>`
        + `<button class="ib" disabled aria-label="${k.w('retouch_swap_shape')}">${own(FLIP)}</button><span class="md-size">${k.w('retouch_size', String(c.w), String(c.h))}</span></div>`
        + `<div class="md-vl"><span>${k.w('retouch_straighten')}</span><span>${k.w('retouch_degrees', num(k, 0, 1))}</span></div>`
        + `<div class="md-row" style="padding:0 8px">${k.btn('none', 'Minus', k.w('retouch_straighten_less'))}<div class="md-sl flat"><i style="width:50%"></i><b style="left:50%"></b></div>${k.btn('none', 'Add', k.w('retouch_straighten_more'))}</div>`
      : [['light', 'retouch_light'], ['contrast', 'retouch_contrast'], ['saturation', 'retouch_saturation'], ['warmth', 'retouch_warmth']]
        .map(([id, l]) => slider(k, id, id, s.look[id], k.w(l), num(k, Math.round(s.look[id] * 100)))).join('');
    const ask = s.ask == 'save' && `<div class="dialog"><div><h4>${k.w('retouch_save_title')}</h4><div style="color:var(--onSurfaceVariant);font-size:15px">${k.w('retouch_save_text', 'JPEG', String(c.w), String(c.h))}</div>`
      + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb" data-a="saved">${k.w('common_save')}</button></div></div></div>`;
    return `<div class="md-black" style="${dark()}">${k.status()}<div class="md-rtop">${k.btn('leave', 'Back', k.w('common_close'))}<b>${k.w('retouch_photo')}</b>`
      + k.btn('none', 'Undo', k.w('document_undo'), null, { disabled: !changed }) + k.btn('none', 'Redo', k.w('document_redo'), null, { disabled: true })
      + `<button class="btn"${k.on('save', null, { disabled: !changed })}>${k.w('common_save')}</button></div>`
      + `<div class="md-area">${view}${peek}<button class="md-before"${k.on(null, null, { hold: 'before', t: 'before' })}>${k.ico('Eye')}${k.w('retouch_before')}</button></div>`
      + `<div class="md-panel"><div class="md-row">${chip(s.cropping, 'cropping', CROP, 'retouch_crop')}${chip(!s.cropping, 'colors', COLORS, 'retouch_colors')}</div>${panel}</div>${ask || ''}</div>`;
  }

  // ---------------------------------------------------------------- il taglio di un video

  // 0:06,0 come TrimRange.clock
  const clock = (k, sec) => {
    const t = Math.round(sec * 10);
    return `${Math.floor(t / 600)}:${num(k, t % 600 / 10, 1).padStart(4, '0')}`;
  };
  // da una frazione della striscia al punto in cui sta, coi bordi larghi 14
  const along = f => `calc(14px + (100% - 28px) * ${f})`;

  function trim(s, k) {
    const v = VIDEOS[s.file], len = v.s, a = s.start * len, b = s.end * len, changed = s.start > 0 || s.end < 1 || s.mute;
    const cells = Array.from({ length: 10 }, (_, i) => `<img src="${k.img(v.n)}" alt="" style="object-position:${i * 11}% ${40 + i * 2}%">`).join('');
    const head = s.playing ? `<i class="md-head run" style="--a:${along(s.start)};--b:${along(s.end)}"></i>` : `<i class="md-head" style="left:${along(s.atEnd ? s.end : s.start)}"></i>`;
    const strip = `<div class="md-frames" data-track><div class="md-cells">${cells}</div><i class="md-shade" style="left:14px;width:calc((100% - 28px) * ${s.start})"></i>`
      + `<i class="md-shade" style="left:${along(s.end)};right:14px"></i><i class="md-keep" style="left:${along(s.start)};right:calc((100% - 28px) * ${1 - s.end} + 14px)"></i>${head}`
      + `<b class="md-handle" data-t="h-start" data-slide="start" style="left:calc(${along(s.start)} - 14px)"></b><b class="md-handle" data-t="h-end" data-slide="end" style="left:${along(s.end)}"></b>`
      + `<span class="md-to" data-t="to-start" style="left:calc(${along(.25)} - 14px)"></span><span class="md-to" data-t="to-end" style="left:${along(.75)}"></span></div>`;
    const tenth = num(k, 0.1, 1);
    const steps = [[`− ${tenth} s`, 'nudge', -1, 'retouch_tenth_back'], ['− 1', 'none', null, 'retouch_frame_back'], ['+ 1', 'none', null, 'retouch_frame_forward'], [`+ ${tenth} s`, 'nudge', 1, 'retouch_tenth_forward']]
      .map(([t, a, x, l]) => `<button class="md-step"${k.on(a, x, { t: a == 'nudge' ? 'n' + x : null })} aria-label="${k.w(l)}">${t}</button>`).join('');
    return `<div class="md-black" style="${dark()}">${k.status()}<div class="md-rtop">${k.btn('leave', 'Back', k.w('common_close'))}<b>${k.w('retouch_video_title')}</b>`
      + `<button class="btn"${k.on('save', null, { disabled: !changed })}>${k.w('common_save')}</button></div>`
      + `<div class="md-area"><img class="md-video" src="${k.img(v.n)}" alt=""><div class="md-play">${k.btn('play', s.playing ? 'Pause' : 'Play', k.w(s.playing ? 'audio_pause' : 'retouch_play_kept'))}</div></div>`
      + `<div class="md-panel md-trim">${strip}<div>${k.w('retouch_kept', clock(k, b - a), clock(k, len))}</div>`
      + `<div class="md-row"><button class="chip${s.atEnd ? '' : ' on'}" data-a="side" data-v="0">${k.w('retouch_start', clock(k, a))}</button><button class="chip${s.atEnd ? ' on' : ''}" data-a="side" data-v="1">${k.w('retouch_end', clock(k, b))}</button></div>`
      + `<div class="md-row">${steps}</div><small>${k.w('retouch_steps_hint', tenth)}</small>`
      + `<button class="md-switch${s.mute ? ' on' : ''}" data-a="mute"><span>${k.w('retouch_mute')}</span><i data-t="mute"></i></button></div></div>`;
  }

  // ---------------------------------------------------------------- Converti

  const TARGETS = ['JPEG', 'PNG', 'WebP', 'PDF'];
  // quello che si perde passando da JPEG a ogni formato (convert/Losses.kt)
  const LOSS = { JPEG: 'convert_loss_transparent', WebP: 'convert_loss_detail', PDF: 'convert_loss_transparent' };
  // quanto pesa più o meno il file nuovo, rispetto alla foto di partenza
  const weight = s => PHOTOS[s.file].kb * { 60: .55, 85: 1, 95: 1.6 }[s.quality] * (s.side == 1000 ? .45 : 1) * { JPEG: 1, PNG: 6.5, WebP: .7, PDF: 1.05 }[s.target];
  const ext = t => ({ JPEG: 'jpg', PNG: 'png', WebP: 'webp', PDF: 'pdf' })[t];

  function convert(s, k) {
    const chips = (title, list, chosen, act, t) => `<div class="md-ch"><b>${k.w(title)}</b><div>${list.map(([v, l]) =>
      `<button class="chip${v == chosen ? ' on' : ''}"${k.on(act, v, { t: `${t}-${v}` })}>${l}</button>`).join('')}</div></div>`;
    const top = `<div class="md-ctop">${k.btn('cclose', 'Back', k.w('common_close'))}<b>${k.w('convert_action')}</b></div>`;
    const file = PHOTOS[s.file];
    if (s.done) {
      const made = `${k.d.names[file.n]}.${ext(s.target)}`;
      return k.status() + top + `<div class="list md-conv-list"><div class="md-res"><div class="md-rh"><span class="md-ok">${k.ico('Done')}</span><span><b>${k.esc(made)}</b><small>${size(k, weight(s))}</small></span></div>`
        + `<div class="md-rb"><button class="tb" data-a="none">${k.w('common_share')}</button><button class="tb" data-a="none">${k.w('common_open')}</button></div></div></div>`
        + `<div class="md-foot two"><button class="tb" data-a="again">${k.w('convert_again')}</button><button class="btn" data-a="cclose">${k.w('common_done')}</button></div>` + k.toast(s);
    }
    let more = '';
    if (s.target) {
      const pixels = s.target != 'PDF';
      if (s.target != 'PNG') more += chips('convert_quality', [[60, k.w('convert_quality_light')], [85, k.w('convert_quality_good')], [95, k.w('convert_quality_best')]], s.quality, 'quality', 'q');
      if (pixels) more += chips('convert_side', [0, 4000, 2000, 1000].map(n => [n, n ? k.w('convert_side_pixels', String(n)) : k.w('convert_side_same')]), s.side, 'longest', 'side')
        + `<button class="md-check${s.details ? ' on' : ''}" data-a="details"><i>${s.details ? k.ico('Check', 18) : ''}</i><span><b>${k.w('convert_details')}</b><small>${k.w('convert_details_about')}</small></span></button>`;
      if (LOSS[s.target]) more += `<div class="md-banner">${k.ico('Info', 22)}<span>${k.w(LOSS[s.target])}</span></div>`;
      more += `<p class="md-where">${k.w('convert_where_beside')}</p>`;
    }
    return k.status() + top + `<div class="list md-conv-list" data-scroll="convert"><div class="md-chosen"><span class="md-it">${k.ico('Gallery')}</span><span><b>${k.esc(name(k, s.file))}</b><small>${size(k, file.kb)}</small></span></div>`
      + chips('convert_to', TARGETS.map(t => [t, t]), s.target, 'target', 't') + more + '</div>'
      + `<div class="md-foot"><button class="btn wide"${k.on('go', null, { disabled: !s.target })}>${k.w('convert_action')}</button></div>`;
  }

  // ---------------------------------------------------------------- la cartella e il visore dei modelli 3D

  // la cartella «Costa dei fari», come in screens/files.js
  const FOLDER = ['foto', 'faro', 'm3', 'foc', 'zip', 'pdf', 'epub', 'lago', 'csv', 'stl'];

  function folder(s, k) {
    const F = G.files, list = [...FOLDER].sort((a, b) => (F.FILES[b].dir || 0) - (F.FILES[a].dir || 0) || F.name(k, a).localeCompare(F.name(k, b), k.lang));
    const rows = list.map(id => {
      const x = F.FILES[id];
      return k.row({ t: id, a: id == 'm3' ? 'model' : 'none', title: F.name(k, id), sub: `${x.dir ? k.w('common_folder') : F.size(k, x)} · ${F.day(k, x.day)}`,
        thumb: x.img && k.img(x.img), icon: x.dir ? 'Folder' : x.z ? 'Archive' : id == 'm3' || id == 'stl' ? 'File' : 'Document', kind: x.z ? 'a' : '' });
    }).join('');
    return k.status() + k.top('none', k.d.names.trip, k.btn('none', 'Search', k.w('common_search')) + k.btn('none', 'Sort', k.w('common_sort')) + k.btn('none', 'More', k.w('common_more')))
      + `<div class="crumb" style="display:flex;align-items:center;gap:6px"><span class="here">${k.w('files_internal_storage')}</span>${k.ico('Right', 16)}<span>${k.d.names.trip}</span></div>`
      + `<div class="list" data-scroll="folder">${rows}</div>` + k.nav(1);
  }

  // il faro di tools/screenshots/samples.py, in mm con z in alto, visto da davanti e un po' dall'alto: S px per mm, i cerchi schiacciati di E
  const S = 1.62, E = .28, C = .96, CX = 150, BASE = 262;
  const yOf = (z, r = 0) => BASE - z * S * C + r * S * E;
  const half = t => 17 - 7 * t;
  // una fetta tornita fra (r1, z1) e (r2, z2): i due lati e gli archi davanti
  const ring = (r1, z1, r2, z2, fill) => {
    const a = r1 * S, b = r2 * S;
    return `<path fill="${fill}" d="M${CX - a} ${yOf(z1)}A${a} ${a * E} 0 0 0 ${CX + a} ${yOf(z1)}L${CX + b} ${yOf(z2)}A${b} ${b * E} 0 0 1 ${CX - b} ${yOf(z2)}Z"/>`;
  };
  const cap = (r, z, fill) => `<ellipse fill="${fill}" cx="${CX}" cy="${yOf(z)}" rx="${r * S}" ry="${r * S * E}"/>`;
  // le parti del faro coi colori del file: per l'altezza del taglio, il colore della fetta e il raggio
  const BANDS = Array.from({ length: 5 }, (_, n) => [18 + 20 * n, 18 + 20 * (n + 1), half(n / 5), half((n + 1) / 5), n % 2 ? '#d1492f' : '#f1ebe2']);
  const section = z => {
    if (z <= 18) return [46 - 18 * z / 18, '#6f6a78'];
    const band = BANDS.find(([a, b]) => z <= b) || BANDS[4];
    return [half((z - 18) / 100), band[4]];
  };

  function lighthouse(s) {
    let d = cap(50, 0, '#5b5764') + ring(50, 0, 44, 6, '#6f6a78') + ring(44, 6, 36, 13, '#6f6a78') + ring(36, 13, 28, 18, '#6f6a78') + cap(28, 18, '#827d8c');
    for (const [z1, z2, r1, r2, c] of BANDS) d += ring(r1, z1, r2, z2, c);
    // le finestre davanti
    for (const [t, x] of [[.12, -.35], [.42, .3], [.72, -.25]]) {
      const z = 18 + 100 * t, r = half(t);
      d += `<rect fill="#33404d" x="${CX + x * r * S - 3}" y="${yOf(z + 4, r * .95)}" width="6" height="${8 * S * C}" rx="1"/>`;
    }
    d += ring(15, 118, 15, 121, '#33404d') + cap(15, 121, '#46525f') + ring(8.2, 121, 8.2, 140, '#ffc94a') + ring(11.5, 140, 10, 144, '#d1492f')
      + ring(10, 144, 6.5, 148, '#d1492f') + ring(6.5, 148, 2, 151, '#d1492f') + ring(2, 151, 1, 158, '#d1492f');
    // la ringhiera del ballatoio
    for (let i = 0; i < 9; i++) {
      const x = CX + 14.4 * S * Math.cos(Math.PI * i / 8), y = yOf(121, 14.4 * Math.sin(Math.PI * i / 8));
      d += `<line x1="${x}" y1="${y}" x2="${x}" y2="${y - 6 * S * C}" stroke="#33404d" stroke-width="1.4"/>`;
    }
    d += `<path fill="none" stroke="#33404d" stroke-width="2" d="M${CX - 14.8 * S} ${yOf(127.5)}A${14.8 * S} ${14.8 * S * E} 0 0 0 ${CX + 14.8 * S} ${yOf(127.5)}"/>`;
    const light = `<linearGradient id="md-light"><stop offset="0" stop-color="#000" stop-opacity=".35"/><stop offset=".4" stop-color="#fff" stop-opacity=".18"/><stop offset="1" stop-color="#000" stop-opacity=".45"/></linearGradient>`;
    const floor = s.floor ? `<g stroke="#5f6368" stroke-width="1" fill="none">${[1, 2, 3, 4].map(n => `<ellipse cx="${CX}" cy="${BASE}" rx="${n * 34}" ry="${n * 34 * E}"/>`).join('')}<path d="M${CX - 136} ${BASE}H${CX + 136}M${CX} ${BASE - 38}V${BASE + 38}"/></g>` : '';
    // la luce: le stesse forme, sfumate da un lato all'altro
    d += `<g style="mix-blend-mode:soft-light">${d.replace(/fill="#\w+"/g, 'fill="url(#md-light)"').replace(/stroke="#\w+"/g, 'stroke="none"')}</g>`;
    if (!s.cut) return `<svg viewBox="0 0 300 290" class="md-3d"><defs>${light}</defs>${floor}<g>${d}</g></svg>`;
    // il taglio in altezza toglie quello che sta sopra: resta la sezione, piena
    const z = 158 * s.cutAt, [r, c] = section(z);
    const clip = `<clipPath id="md-clip"><rect x="0" y="${yOf(z)}" width="300" height="300"/><ellipse cx="${CX}" cy="${yOf(z)}" rx="${r * S}" ry="${r * S * E}"/></clipPath>`;
    return `<svg viewBox="0 0 300 290" class="md-3d"><defs>${light}${clip}</defs>${floor}<g clip-path="url(#md-clip)">${d}</g>${cap(r, z, c)}<ellipse cx="${CX}" cy="${yOf(z)}" rx="${r * S}" ry="${r * S * E}" fill="#000" opacity=".18"/></svg>`;
  }

  // i due punti della misura: davanti, alla base della torre e in cima
  const POINTS = { a: [17, 18], b: [10, 118] };
  const ICONS = {
    corner: 'M12 3l8 4.5v9L12 21l-8-4.5v-9zM4 7.5l8 4.5 8-4.5M12 12v9', top: 'M5 9h14v11H5zM12 2v5M9.5 4.5L12 7l2.5-2.5', front: 'M5 4h14v11H5zM12 22v-5M9.5 19.5L12 17l2.5 2.5',
    side: 'M4 5h11v14H4zM22 12h-5M19.5 9.5L17 12l2.5 2.5', wire: 'M4 4h16v16H4zM4 12h16M12 4v16M4 12l8-8M4 20L20 4M12 20l8-8', edges: 'M12 3l8 4.5v9L12 21l-8-4.5v-9zM4 7.5l8 4.5 8-4.5M12 12v9',
    floor: 'M7 7h10l5 11H2zM12 7v11M4.5 12.5h15', cut: 'M4 8l8-4.5L20 8v8.5L12 21l-8-4.5zM2 12.5h20', measure: 'M3 16.5L16.5 3 21 7.5 7.5 21zM7 12.5l2 2M10 9.5l3 3M13 6.5l2 2',
    color: 'M12 3c4 5 6 7.5 6 11a6 6 0 0 1-12 0c0-3.5 2-6 6-11z', pieces: 'M12 4l9 4.5-9 4.5-9-4.5zM3 12.5l9 4.5 9-4.5M3 16.5l9 4.5 9-4.5',
  };

  function model(s, k) {
    // come model.js: le cifre dipendono dalla grandezza
    const n = v => num(k, v, v >= 1000 ? 0 : v >= 10 ? 1 : 2), m = v => num(k, v, v >= 10 || v == 0 ? 1 : 2);
    const facts = [['model_volume', `${m(149.2)} cm³`], ['model_weight', k.w('model_weight_solid', `${m(185)} g`)], ['model_area', `${m(342)} cm²`]]
      .map(([l, v]) => `<li><span>${k.w(l)}</span> ${v}</li>`).join('');
    const marks = s.points.map(p => {
      const [r, z] = POINTS[p];
      return `<circle cx="${CX}" cy="${yOf(z, r)}" r="6"/>`;
    }).join('');
    const line = s.points.length == 2 ? `<line x1="${CX}" y1="${yOf(18, 17)}" x2="${CX}" y2="${yOf(118, 10)}"/>` : '';
    const hint = !s.measure ? '' : s.points.length == 0 ? k.w('page_model_first_point') : s.points.length == 1 ? k.w('page_model_second_point')
      : k.w('page_model_distance', n(Math.hypot(7, 100)), n(0), n(7), n(100));
    const targets = Object.entries(POINTS).map(([p, [r, z]]) => `<span class="md-pt" data-t="p${p}" data-a="point" data-v="${p}" style="left:${CX}px;top:${yOf(z, r)}px"></span>`).join('');
    const button = (b, key, o = {}) => `<button class="${o.current ? 'current' : ''}${o.on ? ' on' : ''}"${k.on(o.a || 'none', o.v, { t: o.t })}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="${ICONS[b]}"/></svg>${k.w(key)}</button>`;
    const views = [['corner', 'model_view_corner'], ['top', 'model_view_top'], ['front', 'model_view_front'], ['side', 'model_view_side']].map(([b, l], i) => button(b, l, { current: !i })).join('');
    const rest = button('wire', 'model_wire') + button('edges', 'model_edges') + button('floor', 'model_floor', { on: s.floor, a: 'floor' }) + button('cut', 'model_cut_button', { on: s.cut, a: 'cut' })
      + button('measure', 'model_measure', { on: s.measure, a: 'measure' }) + button('color', 'model_color') + button('pieces', 'model_objects');
    const at = s.cutAt * 100;
    const panel = s.cut ? `<div class="md-mpanel"><div class="md-axes"><button class="on">${k.w('model_height')}</button><button data-a="none">${k.w('model_width')}</button><button data-a="none">${k.w('model_depth')}</button></div>`
      + `<div class="md-mslider"><output>${m(158 * s.cutAt)} mm</output><div data-track><i style="width:${at}%"></i><b data-t="cut" data-slide="cutAt" style="left:${at}%"></b><span data-t="cut-to" style="left:25%"></span></div></div></div>` : '';
    return `<div class="md-model">${k.status()}<div class="md-mtop">${k.btn('mback', 'Back', k.w('common_back'))}<b>${G.files.name(k, 'm3')}</b>${k.btn('none', 'Share', k.w('common_share'))}${k.btn('none', 'More', k.w('common_more'))}</div>`
      + `<header class="md-facts"><b>${m(98.9)} × ${m(88)} × ${m(158)} mm</b><ul>${facts}</ul></header>`
      + `<div class="md-stage"><div class="md-box">${lighthouse(s)}<svg class="md-marks" viewBox="0 0 300 290">${line}${marks}</svg>${s.measure ? targets : ''}</div>${hint ? `<p class="md-hint">${hint}</p>` : ''}</div>`
      + `${panel}<nav class="md-bar"><div>${views}</div><div>${rest}</div></nav></div>`;
  }

  const STYLE = `<style>
.md-tools{padding:0 16px 24px}.md-h{margin:18px 0 8px;font-size:16px;font-weight:500}
.md-card{display:flex;align-items:center;gap:14px;padding:16px;border-radius:20px;margin-bottom:8px}.md-card>span{flex:1;min-width:0}.md-card b{display:block;font-size:16px;font-weight:500}.md-card small{display:block;font-size:13px}
.md-card.g{background:var(--secondaryContainer);color:var(--onSecondaryContainer)}.md-card.p{background:var(--primary);color:var(--onPrimary)}.md-card.p b{font-size:17px}.md-card>svg:first-child{width:30px;height:30px}
.md-tiles{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-bottom:8px}.md-tile{display:flex!important;align-items:center;gap:10px;min-height:60px;padding:10px!important;border-radius:16px!important;background:var(--surfaceContainer)!important}
.md-tile.w{grid-column:span 2}.md-tile b{font-size:14px;font-weight:500;line-height:1.25}
.md-badge{width:38px;height:38px;border-radius:12px;display:grid;place-items:center;flex:none}.md-badge svg{width:22px;height:22px}
.md-badge.p{color:var(--primary);background:color-mix(in srgb,var(--primary) 13%,transparent)}.md-badge.t{color:var(--tertiary);background:color-mix(in srgb,var(--tertiary) 13%,transparent)}
.md-badge.e{color:var(--error);background:color-mix(in srgb,var(--error) 13%,transparent)}.md-badge.s{color:var(--secondary);background:color-mix(in srgb,var(--secondary) 13%,transparent)}
.md-tile.conv{width:100%;margin-bottom:8px}.md-tile.conv small{display:block;font-size:12px;color:var(--onSurfaceVariant)}
.md-chips{display:flex;gap:8px;padding:0 12px 10px;overflow:hidden;flex:none}.md-chips .chip svg{width:18px;height:18px}.md-pick .row small+small{margin-top:1px}
.md-black{flex:1;display:flex;flex-direction:column;background:#000;color:var(--onSurface);position:relative;min-height:0}.md-black .st{color:#ddd}
.md-rtop{display:flex;align-items:center;gap:4px;min-height:60px;padding:0 8px 0 4px;flex:none}.md-rtop b{flex:1;font-size:16px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.md-rtop .btn{padding:12px 18px!important}
.md-area{flex:1;position:relative;overflow:hidden;min-height:0}
.md-photo{position:absolute;top:40px;bottom:40px;left:50%;transform:translateX(-50%);aspect-ratio:3/4}.md-photo>img{width:100%;height:100%;display:block}
.md-photo.cut{top:8px;bottom:8px;overflow:hidden}.md-photo.cut>img{position:absolute;right:0;bottom:0;object-fit:fill}
.md-frame{position:absolute;right:0;bottom:0;border:1.5px solid #fff;box-shadow:0 0 0 400px #0009;pointer-events:none;
 background:linear-gradient(90deg,transparent calc(33.3% - .5px),#fff7 0,#fff7 calc(33.3% + .5px),transparent 0,transparent calc(66.6% - .5px),#fff7 0,#fff7 calc(66.6% + .5px),transparent 0),
 linear-gradient(transparent calc(33.3% - .5px),#fff7 0,#fff7 calc(33.3% + .5px),transparent 0,transparent calc(66.6% - .5px),#fff7 0,#fff7 calc(66.6% + .5px),transparent 0)}
.md-frame i{position:absolute;width:22px;height:22px;border:0 solid #fff}.md-frame i:nth-child(1){left:-4px;top:-4px;border-width:4px 0 0 4px;border-radius:3px 0 0 0}
.md-frame i:nth-child(2){right:-4px;top:-4px;border-width:4px 4px 0 0}.md-frame i:nth-child(3){left:-4px;bottom:-4px;border-width:0 0 4px 4px}.md-frame i:nth-child(4){right:-4px;bottom:-4px;border-width:0 4px 4px 0}
.md-grip{position:absolute;width:44px;height:44px;margin:-22px 0 0 -22px}
.md-peek{position:absolute;inset:0;background:#000;animation:md-peek 1.9s forwards;pointer-events:none}@keyframes md-peek{75%{opacity:1}to{opacity:0}}
.md-before{position:absolute;right:8px;bottom:8px;display:flex!important;align-items:center;gap:8px;min-height:44px;padding:0 14px!important;border-radius:99px!important;background:#0009!important;color:#fff!important;font-size:14px!important;font-weight:500!important}
.md-panel{background:var(--surfaceContainer);padding:8px 0 22px;flex:none}.md-row{display:flex;gap:8px;align-items:center;padding:0 16px;margin-bottom:6px}.md-scr{overflow:hidden;margin-top:8px}
.md-panel .chip{min-height:40px;font-size:14px;border-color:var(--outline)!important}.md-panel .chip svg{width:18px;height:18px}.md-panel .chip.on{border-color:transparent!important}
.md-size{flex:1;padding-left:8px;font-size:14px;font-weight:500;color:var(--onSurfaceVariant)}
.md-vl{display:flex;gap:12px;padding:0 20px;font-size:15.5px}.md-vl span:first-child{flex:1}.md-vl span+span{color:var(--onSurfaceVariant)}
.md-sl{position:relative;height:40px;margin:0 30px;flex:1}.md-sl.flat{margin:0 10px}.md-sl:before,.md-sl>i{content:"";position:absolute;left:0;right:0;top:18px;height:4px;border-radius:2px;background:var(--secondaryContainer)}
.md-sl>i{right:auto;background:var(--primary)}.md-sl>b{position:absolute;top:8px;width:4px;height:24px;margin-left:-2px;border-radius:2px;background:var(--primary)}.md-sl>span{position:absolute;top:20px;width:1px;height:1px}
.md-black .dialog>div{background:var(--surfaceContainerHigh);color:var(--onSurface)}
.md-video{width:100%;height:100%;object-fit:contain;display:block}.md-play{position:absolute;left:8px;bottom:8px;background:#0009;border-radius:16px;color:#fff}
.md-trim{padding:16px;display:grid;gap:10px;font-size:15.5px}.md-trim small{font-size:13.5px;color:var(--onSurfaceVariant)}.md-trim .md-row{padding:0;margin:0;flex-wrap:wrap}
.md-frames{position:relative;height:64px}.md-cells{position:absolute;left:14px;right:14px;top:0;bottom:0;display:flex;overflow:hidden}.md-cells img{flex:1;min-width:0;height:100%;object-fit:cover}
.md-shade{position:absolute;top:0;bottom:0;background:#000a}.md-keep{position:absolute;top:0;bottom:0;border-top:3px solid var(--primary);border-bottom:3px solid var(--primary)}
.md-handle{position:absolute;top:0;width:14px;height:64px;border-radius:5px;background:var(--primary)}.md-handle:after{content:"";position:absolute;left:6px;top:22px;width:2px;height:20px;background:#000}
.md-to{position:absolute;top:0;width:14px;height:64px;pointer-events:none}
.md-head{position:absolute;top:0;width:2px;height:64px;background:#fff;margin-left:-1px}.md-head.run{animation:md-head 2.6s linear infinite}@keyframes md-head{from{left:var(--a)}to{left:var(--b)}}
.md-step{border:1px solid var(--outline)!important;border-radius:99px!important;padding:10px 14px!important;font-size:14px;font-weight:500;color:var(--primary)!important;text-align:center!important}
.md-switch{display:flex!important;align-items:center;gap:16px;min-height:50px}.md-switch span{flex:1}.md-switch i{width:52px;height:32px;border-radius:16px;border:2px solid var(--outline);position:relative;background:var(--surfaceContainerHighest)}
.md-switch i:after{content:"";position:absolute;left:6px;top:6px;width:16px;height:16px;border-radius:50%;background:var(--outline);transition:.2s}
.md-switch.on i{background:var(--primary);border-color:var(--primary)}.md-switch.on i:after{left:22px;top:2px;width:24px;height:24px;background:var(--onPrimary)}
.md-ctop{display:flex;align-items:center;gap:4px;min-height:60px;padding:0 16px 0 4px;flex:none}.md-ctop b{font-size:22px;font-weight:400}
.md-conv-list{padding:4px 16px 16px;display:flex;flex-direction:column;gap:14px}
.md-chosen{display:flex;align-items:center;gap:14px;padding:14px;border-radius:12px;background:var(--surfaceContainerLow)}.md-chosen>span:last-child,.md-rh>span:last-child{flex:1;min-width:0}
.md-chosen b,.md-rh b{display:block;font-size:16px;font-weight:500}.md-chosen small,.md-rh small{display:block;font-size:14px;color:var(--onSurfaceVariant)}
.md-it{width:44px;height:44px;border-radius:12px;display:grid;place-items:center;background:var(--tertiaryContainer);color:var(--onTertiaryContainer);flex:none}
.md-ch{padding:0 4px;display:grid;gap:6px}.md-ch>b{font-size:14px;font-weight:500}.md-ch>div{display:flex;flex-wrap:wrap;gap:8px}.md-ch .chip{min-height:36px;font-size:14px}
.md-check{display:flex!important;align-items:center;gap:12px;min-height:56px}.md-check i{width:18px;height:18px;border:2px solid var(--onSurfaceVariant);border-radius:2px;margin:0 3px;display:grid;place-items:center;flex:none}
.md-check.on i{background:var(--primary);border-color:var(--primary);color:var(--onPrimary)}.md-check span{flex:1}.md-check b{display:block;font-weight:400;font-size:15.5px}.md-check small{display:block;font-size:13.5px;color:var(--onSurfaceVariant)}
.md-banner{display:flex;gap:12px;padding:14px;border-radius:12px;background:var(--tertiaryContainer);color:var(--onTertiaryContainer);font-size:14px}
.md-where{margin:0;padding:0 4px;font-size:14px;color:var(--onSurfaceVariant)}
.md-foot{background:var(--surfaceContainer);padding:10px 16px 26px;flex:none}.md-foot .btn.wide{padding:15px!important;font-size:16px!important}.md-foot.two{display:flex;gap:12px}.md-foot.two>*{flex:1;text-align:center!important;padding:14px!important;font-size:15px!important}
.md-res{border-radius:12px;background:var(--surfaceContainerLow);padding:14px 14px 6px}.md-rh{display:flex;align-items:center;gap:14px}.md-ok{color:var(--primary)}.md-rb{display:flex;justify-content:flex-end;gap:8px}
.md-model{flex:1;display:flex;flex-direction:column;background:#202124;color:#e8eaed;min-height:0}.md-model .st{color:#ddd}
.md-mtop{display:flex;align-items:center;padding:4px;flex:none}.md-mtop b{flex:1;padding:0 4px;font-size:16px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.md-facts{padding:6px 16px 10px;flex:none}.md-facts>b{font-size:19px;font-weight:600}.md-facts ul{margin:3px 0 0;padding:0;list-style:none;display:flex;flex-wrap:wrap;gap:2px 14px;font-size:13.5px;line-height:1.45}.md-facts span{color:#9aa0a6}
.md-stage{flex:1;position:relative;overflow:hidden;min-height:0;display:grid;place-items:center}.md-box{position:relative;width:300px;height:290px}.md-box svg{position:absolute;inset:0;width:100%;height:100%}
.md-marks{pointer-events:none}.md-marks line{stroke:#fff;stroke-width:2;stroke-dasharray:5 4}.md-marks circle{fill:#ffb300;stroke:#202124;stroke-width:2}
.md-pt{position:absolute;width:36px;height:36px;margin:-18px 0 0 -18px;cursor:pointer}
.md-hint{position:absolute;top:8px;left:50%;transform:translateX(-50%);width:max-content;max-width:calc(100% - 32px);margin:0;padding:8px 14px;border-radius:12px;background:#303134ee;font-size:15px;line-height:1.4;text-align:center;white-space:pre-line;pointer-events:none}
.md-hint::first-line{font-weight:600}
.md-mpanel{flex:none;padding:6px 8px;border-bottom:1px solid #3c4043;background:#28292c}.md-axes{display:flex;gap:6px}.md-axes button{flex:1;min-height:44px;border-radius:12px;font-size:14px;text-align:center!important}
.md-axes .on{background:#a8c7fa;color:#062e6f!important}.md-mslider{padding:4px 10px 0;font-size:15px}.md-mslider>div{position:relative;height:44px}
.md-mslider>div:before,.md-mslider i{content:"";position:absolute;left:0;right:0;top:20px;height:4px;border-radius:2px;background:#5f6368}.md-mslider i{right:auto;background:#a8c7fa}
.md-mslider b{position:absolute;top:13px;width:18px;height:18px;margin-left:-9px;border-radius:50%;background:#a8c7fa}.md-mslider span{position:absolute;top:22px;width:1px;height:1px}
.md-bar{flex:none;padding:4px 4px 24px;background:#28292c}.md-bar>div{display:flex}
.md-bar button{flex:1 1 0;min-width:0;min-height:52px;padding:5px 0 4px!important;border-radius:12px;font-size:11.5px;line-height:1.2;color:#dadce0;text-align:center!important;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.md-bar svg{display:block;width:24px;height:24px;margin:0 auto 2px;fill:none;stroke:currentColor;stroke-width:1.6;stroke-linecap:round;stroke-linejoin:round}
.md-bar button.current{color:#a8c7fa}.md-bar button.on{background:#a8c7fa;color:#062e6f}
</style>`;

  const start = view => () => ({ view, tool: null, file: null, sel: [], scroll: { tools: 290 }, cropping: 1, cx: 0, look: { light: 0, contrast: 0, saturation: 0, warmth: 0 }, peek: 0, ask: null,
    start: 0, end: 1, atEnd: 0, playing: 0, mute: 0, target: null, quality: 85, side: 0, details: 0, done: 0, measure: 0, points: [], cut: 0, cutAt: .5, floor: 1 });

  const saved = (s, k) => Object.assign(s, start('tools')(), { toast: k.w('library_copy_saved_original_kept'), scroll: s.scroll });

  const act = {
    tool(s, id) { Object.assign(s, { tool: id, view: 'pick', sel: [] }); },
    pback(s) { s.view = 'tools'; },
    pick(s, id) {
      if (s.tool == 'convert') return void (s.sel = s.sel.includes(id) ? s.sel.filter(x => x != id) : [...s.sel, id]);
      s.file = id;
      s.view = s.tool;
    },
    clear(s) { s.sel = []; },
    add(s) { Object.assign(s, { file: s.sel[0], view: 'convert' }); },
    // il ritocco: l'angolo del ritaglio, i colori, «Prima», il salvataggio
    grip(s, v) { s.cx = clamp(v, 0, .4); },
    cropping(s) { s.cropping = 1; },
    colors(s) { s.cropping = 0; },
    light(s, f) { s.look.light = Math.round(clamp(f * 2 - 1, -1, 1) * 100) / 100; },
    contrast(s, f) { s.look.contrast = Math.round(clamp(f * 2 - 1, -1, 1) * 100) / 100; },
    saturation(s, f) { s.look.saturation = Math.round(clamp(f * 2 - 1, -1, 1) * 100) / 100; },
    warmth(s, f) { s.look.warmth = Math.round(clamp(f * 2 - 1, -1, 1) * 100) / 100; },
    before(s) { s.peek = 1; },
    save(s, v, k) {
      if (s.view == 'retouch') s.ask = 'save';
      else saved(s, k);
    },
    cancel(s) { s.ask = null; },
    saved(s, v, k) { saved(s, k); },
    leave(s) { Object.assign(s, start('tools')(), { scroll: s.scroll }); },
    // il taglio: i due bordi, i tasti per spostarli di poco, la riproduzione, l'audio
    start(s, f) { Object.assign(s, { start: clamp(f, 0, s.end - .05), atEnd: 0, playing: 0 }); },
    end(s, f) { Object.assign(s, { end: clamp(f, s.start + .05, 1), atEnd: 1, playing: 0 }); },
    side(s, v) { s.atEnd = +v; },
    nudge(s, v) {
      const by = +v * .1 / VIDEOS[s.file].s;
      if (s.atEnd) s.end = clamp(s.end + by, s.start + .05, 1); else s.start = clamp(s.start + by, 0, s.end - .05);
      s.playing = 0;
    },
    play(s) { s.playing = !s.playing; },
    mute(s) { s.mute = !s.mute; },
    // Converti
    target(s, t) { if (t != s.target) s.side = 0; s.target = t; },
    quality(s, v) { s.quality = +v; },
    longest(s, v) { s.side = +v; },
    details(s) { s.details = !s.details; },
    go(s) { s.done = 1; },
    again(s) { s.done = 0; },
    cclose(s) { Object.assign(s, start('tools')(), { scroll: s.scroll }); },
    // il modello 3D: aprirlo, misurare, tagliare
    model(s) { s.view = 'model'; },
    mback(s) { Object.assign(s, start('folder')()); },
    measure(s) { Object.assign(s, { measure: !s.measure, points: [] }); },
    point(s, p) {
      if (!s.measure) return;
      s.points = s.points.length == 1 ? [s.points[0], p] : [p];
    },
    cut(s) { s.cut = !s.cut; },
    cutAt(s, f) { s.cutAt = clamp(f, 0, 1); },
    floor(s) { s.floor = !s.floor; },
    // i tasti che le guide non usano: non fanno niente, come in una foto
    none() {},
  };

  const draw = (s, k) => STYLE + ({ tools: () => tools(s, k), pick: () => picker(s, k), retouch: () => retouch(s, k), trim: () => trim(s, k), convert: () => convert(s, k),
    folder: () => folder(s, k), model: () => model(s, k) })[s.view]();

  // da Strumenti, scorso fino a «Converti» e «Foto e video»; il modello 3D da una cartella di «Telefono»
  G.screen('media-tools', { start: start('tools'), act, draw });
  G.screen('media-model', { start: start('folder'), act, draw });
})();
