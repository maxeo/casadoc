// Il telaio degli editor: la barra in alto, le fasce, i tasti, la chiusura, il salvataggio. Che cosa c'è in mezzo lo dice la pagina, con [begin].
import { $, my, t, el, menu, question, say, hush, guard, when, shut, download, query, read, Problem, Out } from '/base.js'
import { start } from '/door.js'
import { Session, code } from './session.js'
import { icon, button } from './icons.js'
import { swap } from './controls.js'
import { shortcuts, asking } from './shortcuts.js'
import { opened } from './open.js'

/** Quello che è aperto. [folder]: dove far salire i file del computer; null se non si sa. */
export const edit = { session: null, state: null, folder: null }
/** Adesso non si può cambiare niente. */
export const locked = () => !edit.session?.id || !!edit.session.held || edit.session.lost

let page
let keep = null
let saving = null
let asked = false
let busy = false

/** Fa un comando, un passo intero: dà lo stato nuovo, o null. */
export const run = (name, values) => edit.session.run(name, values)
/** Lo stesso a metà di un gesto: si chiude con [run], o con `cancel` si lascia perdere. */
export const live = (name, values) => edit.session.live(name, values)
export const cancel = () => edit.session.drop()
/** Come [live], quando quello che si fa lo fa vedere la pagina. */
export const hold = () => edit.session.hold()
/** Fin dove va un valore di un comando: `{ from, to }`, per i cursori. */
export const limits = (name, field) => edit.session.limits.get(name).fields[field]

/**
 * Comincia la pagina di un editor:
 * - `kind`: `photo`, `video` o `audio`;
 * - `build(box)`: riempie la parte in mezzo, una volta, quando si è aperto;
 * - `draw(state)`: lo stato è cambiato;
 * - `picture(about, bytes)`, `sound(about, bytes)`: dal canale;
 * - `bar()`: i pulsanti fra Ripeti e il menu; `more()`: le voci del menu; `foot()`: che cosa dire in basso; `under(state)`: la riga sotto il nome;
 * - `save()`, `saveAs()`: facoltativi, per chi non si salva da solo, e uguali per chi fa sempre un file nuovo; `keys`: i tasti in più, come in shortcuts.js;
 * - `lock(on)`: i comandi si accendono o si spengono; `drop()`: con Esc si lascia perdere quello che si sta trascinando, `escape()`: il resto; veri se hanno fatto qualcosa.
 */
export function begin(what) {
  page = what
  const keys = [
    { key: 'Ctrl+Z', get name() { return t('undo_step') }, run: undo }, { key: ['Ctrl+Shift+Z', 'Ctrl+Y'], get name() { return t('redo') }, run: redo },
    ...(page.save ? [{ key: 'Ctrl+S', get name() { return t('save') }, run: () => page.save() }, ...(page.saveAs === page.save ? [] : [{ key: 'Ctrl+Shift+S', get name() { return t('save_as') }, run: () => page.saveAs() }])] : []),
    ...page.keys,
    { key: 'Escape', run: () => page.drop?.() || (edit.session.gesture ? void cancel() : page.escape?.() || false) },
    { key: '?', get name() { return t('keys') }, run: () => help(), free: true },
  ]
  const help = shortcuts(keys, { open: () => edit.session?.id && !asking() && !$('site').hidden, locked })
  page.help = help
  when('in', () => edit.session ? back() : enter())
  addEventListener('pagehide', e => {
    // ricaricando si ritrova la stessa sessione; se non si torna, il telefono la chiude e tiene la modifica
    if (edit.session?.id) edit.session.close(false, true).catch(() => {})
    if (e.persisted) keep = true
  })
  addEventListener('pageshow', e => e.persisted && keep && location.reload())
  addEventListener('beforeunload', e => { if (saving) e.preventDefault() })
  start()
}

// ---------------------------------------------------------------- aprire

async function enter() {
  const what = opened()
  if (!what) return location.replace('/')
  try {
    Object.assign(my.texts, await read('/api/edit/texts', { kind: page.kind }))
    if (!edit.session) edit.session = new Session(page.kind, heard)
    edit.folder = what.folder ?? null
    edit.name = what.name ?? ''
    wait(t('opening'))
    await open(what)
  } catch (e) {
    if (e instanceof Out) return
    if (!(e instanceof Problem)) throw e
    failed(e.message, () => enter())
  }
}

async function open(what) {
  const { at, draft, project } = what
  let o
  try {
    o = await edit.session.open(draft ? { draft } : project ? { project } : { at })
  } catch (e) {
    // la modifica a metà non c'è più: si riparte dal file
    if (!draft || !at || e.off || e instanceof Out) throw e
    o = await edit.session.open({ at })
  }
  while (o.unfinished) {
    const again = { draft: o.unfinished }
    let fresh = false
    const yes = await question(t('unfinished_title'), [el('p', {}, t('unfinished_text'))], t('resume'), undefined, { no: t('cancel'), others: [[t('discard'), () => { fresh = true }]] })
    if (!yes) return leave()
    o = await edit.session.open(fresh ? { at, fresh } : again)
  }
  if (o === 'held' && !edit.state) {
    wait('')
    // non si vede niente finché il comando non arriva: il telefono dà lo stato solo a chi ce l'ha
    swap($('editor'), el('div', { class: 'empty' }, icon('Phone'), el('h2', {}, edit.name)))
  }
}

const back = guard(async () => {
  if (await edit.session.again() === 'ready') say(t('edit_back'))
})

/** Mentre si apre, o se non si riesce. */
function wait(text) {
  head()
  swap($('editor'), el('div', { class: 'empty', role: 'status' }, el('p', { class: 'dim' }, text)))
}
function failed(text, retry) {
  edit.state = null
  head()
  swap($('editor'), el('div', { class: 'empty', role: 'alert' }, icon('Warning'), el('h2', {}, text), el('div', { class: 'row' }, button(t('close'), leave), retry && button(t('retry'), retry, { sign: 'Rotate', kind: 'main' }))))
}

// ---------------------------------------------------------------- quello che dice la sessione

const heard = {
  state(s) {
    const first = !edit.state
    edit.state = s
    opened({ draft: s.changed && s.draft ? s.draft : null, project: s.project.id ?? null })
    if (first) {
      $('editor').replaceChildren()
      page.build($('editor'))
      page.lock?.(locked())
    }
    head()
    foot()
    page.draw(s)
    if (first && s.lost?.length) lostThings(s.lost)
  },
  picture: (about, bytes) => edit.state && page.picture(about, bytes),
  sound: (about, bytes) => page.sound?.(about, bytes),
  held() {
    asked = false
    changed()
  },
  lost: changed,
  said: (text, bad) => say(text, { bad }),
  busy(on) {
    busy = on
    $('working').hidden = !on
  },
  asks: (n, name) => {
    let gave = false
    question(t('edit_asks_title', name), [el('p', {}, t('edit_asks_text', edit.state?.title ?? ''))], t('edit_give'), async () => {
      gave = true
      await edit.session.answer(n, true)
    }, { no: t('edit_keep') }).then(() => gave || edit.session.id && edit.session.answer(n, false).catch(() => {}))
  },
  over: text => failed(text, () => {
    edit.state = null
    open({ ...opened() }).catch(e => e instanceof Problem ? failed(e.message) : Promise.reject(e))
  }),
}

function changed() {
  banner()
  head()
  foot()
  // prima che si sia visto qualcosa non c'è niente da spegnere
  if (edit.state) page.lock?.(locked())
}

const lostThings = all => question(t('lost_title'), [...all.map(x => el('p', {}, `• ${t(`lost_${x.toLowerCase()}`)}`)), el('p', { class: 'dim' }, t('lost_copy'))], t('understood'), undefined, { no: null })

/** La fascia sotto la barra: il collegamento caduto, o chi ha il comando. */
function banner() {
  const s = edit.session
  const box = $('banner')
  box.hidden = !s.lost && !s.held
  if (box.hidden) return box.replaceChildren()
  box.className = s.lost ? 'banner bad' : 'banner'
  if (s.lost) return swap(box, icon('Warning'), el('span', { class: 'grow' }, el('strong', {}, t('off')), ' ', t('edit_safe')), button(t('retry'), () => s.retry(), { sign: 'Rotate', name: 'retry' }))
  const who = s.held.by === 'phone' ? t('edit_phone_has') : t('edit_browser_has', s.held.name ?? '')
  swap(box, icon('Phone'), el('span', { class: 'grow' }, el('strong', {}, asked ? t('edit_asked') : who), ' ', t(asked ? 'edit_asked_text' : 'edit_look_only')), button(t('edit_ask'), ask, { kind: 'main', off: asked, name: 'ask' }))
}

const ask = guard(async () => {
  asked = true
  banner()
  try {
    if (!await edit.session.claim()) say(t('edit_refused'))
    else say(t('edit_yours'))
  } finally {
    asked = false
    changed()
  }
})

// ---------------------------------------------------------------- la cornice

const undo = () => edit.state?.undo && edit.session.step('undo')
const redo = () => edit.state?.redo && edit.session.step('redo')

function head() {
  const s = edit.state
  const off = !s || locked()
  const title = s?.title || edit.name || 'CasaDoc'
  // il titolo della pagina resta «CasaDoc»: il browser lo conserva nella cronologia, e i nomi dei file no
  const under = !s ? '' : edit.session.lost ? t('edit_draft_safe') : page.under(s)
  swap($('bar'), button(t('close'), leave, { sign: 'Back', bare: true, name: 'close' }), el('div', { class: 'name' }, el('strong', { class: 'cut', title }, title), el('small', {}, under)),
    s && button(t('undo_step'), undo, { sign: 'Undo', bare: true, key: 'Ctrl+Z', off: off || !s.undo, name: 'undo' }), s && button(t('redo'), redo, { sign: 'Redo', bare: true, key: 'Ctrl+Shift+Z', off: off || !s.redo, name: 'redo' }), ...(s ? page.bar(off) : []),
    el('span', { class: 'grow' }), s && button(t('menu'), e => menu(e.currentTarget, [...page.more(off), null, { sign: 'Info', label: t('keys'), key: '?', act: page.help }]), { sign: 'More', bare: true, name: 'more' }),
    s && page.saveAs && page.saveAs !== page.save && button(t('save_as'), () => page.saveAs(), { off: off || !!saving, name: 'save-as', kind: 'wide' }), s && page.save && button(t(page.saveAs === page.save ? 'save_as' : 'save'), () => page.save(), { kind: 'main', key: 'Ctrl+S', off: off || !!saving, name: 'save' }))
}
/** La barra com'è adesso, se cambia qualcosa che la pagina ci mette. */
export const reheads = () => head()

export function foot() {
  const on = (edit.session?.id || edit.session?.held) && !edit.session.lost
  swap($('foot'), el('span', {}, el('i', { class: `dot ${on ? '' : 'off'}` }), t(on ? 'connected' : 'off_short')), ...(edit.state ? page.foot(edit.state) : []), el('span', { class: 'grow' }), el('span', { class: 'open' }, icon('Unlock'), el('span', { class: 'cut' }, t('insecure'))))
}

/** Torna ai file. Quello che si è cambiato resta da riprendere, a meno di buttarlo. */
const leave = guard(async () => {
  const s = edit.session
  let discard = false
  if (saving && !await question(t('leave_title'), [el('p', {}, t('edit_saving_leave'))], t('leave_anyway'))) return
  if (s?.id && page.save && edit.state?.changed && !await question(t('leave_title'), [el('p', {}, t('edit_leave_text'))], t('leave_anyway'), undefined, { others: [[t('edit_discard'), () => { discard = true }]] })) return
  saving?.abort()
  saving = null
  await s?.close(discard).catch(() => {})
  const files = opened()?.files
  opened(null)
  // la pagina dei file è quella di prima, nella sua cartella
  if (files && history.length > 1) history.back()
  else location.replace('/')
})

// ---------------------------------------------------------------- salvare

/** Salva come dice [how], e alla fine offre di scaricare il file. Se va male le modifiche ci sono ancora, e si può riprovare. */
export const save = guard(async how => {
  if (saving || locked()) return
  const { revision } = edit.state
  how = { ...how, once: how.once ?? code() }
  const stop = saving = new AbortController()
  const bar = el('progress', { max: 1, 'aria-label': t('saving') })
  say(t('saving'), { inside: bar, act: [t('cancel'), () => stop.abort()], stay: true })
  shut()
  head()
  try {
    const r = await edit.session.save(how, (done, total) => {
      bar.max = total
      bar.value = done
    }, stop.signal)
    // un file coi livelli nato da una foto del telefono va nei Documenti, e non accanto a lei
    const moved = r.at?.startsWith('docs:') && !edit.state?.at?.startsWith('docs:')
    const text = `${t(moved ? 'saved_documents' : 'photo_saved')}: ${r.name}`
    if (r.at) {
      say(text, { act: [t('download'), () => download(query('/api/file', { at: r.at, save: 1 }))], stay: true })
      setTimeout(() => $('toast').firstChild?.textContent === text && hush(), 20_000)
    } else say(text)
  } catch (e) {
    if (e.name === 'AbortError') return say(t('edit_save_stopped'))
    if (e instanceof Problem) return say(e.off ? t('edit_save_cut') : e.message, { bad: true, act: [t('retry'), () => save(e.off && edit.state?.revision === revision ? how : { ...how, once: null })], stay: true })
    throw e
  } finally {
    if (saving === stop) saving = null
    if (edit.state) head()
  }
})
