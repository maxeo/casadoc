'use strict'
// La pagina di «Dal computer». Quello che arriva dal telefono (nomi, testi) si mette sempre come testo, mai come HTML.

const $ = id => document.getElementById(id)
let texts = {}
let sign = null
let here = null
let shown = []
let picked = new Set()
let last = -1
let doorRun = 0
let turn = 0
let lines = new WeakMap()

const t = (name, ...args) => (texts[name] ?? name).replace(/%(\d)\$[sd]/g, (_, n) => args[n - 1])

/** Un elemento: gli attributi, `on…` per gli eventi, e dentro testo o altri elementi. */
function el(tag, props = {}, ...inside) {
  const e = document.createElement(tag)
  for (const [k, v] of Object.entries(props)) {
    if (v == null || v === false) continue
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v)
    else e.setAttribute(k, v === true ? '' : v)
  }
  e.append(...inside.filter(x => x != null))
  return e
}
const button = (label, click, kind) => el('button', { type: 'button', class: kind, onclick: click }, label)

class Problem extends Error {}
class Out extends Error {}

async function call(path, options = {}) {
  let r
  try {
    r = await fetch(path, { cache: 'no-store', credentials: 'same-origin', ...options })
  } catch (e) {
    if (e.name === 'AbortError') throw e
    throw new Problem(t('off'))
  }
  if (r.status === 401) {
    if (sign) out(t('ended'))
    throw new Out()
  }
  if (!r.ok) {
    const said = await r.json().catch(() => null)
    throw Object.assign(new Problem(said?.error ?? t('failed')), { status: r.status })
  }
  return r
}
const get = (path, query = {}) => call(path + '?' + new URLSearchParams(query))
const send = (path, body = {}, options = {}) => call(path, {
  method: 'POST', body: JSON.stringify(body), headers: { 'Content-Type': 'application/json', ...(sign && { 'X-CasaDoc': sign }) }, ...options,
})
const post = async (path, body) => (await send(path, body)).json()

function note(text, bad) {
  const n = $('note')
  n.textContent = text ?? ''
  n.hidden = !text
  n.classList.toggle('bad', !!bad)
}
/** Un'azione partita da un tocco: se va male lo dice, e basta. */
const guard = work => async (...args) => {
  try {
    return await work(...args)
  } catch (e) {
    if (e instanceof Problem) note(e.message, true)
    else if (!(e instanceof Out) && e.name !== 'AbortError') throw e
  }
}

// ---------------------------------------------------------------- fuori

const pause = ms => new Promise(done => setTimeout(done, ms))
const visible = () => document.hidden ? new Promise(done => document.addEventListener('visibilitychange', done, { once: true })).then(visible) : null

function out(message) {
  sign = null
  news.stop()
  uploads.stop()
  for (const d of [$('view'), $('ask')]) if (d.open) d.close()
  $('items').replaceChildren()
  start(message)
}

async function start(message) {
  const run = ++doorRun
  let state
  try {
    state = await (await get('/api/state')).json()
  } catch (e) {
    door(run, null, e.message || message)
    return
  }
  if (run !== doorRun) return
  texts = state.texts
  document.documentElement.lang = texts.lang
  if (state.inside) enter(state.sign)
  else door(run, state, message)
}

function doorShow(...inside) {
  $('site').hidden = true
  $('door').hidden = false
  $('door').replaceChildren(el('img', { src: '/icon.svg', alt: '', width: 56, height: 56 }), ...inside)
}

const said = text => el('p', { role: 'status' }, text ?? '')

function door(run, state, message) {
  const retry = () => start()
  if (!state) return doorShow(el('h1', {}, 'CasaDoc'), said(message ?? ''), button(texts.retry ?? '↻', retry, 'main'))
  // la password è bloccata: resta il codice, se il telefono lo sa inquadrare
  if (state.shut && !state.scan) return doorShow(el('h1', {}, 'CasaDoc'), said(t('shut')), button(t('retry'), retry, 'main'))
  const inside = []
  const canvas = state.scan ? el('canvas', { role: 'img', 'aria-label': t('code') }) : null
  if (canvas) inside.push(el('h1', {}, t('scan')), canvas, el('p', { class: 'dim' }, t('scan_how')))
  else inside.push(el('h1', {}, 'CasaDoc'))
  const status = said(message ?? (state.shut ? t('shut') : ''))
  inside.push(status)
  let asked = false
  if (state.password && !state.shut) {
    const field = el('input', { type: 'password', id: 'password', maxlength: 100, autocomplete: 'current-password', required: true })
    const show = el('input', { type: 'checkbox', id: 'show', onchange: e => { field.type = e.target.checked ? 'text' : 'password' } })
    const go = el('button', { class: 'main' }, t('enter'))
    const form = el('form', { onsubmit: async e => {
      e.preventDefault()
      go.disabled = true
      try {
        const r = await post('/api/login', { password: field.value })
        if (r.sign) return enter(r.sign)
        if (r.shut) return start()
        status.textContent = t(r.slow ? 'slow' : 'wrong')
        field.select()
      } catch (e) {
        status.textContent = e.message
      } finally {
        go.disabled = false
      }
    } }, el('label', { for: 'password' }, t('password')), field, el('label', { class: 'row' }, show, t('show')), go)
    if (canvas) {
      form.hidden = true
      const open = button(t('use_password'), () => {
        open.remove()
        form.hidden = false
        field.focus()
      })
      inside.push(open)
    }
    inside.push(form)
  } else if (state.open) {
    const ask = button(t('ask'), async () => {
      ask.disabled = true
      try {
        const r = await post('/api/ask')
        if (r.number == null) {
          status.textContent = t('later')
          ask.disabled = false
          return
        }
        asked = true
        ask.replaceWith(el('p', { class: 'number' }, String(r.number)))
        status.textContent = t('asked', r.number)
      } catch (e) {
        status.textContent = e.message
        ask.disabled = false
      }
    }, 'main')
    inside.push(ask)
  } else if (!canvas) status.textContent = t('need_password')
  inside.push(el('p', { class: 'dim' }, t('insecure')))
  doorShow(...inside)
  if (canvas || state.open) knock(run, canvas, status, () => asked).catch(e => {
    if (run === doorRun) door(run, null, e.message)
  })
}

/** Finché si è fuori: un codice nuovo quando il vecchio scade, e ogni secondo si chiede se si è entrati. */
async function knock(run, canvas, status, asked) {
  while (run === doorRun) {
    await visible()
    const page = await post('/api/page')
    if (run !== doorRun) return
    if (canvas && page.code) draw(canvas, page.code)
    while (run === doorRun) {
      await pause(1000)
      if (run !== doorRun) return
      const r = await post('/api/claim')
      if (run !== doorRun) return
      if (r.sign) return enter(r.sign)
      if (r.refused) return start(t('refused'))
      // chi aveva chiesto e non ha avuto risposta ricomincia da capo
      if (r.gone && asked()) return start(t('later'))
      if (r.gone) break
    }
  }
}

function draw(canvas, rows) {
  const edge = 4
  canvas.width = rows[0].length + edge * 2
  canvas.height = rows.length + edge * 2
  const g = canvas.getContext('2d')
  g.fillStyle = '#fff'
  g.fillRect(0, 0, canvas.width, canvas.height)
  g.fillStyle = '#000'
  rows.forEach((row, y) => [...row].forEach((c, x) => { if (c === '1') g.fillRect(x + edge, y + edge, 1, 1) }))
}

// ---------------------------------------------------------------- dentro

const TOPS = ['docs', 'phone']
const topOf = at => at.split(':')[0]
const size = n => {
  const units = ['byte', 'kilobyte', 'megabyte', 'gigabyte', 'terabyte']
  let i = 0
  while (n >= 1000 && i < 4) {
    n /= 1000
    i++
  }
  return new Intl.NumberFormat(texts.lang, { style: 'unit', unit: units[i], maximumFractionDigits: n < 10 && i ? 1 : 0 }).format(n)
}
const day = ms => new Intl.DateTimeFormat(texts.lang, { dateStyle: 'medium' }).format(ms)

function enter(mark) {
  doorRun++
  sign = mark
  $('door').hidden = true
  $('door').replaceChildren()
  $('site').hidden = false
  $('parts').replaceChildren(...TOPS.map(top => el('button', { type: 'button', 'data-top': top, onclick: () => go(top) }, t(top === 'docs' ? 'documents' : 'phone'))))
  $('query').placeholder = t('search')
  $('query').setAttribute('aria-label', t('search'))
  $('leave').textContent = t('leave')
  $('drop').textContent = t('drop')
  $('files').setAttribute('aria-label', t('upload'))
  $('folder').setAttribute('aria-label', t('upload_folder'))
  go(history.state?.at ?? 'docs', history.state?.q, true)
  news.start()
  screenProof()
}

/** PROVA 1B: «Schermo dell'app», dove il telefono la offre. Il resto è in screen.js, che si dà solo a chi è entrato. */
async function screenProof() {
  const s = await (await get('/api/state')).json().catch(() => null)
  $('app-screen')?.remove()
  if (!s?.screen) return
  $('leave').before(el('button', { id: 'app-screen', type: 'button', onclick: guard(async () => (await import('/screen.js')).open({ sign, call, note })) }, "Schermo dell'app (prova)"))
}

/** Apre una cartella, o una ricerca. L'indirizzo della pagina non cambia: i nomi dei file non devono restare fra le pagine viste. */
const go = guard(async (at, q, stay) => {
  const mine = ++turn
  note()
  let r
  try {
    r = await (await (q ? get('/api/search', { at, q }) : get('/api/list', { at }))).json()
  } catch (e) {
    if (mine !== turn) return
    // una cartella che non c'è più: si torna in cima, dicendolo
    if (e instanceof Problem && (q || !TOPS.includes(at))) {
      await go(topOf(at), null, stay)
      note(e.message, true)
      return
    }
    if (e instanceof Problem) {
      here = { at, items: [], trail: [] }
      show()
    }
    throw e
  }
  if (mine !== turn) return
  if (!stay) history.pushState({ at, q }, '')
  else history.replaceState({ at, q }, '')
  here = { at, q, ...r }
  show()
})
const again = () => here && go(here.at, here.q, true)

// in cima al telefono ci sono le memorie, se sono più d'una: lì dentro non si crea e non si sposta niente
const roots = place => place.at === 'phone' && place.items.some(x => x.at.endsWith('/'))

function show() {
  shown = here.items
  picked = new Set()
  last = -1
  const top = topOf(here.at)
  for (const b of $('parts').children) b.dataset.top === top ? b.setAttribute('aria-current', 'page') : b.removeAttribute('aria-current')
  $('query').value = here.q ?? ''
  trail()
  const tiled = tiles()
  const tools = [button(t(tiled ? 'list' : 'tiles'), () => {
    localStorage.setItem('tiles', tiled ? '0' : '1')
    show()
  })]
  if (!here.q && !roots(here)) tools.unshift(button(t('upload'), () => $('files').click(), 'main'), button(t('upload_folder'), () => $('folder').click()), button(t('new_folder'), newFolder))
  $('tools').replaceChildren(...tools)
  $('items').classList.toggle('tiles', tiled)
  lines = new WeakMap()
  rows()
}

const tiles = () => localStorage.getItem('tiles') === '1'

function trail() {
  const top = topOf(here.at)
  const way = [{ at: top, name: t(top === 'docs' ? 'documents' : 'phone') }, ...here.trail]
  $('trail').replaceChildren(...way.map((x, i) => el('li', {}, el('button', { type: 'button', class: 'plain', 'aria-current': i === way.length - 1 && !here.q ? 'page' : null, onclick: () => go(x.at) }, x.name))))
}

/** Le righe di quello che c'è: chi non è cambiato tiene la sua, con la miniatura già caricata. */
function rows() {
  const focused = document.activeElement
  for (const x of shown) if (!lines.has(x)) lines.set(x, line(x, tiles()))
  $('items').replaceChildren(...shown.map(x => lines.get(x)))
  if (focused !== document.activeElement && focused?.isConnected) focused.focus({ preventScroll: true })
  $('empty').hidden = shown.length > 0 && !here.more
  $('empty').textContent = shown.length ? t('more') : t(here.q ? 'none' : 'empty')
  chosen()
}

function line(x, tiled) {
  const box = roots(here) ? el('span') : el('input', { type: 'checkbox', 'aria-label': `${t('select')}: ${x.name}`, onclick: e => pick(shown.indexOf(x), e.target.checked, e.shiftKey) })
  return el('li', {}, box, face(x, tiled), el('button', { type: 'button', class: 'open', onclick: () => open(x) }, x.name),
    el('span', { class: 'fact' }, x.folder ? '' : size(x.size)), el('span', { class: 'fact' }, x.modified ? day(x.modified) : ''))
}

function face(x, tiled) {
  const f = el('div', { class: 'face', 'aria-hidden': 'true', onclick: () => open(x) })
  const plain = () => {
    if (x.folder) {
      const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
      s.setAttribute('viewBox', '0 0 24 24')
      const p = document.createElementNS('http://www.w3.org/2000/svg', 'path')
      p.setAttribute('d', 'M4 5h5.5l2 2.5H20a1.5 1.5 0 0 1 1.5 1.5v9A1.5 1.5 0 0 1 20 19.5H4A1.5 1.5 0 0 1 2.5 18V6.5A1.5 1.5 0 0 1 4 5z')
      s.append(p)
      f.replaceChildren(s)
    } else f.textContent = x.kind === 'document' ? 'DOC' : (/\.([^.]{1,5})$/.exec(x.name)?.[1] ?? '').toUpperCase()
  }
  plain()
  if (x.picture) {
    const img = el('img', { loading: 'lazy', alt: '', onerror: plain })
    img.src = '/api/picture?' + new URLSearchParams({ at: x.at, v: x.modified })
    f.replaceChildren(img)
  }
  return f
}

function pick(i, on, many) {
  const [a, b] = many && last >= 0 ? [Math.min(i, last), Math.max(i, last)] : [i, i]
  for (let k = a; k <= b; k++) on ? picked.add(k) : picked.delete(k)
  last = i
  chosen()
}

const sources = () => [...picked].sort((a, b) => a - b).map(i => shown[i])

function chosen() {
  ;[...$('items').children].forEach((li, i) => {
    li.classList.toggle('on', picked.has(i))
    const box = li.querySelector('input')
    if (box) box.checked = picked.has(i)
  })
  $('chosen').hidden = !picked.size
  if (!picked.size) return $('chosen').replaceChildren()
  $('chosen').replaceChildren(el('span', {}, t('chosen', picked.size)), ...[
    picked.size < shown.length && button(t('select_all'), () => {
      shown.forEach((_, i) => picked.add(i))
      chosen()
    }),
    button(t('download'), download),
    picked.size === 1 && button(t('rename'), rename),
    button(t('move'), () => carry(true)), button(t('copy'), () => carry(false)),
    button(t('delete'), trash, 'danger'),
    button(t('clear'), () => {
      picked.clear()
      chosen()
    }, 'plain'),
  ].filter(Boolean))
}

function open(x) {
  if (x.folder) go(x.at)
  else view(x)
}

// ---------------------------------------------------------------- quello che cambia sul telefono

const asking = () => $('ask').open || $('view').open

/** Il telefono avvisa quando cambia qualcosa, e si rilegge la cartella aperta senza perdere la selezione né il punto in cui si è. */
const news = {
  source: null, working: false, waiting: false, later: false,

  start() {
    if (!sign || document.hidden || this.source) return
    const s = this.source = new EventSource('/api/events')
    // anche appena collegati: intanto qualcosa può essere cambiato
    s.onopen = s.onmessage = () => this.tell()
    s.onerror = () => {
      // caduto, si ricollega da solo; rifiutato, si riprova più tardi
      if (s.readyState === EventSource.CLOSED && this.source === s) this.source = null
    }
  },
  stop() {
    this.source?.close()
    this.source = null
  },
  async tell() {
    this.waiting = true
    if (this.working) return
    this.working = true
    try {
      while (this.waiting && sign) {
        this.waiting = false
        const from = performance.now()
        await this.read()
        // una cartella enorme non deve occupare il telefono di continuo
        await pause(Math.max(300, 4 * (performance.now() - from)))
      }
    } finally {
      this.working = false
    }
  },
  async read() {
    if (!sign || !here || here.q) return
    // sotto una finestra aperta non si cambia niente: si guarda quando si chiude
    if (asking()) {
      this.later = true
      return
    }
    const mine = turn
    let r
    try {
      r = await (await get('/api/list', { at: here.at, quiet: 1 })).json()
    } catch (e) {
      // la cartella non c'è più
      if (e.status === 404 && mine === turn && !asking()) await again()
      return
    }
    if (mine !== turn || !sign) return
    if (asking()) {
      this.later = true
      return
    }
    const old = new Map(here.items.map(x => [JSON.stringify(x), x]))
    const items = r.items.map(x => old.get(JSON.stringify(x)) ?? x)
    const moved = JSON.stringify(r.trail) !== JSON.stringify(here.trail)
    if (!moved && r.more === here.more && items.length === shown.length && items.every((x, i) => x === shown[i])) return
    const chosenBefore = new Set(sources().map(x => x.at))
    const anchor = shown[last]?.at
    here = { ...here, ...r, items }
    shown = items
    picked = new Set(items.flatMap((x, i) => chosenBefore.has(x.at) ? [i] : []))
    last = items.findIndex(x => x.at === anchor)
    if (moved) trail()
    rows()
  },
}
for (const d of [$('view'), $('ask')]) d.addEventListener('close', () => {
  if (!news.later) return
  news.later = false
  news.tell()
})
document.addEventListener('visibilitychange', () => document.hidden ? news.stop() : news.start())

// ---------------------------------------------------------------- azioni

const fileOf = (x, save) => '/api/file?' + new URLSearchParams(save ? { at: x.at, save: 1 } : { at: x.at })

function fetchFile(href) {
  const a = el('a', { href, download: '' })
  document.body.append(a)
  a.click()
  a.remove()
}

const download = guard(async () => {
  const all = sources()
  if (all.length === 1 && !all[0].folder) return fetchFile(fileOf(all[0], true))
  const { ticket, skipped } = await post('/api/zip', { at: all.map(x => x.at) })
  if (skipped) note(t('skipped', skipped))
  fetchFile('/api/zip?' + new URLSearchParams({ ticket }))
})

/** Una finestra con una domanda; [work] parte da «sì», e se va male il motivo resta scritto lì. */
function question(title, inside, yes, work, danger) {
  const status = el('p', { class: 'bad', role: 'alert' })
  const go = el('button', { class: danger ? 'danger' : 'main' }, yes)
  const stop = new AbortController()
  let tried = false
  const form = el('form', { onsubmit: async e => {
    e.preventDefault()
    go.disabled = true
    tried = true
    try {
      await work(stop.signal, status)
      $('ask').close()
    } catch (e) {
      if (e instanceof Out || e.name === 'AbortError') return
      if (!(e instanceof Problem)) throw e
      status.textContent = e.message
    } finally {
      go.disabled = false
    }
  } }, el('h2', {}, title), ...inside, status, el('div', { class: 'row' }, button(t('cancel'), () => $('ask').close()), go))
  $('ask').replaceChildren(form)
  $('ask').onclose = () => {
    stop.abort()
    if (sign && tried) again()
  }
  $('ask').showModal()
  return go
}

function newFolder() {
  const at = here.at
  const field = el('input', { type: 'text', 'aria-label': t('name'), maxlength: 200, autocomplete: 'off', required: true })
  question(t('new_folder'), [field], t('create'), () => post('/api/folder', { at, name: field.value, free: false }))
  field.focus()
}

function rename() {
  const x = sources()[0]
  const field = el('input', { type: 'text', 'aria-label': t('name'), maxlength: 200, autocomplete: 'off', required: true, value: x.name })
  question(t('rename'), [field], t('rename'), () => post('/api/rename', { at: x.at, name: field.value }))
  field.focus()
  const dot = x.folder || x.kind === 'document' ? -1 : x.name.lastIndexOf('.')
  field.setSelectionRange(0, dot > 0 ? dot : x.name.length)
}

const named = all => all.slice(0, 5).map(x => x.name).join(', ') + (all.length > 5 ? ` … (${all.length})` : '')

function trash() {
  const all = sources()
  const bar = el('progress', { max: 1, value: 0, hidden: true })
  question(t('delete'), [el('p', {}, t('trash', named(all))), bar], t('delete'), signal => long('/api/trash', { at: all.map(x => x.at) }, bar, signal), true)
}

/** Sposta o copia: si sceglie la cartella dentro la stessa parte. */
function carry(move) {
  const all = sources()
  const chosen = new Set(all.map(x => x.at))
  let to = null
  const way = el('div', { class: 'row way' })
  const list = el('ul')
  const bar = el('progress', { max: 1, value: 0, hidden: true })
  const go = question(t(move ? 'move' : 'copy'), [el('p', { class: 'dim' }, named(all)), way, list, bar], t(move ? 'move_here' : 'copy_here'),
    signal => long(move ? '/api/move' : '/api/copy', { at: all.map(x => x.at), to }, bar, signal))
  const look = guard(async at => {
    go.disabled = true
    const r = { at, ...await (await get('/api/list', { at })).json() }
    to = at
    const top = topOf(at)
    way.replaceChildren(...[{ at: top, name: t(top === 'docs' ? 'documents' : 'phone') }, ...r.trail].map(x => button(x.name, () => look(x.at), 'plain')))
    // dentro quello che si sposta non si può andare
    list.replaceChildren(...r.items.filter(x => x.folder && !chosen.has(x.at)).map(x => el('li', {}, button(x.name, () => look(x.at)))))
    go.disabled = roots(r)
  })
  look(here.q ? topOf(here.at) : here.at)
}

/** Un'operazione che dura: il telefono manda una riga ogni tanto, l'ultima dice com'è finita. */
async function long(path, body, bar, signal) {
  const r = await send(path, body, { signal })
  bar.hidden = false
  const reader = r.body.getReader()
  const words = new TextDecoder()
  let rest = ''
  let end = null
  for (;;) {
    let piece
    try {
      piece = await reader.read()
    } catch (e) {
      if (e.name === 'AbortError') throw e
      throw new Problem(t('off'))
    }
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
  if (end.error) throw new Problem(end.error)
}

// ---------------------------------------------------------------- guardare

function view(x) {
  const all = shown.filter(y => !y.folder)
  const d = $('view')
  const top = el('div', { class: 'top' })
  const stage = el('div', { class: 'stage' })
  let i = all.indexOf(x)
  let run = 0
  const quiet = () => {
    // un video tolto dalla pagina continuerebbe a scaricare
    for (const m of stage.querySelectorAll('video, audio')) {
      m.pause()
      m.removeAttribute('src')
      m.load()
    }
    stage.replaceChildren()
  }
  const step = n => {
    if (i + n < 0 || i + n >= all.length) return
    i += n
    put()
  }
  const cannot = () => stage.replaceChildren(el('p', {}, t('cannot_show')))
  const put = async () => {
    const mine = ++run
    const x = all[i]
    quiet()
    const back = button(t('previous'), () => step(-1))
    const ahead = button(t('next'), () => step(1))
    back.disabled = i === 0
    ahead.disabled = i === all.length - 1
    top.replaceChildren(el('h2', {}, x.name), back, ahead, button(t('download'), () => fetchFile(fileOf(x, true)), 'main'), button(t('close'), () => d.close()))
    if (x.view === 'image') stage.append(el('img', { alt: x.name, src: fileOf(x), onerror: cannot }))
    else if (x.view === 'picture') stage.append(el('img', { alt: x.name, src: '/api/picture?' + new URLSearchParams({ at: x.at, large: 1 }), onerror: cannot }))
    else if (x.view === 'video' || x.view === 'audio') stage.append(el(x.view, { controls: true, autoplay: true, preload: 'metadata', src: fileOf(x), onerror: cannot }))
    else if (x.view === 'pdf') stage.append(el('iframe', { title: x.name, src: fileOf(x) }))
    else if (x.view === 'text') {
      try {
        const r = await get('/api/text', { at: x.at })
        const body = await r.text()
        if (mine !== run) return
        stage.append(el('pre', { tabindex: 0 }, body, r.headers.get('X-Cut') === '1' ? `\n\n— ${t('cut')}` : null))
      } catch (e) {
        if (mine === run && e instanceof Problem) stage.append(el('p', { class: 'bad' }, e.message))
      }
    } else cannot()
  }
  d.replaceChildren(top, stage)
  d.onkeydown = e => {
    // dentro un video le frecce vanno avanti e indietro nel tempo, in un testo lo scorrono
    if (e.target.closest('video, audio, pre')) return
    if (e.key === 'ArrowLeft') step(-1)
    if (e.key === 'ArrowRight') step(1)
  }
  d.onclose = () => {
    run++
    quiet()
  }
  d.showModal()
  put()
}

// ---------------------------------------------------------------- caricare

const uploads = {
  waiting: [], running: null, done: 0, bytes: 0, total: 0, failed: [], seen: new Set(),

  /** [pieces] sono `{ file, at }`, con le cartelle già fatte sul telefono. */
  add(pieces) {
    if (!pieces.length) return
    if (!this.running) Object.assign(this, { done: 0, bytes: 0, total: 0, failed: [] })
    for (const p of pieces) this.total += p.file.size
    this.waiting.push(...pieces)
    if (!this.running) this.next()
  },
  next() {
    const p = this.waiting.shift()
    this.running = p ?? null
    if (!p) {
      this.show()
      return again()
    }
    const x = p.xhr = new XMLHttpRequest()
    x.open('POST', '/api/upload?' + new URLSearchParams({ at: p.at, name: p.file.name, modified: p.file.lastModified }))
    x.setRequestHeader('Content-Type', 'application/octet-stream')
    x.setRequestHeader('X-CasaDoc', sign)
    let sent = 0
    x.upload.onprogress = e => {
      this.bytes += e.loaded - sent
      sent = e.loaded
      this.show()
    }
    x.onloadend = () => {
      if (this.running !== p) return
      if (x.status === 401) return out(t('ended'))
      this.bytes += p.file.size - sent
      if (x.status === 200) this.done++
      else {
        let why = t(x.status ? 'failed' : 'off')
        try {
          why = JSON.parse(x.responseText).error ?? why
        } catch { /* non ha detto perché */ }
        this.failed.push(`${p.file.name}: ${why}`)
      }
      this.next()
    }
    x.send(p.file)
    this.show()
  },
  stop() {
    const p = this.running
    this.waiting = []
    this.running = null
    p?.xhr.abort()
    $('queue').hidden = true
  },
  show() {
    const q = $('queue')
    q.hidden = false
    const now = this.running
    const inside = [el('strong', {}, now ? now.file.name : t('uploaded', this.done))]
    if (now) inside.push(el('progress', { max: Math.max(1, this.total), value: this.bytes, 'aria-label': t('upload') }), el('span', { class: 'dim' }, t('position', size(Math.min(this.bytes, this.total)), size(this.total))))
    if (this.failed.length) inside.push(el('span', { class: 'bad' }, t('not_done', this.failed.length)), el('span', { class: 'dim' }, this.failed.slice(0, 4).join('\n')))
    inside.push(el('div', { class: 'row' }, now ? button(t('cancel'), () => {
      this.stop()
      again()
    }) : button(t('close'), () => { q.hidden = true })))
    // il pulsante non deve perdere il fuoco a ogni passo
    const focused = q.contains(document.activeElement)
    q.replaceChildren(...inside)
    if (focused) q.querySelector('button').focus()
    if (!now) $('live').textContent = t('uploaded', this.done) + (this.failed.length ? `. ${t('not_done', this.failed.length)}` : '')
  },
}

/** [found] sono `{ file, path }`, con [path] le cartelle da rifare; [folders] quelle da fare anche se sono vuote. */
const upload = guard(async (found, folders = []) => {
  if (!found.length && !folders.length) return
  const at = here.at
  note()
  await post('/api/room', { at, size: found.reduce((n, x) => n + x.file.size, 0) })
  const made = new Map([['', at]])
  const make = async path => {
    if (made.has(path)) return made.get(path)
    const cut = path.lastIndexOf('/')
    const parent = await make(path.slice(0, Math.max(0, cut)))
    // quella in cima prende un nome libero; quelle dentro sono in una cartella appena fatta
    const r = await post('/api/folder', { at: parent, name: path.slice(cut + 1), free: true })
    made.set(path, r.at)
    return r.at
  }
  const pieces = []
  try {
    for (const f of folders) await make(f)
    for (const x of found) pieces.push({ file: x.file, at: await make(x.path) })
  } finally {
    if (sign) pieces.length ? uploads.add(pieces) : again()
  }
})

$('files').onchange = e => {
  const all = [...e.target.files].map(file => ({ file, path: '' }))
  e.target.value = ''
  upload(all)
}
$('folder').onchange = e => {
  const all = [...e.target.files].map(file => ({ file, path: file.webkitRelativePath.split('/').slice(0, -1).join('/') })).filter(x => !hidden(x.path + '/' + x.file.name))
  e.target.value = ''
  upload(all)
}
// i file nascosti di un computer (.DS_Store e simili) il telefono non li mostrerebbe
const hidden = path => path.split('/').some(x => x.startsWith('.'))

async function walk(entry, path, found, folders) {
  if (entry.name.startsWith('.')) return
  if (entry.isFile) {
    found.push({ file: await new Promise((ok, no) => entry.file(ok, no)), path })
    return
  }
  const own = path ? `${path}/${entry.name}` : entry.name
  folders.push(own)
  const reader = entry.createReader()
  for (;;) {
    const some = await new Promise((ok, no) => reader.readEntries(ok, no))
    if (!some.length) return
    for (const x of some) await walk(x, own, found, folders)
  }
}

let over = 0
const takes = e => sign && here && !here.q && !roots(here) && !$('ask').open && !$('view').open && e.dataTransfer?.types.includes('Files')
addEventListener('dragenter', e => {
  if (takes(e)) $('drop').hidden = !++over
})
addEventListener('dragleave', e => {
  if (takes(e) && over && !--over) $('drop').hidden = true
})
// un file lasciato per sbaglio non deve prendere il posto della pagina
addEventListener('dragover', e => {
  e.preventDefault()
  if (!takes(e)) e.dataTransfer.dropEffect = 'none'
})
addEventListener('drop', async e => {
  e.preventDefault()
  over = 0
  $('drop').hidden = true
  if (!takes(e)) return
  const entries = [...e.dataTransfer.items].map(x => x.webkitGetAsEntry?.()).filter(Boolean)
  const found = []
  const folders = []
  try {
    for (const x of entries) await walk(x, '', found, folders)
  } catch {
    return note(t('failed'), true)
  }
  upload(found, folders)
})

// ----------------------------------------------------------------

$('find').onsubmit = e => {
  e.preventDefault()
  const q = $('query').value.trim()
  go(topOf(here?.at ?? 'docs'), q || null)
}
$('query').addEventListener('search', () => {
  if (!$('query').value && here?.q) go(topOf(here.at))
})
$('leave').onclick = guard(async () => {
  await post('/api/leave')
  history.replaceState(null, '')
  out(t('ended'))
})
addEventListener('popstate', e => {
  if (!sign) return
  for (const d of [$('view'), $('ask')]) if (d.open) d.close()
  go(e.state?.at ?? 'docs', e.state?.q, true)
})
addEventListener('beforeunload', e => {
  if (uploads.running) e.preventDefault()
})
// chi è stato scollegato dal telefono se ne accorge anche senza toccare niente
setInterval(async () => {
  if (!sign || document.hidden) return
  news.start()
  try {
    const s = await (await get('/api/state')).json()
    if (sign && !s.inside) out(t('ended'))
  } catch { /* lo dirà la prossima azione */ }
}, 15000)

start()
