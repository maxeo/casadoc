/* «Telefono»: le cartelle e i file, come in ui/files/FilesScreen.kt. I nomi dei file sono quelli di prova di tools/screenshots/texts.py. */
'use strict';
(() => {
  const G = CasaGuides;
  // i file di prova: nome (da data/demo), estensione, immagine, peso e giorno di dicembre
  const FILES = {
    foto: { n: 'photos', dir: 1, day: 18 },
    faro: { n: 'lighthouse', x: 'jpg', img: 'lighthouse', kb: 213, day: 16 },
    m3: { n: 'model', x: '3mf', kb: 34, day: 16 },
    foc: { n: 'recipe', x: 'md', b: 200, day: 12 },
    zip: { n: 'archive', x: 'zip', z: 1, kb: 610, day: 18 },
    pdf: { n: 'form', x: 'pdf', kb: 46, day: 17 },
    epub: { n: 'book', x: 'epub', kb: 168, day: 9 },
    lago: { n: 'lake', x: 'jpg', img: 'lake', kb: 239, day: 18 },
    csv: { n: 'costs', x: 'csv', b: 310, day: 11 },
    stl: { n: 'vase', x: 'stl', kb: 1200, day: 8 },
    dune: { n: 'dunes', x: 'jpg', img: 'dunes', kb: 188, day: 15 },
    notte: { n: 'aurora', x: 'jpg', img: 'aurora', kb: 201, day: 15 },
    // l'archivio fatto col tasto Zip: prende il nome della cartella
    made: { n: 'trip', x: 'zip', z: 1, kb: 447, now: 1 },
  };
  // che cosa c'è dentro gli archivi: nome, immagine e peso
  const INSIDE = { zip: [['lighthouse', 213], ['mountains', 254], ['meadow', 231], ['aurora', 201]], made: [['lighthouse', 213], ['lake', 239]] };
  const name = (k, id) => k.d.names[FILES[id].n] + (FILES[id].x ? '.' + FILES[id].x : '');
  const day = (k, d) => !d ? '9:30' : new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, d));
  const size = (k, f) => f.b ? `${f.b} byte` : f.kb >= 1000 ? `${new Intl.NumberFormat(k.lang, { maximumFractionDigits: 1 }).format(f.kb / 1000)} MB` : `${f.kb} kB`;
  const sorted = (k, ids) => ids.sort((a, b) => (FILES[b].dir || 0) - (FILES[a].dir || 0) || name(k, a).localeCompare(name(k, b), k.lang));

  /** Un archivio aperto, come ui/ArchiveViewer.kt: il titolo è il nome senza estensione. */
  const archive = (s, k) => {
    const title = FILES[s.arch].n == 'trip' ? k.d.names.trip : k.d.names.archive;
    const rows = INSIDE[s.arch].map(([n, kb]) => `<div style="display:flex;align-items:center;gap:14px;min-height:60px;padding:10px 16px"><img src="${k.img(n)}" alt="" style="width:40px;height:40px;border-radius:8px;object-fit:cover">
      <span style="flex:1;min-width:0"><b style="display:block;font-size:16px;font-weight:500">${k.esc(k.d.names[n])}.jpg</b><small style="font-size:14px;color:var(--onSurfaceVariant)">${kb} kB · ${day(k, 18)}</small></span></div>`).join('');
    const menu = s.menu && `<div class="menu">${[['extractAll', 'Save', k.w('archive_extract_all')], ['none2', 'Share', k.w('common_share')]].map(([a, i, l]) => `<button data-a="${a}">${k.ico(i, 22)}${l}</button>`).join('')}</div>`;
    const ask = s.ask == 'where' && `<div class="dialog"><div><h4>${k.w('archive_where_all')}</h4><div style="color:var(--onSurfaceVariant);font-size:15px">${k.w('archive_where_text', title)}</div>
      <div class="end" style="flex-wrap:wrap"><button class="tb" data-a="none2">${k.w('archive_choose_folder')}</button><button class="tb" data-a="downloads">${k.w('archive_in_downloads')}</button></div></div></div>`;
    return k.status() + k.top('back', k.esc(title), k.btn('more', 'More', k.w('common_more'))) + `<div class="list" style="padding:0">${rows}</div>` + k.toast(s) + (menu || '') + (ask || '');
  };

  G.screen('files', {
    start: k => ({ at: 'trip', in: { trip: sorted(k, ['foto', 'faro', 'm3', 'foc', 'zip', 'pdf', 'epub', 'lago', 'csv', 'stl']), foto: ['dune', 'notte'] }, sel: [], clip: null, view: null, ask: null }),
    act: {
      open(s, id, k) {
        if (s.sel.length) return this.mark(s, id);
        const f = FILES[id];
        if (f.dir) s.at = id;
        else if (f.img && !s.clip) s.view = id;
        else if (f.z && !s.clip) s.arch = id;
      },
      mark(s, id) {
        if (s.clip) return;
        s.sel = s.sel.includes(id) ? s.sel.filter(x => x != id) : [...s.sel, id];
      },
      all(s) { s.sel = [...s.in[s.at]]; },
      none(s) { s.sel = []; },
      back(s) {
        if (s.arch) { s.arch = null; s.menu = false; }
        else if (s.view) s.view = null;
        else if (s.sel.length) s.sel = [];
        else s.at = 'trip';
      },
      copy(s) { s.clip = { ids: s.sel, from: s.at, move: 0 }; s.sel = []; },
      move(s) { s.clip = { ids: s.sel, from: s.at, move: 1 }; s.sel = []; },
      drop(s) { s.clip = null; },
      paste(s, v, k) {
        const c = s.clip, ids = c.ids.filter(i => !s.in[s.at].includes(i));
        if (c.move) s.in[c.from] = s.in[c.from].filter(i => !ids.includes(i));
        s.in[s.at] = sorted(k, [...s.in[s.at], ...ids]);
        s.fresh = ids;
        s.clip = null;
        s.toast = k.n(c.move ? 'files_items_moved' : 'files_items_copied', c.ids.length);
      },
      trash(s) { s.ask = 'trash'; },
      cancel(s) { s.ask = null; },
      // nel cestino: le impostazioni chiedono conferma, se non le si cambia
      sure(s, v, k) {
        s.toast = s.sel.length == 1 ? k.w('files_trashed_one', name(k, s.sel[0])) : k.n('files_trashed_many', s.sel.length);
        s.in[s.at] = s.in[s.at].filter(i => !s.sel.includes(i));
        s.sel = [];
        s.ask = null;
      },
      // il tasto Zip: un archivio dei file scelti, nella stessa cartella, col nome della cartella
      zip(s, v, k) {
        s.in[s.at] = sorted(k, [...s.in[s.at].filter(i => i != 'made'), 'made']);
        s.fresh = ['made'];
        s.sel = [];
        s.toast = k.w('files_created', name(k, 'made'));
      },
      // l'archivio aperto: il menu coi tre puntini, «Estrai tutto», e dove
      more(s) { s.menu = !s.menu; },
      extractAll(s) { s.menu = false; s.ask = 'where'; },
      downloads(s, v, k) {
        s.ask = null;
        s.toast = k.w('archive_extracted_in', `Download/${FILES[s.arch].n == 'trip' ? k.d.names.trip : k.d.names.archive}`);
      },
      // i tasti che le guide non usano: non fanno niente, come in una foto
      none2() {},
    },
    draw(s, k) {
      if (s.arch) return archive(s, k);
      const folder = s.at == 'trip' ? k.d.names.trip : k.d.names.photos, f = s.view && FILES[s.view];
      if (f) return `<div class="photo">${k.status()}<div class="top">${k.btn('back', 'Back', k.w('common_back'))}<b>${name(k, s.view)}</b>${k.btn('none2', 'Share', k.w('common_share'))}${k.btn('none2', 'More', k.w('common_more'))}</div><img src="${k.img(f.img)}" alt=""></div>`;
      const n = s.sel.length, chevron = k.ico('Right', 16);
      const top = n ? k.top(k.btn('none', 'Close', k.w('common_close')), k.n('common_selected_count', n), k.btn('all', 'Todo', k.w('files_select_all')) + k.btn('none2', 'More', k.w('common_more')), 'sel')
        : k.top('back', folder, k.btn('none2', 'Search', k.w('common_search')) + k.btn('none2', 'Sort', k.w('common_sort')) + k.btn('none2', 'More', k.w('common_more')));
      const crumb = `<div class="crumb" style="display:flex;align-items:center;gap:6px"><span class="here">${k.w('files_internal_storage')}</span>${chevron}${s.at == 'trip' ? `<span>${k.d.names.trip}</span>`
        : `<button data-a="back">${k.d.names.trip}</button>${chevron}<span>${k.d.names.photos}</span>`}</div>`;
      const rows = s.in[s.at].map(id => {
        const x = FILES[id];
        return k.row({ t: id, a: 'open', v: id, h: 'mark', on: s.sel.includes(id), fresh: s.fresh.includes(id), title: name(k, id),
          sub: `${x.dir ? k.w('common_folder') : size(k, x)} · ${day(k, x.day)}`, thumb: x.img && k.img(x.img), icon: x.dir ? 'Folder' : x.z ? 'Archive' : 'Document', kind: x.z ? 'a' : '' });
      }).join('');
      const one = s.clip && s.clip.ids.length == 1;
      const bottom = n ? `<div class="acts">${[['copy', 'Copy', 'common_copy'], ['move', 'Move', 'files_move'], ['zip', 'Archive', null], ['none2', 'Share', 'common_share'], ['trash', 'Trash', 'common_delete']]
        .map(([a, i, l]) => `<button data-a="${a}"${a == 'trash' ? ' class="del"' : ''}>${k.ico(i)}${l ? k.w(l) : 'Zip'}</button>`).join('')}</div>`
        : (s.clip ? `<div class="bar" style="padding-bottom:9px"><span style="font-weight:400">${one ? k.w(s.clip.move ? 'files_moving_named' : 'files_copying_named', name(k, s.clip.ids[0]))
          : k.n(s.clip.move ? 'files_moving_many' : 'files_copying_many', s.clip.ids.length)}</span><button class="tb" data-a="drop">${k.w('common_cancel')}</button><button class="btn" data-a="paste">${k.w('files_paste_here')}</button></div>` : '') + k.nav(1);
      const ask = s.ask && `<div class="dialog"><div><h4>${n == 1 ? k.w('files_delete_one_title') : k.n('files_delete_many_title', n)}</h4><div style="color:var(--onSurfaceVariant);font-size:14px">${n == 1
        ? k.w('files_delete_one_text', name(k, s.sel[0])) : k.w('files_delete_many_text')}</div><div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb" data-a="sure">${k.w('common_delete')}</button></div></div></div>`;
      return k.status() + top + crumb + `<div class="list" data-scroll="${s.at}">${rows}</div>` + k.toast(s) + bottom + (ask || '');
    },
  });
  G.files = { name, FILES, size, day };
})();
