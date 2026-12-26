/*
 * «Pulizia» (ui/files/CleanupScreen.kt): che cosa occupa spazio (SpacePanel.kt), la cache delle app (CacheCard.kt) e le cose da eliminare,
 * fino ai doppioni (DuplicatesScreen in ui/files/FolderScreen.kt). Si arriva dalla prima pagina di Telefono, o da Strumenti.
 */
'use strict';
(() => {
  const G = CasaGuides;
  // le fette della memoria, già dalla più grande; [p] se si apre il dettaglio invece di andare a vedere
  const SLICES = [['common_photos', 14.2, '#257DE0'], ['files_space_apps', 12.8, '#6A4CE2', 1], ['files_space_system', 11.3, null, 1], ['common_videos', 8.4, '#F47230'],
    ['files_space_other', 2.6, '#008A17'], ['common_documents', 1.4, '#F2A600'], ['common_audio', 0.9, '#00B894'], ['files_space_archives', 0.6, '#EE7FAC', 1], ['common_trash', 0.4, '#EC4647']];
  // i doppioni: il file, il peso, e dove sta ogni copia; la prima, la più vecchia, resta
  const SAME = [['faro', 213, ['trip', 'Download']], ['lago', 239, ['trip', 'Download', 'Pictures']], ['pdf', 46, ['trip', 'Download']]];

  G.screen('cleanup', {
    start: () => ({ at: 'home', cache: 0, sel: [], ask: false, gone: false }),
    act: {
      clean(s) { s.at = 'clean'; },
      cache(s) { s.cache = 1; },
      same(s) { s.at = 'same'; },
      copies(s) { s.sel = SAME.flatMap(([id, kb, at]) => at.slice(1).map(w => id + '@' + w)); },
      none(s) { s.sel = []; },
      trash(s) { s.ask = true; },
      cancel(s) { s.ask = false; },
      sure(s, v, k) {
        s.toast = k.n('files_trashed_many', s.sel.length);
        s.sel = [];
        s.ask = false;
        s.gone = true;
      },
      back(s) { s.at = s.at == 'same' ? 'clean' : 'home'; },
      nothing() {},
    },
    draw(s, k) {
      const { css, size, line, file, home } = G.fx, F = G.files;
      if (s.at == 'home') return home(k, { clean: 'clean' });
      if (s.at == 'clean') {
        const used = SLICES.reduce((a, x) => a + x[1], 0);
        const bar = SLICES.map(([, gb, c]) => `<i style="flex:${gb};background:${c || 'var(--outline)'}"></i>`).join('');
        const rows = SLICES.map(([l, gb, c, p]) => `<div style="display:flex;align-items:center;min-height:48px;padding-left:16px"><i style="width:12px;height:12px;border-radius:50%;background:${c || 'var(--outline)'}"></i>
          <span style="flex:1;padding:0 12px;font-size:16px">${k.w(l)}</span><span style="font-size:16px">${size(k, gb)}</span><span style="width:48px;display:grid;place-items:center;color:var(--outline)">${k.ico(p ? 'Down' : 'Right', p ? 24 : 18)}</span></div>`).join('');
        // la cache: 1,4 GB, di cui 1,1 si svuotano in una volta sola
        const cache = s.cache ? 0.3 : 1.4;
        const done = s.cache ? `<div style="display:flex;align-items:center;gap:12px;min-height:48px"><span style="width:32px;height:32px;border-radius:50%;background:var(--primary);color:var(--onPrimary);display:grid;place-items:center">${k.ico('Check', 20)}</span>
          <b style="font-size:16px;font-weight:500">${k.w('files_cache_freed', size(k, 1.1))}</b></div>`
          : `<div style="display:flex;justify-content:flex-end;min-height:48px;align-items:center"><button class="btn" data-a="cache">${k.w('files_cache_clear')}</button></div>`;
        const share = (l, gb, c, arrow) => `<div style="display:flex;align-items:center;min-height:${arrow ? 48 : 36}px;padding-left:16px"><i style="width:12px;height:12px;border-radius:50%;background:${c}"></i>
          <span style="flex:1;padding:0 12px;font-size:16px">${l}</span><span style="font-size:16px">${size(k, gb)}</span><span style="width:48px;display:grid;place-items:center;color:var(--outline)">${arrow ? k.ico('Right', 18) : ''}</span></div>`;
        const lines = [['App', 'apps_unused_title', null], ['Trash', 'common_trash', null], ['Weight', 'files_largest', 'files_largest_detail'], ['Copy', 'files_duplicates', 'files_duplicates_detail'],
          ['Gallery', 'similar_title', 'similar_detail']].map(([i, t, d]) => line(k, t == 'files_duplicates' ? k.on('same', null, { t: 'same' }) : '', i, k.w(t),
          d ? k.w(d) : t == 'common_trash' ? k.w('files_count_and_size', size(k, 0.4), k.n('files_items', 23)) : k.w('files_cleanup_no_apps'))).join('');
        const old = [['Save', 'files_old_downloads', 'files_old_downloads_detail', 1.3, 41], ['Gallery', 'files_old_screenshots', 'files_old_screenshots_detail', 0.2, 64], ['Archive', 'files_installers', 'files_installers_detail', 0.1, 3]]
          .map(([i, t, d, gb, n]) => line(k, '', i, k.w(t), k.w('files_old_detail', k.w(d), k.w('files_count_and_size', size(k, gb), k.n('files_items', n))))).join('');
        return css + k.status() + k.top('back', k.w('files_cleanup')) + `<div class="list" data-scroll="clean" style="padding:4px 16px 24px">
          <div class="fx-pan" style="padding:14px 0"><div style="padding:0 16px;font-size:22px">${k.w('files_space_title')}</div><div class="fx-mute" style="padding:0 16px">${k.w('files_space_used_only', size(k, used))}</div>
            <div style="display:flex;gap:2px;height:18px;margin:12px 16px;border-radius:5px;overflow:hidden">${bar}</div>${rows}</div>
          <div class="fx-pan" style="padding:14px 0"><div style="display:flex;padding:0 16px;font-size:22px"><span style="flex:1">${k.w('files_cache_title')}</span>${size(k, cache)}</div>
            <div class="fx-mute" style="padding:0 16px">${k.w('files_cache_text')}</div>
            <div style="display:flex;gap:2px;height:12px;margin:12px 16px;border-radius:4px;overflow:hidden"><i style="flex:${s.cache ? 0.01 : 1.1};background:#C3B5F8;transition:flex 1s"></i><i style="flex:.3;background:var(--outline)"></i><i style="flex:${s.cache ? 1.1 : 0.01};background:var(--surfaceContainerHigh)"></i></div>
            ${share(k.w('files_cache_all_at_once'), s.cache ? 0 : 1.1, '#C3B5F8')}${share(k.w('files_cache_one_by_one'), 0.3, 'var(--outline)', 1)}<div style="padding:8px 16px 0">${done}</div></div>
          <div class="fx-sec" style="margin-top:12px">${k.w('files_cleanup_section')}</div><div class="fx-mute" style="padding:4px;margin-bottom:8px">${k.w('files_cleanup_hint')}</div>
          ${lines}${old}</div>${k.toast(s)}${k.nav(1)}`;
      }
      // i doppioni, a gruppi; con «Scegli le copie» si scelgono tutte tranne la prima di ogni gruppo
      const n = s.sel.length, total = SAME.reduce((a, [, kb, at]) => a + kb * (at.length - 1), 0);
      const where = w => w == 'trip' ? k.d.names.trip : w;
      const groups = s.gone ? `<div class="fx-mute" style="flex:1;padding:24px;text-align:center;font-size:16px">${k.w('files_no_duplicates')}</div>`
        : `<div class="list" data-scroll="same" style="padding:4px 12px 24px"><div style="padding:6px 4px;font-size:16px">${k.w('files_duplicates_total', size(k, total, 'kB'))}</div>` + SAME.map(([id, kb, at]) => {
          const f = F.FILES[id];
          return `<div style="display:flex;align-items:center;gap:8px;margin:14px 4px 4px"><b style="font-size:16px;font-weight:500">${k.n('files_same_count', at.length)}</b><span class="fx-mute">${k.w('files_size_each', size(k, kb, 'kB'))}</span></div>`
            + at.map((w, i) => file(k, { at: k.on(null, null, { t: id + i }), on: s.sel.includes(id + '@' + w), title: k.esc(F.name(k, id)), sub: `${size(k, kb, 'kB')} · ${F.day(k, f.day + i)}`,
              thumb: f.img && k.img(f.img), icon: 'Document', where: k.esc(where(w)) })).join('');
        }).join('') + '</div>';
      const top = n ? `<div class="top sel">${k.btn('none', 'Close', k.w('common_clear_selection'))}<b style="font-size:16px;font-weight:500">${k.n('common_selected_count', n)}</b>${k.btn(null, 'Todo', k.w('common_select_all'))}${k.btn(null, 'More', k.w('common_more'))}</div>`
        : k.top('back', k.w('files_duplicates'), s.gone ? '' : `<button class="tb" data-a="copies" style="margin-right:8px">${k.w('files_choose_copies')}</button>`);
      const bottom = n ? `<div class="acts">${[['nothing', 'Copy', 'common_copy'], ['nothing', 'Move', 'files_move'], ['nothing', 'Archive', null], ['nothing', 'Share', 'common_share'], ['trash', 'Trash', 'common_delete']]
        .map(([a, i, l]) => `<button data-a="${a}"${a == 'trash' ? ' class="del"' : ''}>${k.ico(i)}${l ? k.w(l) : 'Zip'}</button>`).join('')}</div>` : k.nav(1);
      const ask = s.ask && `<div class="dialog"><div><h4>${k.n('files_delete_many_title', n)}</h4><div style="color:var(--onSurfaceVariant);font-size:14px">${k.w('files_delete_many_text')}</div>
        <div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb" data-a="sure">${k.w('common_delete')}</button></div></div></div>`;
      return css + k.status() + top + groups + k.toast(s) + bottom + (ask || '');
    },
  });
})();
