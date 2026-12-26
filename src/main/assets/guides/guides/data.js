/* Le guide sui dati. Le frasi sono guide_<id>_<n> in strings_guides_data.xml; [names] riempie i loro segnaposto coi nomi veri dei tasti. */
'use strict';
(() => {
  const { guide, tap, type, scroll, T, A } = CasaGuides;

  guide('backup', { topic: 'data', screen: 'backup', icon: 'Save', endNames: ['files_restore'], steps: [
    type(T('pw'), 'pw', 'gabbiano-27'),
    type(T('again'), 'again', 'gabbiano-27'),
    tap(T('here'), 'here', null, { names: [k => k.w('backup_create_here', 'Documents/Casadoc')] }),
    scroll('backup', 900, { names: ['backup_restore_section'] }),
    tap(T('choose'), 'choose', null, { names: ['backup_choose'] }),
    tap(T('old'), 'file'),
    type(T('typed'), 'typed', 'falco-1103'),
    tap(A('unlock'), 'unlock', null, { names: ['lock_open'] }),
  ] });
})();
