/* Le guide sui PDF. Le frasi sono guide_<id>_<n> in strings_guides_pdf.xml; [names] riempie i loro segnaposto coi nomi veri dei tasti. */
'use strict';
(() => {
  const { guide, tap, type, drag, T, A } = CasaGuides;
  // dove stanno gli strumenti: Strumenti, sotto PDF
  const where = key => ({ names: ['tools_title', 'widget_new_pdf', key] });

  guide('fill', { topic: 'pdf', screen: 'pdf-fill', icon: 'Sign', steps: [
    tap(T('form'), 'pick', 'form', { names: ['tools_title', 'tools_fill'] }),
    type(T('writing'), 'write', k => k.d.form.name_value),
    tap(A('next'), 'next', null, { names: ['pdf_field_next'] }),
    tap(T('f-signature'), 'field', 'signature'),
    tap(A('sign'), 'sign', null, { names: ['pdf_sign_with_finger'] }),
    drag(T('ink-a'), T('ink-b'), 'ink', 1, { from: 0 }),
    tap(A('signed'), 'signed', null, { names: ['common_done'] }),
    tap(A('save'), 'save', null, { names: ['common_save'] }),
  ] });

  guide('merge', { topic: 'pdf', screen: 'pdf-tools', icon: 'Merge', steps: [
    tap(T('merge'), 'tool', 'merge', where('pdftools_merge_action')),
    tap(T('spese'), 'pick', 'spese'),
    tap(T('gita'), 'pick', 'gita'),
    tap(A('add'), 'add'),
    drag(T('h-gita'), T('h-spese'), 'order', 1, { from: 0 }),
    tap(A('run'), 'run', null, { names: ['pdftools_merge_action'] }),
  ] });

  guide('split', { topic: 'pdf', screen: 'pdf-tools', icon: 'Split', steps: [
    tap(T('split'), 'tool', 'split', where('pdftools_split')),
    tap(T('book'), 'pick', 'book'),
    tap(T('pg-2'), 'page', 1),
    tap(T('pg-3'), 'page', 2),
    tap(A('run'), 'run', null, { names: ['pdftools_split'] }),
  ] });

  guide('compress', { topic: 'pdf', screen: 'pdf-tools', icon: 'Archive', steps: [
    tap(T('compress'), 'tool', 'compress', where('pdftools_compress')),
    tap(T('gita'), 'pick', 'gita'),
    tap(T('l-strong'), 'level', 'strong', { names: ['pdftools_strong'] }),
    tap(A('shrink'), 'shrink', null, { names: ['pdftools_compress'] }),
  ] });

  guide('password', { topic: 'pdf', screen: 'pdf-tools', icon: 'Lock', steps: [
    tap(T('password'), 'tool', 'password', where('pdftools_password')),
    tap(T('form'), 'pick', 'form'),
    type(T('pw'), 'pw', 'faro2027'),
    type(T('pw2'), 'pw2', 'faro2027'),
    tap(A('lock'), 'lock', null, { names: ['pdftools_lock'] }),
  ] });
})();
