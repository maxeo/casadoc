/* Le guide sui file. Le frasi sono guide_<id>_<n> in strings_guides.xml (in ogni cartella values); [names] riempie i loro segnaposto coi nomi veri dei tasti. */
'use strict';
(() => {
  const { guide, tap, hold, type, scroll, T, A } = CasaGuides;

  guide('move', { topic: 'files', screen: 'files', icon: 'Move', steps: [
    hold(T('faro'), 'mark', 'faro'),
    tap(A('move'), 'move', null, { names: ['files_move'] }),
    tap(T('foto'), 'into', 'foto'),
    tap(A('here'), 'here', null, { names: ['files_move_here'] }),
  ] });

  guide('many', { topic: 'files', screen: 'files', icon: 'Todo', steps: [
    hold(T('m3'), 'mark', 'm3'),
    tap(T('foc'), 'open', 'foc'),
    tap(T('zip'), 'open', 'zip'),
    tap(A('trash'), 'trash', null, { names: ['common_delete'] }),
    tap(A('sure'), 'sure', null, { names: ['common_delete'] }),
  ] });

  guide('photo', { topic: 'files', screen: 'files', icon: 'Photo', steps: [
    tap(T('foto'), 'open', 'foto'),
    tap(T('dune'), 'open', 'dune'),
    tap(A('back'), 'back'),
  ] });

  guide('search', { topic: 'files', screen: 'search', icon: 'Search', endNames: ['search_found_inside', 'common_settings', 'search_inside_setting'], steps: [
    tap(T('search'), 'find', null, { names: ['common_phone'] }),
    type(T('query'), 'query', k => k.d.names.model.toLocaleLowerCase(k.lang)),
    tap(A('clear'), 'clear'),
    type(T('query'), 'query', k => k.d.parts.lantern.toLocaleLowerCase(k.lang)),
    tap(T('inside'), 'inside', null, { names: ['search_inside'] }),
    tap(A('turnOn'), 'turnOn', null, { names: ['search_turn_on'] }),
  ] });

  guide('zip', { topic: 'files', screen: 'files', icon: 'Archive', endNames: ['files_extract_here'], steps: [
    hold(T('faro'), 'mark', 'faro'),
    tap(T('lago'), 'open', 'lago'),
    tap(A('zip'), 'zip'),
    tap(T('made'), 'open', 'made'),
    tap(A('more'), 'more', null, { names: ['common_more'] }),
    tap(A('extractAll'), 'extractAll', null, { names: ['archive_extract_all'] }),
    tap(A('downloads'), 'downloads', null, { names: ['archive_in_downloads'] }),
  ] });

  guide('space', { topic: 'files', screen: 'cleanup', icon: 'Weight', steps: [
    scroll('home', 1400, { names: ['common_phone', 'files_space'] }),
    tap(T('clean'), 'clean', null, { names: ['files_cleanup', 'tools_title'] }),
    tap(T('same'), 'same', null, { names: ['files_duplicates'] }),
    tap(A('copies'), 'copies', null, { names: ['files_choose_copies'] }),
    tap(A('trash'), 'trash', null, { names: ['common_delete'] }),
    tap(A('sure'), 'sure', null, { names: ['common_delete'] }),
    tap(A('heap'), 'heap'),
    tap(A('empty'), 'empty', null, { names: ['files_delete_forever'] }),
  ] });

  guide('remote', { topic: 'files', screen: 'remote', icon: 'Cloud', endNames: ['common_phone'], steps: [
    scroll('home', 2400, { names: ['common_phone'] }),
    tap(T('add'), 'add', null, { names: ['cloud_add'] }),
    tap(T('webdav'), 'kind'),
    type(T('address'), 'address', 'https://nas.example.com/dav'),
    type(T('user'), 'user', k => k.d.form.email_value.split('@')[0]),
    type(T('password'), 'password', 'gabbiano-27'),
    tap(A('connect'), 'connect', null, { names: ['cloud_connect'] }),
    tap(T('photos'), 'open', 'photos'),
  ] });
})();
