/* Le guide sull'ascolto. Le frasi sono guide_<id>_<n> in strings_guides_listen.xml; [names] riempie i loro segnaposto coi nomi veri dei tasti. */
'use strict';
(() => {
  const { guide, tap, T, A } = CasaGuides;
  // dove stanno gli strumenti: Strumenti, sotto Ascolto
  const where = key => ({ names: ['tools_title', 'widget_listen', key] });

  guide('listen', { topic: 'listen', screen: 'listen', icon: 'Ear', endNames: ['books_continue'], steps: [
    tap(T('books'), 'tool', 'books', where('books_title')),
    tap(T('listen'), 'listen', null, { names: ['books_continue', 'books_listen'] }),
    tap(T('speed'), 'speed'),
    tap(T('sp-1.25'), 'setSpeed', 1.25, { names: [k => new Intl.NumberFormat(k.lang).format(1.25) + '×'] }),
    tap(T('timer'), 'timer', null, { names: ['audio_sleep_timer'] }),
    tap(T('sleep-chapter'), 'sleep', 'chapter', { names: ['audio_chapter_end'] }),
    tap(T('play'), 'play', null, { names: ['audio_pause'] }),
  ] });

  guide('read', { topic: 'listen', screen: 'listen', icon: 'Wave', steps: [
    tap(T('read'), 'tool', 'read', where('viewer_read_aloud')),
    tap(T('recipe'), 'pick', 'recipe'),
    tap(T('p-5'), 'from', 5),
    tap(T('voice'), 'voice', null, { names: ['audio_choose_voice'] }),
    tap(T('chooseVoice-2'), 'chooseVoice', 2),
    tap(T('play'), 'play', null, { names: ['audio_pause'] }),
  ] });

  guide('audio', { topic: 'listen', screen: 'listen', icon: 'Music', endNames: ['audio_save_as'], steps: [
    tap(T('export'), 'tool', 'export', where('tools_export')),
    tap(T('book'), 'pick', 'book'),
    tap(T('r-all'), 'range', 'all', { names: ['audio_export_all'] }),
    tap(A('save'), 'save', null, { names: ['common_save'] }),
  ] });
})();
