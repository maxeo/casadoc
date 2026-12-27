/* Le guide su foto, video e altro. Le frasi sono guide_<id>_<n> in strings_guides_media.xml; [names] riempie i loro segnaposto coi nomi veri dei tasti. */
'use strict';
(() => {
  const { guide, tap, hold, type, drag, T, A } = CasaGuides;
  // dove stanno gli strumenti: Strumenti, sotto Foto e video
  const where = key => ({ names: ['tools_title', 'document_photos_videos', key] });

  guide('retouch', { topic: 'media', screen: 'media-tools', icon: 'Retouch', steps: [
    tap(T('retouch'), 'tool', 'retouch', where('tools_retouch')),
    tap(T('faro'), 'pick', 'faro'),
    drag(T('grip'), T('grip-to'), 'grip', .14, { from: 0 }),
    tap(A('colors'), 'colors', null, { names: ['retouch_colors'] }),
    drag(T('light'), T('light-to'), 'light', .675, { from: .5, names: ['retouch_light'] }),
    hold(T('before'), 'before', null, { names: ['retouch_before'] }),
    tap(A('save'), 'save', null, { names: ['common_save'] }),
    tap(A('saved'), 'saved', null, { names: ['common_save'] }),
  ] });

  guide('photoedit', { topic: 'media', screen: 'photo-editor', icon: 'Gallery', steps: [
    tap(T('advanced'), 'advanced', null, { names: ['photoedit_advanced'] }),
    tap(T('filters'), 'tool', 'filters', { names: ['photoedit_filters'] }),
    tap(T('m-golden'), 'mood', 'golden', { names: ['photoedit_mood_golden'] }),
    tap(T('text'), 'tool', 'text', { names: ['photoedit_text'] }),
    tap(T('spot'), 'spot'),
    type(T('field'), 'field', k => k.d.names.trip),
    tap(A('done'), 'done', null, { names: ['common_done'] }),
    tap(T('save'), 'save', null, { names: ['common_save'] }),
  ] });

  guide('trim', { topic: 'media', screen: 'media-tools', icon: 'Film', steps: [
    tap(T('trim'), 'tool', 'trim', where('tools_trim')),
    tap(T('vlake'), 'pick', 'vlake'),
    drag(T('h-start'), T('to-start'), 'start', .25, { from: 0 }),
    drag(T('h-end'), T('to-end'), 'end', .75, { from: 1 }),
    tap(T('n1'), 'nudge', 1),
    tap(A('play'), 'play'),
    tap(T('mute'), 'mute', null, { names: ['retouch_mute'] }),
    tap(A('save'), 'save', null, { names: ['common_save'] }),
  ] });

  guide('camera', { topic: 'media', screen: 'camera', icon: 'Photo', endNames: ['guides_how', 'common_more'], steps: [
    tap(T('spot'), 'focus'),
    drag(T('sun'), T('sun-to'), 'expose', 1, { from: 0 }),
    tap(T('flash'), 'flash', null, { names: ['cam_flash'] }),
    tap(T('more'), 'more', null, { names: ['common_more'] }),
    tap(T('grid'), 'use', 'grid', { names: ['cam_grid'] }),
    tap(T('mode-1'), 'mode', 1, { names: ['common_video'] }),
    tap(T('shutter'), 'record'),
    tap(T('pause'), 'pause', null, { names: ['audio_pause', 'audio_resume'] }),
  ] });

  guide('convert', { topic: 'media', screen: 'media-tools', icon: 'Convert', steps: [
    tap(T('convert'), 'tool', 'convert', { names: ['tools_title', 'convert_action'] }),
    tap(T('faro'), 'pick', 'faro'),
    tap(A('add'), 'add'),
    tap(T('t-WebP'), 'target', 'WebP'),
    tap(T('q-60'), 'quality', 60, { names: ['convert_quality_light'] }),
    tap(T('side-1000'), 'longest', 1000, { names: ['convert_side'] }),
    tap(A('go'), 'go', null, { names: ['convert_action'] }),
  ] });

  guide('model3d', { topic: 'media', screen: 'media-model', icon: 'Tool', steps: [
    tap(T('m3'), 'model'),
    tap(A('measure'), 'measure', null, { names: ['model_measure'] }),
    tap(T('pa'), 'point', 'a'),
    tap(T('pb'), 'point', 'b'),
    tap(A('measure'), 'measure', null, { names: ['model_measure'] }),
    tap(A('cut'), 'cut', null, { names: ['model_cut_button'] }),
    drag(T('cut'), T('cut-to'), 'cutAt', .25, { from: .5 }),
  ] });
})();
