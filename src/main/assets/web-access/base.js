// Quello che serve a tutta la pagina: elementi, icone, richieste al telefono, domande e avvisi. Quello che arriva dal telefono (nomi, testi) si
// mette sempre come testo, mai come HTML.

export const $ = id => document.getElementById(id)

/** Chi è entrato: il segno che accompagna ogni modifica, e le parole della pagina. [out] lo mette door.js. */
export const my = { texts: {}, sign: null, out() {} }

/**
 * Le azioni che altri moduli aggiungono per certi file, come un editor: `{ icon, label, fits: file => bool, open: file => … }`. La prima che va bene
 * è il pulsante principale della colonna a destra, e sta anche fra i comandi di chi guarda il file. Senza nessuna non compare niente.
 */
export const tools = []

export const t = (name, ...args) => (my.texts[name] ?? name).replace(/%(\d)\$[sd]/g, (_, n) => args[n - 1])

/** Un elemento: gli attributi, `on…` per gli eventi, e dentro testo o altri elementi. */
export function el(tag, props = {}, ...inside) {
  const e = document.createElement(tag)
  for (const [k, v] of Object.entries(props)) {
    if (v == null || v === false) continue
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v)
    else e.setAttribute(k, v === true ? '' : v)
  }
  e.append(...inside.filter(x => x != null && x !== false))
  return e
}

// le icone dell'app: il disegno, e se è pieno invece che a tratto
const ICONS = {
  Back: ['M20 12H4m7-7-7 7 7 7'],
  Close: ['M6 6l12 12M6 18 18 6'],
  Add: ['M12 5v14M5 12h14'],
  Search: ['M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0Zm-2 5 6 6'],
  Edit: ['m4 15 12-12q1-1 2 0l3 3q1 1 0 2L9 20l-6 1zM14 5l5 5'],
  Check: ['m5 12 5 5L19 7'],
  Up: ['m6 15 6-6 6 6'],
  Down: ['m6 9 6 6 6-6'],
  Minus: ['M5 12h14'],
  Left: ['m15 6-6 6 6 6'],
  Right: ['m9 6 6 6-6 6'],
  Grid: ['M4 4h6v7H4zM14 4h6v7h-6zM4 14h6v6H4zM14 14h6v6h-6z'],
  Rotate: ['M20 4v5h-5M20 9a8.5 8.5 0 1 0 .5 5'],
  Info: ['M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 11v5M12 8v.1'],
  Copy: ['M9 8h9q1 0 1 1v11q0 1-1 1H9q-1 0-1-1V9q0-1 1-1zM5 16V4q0-1 1-1h9'],
  Cut: ['M9 6.5a3 3 0 1 1-6 0 3 3 0 1 1 6 0M9 17.5a3 3 0 1 1-6 0 3 3 0 1 1 6 0M8.5 8.2 20 18M8.5 15.8 20 6'],
  More: ['M12 4.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6M12 10.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6M12 16.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6', true],
  Save: ['M4 15v4q0 2 2 2h12q2 0 2-2v-4M12 3v13m-6-6 6 6 6-6'],
  Upload: ['M4 15v4q0 2 2 2h12q2 0 2-2v-4M12 16V3m-6 6 6-6 6 6'],
  Open: ['M4 19V6q0-2 2-2h4l2 3h7q2 0 2 2v1M4 19l3-8q.4-1 1.5-1H21q1.5 0 1 1.5l-2.3 6.5q-.5 1.5-2 1.5H5q-1 0-1-.5'],
  Document: ['M6 4q0-2 2-2h8l5 5v13q0 2-2 2H8q-2 0-2-2zM15 2v6h6M9.5 12h7M9.5 15.5h7M9.5 19h4'],
  File: ['M6 4q0-2 2-2h8l5 5v13q0 2-2 2H8q-2 0-2-2zM15 2v6h6'],
  Wave: ['M3 10v4m4-8v12m5-15v18m5-14v10m4-7v4'],
  Photo: ['M4 6h4l2-3h4l2 3h4q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V8q0-2 2-2M16 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0'],
  Gallery: ['M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2zM3 16l5-5 5 5 3-3 5 5M16.5 8.5h.1'],
  Trash: ['M4 7h16M10 11v6m4-6v6M6 7l1 13h10l1-13M9 7V4h6v3'],
  Unlock: ['M6 11h12q1 0 1 1v8q0 1-1 1H6q-1 0-1-1v-8q0-1 1-1zM8 11V7a4 4 0 0 1 7.5-2'],
  Lock: ['M6 11h12q1 0 1 1v8q0 1-1 1H6q-1 0-1-1v-8q0-1 1-1zM8 11V7a4 4 0 0 1 8 0v4'],
  Warning: ['M12 4 2.5 20h19zM12 10v4.5M12 17.3v.1'],
  Play: ['M8 4.5q0-1.3 1.2-.7l11 7q1.2.8 0 1.6l-11 7q-1.2.7-1.2-.7z', true],
  Pause: ['M7 4h2q1 0 1 1v14q0 1-1 1H7q-1 0-1-1V5q0-1 1-1zM15 4h2q1 0 1 1v14q0 1-1 1h-2q-1 0-1-1V5q0-1 1-1z', true],
  List: ['M9 6h11M9 12h11M9 18h11M4 6h.1M4 12h.1M4 18h.1'],
  Undo: ['M8 5 4 9l4 4M4 9h10a6 6 0 0 1 0 12h-3'],
  Redo: ['m16 5 4 4-4 4M20 9H10a6 6 0 0 0 0 12h3'],
  Phone: ['M8 2h8q2 0 2 2v16q0 2-2 2H8q-2 0-2-2V4q0-2 2-2zM11 18.5h2'],
  NewFolder: ['M3 7q0-2 2-2h4l2.5 3H19q2 0 2 2v8q0 2-2 2H5q-2 0-2-2zM12 11v6M9 14h6'],
  Folder: ['M3 7q0-2 2-2h4l2.5 3H19q2 0 2 2v8q0 2-2 2H5q-2 0-2-2z'],
  Film: ['M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2zM10 8.5v7l5.5-3.5z'],
  Music: ['M9 18a3 3 0 1 1-6 0 3 3 0 1 1 6 0V5l12-2v13M21 16a3 3 0 1 1-6 0 3 3 0 1 1 6 0'],
  Archive: ['M4 4h16v5H4zM5.5 9v9q0 2 2 2h9q2 0 2-2V9M10 13h4'],
  Star: ['m12 3 2.8 5.8 6.2.9-4.5 4.4 1.1 6.3-5.6-3-5.6 3 1.1-6.3L3 9.7l6.2-.9z'],
  Sort: ['M7 5v14m-3.5-3.5L7 19l3.5-3.5M13 6h8M13 12h6M13 18h4'],
  Move: ['M3 7q0-2 2-2h4l2.5 3H19q2 0 2 2v8q0 2-2 2H5q-2 0-2-2zM8 14h7.5m-3-3 3 3-3 3'],
  Eye: ['M2 12q4-7 10-7t10 7q-4 7-10 7T2 12zM15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0'],
  Restore: ['M4 4v5h5M4 9a8.5 8.5 0 1 1-.5 5M12 8v4.5l3 2'],
  Panel: ['M4 5h16v14H4zM15 5v14'],
  Leave: ['M12 3v9M7 6.5a8 8 0 1 0 10 0'],
  Words: ['M5 7V4h14v3M12 4v16M9 20h6'],
}
const SVG = 'http://www.w3.org/2000/svg'
export function icon(name, kind = '') {
  const [d, full] = ICONS[name] ?? ICONS.File
  const s = document.createElementNS(SVG, 'svg')
  s.setAttribute('viewBox', '0 0 24 24')
  s.setAttribute('class', `i ${full ? 'f ' : ''}${kind}`)
  s.setAttribute('aria-hidden', 'true')
  const p = document.createElementNS(SVG, 'path')
  p.setAttribute('d', d)
  s.append(p)
  return s
}

/** Come si chiama un tasto sulle tastiere di chi legge: `Ctrl+Delete` → «Ctrl+Canc». */
export const keys = combo => {
  const names = t('key_names').split('|')
  const arrows = { ArrowLeft: '←', ArrowRight: '→', ArrowUp: '↑', ArrowDown: '↓' }
  return combo === '+' ? combo : combo.split('+').map(k => names[['Ctrl', 'Shift', 'Delete', 'Enter', 'Space'].indexOf(k)] ?? arrows[k] ?? k).join('+')
}

/** Un pulsante. [bare]: solo l'icona, e il nome lo dice il suggerimento; [key]: il tasto che fa lo stesso; [short]: su uno schermo medio resta l'icona. */
export function button(label, click, { sign, kind = '', bare, key, off, on, short } = {}) {
  return el('button', { type: 'button', class: `b ${bare ? 'icon plain ' : ''}${on ? 'on ' : ''}${kind}`, title: key ? `${label} (${keys(key)})` : label, 'aria-label': bare || short ? label : null, 'aria-pressed': on == null ? null : `${!!on}`,
    disabled: off, onclick: click }, sign && icon(sign), !bare && el('span', { class: short ? 'short' : null }, label), key && !bare && el('kbd', { 'aria-hidden': 'true' }, keys(key)))
}

// ---------------------------------------------------------------- il telefono

/** Qualcosa che non è riuscito, con le parole da mostrare. [off]: il telefono non ha proprio risposto. */
export class Problem extends Error {}
export class Out extends Error {}

export async function call(path, options = {}) {
  let r
  try {
    r = await fetch(path, { cache: 'no-store', credentials: 'same-origin', ...options })
  } catch (e) {
    if (e.name === 'AbortError') throw e
    throw Object.assign(new Problem(t('off')), { off: true })
  }
  if (r.status === 401) {
    if (my.sign) my.out(t('ended'))
    throw new Out()
  }
  if (!r.ok) {
    const said = await r.json().catch(() => null)
    throw Object.assign(new Problem(said?.error ?? t('failed')), { status: r.status })
  }
  return r
}
export const query = (path, values) => path + '?' + new URLSearchParams(Object.entries(values).filter(([, v]) => v != null))
export const get = (path, values = {}) => call(query(path, values))
export const read = async (path, values) => (await get(path, values)).json()
export const send = (path, body = {}, options = {}) => call(path, {
  method: 'POST', body: JSON.stringify(body), headers: { 'Content-Type': 'application/json', ...(my.sign && { 'X-CasaDoc': my.sign }) }, ...options,
})
export const post = async (path, body) => (await send(path, body)).json()

/** Un'azione partita da un tocco: se va male lo dice, e basta. */
export const guard = work => async (...args) => {
  try {
    return await work(...args)
  } catch (e) {
    if (e instanceof Problem) say(e.message, { bad: true })
    else if (!(e instanceof Out) && e.name !== 'AbortError') throw e
  }
}

/** Un'operazione che dura: il telefono manda una riga ogni tanto, l'ultima dice com'è finita. Intanto si vede a che punto è, e si può smettere. */
export async function long(path, body, label) {
  const stop = new AbortController()
  const bar = el('progress', { max: 1, value: 0, 'aria-label': label })
  const shown = setTimeout(() => say(label, { inside: bar, act: [t('cancel'), () => stop.abort()], stay: true }), 400)
  try {
    const r = await send(path, body, { signal: stop.signal })
    const reader = r.body.getReader()
    const words = new TextDecoder()
    let rest = ''
    let end = null
    for (;;) {
      const piece = await reader.read().catch(e => {
        if (e.name === 'AbortError') throw e
        throw new Problem(t('off'))
      })
      if (piece.done) break
      rest += words.decode(piece.value, { stream: true })
      const lines = rest.split('\n')
      rest = lines.pop()
      for (const line of lines) {
        end = JSON.parse(line)
        if (end.total > 0) {
          bar.max = end.total
          bar.value = end.done
        }
      }
    }
    if (!end || !('count' in end)) throw new Problem(t('off'))
    return end
  } finally {
    clearTimeout(shown)
    if (bar.isConnected) hush()
  }
}

export const pause = ms => new Promise(done => setTimeout(done, ms))
export const letGo = (name, ...values) => { for (const f of [...(waiting.get(name) ?? [])]) f(...values) }
const waiting = new Map()
/** Chiama [f] ogni volta che un altro modulo dice [name]. */
export const when = (name, f) => waiting.set(name, [...(waiting.get(name) ?? []), f])

// ---------------------------------------------------------------- parole e misure

export function size(n) {
  const units = ['byte', 'kilobyte', 'megabyte', 'gigabyte', 'terabyte']
  let i = 0
  while (n >= 1000 && i < 4) {
    n /= 1000
    i++
  }
  return new Intl.NumberFormat(my.texts.lang, { style: 'unit', unit: units[i], maximumFractionDigits: n < 10 && i ? 1 : 0 }).format(n)
}
const days = {}
export const day = (ms, time) => (days[my.texts.lang + time] ??= new Intl.DateTimeFormat(my.texts.lang, { dateStyle: 'medium', timeStyle: time ? 'short' : undefined })).format(ms)
export const extensionOf = name => (/[^.]\.([^.]{1,5})$/.exec(name)?.[1] ?? '').toLowerCase()

/** Quello che si ricorda di come piace la pagina: niente che riguardi i file. */
export const liked = {
  get: (name, usual) => { try { return JSON.parse(localStorage.getItem(name)) ?? usual } catch { return usual } },
  set: (name, value) => { try { localStorage.setItem(name, JSON.stringify(value)) } catch { /* resta come sempre */ } },
}

/**
 * Quello che serve ricaricando la pagina, coi nomi dei file: sta nella memoria di questa scheda e non nella cronologia, che il browser conserva. Da
 * fuori non se ne scrive, e uscendo non ne resta niente.
 */
export const tab = {
  get(name) {
    try { return JSON.parse(sessionStorage.getItem(name)) } catch { return null }
  },
  set(name, value) {
    try { my.sign && value != null ? sessionStorage.setItem(name, JSON.stringify(value)) : sessionStorage.removeItem(name) } catch { /* ricaricando si ricomincia */ }
  },
  clear() {
    try { sessionStorage.clear() } catch { /* non c'era niente */ }
  },
}

export function download(href) {
  const a = el('a', { href, download: '' })
  document.body.append(a)
  a.click()
  a.remove()
}

// ---------------------------------------------------------------- avvisi, menu, domande

const toast = $('toast')
const list = $('menu')
let hiding = 0

// sopra una finestra aperta si vede e si tocca solo quello che è dentro di lei
const front = () => [...document.querySelectorAll('dialog[open]')].pop() ?? document.body
document.addEventListener('close', () => {
  shut()
  for (const x of [toast, list]) if (x.parentNode !== document.body) front().append(x)
}, true)

/** Un avviso in basso. [act]: `[nome, azione, tasto]`; [inside]: qualcosa in più da mostrare; [stay]: resta finché non lo si toglie. */
export function say(text, { act, inside, bad, stay } = {}) {
  const box = toast
  clearTimeout(hiding)
  box.className = bad ? 'bad' : ''
  box.setAttribute('role', bad ? 'alert' : 'status')
  box.replaceChildren(el('span', {}, text), ...[inside, act && button(act[0], () => {
    hush()
    act[1]()
  }, { key: act[2] })].filter(Boolean))
  if (box.parentNode !== front()) front().append(box)
  box.hidden = false
  // sopra i caricamenti, senza coprirli
  const ups = $('ups')
  box.style.bottom = ups.hidden || front() !== document.body ? '' : `${innerHeight - ups.getBoundingClientRect().top + 10}px`
  if (!stay) hiding = setTimeout(hush, act || bad ? 8000 : 4000)
}
export const hush = () => { toast.hidden = true }

/** Un menu vicino a [from], un elemento o un punto. Le voci: `{ sign, label, small, key, on, off, bad, act }`, o null per una riga. */
export function menu(from, items) {
  const box = list
  const again = !box.hidden && box.from === from
  shut()
  if (again) return
  box.from = from
  box.back = document.activeElement
  box.replaceChildren(...items.filter(x => x !== false).map(x => !x ? el('hr') : el('button', { type: 'button', role: x.on == null ? 'menuitem' : 'menuitemcheckbox', 'aria-checked': x.on == null ? null : `${!!x.on}`, disabled: x.off, class: x.bad ? 'bad' : null, onclick: () => {
    shut()
    x.act()
  } }, x.sign ? icon(x.sign) : el('span', { class: 'gap' }), el('span', { class: 'grow' }, x.label, x.small && el('small', {}, x.small)), x.key && el('kbd', { 'aria-hidden': 'true' }, keys(x.key)), x.on && icon('Check'))))
  front().append(box)
  box.hidden = false
  const r = from.getBoundingClientRect?.() ?? { left: from.x, right: from.x, top: from.y, bottom: from.y }
  const [w, h] = [box.offsetWidth, box.offsetHeight]
  box.style.left = `${Math.max(8, Math.min(r.left, innerWidth - w - 8))}px`
  box.style.top = `${r.bottom + 6 + h > innerHeight - 8 ? Math.max(8, r.top - h - 6) : r.bottom + 6}px`
  box.querySelector('button:not(:disabled)')?.focus()
}
export function shut(back) {
  const box = list
  if (box.hidden) return
  box.hidden = true
  if (back || box.contains(document.activeElement)) box.back?.focus?.()
}
addEventListener('pointerdown', e => {
  if (!list.hidden && !list.contains(e.target) && !(list.from.contains?.(e.target))) shut()
}, true)
addEventListener('keydown', e => {
  const box = list
  if (box.hidden) return
  const all = [...box.querySelectorAll('button:not(:disabled)')]
  const i = all.indexOf(document.activeElement)
  const to = { ArrowDown: (i + 1) % all.length, ArrowUp: (i + all.length - 1) % all.length, Home: 0, End: all.length - 1 }[e.key]
  if (to != null) all[to]?.focus()
  else if (e.key === 'Escape' || e.key === 'Tab') shut(true)
  else if (e.key === 'Enter' || e.key === ' ') return e.stopImmediatePropagation()
  e.preventDefault()
  e.stopImmediatePropagation()
}, true)

/**
 * Una finestra con una domanda; [work] parte da «sì» e se va male il motivo resta scritto lì. [others] sono altre risposte, `[nome, azione]`.
 * Dice se si è risposto sì.
 */
export function question(title, inside, yes, work = () => {}, { bad, no = t('cancel'), others = [] } = {}) {
  const d = $('ask')
  if (d.open) d.close()
  const status = el('p', { class: 't-bad', role: 'alert' })
  const go = el('button', { class: `b ${bad ? 'bad' : 'main'}` }, yes)
  let done = false
  const act = async work => {
    go.disabled = true
    try {
      await work()
      done = true
      d.close()
    } catch (e) {
      if (e instanceof Out || e.name === 'AbortError') return
      if (!(e instanceof Problem)) throw e
      status.textContent = e.message
    } finally {
      go.disabled = false
    }
  }
  for (const x of [toast, list]) if (d.contains(x)) document.body.append(x)
  d.replaceChildren(el('form', { onsubmit: e => {
    e.preventDefault()
    act(work)
  } }, el('h2', { id: 'asked' }, title), ...inside, status, el('div', { class: 'end' }, no && button(no, () => d.close()), ...others.map(([label, work]) => button(label, () => act(work))), go)))
  d.setAttribute('aria-labelledby', 'asked')
  return new Promise(answer => {
    d.onclose = () => {
      d.onclose = null
      answer(done)
    }
    d.showModal()
  })
}
export const yes = () => $('ask').querySelector('.end button:last-child')
