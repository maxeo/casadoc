/*
 * «Scansioni e testo»: Strumenti (ui/ToolsScreen.kt), lo scanner del telefono, le pagine da salvare (ui/edit/PhotoPdfScreen.kt col
 * nuovo aspetto del prototipo mockups/photo-pdf.html, ui/edit/ScanViews.kt), il PDF col testo riconosciuto (ui/PdfViewer.kt, ui/PdfReading.kt, ui/OcrPanel.kt) e il testo di una foto
 * (PhotoTextSheet). Lo scanner è quello dei servizi di Google: qui è disegnato semplice, senza marchi, e i suoi tasti non hanno nomi.
 * I fogli fotografati sono la ricetta e le spese dei dati di prova.
 */
'use strict';
(() => {
  const G = CasaGuides;
  const CSS = `<style>
.sc-list{flex:1;overflow-y:auto;padding:0 16px 24px;scrollbar-width:none;min-height:0;display:flex;flex-direction:column;gap:8px}.sc-list>*{flex:none}.sc-list::-webkit-scrollbar{display:none}
.sc-h{font-size:16px;font-weight:500;margin-top:10px}
.sc-card{display:flex!important;align-items:center;gap:14px;padding:16px!important;border-radius:20px!important;width:100%}.sc-card>span{flex:1;display:grid;gap:2px}.sc-card b{font-weight:500;font-size:17px}.sc-card small{font-size:13px}
.sc-card svg{width:30px;height:30px}
.sc-tiles{display:grid;grid-template-columns:1fr 1fr;gap:8px}.sc-tile{display:flex!important;align-items:center;gap:10px;padding:10px!important;min-height:60px;border-radius:16px!important;background:var(--surfaceContainer)!important;font-size:14px;font-weight:500}
.sc-tile.wide{grid-column:span 2}
.sc-badge{width:38px;height:38px;border-radius:12px;display:grid;place-items:center;flex:none}.sc-badge svg{width:22px;height:22px}
.sc-tile.conv{width:100%;margin-top:8px}.sc-tile.conv small{display:block;font-size:12px;font-weight:400;color:var(--onSurfaceVariant)}
.sc-cam{flex:1;background:#111;color:#fff;display:flex;flex-direction:column;min-height:0;position:relative}
.sc-view{flex:1;position:relative;overflow:hidden;background:linear-gradient(160deg,#6b5642,#3e3024)}
.sc-paper{position:absolute;background:#fbfaf6;color:#2b2b2b;font:400 9px/1.45 Roboto,system-ui;padding:16px 14px;box-shadow:0 6px 18px #0006;overflow:hidden}
.sc-paper h5{font-size:14px;margin:0 0 6px}.sc-paper p{margin:0}.sc-paper mark{background:#ffe850;color:inherit}.sc-paper mark.at{background:#ff9f40}
.sc-paper table{border-collapse:collapse;width:100%}.sc-paper td{border-bottom:1px solid #ccc;padding:2px 3px}
.sc-shoot{display:flex;align-items:center;justify-content:space-between;padding:18px 26px 34px;flex:none}
.sc-shutter{width:72px;height:72px;border-radius:50%!important;border:5px solid #fff!important;background:#fff4!important}
.sc-thumb{width:52px;height:64px;position:relative;border-radius:6px!important;background:#fbfaf6!important;box-shadow:3px -3px 0 #ccc}.sc-thumb b{position:absolute;right:-8px;top:-10px;min-width:22px;height:22px;border-radius:11px;background:#8ab4f8;color:#111;font-size:12px;display:grid;place-items:center}
.sc-thumb:disabled{opacity:0}
.sc-ok{width:56px;height:56px;border-radius:50%!important;display:grid!important;place-items:center;background:#8ab4f8!important;color:#111!important}.sc-ok:disabled{opacity:.3}
.sc-handle{position:absolute;width:22px;height:22px;margin:-11px 0 0 -11px;border-radius:50%;background:#8ab4f8;border:3px solid #fff;z-index:2}
.sc-spot{position:absolute;width:40px;height:40px;margin:-20px 0 0 -20px}
.sc-tools{display:flex;justify-content:space-around;align-items:center;padding:14px 10px 34px;flex:none}.sc-tools .ib{color:#fff}
.sc-chips{display:flex;gap:8px;padding:2px 12px 8px;flex:none}.sc-chips .chip{min-height:34px;border-radius:8px!important;font-weight:500}
.sc-grid{flex:1;overflow-y:auto;display:grid;grid-template-columns:1fr 1fr;gap:14px;padding:6px 14px 24px;align-content:start;min-height:0;scrollbar-width:none}.sc-grid::-webkit-scrollbar{display:none}
.sc-sheet{display:block!important;width:100%;aspect-ratio:210/297;border-radius:6px!important;overflow:hidden;position:relative;background:#fff!important}
.sc-turn{position:absolute;right:7px;bottom:7px;width:34px;height:34px;border-radius:50%;background:#0009;color:#fff;display:grid;place-items:center}.sc-turn svg{width:20px;height:20px}
.sc-cap{display:flex;align-items:center;justify-content:space-between;padding-left:6px;color:var(--onSurfaceVariant);font-size:14px}.sc-cap .ib{color:var(--onSurfaceVariant)}
.sc-add{display:grid!important;place-content:center;justify-items:center;gap:6px;width:100%;aspect-ratio:210/297;border:2px solid var(--outlineVariant)!important;border-radius:8px!important;color:var(--primary);font-size:14px;font-weight:500}
.sc-bb{flex:1;display:grid!important;justify-items:center;gap:4px;padding:8px 2px!important;color:var(--primary)!important;font-size:12px;font-weight:500;text-align:center!important}
.sc-radio{display:flex;align-items:center;gap:12px;min-height:56px}.sc-radio>span:last-child{display:grid}.sc-radio small{font-size:13.5px;color:var(--onSurfaceVariant)}
.sc-pdf{flex:1;background:#202124;color:#fff;display:flex;flex-direction:column;min-height:0;position:relative}.sc-pdf .top{background:#000b}.sc-pdf .top b{font-size:16px;font-weight:500}
.sc-pdf .bars{display:flex;background:#000b;padding-bottom:22px;margin-top:auto}.sc-pdf .bars .sc-bb{color:#fff!important}
.sc-field{flex:1;display:flex;align-items:center;gap:8px;height:48px;border-radius:24px;background:var(--surfaceContainerHigh);color:var(--onSurface);padding:0 14px;margin-right:8px}
.sc-pill{position:absolute;left:50%;bottom:110px;transform:translateX(-50%);display:flex;align-items:center;gap:12px;border-radius:99px;background:var(--inverseSurface);color:var(--inverseOnSurface);padding:13px 20px 13px 16px;font-size:14px;width:max-content;max-width:320px;z-index:3}
.sc-pill svg{width:20px;height:20px}
.sc-text{flex:1;overflow-y:auto;padding:4px 20px 20px;min-height:0;font-size:16px;line-height:1.5;user-select:text}.sc-text p{margin:0 0 10px}
.sc-photo{position:relative;overflow:hidden;background:linear-gradient(150deg,#9c7a55,#6e5236)}
.sc-photo .sc-paper{left:18%;top:10%;width:64%;height:84%;transform:rotate(-4deg);padding:6px 5px;font-size:3.6px}.sc-photo .sc-paper h5{font-size:6px;margin:0 0 2px}
</style>`;

  // la carta fotografata: la ricetta (pagina 1) o le spese (pagina 2), con [query] evidenziata
  const recipe = k => k.d.recipe.split('\n').filter(x => x.trim()).map(x => x.replace(/^#+ |^- /, ''));
  const costs = k => k.d.costs.trim().split('\n').map(r => r.split(r.includes(';') ? ';' : ','));
  const mark = (text, q, k) => {
    const t = k.esc(text);
    if (!q) return t;
    const i = text.toLowerCase().indexOf(q.toLowerCase());
    return i < 0 ? t : k.esc(text.slice(0, i)) + `<mark class="at">${k.esc(text.slice(i, i + q.length))}</mark>` + k.esc(text.slice(i + q.length));
  };
  const paper = (k, n, q) => n == 1 ? `<h5>${mark(recipe(k)[0], q, k)}</h5>${recipe(k).slice(1).map(x => `<p>${mark(x, q, k)}</p>`).join('')}`
    : `<h5>${k.d.names.costs}</h5><table>${costs(k).map(r => `<tr>${r.map(c => `<td>${k.esc(c)}</td>`).join('')}</tr>`).join('')}</table>`;
  const scanName = k => k.w('scan_name', G.documents.today(k));
  /** La parola da cercare: l'ultima della riga della farina, nella lingua dei dati. */
  const word = k => recipe(k)[1].split(' ').pop();
  const day = (k, d) => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, d));
  const mb = (k, n) => `${new Intl.NumberFormat(k.lang).format(n)} MB`;

  // Strumenti, con le stesse parti e gli stessi colori di ui/ToolsScreen.kt
  const tools = (s, k) => {
    const tint = c => `style="background:color-mix(in srgb,var(--${c}) 13%,transparent);color:var(--${c})"`;
    const tile = (a, i, l, c, wide) => `<button class="sc-tile${wide ? ' wide' : ''}"${k.on(a, null, { t: a })}><div class="sc-badge" ${tint(c)}>${k.ico(i)}</div>${k.w(l)}</button>`;
    const list = `<button class="sc-card" style="background:var(--secondaryContainer);color:var(--onSecondaryContainer)" data-a="none">${k.ico('Play')}<span><b>${k.w('guides_title')}</b><small style="font-size:14px">${k.w('guides_tools_detail')}</small></span>${k.ico('Right', 22)}</button>`
      + `<div class="sc-h">${k.w('common_create')}</div><button class="sc-card" style="background:var(--primary);color:var(--onPrimary)"${k.on('scan', null, { t: 'scan' })}>${k.ico('Scan')}<span><b>${k.w('tools_scan')}</b><small>${k.w('tools_detail')}</small></span></button>`
      + `<div class="sc-tiles">${tile('none', 'Gallery', 'edit_photo_pdf', 'primary')}${tile('none', 'Mic', 'document_record', 'primary')}${tile('none', 'Film', 'tools_record_video', 'primary')}</div>`
      + `<button class="sc-tile conv" data-a="none"><div class="sc-badge" ${tint('tertiary')}>${k.ico('Convert')}</div><span>${k.w('convert_action')}<small>${k.w('convert_home_detail')}</small></span></button>`
      + `<div class="sc-tiles">${tile('readcode', 'Qr', 'codes_read', 'primary')}${tile('createcode', 'QrAdd', 'codes_create', 'primary')}</div>`
      + `<div class="sc-h">${k.w('widget_new_pdf')}</div><div class="sc-tiles">${tile('none', 'Sign', 'tools_fill', 'error', 1)}${tile('none', 'Add', 'pdftools_merge_action', 'error')}${tile('none', 'Copy', 'pdftools_split', 'error')}${tile('none', 'Archive', 'pdftools_compress', 'error')}${tile('none', 'Lock', 'pdftools_password', 'error')}</div>`
      + `<div class="sc-h">${k.w('document_photos_videos')}</div><div class="sc-tiles">${tile('none', 'Retouch', 'tools_retouch', 'secondary')}${tile('none', 'Film', 'tools_trim', 'secondary')}${tile('none', 'Film', 'studio_title', 'secondary')}${tile('ocr', 'Letter', 'tools_ocr', 'secondary')}</div>`
      + `<div class="sc-h">${k.w('widget_listen')}</div><div class="sc-tiles">${tile('none', 'Wave', 'viewer_read_aloud', 'primary')}${tile('none', 'Save', 'tools_export', 'primary')}</div>`
      + `<div class="sc-h">${k.w('common_phone')}</div><div class="sc-tiles">${tile('none', 'Weight', 'files_cleanup', 'secondary')}${tile('none', 'Gallery', 'similar_title', 'secondary')}${tile('none', 'Trash', 'common_trash', 'secondary')}${tile('none', 'Restore', 'backup_title', 'secondary')}</div>`;
    const sheet = s.photoText ? `<div class="sheet"><div style="padding:10px 24px 28px"><h4 style="margin:4px 0 12px;font-size:22px;font-weight:400">${k.w('ocr_photo_text')}</h4>`
      + `<div style="font-size:14px;color:var(--onSurfaceVariant)">${k.w('ocr_mistakes')}</div><div style="margin:12px 0 16px;font-size:16px;white-space:pre-line">${k.esc(recipe(k).join('\n'))}</div>`
      + `<div style="display:flex;gap:12px"><button class="chip" style="border-radius:99px!important;padding:10px 22px!important;color:var(--primary);font-weight:600;border-color:var(--outline)!important"${k.on('copy', null, { t: 'copy' })}>${k.w(s.copied ? 'common_copied' : 'common_copy')}</button>`
      + `<button class="btn" data-a="none">${k.w('common_share')}</button></div></div></div>` : '';
    return `<div class="top" style="padding-left:20px"><b style="font-size:28px;font-weight:400;padding:0">${k.w('tools_title')}</b>${k.btn('none', 'Settings', k.w('common_settings'))}</div>`
      + `<div class="sc-list" data-scroll="tools">${list}</div>` + k.toast(s) + k.nav(3) + sheet;
  };

  // lo scanner: l'inquadratura col foglio, poi le pagine coi bordi da correggere
  const camera = (s, k) => {
    const n = s.shots;
    const sheetIn = `<div class="sc-paper" style="left:58px;top:70px;width:240px;height:330px;transform:rotate(-5deg)">${paper(k, n ? 2 : 1)}</div>`
      + `<div style="position:absolute;left:52px;top:62px;width:252px;height:346px;transform:rotate(-5deg);border:3px solid #8ab4f8;border-radius:4px"></div>`;
    return `<div class="sc-cam"><div class="top">${k.btn('none', 'Close', k.w('common_close'))}<b></b></div><div class="sc-view">${sheetIn}</div>`
      + `<div class="sc-shoot"><button class="sc-thumb"${k.on('review', null, { t: 'thumb', disabled: !n })}>${n ? `<b>${n}</b>` : ''}</button>`
      + `<button class="sc-shutter"${k.on('shoot', null, { t: 'shutter' })}></button><span style="width:52px"></span></div></div>`;
  };
  const review = (s, k) => {
    // gli angoli del foglio: quello in alto a destra è venuto storto finché non lo si sposta
    const corners = [[40, 40], [s.fixed ? 300 : 322, s.fixed ? 40 : 18], [300, 470], [40, 470]];
    const line = corners.map(([x, y]) => `${x},${y}`).join(' ');
    return `<div class="sc-cam"><div class="top">${k.btn('none', 'Back', k.w('common_back'))}<b style="text-align:center">${k.w('common_position', 1, s.shots)}</b><span style="width:46px"></span></div>`
      + `<div class="sc-view" style="background:#111"><div class="sc-paper" style="left:40px;top:40px;width:260px;height:430px;font-size:11px">${paper(k, 1)}</div>`
      + `<svg viewBox="0 0 360 520" style="position:absolute;left:0;top:0;width:360px;height:520px;pointer-events:none"><polygon points="${line}" fill="none" stroke="#8ab4f8" stroke-width="3"/></svg>`
      + corners.map(([x, y], i) => `<span class="sc-handle" style="left:${x}px;top:${y}px"${i == 1 ? ` data-t="corner" data-drag="corner"` : ''}></span>`).join('')
      + `<span class="sc-spot" style="left:300px;top:40px" data-t="edge" data-drop="edge"></span></div>`
      + `<div class="sc-tools">${k.btn('none', 'Rotate', k.w('scan_turn', 1))}${k.btn('none', 'Trash', k.w('common_delete'))}${k.btn('none', 'Add', k.w('common_add'))}`
      + `<button class="sc-ok"${k.on('keep', null, { t: 'keep' })} aria-label="${k.w('common_done')}">${k.ico('Check')}</button></div></div>`;
  };

  // le pagine tornate dallo scanner, da salvare: come in PDF da foto (prototipo mockups/photo-pdf.html), ognuna grande come uscirà nel PDF
  const GRIP = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"><path d="M9 6h.1M15 6h.1M9 12h.1M15 12h.1M9 18h.1M15 18h.1"/></svg>';
  const pages = (s, k) => {
    // la scansione è già ritagliata: riempie il foglio A4 senza margini
    const sheet = (n, i) => `<button class="sc-sheet" data-a="none" aria-label="${k.w('edit_page', i + 1)}"><div class="sc-paper" style="left:0;top:0;width:200%;height:200%;transform:scale(.5);transform-origin:0 0;font-size:11px;padding:20px 16px;box-shadow:none">${paper(k, n)}</div><span class="sc-turn">${k.ico('Rotate')}</span></button>`;
    const tiles = Array.from({ length: s.shots }, (x, i) => `<div>${sheet(i + 1, i)}<div class="sc-cap"><span>${i + 1}</span><span class="ib" role="button" aria-label="${k.w('pages_move', i + 1)}">${GRIP}</span></div></div>`).join('')
      + `<div><button class="sc-add" data-a="none">${k.ico('Add')}${k.w('common_add')}</button></div>`;
    const dialog = s.ask ? `<div class="dialog"><div><h4 style="font-size:23px;font-weight:400">${k.w('scan_save_title')}</h4><div class="dc-in"><i>${k.w('common_name')}</i>${scanName(k)}</div>`
      + `<div style="margin-top:8px">${[['scan_as_pdf', 'scan_as_pdf_detail', 1], ['scan_as_images', 'scan_as_images_detail', 0]].map(([t, d, on]) =>
        `<div class="sc-radio"><span class="dc-radio${on ? ' on' : ''}"></span><span><b style="font-weight:500">${k.w(t)}</b><small>${k.w(d)}</small></span></div>`).join('')}</div>`
      + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb"${k.on('store', null, { t: 'store' })}>${k.w('common_save')}</button></div></div></div>` : '';
    const title = `<button data-a="none" style="flex:1;min-width:0;padding:4px 6px;display:grid;gap:2px"><b style="font-size:16px;font-weight:500;padding:0;white-space:normal;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical">${scanName(k)}</b>`
      + `<small style="font-size:12px;color:var(--onSurfaceVariant)">${k.n('pages_count_size', s.shots, mb(k, 0.8))}</small></button>`;
    return `<div class="top" style="height:64px;gap:4px;padding-right:8px">${k.btn('none', 'Back', k.w('common_close'))}${title}<button class="btn"${k.on('save', null, { t: 'save' })}>${k.w('common_save')}</button></div>`
      + `<div class="sc-chips"><button class="chip" data-a="none">${k.w('pages_sheet')} · ${k.w('pages_fit_a4')}</button></div>`
      + `<div class="sc-grid">${tiles}</div><div class="dc-bars"><div><button class="sc-bb" data-a="none">${k.ico('Scan')}${k.w('scan_scan')}</button><button class="sc-bb" data-a="none">${k.ico('Photo')}${k.w('edit_take')}</button>`
      + `<button class="sc-bb" data-a="none">${k.ico('Gallery')}${k.w('edit_gallery')}</button><button class="sc-bb" data-a="none">${k.ico('File')}${k.w('pages_pdf')}</button></div></div>` + dialog;
  };

  // il PDF nel visore: una pagina, la ricerca, e il testo da solo
  const pdf = (s, k) => {
    const n = s.pdf == 'scan' ? s.shots : 1, title = s.pdf == 'scan' ? scanName(k) : k.d.names.recipe;
    const found = s.query && recipe(k).some(x => x.toLowerCase().includes(s.query.toLowerCase()));
    const top = s.searching ? `<div class="top">${k.btn('unsearch', 'Back', k.w('common_close_search'), null, { t: 'unsearch' })}<div class="sc-field" data-t="query">${k.ico('Search', 22)}<span class="caret">${k.esc(s.query)}</span></div></div>`
      : `<div class="top">${k.btn('none', 'Back', k.w('common_back'))}<b>${title}</b>${n > 1 ? `<span style="font-size:14px;font-weight:500;padding:0 4px">${k.w('common_position', 1, n)}</span>` : ''}${k.btn('none', 'Share', k.w('common_share'))}${k.btn('none', 'More', k.w('common_more'))}</div>`;
    const page = `<div style="flex:1;position:relative;min-height:0;overflow:hidden"><div class="sc-paper" style="left:30px;top:${s.searching ? 30 : 60}px;width:300px;height:420px;font-size:12px;padding:24px 20px">${paper(k, 1, found && s.searching ? s.query : '')}</div></div>`;
    const bottom = s.searching ? `<div style="display:flex;align-items:center;background:#000b;padding:4px 16px;min-height:52px;font-size:16px">${!s.query ? k.w('common_search_type') : found ? k.w('common_position', 1, 1) : k.w('common_not_found')}</div>${k.keyboard()}`
      : `<div class="bars">${[['Grid', 'pdf_pages', 'none'], ['Search', 'common_search', 'search'], ['Letter', 'pdf_text_only', 'text']].map(([i, l, a]) =>
        `<button class="sc-bb"${k.on(a, null, { t: a })}>${k.ico(i)}${k.w(l)}</button>`).join('')}</div>`;
    const pill = s.pill ? `<div class="sc-pill" role="status">${k.ico('Letter')}${k.w('ocr_done')}</div>` : '';
    return `<div class="sc-pdf">${top}${page}${pill}${bottom}</div>`;
  };
  const text = (s, k) => {
    const menu = s.menu ? `<div class="menu"><button data-a="none">${k.ico('Save')}${k.w('audio_save_as')}</button><button${k.on('copyall', null, { t: 'copyall' })}>${k.ico('Copy')}${k.w('audio_copy_all')}</button></div>` : '';
    return `<div class="top">${k.btn('untext', 'Back', k.w('pdf_back_to_page'))}<b>${k.d.names.recipe}</b>${k.btn('menu', 'More', k.w('common_more'), null, { t: 'menu' })}</div>`
      + `<div class="sc-text"><p style="font-size:14px;color:var(--onSurfaceVariant)">${k.w('ocr_mistakes')}</p>${recipe(k).map(x => `<p>${k.esc(x)}</p>`).join('')}</div>`
      + `<div class="bar" style="justify-content:center;padding:10px 10px 30px">${k.btn('none', 'Play', k.w('viewer_read_aloud'))}</div>` + menu + k.toast(s);
  };

  // la scelta della foto, coi pezzi di Telefono (ui/files/PickerScreen.kt)
  const picker = (s, k) => {
    const photo = `<div class="ic sc-photo" style="width:41px;height:41px"><div class="sc-paper">${paper(k, 1)}</div></div>`;
    const rows = [k.row({ t: 'note', a: 'read', v: 'note', title: `${k.d.names.recipe}.jpg`, sub: `${mb(k, 1.2)} · ${day(k, 26)}`, icon: 'Photo' }).replace(/<div class="ic">[\s\S]*?<\/div>/, photo)]
      .concat(['lighthouse', 'lake', 'dunes'].map(n => k.row({ a: 'none', title: `${k.d.names[n]}.jpg`, sub: `213 kB · ${day(k, 16)}`, thumb: k.img(n) }))).join('');
    return `<div class="top">${k.btn('none', 'Back', k.w('common_back'))}<b>${k.w('tools_ocr')}</b>${k.btn('none', 'Search', k.w('common_search'))}${k.btn('none', 'More', k.w('common_more'))}</div>`
      + `<div style="display:flex;gap:8px;padding:0 12px 10px"><span class="chip on">${k.ico('Clock', 18)}${k.w('files_recent')}</span><span class="chip">${k.ico('Phone', 18)}${k.w('files_internal_storage')}</span></div>`
      + `<div class="list">${rows}</div>`;
  };

  const start = at => () => ({ at, shots: 0, fixed: false, ask: false, pdf: 'scan', searching: false, query: '', pill: false, menu: false, photoText: false, copied: false });
  const def = {
    act: {
      none() {},
      cancel(s) { s.ask = false; },
      // lo scanner
      scan(s) { s.at = 'camera'; s.shots = 0; },
      shoot(s) { s.shots = Math.min(2, s.shots + 1); },
      review(s) { s.at = 'review'; },
      corner(s) { s.fixed = true; },
      keep(s) { s.at = 'pages'; },
      save(s) { s.ask = true; },
      store(s) { s.ask = false; s.at = 'pdf'; s.pdf = 'scan'; },
      // il PDF
      open(s) { s.at = 'pdf'; s.pdf = 'recipe'; s.pill = true; },
      search(s) { s.searching = true; s.query = ''; s.pill = false; },
      find(s, v) { s.query = v; },
      unsearch(s) { s.searching = false; },
      text(s) { s.at = 'text'; },
      untext(s) { s.at = 'pdf'; s.menu = false; },
      menu(s) { s.menu = !s.menu; },
      copyall(s, v, k) { s.menu = false; s.toast = k.w('audio_text_copied'); },
      // il testo di una foto
      ocr(s) { s.at = 'picker'; },
      read(s) { s.at = 'tools'; s.photoText = true; s.copied = false; },
      copy(s) { s.copied = true; },
      // i tasti dell'elenco dei documenti
      settings() {}, templates() {}, create() {},
      // i codici hanno la loro schermata (screens/codes.js)
      readcode() {}, createcode() {},
    },
    draw(s, k) {
      const views = { tools, camera, review, pages, pdf, text, picker };
      const body = s.at == 'library'
        ? G.documents.library(s, k, [{ t: 'recipe', a: 'open', title: k.d.names.recipe + '.pdf', sub: `${k.w('viewer_document')} · ${day(k, 26)} · ${mb(k, 0.4)}`, icon: 'File', when: k.w('library_added_when', k.w('common_now')) }])
        : views[s.at](s, k);
      return G.documents.css + CSS + k.status() + body;
    },
  };
  G.screen('scan', Object.assign({ start: start('tools') }, def));
  // lo stesso, partendo dai documenti con un PDF scansionato altrove
  G.screen('scan-pdf', Object.assign({ start: start('library') }, def));
  G.scan = { word, tools, css: CSS };
})();
