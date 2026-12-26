/*
 * I collegamenti a server e cloud: «Aggiungi collegamento» in Telefono, la scelta del servizio e i campi (ui/cloud/RemoteFormScreen.kt,
 * cloud/RemoteKind.kt), poi le cartelle di là (ui/cloud/RemoteScreen.kt). Il server è inventato: nas.example.com.
 */
'use strict';
(() => {
  const G = CasaGuides;
  const HOST = 'nas.example.com';
  // i servizi nell'ordine di RemoteKind; i nomi propri non si traducono
  const KINDS = [['webdav', 'Globe', 'WebDAV', 'cloud_about_webdav'], ['s3', 'Bucket', 'S3', 'cloud_about_s3'], ['sftp', 'Terminal', 'SFTP', 'cloud_about_sftp'], ['smb', 'Server', 'SMB', 'cloud_about_smb'],
    ['drive', 'Drive', 'Google Drive', 'cloud_about_sign_in'], ['dropbox', 'Dropbox', 'Dropbox', 'cloud_about_sign_in'], ['onedrive', 'Cloud', 'OneDrive', 'cloud_about_sign_in']];

  G.screen('remote', {
    start: () => ({ at: 'home', f: { address: '', user: '', password: '', folder: '', name: '' }, on: null, dir: null }),
    act: {
      add(s) { s.at = 'kinds'; },
      kind(s) { s.at = 'form'; },
      address(s, v) { s.on = 'address'; s.f.address = v; },
      user(s, v) { s.on = 'user'; s.f.user = v; },
      password(s, v) { s.on = 'password'; s.f.password = v; },
      // la prova riesce: si salva, e si va nella cima del server
      connect(s, v, k) { s.at = 'remote'; s.on = null; s.toast = k.w('cloud_saved'); },
      open(s, id) { s.dir = id; },
      back(s) {
        if (s.dir) s.dir = null;
        else s.at = s.at == 'form' ? 'kinds' : 'home';
      },
    },
    draw(s, k) {
      const { css, size, line, file, home } = G.fx, F = G.files;
      if (s.at == 'home') return home(k, { add: 'add' });
      if (s.at == 'kinds') return css + k.status() + k.top('back', k.w('cloud_add')) + `<div class="list" style="padding:0 16px 24px">`
        + KINDS.map(([id, i, n, about]) => line(k, k.on(id == 'webdav' ? 'kind' : null, null, { t: id }), i, n, k.w(about))).join('') + `</div>${k.nav(1)}`;
      if (s.at == 'form') {
        const field = (id, label, hint, secret) => {
          const v = s.f[id];
          return `<label class="fx-field${s.on == id ? ' on' : ''}"><em>${label}</em><input data-in="${id}" data-t="${id}" value="${k.esc(v)}"${secret ? ' type="password"' : ''} autocomplete="off" spellcheck="false"></label>`
            + (hint ? `<div class="fx-hint">${hint}</div>` : '<div style="height:8px"></div>');
        };
        return css + k.status() + k.top('back', k.w('cloud_add')) + `<div class="list" data-scroll="form" style="padding:0 16px 24px">
          <div style="font-size:24px;margin:4px 0">WebDAV</div><div class="fx-mute" style="margin-bottom:12px">${k.w('cloud_about_webdav')}</div>
          ${field('address', k.w('cloud_field_address'), k.w('cloud_hint_webdav'))}${field('user', k.w('cloud_field_user'))}${field('password', k.w('cloud_field_password'), null, 1)}
          <div class="fx-sec" style="margin-top:6px">${k.w('cloud_optional')}</div>${field('folder', k.w('cloud_field_folder'), k.w('cloud_hint_folder'))}${field('name', k.w('cloud_field_name'))}
          <button class="fx-big" data-a="connect" style="margin-top:4px">${k.w('cloud_connect')}</button></div>${k.nav(1)}`;
      }
      // il server: le sue cartelle, come quelle del telefono; senza un nome si chiama come il server
      const steps = s.dir ? `<button class="tb" data-a="back" style="font-weight:400!important">${HOST}</button>${k.ico('Right', 16)}<span style="padding:0 8px">${k.esc(k.d.names.photos)}</span>` : `<span style="padding:0 8px">${HOST}</span>`;
      const rows = s.dir ? ['dune', 'notte', 'lago'].map(id => file(k, { title: k.esc(F.name(k, id)), sub: `${F.size(k, F.FILES[id])} · ${F.day(k, F.FILES[id].day)}`, thumb: k.img(F.FILES[id].img) })).join('')
        : file(k, { at: k.on('open', 'photos', { t: 'photos' }), title: k.esc(k.d.names.photos), sub: `${k.w('common_folder')} · ${F.day(k, 18)}`, icon: 'Folder' })
          + file(k, { title: k.esc(k.d.names.trip), sub: `${k.w('common_folder')} · ${F.day(k, 17)}`, icon: 'Folder' })
          + ['foc', 'csv'].map(id => file(k, { title: k.esc(F.name(k, id)), sub: `${F.size(k, F.FILES[id])} · ${F.day(k, F.FILES[id].day)}`, icon: 'Document' })).join('');
      return css + k.status() + k.top('back', s.dir ? k.esc(k.d.names.photos) : HOST, k.btn(null, 'Search', k.w('files_search_here')) + k.btn(null, 'Sort', k.w('common_sort')) + k.btn(null, 'More', k.w('common_more')))
        + `<div class="crumb" style="display:flex;align-items:center;padding:0 8px 4px">${steps}</div>`
        + (s.dir ? '' : `<div class="fx-mute" style="padding:4px 16px">${k.w('files_space_used', size(k, 1.2, 'TB'), size(k, 4, 'TB'))}</div>`)
        + `<div class="list" data-scroll="${s.dir || 'top'}" style="padding:4px 12px 24px">${rows}</div>${k.toast(s)}${k.nav(1)}`;
    },
  });
})();
