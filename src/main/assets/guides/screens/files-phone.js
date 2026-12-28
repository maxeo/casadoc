/*
 * La prima pagina di «Telefono» (ui/files/PhoneHomeScreen.kt) e la ricerca (SearchScreen in ui/files/FolderScreen.kt, con «Anche dentro i
 * file» di ui/files/InsideViews.kt). G.fx ha i pezzi che usano anche gli altri schermi dei file: files-space.js e files-remote.js.
 */
'use strict';
(() => {
  const G = CasaGuides;

  // i pezzi di Telefono che il motore non ha: titoli di sezione, schede, riquadri, interruttori
  const css = `<style>
.fx-head{display:flex;align-items:center;padding:8px 0 4px}.fx-head b{flex:1;font-size:30px;font-weight:400;padding-left:4px}
.fx-find{display:flex!important;width:100%;align-items:center;gap:14px;min-height:56px;padding:0 16px!important;margin:4px 0 12px;border-radius:28px!important;background:var(--surfaceContainerHigh)!important;color:var(--onSurfaceVariant)!important;font-size:16px}
.fx-sec{margin:18px 4px 8px;font-size:16px;font-weight:500}
.fx-pan{display:block;width:100%;background:var(--surfaceContainerLow)!important;border-radius:16px!important;margin-bottom:8px}
.fx-line{display:flex!important;width:100%;align-items:center;gap:16px;padding:12px 12px 12px 16px!important;border-radius:16px!important;background:var(--surfaceContainerLow)!important;margin-bottom:8px}
.fx-line>svg:first-child{color:var(--primary)}.fx-line>span{flex:1;min-width:0}.fx-line b{display:block;font-size:16px;font-weight:500}
.fx-line small,.fx-mute{font-size:14px;color:var(--onSurfaceVariant)}.fx-line>svg:last-child{width:20px;height:20px;color:var(--outline)}
.fx-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:8px}
.fx-tile{display:grid;justify-items:center;align-content:center;gap:8px;min-height:92px;padding:12px 6px;border-radius:16px;background:var(--surfaceContainerLow);font-size:13.5px;font-weight:500;text-align:center}
.fx-tile .ic{width:40px;height:40px}
.fx-meter{height:4px;border-radius:2px;background:var(--surfaceContainerHighest);overflow:hidden;margin:6px 0}.fx-meter i{display:block;height:100%;background:var(--primary)}
.fx-sw{display:flex!important;width:100%;align-items:center;gap:12px;min-height:48px;padding:0 16px!important;font-size:16px}.fx-sw>span{flex:1}
.fx-sw i{width:52px;height:32px;border-radius:16px;border:2px solid var(--outline);background:var(--surfaceContainerHighest);position:relative;flex:none;transition:background .2s}
.fx-sw i:after{content:"";position:absolute;left:6px;top:6px;width:16px;height:16px;border-radius:50%;background:var(--outline);transition:all .2s}
.fx-sw.on i{background:var(--primary);border-color:var(--primary)}.fx-sw.on i:after{left:22px;top:2px;width:24px;height:24px;background:var(--onPrimary)}
.fx-chips{display:flex;gap:8px;padding:4px 16px;overflow:hidden;flex:none}.fx-chips .chip svg{width:18px;height:18px}
.fx-file{display:flex!important;width:100%;align-items:center;gap:14px;padding:8px 12px!important;min-height:64px;margin-bottom:4px;border-radius:16px!important;background:var(--surfaceContainerLow)!important}
.fx-file>span{flex:1;min-width:0}.fx-file>span>*{display:block}.fx-file b{font-weight:400;font-size:16px}.fx-file small{font-size:14px;color:var(--onSurfaceVariant)}
.fx-file .ic{width:46px;height:46px}.fx-file.on{background:var(--secondaryContainer)!important}.fx-file.on .ic{background:var(--primary);color:var(--onPrimary)}
.fx-file mark{background:var(--primaryContainer);color:var(--onPrimaryContainer);font-weight:700}.fx-file .snip{font-size:14px;color:var(--onSurface);white-space:normal}
.fx-field{display:block;border:1px solid var(--outline);border-radius:8px;padding:6px 14px 8px;margin-bottom:4px;min-height:56px}
.fx-field em{display:block;font-style:normal;font-size:12px;color:var(--onSurfaceVariant)}.fx-field.on{border:2px solid var(--primary);padding:5px 13px 7px}.fx-field.on em{color:var(--primary)}
.fx-field input{width:100%;font-size:16px}.fx-hint{font-size:12px;color:var(--onSurfaceVariant);margin:0 16px 8px}
.fx-big{display:block;width:100%;min-height:54px;border-radius:99px!important;background:var(--primary)!important;color:var(--onPrimary)!important;font-size:16px!important;font-weight:500!important;text-align:center!important}
.fx-big.out{background:none!important;border:1px solid var(--outline)!important;color:var(--primary)!important}.fx-big:disabled{opacity:.38}
</style>`;

  /** Un numero di gigabyte o megabyte, come Formats.size. */
  const size = (k, n, unit = 'GB') => `${new Intl.NumberFormat(k.lang, { maximumFractionDigits: 1 }).format(n)} ${unit}`;
  const day = (k, d) => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, d));
  /** Una riga come Line: icona, titolo, spiegazione e la freccia. [at] sono gli attributi per toccarla (k.on). */
  const line = (k, at, icon, title, detail) => `<button class="fx-line"${at}>${k.ico(icon)}<span><b>${title}</b><small>${detail}</small></span>${k.ico('Right')}</button>`;
  /** Un interruttore con la sua scritta, come Toggle e InsideSwitch. */
  const toggle = (at, label, on, detail, t) => `<button class="fx-sw${on ? ' on' : ''}" role="switch"${at}><span>${label}${detail ? `<small class="fx-mute" style="display:block">${detail}</small>` : ''}</span><i${t ? ` data-t="${t}"` : ''}></i></button>`;
  /** Una riga di FileRow: { at, on, thumb | icon, kind, title, sub, snip, where }. */
  const file = (k, f) => `<button class="fx-file${f.on ? ' on' : ''}${f.fresh ? ' in' : ''}"${f.at || ''}>${f.on ? `<div class="ic">${k.ico('Check')}</div>` : f.thumb ? `<img class="ic" src="${f.thumb}" alt="">`
    : `<div class="ic${f.kind ? ' ' + f.kind : ''}">${k.ico(f.icon || 'File')}</div>`}<span><b>${f.title}</b><small>${f.sub}</small>${f.snip ? `<span class="snip">${f.snip}</span>` : ''}${f.where ? `<small>${f.where}</small>` : ''}</span></button>`;

  /** La prima pagina di Telefono; [o.search] e [o.add] sono le azioni dei due tasti che le guide toccano, [o.remotes] le schede dei collegamenti. */
  const home = (k, o = {}) => {
    const tile = (icon, label, kind = '') => `<div class="fx-tile"><div class="ic${kind}">${k.ico(icon)}</div>${label}</div>`;
    const recent = ['lighthouse', 'lake', 'dunes', 'aurora'].map(n => `<div style="width:112px;flex:none;padding:6px;border-radius:16px;background:var(--surfaceContainerLow);text-align:center;font-size:13.5px;font-weight:500">
      <img src="${k.img(n)}" alt="" style="width:100%;aspect-ratio:1;object-fit:cover;border-radius:12px;display:block"><div style="height:36px;overflow:hidden;margin-top:6px">${k.esc(k.d.names[n])}.jpg</div></div>`).join('');
    const add = line(k, k.on(o.add, null, { t: 'add' }), 'Add', k.w('cloud_add'), k.w('cloud_add_detail'));
    return `${css}${k.status()}<div class="list" data-scroll="home" style="padding:0 16px 24px">
      <div class="fx-head"><b>${k.w('common_phone')}</b>${k.btn(null, 'Settings', k.w('common_settings'))}</div>
      <button class="fx-find"${k.on(o.search, null, { t: 'search' })}>${k.ico('Search', 22)}<span>${k.w('files_search_phone')}</span></button>
      <div class="fx-pan" style="display:flex;gap:14px;align-items:center;padding:16px"><div class="ic">${k.ico('Phone')}</div><div style="flex:1">
        <div style="font-size:16px;font-weight:500">${k.w('files_internal_storage')}</div><div class="fx-meter"><i style="width:41%"></i></div>
        <div class="fx-mute">${k.w('files_space_used', size(k, 52.6), size(k, 128))}</div></div></div>
      ${o.remotes ? o.remotes + add : ''}
      <div style="display:flex;align-items:center;margin-top:14px"><div class="fx-sec" style="flex:1;margin:0 4px">${k.w('files_recent')}</div><button class="tb">${k.w('files_see_all')}</button></div>
      <div style="display:flex;gap:8px;overflow:hidden">${recent}</div>
      <div class="fx-sec">${k.w('files_categories')}</div>
      <div class="fx-grid" style="margin-bottom:8px">${tile('Gallery', k.w('files_all_photos'), ' a')}${tile('Film', k.w('files_all_videos'), ' a')}${tile('Music', k.w('files_all_audio'), ' g')}${tile('Document', k.w('files_all_documents'))}${tile('Archive', k.w('files_all_archives'), ' a')}${tile('App', k.w('files_installers'), ' g')}</div>
      <div class="fx-sec">${k.w('files_folders')}</div>
      <div class="fx-grid">${tile('Save', k.w('files_downloads'))}${tile('Photo', k.w('common_photos'))}${tile('Gallery', k.w('files_pictures'))}${tile('Document', k.w('files_documents_folder'))}${tile('Film', k.w('common_videos'))}${tile('Music', k.w('files_music'))}</div>
      <div class="fx-sec">${k.w('files_space')}</div>
      ${line(k, k.on(o.clean, null, { t: 'clean' }), 'Weight', k.w('files_cleanup'), k.w('files_cleanup_detail'))}
      ${line(k, '', 'Trash', k.w('common_trash'), k.w('files_trash_empty_short'))}
      ${o.remotes ? '' : add}
    </div>${k.toast(o.s || {})}${k.nav(1)}`;
  };

  G.fx = { css, size, day, line, toggle, file, home };

  // la ricerca: per nome subito, dentro i file dopo averla accesa
  G.screen('search', {
    start: () => ({ at: 'home', q: '', inside: false, ask: false }),
    act: {
      find(s) { s.at = 'search'; },
      query(s, v) { s.q = v; },
      clear(s) { s.q = ''; },
      inside(s) {
        if (s.inside) s.inside = false;
        else s.ask = true;
      },
      cancel(s) { s.ask = false; },
      turnOn(s) { s.ask = false; s.inside = true; },
      back(s) { s.at = 'home'; s.q = ''; },
    },
    draw(s, k) {
      if (s.at == 'home') return home(k, { search: 'find' });
      const F = G.files, q = s.q.trim().toLocaleLowerCase(k.lang);
      // i file di Costa dei fari, cercati per nome in tutta la memoria
      const named = q ? ['faro', 'm3', 'epub', 'lago', 'foc', 'pdf', 'csv', 'stl', 'dune', 'notte'].filter(id => F.name(k, id).toLocaleLowerCase(k.lang).includes(q)) : [];
      const row = (id, snip) => {
        const f = F.FILES[id];
        return file(k, { at: k.on(null, null, { t: id }), title: k.esc(F.name(k, id)), sub: `${F.size(k, f)} · ${day(k, f.day)}`, thumb: f.img && k.img(f.img),
          icon: 'Document', snip, where: k.esc(id == 'dune' || id == 'notte' ? `${k.d.names.trip}/${k.d.names.photos}` : k.d.names.trip) });
      };
      // dentro i file: la parola nel primo capitolo del libro, con un po' di testo intorno
      let inside = '';
      if (s.inside && q.length > 2 && !named.includes('epub')) {
        const text = k.d.chapters[0].text[0], at = text.toLocaleLowerCase(k.lang).indexOf(q);
        if (at >= 0) {
          const from = Math.max(0, text.lastIndexOf(' ', Math.max(0, at - 40)) + 1);
          const snip = (from > 0 ? '…' : '') + k.esc(text.slice(from, at)) + `<mark>${k.esc(text.slice(at, at + q.length))}</mark>` + k.esc(text.slice(at + q.length, at + q.length + 60)) + (at + q.length + 60 < text.length ? '…' : '');
          inside = `<div class="fx-sec" style="margin-top:14px">${k.w('search_found_inside')}</div>${row('epub', snip)}`;
        }
      }
      // anche le cartelle si trovano per nome, e vengono prima
      const folders = q ? ['trip', 'photos'].filter(n => k.d.names[n].toLocaleLowerCase(k.lang).includes(q))
        .map(n => file(k, { title: k.esc(k.d.names[n]), sub: `${k.w('common_folder')} · ${day(k, 18)}`, icon: 'Folder', where: n == 'photos' ? k.esc(k.d.names.trip) : k.w('files_internal_storage') })).join('') : '';
      const chips = [['Gallery', 'common_photos'], ['Film', 'common_videos'], ['Music', 'common_audio'], ['Document', 'common_documents'], ['Archive', 'common_archives'], ['App', 'common_app']]
        .map(([i, l]) => `<span class="chip">${k.ico(i)}${k.w(l)}</span>`).join('');
      const results = !q ? `<div class="fx-mute" style="padding:24px;text-align:center;font-size:16px">${k.w('files_search_hint')}</div>`
        : folders || named.length || inside ? `<div class="list" data-scroll="found" style="padding:4px 12px 12px">${folders}${named.map(id => row(id)).join('')}${inside}</div>`
          : `<div class="fx-mute" style="padding:24px;text-align:center;font-size:16px">${k.w('files_search_none')}</div>`;
      const ask = s.ask && `<div class="dialog"><div><h4>${k.w('search_inside')}</h4><div style="color:var(--onSurfaceVariant);font-size:14px;white-space:pre-line">${k.w('search_explain')}</div>
        <div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb" data-a="turnOn">${k.w('search_turn_on')}</button></div></div></div>`;
      return css + k.status() + k.top('back', k.w('files_search_phone'), k.btn(null, 'Sort', k.w('common_sort')))
        + `<div class="field" style="margin:0 16px 4px">${k.ico('Search')}<input data-in="query" data-t="query" value="${k.esc(s.q)}" placeholder="${k.w('files_search_name')}" aria-label="${k.w('files_search_name')}">${s.q ? k.btn('clear', 'Close', k.w('common_clear_search')) : ''}</div>`
        + `<div class="fx-chips">${chips}</div>` + toggle(k.on('inside'), k.w('search_inside'), s.inside, null, 'inside')
        + `<div style="flex:1;min-height:0;display:flex;flex-direction:column">${results}</div>` + k.nav(1) + (ask || '');
    },
  });
})();
