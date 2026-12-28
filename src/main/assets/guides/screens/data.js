/*
 * «Copia di sicurezza» (ui/backup/BackupScreen.kt): una copia di Documenti in un file solo, e il ripristino da una copia scelta col
 * selettore di CasaDoc (ui/files/PickerScreen.kt). La copia da ripristinare è una vecchia, di un altro telefono.
 */
'use strict';
(() => {
  const G = CasaGuides;
  const OLD = 'Copia CasaDoc 2026-11-03';

  G.screen('backup', {
    start: () => ({ pw: '', again: '', on: null, made: false, scroll: { backup: 180 }, pick: false, ask: false, typed: '', ready: false }),
    act: {
      pw(s, v) { s.on = 'pw'; s.pw = v; },
      again(s, v) { s.on = 'again'; s.again = v; },
      // «Salva in Documents/Casadoc»: la copia si fa e si ricontrolla; la password non resta da nessuna parte
      here(s, v, k) {
        s.on = null;
        s.made = true;
        s.toast = k.w('backup_made', k.w('backup_file_name', '2026-12-26') + '.casadocbackup');
        s.pw = s.again = '';
      },
      choose(s) { s.pick = true; },
      file(s) { s.pick = false; s.ask = true; },
      typed(s, v) { s.typed = v; },
      cancel(s) { s.ask = false; s.ready = false; s.typed = ''; },
      unlock(s) { s.ask = false; s.ready = true; },
      restore(s, v, k) { s.ready = false; s.toast = k.n('backup_restored', 2); },
      close(s) { s.pick = false; },
      eye() {},
    },
    draw(s, k) {
      const { css, size, toggle, file } = G.fx;
      const pass = (id, label, v, eye, problem) => `<label class="fx-field${s.on == id ? ' on' : ''}" style="display:flex;align-items:center;gap:6px;padding-right:2px${problem ? ';border-color:var(--error)' : ''}">
        <span style="flex:1"><em${problem ? ' style="color:var(--error)"' : ''}>${label}</em><input data-in="${id}" data-t="${id}" type="password" value="${k.esc(v)}" autocomplete="off"></span>${eye ? k.btn('eye', 'Eye', k.w('backup_password_show')) : ''}</label>`
        + (problem ? `<div class="fx-hint" style="color:var(--error)">${problem}</div>` : '<div style="height:4px"></div>');
      const short = s.pw.length < 8, good = !short && s.pw == s.again;
      const banner = t => `<div style="display:flex;gap:12px;padding:14px;border-radius:12px;background:var(--tertiaryContainer);color:var(--onTertiaryContainer);font-size:14px">${k.ico('Warning', 22)}<span>${t}</span></div>`;
      const page = css + k.status() + k.top('back', k.w('backup_title')) + `<div class="list" data-scroll="backup" style="padding:0 16px 24px">
        <div class="fx-mute" style="padding:0 4px;font-size:16px">${k.w('backup_about')}</div>
        <div class="fx-pan" style="padding:8px 0;margin-top:10px">
          <div style="padding:4px 16px 12px;font-size:16px;font-weight:500">${s.made ? k.w('backup_last', k.w('common_now')) : k.w('backup_never')}</div>
          <div style="padding:8px 16px;font-size:16px">${k.w('backup_auto_title')}<div class="fx-mute">${k.w('backup_auto_detail')}</div><div style="color:var(--primary);font-size:14px">${k.w('backup_auto_setup')}</div></div></div>
        <div class="fx-sec" style="margin-top:12px">${k.w('backup_new_section')}</div>
        <div class="fx-pan" style="padding:8px 0">
          ${toggle('', k.w('backup_with_trash'), false)}${toggle('', k.w('backup_protect'), true, k.w('backup_protect_detail'))}
          <div style="padding:8px 16px">${pass('pw', k.w('files_password'), s.pw, 1, s.pw && short ? k.w('backup_password_short', 8) : '')}${pass('again', k.w('backup_password_again'), s.again, 0, s.again && s.again != s.pw ? k.w('backup_password_differs') : '')}
            ${banner(k.w('backup_password_warning'))}</div>
          <div style="padding:8px 16px;display:grid;gap:10px"><div class="fx-mute">${k.w('backup_size', size(k, 18.4, 'MB'))}</div>
            <button class="fx-big"${good ? '' : ' disabled'}>${k.w('backup_create')}</button>
            <button class="fx-big out" data-a="here" data-t="here"${good ? '' : ' disabled'}>${k.w('backup_create_here', 'Documents/Casadoc')}</button>
            <div class="fx-mute">${k.w('backup_elsewhere')}</div></div>
          ${toggle('', k.w('backup_remind'), true, k.w('backup_remind_detail'))}
        </div>
        <div class="fx-sec" style="margin-top:12px">${k.w('backup_restore_section')}</div>
        <div class="fx-pan" style="padding:16px;display:grid;gap:12px"><div style="font-size:16px">${k.w('backup_restore_about')}</div>
          <button class="fx-big out" data-a="choose" data-t="choose">${k.w('backup_choose')}</button></div>
      </div>${k.toast(s)}`;
      if (s.pick) {
        // il selettore parte dai recenti: la copia di oggi e una di novembre, venuta da un altro telefono
        const chips = [['Clock', 'files_recent'], ['Gallery', 'files_pictures'], ['Film', 'common_videos'], ['Music', 'common_audio'], ['Document', 'common_documents'], ['Save', 'files_downloads']]
          .map(([i, l], x) => `<span class="chip${x ? '' : ' on'}">${k.ico(i)}${k.w(l)}</span>`).join('');
        const rows = file(k, { title: k.esc(k.w('backup_file_name', '2026-12-26')) + '.casadocbackup', sub: `${size(k, 18.4, 'MB')} · 9:30`, icon: 'File', where: 'Documents/Casadoc' })
          + file(k, { at: k.on('file', null, { t: 'old' }), title: OLD + '.casadocbackup', sub: `${size(k, 21.7, 'MB')} · ${G.fx.day(k, 24)}`, icon: 'File', where: 'Download' })
          + ['faro', 'lago'].map(id => file(k, { title: k.esc(G.files.name(k, id)), sub: `${G.files.size(k, G.files.FILES[id])} · ${G.fx.day(k, G.files.FILES[id].day)}`, thumb: k.img(G.files.FILES[id].img), where: k.esc(k.d.names.trip) })).join('');
        return css + `<div style="position:absolute;inset:0;background:var(--background);display:flex;flex-direction:column;z-index:3">${k.status()}`
          + k.top('close', k.w('common_open_file'), k.btn(null, 'Search', k.w('files_search_here')) + k.btn(null, 'Sort', k.w('common_sort')) + k.btn(null, 'More', k.w('common_more')))
          + `<div class="fx-chips" style="padding:0 12px 4px">${chips}</div><div class="list" style="padding:4px 12px 24px">${rows}</div></div>`;
      }
      const ask = s.ask && `<div class="dialog"${s.typed ? ' style="animation:none"' : ''}><div><h4>${k.w('backup_password_title')}</h4><div style="font-size:16px;margin-bottom:12px">${k.w('backup_password_text')}</div>
        ${pass('typed', k.w('files_password'), s.typed, 1)}<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb" data-a="unlock"${s.typed ? '' : ' disabled'}>${k.w('lock_open')}</button></div></div></div>`;
      const ready = s.ready && `<div class="dialog"><div><h4>${k.w('backup_ready_title')}</h4><div style="display:grid;gap:10px;font-size:16px">
        <div>${k.w('backup_ready_made', new Intl.DateTimeFormat(k.lang, { dateStyle: 'medium' }).format(new Date(2026, 10, 3)))}</div>
        <div>${k.n('backup_ready_new', 2, size(k, 3.1, 'MB'))}</div><div>${k.n('backup_ready_same', 4)}</div>
        <div class="fx-mute">${k.w('backup_ready_safe')}</div></div>
        <div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button><button class="tb" data-a="restore">${k.w('files_restore')}</button></div></div></div>`;
      return page + (ask || '') + (ready || '');
    },
  });
})();
