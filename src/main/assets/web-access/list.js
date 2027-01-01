// I file della cartella, a griglia o a righe, e quelli scelti: col mouse, col dito e coi tasti.
import { $, t, el, icon, button, size, day, extensionOf, liked, menu, query } from './base.js'
import { here, go, again, inBin, takes, foot, hereName } from './files.js'
import { bar, itemMenu, emptyMenu, isCut, dragged, draggedTo } from './actions.js'
import { detail } from './detail.js'
import { look } from './look.js'

const list = $('list')
/** I file nell'ordine in cui si vedono. */
export let shown = []
let picked = new Set()
// da dove parte una scelta con Maiusc, e il file su cui si è coi tasti
let anchor = null
let cursor = null
let touch = false
let lines = new WeakMap()

export const how = { ...{ rows: false, by: 'name', down: false, first: true, detail: true, letters: true }, ...liked.get('look', {}) }
export function set(change) {
  if ('rows' in change && change.rows !== how.rows) lines = new WeakMap()
  Object.assign(how, change)
  liked.set('look', how)
  allow()
  refresh()
}
export const allow = () => $('main').classList.toggle('alone', !how.detail)

export const chosen = () => shown.filter(x => picked.has(x.at))

// ---------------------------------------------------------------- com'è fatto un file

const SHEETS = new Set(['xls', 'xlsx', 'xlsm', 'ods', 'csv', 'tsv'])
const BOOKS = new Set(['epub', 'mobi', 'azw3', 'fb2', 'cbz', 'cbr'])
/** Il colore e l'icona di un tipo. */
function lookOf(x) {
  const e = extensionOf(x.name)
  if (x.folder) return ['', 'Folder']
  if (e === 'pdf') return ['k-pdf', 'Document']
  if (SHEETS.has(e)) return ['k-sheet', 'Grid']
  if (BOOKS.has(e)) return ['k-zip', 'Document']
  return { archives: ['k-zip', 'Archive'], audio: ['k-sheet', 'Wave'], photos: ['', 'Photo'], videos: ['', 'Film'], documents: ['k-text', 'Document'], document: ['k-text', 'Document'] }[x.kind] ?? ['', 'File']
}
export const kindOf = x => x.folder ? t('folder') : x.kind === 'document' ? t('document') : extensionOf(x.name).toUpperCase() || t('file')

/** L'anteprima, o l'icona del tipo se non c'è o non si carica. */
export function face(x, large) {
  const [kind, sign] = lookOf(x)
  const f = el('div', { class: `face ${kind}`, 'aria-hidden': 'true' })
  const plain = () => f.replaceChildren(icon(sign), el('b', {}, x.folder || x.kind === 'document' ? '' : extensionOf(x.name).toUpperCase()))
  plain()
  if (!x.picture) return f
  const img = el('img', { loading: large ? null : 'lazy', alt: '', draggable: 'false', onerror: plain })
  img.src = query('/api/picture', { at: x.at, v: x.modified, large: large ? 1 : null })
  f.append(img)
  if (x.kind === 'videos') f.append(el('span', { class: 'play' }, icon('Play')))
  return f
}

const facts = x => inBin() ? x.from : [x.modified ? day(x.modified) : '', x.folder ? '' : size(x.size)].filter(Boolean).join(' · ')

function line(x) {
  const common = { class: `it ${how.rows ? '' : x.folder ? 'dir' : 'tile'}`, tabindex: -1, draggable: 'true' }
  let e
  if (how.rows) {
    e = el('div', { ...common, role: 'row' }, el('div', { role: 'gridcell', class: 'n' }, box(), face(x), el('span', { class: 'cut', title: x.name }, x.name)),
      el('div', { role: 'gridcell', class: 'dim num' }, x.modified ? day(x.modified) : ''), el('div', { role: 'gridcell', class: 'dim cut wide' }, inBin() ? x.from : kindOf(x)), el('div', { role: 'gridcell', class: 'dim num r' }, x.folder ? '' : size(x.size)))
  } else {
    e = el('div', { ...common, role: 'option', 'aria-label': [x.name, x.folder ? t('folder') : '', facts(x)].filter(Boolean).join(', ') }, box(), x.folder ? icon('Folder') : face(x),
      el('div', { class: 'cap' }, el('div', { class: 'cut', title: x.name }, x.name), el('small', { class: 'cut' }, facts(x))))
  }
  e.item = x
  if (x.folder && !inBin()) draggedTo(e, () => picked.has(x.at) && dragged() ? null : x.at)
  return e
}
const box = () => el('span', { class: 'box', 'aria-hidden': 'true' }, icon('Check'))

// ---------------------------------------------------------------- l'elenco

const collator = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' })
export const ORDERS = {
  name: ['name', (a, b) => collator.compare(a.name, b.name)], modified: ['modified', (a, b) => a.modified - b.modified],
  size: ['size', (a, b) => a.size - b.size], type: ['type', (a, b) => collator.compare(kindOf(a), kindOf(b))],
}
const ordered = all => [...all].sort((a, b) => (how.first ? b.folder - a.folder : 0) || ORDERS[how.by][1](a, b) * (how.down ? -1 : 1) || collator.compare(a.name, b.name))
export const order = by => set(how.by === by ? { down: !how.down } : { by, down: by === 'modified' || by === 'size' })

/** Si è aperta un'altra cartella; [focus] sono i file da scegliere. */
export function show(focus) {
  lines = new WeakMap()
  picked = new Set(focus ?? [])
  anchor = cursor = focus?.[0] ?? null
  refresh()
  list.scrollTop = 0
  if (focus?.length) reveal()
}

/** Ridisegna quello che c'è, senza perdere la scelta, il punto in cui si è né le miniature. */
export function refresh() {
  const focused = list.contains(document.activeElement)
  const at = list.scrollTop
  shown = ordered(here.items)
  const known = new Set(shown.map(x => x.at))
  picked = new Set([...picked].filter(at => known.has(at)))
  if (!known.has(cursor)) cursor = null
  if (!known.has(anchor)) anchor = null
  list.removeAttribute('role')
  list.removeAttribute('aria-multiselectable')
  if (here.state === 'work') list.replaceChildren(el('p', { class: 'dim', role: 'status' }, t('opening')), el('div', { class: 'tiles', 'aria-hidden': 'true' }, ...Array.from({ length: 10 }, () => el('div', { class: 'skeleton' }))))
  else if (here.state === 'failed') list.replaceChildren(nothing('Warning', here.why, null, button(t('retry'), () => again([]), { sign: 'Rotate', kind: 'main' })))
  else if (!shown.length) list.replaceChildren(here.q ? nothing('Search', t('none')) : inBin() ? nothing('Trash', t('bin_empty'), here.locked && t('bin_locked')) : nothing('Folder', t('empty'), takes() && t('hint')))
  else {
    list.setAttribute('role', how.rows ? 'grid' : 'listbox')
    list.setAttribute('aria-multiselectable', 'true')
    list.setAttribute('aria-label', hereName())
    for (const x of shown) if (!lines.has(x)) lines.set(x, line(x))
    const note = here.more ? t('more') : here.locked ? t('bin_locked') : null
    list.replaceChildren(...(how.rows ? rows() : tiles()), ...(note ? [el('p', { class: 'dim', role: 'note' }, note)] : []))
  }
  list.scrollTop = at
  mark()
  if (focused && !list.contains(document.activeElement)) lineOf(cursor)?.focus({ preventScroll: true })
}

const nothing = (sign, title, more, act) => el('div', { class: 'empty' }, icon(sign), el('h2', {}, title), more && el('p', { class: 'dim' }, more), act)

function tiles() {
  const group = (all, title, kind) => all.length ? el('div', { role: 'group', 'aria-label': title }, el('h3', { 'aria-hidden': 'true' }, title), el('div', { class: kind, role: 'presentation' }, ...all.map(x => lines.get(x)))) : ''
  // mescolate ai file, le cartelle sono riquadri come gli altri
  if (!how.first) return [el('div', { class: 'tiles', role: 'presentation' }, ...shown.map(x => lines.get(x)))]
  return [group(shown.filter(x => x.folder), t('folders'), 'dirs'), group(shown.filter(x => !x.folder), t('files'), 'tiles')]
}

function rows() {
  const head = (by, kind) => el('div', { role: 'columnheader', class: kind, 'aria-sort': how.by === by ? how.down ? 'descending' : 'ascending' : 'none' }, el('button', { type: 'button', onclick: () => order(by) }, t(by), how.by === by && icon(how.down ? 'Down' : 'Up')))
  return [el('div', { class: 'heads', role: 'row' }, head('name'), head('modified'), head('type', 'wide'), head('size', 'r')), el('div', { class: 'rows', role: 'rowgroup' }, ...shown.map(x => lines.get(x)))]
}

const lineOf = at => lines.get(shown.find(x => x.at === at) ?? {})
function reveal() {
  const e = lineOf(cursor)
  e?.focus({ preventScroll: true })
  e?.scrollIntoView({ block: 'nearest' })
}

/** Quello che dipende dalla scelta: i file accesi, la barra, la colonna a destra. */
let telling = 0
function mark(quick) {
  for (const x of shown) {
    const e = lines.get(x)
    if (!e) continue
    e.setAttribute('aria-selected', picked.has(x.at))
    e.tabIndex = x.at === (cursor ?? shown[0].at) ? 0 : -1
    e.classList.toggle('gone', isCut(x.at))
  }
  list.classList.toggle('many', picked.size > 1)
  if (quick) return
  bar()
  foot()
  // girando fra i file coi tasti non si chiede un'anteprima per ognuno
  clearTimeout(telling)
  telling = setTimeout(detail, 80)
}
export const marked = () => mark()

export function pick(x, { add, range } = {}) {
  if (range && anchor) {
    const [a, b] = [anchor, x.at].map(at => shown.findIndex(y => y.at === at)).sort((a, b) => a - b)
    if (!add) picked.clear()
    for (let i = a; i <= b; i++) picked.add(shown[i].at)
  } else {
    if (!add) picked = new Set([x.at])
    else if (!picked.delete(x.at)) picked.add(x.at)
    anchor = x.at
  }
  cursor = x.at
  mark()
}
export function pickAll() {
  picked = new Set(shown.map(x => x.at))
  mark()
}
export function pickNone() {
  picked.clear()
  mark()
}

export function open(x) {
  if (inBin()) return
  if (x.folder) go(x.at)
  else look(shown.filter(y => !y.folder), x)
}

// ---------------------------------------------------------------- mouse e dito

const itemAt = e => e.target.closest('.it')?.item

list.addEventListener('pointerdown', e => { touch = e.pointerType === 'touch' }, true)
list.addEventListener('click', e => {
  const x = itemAt(e)
  if (!x) {
    if (!banded && !e.target.closest('button')) pickNone()
    banded = false
    return
  }
  if (e.target.closest('.box')) pick(x, { add: true, range: e.shiftKey })
  else if (touch) inBin() ? pick(x, { add: true }) : open(x)
  else pick(x, { add: e.ctrlKey || e.metaKey, range: e.shiftKey })
  lineOf(cursor)?.focus({ preventScroll: true })
})
list.addEventListener('dblclick', e => {
  const x = itemAt(e)
  if (x && !touch && !e.target.closest('.box') && !e.ctrlKey && !e.shiftKey) open(x)
})
list.addEventListener('contextmenu', e => {
  if (e.target.closest('.heads')) return
  e.preventDefault()
  const x = itemAt(e)
  if (x && !picked.has(x.at)) pick(x)
  // dal tasto Menu della tastiera non c'è un punto
  const from = x && !e.clientX && !e.clientY ? lineOf(x.at) : { x: e.clientX, y: e.clientY }
  const items = x ? itemMenu() : emptyMenu()
  if (items.length) menu(from, items)
})

// tirando il mouse dal vuoto si sceglie quello che ci cade dentro
let banded = false
list.addEventListener('pointerdown', e => {
  banded = false
  if (e.button || touch || e.target.closest('.it, button') || !shown.length || e.offsetX > list.clientWidth) return
  const o = list.getBoundingClientRect()
  const place = m => [m.clientX - o.left, m.clientY - o.top + list.scrollTop]
  const [x0, y0] = place(e)
  const before = e.ctrlKey || e.metaKey ? new Set(picked) : new Set()
  let band = null
  let boxes = []
  const move = m => {
    const [x, y] = place(m)
    if (!band) {
      if (Math.hypot(x - x0, y - y0) < 5) return
      band = el('div', { class: 'band' })
      list.append(band)
      boxes = shown.map(x => {
        const r = lines.get(x).getBoundingClientRect()
        return [x.at, r.left - o.left, r.top - o.top + list.scrollTop, r.width, r.height]
      })
    }
    const [l, u, w, h] = [Math.min(x, x0), Math.min(y, y0), Math.abs(x - x0), Math.abs(y - y0)]
    Object.assign(band.style, { left: `${l}px`, top: `${u}px`, width: `${w}px`, height: `${h}px` })
    picked = new Set(before)
    for (const [at, bl, bu, bw, bh] of boxes) if (bl < l + w && bl + bw > l && bu < u + h && bu + bh > u) picked.add(at)
    mark(true)
    if (m.clientY > o.bottom - 24) list.scrollTop += 12
    if (m.clientY < o.top + 24) list.scrollTop -= 12
  }
  const end = () => {
    removeEventListener('pointermove', move)
    removeEventListener('pointerup', end)
    removeEventListener('pointercancel', end)
    if (!band) return
    band.remove()
    banded = true
    anchor = cursor = chosen()[0]?.at ?? null
    mark()
  }
  addEventListener('pointermove', move)
  addEventListener('pointerup', end)
  addEventListener('pointercancel', end)
})

// ---------------------------------------------------------------- tasti

/** Va al file vicino: [e] è una freccia, Inizio o Fine. */
export function step(e) {
  if (!shown.length) return false
  const i = shown.findIndex(x => x.at === cursor)
  let to = { ArrowLeft: i - 1, ArrowRight: i + 1, Home: 0, End: shown.length - 1 }[e.key]
  if (how.rows && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) return false
  if (i < 0) to = 0
  else if (e.key === 'ArrowUp' || e.key === 'ArrowDown') to = how.rows ? i + (e.key === 'ArrowUp' ? -1 : 1) : beyond(i, e.key === 'ArrowDown')
  const x = shown[Math.max(0, Math.min(shown.length - 1, to))]
  if (e.ctrlKey || e.metaKey) {
    cursor = x.at
    mark(true)
  } else pick(x, { range: e.shiftKey })
  reveal()
  return true
}
// il file della riga sopra o sotto, il più vicino in orizzontale
function beyond(i, down) {
  const from = lines.get(shown[i]).getBoundingClientRect()
  let best = i
  let row = null
  for (let k = i + (down ? 1 : -1); shown[k]; k += down ? 1 : -1) {
    const r = lines.get(shown[k]).getBoundingClientRect()
    if (Math.abs(r.top - from.top) < 4) continue
    if (row != null && Math.abs(r.top - row) >= 4) break
    row = r.top
    if (best === i || Math.abs(r.left - from.left) < Math.abs(lines.get(shown[best]).getBoundingClientRect().left - from.left)) best = k
  }
  return best
}
export const toggle = () => {
  const x = shown.find(x => x.at === cursor)
  if (x) pick(x, { add: true })
}
export const openChosen = () => {
  const x = shown.find(x => x.at === cursor && (picked.has(x.at) || !picked.size)) ?? chosen()[0]
  if (x) open(x)
}
export const inList = () => list.contains(document.activeElement)
