// Quello che si fa ai file: copiare, spostare, rinominare, eliminare, ripristinare, e annullare l'ultima cosa fatta.
import { $, my, t, el, button, icon, guard, long, post, read, query, say, menu, question, yes, download as save, when } from './base.js'
import { here, again, inBin, fixed, takes, topOf, way, TOPS, up } from './files.js'
import { chosen, marked, pickAll, pickNone, shown, how, set, order, ORDERS, openChosen } from './list.js'
import { pickFiles, pickFolder, bring } from './uploads.js'

// quello che si è copiato o tagliato, da incollare in un'altra cartella
let clip = null
export const isCut = at => !!clip?.cut && clip.ats.has(at)

const ats = () => chosen().map(x => x.at)
const named = all => all.slice(0, 5).map(x => x.name).join(', ') + (all.length > 5 ? ` … (${all.length})` : '')
const undoing = () => [t('undo_short'), acts.undo, 'Ctrl+Z']

/** Fa [path] e dice com'è andata; [told] è la frase con quanti. */
async function run(path, body, label, told) {
  const end = await long(path, body, label)
  const what = end.count ? t(told, end.count) : ''
  say([what, end.error].filter(Boolean).join('. '), { bad: !!end.error, act: end.undo ? undoing() : null })
  await again()
  return end
}

/** Porta [all] in [to]: fra i documenti e i file del telefono si può solo copiare. */
export const bringTo = guard(async (all, to, cut) => {
  const across = topOf(all[0]) !== topOf(to)
  if (across && cut) return say(t('only_copy'), { bad: true })
  // lasciati dove sono già: non c'è niente da fare
  if (cut && !here.q && to === here.at && all.every(at => shown.some(x => x.at === at))) return
  await run(cut ? '/api/move' : '/api/copy', { at: all, to }, t(cut ? 'move' : 'copy'), cut ? 'moved' : 'copied')
})

const only = f => guard(async () => usableNow(f) ? DO[f]() : null)
const DO = {
  copy: () => hold(false),
  cut: () => hold(true),
  async paste() {
    const { ats, cut } = clip
    if (cut) clip = null
    await bringTo([...ats], here.at, cut)
    marked()
  },
  move: () => carry(true),
  copyTo: () => carry(false),
  async trash() {
    await run('/api/trash', { at: ats() }, t('delete'), 'binned')
  },
  async restore() {
    // ogni parte ha il suo cestino
    for (const top of TOPS) {
      const all = ats().filter(at => topOf(at) === top)
      if (all.length) await run('/api/restore', { at: all }, t('restore'), 'restored')
    }
  },
  async undo() {
    const end = await long('/api/undo', {}, t('undo'))
    say(end.error ?? t('undone'), { bad: !!end.error })
    await again()
  },
  async download() {
    const all = chosen()
    if (all.length === 1 && !all[0].folder) return save(query('/api/file', { at: all[0].at, save: 1 }))
    const { ticket, skipped } = await post('/api/zip', { at: all.map(x => x.at) })
    if (skipped) say(t('skipped', skipped))
    save(query('/api/zip', { ticket }))
  },
  async rename() {
    const x = chosen()[0]
    const field = nameField(x.name)
    const answer = question(t('rename'), [field], t('rename'), () => post('/api/rename', { at: x.at, name: field.value }))
    const dot = x.folder || x.kind === 'document' ? -1 : x.name.lastIndexOf('.')
    field.focus()
    field.setSelectionRange(0, dot > 0 ? dot : x.name.length)
    if (!await answer) return
    await again()
    if (field.value !== x.name) say(field.value, { act: undoing() })
  },
  async newFolder() {
    const field = nameField('')
    let made = null
    const answer = question(t('new_folder'), [field], t('create'), async () => { made = await post('/api/folder', { at: here.at, name: field.value, free: false }) })
    field.focus()
    if (await answer) await again([made.at])
  },
}
/** Le azioni, per nome: fatte quando non si può non fanno niente. [usable] lo dice prima. */
export const acts = Object.fromEntries(Object.keys(DO).map(f => [f, only(f)]))
acts.usable = f => usableNow(f)

function usableNow(f) {
  if (!my.sign || here.state !== 'ready') return false
  if (f === 'undo') return true
  if (f === 'paste') return !!clip && takes()
  if (f === 'newFolder') return takes()
  const all = chosen()
  if (!all.length) return false
  if (inBin()) return f === 'restore'
  if (f === 'restore' || all.some(fixed)) return false
  return f !== 'rename' || all.length === 1
}

const nameField = value => el('input', { type: 'text', class: 'txt', 'aria-label': t('name'), maxlength: 200, autocomplete: 'off', spellcheck: 'false', required: true, value })

function hold(cut) {
  clip = { ats: new Set(ats()), cut, names: named(chosen()) }
  say(`${t(cut ? 'cut' : 'copy')}: ${clip.names}. ${t('carry')}`)
  marked()
}
/** I nomi vanno anche negli appunti del computer: così quello che c'era prima non si incolla per sbaglio. */
export function clipped(e, cut) {
  if (!usableNow('copy')) return
  hold(cut)
  e.clipboardData?.setData('text/plain', chosen().map(x => x.name).join('\n'))
  e.preventDefault()
}
export function pasted(e) {
  const files = [...(e.clipboardData?.files ?? [])]
  if (files.length && takes()) {
    e.preventDefault()
    return bring(files.map(file => ({ file, path: '' })))
  }
  if (usableNow('paste')) acts.paste()
}
export function forgetClip() {
  if (!clip) return false
  clip = null
  marked()
  return true
}
when('out', () => { clip = null })

/** Sposta o copia scegliendo la cartella d'arrivo. */
async function carry(cut) {
  const all = chosen()
  const own = new Set(all.map(x => x.at))
  const top = topOf(all[0].at)
  let to = null
  const trail = el('div', { class: 'row wrap' })
  const list = el('ul', { class: 'choices scroll' })
  const answer = question(t(cut ? 'move' : 'copy_to'), [el('p', { class: 'dim' }, named(all)), trail, list], t(cut ? 'move_here' : 'copy_here'))
  const go = yes()
  const look = guard(async (at, first) => {
    go.disabled = true
    const r = await read('/api/list', { at })
    if (!list.isConnected) return
    to = at
    // copiando si può andare anche nell'altra parte
    const tops = cut ? [top] : TOPS
    trail.replaceChildren(...tops.filter(x => x !== topOf(at)).map(x => button(t(x === 'docs' ? 'documents' : 'phone'), () => look(x), { kind: 'plain small', sign: x === 'docs' ? 'Document' : 'Phone' })), el('span', { class: 'row wrap' },
      ...[{ at: topOf(at), name: t(topOf(at) === 'docs' ? 'documents' : 'phone') }, ...r.trail].map((x, i) => button((i ? '› ' : '') + x.name, () => look(x.at), { kind: 'plain small' }))))
    // dentro quello che si sposta non si può andare
    const inside = r.items.filter(x => x.folder && !own.has(x.at))
    list.replaceChildren(...inside.map(x => el('li', {}, el('button', { type: 'button', class: 'line', onclick: () => look(x.at) }, icon('Folder'), el('span', { class: 'grow' }, x.name)))))
    if (!first) list.querySelector('button')?.focus()
    go.disabled = at === 'phone' && r.items.some(fixed)
  })
  look(here.q ? top : here.at, true)
  if (await answer && to) await bringTo([...own], to, cut)
}

// ---------------------------------------------------------------- trascinare dentro la pagina

let moving = null
/** I file che si stanno trascinando, se partono da qui. */
export const dragged = () => moving
const list = $('list')
list.addEventListener('dragstart', e => {
  const x = e.target.closest?.('.it')?.item
  if (!x) return
  if (inBin() || fixed(x)) return e.preventDefault()
  moving = chosen().includes(x) ? ats() : [x.at]
  e.dataTransfer.effectAllowed = 'copyMove'
  e.dataTransfer.setData('text/plain', x.name)
})
addEventListener('dragend', () => { moving = null })

/** Su [e] si possono lasciare i file trascinati: vanno in [at], che dice null se lì non si può. Con Ctrl si copiano. */
export function draggedTo(e, at) {
  const into = on => e.classList.toggle('into', on)
  e.addEventListener('dragover', m => {
    if (!moving || !at() || moving.includes(at())) return
    m.preventDefault()
    m.dataTransfer.dropEffect = copyOf(m, moving, at()) ? 'copy' : 'move'
    into(true)
  })
  e.addEventListener('dragleave', () => into(false))
  e.addEventListener('drop', m => {
    into(false)
    if (!moving || !at()) return
    m.preventDefault()
    m.stopPropagation()
    const all = moving
    moving = null
    bringTo(all, at(), !copyOf(m, all, at()))
  })
}
const copyOf = (m, all, to) => m.ctrlKey || topOf(all[0]) !== topOf(to)

// ---------------------------------------------------------------- la barra e i menu

/** La barra sopra i file: quello che si può fare qui o, con più file scelti, a loro. */
export function bar() {
  const box = $('bar')
  const all = chosen()
  const held = box.contains(document.activeElement) ? document.activeElement.dataset.act : null
  const act = (f, sign, label, more = {}) => {
    const b = button(label, () => acts[f](), { sign, ...more })
    b.dataset.act = f
    return b
  }
  box.className = all.length > 1 ? 'tools sel' : 'tools'
  box.setAttribute('role', 'toolbar')
  box.setAttribute('aria-label', all.length > 1 ? t('chosen', all.length) : t('folder'))
  if (all.length > 1) {
    box.replaceChildren(...[el('strong', {}, t('chosen', all.length)), el('span', { class: 'grow' }), acts.usable('restore') && act('restore', 'Restore', t('restore')), acts.usable('download') && act('download', 'Save', t('download'), { short: true }),
      acts.usable('copy') && act('copy', 'Copy', t('copy'), { key: 'Ctrl+C', short: true }), acts.usable('cut') && act('cut', 'Cut', t('cut'), { key: 'Ctrl+X', short: true }), acts.usable('move') && act('move', 'Move', t('move'), { short: true }),
      acts.usable('trash') && act('trash', 'Trash', t('delete'), { key: 'Delete', short: true }), button(t('clear'), pickNone, { sign: 'Close', bare: true, key: 'Esc' })].filter(Boolean))
  } else {
    const how1 = (rows, sign, label) => el('button', { type: 'button', role: 'radio', 'aria-checked': `${how.rows === rows}`, 'aria-label': label, title: label, onclick: () => set({ rows }) }, icon(sign))
    box.replaceChildren(...[takes() && button(t('upload'), pickFiles, { sign: 'Upload', kind: 'main', key: how.letters ? 'U' : null }), takes() && button(t('upload_folder'), pickFolder, { sign: 'Folder', short: true }), takes() && act('newFolder', 'NewFolder', t('new_folder'), { short: true }),
      acts.usable('paste') && act('paste', 'Copy', `${t('paste')} (${clip.ats.size})`, { key: 'Ctrl+V', on: true }), inBin() && act('restore', 'Restore', t('restore'), { off: !all.length }), el('span', { class: 'grow' }),
      button(`${t('sort')}: ${t(how.by)}`, sorting, { sign: 'Sort', kind: 'plain', short: true }), el('div', { class: 'seg', role: 'radiogroup', 'aria-label': `${t('tiles')}, ${t('list')}` }, how1(false, 'Grid', t('tiles')), how1(true, 'List', t('list'))),
      button(t('info'), () => set({ detail: !how.detail }), { sign: 'Panel', bare: true, key: how.letters ? 'I' : null, on: how.detail, kind: 'wide' })].filter(Boolean))
  }
  if (held) box.querySelector(`[data-act="${held}"]`)?.focus()
}

const sorting = e => menu(e.currentTarget, [...Object.keys(ORDERS).map(by => ({ label: t(by), on: how.by === by, small: how.by === by ? (how.down ? '↓' : '↑') : null, act: () => order(by) })), null, { label: t('folders_first'), on: how.first, act: () => set({ first: !how.first }) }])

const entry = (f, sign, label, more) => acts.usable(f) && { sign, label, act: acts[f], ...more }
export const itemMenu = () => [!inBin() && { sign: 'Open', label: t('open'), key: 'Enter', act: openChosen }, entry('download', 'Save', t('download')), entry('restore', 'Restore', t('restore')), acts.usable('copy') && null, entry('copy', 'Copy', t('copy'), { key: 'Ctrl+C' }), entry('cut', 'Cut', t('cut'), { key: 'Ctrl+X' }),
  entry('move', 'Move', t('move')), entry('copyTo', 'Copy', t('copy_to')), entry('rename', 'Edit', t('rename'), { key: 'F2' }), acts.usable('trash') && null, entry('trash', 'Trash', t('delete'), { key: 'Delete', bad: true })].filter(x => x !== false)
export const emptyMenu = () => [entry('paste', 'Copy', t('paste'), { key: 'Ctrl+V' }), entry('newFolder', 'NewFolder', t('new_folder')), takes() && { sign: 'Upload', label: t('upload'), act: pickFiles }, takes() && { sign: 'Folder', label: t('upload_folder'), act: pickFolder },
  shown.length > 0 && { sign: 'Check', label: t('select_all'), key: 'Ctrl+A', act: pickAll }, way().length > 1 && { sign: 'Up', label: t('up'), key: 'Alt+↑', act: up }, { sign: 'Undo', label: t('undo'), key: 'Ctrl+Z', act: acts.undo }].filter(x => x !== false)
