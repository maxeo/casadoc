/* Le guide sui documenti: appunti, modelli e blocco. Le frasi sono in strings_guides_documents.xml. */
'use strict';
(() => {
  const { guide, tap, type, T, A } = CasaGuides;

  guide('note', { topic: 'documents', screen: 'documents', icon: 'Document', endNames: ['audio_recording_stop'], steps: [
    tap(T('new'), 'create', null, { names: ['common_documents', 'library_new'] }),
    tap(T('notes'), 'kind', 'notes', { names: ['edit_note'] }),
    type(T('task'), 'task', k => CasaGuides.documents.todo(k), { names: ['document_checkbox'] }),
    tap(T('done'), 'done', null, { names: ['common_done'] }),
    tap(T('add'), 'add', null, { names: ['common_add'] }),
    tap(T('camera'), 'attach', 'camera', { names: ['document_take_photo'] }),
    tap(T('record'), 'record', null, { names: ['document_record'] }),
  ] });

  guide('template', { topic: 'documents', screen: 'documents', icon: 'Copy', steps: [
    tap(T('templates'), 'templates', null, { names: ['library_templates'] }),
    tap(T('tpl0'), 'pick', 0),
    tap(T('create'), 'copy', null, { names: ['common_create'] }),
    tap(T('task0'), 'mark', 0),
    tap(T('save'), 'save', null, { names: ['common_save'] }),
    tap(T('close'), 'close', null, { names: ['common_close'] }),
  ] });

  guide('lock', { topic: 'documents', screen: 'documents', icon: 'Lock', steps: [
    tap(A('settings'), 'settings', null, { names: ['common_settings'] }),
    tap(T('lockpage'), 'lockpage', null, { names: ['lock_section'] }),
    tap(T('scope'), 'scope', null, { names: ['lock_what'] }),
    tap(T('scope_docs'), 'choose', 'docs', { names: ['common_documents'] }),
    tap(T('finger'), 'finger'),
    tap(T('wait5'), 'wait', 5, { names: [k => k.n('lock_wait_minutes', 5)] }),
    tap(T('finger'), 'finger'),
  ] });

  guide('vault', { topic: 'documents', screen: 'vault', icon: 'Safe', endNames: ['vault_items_move_in'], steps: [
    tap(T('vault'), 'vault', null, { names: ['common_documents', 'vault_title'] }),
    tap(T('level'), 'level', null, { names: ['vault_next'] }),
    tap(T('reserve'), 'reserve', null, { names: ['vault_level_recommended', 'vault_next'] }),
    tap(T('show'), 'show', null, { names: ['vault_code_create'] }),
    tap(T('check'), 'check', null, { names: ['vault_show_kept'] }),
    type(T('g0'), 'g0', () => CasaGuides.vault.groups[0]),
    type(T('g1'), 'g1', () => CasaGuides.vault.groups[1]),
    tap(T('verify'), 'verify', null, { names: ['vault_check'] }),
  ] });
})();
