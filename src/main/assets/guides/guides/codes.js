/* Le guide sui codici QR e a barre. Le frasi sono in strings_guides_codes.xml. */
'use strict';
(() => {
  const { guide, tap, type, drag, scroll, T } = CasaGuides;

  guide('readcode', { topic: 'scan', screen: 'codes', icon: 'Qr', steps: [
    tap(T('readcode'), 'readcode', null, { names: ['tools_title', 'codes_read'] }),
    drag(T('zoom'), T('far'), 'see'),
    tap(T('copy'), 'copy', null, { names: ['common_open', 'common_copy'] }),
    tap(T('again'), 'again', null, { names: ['codes_again'] }),
    tap(T('photos'), 'photos', null, { names: ['codes_from_photo'] }),
    tap(T('photo'), 'pick'),
  ] });

  guide('barcode', { topic: 'scan', screen: 'codes', icon: 'QrAdd', steps: [
    tap(T('createcode'), 'createcode', null, { names: ['tools_title', 'codes_create'] }),
    tap(T('EAN-13'), 'code', 'EAN-13'),
    type(T('text'), 'text', () => CasaGuides.codes.NUMBER),
    scroll('code', 420),
    tap(T('caption'), 'caption', null, { names: ['codes_caption'] }),
    tap(T('save'), 'save', null, { names: ['codes_save_png'] }),
  ] });

  guide('wificode', { topic: 'scan', screen: 'codes', icon: 'Qr', steps: [
    tap(T('createcode'), 'createcode', null, { names: ['tools_title', 'codes_create'] }),
    tap(T('wifi'), 'making', 'wifi', { names: ['codes_wifi'] }),
    type(T('network'), 'network', () => CasaGuides.codes.NET),
    type(T('password'), 'password', () => CasaGuides.codes.PASS),
    scroll('code', 520),
    tap(T('save'), 'save', null, { names: ['codes_save_png', 'common_print'] }),
  ] });
})();
