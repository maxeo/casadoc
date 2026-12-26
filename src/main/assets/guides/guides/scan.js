/* Le guide sulle scansioni e sul testo riconosciuto. Le frasi sono in strings_guides_scan.xml. */
'use strict';
(() => {
  const { guide, tap, type, drag, scroll, T } = CasaGuides;

  guide('scan', { topic: 'scan', screen: 'scan', icon: 'Photo', steps: [
    tap(T('scan'), 'scan', null, { names: ['tools_title', 'tools_scan'] }),
    tap(T('shutter'), 'shoot'),
    tap(T('shutter'), 'shoot'),
    tap(T('thumb'), 'review'),
    drag(T('corner'), T('edge'), 'corner'),
    tap(T('keep'), 'keep'),
    tap(T('save'), 'save', null, { names: ['common_save'] }),
    tap(T('store'), 'store', null, { names: ['scan_as_pdf', 'common_save'] }),
  ] });

  guide('scantext', { topic: 'scan', screen: 'scan-pdf', icon: 'Search', steps: [
    tap(T('recipe'), 'open'),
    tap(T('search'), 'search', null, { names: ['common_search'] }),
    type(T('query'), 'find', k => CasaGuides.scan.word(k)),
    tap(T('unsearch'), 'unsearch', null, { names: ['common_close_search'] }),
    tap(T('text'), 'text', null, { names: ['pdf_text_only'] }),
    tap(T('menu'), 'menu', null, { names: ['common_more'] }),
    tap(T('copyall'), 'copyall', null, { names: ['audio_copy_all'] }),
  ] });

  guide('phototext', { topic: 'scan', screen: 'scan', icon: 'Letter', steps: [
    scroll('tools', 420, { names: ['tools_title', 'document_photos_videos'] }),
    tap(T('ocr'), 'ocr', null, { names: ['tools_ocr'] }),
    tap(T('note'), 'read'),
    tap(T('copy'), 'copy', null, { names: ['common_copy'] }),
  ] });
})();
