// Guardare un file senza scaricarlo. Foto, audio e video li mostra il browser; il resto i visori dell'app, in una cornice chiusa da cui passano solo
// messaggi: quello che dice non è fidato, e si mostra sempre come testo.
import { $, my, t, el, icon, button, size, day, read, post, query, guard, download, question, tools, when, Problem } from './base.js'
import { face } from './list.js'
import { editor } from './edit.js'

const box = $('look')
// quello che si guarda, dal primo aperto: dentro un archivio o un'email se ne apre un altro sopra
let stack = []
let around = []
let turn = 0
let editing = null
let hits = null

/** Apre [x], uno di [all]: con gli altri ci si sposta avanti e indietro. */
export function look(all, x) {
  around = all
  stack = [{ x }]
  if (!box.open) {
    history.pushState({ ...history.state, look: true }, '')
    box.showModal()
  }
  draw()
}

const top = () => stack.at(-1)
/** C'è qualcosa di scritto e non salvato. */
export const unsaved = () => !!editing?.changed()

/** Chiede prima di lasciare quello che si è scritto. */
const leaving = async () => {
  if (!unsaved() || await question(t('leave_title'), [el('p', {}, t('leave_text', top().x.name))], t('leave_anyway'), undefined, { bad: true, no: t('stay') })) return true
  editing?.again()
}

async function back() {
  if (!await leaving()) return
  if (editing) {
    editing = null
    return draw()
  }
  if (stack.length > 1) {
    drop(stack.pop())
    return draw()
  }
  close()
}
export function close(stay) {
  if (!box.open) return
  turn++
  editing = null
  for (const v of stack) drop(v)
  stack = []
  still()
  box.replaceChildren()
  box.close()
  if (!stay && history.state?.look) history.back()
}
/** Il tasto Indietro del browser: vero se lo si è usato qui. */
export function backed() {
  if (!box.open) return false
  if (unsaved() || stack.length > 1 || editing) {
    // resta aperto: il passo appena tolto si rimette
    history.pushState({ ...history.state, look: true }, '')
    back()
  } else close(true)
  return true
}
const drop = v => {
  if (v.id && my.sign) post('/api/close', { id: v.id }).catch(() => {})
  v.id = null
}

async function step(n) {
  const i = around.findIndex(y => y.at === stack[0].x.at) + n
  if (stack.length > 1 || !around[i] || !await leaving()) return
  editing = null
  drop(stack[0])
  stack = [{ x: around[i] }]
  draw()
}

// un video tolto dalla pagina continuerebbe a scaricare
function still() {
  for (const m of box.querySelectorAll('video, audio')) {
    m.pause()
    m.removeAttribute('src')
    m.load()
  }
}

// ---------------------------------------------------------------- la finestra

const stage = el('div', { class: 'stage' })
const own = el('div', { class: 'row wrap' })
const under = el('div', { class: 'under' })

const save = x => download(query('/api/file', { at: x.at, save: 1 }))

function head(v, more = []) {
  const i = stack.length > 1 ? -1 : around.findIndex(y => y.at === v.x.at)
  const deep = stack.length > 1 || editing
  return el('div', { class: 'top' }, button(t(deep ? 'back' : 'close'), back, { sign: deep ? 'Back' : 'Close', bare: true, key: 'Esc' }), el('h2', { class: 'cut grow', title: v.x.name }, v.x.name), own,
    ...more, !editing && around.length > 1 && i >= 0 && el('div', { class: 'row' }, button(t('previous'), () => step(-1), { sign: 'Left', bare: true, off: i === 0 }), button(t('next'), () => step(1), { sign: 'Right', bare: true, off: i === around.length - 1 })))
}

function draw() {
  still()
  own.replaceChildren()
  under.replaceChildren()
  const v = top()
  v.frame = v.info = null
  stage.replaceChildren(el('p', { class: 'dim', role: 'status' }, t('opening')))
  const extra = stack.length > 1 ? [] : tools.filter(y => y.fits(v.x)).map(y => button(y.label, async () => {
    close()
    y.open(v.x)
  }, { sign: y.icon, kind: 'main' }))
  box.setAttribute('aria-label', v.x.name)
  box.replaceChildren(head(v, [...extra, button(t('download'), () => save(v.x), { sign: 'Save', short: true })]), stage, under)
  show(v)
}

const cannot = (v, why) => stage.replaceChildren(el('div', { class: 'empty' }, icon('File'), el('h2', {}, why ?? t('cannot_show')), button(t('download'), () => save(v.x), { sign: 'Save', kind: 'main' })))

async function show(v, more = {}, want) {
  const mine = ++turn
  let r
  try {
    drop(v)
    r = await post('/api/open', { at: v.x.at, leaves: !navigator.pdfViewerEnabled, ...more })
  } catch (e) {
    if (mine === turn && e instanceof Problem) cannot(v, e.message)
    return
  }
  // intanto si è passati ad altro
  if (mine !== turn) return r.id && my.sign ? post('/api/close', { id: r.id }).catch(() => {}) : undefined
  v.id = r.id
  v.r = r
  if (r.edit) own.append(button(t('edit'), () => edit(v), { sign: 'Edit', kind: 'main' }))
  ;({ image, picture, video: media, audio: media, pdf, leaves, archive, password, page: framed, note: framed }[r.kind] ?? cannot)(v)
  if (r.items?.length) inside(v, r.items)
  // la password la voleva un file di dentro: adesso si apre
  if (want && r.kind === 'archive') within(v, want)
}

// ---------------------------------------------------------------- foto, audio, video, PDF

function photo(v, src, otherwise) {
  const img = el('img', { alt: v.x.name, onerror: otherwise })
  img.src = src
  let by = 1
  const zoom = n => {
    by = n
    img.classList.toggle('large', by > 1)
    img.style.width = by > 1 ? `${Math.round(fit * by)}px` : ''
    minus.disabled = by <= 1
  }
  let fit = 0
  const grow = n => {
    if (by === 1) fit = img.clientWidth
    zoom(Math.min(16, Math.max(1, n)))
  }
  const minus = button(t('zoom_out'), () => grow(by / 1.5), { sign: 'Minus', bare: true, off: true })
  own.prepend(minus, button(t('zoom_in'), () => grow(by * 1.5), { sign: 'Add', bare: true }))
  img.ondblclick = () => grow(by > 1 ? 1 : 3)
  stage.replaceChildren(img)
}
const picture = v => photo(v, query('/api/picture', { at: v.x.at, large: 1 }), () => cannot(v))
// quello che il browser non sa leggere lo converte il telefono
const image = v => photo(v, query('/api/file', { at: v.x.at }), () => {
  own.replaceChildren()
  picture(v)
})

function media(v) {
  const m = el(v.r.kind, { controls: true, autoplay: true, preload: 'metadata', 'aria-label': v.x.name, onerror: () => cannot(v) })
  m.src = query('/api/file', { at: v.x.at })
  stage.replaceChildren(v.r.kind === 'audio' ? el('div', { class: 'sound' }, face(v.x, true), m) : m)
  m.focus()
}

const pdf = v => stage.replaceChildren(el('iframe', { title: v.x.name, src: query('/api/file', { at: v.x.at }) }))

// il browser non ha un lettore: le pagine le disegna il telefono, quando si avvicinano
function leaves(v) {
  const all = el('div', { class: 'leaves scroll', tabindex: 0 }, ...v.r.sizes.map(([w, h], n) => {
    const img = el('img', { loading: 'lazy', alt: `${n + 1}`, width: w || 595, height: h || 842 })
    img.src = query('/api/leaf', { id: v.id, n })
    return img
  }))
  stage.replaceChildren(all)
  all.focus()
}

// ---------------------------------------------------------------- archivi

function password(v) {
  const field = el('input', { type: 'password', class: 'txt', maxlength: 200, autocomplete: 'off', required: true, 'aria-label': t('password') })
  stage.replaceChildren(el('form', { class: 'empty', onsubmit: e => {
    e.preventDefault()
    show(v, { password: field.value }, v.want)
  } }, icon('Lock'), el('h2', {}, t('password_needed')), v.r.wrong && el('p', { class: 't-bad', role: 'alert' }, t('password_wrong')), field, el('button', { class: 'b main' }, t('open'))))
  field.focus()
}

const archive = guard(async v => {
  const mine = turn
  const path = v.path ?? ''
  const r = await read('/api/archive', { id: v.id, path })
  if (mine !== turn) return
  const go = to => {
    v.path = to
    archive(v)
  }
  const steps = path ? path.split('/') : []
  const all = el('ul', { class: 'choices' }, ...r.items.map(x => {
    const line = el('li', {}, el('button', { type: 'button', class: 'line', onclick: () => x.folder ? go(x.path) : within(v, { path: x.path }) }, icon(x.folder ? 'Folder' : 'File'), el('span', { class: 'grow cut' }, x.name), el('span', { class: 'dim num' }, x.folder ? '' : size(x.size)), el('span', { class: 'dim num wide' }, x.modified > 0 ? day(x.modified) : '')))
    return line
  }))
  stage.replaceChildren(el('div', { class: 'inside scroll' }, el('div', { class: 'row wrap' }, button(v.x.name, () => go(''), { kind: 'plain small', sign: 'Archive' }), ...steps.map((x, i) => button(`› ${x}`, () => go(steps.slice(0, i + 1).join('/')), { kind: 'plain small' }))),
    r.items.length ? all : el('p', { class: 'dim' }, t('empty')), r.more && el('p', { class: 'dim' }, t('more')), r.cut && el('p', { class: 't-warm' }, t('text_cut'))))
  all.querySelector('button')?.focus()
})

/** Apre qualcosa che sta dentro il file: la voce di un archivio o un allegato. */
const within = guard(async (v, what) => {
  const mine = turn
  const r = await post('/api/inside', { id: v.id, ...what })
  if (mine !== turn) return
  // un archivio che chiede la password solo per certi file
  if (r.password) {
    v.r = r
    v.want = what
    return password(v)
  }
  stack.push({ x: r })
  draw()
})

/** Quello che accompagna un documento: foto, registrazioni, allegati. */
function inside(v, items) {
  under.replaceChildren(el('h3', {}, t('attachments')), el('div', { class: 'row wrap' }, ...items.map(x => el('button', { type: 'button', class: 'b with', title: x.name, onclick: () => {
    stack.push({ x })
    draw()
  } }, face(x), el('span', { class: 'cut' }, x.name)))))
}

// ---------------------------------------------------------------- i visori dell'app

function framed(v) {
  const f = v.frame = el('iframe', { title: v.x.name, sandbox: 'allow-scripts', src: `/view/${v.id}/` })
  stage.replaceChildren(f)
}
const run = (v, name, ...values) => v.frame?.contentWindow.postMessage({ run: name, values }, '*')

const TOLD = {
  opened(v, info) {
    if (typeof info?.error === 'string') return cannot(v, info.error)
    v.info = info
    controls(v)
  },
  hits(v, at, count) {
    if (hits && Number.isFinite(at) && Number.isFinite(count)) hits.textContent = count ? t('position', at + 1, count) : t('none')
  },
  found(v, count) {
    if (hits && Number.isFinite(count)) hits.textContent = count ? `${count}` : t('none')
  },
  place(v, at) {
    if (v.parts && Number.isInteger(at) && v.parts.options[at]) v.parts.value = `${at}`
  },
  mode(v) {
    v.mode = ''
  },
  panel() {},
  attachment: (v, index, name) => Number.isInteger(index) && within(v, { attachment: index, name: `${name}`.slice(0, 200) }),
  link: (v, to) => outside(`${to}`),
  key: (v, name) => ({ close: () => v.mode ? present(v, '') : back(), find: () => v.field?.focus(), save() {} })[name]?.(),
}

/** Un collegamento che porta fuori: si dice dove, e lo si apre solo se va bene. */
export function outside(to) {
  let url
  try {
    url = new URL(to)
  } catch { return }
  if (!['http:', 'https:', 'mailto:', 'tel:'].includes(url.protocol) || $('ask').open) return
  question(t('open'), [el('p', { class: 'any' }, t('link', url.href.slice(0, 500)))], t('open'), () => {
    if (url.protocol.startsWith('http')) window.open(url.href, '_blank', 'noopener,noreferrer')
    else location.href = url.href
  })
}

const present = (v, name) => {
  v.mode = name
  run(v, 'mode', name)
}

function controls(v) {
  const i = v.info
  const parts = Array.isArray(i.parts) ? i.parts.map(String) : []
  const some = []
  if (parts.length > 1 && parts.some(Boolean)) {
    v.parts = el('select', { class: 'txt', 'aria-label': t('sheets'), onchange: e => run(v, i.layout === 'sheet' ? 'sheet' : 'part', +e.target.value) }, ...parts.map((x, n) => el('option', { value: n }, x || `${n + 1}`)))
    some.push(v.parts)
  }
  if (i.layout === 'slides') some.push(button(t('present'), () => {
    present(v, 'presenting')
    v.frame.focus()
  }, { sign: 'Play', short: true }))
  if (i.layout !== 'canvas' && i.layout !== 'sheet') {
    v.zoom = 1
    const by = n => () => {
      v.zoom = Math.min(4, Math.max(.4, v.zoom * n))
      run(v, 'zoom', v.zoom)
    }
    some.push(button(t('zoom_out'), by(1 / 1.2), { sign: 'Minus', bare: true }), button(t('zoom_in'), by(1.2), { sign: 'Add', bare: true }))
  }
  if (i.layout !== 'canvas') some.push(finder(v))
  own.prepend(...some)
}

function finder(v) {
  let last = ''
  hits = el('span', { class: 'dim num', role: 'status' })
  const seek = by => {
    const text = v.field.value.trim()
    if (text !== last) run(v, 'find', last = text)
    else if (text) run(v, 'step', by)
    if (!text) hits.textContent = ''
  }
  v.field = el('input', { type: 'search', class: 'txt', maxlength: 200, placeholder: t('find'), 'aria-label': t('find'), onsearch: () => v.field.value || seek(1) })
  return el('form', { class: 'row finder', role: 'search', onsubmit: e => {
    e.preventDefault()
    seek(1)
  } }, v.field, hits, button(t('find_previous'), () => seek(-1), { sign: 'Up', bare: true }), button(t('find_next'), () => seek(1), { sign: 'Down', bare: true }))
}

// ---------------------------------------------------------------- modificare

const edit = guard(async v => {
  turn++
  const mine = turn
  const made = await editor(v.x, { stage, own, leave: back, renamed: x => {
    v.x = x
    around = around.map(y => y.at === stack[0].x.at ? x : y)
    box.querySelector('h2').textContent = x.name
  } })
  if (mine !== turn) return made?.gone()
  editing = made
  drop(v)
  v.frame = null
  under.replaceChildren()
  box.firstChild.replaceWith(head(v))
  made.shown()
})

// ----------------------------------------------------------------

addEventListener('message', e => {
  if (!box.open || typeof e.data?.what !== 'string' || !Array.isArray(e.data.values)) return
  if (editing) return editing.told(e)
  const v = top()
  if (v?.frame && e.source === v.frame.contentWindow && Object.hasOwn(TOLD, e.data.what)) TOLD[e.data.what](v, ...e.data.values)
})
box.addEventListener('cancel', e => {
  e.preventDefault()
  back()
})
box.addEventListener('keydown', e => {
  const key = (e.ctrlKey || e.metaKey) && !e.altKey && e.key.toLowerCase()
  if (key === 's' && editing) {
    e.preventDefault()
    return editing.save()
  }
  if (key === 'f' && top()?.field) {
    e.preventDefault()
    return top().field.focus()
  }
  // dentro un video le frecce vanno avanti e indietro nel tempo, in un testo lo scorrono
  if (editing || e.target.closest('video, audio, input, select, textarea, .scroll')) return
  if (e.key === 'ArrowLeft') step(-1)
  if (e.key === 'ArrowRight') step(1)
})
// quello che si stava scrivendo si ritrova rientrando; il resto si chiude
when('out', () => {
  if (!box.open) return
  if (!unsaved()) return close(true)
  box.close()
})
when('in', () => {
  if (editing && !box.open) box.showModal()
})
