/*
 * «Documenti»: l'elenco (ui/LibraryScreen.kt), un documento da leggere e da scrivere (ui/DocumentScreen.kt, ui/edit/TextBar.kt), i modelli
 * (ui/TemplatesCard.kt, ui/edit/TemplatesScreen.kt, ui/edit/FileEditorScreen.kt) e le impostazioni del blocco (ui/settings, ui/lock).
 * I documenti e le voci da spuntare sono quelli di prova di data/demo.
 */
'use strict';
(() => {
  const G = CasaGuides;
  const CSS = `<style>
.dc-head{display:flex;align-items:center;padding:8px 4px 0 16px;flex:none}.dc-head b{flex:1;font-size:30px;font-weight:400}
.dc-search{display:flex;align-items:center;gap:10px;margin:8px 16px 10px;height:52px;border-radius:28px;background:var(--surfaceContainerHigh);padding:0 16px;color:var(--onSurfaceVariant);flex:none}
.dc-list{flex:1;overflow-y:auto;padding:0 16px 90px;scrollbar-width:none;min-height:0;display:grid;gap:10px;align-content:start}.dc-list::-webkit-scrollbar{display:none}
.dc-card{display:flex!important;gap:14px;padding:14px 8px 14px 14px!important;border-radius:16px!important;background:var(--surfaceContainerLow)!important;width:100%}
.dc-card>span{flex:1;min-width:0;display:grid;gap:3px}.dc-card b{font-size:16px;font-weight:500}.dc-card small{font-size:13.5px;color:var(--onSurfaceVariant);display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.dc-card.in{animation:cg-in .5s}
.dc-tpl{display:flex!important;align-items:center;gap:14px;padding:12px!important;border-radius:16px!important;background:var(--tertiaryContainer)!important;color:var(--onTertiaryContainer)!important;width:100%}
.dc-tpl>span{flex:1;display:grid;gap:2px}.dc-tpl b{font-size:16px;font-weight:500}.dc-tpl small{font-size:13.5px}
.dc-fab{position:absolute;right:16px;bottom:96px;display:flex!important;align-items:center;gap:10px;height:56px;padding:0 20px 0 16px!important;border-radius:16px!important;background:var(--primary)!important;color:var(--onPrimary)!important;font-size:16px;font-weight:500;box-shadow:0 3px 8px #0003;z-index:2}
.dc-row{display:flex!important;width:100%;align-items:center;gap:18px;padding:10px 24px!important;min-height:60px}.dc-row>span{display:grid;gap:1px}.dc-row b{font-weight:500;font-size:15.5px}
.dc-row small{font-size:13.5px;color:var(--onSurfaceVariant)}.dc-row svg{color:var(--primary)}
.dc-in{border:1.5px solid var(--primary);border-radius:6px;padding:16px 12px 12px;position:relative;font-size:16px}.dc-in i{position:absolute;top:-9px;left:9px;background:var(--surfaceContainerHigh);padding:0 4px;font:400 12px Roboto,system-ui;color:var(--primary)}
.dc-in .sel{background:color-mix(in srgb,var(--primary) 30%,transparent)}
.dc-body{flex:1;overflow-y:auto;padding:4px 20px 20px;scrollbar-width:none;min-height:0}.dc-body::-webkit-scrollbar{display:none}
.dc-body h1{font-size:27px;font-weight:400;margin:0 0 6px;line-height:1.2}.dc-meta{font-size:14px;color:var(--onSurfaceVariant)}
.dc-chips{display:flex;gap:8px;margin-top:8px}.dc-chips span{display:flex;align-items:center;gap:6px;border:1px solid var(--outlineVariant);border-radius:99px;padding:7px 14px;font-size:13.5px}
.dc-chips svg{width:18px;height:18px;color:var(--primary)}
.dc-task{display:flex!important;align-items:center;gap:12px;padding:6px 0!important;font-size:16px;width:100%}
.dc-box{width:20px;height:20px;border-radius:3px;border:2px solid var(--onSurfaceVariant);display:grid;place-items:center;flex:none}
.dc-box.on{background:var(--primary);border-color:var(--primary);color:var(--onPrimary)}.dc-box svg{width:16px;height:16px}.dc-task.on>span{text-decoration:line-through;color:var(--onSurfaceVariant)}
.dc-sec{display:flex;justify-content:space-between;margin:28px 0 10px;font-size:14px;font-weight:600;color:var(--primary)}
.dc-tiles{display:grid;grid-template-columns:1fr 1fr;gap:8px}.dc-tiles img{width:100%;aspect-ratio:1;object-fit:cover;border-radius:12px;display:block}
.dc-tiles .in{animation:cg-in .5s}
.dc-bars{display:flex;background:var(--surfaceContainer);flex:none;flex-direction:column;padding-bottom:22px}.dc-bars>div{display:flex}
.dc-bb{flex:1;display:grid!important;justify-items:center;gap:4px;padding:8px 2px!important;color:var(--primary)!important;font-size:12px;font-weight:500;text-align:center!important}
.dc-bb:disabled{color:color-mix(in srgb,var(--onSurface) 38%,transparent)!important}
.dc-rec{margin:10px;border-radius:24px;background:var(--errorContainer);color:var(--onErrorContainer);display:flex;align-items:center;gap:10px;padding:8px 10px 8px 18px}
.dc-rec>span{flex:1;min-width:0;display:grid}.dc-rec b{display:flex;align-items:center;gap:9px;font-size:20px;font-weight:400}.dc-rec b:before{content:"";width:10px;height:10px;border-radius:50%;background:var(--error)}
.dc-rec small{font-size:13.5px}.dc-rec i{flex:1;height:22px;background:repeating-linear-gradient(90deg,var(--error) 0 3px,transparent 3px 6px);opacity:.7;-webkit-mask:linear-gradient(transparent 35%,#000 35% 65%,transparent 65%);mask:linear-gradient(transparent 35%,#000 35% 65%,transparent 65%)}
.dc-round{width:50px;height:50px;border-radius:50%;display:grid!important;place-items:center;flex:none}
.dc-rc{display:flex;align-items:center;gap:14px;padding:8px 4px 8px 12px;border-radius:16px;background:var(--surfaceContainerLow)}.dc-rc>span{flex:1;display:grid}.dc-rc small{color:var(--onSurfaceVariant);font-size:13.5px}
.dc-tb{display:flex;overflow-x:auto;padding:0 6px;scrollbar-width:none;flex:none;background:var(--surfaceContainer)}.dc-tb::-webkit-scrollbar{display:none}
.dc-tb button{width:48px;height:48px;display:grid!important;place-items:center;border-radius:12px;flex:none}.dc-tb button.on{background:var(--primaryContainer);color:var(--onPrimaryContainer)}.dc-tb button:disabled{opacity:.38}
.dc-pane{border-radius:16px;background:var(--surfaceContainerLow);overflow:hidden}.dc-pane>button,.dc-pane>div{border-top:1px solid var(--outlineVariant)}.dc-pane>:first-child{border-top:0}
.dc-item{display:flex!important;width:100%;align-items:center;gap:14px;padding:10px 14px!important;min-height:64px}.dc-item>span{flex:1;display:grid;gap:1px}.dc-item b{font-weight:500}
.dc-item small{font-size:13.5px;color:var(--onSurfaceVariant)}.dc-item .ic{width:40px;height:40px}.dc-item>svg:last-child{width:20px;height:20px;color:var(--outline)}
.dc-pick{display:flex!important;width:100%;align-items:center;gap:16px;padding:10px 16px!important;min-height:56px}.dc-pick>span{flex:1;display:grid;gap:2px}.dc-pick small{font-size:13.5px;color:var(--onSurfaceVariant)}
.dc-pick em{font-style:normal;font-size:13.5px;color:var(--primary)}
.dc-seg{display:flex;margin-top:10px;background:var(--surfaceContainerHigh);border-radius:12px;padding:4px}.dc-seg button{flex:1;text-align:center!important;padding:8px 6px!important;min-height:48px;border-radius:9px;font-size:13.5px;line-height:1.25;color:var(--onSurfaceVariant)}
.dc-seg button.on{background:var(--primary);color:var(--onPrimary);font-weight:600}
.dc-radio{width:20px;height:20px;border-radius:50%;border:2px solid var(--onSurfaceVariant);flex:none}.dc-radio.on{border-color:var(--primary);background:radial-gradient(var(--primary) 0 4.5px,transparent 5px)}
.dc-auth{position:absolute;left:0;right:0;bottom:0;background:var(--surfaceContainerHigh);border-radius:28px 28px 0 0;padding:26px 24px 40px;display:grid;justify-items:center;gap:8px;z-index:5;animation:cg-fade .2s}
.dc-auth h4{margin:0;font-size:22px;font-weight:400}.dc-finger{width:76px;height:76px;margin:22px 0 8px;border-radius:50%;display:grid!important;place-items:center!important;background:var(--primaryContainer)!important;color:var(--onPrimaryContainer)!important}
.dc-finger svg{width:38px;height:38px}
.dc-guide{border-radius:16px;background:var(--surfaceContainerHigh);padding:4px 4px 6px 16px;margin-bottom:8px}.dc-guide>div{display:flex;align-items:center;min-height:52px;font-weight:600;font-size:16px}
.dc-guide>div b{flex:1;font-weight:500}.dc-guide p{margin:0 12px 0 0;font-size:13.5px;color:var(--onSurfaceVariant);white-space:pre-line}.dc-guide .tb{display:block;margin:0 0 0 auto}
.dc-code{font-size:15px;line-height:1.5;padding:12px 18px;flex:1;min-height:0}.dc-code h2{font-size:21px;font-weight:600;margin:0 0 6px}
</style>`;

  // la data di oggi, come la scrive l'app nei nomi proposti (longDay)
  const today = k => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'long', year: 'numeric' }).format(new Date(2026, 11, 26));
  const short = (k, iso) => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(iso));
  // le voci da spuntare di un testo dei dati di prova
  const tasks = text => [...text.matchAll(/^- \[[ x]\] (.+)$/gm)].map(m => m[1]);
  // il testo senza i segni del Markdown, per l'anteprima delle schede
  const plain = text => text.replace(/!\[[^\]]*\]\([^)]*\)/g, '').replace(/^[#\-\d. []+x?\]? ?/gm, '').replace(/[*=]/g, '').replace(/\s+/g, ' ').trim();
  /** La voce da aggiungere nella guida: l'ultima della lista del primo documento. */
  const todo = k => tasks(k.d.documents[0].text).pop();
  /** Il modello della guida: la lista dei libri, come file Markdown. */
  const template = k => `${k.d.documents[2].title}.md`;

  /** L'elenco dei documenti: lo usa anche lo schermo delle scansioni. [extra] sono schede in cima ({ t, title, sub, icon, thumb, fresh }). */
  const library = (s, k, extra = []) => {
    const head = `<div class="dc-head"><b>CasaDoc</b>${k.btn('none', 'NewFolder', k.w('common_new_folder'))}${k.btn('none', 'Sort', k.w('common_sort'))}${k.btn('settings', 'Settings', k.w('common_settings'))}${k.btn('none', 'More', k.w('common_more'))}</div>`;
    const search = `<div class="dc-search">${k.ico('Search', 22)}<span>${k.w('library_search')}</span></div>`;
    const card = c => `<button class="dc-card${c.fresh ? ' in' : ''}"${k.on(c.a || 'none', c.v, { t: c.t })}>${c.thumb ? `<span class="ic" style="width:44px;height:44px;background:#fff center/cover url('${c.thumb}')"></span>`
      : `<div class="ic${c.kind ? ' ' + c.kind : ''}" style="width:44px;height:44px">${k.ico(c.icon || 'Notes')}</div>`}<span><b>${c.title}</b><small style="-webkit-line-clamp:1">${c.sub}</small>${c.preview ? `<small>${c.preview}</small>` : ''}${c.when ? `<small style="font-size:12px">${c.when}</small>` : ''}</span>${k.ico('More', 22)}</button>`;
    const docs = k.d.documents.filter((d, i) => i != 2).map((d, i) => card({ t: 'doc' + i, title: d.title, sub: `${k.w('library_kind_notes')} · ${short(k, d.date)}`, preview: plain(d.text),
      when: k.w('library_edited_when', short(k, d.date)) }));
    const tpl = `<button class="dc-tpl"${k.on('templates', null, { t: 'templates' })}><div class="ic" style="background:var(--tertiary);color:var(--onTertiary)">${k.ico('Templates')}</div><span><b>${k.w('library_templates')}</b><small>${k.n('library_templates_count', 4)}</small></span>${k.ico('Right', 22)}</button>`;
    return head + search + `<div class="dc-list" data-scroll="library">${tpl}${extra.map(card).join('')}${docs.join('')}</div>`
      + `<button class="dc-fab"${k.on('create', null, { t: 'new' })} aria-label="${k.w('library_new_document')}">${k.ico('Add')}${k.w('library_new')}</button>` + k.toast(s) + k.nav(0);
  };

  // le scelte di «Nuovo documento», con le icone di ui/edit/NewFileSheet.kt
  const KINDS = [['pdf', 'Scan', 'pages_new', 'pages_new_detail'], ['photo', 'Photo', 'common_photo', 'edit_photo_detail'],
    ['video', 'Film', 'common_video', 'edit_video_detail'], ['rec', 'Mic', 'common_recording', 'edit_recording_detail'],
    ['tpl', 'Templates', 'edit_from_template', 'edit_from_template_detail'], ['other', 'File', 'edit_other_kinds', 'edit_other_kinds_detail']];
  const ADD = [['scan', 'Scan', 'pages_new', 'pages_new_detail'], ['camera', 'Photo', 'document_take_photo', 'document_take_photo_detail'],
    ['gallery', 'Gallery', 'document_photos_videos', 'document_photos_videos_detail'], ['docs', 'Document', 'library_from_documents', 'document_from_documents_detail'], ['file', 'File', 'common_file', 'document_file_detail']];
  const sheet = (k, title, rows, act, first = '') => `<div class="sheet"><div><h4 style="margin-left:24px">${title}</h4>${first}${rows.map(([v, i, t, d]) =>
    `<button class="dc-row"${k.on(act, v, { t: v })}>${k.ico(i)}<span><b>${k.w(t)}</b><small>${k.w(d)}</small></span></button>`).join('')}</div></div>`;
  // la nota, in cima e in evidenza
  const noteCard = k => `<div style="padding:6px 16px"><button class="dc-tpl" style="background:var(--primaryContainer)!important;color:var(--onPrimaryContainer)!important"${k.on('kind', 'notes', { t: 'notes' })}><div class="ic" style="background:var(--primary);color:var(--onPrimary)">${k.ico('Notes')}</div>`
    + `<span><b>${k.w('edit_note')}</b><small>${k.w('edit_note_detail')}</small></span>${k.ico('Right', 22)}</button></div>`;
  const nameDialog = (k, title, label, value, chosen, act) => `<div class="dialog"><div><h4 style="font-size:23px;font-weight:400">${title}</h4><div class="dc-in"><i>${label}</i><span class="sel">${value.slice(0, chosen)}</span>${value.slice(chosen)}</div>`
    + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb"${k.on(act, null, { t: 'create' })}>${k.w('common_create')}</button></div></div></div>`;

  // la barra sopra la tastiera, per il Markdown (ui/edit/TextBar.kt)
  const textBar = (s, k) => `<div class="dc-tb" data-scroll="textbar">${[['Heading', 'document_heading'], ['Bold', 'document_bold'], ['Italic', 'document_italic'], ['List', 'document_list'],
    ['Numbered', 'edit_numbered_list'], ['Todo', 'document_checkbox'], ['Quote', 'document_quote'], ['Link', 'edit_link']].map(([i, l]) =>
    `<button${k.on(i == 'Todo' ? 'task' : 'none', null, { t: i == 'Todo' ? 'task' : null })} aria-label="${k.w(l)}" class="${i == 'Todo' && s.task != null && s.editing ? 'on' : ''}">${k.ico(i)}</button>`).join('')}`
    + `<button data-a="none" aria-label="${k.w('document_undo')}"${s.task == null ? ' disabled' : ''}>${k.ico('Undo')}</button><button data-a="none" aria-label="${k.w('document_redo')}" disabled>${k.ico('Redo')}</button></div>`;

  const check = (k, on, text, act, v) => `<button class="dc-task${on ? ' on' : ''}"${k.on(act, v, { t: 'task' + v })}><span class="dc-box${on ? ' on' : ''}">${on ? k.ico('Check') : ''}</span><span>${text}</span></button>`;

  // un documento di appunti: da leggere, o da scrivere con la tastiera aperta
  const notes = (s, k) => {
    const title = s.doc;
    if (s.editing) {
      const top = `<div class="top">${k.btn('done', 'Back', k.w('document_back'))}<b style="font-size:16px;font-weight:500">${s.newborn ? '' : title}</b><span style="font-size:13px;font-weight:500;color:var(--onSurfaceVariant);padding:0 6px">${k.w('document_saved')}</span>`
        + `${k.btn('none', 'Code', k.w('edit_show_code'))}<button class="btn" style="margin:0 8px 0 2px"${k.on('done', null, { t: 'done' })}>${k.w('common_done')}</button></div>`;
      const text = s.task == null ? `<div class="caret" style="padding:6px 0"></div>`
        : `<div class="dc-task"><span class="dc-box"></span><span class="caret">${k.esc(s.task)}</span></div>`;
      const name = s.newborn ? `<div style="padding:14px 16px;font-size:22px;color:var(--onSurfaceVariant);border-bottom:1px solid var(--outlineVariant)">${k.w('edit_title_optional')}</div>` : '';
      return top + name + `<div class="dc-body" style="padding-top:12px">${text}</div>` + `<div class="dc-bars" style="padding:0">${s.rec ? recorder(k) : ''}${textBar(s, k)}</div>` + k.keyboard();
    }
    const chips = [s.recs ? `<span>${k.ico('Mic')}${k.n('common_recordings_count', s.recs)}</span>` : '', s.photo ? `<span>${k.ico('Clip')}${k.n('common_attachments_count', 1)}</span>` : ''].join('');
    const body = `<h1>${title}</h1><div class="dc-meta">${k.w('library_kind_notes')} · ${today(k)} · ${k.w('document_modified_when', k.w('common_now'))}</div>${chips ? `<div class="dc-chips">${chips}</div>` : ''}`
      + `<div style="margin-top:16px">${s.task != null ? check(k, s.ticked, k.esc(s.task), 'tick', 0) : ''}</div>`
      + (s.recs ? `<div class="dc-sec"><span>${k.w('common_recordings')}</span><span>${s.recs}</span></div><div class="dc-rc">${k.btn('none', 'Play', k.w('common_recording'))}<span><b style="font-weight:500">${k.w('library_recording_number', 1)}</b><small>0:12</small></span>${k.btn('none', 'More', k.w('common_more'))}</div>` : '')
      + (s.photo ? `<div class="dc-sec"><span>${k.w('common_attachments')}</span><span>1</span></div><div class="dc-tiles"><img class="${s.fresh.includes('photo') ? 'in' : ''}" src="${k.img('lighthouse')}" alt=""></div>` : '');
    const bar = `<div><button class="dc-bb"${k.on('record', null, { t: 'record', disabled: s.rec })}>${k.ico('Mic')}${k.w('document_record')}</button><button class="dc-bb"${k.on('add', null, { t: 'add' })}>${k.ico('Clip')}${k.w('common_add')}</button>`
      + `<button class="dc-bb"${k.on('edit', null, { t: 'edit' })}>${k.ico('Edit')}${k.w('common_edit')}</button></div>`;
    return `<div class="top">${k.btn('home', 'Back', k.w('document_back'))}<b></b>${k.btn('none', 'Share', k.w('common_share'))}${k.btn('none', 'More', k.w('common_more'))}</div>`
      + `<div class="dc-body" data-scroll="doc">${body}</div><div class="dc-bars">${s.rec ? recorder(k) : ''}${bar}</div>` + (s.sheet == 'add' ? sheet(k, k.w('document_add_title'), ADD, 'attach') : '');
  };
  // la registrazione in corso (ui/PlayerViews.kt, RecorderBar)
  const recorder = k => `<div class="dc-rec"><span><b>0:04<i></i></b><small>${k.w('library_recording_number', 1)}</small></span>`
    + `<button class="dc-round" style="background:color-mix(in srgb,var(--error) 16%,transparent)" data-a="none" aria-label="${k.w('audio_recording_pause')}">${k.ico('Pause')}</button>`
    + `<button class="dc-round" style="background:var(--error);color:var(--onError)"${k.on('stop', null, { t: 'stop' })} aria-label="${k.w('audio_recording_stop')}">${k.ico('Stop')}</button></div>`;

  // «Da un modello»: l'elenco, con la guida finché ci sono solo quelli di base
  const templates = (s, k) => {
    const list = [[template(k), 'md', 'Heading'], [`${k.d.documents[1].title}.md`, 'md', 'Heading'], [`${k.d.names.recipe}.md`, 'md', 'Heading'], [`${k.d.names.costs}.csv`, 'csv', 'Grid']];
    const rows = list.map(([n, x, i], j) => `<button class="row"${k.on('pick', j, { t: 'tpl' + j })}><div class="ic${x == 'csv' ? ' g' : ''}" style="width:46px;height:46px">${k.ico(i)}</div><span><b>${k.esc(n.slice(0, -x.length - 1))}</b><small>${k.w('viewer_document')} .${x} · ${[310, 196, 240, 180][j]} byte</small></span></button>`).join('');
    const guide = `<div class="dc-guide"><div><b>${k.w('edit_templates_guide_title')}</b>${k.btn('none', 'Close', k.w('edit_templates_guide_close'))}</div><p>${k.w('edit_templates_guide_text', 'Documents/Casadoc/Modelli')}</p><button class="tb" data-a="none">${k.w('edit_templates_manage')}</button></div>`;
    return `<div class="top">${k.btn('home', 'Back', k.w('common_back'))}<b>${k.w('edit_from_template')}</b>${k.btn('none', 'More', k.w('common_more'))}</div><div class="list" data-scroll="templates">${guide}${rows}</div>`
      + (s.ask == 'tname' ? nameDialog(k, k.w('edit_new_file'), k.w('common_name'), k.esc(template(k)), k.esc(template(k)).length - 3, 'copy') : '');
  };

  // la copia del modello, aperta per scriverla (ui/edit/FileEditorScreen.kt)
  const editor = (s, k) => {
    const items = tasks(k.d.documents[2].text);
    return `<div class="top">${k.btn('close', 'Back', k.w('common_close'), null, { t: 'close' })}<span style="flex:1;min-width:0;padding:0 4px"><b style="display:block;font-size:16px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${k.esc(template(k))}</b>`
      + `<small style="font-size:12px;color:var(--onSurfaceVariant)">${k.w(s.saved ? 'document_saved' : 'document_not_saved')}</small></span>${k.btn('none', 'Code', k.w('edit_show_code'))}`
      + `<button class="btn" style="margin-right:8px"${k.on('save', null, { t: 'save', disabled: s.saved })}>${k.w('common_save')}</button></div>`
      + `<div class="dc-code">${items.map((x, i) => check(k, s.checks.includes(i), x, 'mark', i)).join('')}</div>` + textBar({ editing: false }, k) + '<div style="height:22px;background:var(--surfaceContainer)"></div>';
  };

  // le impostazioni: la prima pagina e quella del blocco
  const scopes = { off: 'lock_scope_off', app: 'lock_scope_app', docs: 'common_documents', folders: 'lock_scope_folders' };
  const settings = (s, k) => {
    const item = (a, i, tone, t, d) => `<button class="dc-item"${k.on(a, null, { t: a })}><div class="ic" style="background:var(--${tone}Container);color:var(--on${tone[0].toUpperCase() + tone.slice(1)}Container)">${k.ico(i)}</div><span><b>${t}</b><small>${d}</small></span>${k.ico('Right')}</button>`;
    const lock = s.lock == 'off' ? k.w('settings_summary_lock_off') : k.w('settings_summary_lock', k.w(scopes[s.lock]).toLowerCase());
    return `<div class="top">${k.btn('home', 'Back', k.w('common_back'))}<b>${k.w('common_settings')}</b></div><div class="list" data-scroll="settings">`
      + `<div class="dc-search" style="margin:0 0 4px;background:var(--surfaceContainerLow)">${k.ico('Search', 22)}<span>${k.w('settings_search')}</span></div>`
      + `<div class="sec">${k.w('settings_group_app')}</div><div class="dc-pane">${item('none', 'Eye', 'primary', k.w('settings_appearance'), k.w('settings_summary_look', k.w('settings_theme_system').toLowerCase(), k.w('common_documents')))}`
      + `${item('lockpage', 'Lock', 'error', k.w('lock_section'), lock)}${item('none', 'Grid', 'primary', k.w('widget_title'), k.w('widget_title_detail'))}</div>`
      + '</div>';
  };
  const lockPage = (s, k) => {
    const wait = s.lock == 'off' ? '' : `<div style="padding:12px 16px"><div>${k.w('lock_wait')}</div><small style="font-size:13.5px;color:var(--onSurfaceVariant)">${k.w('lock_wait_detail')}</small>`
      + `<div class="dc-seg">${[0, 1, 5].map(m => `<button class="${s.wait == m ? 'on' : ''}"${k.on('wait', m, { t: 'wait' + m })}>${m ? k.n('lock_wait_minutes', m) : k.w('lock_wait_now')}</button>`).join('')}</div></div>`;
    const pane = `<div class="dc-pane" style="margin-top:8px"><button class="dc-pick"${k.on('scope', null, { t: 'scope' })}><span>${k.w('lock_what')}<small>${k.w('lock_about')}</small><em>${k.w(scopes[s.lock])}</em></span>${k.ico('Down')}</button>${wait}</div>`;
    const choice = s.sheet == 'scope' ? `<div class="sheet"><div><h4 style="margin-left:24px">${k.w('lock_what')}</h4>${Object.entries(scopes).map(([v, l]) =>
      `<button class="opt"${k.on('choose', v, { t: 'scope_' + v })} style="padding:12px 24px"><span class="dc-radio${s.lock == v ? ' on' : ''}"></span>${k.w(l)}</button>`).join('')}</div></div>` : '';
    // la richiesta del telefono: la disegna Android, qui solo la sostanza
    const auth = s.auth ? `<div class="sheet" style="background:#0007"></div><div class="dc-auth"><h4>${k.w('lock_prompt')}</h4><button class="dc-finger"${k.on('finger', null, { t: 'finger' })} aria-label="${k.w('lock_open')}">${k.ico('Lock')}</button></div>` : '';
    return `<div class="top">${k.btn('settings', 'Back', k.w('common_back'))}<b>${k.w('lock_section')}</b></div><div class="list">${pane}</div>` + choice + auth;
  };

  G.screen('documents', {
    start: () => ({ at: 'library', sheet: null, ask: null, doc: null, editing: false, newborn: false, task: null, ticked: false, photo: false, rec: false, recs: 0, saved: true, checks: [], made: false, lock: 'off', wait: 0, auth: null }),
    act: {
      none() {},
      cancel(s) { s.ask = null; },
      home(s) { s.at = 'library'; s.sheet = null; },
      // un documento nuovo: che cosa, poi il nome, poi si scrive
      create(s) { s.sheet = 'new'; },
      // la nota si apre subito, col titolo da scrivere se si vuole
      kind(s, v, k) { s.sheet = null; if (v == 'notes') { s.at = 'doc'; s.doc = k.w('library_new_document_title', today(k)); s.editing = s.newborn = true; } },
      task(s, v) { s.task = v; },
      done(s) { s.editing = s.newborn = false; },
      edit(s) { s.editing = true; },
      tick(s) { s.ticked = !s.ticked; },
      add(s) { s.sheet = 'add'; },
      // la fotocamera è quella del telefono: la foto arriva fra gli allegati
      attach(s, v) { s.sheet = null; if (v == 'camera') { s.photo = true; s.fresh = ['photo']; } },
      record(s) { s.rec = true; },
      stop(s) { s.rec = false; s.recs++; },
      // i modelli
      templates(s) { s.at = 'templates'; },
      pick(s, v) { if (v == 0) s.ask = 'tname'; },
      copy(s) { s.ask = null; s.at = 'file'; s.saved = true; s.checks = []; },
      mark(s, i) { i = +i; s.checks = s.checks.includes(i) ? s.checks.filter(x => x != i) : [...s.checks, i]; s.saved = false; },
      save(s) { s.saved = true; },
      close(s) { s.at = 'library'; s.made = true; s.fresh = ['made']; },
      // il blocco
      settings(s) { s.at = 'settings'; s.sheet = null; },
      lockpage(s) { s.at = 'lock'; },
      scope(s) { s.sheet = 'scope'; },
      choose(s, v) { s.sheet = null; if (v != s.lock) s.auth = { lock: v }; },
      wait(s, v) { if (+v != s.wait) s.auth = { wait: +v }; },
      finger(s) { Object.assign(s, s.auth); s.auth = null; },
    },
    draw(s, k) {
      let html;
      if (s.at == 'doc') html = notes(s, k);
      else if (s.at == 'templates') html = templates(s, k);
      else if (s.at == 'file') html = editor(s, k);
      else if (s.at == 'settings') html = settings(s, k);
      else if (s.at == 'lock') html = lockPage(s, k);
      else html = library(s, k, s.made ? [{ t: 'made', title: k.esc(template(k)), sub: `${k.w('viewer_document')} · ${short(k, '2026-12-26')} · 310 byte`, icon: 'Heading', fresh: s.fresh.includes('made'), when: k.w('library_added_when', k.w('common_now')) }] : [])
        + (s.sheet == 'new' ? sheet(k, k.w('library_new_document'), KINDS, 'kind', noteCard(k)) : '');
      return CSS + k.status() + html;
    },
  });
  G.documents = { library, today, todo, css: CSS };
})();
