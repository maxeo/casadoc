/* Le guide su «Dal computer» e sul taglio degli audio. Le frasi sono guide_<id>_<n> in strings_guides_web.xml; [names] riempie i loro segnaposto coi nomi veri dei tasti. */
'use strict';
(() => {
  const { guide, tap, click, type, drag, T } = CasaGuides;
  const ADDRESS = '192.168.1.20:5731';
  const turnOn = [
    tap(T('web'), 'web', null, { names: ['tools_title', 'common_phone', 'web_title'] }),
    tap(T('on'), 'on', null, { names: ['dev_turn_on'] }),
  ];

  guide('computer', { topic: 'files', screen: 'web', icon: 'Computer', steps: [
    ...turnOn,
    type(T('address'), 'address', ADDRESS, { say: 'guides_do_click' }),
    tap(T('scan'), 'scan', null, { names: ['web_scan'] }),
    click(T('lago'), 'choose', 'lago'),
    click(T('download'), 'download', null, { names: ['web_page_download'] }),
    click(T('upload'), 'upload', null, { names: ['web_page_upload'] }),
    click(T('out'), 'out', null, { names: ['web_disconnect'] }),
  ] });

  guide('otherphone', { topic: 'files', screen: 'webphone', icon: 'Phone', steps: [
    ...turnOn,
    type(T('address'), 'address', ADDRESS),
    tap(T('scan'), 'scan', null, { names: ['web_scan'] }),
    tap(T('trip'), 'inside'),
    tap(T('more'), 'more', null, { names: ['common_more'] }),
    tap(T('pages'), 'pages', null, { names: ['screen_page'] }),
  ] });

  guide('webphoto', { topic: 'media', screen: 'webphoto', icon: 'Gallery', steps: [
    click(T('lago'), 'choose', 'lago'),
    click(T('edit'), 'edit', null, { names: ['common_edit'] }),
    click(T('filters'), 'filters', null, { names: ['photoedit_filters'] }),
    click(T('m-warm'), 'mood', 'warm'),
    click(T('saveas'), 'saveas', null, { names: [k => k.w('photoedit_save_as').replace('…', '')] }),
    click(T('save'), 'save', null, { names: ['common_save'] }),
  ] });

  guide('webvideo', { topic: 'media', screen: 'webvideo', icon: 'Film', steps: [
    click(T('film'), 'choose', 'film'),
    click(T('edit'), 'edit', null, { names: ['common_edit'] }),
    click(T('rule'), 'seek', 12),
    click(T('split'), 'split', null, { names: ['studio_split'] }),
    click(T('piece1'), 'piece', 1),
    click(T('remove'), 'remove', null, { names: ['studio_remove'] }),
    click(T('ask'), 'ask', null, { names: ['studio_export'] }),
    click(T('export'), 'export', null, { names: ['studio_export'] }),
  ] });

  guide('cutaudio', { topic: 'media', screen: 'sound', icon: 'Cut', steps: [
    tap(T('cut'), 'cut', null, { names: ['common_more', 'sound_edit'] }),
    drag(T('right'), T('near'), 'seek', 6, { from: 0 }),
    tap(T('mark'), 'mark', null, { names: ['studio_mark'] }),
    drag(T('right'), T('far'), 'seek', 14, { from: 6 }),
    tap(T('mark'), 'mark', null, { names: ['studio_mark_end'] }),
    tap(T('keep'), 'keep', null, { names: ['sound_keep_span'] }),
    tap(T('ask'), 'ask', null, { names: ['common_save'] }),
    tap(T('save'), 'save', null, { names: ['common_save'] }),
  ] });
})();
