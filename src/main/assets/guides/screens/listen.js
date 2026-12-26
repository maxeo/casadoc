/*
 * Ascolto: la parte «Strumenti» (ui/ToolsScreen.kt), lo scaffale dei libri (ui/books/ShelfScreen.kt), il lettore che ascolta
 * (ui/books/ReaderScreen.kt, ReaderSheets.kt), la scelta del file (ui/files/PickerScreen.kt), il testo letto ad alta voce
 * (ui/PageViewer.kt, PageReading.kt, ReadingPanel.kt, PlayerViews.kt) e «Salva come audio» (ui/SaveAsAudio.kt).
 */
'use strict';
(() => {
  const G = CasaGuides;

  // le voci di Strumenti, nell'ordine dell'app: icona, testo e colore del riquadro (BadgeIcon)
  const TOOLS = {
    photoPdf: ['Gallery', 'edit_photo_pdf', 'p'], record: ['Mic', 'document_record', 'p'], recordVideo: ['Film', 'tools_record_video', 'p'],
    convert: ['Convert', 'convert_action', 't'],
    fill: ['Sign', 'tools_fill', 'e'], merge: ['Merge', 'pdftools_merge_action', 'e'], split: ['Split', 'pdftools_split', 'e'],
    compress: ['Archive', 'pdftools_compress', 'e'], password: ['Lock', 'pdftools_password', 'e'],
    retouch: ['Retouch', 'tools_retouch', 's'], trim: ['Film', 'tools_trim', 's'], ocr: ['Letter', 'tools_ocr', 's'],
    books: ['Book', 'books_title', 'p'], read: ['Wave', 'viewer_read_aloud', 'p'], export: ['Save', 'tools_export', 'p'],
    clean: ['Weight', 'files_cleanup', 's'], similar: ['Gallery', 'similar_title', 's'], trash: ['Trash', 'common_trash', 's'], backup: ['Restore', 'backup_title', 's'],
  };
  const MINE = ['books', 'read', 'export'];

  // la freccia del salto (Icons.Skip, 28 × 28), che data/base.js non ha
  const skip = (k, forward) => `<button class="ls-skip" data-a="none" aria-label="${k.n(forward ? 'audio_skip_forward' : 'audio_skip_back', 15)}"><svg viewBox="0 0 28 28" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"${forward ? '' : ' style="transform:scaleX(-1)"'}><path d="M21 6.5A10.5 10.5 0 1 0 24.5 13M21.3 1.8v5.2h-5.2"/></svg><b>15</b></button>`;

  // i file che la scelta mostra fra i recenti, dal più nuovo: nome (da data/demo), estensione, peso, giorno di dicembre
  const FILES = {
    form: { n: k => k.d.names.form, x: 'pdf', kb: 46, day: 17 },
    recipe: { n: k => k.d.names.recipe, x: 'md', b: 200, day: 12 },
    book: { n: k => k.d.names.book, x: 'epub', kb: 168, day: 9 },
  };
  const name = (k, id) => FILES[id].n(k) + '.' + FILES[id].x;
  const day = (k, d) => new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, d));
  const size = f => f.b ? `${f.b} byte` : `${f.kb} kB`;
  const percent = (k, x) => new Intl.NumberFormat(k.lang, { style: 'percent' }).format(x);
  // come speedLabel: i decimali della lingua, e ×
  const speed = (k, x) => new Intl.NumberFormat(k.lang).format(x) + '×';
  // come media/SpeedScale.kt: ogni 0,05 fino a 2×, poi ogni 0,25
  const STOPS = [...Array(26)].map((_, i) => (75 + i * 5) / 100).concat([...Array(12)].map((_, i) => 2.25 + i / 4));
  const READY = [1, 1.25, 1.5, 2, 3, 5];
  // il timer dei libri (ui/SleepSheet.kt) e le voci che il telefono ha per la lingua
  const SLEEP = [['off', 'audio_sleep_off'], ...[5, 15, 30, 45, 60, 90].map(m => [m, 'audio_timer_in', m]), ['chapter', 'audio_chapter_end']];
  const VOICES = 3;
  // il libro letto è a metà del secondo capitolo
  const AT = 1, DONE = .4;

  /** La copertina disegnata di BookCover: il colore viene dal titolo (String.hashCode), sempre uguale per lo stesso libro. */
  const COVERS = ['#A33B2E', '#22506B', '#7A2E58', '#1E6B4B', '#5B4A1F', '#1D3F7A', '#6B3A1E', '#35505A'];
  const cover = (k, title, author, badge) => {
    let h = 0;
    for (let i = 0; i < title.length; i++) h = (Math.imul(31, h) + title.charCodeAt(i)) | 0;
    const c = COVERS[((h % 8) + 8) % 8];
    return `<div class="ls-cover" style="background:linear-gradient(160deg,${c},color-mix(in srgb,${c} 60%,#000))"><b>${k.esc(title)}</b>${author && !badge ? `<small>${k.esc(author)}</small>` : ''}`
      + `${badge ? `<span class="ls-badge">${k.ico('Book', 14)}</span>` : ''}</div>`;
  };
  // gli altri libri dello scaffale: quelli ancora da leggere della nota di prova «Libri da leggere»
  const others = k => [...k.d.documents[2].text.matchAll(/^- \[ \] (.+)$/gm)].map(m => m[1]);

  // ---------------------------------------------------------------- Strumenti e la scelta del file

  const tile = (k, id) => {
    const [ic, label, c] = TOOLS[id], mine = MINE.includes(id);
    return `<button class="ls-tile${id == 'ocr' || id == 'export' ? ' w' : ''}"${k.on(mine ? 'tool' : 'none', mine ? id : null, { t: id })}><span class="ls-tb ${c}">${k.ico(ic)}</span><b>${k.w(label)}</b></button>`;
  };
  const heading = (k, key) => `<div class="ls-h">${k.w(key)}</div>`;

  function tools(s, k) {
    const convert = `<button class="ls-tile conv" data-a="none"><span class="ls-tb t">${k.ico('Convert')}</span><span><b>${k.w('convert_action')}</b><small>${k.w('convert_home_detail')}</small></span></button>`;
    const grid = ids => `<div class="ls-tiles">${ids.map(id => tile(k, id)).join('')}</div>`;
    return k.status() + `<div class="top" style="padding-left:20px"><b style="font-size:28px;font-weight:400;padding:0">${k.w('tools_title')}</b>${k.btn('none', 'Settings', k.w('common_settings'))}</div>`
      + `<div class="list ls-tools" data-scroll="tools"><div class="ls-card g">${k.ico('Play')}<span><b>${k.w('guides_title')}</b><small>${k.w('guides_tools_detail')}</small></span>${k.ico('Right')}</div>`
      + heading(k, 'common_create') + `<div class="ls-card p">${k.ico('Scan')}<span><b>${k.w('tools_scan')}</b><small>${k.w('tools_detail')}</small></span></div>`
      + grid(['photoPdf', 'record', 'recordVideo']) + convert
      + heading(k, 'widget_new_pdf') + grid(['fill', 'merge', 'split', 'compress', 'password']) + heading(k, 'document_photos_videos') + grid(['retouch', 'trim', 'ocr'])
      + heading(k, 'widget_listen') + grid(['books', 'read', 'export']) + heading(k, 'common_phone') + grid(['clean', 'similar', 'trash', 'backup']) + '</div>'
      + k.toast(s) + k.nav(3);
  }

  // la scelta: si parte dai recenti, coi soli file che si possono ascoltare; uno si sceglie toccandolo
  function picker(s, k) {
    const chips = [['Clock', 'files_recent'], ['Document', 'common_documents'], ['Save', 'files_downloads'], ['Phone', 'files_internal_storage']]
      .map(([i, l], x) => `<span class="chip${x ? '' : ' on'}">${k.ico(x ? i : 'Check', 18)}${k.w(l)}</span>`).join('');
    const rows = Object.keys(FILES).map(id => k.row({ t: id, a: 'pick', v: id, title: k.esc(name(k, id)), icon: 'Document',
      sub: `${size(FILES[id])} · ${day(k, FILES[id].day)}</small><small>${k.esc(k.d.names.trip)}` })).join('');
    return k.status() + k.top('pback', k.w(TOOLS[s.tool][1]), k.btn('none', 'Search', k.w('files_search_here')) + k.btn('none', 'More', k.w('common_more')))
      + `<div class="ls-chips">${chips}</div><div class="list ls-pick" data-scroll="pick">${rows}</div>`;
  }

  // ---------------------------------------------------------------- lo scaffale e il lettore

  function shelf(s, k) {
    const book = k.d.names.book, author = k.d.book_author, chapter = k.d.chapters[AT].title;
    const card = `<div class="ls-h" style="margin:4px 0 10px">${k.w('books_continue')}</div><div class="ls-cont"><div style="width:92px;flex:none">${cover(k, book, author)}</div><div class="ls-cinfo">`
      + `<b>${k.esc(book)}</b><small>${k.esc(author)}</small><small class="ls-where">${k.esc(chapter)} · ${percent(k, DONE)}</small><i class="ls-bar"><i style="width:${DONE * 100}%"></i></i>`
      + `<span class="ls-two"><button class="ls-fb" data-a="none">${k.ico('Book', 18)}<span>${k.w('books_read')}</span></button>`
      + `<button class="ls-ob"${k.on('listen', null, { t: 'listen' })}>${k.ico('Ear', 18)}<span>${k.w('books_listen')}</span></button></span></div></div>`;
    const chips = ['books_filter_all', 'books_filter_read', 'books_filter_listen', 'books_filter_both'].map((l, x) => `<span class="ls-fc${x ? '' : ' on'}">${k.w(l)}</span>`).join('');
    const tiles = [[book, DONE], ...others(k).map(t => [t, 0])].map(([t, p]) => `<div class="ls-bt">${cover(k, t, '', 1)}<i class="ls-bar"><i style="width:${p * 100}%"></i></i>`
      + `<b>${k.esc(t)}</b><small>${p ? percent(k, p) : k.w('books_new')}</small></div>`).join('');
    return k.status() + `<div class="top">${k.btn('none', 'Back', k.w('common_back'))}<b style="font-weight:400;font-size:22px">${k.w('books_title')}</b>`
      + k.btn('none', 'Search', k.w('books_search')) + k.btn('none', 'More', k.w('common_more')) + '</div>'
      + `<div class="list ls-shelf">${card}<div class="ls-fcs">${chips}</div><div class="ls-grid">${tiles}</div></div>`;
  }

  // la frase che si sente, e la parola dentro, come i segni di book.js
  const sentence = (k, text, on, word) => {
    const cut = text.search(/[.!?](\s|$)/) + 1 || text.length, first = text.slice(0, cut), rest = text.slice(cut);
    if (!on) return k.esc(text);
    const words = first.split(' ');
    return `<span class="ls-said">${words.map((w, i) => i == word ? `<em>${k.esc(w)}</em>` : k.esc(w)).join(' ')}</span>${k.esc(rest)}`;
  };

  function reader(s, k) {
    const ch = k.d.chapters[AT];
    const text = `<h2>${k.esc(ch.title)}</h2>` + ch.text.map((p, i) => `<p>${sentence(k, p, i == 0, s.playing ? 2 : -1)}</p>`).join('');
    const top = `<div class="top">${k.btn('none', 'Back', k.w('common_back'))}<span class="ls-rt"><b>${k.esc(ch.title)}</b><small>${k.esc(k.d.names.book)}</small></span>`
      + `<button class="ib" data-a="none" aria-label="${k.w('books_bookmark_add')}">${k.ico('Mark')}</button>${k.btn('none', 'Letter', k.w('books_look'))}${k.btn('none', 'List', k.w('audio_index'))}${k.btn('none', 'More', k.w('common_more'))}</div>`;
    const sleep = s.sleep != 'off';
    const dock = `<div class="ls-dock"><div class="ls-seek"><i style="width:${s.playing ? 21 : 20}%"></i><b style="left:${s.playing ? 21 : 20}%"></b></div>`
      + `<div class="ls-times"><span>0:48</span><span>−3:02</span></div><div class="ls-ctl">`
      + `<button class="ls-speed"${k.on('speed', null, { t: 'speed' })} aria-label="${k.w('audio_speed_value', speed(k, s.speed))}">${speed(k, s.speed)}</button>${skip(k, 0)}`
      + `<button class="ls-play" style="width:58px;height:58px"${k.on('play', null, { t: 'play' })} aria-label="${k.w(s.playing ? 'audio_pause' : 'audio_play')}">${k.ico(s.playing ? 'Pause' : 'Play', 27)}</button>`
      + `${skip(k, 1)}<button class="ib${sleep ? ' ls-on' : ''}"${k.on('timer', null, { t: 'timer' })} aria-label="${k.w('audio_sleep_timer')}">${k.ico('Timer')}</button></div>`
      + `<button class="ls-who" data-a="none">${k.ico('Wave', 16)}${k.w('books_narrator_change', G.plain(k.w('books_phone_voice')))}</button></div>`;
    const at = STOPS.indexOf(s.speed), left = i => `left:${i / (STOPS.length - 1) * 100}%`;
    const menu = s.menu && `<div class="sheet"><div><div class="ls-st">${k.w('audio_speed')}</div><div class="ls-sv"><button${k.on('stepSpeed', STOPS[Math.max(0, at - 1)], { t: 'slower' })} aria-label="${k.w('audio_slower')}">${k.ico('Minus')}</button>`
      + `<b>${speed(k, s.speed)}</b><button${k.on('stepSpeed', STOPS[Math.min(STOPS.length - 1, at + 1)], { t: 'faster' })} aria-label="${k.w('audio_faster')}">${k.ico('Add')}</button></div>`
      + `<div class="ls-sl"><div class="ls-seek"><i style="width:${at / (STOPS.length - 1) * 100}%"></i><b style="${left(at)}"></b></div>`
      + `<div class="ls-tk">${STOPS.map((x, i) => x * 4 % 1 ? '' : `<i${x % 1 ? '' : ' class="on"'} style="${left(i)}"></i>${x % 1 ? '' : `<span style="${left(i)}">${x}</span>`}`).join('')}</div></div>`
      + `<div class="ls-chosen">${READY.map(x => `<button class="${x == s.speed ? 'on' : ''}"${k.on('setSpeed', x, { t: 'sp-' + x })}>${speed(k, x)}</button>`).join('')}</div></div></div>`;
    const sheet = s.sheet == 'sleep' && `<div class="sheet"><div><div class="ls-st">${k.w('audio_sleep_timer')}</div>${SLEEP.map(([v, l, m]) => radio(k, 'sleep', v, k.w(l, m), s.sleep == v)).join('')}</div></div>`;
    return k.status() + top + `<div class="ls-paper">${text}</div>` + dock + (menu || '') + (sheet || '') + k.toast(s);
  }

  /** Una voce da scegliere, col tondo; [label] è già un testo. */
  const radio = (k, act, v, label, on, sub) => `<button class="ls-radio"${k.on(act, v, { t: act + '-' + v })}><i class="${on ? 'on' : ''}"></i><span><b>${label}</b>`
    + `${sub ? `<small>${sub}</small>` : ''}</span></button>`;

  // ---------------------------------------------------------------- il testo letto ad alta voce, e «Salva come audio»

  /** I pezzi del testo come li legge SpokenFile: per un libro i capitoli, per un testo le righe senza i segni del Markdown. */
  const pieces = (k, doc) => doc == 'book' ? k.d.chapters.flatMap((c, p) => c.text.map((t, i) => ({ t, p, head: i == 0 && c.title })))
    : k.d.recipe.split('\n').filter(l => l.trim()).map(l => ({ t: l.replace(/^(#+|-) /, ''), p: 0, as: l[0] == '#' ? 'title' : l[0] == '-' ? 'item' : '' }));

  function panel(s, k) {
    const doc = s.doc, list = pieces(k, doc), started = s.cur >= 0, pages = doc == 'book' ? k.d.chapters.length : 1;
    // un file si legge com'è impaginato; quello da salvare come audio si vede come solo testo
    const page = s.tool == 'read';
    const rows = list.map((x, i) => {
      const on = i == s.cur;
      const words = x.t.split(' ');
      const text = on && s.playing ? words.map((w, j) => j == 1 ? `<em>${k.esc(w)}</em>` : k.esc(w)).join(' ') : k.esc(x.t);
      if (page) return `<button class="ls-pg ${x.as}"${k.on('from', i, { t: 'p-' + i })}>${on ? `<span class="ls-said">${text}</span>` : text}</button>`;
      return `<button class="ls-lr${on ? ' on' : ''}"${k.on('from', i, { t: 'p-' + i })}><i></i><span>${x.head ? `<small>${k.esc(x.head)}</small>` : ''}${text}</span></button>`;
    }).join('');
    const top = `<div class="top${page ? ' ls-dark' : ''}">${k.btn('none', 'Back', k.w('pdf_back_to_page'))}<b style="font-weight:400;font-size:${page ? 16 : 22}px">${k.esc(FILES[doc].n(k))}</b>`
      + (page ? k.btn('none', 'Search', k.w('common_search')) : '') + k.btn('none', 'Timer', k.w('audio_sleep_timer')) + k.btn('voice', 'Person', k.w('audio_choose_voice'), null, { t: 'voice' }) + k.btn('none', 'More', k.w('common_more')) + '</div>';
    const at = started ? 26 : 0;
    const where = pages > 1 ? k.w('audio_chapter_of', 1, pages) : '';
    const controls = `<div class="ls-pp"><div class="ls-seek"><i style="width:${at}%"></i><b style="left:${at}%"></b></div><div class="ls-pc"><span class="ls-pt">${started ? '0:21' : '0:00'}<br>${doc == 'book' ? '9:40' : '0:48'}</span>`
      + `<span class="ls-mid">${skip(k, 0)}<button class="ls-play" style="width:58px;height:58px"${k.on('play', null, { t: 'play' })} aria-label="${k.w(s.playing ? 'audio_pause' : 'audio_play')}">${k.ico(s.playing ? 'Pause' : 'Play', 27)}</button>${skip(k, 1)}</span>`
      + `<button class="ls-speed" data-a="none" style="margin-left:auto">${speed(k, 1)}</button></div><div class="ls-pr">${pages > 1 ? k.btn('none', 'PreviousPage', k.w('audio_chapter_previous')) : ''}`
      + `${k.btn('none', 'Left', k.w('audio_sentence_previous'))}<span${pages > 1 ? ' class="ls-link"' : ''}>${where}</span>${k.btn('none', 'Right', k.w('audio_sentence_next'))}`
      + `${pages > 1 ? k.btn('none', 'NextPage', k.w('audio_chapter_next')) : ''}</div></div>`;
    const voices = s.dialog == 'voice' && `<div class="dialog"><div><h4 style="font-size:24px;font-weight:400">${k.w('audio_voice')}</h4>`
      + Array.from({ length: VOICES }, (_, n) => radio(k, 'chooseVoice', n + 1, k.w('audio_voice_number', n + 1), s.voice == n + 1)).join('')
      + `<div class="end"><button class="tb" data-a="cancel">${k.w('common_cancel')}</button></div></div></div>`;
    const save = s.sheet == 'saveas' && `<div class="sheet"><div><h4 style="font-size:22px;font-weight:400">${k.w('audio_save_as')}</h4>`
      + [['all', 'Document', 'audio_export_all', k.w('audio_export_all_detail')], ['here', 'Play', 'audio_export_from_here', k.w('audio_export_from_here_detail')],
        ['part', 'File', 'audio_chapter_only', k.esc(k.d.chapters[0].title)]].map(([v, i, l, d]) => `<button class="ls-sr"${k.on('range', v, { t: 'r-' + v })}>${k.ico(i)}<span><b>${k.w(l)}</b><small>${d}</small></span></button>`).join('')
      + '</div></div>';
    const busy = s.dialog == 'saving' && `<div class="dialog"><div><div class="ls-busy"><b>${k.w('audio_saving')}</b><span>${k.esc(k.d.chapters[0].title)}</span><i class="ls-bar"><i style="width:8%"></i></i>`
      + `<small>${k.w('audio_export_hint')}</small></div><div class="end"><button class="tb" data-a="none">${k.w('common_cancel')}</button></div></div></div>`;
    return k.status() + top + `<div class="list ${page ? 'ls-page' : 'ls-read'}" data-scroll="read">${rows}</div>` + controls + (voices || '') + (save || '') + (busy || '') + k.toast(s);
  }

  // la scelta di Android su dove salvare (CreateDocument): non è di CasaDoc, se ne disegna solo il necessario
  function saveAs(s, k) {
    const file = `${k.esc(k.d.names.book)}.m4a`;
    const rows = ['form', 'book'].map(id => `<div class="ls-sys">${k.ico('Document', 22)}<span>${k.esc(name(k, id).replace(/\.epub$/, '.pdf'))}</span></div>`).join('');
    return `<div class="ls-android">${k.status()}<div class="top">${k.btn('none', 'Back', k.w('common_back'))}<b style="font-weight:400">${k.w('files_downloads')}</b></div>`
      + `<div class="list" style="padding-top:6px">${rows}</div><div class="ls-name"><span>${file}</span><button class="btn"${k.on('save', null, { t: 'save' })}>${k.w('common_save')}</button></div></div>`;
  }

  // ---------------------------------------------------------------- stato e azioni

  const start = () => ({ view: 'tools', scroll: { tools: 560 }, tool: null, doc: null, playing: 0, speed: 1, sleep: 'off', menu: 0, sheet: null, dialog: null, cur: -1, voice: 1 });

  const act = {
    tool(s, id) {
      if (id == 'books') s.view = 'shelf';
      else Object.assign(s, { tool: id, view: 'pick' });
    },
    pback(s) { s.view = 'tools'; },
    // «Leggi ad alta voce» apre il testo; «Salva la lettura come audio» apre anche il foglio di che cosa salvare
    pick(s, id) {
      Object.assign(s, { doc: id, view: 'panel', cur: -1, playing: 0 });
      if (s.tool == 'export') s.sheet = 'saveas';
    },
    // dallo scaffale: «Ascolta» apre il libro e la voce parte subito
    listen(s) { Object.assign(s, { view: 'reader', playing: 1 }); },
    play(s) { s.playing = !s.playing; if (s.cur < 0 && s.view == 'panel') s.cur = 0; },
    speed(s) { s.menu = !s.menu; },
    stepSpeed(s, v) { s.speed = +v; },
    // la guida va avanti: il foglio si toglie di mezzo
    setSpeed(s, v) { Object.assign(s, { speed: +v, menu: 0 }); },
    timer(s) { s.sheet = 'sleep'; },
    sleep(s, v) { Object.assign(s, { sleep: v, sheet: null }); },
    // toccando un pezzo si ascolta da lì
    from(s, i) { Object.assign(s, { cur: +i, playing: 1 }); },
    voice(s) { s.dialog = 'voice'; },
    chooseVoice(s, n) { Object.assign(s, { voice: +n, dialog: null }); },
    cancel(s) { s.dialog = null; },
    // «Salva come audio»: che cosa, poi dove lo chiede Android, poi il salvataggio
    range(s) { Object.assign(s, { sheet: null, view: 'save', playing: 0 }); },
    save(s) { Object.assign(s, { view: 'panel', dialog: 'saving' }); },
    // i tasti che le guide non usano: non fanno niente, come in una foto
    none() {},
  };

  const STYLE = `<style>
.ls-tools{padding:0 16px 24px}.ls-h{margin:18px 0 8px;font-size:16px;font-weight:500}
.ls-card{display:flex;align-items:center;gap:14px;padding:16px;border-radius:20px;margin-bottom:8px}.ls-card>span{flex:1;min-width:0}.ls-card b{display:block;font-size:16px;font-weight:500}.ls-card small{display:block;font-size:13px}
.ls-card.g{background:var(--secondaryContainer);color:var(--onSecondaryContainer)}.ls-card.p{background:var(--primary);color:var(--onPrimary)}.ls-card.p b{font-size:17px}.ls-card>svg:first-child{width:30px;height:30px}
.ls-tiles{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-bottom:8px}.ls-tile{display:flex!important;align-items:center;gap:10px;min-height:60px;padding:10px!important;border-radius:16px!important;background:var(--surfaceContainer)!important}
.ls-tile.w{grid-column:span 2}.ls-tile b{font-size:14px;font-weight:500;line-height:1.25}
.ls-tb{width:38px;height:38px;border-radius:12px;display:grid;place-items:center;flex:none}.ls-tb svg{width:22px;height:22px}
.ls-tb.p{color:var(--primary);background:color-mix(in srgb,var(--primary) 13%,transparent)}.ls-tb.t{color:var(--tertiary);background:color-mix(in srgb,var(--tertiary) 13%,transparent)}
.ls-tb.e{color:var(--error);background:color-mix(in srgb,var(--error) 13%,transparent)}.ls-tb.s{color:var(--secondary);background:color-mix(in srgb,var(--secondary) 13%,transparent)}
.ls-tile.conv{width:100%;margin-bottom:8px}.ls-tile.conv small{display:block;font-size:12px;color:var(--onSurfaceVariant)}
.ls-chips{display:flex;gap:8px;padding:0 12px 10px;overflow:hidden;flex:none}.ls-chips .chip svg{width:18px;height:18px}.ls-pick .row small+small{margin-top:1px}
.ls-shelf{padding:4px 16px 24px}
.ls-cover{position:relative;aspect-ratio:2/3;border-radius:8px;overflow:hidden;color:#fff;padding:9px 8px 8px 12px;display:flex;flex-direction:column;justify-content:space-between;box-shadow:inset 5px 0 #0003}
.ls-cover b{font:600 12.5px/15px Georgia,serif;display:-webkit-box;-webkit-line-clamp:5;-webkit-box-orient:vertical;overflow:hidden}.ls-cover small{font-size:9.5px;line-height:11px;opacity:.9}
.ls-badge{position:absolute;right:5px;bottom:5px;width:24px;height:22px;border-radius:8px;background:#000a;display:grid;place-items:center}
.ls-cont{display:flex;gap:14px;padding:12px;border-radius:20px;background:var(--surfaceContainer);margin-bottom:12px}.ls-cinfo{flex:1;min-width:0;display:flex;flex-direction:column}
.ls-cinfo>b{font-size:16px;font-weight:500;line-height:1.3}.ls-cinfo>small{font-size:14px;color:var(--onSurfaceVariant);line-height:1.4}.ls-where{margin-top:6px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.ls-bar{display:block;height:4px;border-radius:2px;background:var(--surfaceContainerHighest);margin:8px 0;overflow:hidden}.ls-bar>i{display:block;height:100%;background:var(--primary);border-radius:2px}
.ls-two{display:flex;gap:8px;margin-top:auto}.ls-two button{flex:1;min-width:0;height:44px;border-radius:99px;display:flex!important;align-items:center;justify-content:center;gap:5px;font-size:14px!important;font-weight:500;padding:0 6px!important}
.ls-two span{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.ls-fb{background:var(--primary)!important;color:var(--onPrimary)!important}.ls-ob{border:1px solid var(--outline)!important;color:var(--primary)!important}
.ls-fcs{display:flex;gap:8px;overflow:hidden;margin-bottom:16px}.ls-fc{flex:none;height:32px;padding:0 14px;border-radius:8px;border:1px solid var(--outlineVariant);display:flex;align-items:center;font-size:14px;font-weight:500;white-space:nowrap}
.ls-fc.on{background:var(--secondaryContainer);color:var(--onSecondaryContainer);border-color:transparent}
.ls-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:16px 10px}.ls-bt>b{display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden;font-size:14px;font-weight:500;line-height:1.3;margin-top:-2px}
.ls-bt .ls-bar{margin:6px 0}.ls-bt>small{font-size:12px;color:var(--onSurfaceVariant)}
.ls-rt{flex:1;min-width:0;padding:0 4px}.ls-rt>*{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.ls-rt b{font-size:16px;font-weight:500}.ls-rt small{font-size:12px;color:var(--onSurfaceVariant)}
.ls-paper{flex:1;min-height:0;overflow:hidden;background:var(--surfaceContainerLowest);color:var(--onSurface);padding:16px 22px;font:17px/1.6 Georgia,serif;hyphens:auto}
.ls-paper h2{font-size:1.35em;line-height:1.25;margin:0 0 .7em}.ls-paper p{margin:0 0 .7em}
.ls-said{background:color-mix(in srgb,var(--primary) 22%,transparent)}.ls-said em,.ls-lr em,.ls-pg em{font-style:normal;background:var(--primary);color:var(--surfaceContainerLowest)}
.ls-dock{background:var(--surfaceContainer);border-top:1px solid var(--outlineVariant);padding:6px 14px 24px;flex:none;display:flex;flex-direction:column;align-items:center}
.ls-seek{position:relative;width:100%;height:6px;border-radius:3px;background:var(--surfaceContainerHighest);margin:16px 0 14px}.ls-seek>i{display:block;height:100%;border-radius:3px;background:var(--primary)}
.ls-seek>b{position:absolute;top:50%;width:20px;height:20px;margin:-10px 0 0 -10px;border-radius:50%;background:var(--primary);box-shadow:0 0 0 2px var(--surfaceContainer)}
.ls-times{display:flex;justify-content:space-between;width:100%;font-size:12px;font-weight:500;color:var(--onSurfaceVariant)}
.ls-ctl{display:flex;align-items:center;justify-content:space-between;width:100%}
.ls-speed{min-width:60px;height:48px;color:var(--primary)!important;font-size:16px!important;font-weight:500;text-align:center!important}
.ls-skip{position:relative;width:52px;height:52px;display:grid!important;place-items:center}.ls-skip svg{width:32px;height:32px}.ls-skip b{position:absolute;font-size:10px;font-weight:700;padding-top:1px}
.ls-play{border-radius:50%;background:var(--primary)!important;color:var(--onPrimary)!important;display:grid!important;place-items:center;flex:none}
.ls-on{color:var(--primary)!important}
.ls-who{display:flex!important;align-items:center;gap:6px;height:48px;padding:0 12px!important;color:var(--onSurfaceVariant)!important;font-size:14px}
.ls-sv{display:flex;align-items:center;justify-content:center;gap:12px}.ls-sv b{min-width:104px;font-size:36px;font-weight:400;text-align:center}
.ls-sv button{width:56px;height:56px;border-radius:50%!important;background:var(--secondaryContainer)!important;color:var(--onSecondaryContainer)!important;display:grid!important;place-items:center}
.ls-sl{padding:4px 34px 0}.ls-tk{position:relative;height:28px}.ls-tk i{position:absolute;top:0;width:1.5px;height:4px;background:var(--outline)}.ls-tk .on{height:8px}.ls-tk span{position:absolute;top:9px;transform:translateX(-50%);font-size:12px;color:var(--onSurfaceVariant)}
.ls-chosen{display:flex;overflow-x:auto;scrollbar-width:none;gap:8px;padding:8px 24px 12px}.ls-chosen button{flex:none;min-width:56px;height:44px;padding:0 14px!important;border-radius:8px!important;border:1px solid var(--outlineVariant)!important;font-size:16px!important;font-weight:500;text-align:center!important}
.ls-chosen .on{background:var(--secondaryContainer)!important;color:var(--onSecondaryContainer)!important;border-color:transparent!important}
.ls-dark{background:#202124;color:#fff}.ls-page{padding:18px 20px;background:var(--surfaceContainerLowest);color:var(--onSurface)}
.ls-pg{display:block!important;width:100%;font-size:16px!important;line-height:1.55;padding:6px 0!important}.ls-pg.title{font-size:23px!important;font-weight:600;line-height:1.25}.ls-pg.item{padding-left:22px!important;position:relative}.ls-pg.item:before{content:"•";position:absolute;left:6px}
.ls-st{margin:4px 24px 8px;font-size:22px}
.ls-radio{display:flex!important;width:100%;align-items:center;gap:16px;min-height:56px;padding:6px 24px!important}.ls-radio>i{width:20px;height:20px;border-radius:50%;border:2px solid var(--onSurfaceVariant);flex:none;display:grid;place-items:center}
.ls-radio>i.on{border-color:var(--primary)}.ls-radio>i.on:after{content:"";width:10px;height:10px;border-radius:50%;background:var(--primary)}.ls-radio b{font-weight:400;font-size:16px;display:block}.ls-radio small{display:block;font-size:14px;color:var(--onSurfaceVariant)}
.dialog .ls-radio{padding:6px 0!important;min-height:52px;gap:8px}
.ls-read{padding:4px 12px 16px;display:flex;flex-direction:column;gap:4px}
.ls-lr{display:flex!important;flex:none;width:100%;border-radius:12px!important;min-height:44px}.ls-lr>i{width:4px;margin:10px 0;border-radius:2px;background:color-mix(in srgb,var(--primary) 35%,transparent);flex:none}
.ls-lr>span{flex:1;padding:10px 12px;font-size:16px;line-height:24px}.ls-lr small{display:block;font-size:14px;font-weight:500;color:var(--primary);margin-bottom:3px}
.ls-lr.on{background:color-mix(in srgb,var(--primary) 13%,transparent)!important}.ls-lr.on>i{background:var(--primary)}
.ls-pp{background:var(--surfaceContainer);border-radius:22px 22px 0 0;box-shadow:0 -2px 10px #0002;padding:2px 18px 24px;flex:none}.ls-pp .ls-seek{margin:16px 0 10px}
.ls-pc{display:flex;align-items:center;position:relative;min-height:58px}.ls-pt{font-size:14px;font-weight:500;color:var(--onSurfaceVariant);line-height:1.35;min-width:44px}
.ls-mid{position:absolute;left:50%;transform:translateX(-50%);display:flex;align-items:center;gap:8px}
.ls-pr{display:flex;align-items:center}.ls-pr>span{flex:1;text-align:center;font-size:14px;font-weight:500;color:var(--onSurfaceVariant)}.ls-pr>span.ls-link{color:var(--primary)}
.ls-sr{display:flex!important;width:100%;align-items:center;gap:18px;min-height:60px;padding:10px 24px!important}.ls-sr>svg{color:var(--primary)}.ls-sr b{display:block;font-size:16px;font-weight:500}.ls-sr small{display:block;font-size:14px;color:var(--onSurfaceVariant)}
.ls-busy{display:flex;flex-direction:column;gap:14px}.ls-busy b{font-size:16px;font-weight:500}.ls-busy .ls-bar{margin:0}.ls-busy small{font-size:14px;color:var(--onSurfaceVariant)}
.ls-android{flex:1;display:flex;flex-direction:column;min-height:0}
.ls-sys{display:flex;align-items:center;gap:16px;padding:12px 20px;color:var(--onSurfaceVariant);opacity:.6;font-size:15px}
.ls-name{display:flex;align-items:center;gap:10px;padding:12px 14px 30px;background:var(--surfaceContainerHigh);flex:none}.ls-name>span{flex:1;min-width:0;border-bottom:2px solid var(--primary);padding:8px 2px;font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
</style>`;

  const draw = (s, k) => STYLE + ({ tools: () => tools(s, k), pick: () => picker(s, k), shelf: () => shelf(s, k), reader: () => reader(s, k), panel: () => panel(s, k), save: () => saveAs(s, k) })[s.view]();

  // da Strumenti, già scorso fino ad «Ascolto»
  G.screen('listen', { start, act, draw });
})();
