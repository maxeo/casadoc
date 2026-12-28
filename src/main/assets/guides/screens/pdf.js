/*
 * Gli strumenti PDF: la parte «Strumenti» (ui/ToolsScreen.kt), la scelta del file (ui/files/PickerScreen.kt), il visore che compila e
 * firma (ui/PdfViewer.kt, ui/FillPanel.kt, ui/SignaturePad.kt), «Unisci in un PDF» (ui/pdf/PdfMergeScreen.kt), «Dividi»
 * (ui/pdf/PdfSplitScreen.kt) e le finestre di «Comprimi» e della password (ui/pdf/PdfToolSheets.kt).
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
  const PDF_TOOLS = ['fill', 'merge', 'split', 'compress', 'password'];

  // i PDF che la scelta mostra fra i recenti, dal più nuovo: nome, pagine, peso, giorno di dicembre, cartella
  const FILES = {
    gita: { n: k => k.d.documents[0].title, pages: 2, kb: 2400, day: 18 },
    form: { n: k => k.d.names.form, pages: 1, kb: 46, day: 17 },
    spese: { n: k => k.d.names.costs, pages: 1, kb: 38, day: 11 },
    book: { n: k => k.d.names.book, pages: 6, kb: 310, day: 9, down: 1 },
  };
  const base = (k, id) => FILES[id].n(k);
  const name = (k, id) => base(k, id) + '.pdf';
  const day = (k, d) => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, d));
  const size = (k, kb) => kb >= 1000 ? `${new Intl.NumberFormat(k.lang, { maximumFractionDigits: 1 }).format(kb / 1000)} MB` : `${kb} kB`;
  // «Comprimi»: quanto pesa dopo, per livello
  const SHRINK = { light: 1900, medium: 610, strong: 410 };
  const LEVELS = [['light', 'pdftools_light', 'pdftools_light_detail'], ['medium', 'pdftools_medium', 'pdftools_medium_detail'], ['strong', 'pdftools_strong', 'pdftools_strong_detail']];

  // il modulo di prova, in px di una pagina da 794 × 1123 come in tools/screenshots/samples.py
  const FORM = [['name', 64, 354, 666, 44], ['email', 64, 434, 408, 44], ['phone', 494, 434, 236, 44], ['date', 64, 514, 236, 44], ['people', 322, 514, 150, 44]];
  const SIGN = [64, 846, 420, 150], CHECKS = 632, PAGE = 360 / 794;
  // una firma qualunque, nel riquadro di SignaturePad (744 × 292)
  const INK = 'M196 206c14-58 40-76 38-28-2 34 14 44 30 6 12-30 30-28 26 8-3 26 18 24 30-6 13-32 32-30 26 12-3 24 22 20 34-10 13-30 30-22 30 8 0 22 26 18 40-14 14-30 30-18 26 16-2 20 30 6 52-22 12-16 28-24 40-30';

  // i campi nell'ordine in cui si compilano, e a che altezza stanno sul foglio
  const steps = k => [...FORM.map(f => [f[0], f[2]]), ...k.d.form.choices.map((c, n) => ['c-' + n, CHECKS + n * 38]), ['signature', SIGN[1]]];

  const tile = (k, id) => {
    const [icon, label, c] = TOOLS[id], mine = PDF_TOOLS.includes(id);
    return `<button class="pf-tile${id == 'fill' ? ' w' : ''}"${k.on(mine ? 'tool' : 'none', mine ? id : null, { t: id })}><span class="pf-badge ${c}">${k.ico(icon)}</span><b>${k.w(label)}</b></button>`;
  };
  const heading = (k, key) => `<div class="pf-h">${k.w(key)}</div>`;

  function tools(s, k) {
    const convert = `<button class="pf-tile conv" data-a="none"><span class="pf-badge t">${k.ico('Convert')}</span><span><b>${k.w('convert_action')}</b><small>${k.w('convert_home_detail')}</small></span></button>`;
    const grid = ids => `<div class="pf-tiles">${ids.map(id => tile(k, id)).join('')}</div>`;
    return k.status() + `<div class="top" style="padding-left:20px"><b style="font-size:28px;font-weight:400;padding:0">${k.w('tools_title')}</b>${k.btn('none', 'Settings', k.w('common_settings'))}</div>`
      + `<div class="list pf-tools" data-scroll="tools"><div class="pf-card g">${k.ico('Play')}<span><b>${k.w('guides_title')}</b><small>${k.w('guides_tools_detail')}</small></span>${k.ico('Right')}</div>`
      + heading(k, 'common_create') + `<div class="pf-card p">${k.ico('Scan')}<span><b>${k.w('tools_scan')}</b><small>${k.w('tools_detail')}</small></span></div>`
      + grid(['photoPdf', 'record', 'recordVideo']) + convert
      + heading(k, 'widget_new_pdf') + grid(PDF_TOOLS) + heading(k, 'document_photos_videos') + grid(['retouch', 'trim', 'ocr'])
      + heading(k, 'widget_listen') + grid(['books', 'read', 'export']) + heading(k, 'common_phone') + grid(['clean', 'similar', 'trash', 'backup']) + '</div>'
      + k.toast(s) + k.nav(3);
  }

  // la scelta del file: si parte dai recenti, coi soli PDF; per unire si tocca per scegliere, per gli altri strumenti si apre
  function picker(s, k) {
    const n = s.sel.length;
    const top = n ? k.top(k.btn('clear', 'Close', k.w('common_clear_selection')), k.n('common_selected_count', n), k.btn('all', 'Todo', k.w('common_select_all')) + k.btn('none', 'Search', k.w('files_search_here')), 'sel')
      : k.top('pback', k.w(TOOLS[s.tool][1]), k.btn('none', 'Search', k.w('files_search_here')) + k.btn('none', 'More', k.w('common_more')));
    const chips = [['Clock', 'files_recent'], ['Document', 'common_documents'], ['Save', 'files_downloads'], ['Phone', 'files_internal_storage']]
      .map(([i, l], x) => `<span class="chip${x ? '' : ' on'}">${k.ico(x ? i : 'Check', 18)}${k.w(l)}</span>`).join('');
    const rows = Object.keys(FILES).map(id => {
      const f = FILES[id];
      return k.row({ t: id, a: 'pick', v: id, on: s.sel.includes(id), title: name(k, id),
        sub: `${size(k, f.kb)} · ${day(k, f.day)}</small><small>${f.down ? k.w('files_downloads') : k.d.names.trip}`, icon: 'Document' });
    }).join('');
    const add = n ? `<div class="pf-foot"><button class="btn wide"${k.on('add', null, { disabled: s.tool == 'merge' && n < 2 })}>${s.tool == 'merge' ? n < 2 ? k.w('files_pick_two') : k.n('files_pick_merge', n) : k.w('library_add_count', n)}</button></div>` : '';
    return k.status() + top + `<div class="pf-chips">${chips}</div><div class="list pf-pick" data-scroll="pick">${rows}</div>` + add;
  }

  /** Il modulo come lo mostra il visore: i riquadri da compilare in azzurro, quello acceso col bordo, i valori nuovi sopra. */
  function page(s, k) {
    const lit = id => s.field == id ? ' lit' : '';
    const f = k.d.form, box = (x, y, w, h) => `left:${x}px;top:${y}px;width:${w}px;height:${h}px`;
    const fields = FORM.map(([id, x, y, w, h]) => {
      const v = s.values[id];
      return `<p class="pf-l" style="left:${x}px;top:${y - 21}px">${k.esc(f[id])}</p><i class="pf-in" style="${box(x, y, w, h)}"></i>`
        + `<button class="pf-box${lit(id)}" style="${box(x, y, w, h)}"${k.on('field', id, { t: 'f-' + id })}>${v ? `<span>${k.esc(v)}</span>` : ''}</button>`;
    }).join('');
    const checks = f.choices.map((c, n) => `<i class="pf-in" style="${box(64, CHECKS + n * 38, 22, 22)}"></i><p class="pf-c" style="left:98px;top:${CHECKS + n * 38}px">${k.esc(c)}</p>`
      + `<button class="pf-box${lit('c-' + n)}" style="${box(64, CHECKS + n * 38, 22, 22)}"${k.on('check', n, { t: 'c-' + n })}>${s.checks.includes(n) ? `<svg viewBox="0 0 24 24" class="pf-tick"><path d="M4 13l5 5L20 6"/></svg>` : ''}</button>`).join('');
    const [x, y, w, h] = SIGN;
    const sign = `<p class="pf-l" style="left:${x}px;top:${y - 21}px">${k.esc(f.signature)}</p><i class="pf-in" style="${box(x, y, w, h)}"></i>`
      + `<button class="pf-box${lit('signature')}" style="${box(x, y, w, h)}"${k.on('field', 'signature', { t: 'f-signature' })}>${s.sign ? `<svg viewBox="180 110 400 140" class="pf-ink"><path d="${INK}"/></svg>`
        : `<span style="color:#3B6FB6">${k.w('pdf_signature')}</span>`}</button>`;
    return `<div class="pf-sheet" style="height:${1123 * PAGE}px"><div class="pf-page" style="transform:scale(${PAGE})"><header><h1>${k.esc(f.title)}</h1><p>${k.esc(f.subtitle)}</p></header>`
      + `<p class="pf-intro">${k.esc(f.intro)}</p><h2 style="top:290px">${k.esc(f.who)}</h2><h2 style="top:${CHECKS - 46}px">${k.esc(f.what)}</h2>${fields}${checks}${sign}<footer>${k.esc(f.footer)}</footer></div></div>`;
  }

  // il riquadro in basso, come FillPanel: nome del campo, dove si scrive, avanti e indietro
  function fillPanel(s, k, all, at, text) {
    const f = k.d.form, sign = s.field == 'signature', n = at - FORM.length, on = s.checks.includes(n), last = at == all.length - 1;
    const what = text ? `<div class="pf-of on"><input data-in="write" data-t="writing" value="${k.esc(s.values[s.field] || '')}"></div>`
      : sign ? `<button class="btn wide" data-a="sign">${k.w(s.sign ? 'pdf_sign_again' : 'pdf_sign_with_finger')}</button>`
        : `<button class="pf-ck${on ? ' on' : ''}"${k.on('check', n)}><i>${on ? k.ico('Check', 16) : ''}</i>${k.w('pdf_make_check')}</button>`;
    return `<div class="pf-fill"><div class="pf-fh"><b>${k.esc(text || sign ? f[s.field] : f.choices[n])}</b>${k.w('common_position', at + 1, all.length)}${k.btn('leave', 'Close', k.w('pdf_fields_close'))}</div>${what}`
      + `<div class="pf-ff">${s.field == 'date' ? `<button class="tb" data-a="none">${k.w('pdf_today_short')}</button>` : ''}<span>${last ? k.w(FORM.some(x => !s.values[x[0]]) ? 'pdf_fields_missing' : 'pdf_fields_done') : ''}</span>`
      + `${k.btn('before', 'Back', k.w('pdf_field_previous'))}${last ? '' : `<button class="btn" data-a="next">${k.w('pdf_field_next')}</button>`}</div></div>`;
  }

  function viewer(s, k) {
    const all = steps(k), at = all.findIndex(x => x[0] == s.field), text = at >= 0 && at < FORM.length;
    const bar = l => `<button data-a="none">${k.ico(l[0])}${k.w(l[1])}</button>`;
    return `<div class="pf-view">${k.status()}<div class="top">${k.btn('vback', 'Back', k.w('common_back'))}<b style="font-size:16px">${k.esc(s.title)}</b>`
      + (s.dirty ? `<button class="btn" data-a="save" style="margin-right:4px">${k.w('common_save')}</button>` : k.btn('none', 'Share', k.w('common_share'))) + k.btn('none', 'More', k.w('common_more')) + '</div>'
      + (at < 0 ? `<div class="pf-stage">${page(s, k)}</div><div class="pf-vbar">${[['Sign', 'pdf_signature'], ['Letter', 'pdf_write'], ['Search', 'common_search']].map(bar).join('')}</div>`
        + (s.dirty ? '' : `<div class="pf-hint">${k.ico('Edit')}${k.w('pdf_fill_hint')}</div>`)
        // il foglio sale quanto basta a vedere il campo, e in fondo si ferma
        : `<div class="pf-stage near"><div style="margin-top:${-Math.round(Math.max(0, Math.min(all[at][1] - 150, 560)) * PAGE)}px">${page(s, k)}</div></div>${fillPanel(s, k, all, at, text)}${text ? k.keyboard() : ''}`) + '</div>'
      + k.toast(s);
  }

  // dove si firma: di traverso, come fa l'app; si disegna in orizzontale e si gira
  function pad(s, k) {
    const has = s.ink > 0;
    return `<div class="pf-pad"><div class="pf-padtop">${k.btn('unsign', 'Back', k.w('document_signature_back'))}<span>${k.w('document_signature_hint')}</span>`
      + k.btn('none', 'Undo', k.w('document_signature_undo'), null, { disabled: !has }) + `<button class="tb"${k.on('none', null, { disabled: !has })}>${k.w('document_signature_clear')}</button>`
      + `<button class="btn"${k.on('signed', null, { disabled: !has })}>${k.w('common_done')}</button></div>`
      + `<button class="pf-paper" data-a="ink" data-v="1" aria-label="${k.w('document_signature_box')}"><i></i><svg viewBox="0 0 744 292" class="pf-ink"><path d="${INK}" pathLength="1" stroke-dasharray="1" stroke-dashoffset="${1 - s.ink}"/></svg>`
      + '<span data-t="ink-a" style="left:196px;top:206px"></span><span data-t="ink-b" style="left:574px;top:126px"></span></button></div>';
  }

  function merge(s, k) {
    const total = s.pieces.reduce((n, id) => n + FILES[id].pages, 0);
    const rows = s.pieces.map((id, i) => `<div class="pf-piece" data-t="p-${id}" data-drop="${id}"${i == 1 && s.lift ? ` style="transform:translateY(${-s.lift * 68}px);z-index:1;box-shadow:0 6px 16px #0003"` : ''}>`
      + `<span class="pf-handle" data-t="h-${id}" data-drag="order" data-v="${id}" aria-label="${k.w('pdftools_drag', name(k, id))}">${k.ico('Handle')}</span>`
      + `<span><b>${k.esc(name(k, id))}</b><small>${k.n('pdftools_pages', FILES[id].pages)}</small></span>${k.btn('out', 'Close', k.w('pdftools_take_out', name(k, id)), id)}</div>`).join('');
    return k.status() + k.top(k.btn('close', 'Back', k.w('common_close')), k.w('pdftools_merge'), `<button class="btn" style="margin-right:8px"${k.on('run', null, { disabled: s.pieces.length < 2 })}>${k.w('pdftools_merge_action')}</button>`)
      + `<div class="list pf-merge" data-scroll="merge"><div class="pf-of"><label>${k.w('pdftools_merge_name')}</label><input data-in="named" value="${k.esc(s.named)}"><em>.pdf</em></div>`
      + `<div class="pf-t">${s.pieces.length < 2 ? k.w('pdftools_merge_two') : k.n('pdftools_total', total)}</div>${rows}</div>` + k.toast(s);
  }

  // le pagine del libro di prova: la copertina, poi i capitoli un pezzo per pagina
  function bookPage(k, n) {
    const c = k.d.chapters, pieces = [null, [0, 0, 2], [0, 2, 5], [1, 0, 2], [1, 2, 4], [2, 0, 2]];
    if (!n) return `<div class="pf-cover"><b>${k.esc(k.d.book_title)}</b><small>${k.esc(k.d.book_author)}</small></div>`;
    const [ch, from, to] = pieces[n];
    return `<div class="pf-text">${from ? '' : `<b>${k.esc(c[ch].title)}</b>`}${c[ch].text.slice(from, to).map(p => `<p>${k.esc(p)}</p>`).join('')}</div>`;
  }

  // «1-3, 7», come PageRanges.format
  const ranges = list => {
    const out = [];
    for (const n of [...list].sort((a, b) => a - b)) {
      const last = out[out.length - 1];
      if (last && last[1] == n - 1) last[1] = n; else out.push([n, n]);
    }
    return out.map(([a, b]) => a == b ? `${a + 1}` : `${a + 1}-${b + 1}`).join(', ');
  };

  function split(s, k) {
    const count = FILES[s.file].pages, every = +s.every;
    const groups = s.mode == 'chosen' ? (s.pages.length ? 1 : 0) : s.mode == 'single' ? count : every >= 1 && every <= count ? Math.ceil(count / every) : 0;
    const chips = [['chosen', 'pdftools_mode_chosen'], ['every', 'pdftools_mode_every'], ['single', 'pdftools_mode_single']]
      .map(([m, l]) => `<button class="chip${s.mode == m ? ' on' : ''}"${k.on('mode', m)}>${s.mode == m ? k.ico('Check', 18) : ''}${k.w(l)}</button>`).join('');
    const field = s.mode == 'chosen' ? `<div class="pf-of"><label>${k.w('pdftools_pages_field')}</label><input data-in="none" value="${ranges(s.pages)}"></div>`
      : s.mode == 'every' ? `<div class="pf-of"><label>${k.w('pdftools_every_field')}</label><input data-in="every" value="${k.esc(s.every)}"></div>` : '';
    const say = !groups ? (s.mode == 'chosen' ? k.w('pdftools_pick_pages') : '') : k.n('pdftools_files', groups) + (s.mode == 'chosen' ? ' · ' + k.n('pdftools_pages', s.pages.length) : '');
    const cells = s.mode != 'chosen' ? '' : `<div class="pf-cells">${Array.from({ length: count }, (_, n) => `<button class="pf-cell${s.pages.includes(n) ? ' on' : ''}"${k.on('page', n, { t: 'pg-' + (n + 1) })} aria-label="${k.w('edit_page', n + 1)}">`
      + `<span>${bookPage(k, n)}${s.pages.includes(n) ? `<i>${k.ico('Check', 18)}</i>` : ''}</span>${n + 1}</button>`).join('')}</div>`;
    return k.status() + k.top(k.btn('close', 'Back', k.w('common_close')), k.w('pdftools_split'), `<button class="btn" style="margin-right:8px"${k.on('run', null, { disabled: !groups })}>${k.w('pdftools_split')}</button>`)
      + `<div class="list pf-split" data-scroll="split"><div class="pf-modes">${chips}</div>${field}<div class="pf-t">${say}</div>${cells}</div>` + k.toast(s);
  }

  // le finestre di «Comprimi» e della password, sopra Strumenti
  function dialog(s, k) {
    if (s.ask == 'compress') return `<div class="pf-dlg"><div class="pf-mid"><div class="pf-box2"><h4>${k.w('pdftools_compress')}</h4>${LEVELS.map(([l, t, d]) => `<button class="pf-radio${s.level == l ? ' on' : ''}"${k.on('level', l, { t: 'l-' + l })}><i></i><span><b>${k.w(t)}</b><small>${k.w(d)}</small></span></button>`).join('')}`
      + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb" data-a="shrink">${k.w('pdftools_compress')}</button></div></div></div></div>`;
    if (s.ask != 'lock') return '';
    const ready = s.pw && s.pw == s.pw2, wrong = s.pw2 && !s.pw.startsWith(s.pw2);
    const secret = (key, v, label, focus, bad) => `<div class="pf-of${focus ? ' on' : ''}${bad ? ' bad' : ''}"><label>${k.w(label)}</label><input data-in="${key}" type="password" value="${k.esc(v)}" data-t="${key}">${k.btn('none', 'Eye', k.w('common_password_show'))}</div>${bad ? `<div class="pf-bad">${k.w('pdftools_password_different')}</div>` : ''}`;
    return `<div class="pf-dlg"><div class="pf-mid"><div class="pf-box2"><h4>${k.w('pdftools_lock')}</h4>${secret('pw', s.pw, 'pdftools_password', !s.pw2, false)}${secret('pw2', s.pw2, 'pdftools_password_repeat', !!s.pw2, wrong)}`
      + `<div class="pf-banner">${k.ico('Warning', 22)}<span>${k.w('pdftools_password_forget')}</span></div>`
      + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb"${k.on('lock', null, { disabled: !ready })}>${k.w('pdftools_lock')}</button></div></div></div>${k.keyboard()}</div>`;
  }

  const STYLE = `<style>
.pf-tools{padding:0 16px 24px}.pf-h{margin:18px 0 8px;font-size:16px;font-weight:500}
.pf-card{display:flex;align-items:center;gap:14px;padding:16px;border-radius:20px;margin-bottom:8px}.pf-card>span{flex:1;min-width:0}.pf-card b{display:block;font-size:16px;font-weight:500}.pf-card small{display:block;font-size:13px}
.pf-card.g{background:var(--secondaryContainer);color:var(--onSecondaryContainer)}.pf-card.p{background:var(--primary);color:var(--onPrimary)}.pf-card.p b{font-size:17px}.pf-card>svg:first-child{width:30px;height:30px}
.pf-tiles{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-bottom:8px}.pf-tile{display:flex!important;align-items:center;gap:10px;min-height:60px;padding:10px!important;border-radius:16px!important;background:var(--surfaceContainer)!important}
.pf-tile.w{grid-column:span 2}.pf-tile b{font-size:14px;font-weight:500;line-height:1.25}
.pf-badge{width:38px;height:38px;border-radius:12px;display:grid;place-items:center;flex:none}.pf-badge svg{width:22px;height:22px}
.pf-badge.p{color:var(--primary);background:color-mix(in srgb,var(--primary) 13%,transparent)}.pf-badge.t{color:var(--tertiary);background:color-mix(in srgb,var(--tertiary) 13%,transparent)}
.pf-badge.e{color:var(--error);background:color-mix(in srgb,var(--error) 13%,transparent)}.pf-badge.s{color:var(--secondary);background:color-mix(in srgb,var(--secondary) 13%,transparent)}
.pf-tile.conv{width:100%;margin-bottom:8px}.pf-tile.conv small{display:block;font-size:12px;color:var(--onSurfaceVariant)}
.pf-chips{display:flex;gap:8px;padding:0 12px 10px;overflow:hidden;flex:none}.pf-chips .chip svg{width:18px;height:18px}
.pf-pick .row small+small{margin-top:1px}.pf-foot{background:var(--surfaceContainer);padding:10px 16px 26px;flex:none}
.pf-view{flex:1;display:flex;flex-direction:column;background:#202124;color:#fff;position:relative;min-height:0}.pf-view .st{color:#ddd}
.pf-view .top{background:#000b}.pf-stage{flex:1;display:flex;align-items:center;min-height:0;overflow:hidden}.pf-stage.near{align-items:flex-start}
.pf-vbar{display:flex;background:#000b;padding:6px 0 24px}.pf-vbar button{flex:1;display:grid;justify-items:center;gap:3px;font-size:12px;text-align:center}
.pf-hint{position:absolute;left:16px;right:16px;bottom:88px;margin:auto;width:fit-content;display:flex;align-items:center;gap:10px;padding:10px 16px;border-radius:16px;background:var(--primaryContainer);color:var(--onPrimaryContainer);font-size:14px;pointer-events:none}.pf-hint svg{width:20px;height:20px;flex:none}
.pf-sheet{width:360px;position:relative;overflow:hidden;background:#fff}
.pf-page{position:absolute;left:0;top:0;width:794px;height:1123px;transform-origin:0 0;font:16px "Segoe UI",Roboto,sans-serif;color:#22303a;background:#fff}
.pf-page *{margin:0}.pf-page header{height:176px;background:linear-gradient(100deg,#17394a,#2c6f86);color:#fff;padding:44px 64px}
.pf-page h1{font:700 38px Georgia,serif}.pf-page header p{font-size:18px;margin-top:8px;color:#d5e8ee}.pf-page h2{position:absolute;left:64px;font:700 22px Georgia,serif;color:#17394a}
.pf-intro{position:absolute;left:64px;top:206px;width:666px;line-height:1.55;color:#46545e}.pf-l{position:absolute;font-size:14px;font-weight:600;color:#4d6470}.pf-c{position:absolute;line-height:22px}
.pf-page footer{position:absolute;left:64px;right:64px;bottom:46px;border-top:1px solid #cfdce2;padding-top:12px;font-size:13px;color:#7a8a93}
.pf-in{position:absolute;border:1.4px solid #a9bcc6;border-radius:6px;background:#f7fafb}
.pf-box{position:absolute!important;background:#d6e6ff99!important;border:1.6px solid #7FA6E0!important;display:flex!important;align-items:center;padding:0 4px!important;color:#000;font:16px Helvetica,Arial,sans-serif!important}
.pf-box svg{width:100%!important;height:100%!important}.pf-tick{fill:none;stroke:#0F2378;stroke-width:3;stroke-linecap:round;stroke-linejoin:round}
.pf-box.lit{outline:5px solid #0B6B88}
.pf-fill{background:var(--surfaceContainer);color:var(--onSurface);border-radius:22px 22px 0 0;padding:4px 14px 12px;flex:none;position:relative}.pf-fill:last-child{padding-bottom:26px}
.pf-fh{display:flex;align-items:center;gap:8px;color:var(--onSurfaceVariant);font-size:14px}.pf-fh b{flex:1;font-size:16px;font-weight:500;color:var(--onSurface)}
.pf-ff{display:flex;align-items:center;gap:8px;margin-top:8px;font-size:14px;color:var(--onSurfaceVariant)}.pf-ff>span{flex:1}
.pf-ck{display:flex!important;align-items:center;gap:14px;min-height:48px;font-size:16px}.pf-ck i{width:20px;height:20px;border:2px solid var(--onSurfaceVariant);border-radius:3px;display:grid;place-items:center}.pf-ck.on i{background:var(--primary);border-color:var(--primary);color:var(--onPrimary)}
.pf-ink{fill:none;stroke:#0F2378;stroke-width:4;stroke-linecap:round;stroke-linejoin:round}
.pf-dlg{position:absolute;inset:0;background:#0006;display:flex;flex-direction:column;z-index:4;animation:cg-fade .2s}.pf-mid{flex:1;display:grid;place-items:center;min-height:0}
.pf-box2{background:var(--surfaceContainerHigh);border-radius:24px;padding:22px 22px 12px;width:304px;display:grid;gap:12px}.pf-box2 h4{margin:0 0 2px;font-size:22px;font-weight:400}
.pf-box2 .end{display:flex;justify-content:flex-end;gap:6px}.pf-box2 .tb:disabled{opacity:.38}
.pf-of{position:relative;display:flex;align-items:center;border:1px solid var(--outline);border-radius:8px;height:54px;padding:0 4px 0 14px;margin-top:6px;flex:none}
.pf-of label{position:absolute;left:10px;top:-9px;padding:0 4px;font-size:12px;background:var(--surfaceContainerHigh);color:var(--onSurfaceVariant)}
.pf-of.on{border:2px solid var(--primary)}.pf-of.on label{color:var(--primary)}.pf-of.bad{border-color:var(--error)}.pf-of.bad label{color:var(--error)}
.pf-of input{flex:1;font-size:16px;height:100%}.pf-of em{font-style:normal;color:var(--onSurfaceVariant);padding-right:10px}.pf-of .ib{width:40px}
.pf-merge .pf-of label,.pf-split .pf-of label{background:var(--background)}
.pf-bad{color:var(--error);font-size:12px;margin:-8px 0 0 16px}
.pf-banner{display:flex;gap:12px;padding:14px;border-radius:12px;background:var(--tertiaryContainer);color:var(--onTertiaryContainer);font-size:14px}
.pf-radio{display:flex!important;align-items:center;gap:14px;min-height:56px;padding:6px 0!important}.pf-radio>span{flex:1}.pf-radio b{display:block;font-size:16px;font-weight:500}.pf-radio small{display:block;font-size:14px;color:var(--onSurfaceVariant)}
.pf-radio i{width:20px;height:20px;border-radius:50%;border:2px solid var(--onSurfaceVariant);flex:none;margin:0 2px}.pf-radio.on i{border-color:var(--primary);background:radial-gradient(var(--primary) 4.5px,transparent 5px)}
.pf-pad{position:absolute;left:0;top:760px;width:760px;height:360px;transform:rotate(-90deg);transform-origin:0 0;background:var(--background);display:flex;flex-direction:column;padding:4px 18px 8px 4px}
.pf-padtop{display:flex;align-items:center;gap:4px;height:56px;flex:none}.pf-padtop>span{flex:1;font-size:14px;line-height:1.3}
.pf-paper{flex:1;position:relative;margin:4px;border-radius:12px!important;background:#fff!important;border:1px solid var(--outline)!important;overflow:hidden}
.pf-paper i{position:absolute;left:24px;right:24px;top:72%;border-top:1px solid #B9C4BF}.pf-paper svg{position:absolute;inset:0;width:100%!important;height:100%!important}.pf-paper span{position:absolute;width:2px;height:2px}
.pf-paper .pf-ink{stroke-width:5}
.pf-merge,.pf-split{padding:4px 16px 24px}.pf-t{font-size:16px;font-weight:500;margin:12px 0 14px}
.pf-piece{display:flex;align-items:center;padding:6px 4px;margin-bottom:8px;border-radius:12px;background:var(--surfaceContainerLow);position:relative;transition:box-shadow .2s}
.pf-handle{width:48px;height:48px;display:grid;place-items:center;color:var(--onSurfaceVariant);flex:none;cursor:grab}.pf-piece>span:nth-child(2){flex:1;min-width:0;padding:0 6px}
.pf-piece b{display:block;font-size:16px;font-weight:500;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.pf-piece small{display:block;font-size:14px;color:var(--onSurfaceVariant)}
.pf-modes{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:12px}.pf-modes .chip svg{width:18px;height:18px}
.pf-cells{display:grid;grid-template-columns:1fr 1fr;gap:16px 12px}.pf-cell{display:grid!important;gap:6px;justify-items:center;font-size:14px;font-weight:500}
.pf-cell>span{position:relative;width:100%;aspect-ratio:.707;background:var(--surfaceContainerHigh);border:1px solid var(--outlineVariant);padding:3px;overflow:hidden}.pf-cell.on>span{border:3px solid var(--primary)}
.pf-cell i{position:absolute;right:6px;top:6px;width:28px;height:28px;border-radius:50%;background:var(--primary);color:var(--onPrimary);display:grid;place-items:center}
.pf-cover,.pf-text{width:100%;height:100%;background:#fff;color:#222;overflow:hidden}.pf-cover{display:grid;place-content:center;text-align:center;gap:8px;padding:10px}.pf-cover b{font:700 15px Georgia,serif}.pf-cover small{font-size:9px;color:#666}
.pf-text{padding:12px 12px;font:5.2px/1.5 Georgia,serif}.pf-text b{display:block;font-size:9px;margin:6px 0 6px}.pf-text p{margin:0 0 3px;text-indent:6px}
</style>`;

  const start = (view, tool) => () => ({ view, tool, sel: [], ask: null, field: null, draft: '', values: {}, checks: [], sign: 0, ink: 0, dirty: 0, title: '', pieces: [], lift: 0, named: '',
    file: null, mode: 'chosen', pages: [], every: '2', level: 'medium', pw: '', pw2: '', scroll: { tools: 404 } });

  const act = {
    tool(s, id) { Object.assign(s, { tool: id, view: 'pick', sel: [] }); },
    pick(s, id, k) {
      if (s.tool == 'merge') return void (s.sel = s.sel.includes(id) ? s.sel.filter(x => x != id) : [...s.sel, id]);
      s.file = id;
      if (s.tool == 'fill') Object.assign(s, { view: 'viewer', title: base(k, id), field: 'name' });
      else if (s.tool == 'split') Object.assign(s, { view: 'split', pages: [], mode: 'chosen' });
      else Object.assign(s, { view: 'tools', ask: s.tool == 'compress' ? 'compress' : 'lock', level: 'medium', pw: '', pw2: '' });
    },
    pback(s) { s.view = 'tools'; },
    clear(s) { s.sel = []; },
    all(s) { s.sel = Object.keys(FILES); },
    add(s, v, k) { Object.assign(s, { view: 'merge', pieces: [...s.sel], named: `${base(k, s.sel[0])} ${k.w('pdftools_suffix_merged')}`, lift: 0, moved: 0 }); },
    close(s) { Object.assign(s, { view: 'tools', ask: null }); },
    // il trascinamento per la maniglia: la guida passa quanto si è alzata la seconda riga, il dito vero [chi, sopra chi]
    order(s, v) {
      if (Array.isArray(v)) {
        const [id, to] = v, rest = s.pieces.filter(x => x != id);
        if (id == to) return;
        const at = rest.indexOf(to), below = s.pieces.indexOf(id) < s.pieces.indexOf(to);
        rest.splice(below ? at + 1 : at, 0, id);
        s.pieces = rest;
      } else if (v < 1) s.lift = v;
      else {
        if (!s.moved) s.pieces = [s.pieces[1], s.pieces[0], ...s.pieces.slice(2)];
        Object.assign(s, { lift: 0, moved: 1 });
      }
    },
    out(s, id) { s.pieces = s.pieces.filter(x => x != id); },
    named(s, v) { s.named = v; },
    run(s, v, k) {
      if (s.view == 'merge') s.toast = k.w('files_created', `${s.named.trim()}.pdf`);
      else if (s.mode == 'chosen') s.toast = k.w('files_created', `${base(k, s.file)} ${ranges(s.pages)}.pdf`);
      else s.toast = k.n('pdftools_created', s.mode == 'single' ? FILES[s.file].pages : Math.ceil(FILES[s.file].pages / +s.every));
      Object.assign(s, { view: 'tools', ask: null });
    },
    mode(s, m) { s.mode = m; },
    page(s, n) { n = +n; s.pages = s.pages.includes(n) ? s.pages.filter(x => x != n) : [...s.pages, n]; },
    every(s, v) { s.every = v.replace(/\D/g, '').slice(0, 6); },
    level(s, l) { s.level = l; },
    shrink(s, v, k) {
      const from = FILES[s.file].kb, now = SHRINK[s.level];
      s.toast = k.w('pdftools_compressed', `${base(k, s.file)} ${k.w('pdftools_suffix_compressed')}.pdf`, size(k, from), size(k, now), 100 - Math.floor(now * 100 / from));
      s.ask = null;
    },
    pw(s, v) { s.pw = v; },
    pw2(s, v) { s.pw2 = v; },
    lock(s, v, k) {
      s.toast = k.w('files_created', `${base(k, s.file)} ${k.w('pdftools_suffix_locked')}.pdf`);
      s.ask = null;
    },
    cancel(s) { s.ask = null; },
    // il visore: si scrive in basso, col campo acceso sul foglio; le caselle si spuntano toccandole, la firma apre il riquadro di traverso
    field(s, id) { s.field = id; },
    write(s, v) {
      if (v) s.values[s.field] = v; else delete s.values[s.field];
      s.dirty = 1;
    },
    next(s, v, k) { const all = steps(k).map(x => x[0]); s.field = all[all.indexOf(s.field) + 1] || null; },
    before(s, v, k) { const all = steps(k).map(x => x[0]); s.field = all[Math.max(0, all.indexOf(s.field) - 1)]; },
    leave(s) { s.field = null; },
    check(s, n) { n = +n; s.field = 'c-' + n; s.checks = s.checks.includes(n) ? s.checks.filter(x => x != n) : [...s.checks, n]; s.dirty = 1; },
    sign(s) { s.view = 'pad'; },
    ink(s, v) { s.ink = Math.min(1, +v); },
    unsign(s) { s.view = 'viewer'; s.ink = s.sign; },
    signed(s) { Object.assign(s, { view: 'viewer', sign: 1, dirty: 1 }); },
    save(s, v, k) {
      Object.assign(s, { title: `${s.title} (${k.w(s.sign ? 'library_suffix_signed' : 'library_suffix_filled')})`, dirty: 0, field: null, toast: k.w('library_copy_saved_original_kept') });
    },
    vback(s) { if (!s.dirty) s.view = 'tools'; },
    // i tasti che le guide non usano: non fanno niente, come in una foto
    none() {},
  };

  const draw = (s, k) => STYLE + ({ tools: () => tools(s, k) + dialog(s, k), pick: () => picker(s, k), viewer: () => viewer(s, k), pad: () => pad(s, k), merge: () => merge(s, k), split: () => split(s, k) })[s.view]();

  // da Strumenti; la guida per compilare parte già dalla scelta del modulo
  G.screen('pdf-tools', { start: start('tools', null), act, draw });
  G.screen('pdf-fill', { start: start('pick', 'fill'), act, draw });
})();
