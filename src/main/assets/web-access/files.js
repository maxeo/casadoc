// La cartella aperta: dove si è, i posti a sinistra, il percorso, e quello che intanto cambia sul telefono.
import { $, my, t, el, icon, button, read, guard, pause, size, say, menu, letGo, when, question, post, tab, Problem } from './base.js'
import { show, refresh, chosen, allow } from './list.js'
import { draggedTo } from './actions.js'

/** La cartella aperta. [state]: `work` mentre si legge, `ready`, o `failed` col suo perché in [why]. */
export const here = { at: 'docs', q: null, items: [], trail: [], more: false, state: 'work', why: '', locked: false }
let spots = { docs: [], phone: [] }
/** Strumenti che non partono da un file, che altri moduli aggiungono fra i posti: `{ at, sign, name, open }`. */
export const extras = []
let turn = 0

// Le cartelle per cui si è passati. Nella cronologia va solo un numero a caso: i percorsi e quello che si è cercato stanno qui, e nella memoria della scheda.
const WAYS = 'ways'
const PASSED = 200
let ways = tab.get(WAYS) ?? {}
const numbered = (at, q) => {
  const n = Math.random().toString(36).slice(2)
  ways = Object.fromEntries([...Object.entries(ways).slice(1 - PASSED), [`w${n}`, { at, q }]])
  tab.set(WAYS, ways)
  return { way: `w${n}` }
}
/** La cartella di una pagina della cronologia; quelle che non si ricordano più sono la prima. */
export const wayOf = state => ways[state?.way] ?? { at: 'docs', q: null }

export const TOPS = ['docs', 'phone']
export const topOf = at => at.split(':')[0]
export const inBin = () => here.at === 'bin'
/** Una memoria del telefono, che non si sposta e non si rinomina. */
export const fixed = x => x.at.endsWith('/')
// in cima al telefono ci sono le memorie, se sono più d'una: lì dentro non si crea e non si sposta niente
const roots = () => here.at === 'phone' && here.items.some(fixed)
/** Qui si può mettere qualcosa. */
export const takes = () => my.sign && here.state === 'ready' && !here.q && !inBin() && !roots()
const nameOf = top => t({ docs: 'documents', phone: 'phone', bin: 'bin' }[top])
/** Da cima fin qui, `{ at, name }`. */
export const way = () => [{ at: topOf(here.at), name: nameOf(topOf(here.at)) }, ...here.trail]
export const hereName = () => here.q ? `${t('search')}: ${here.q}` : way().at(-1).name

const load = async (at, q, quiet) => {
  if (at !== 'bin') return read(q ? '/api/search' : '/api/list', { at, q, quiet: quiet && !q ? 1 : null })
  const all = await Promise.all(TOPS.map(at => read('/api/bin', { at }).catch(e => {
    if (e instanceof Problem && !e.off && at === 'phone') return { items: [], locked: false }
    throw e
  })))
  return { items: all.flatMap(b => b.items), locked: all.some(b => b.locked), trail: [], more: false }
}

/** Apre una cartella, o una ricerca. L'indirizzo della pagina non cambia: i nomi dei file non devono restare fra le pagine viste. */
export const go = guard(async (at, q = null, stay = false, focus = null) => {
  const mine = ++turn
  const moved = at !== here.at || q !== here.q
  const slow = setTimeout(() => {
    if (mine !== turn) return
    Object.assign(here, { at, q, items: [], trail: [], more: false, state: 'work' })
    draw()
  }, moved ? 250 : 5000)
  let r
  try {
    r = await load(at, q)
  } catch (e) {
    if (mine !== turn || !(e instanceof Problem)) return
    // una cartella che non c'è più: si torna in cima, dicendolo
    if (!e.off && (q || at.includes(':'))) {
      await go(topOf(at), null, stay)
      return say(e.message, { bad: true })
    }
    Object.assign(here, { at, q, items: [], trail: [], more: false, state: 'failed', why: e.message })
    return draw()
  } finally {
    clearTimeout(slow)
  }
  if (mine !== turn) return
  const was = ways[history.state?.way]
  if (!stay) history.pushState(numbered(at, q), '')
  else if (was?.at !== at || was.q !== q) history.replaceState(numbered(at, q), '')
  Object.assign(here, { locked: false }, r, { at, q, state: 'ready', why: '' })
  draw(focus)
})
/** Rilegge la cartella, lasciando la scelta e il punto in cui si è; [focus] sono i file su cui andare, se ci sono. */
export const again = async focus => {
  if (here.state !== 'ready' || focus) return go(here.at, here.q, true, focus ?? chosen().map(x => x.at))
  news.tell(true)
}

export function up() {
  if (here.q) return go(here.at)
  const all = way()
  if (all.length > 1) go(all.at(-2).at)
}

function draw(focus) {
  $('query').value = here.q ?? ''
  places()
  trail()
  show(focus)
}

// ---------------------------------------------------------------- posti e percorso

const readSpots = async () => {
  try {
    spots = await read('/api/spots')
    places()
  } catch { /* restano quelli di prima */ }
}

function groups() {
  const memories = spots.phone.filter(x => x.total > 0)
  const quick = [...spots.docs, ...spots.phone.filter(x => !(x.total > 0))]
  return [
    [null, [{ at: 'docs', name: nameOf('docs'), sign: 'Document' }, { at: 'phone', name: nameOf('phone'), sign: 'Phone' }, ...(memories.length > 1 ? memories.map(x => ({ ...x, sign: 'Folder', sub: true })) : [])]],
    [t('links'), quick.filter(x => !x.star).map(x => ({ ...x, sign: 'Folder' }))],
    [t('favorites'), quick.filter(x => x.star).map(x => ({ ...x, sign: 'Star' }))],
    [t('tools'), my.sign ? extras : []],
    ['', [{ at: 'bin', name: nameOf('bin'), sign: 'Trash' }]],
  ].filter(([, all]) => all.length)
}
// di una cartella dentro un posto si accende quel posto, il più vicino
const current = () => {
  const all = groups().flatMap(([, all]) => all.map(x => x.at))
  return here.q ? here.at : way().map(x => x.at).concat(here.at).reverse().find(at => all.includes(at))
}

function places() {
  const at = current()
  const focused = document.activeElement?.dataset?.spot
  $('places').replaceChildren(...groups().flatMap(([title, all]) => [title && el('h3', {}, title), title === '' && el('span', { class: 'gap' }), ...all.map(x => {
    const b = el('button', { type: 'button', class: x.sub ? 'sub' : null, 'data-spot': x.at, 'aria-current': x.at === at ? 'page' : null, title: x.name, onclick: () => x.open ? x.open() : go(x.at) }, icon(x.sign), el('span', { class: 'cut' }, x.name))
    if (x.at !== 'bin' && !x.open) draggedTo(b, () => x.at)
    return b
  })]).filter(Boolean), space())
  if (focused) $('places').querySelector(`[data-spot="${CSS.escape(focused)}"]`)?.focus()
}

function space() {
  const all = spots.phone.filter(x => x.total > 0)
  const m = all.find(x => here.at.startsWith(x.at)) ?? all[0]
  if (!m) return ''
  const words = t('free', size(m.free), size(m.total))
  return el('div', { class: 'space' }, el('progress', { max: m.total, value: m.total - m.free, 'aria-label': words }), all.length > 1 && el('span', {}, m.name), words)
}

/** I posti in un menu, quando la colonna non ci sta. */
const jump = e => menu(e.currentTarget, groups().flatMap(([title, all]) => [title != null && null, ...all.map(x => ({ sign: x.sign, label: x.name, on: x.at === current() || undefined, act: () => x.open ? x.open() : go(x.at) }))]).filter(x => x !== false))

function trail() {
  const all = here.q ? [...way().slice(0, 1), { name: hereName() }] : way()
  $('trail').replaceChildren(el('span', { class: 'narrow' }, button(t('places'), jump, { sign: 'List', bare: true })),
    button(t('up'), up, { sign: 'Up', bare: true, key: 'Alt+↑', off: all.length < 2 }),
    el('ol', { 'aria-label': t('path') }, ...all.map((x, i) => {
      const last = i === all.length - 1
      const b = el('button', { type: 'button', class: 'cut', title: x.name, 'aria-current': last ? 'page' : null, onclick: () => x.at && go(x.at) }, x.name)
      if (x.at && !last && x.at !== 'bin') draggedTo(b, () => x.at)
      return el('li', {}, b)
    })))
}

// ---------------------------------------------------------------- quello che cambia sul telefono

const asking = () => $('ask').open || $('look').open

/** Il telefono avvisa quando cambia qualcosa, e si rilegge la cartella aperta senza perdere la scelta né il punto in cui si è. */
export const news = {
  source: null, working: false, waiting: false, later: false,

  start() {
    if (!my.sign || document.hidden || this.source) return
    const s = this.source = new EventSource('/api/events')
    // anche appena collegati: intanto qualcosa può essere cambiato
    s.onopen = s.onmessage = () => {
      reached(true)
      this.tell()
    }
    s.onerror = () => {
      // caduto, si ricollega da solo; rifiutato, si riprova più tardi
      if (s.readyState === EventSource.CLOSED && this.source === s) this.source = null
      check()
    }
  },
  stop() {
    this.source?.close()
    this.source = null
  },
  async tell(now) {
    this.waiting = true
    if (this.working) return
    this.working = true
    try {
      while (this.waiting && my.sign) {
        this.waiting = false
        const from = performance.now()
        await this.read(now)
        // una cartella enorme non deve occupare il telefono di continuo
        await pause(Math.max(300, 4 * (performance.now() - from)))
      }
    } finally {
      this.working = false
    }
  },
  async read(now) {
    if (!my.sign || here.q || here.state !== 'ready') return
    // sotto una finestra aperta non si cambia niente: si guarda quando si chiude
    if (asking()) {
      this.later = true
      return
    }
    const mine = turn
    let r
    try {
      r = await load(here.at, null, !now)
    } catch (e) {
      // la cartella non c'è più
      if (e.status === 404 && mine === turn && !asking()) await go(here.at, null, true)
      return
    }
    if (mine !== turn || !my.sign) return
    if (asking()) {
      this.later = true
      return
    }
    // chi non è cambiato resta lo stesso, con la miniatura già caricata
    const old = new Map(here.items.map(x => [JSON.stringify(x), x]))
    const items = r.items.map(x => old.get(JSON.stringify(x)) ?? x)
    const moved = JSON.stringify(r.trail) !== JSON.stringify(here.trail)
    const same = items.length === here.items.length && items.every((x, i) => x === here.items[i]) && r.more === here.more
    Object.assign(here, r, { items })
    if (moved) trail()
    if (!same) {
      refresh()
      readSpots()
    }
  },
}
document.addEventListener('close', () => {
  if (!news.later || asking()) return
  news.later = false
  news.tell()
}, true)
document.addEventListener('visibilitychange', () => document.hidden ? news.stop() : news.start())

/** Il telefono risponde o no: lo dicono la fascia in alto e la barra in basso. */
let lost = false
export function reached(yes) {
  if (lost === !yes) return
  lost = !yes
  $('lost').hidden = yes
  if (lost) $('lost').replaceChildren(icon('Warning'), el('span', { class: 'grow' }, t('off'), ' ', el('span', { class: 'dim' }, `${t('uploads')}: ${t('resumes')}`)), button(t('retry'), check, { sign: 'Rotate' }))
  foot()
  if (!lost) {
    letGo('reached')
    if (here.state === 'failed') again()
  }
}
/** Si chiede al telefono se si è ancora dentro. */
async function check() {
  if (!my.sign) return
  try {
    const s = await read('/api/state')
    reached(true)
    news.start()
    if (my.sign && !s.inside) my.out(t('ended'))
  } catch (e) {
    if (e.off) reached(false)
  }
}
setInterval(() => document.hidden || check(), 15000)

/** La barra in basso. */
export function foot() {
  const all = chosen()
  $('foot').replaceChildren(el('span', {}, el('i', { class: lost ? 'dot off' : 'dot' }), el('span', { class: 'wide' }, lost ? t('off').split('.')[0] : t('connected'))), el('span', { class: 'open cut', title: t('insecure') }, icon('Unlock'), el('span', { class: 'cut' }, t('insecure'))), el('span', { class: 'grow' }),
    here.state === 'ready' && el('span', { class: 'num wide' }, t('items', here.items.length)), all.length ? el('span', { class: 'num' }, `${t('chosen', all.length)}${all.some(x => x.size) ? `, ${size(all.reduce((n, x) => n + x.size, 0))}` : ''}`) : '')
}

// ----------------------------------------------------------------

when('in', () => {
  $('query').placeholder = t('search')
  $('query').setAttribute('aria-label', t('search'))
  $('places').setAttribute('aria-label', t('places'))
  $('leave').replaceChildren(button(t('leave'), leave, { sign: 'Leave', kind: 'plain', short: true }))
  lost = false
  $('lost').hidden = true
  allow()
  tab.set(WAYS, ways)
  const { at, q } = wayOf(history.state)
  go(at, q, true)
  readSpots()
  news.start()
})
when('out', () => {
  turn++
  news.stop()
  Object.assign(here, { items: [], trail: [], state: 'work' })
  show()
})

const leave = guard(async () => {
  if (!await question(t('leave'), [], t('leave'), () => {
    letGo('leave')
    return post('/api/leave')
  })) return
  ways = {}
  history.replaceState(null, '')
  my.out(t('ended'))
})
$('find').onsubmit = e => {
  e.preventDefault()
  const q = $('query').value.trim()
  go(inBin() ? 'docs' : topOf(here.at), q || null)
}
$('query').addEventListener('search', () => {
  if (!$('query').value && here.q) go(here.at)
})
