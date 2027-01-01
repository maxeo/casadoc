// I caricamenti: file e cartelle intere, tre per volta. Se la rete cade si riprende da dove si era; ricaricando la pagina i file vanno scelti di
// nuovo, perché il browser non li tiene, ma quello che è già arrivato resta sul telefono e non si rimanda.
import { $, my, t, el, icon, button, read, post, pause, size, say, guard, query, when, Problem, Out } from './base.js'
import { here, takes, again, hereName, reached } from './files.js'

const LANES = 3
const KEPT = 'uploads'
// quanti se ne mostrano: il resto si conta
const SHOWN = 100

/**
 * Un file che si carica. [state]: `wait`, `go`, `ask` (c'è già un file con quel nome), `held` in pausa, `off` in attesa della rete, `again` da
 * scegliere di nuovo, `bad` col perché in [why], `done`. Con [make] è una cartella ancora da fare.
 */
let jobs = []
let open = true
let running = 0

const over = j => j.state === 'done' || j.state === 'gone'
const active = () => jobs.some(j => ['wait', 'go', 'ask', 'held', 'off'].includes(j.state))
export const busy = active

function put(j, state, why = '') {
  // annullato intanto: non torna indietro
  if (j.state === 'gone') return
  Object.assign(j, { state, why })
  keep()
  draw()
}

// ---------------------------------------------------------------- aggiungere

/** [found] sono `{ file, path }`, con [path] le cartelle da rifare; [folders] quelle da fare anche se sono vuote. */
export const bring = guard(async (found, folders = []) => {
  const rest = found.filter(x => !resumed(x.file))
  next()
  if (!rest.length && !folders.length || !takes()) return
  const at = here.at
  await post('/api/room', { at, size: rest.reduce((n, x) => n + x.file.size, 0) })
  if (!active()) jobs = jobs.filter(j => j.state === 'again')
  // quello che parte insieme si annulla insieme, e una risposta può valere per tutti
  const batch = { id: Array.from(crypto.getRandomValues(new Uint8Array(12)), b => b.toString(16).padStart(2, '0')).join(''), file: null, folder: null }
  const tops = new Map()
  const top = path => {
    const name = path.split('/')[0]
    if (!tops.has(name)) tops.set(name, { name, at, batch, size: 0, sent: 0, state: 'wait', make: { folders: new Set(), files: [] } })
    return tops.get(name)
  }
  for (const f of folders) top(f).make.folders.add(f)
  const added = []
  for (const { file, path } of rest) {
    const j = { file, name: file.name, path, at, batch, size: file.size, modified: file.lastModified, sent: 0, state: 'wait', how: 'ask' }
    if (path) top(path).make.files.push(j)
    else added.push(j)
  }
  for (const j of tops.values()) j.size = j.make.files.reduce((n, x) => n + x.size, 0)
  jobs.push(...added, ...tops.values())
  open = true
  keep()
  next()
})

/** Un file scelto di nuovo dopo aver ricaricato la pagina: si riprende il suo caricamento. */
function resumed(file) {
  const j = jobs.find(j => j.state === 'again' && j.name === file.name && j.size === file.size && j.modified === file.lastModified)
  if (!j) return false
  Object.assign(j, { file, state: 'wait' })
  return true
}

function next() {
  draw()
  while (my.sign && running < LANES) {
    const j = jobs.find(j => j.state === 'wait')
    if (!j) break
    running++
    j.state = 'go'
    ;(j.make ? make(j) : carry(j)).catch(e => {
      if (e instanceof Out) return put(j, 'wait')
      put(j, 'bad', e instanceof Problem ? e.message : t('failed'))
      if (!(e instanceof Problem)) console.error(e)
    }).finally(() => {
      running--
      next()
      if (!active()) finished()
    })
  }
}

function finished() {
  const done = jobs.filter(j => j.state === 'done' && !j.told)
  const bad = jobs.filter(j => j.state === 'bad').length
  for (const j of done) j.told = true
  if (done.length || bad) $('live').textContent = [done.length && t('uploaded', done.length), bad && t('not_done', bad)].filter(Boolean).join('. ')
  if (done.length) again()
}

// ---------------------------------------------------------------- una cartella

async function make(j) {
  const ask = (at, name) => retry(j, () => post('/api/folder', { at, name, ask: true, free: false, batch: j.batch.id }))
  const free = (at, name) => retry(j, () => post('/api/folder', { at, name, free: true, batch: j.batch.id }))
  const choice = j.how ?? j.batch.folder
  let r = choice === 'both' ? await free(j.at, j.name) : await ask(j.at, j.name)
  if (r.taken) {
    // un file con quel nome: si affianca, non c'è niente da unire
    if (!r.folder) r = await free(j.at, j.name)
    else if (choice === 'merge') r = { at: r.taken }
    else return put(j, 'ask')
  }
  const made = new Map([[j.name, r.at]])
  const reach = async path => {
    if (made.has(path)) return made.get(path)
    const cut = path.lastIndexOf('/')
    const parent = await reach(path.slice(0, cut))
    let r = await ask(parent, path.slice(cut + 1))
    // dentro una cartella che si è scelto di unire si uniscono anche le sue
    if (r.taken) r = r.folder ? { at: r.taken } : await free(parent, path.slice(cut + 1))
    made.set(path, r.at)
    return r.at
  }
  for (const f of j.make.folders) await reach(f)
  for (const f of j.make.files) f.at = await reach(f.path)
  if (j.state === 'gone') return
  jobs.splice(jobs.indexOf(j), 1, ...j.make.files)
  if (!j.make.files.length) again()
  keep()
}

// ---------------------------------------------------------------- un file

/** Riprova [work] finché il telefono non risponde, aspettando ogni volta un po' di più. */
async function retry(j, work) {
  for (let n = 0; ; n++) try {
    return await work()
  } catch (e) {
    if (!e.off) throw e
    await off(j, n)
    if (j.state !== 'off') throw new Stopped()
    j.state = 'go'
  }
}
class Stopped extends Out {}

async function off(j, n) {
  put(j, 'off')
  reached(false)
  // appena il telefono torna a rispondere si riparte, senza aspettare tutto il tempo
  await Promise.race([pause(Math.min(30_000, 1000 * 2 ** n)), new Promise(done => { j.wake = done })])
}

async function carry(j) {
  // messo in pausa e ripreso mentre si aspettava una risposta: va avanti solo l'ultimo giro
  const mine = j.run = (j.run ?? 0) + 1
  const mineStill = () => j.state === 'go' && j.run === mine
  for (let n = 0; ; n++) {
    try {
      if (!j.id) {
        const r = await post('/api/part', { at: j.at, name: j.name, size: j.size, modified: j.modified, how: j.how === 'ask' ? j.batch.file ?? 'ask' : j.how, batch: j.batch.id })
        if (!mineStill()) return r.id && void post('/api/part/drop', { id: r.id })
        if (r.taken) return put(j, 'ask')
        Object.assign(j, { id: r.id, sent: r.have })
        keep()
      } else if (n || j.asked !== true) {
        const r = await read('/api/part', { id: j.id })
        if (!mineStill()) return
        if (r.done) return put(j, 'done')
        if (r.error) return restart(j, r.error)
        // chi carica un file grande non sempre riesce a leggere la risposta: il motivo si chiede dopo
        if (n && r.stopped) return put(j, 'bad', r.stopped)
        j.sent = r.have
      }
      j.asked = true
      const r = await pour(j)
      if (r === 'stopped' || !mineStill()) return
      if (r.status === 200 && r.said.done) {
        j.sent = j.size
        return put(j, 'done')
      }
      if (r.status === 401) {
        if (my.sign) my.out(t('ended'))
        throw new Out()
      }
      // il telefono ne aveva ricevuto un pezzo diverso da quello che si credeva: si riparte dal suo
      if (r.status === 409 && r.said.have != null) {
        if (n > 20) return restart(j, t('failed'))
        continue
      }
      if (r.status === 404) throw Object.assign(new Problem(t('failed')), { status: 404 })
      // per esempio non c'è più posto: quello che è arrivato resta, e si può riprovare
      if (r.status) return put(j, 'bad', r.said.error ?? t('failed'))
      // senza risposta: o la rete, o il file sul computer che non si legge più
      if (!await readable(j)) return put(j, 'bad', t('failed'))
    } catch (e) {
      // il telefono non lo tiene più: da capo
      if (e.status === 404 && j.id) {
        Object.assign(j, { id: null, sent: 0 })
        if (n < 3) continue
      }
      if (!e.off) throw e
    }
    if (!mineStill()) return
    await off(j, Math.min(n, 5))
    if (j.state !== 'off' || j.run !== mine) return
    j.state = 'go'
  }
}

/** Non si può finire quello che c'è: riprovando si comincia da capo. */
function restart(j, why) {
  post('/api/part/drop', { id: j.id }).catch(() => {})
  Object.assign(j, { id: null, sent: 0 })
  put(j, 'bad', why)
}

const readable = j => j.file.slice(0, 1).arrayBuffer().then(() => true, () => false)

/** Manda il resto del file, dal punto a cui è il telefono. */
const pour = j => new Promise(done => {
  const x = j.xhr = new XMLHttpRequest()
  const from = j.sent
  x.open('POST', query('/api/upload', { id: j.id, from }))
  x.setRequestHeader('Content-Type', 'application/octet-stream')
  x.setRequestHeader('X-CasaDoc', my.sign)
  x.upload.onprogress = e => {
    j.sent = Math.min(j.size, from + e.loaded)
    draw()
  }
  x.onloadend = () => {
    j.xhr = null
    if (j.state !== 'go') return done('stopped')
    let said = {}
    try {
      said = JSON.parse(x.responseText)
    } catch { /* non ha detto niente */ }
    if (x.status) reached(true)
    done({ status: x.status, said })
  }
  x.send(from ? j.file.slice(from) : j.file)
})

// ---------------------------------------------------------------- comandi

const stop = j => {
  j.xhr?.abort()
  j.wake?.()
}
function hold(all) {
  for (const j of all) if (['wait', 'go', 'off'].includes(j.state) && !j.make) {
    j.asked = false
    put(j, 'held')
    stop(j)
  }
}
function release(all) {
  for (const j of all) if (j.state === 'held' || j.state === 'bad') put(j, 'wait')
  next()
}
function cancel(all) {
  for (const j of all) {
    const id = !over(j) && j.id
    j.state = 'gone'
    stop(j)
    if (id && my.sign) post('/api/part/drop', { id }).catch(() => {})
  }
  jobs = jobs.filter(j => j.state !== 'gone')
  keep()
  next()
  draw()
}
/** Che cosa fare di un nome già preso; [alike]: anche per gli altri dello stesso gruppo. */
function answer(j, how, alike) {
  const all = alike ? jobs.filter(x => x.batch === j.batch && !x.make === !j.make && (x === j || x.state === 'ask')) : [j]
  if (alike) j.batch[j.make ? 'folder' : 'file'] = how
  if (how === 'skip') return cancel(alike ? jobs.filter(x => all.includes(x)) : all)
  for (const x of all) {
    x.how = how
    put(x, 'wait')
  }
  next()
}

// ---------------------------------------------------------------- ricaricando la pagina

// i nomi restano solo in questa scheda, finché è aperta, e solo di quello che manca
function keep() {
  const all = jobs.filter(j => !over(j) && !j.make && j.state !== 'bad').slice(0, 1000).map(j => ({ id: j.id, at: j.at, name: j.name, size: j.size, modified: j.modified, how: j.how, path: j.path, batch: j.batch.id, sent: j.sent }))
  try {
    all.length ? sessionStorage.setItem(KEPT, JSON.stringify(all)) : sessionStorage.removeItem(KEPT)
  } catch { /* si potrà ricominciare da capo */ }
}
function recall() {
  let all = []
  try {
    all = JSON.parse(sessionStorage.getItem(KEPT)) ?? []
  } catch { /* come se non ci fosse */ }
  const batches = {}
  jobs = all.map(j => ({ ...j, batch: batches[j.batch] ??= { id: j.batch, file: null, folder: null }, state: 'again' }))
}

when('in', () => {
  if (!jobs.length) recall()
  // chi si era fermato perché si è usciti
  for (const j of jobs) if (j.state === 'off') j.wake?.()
  $('files').setAttribute('aria-label', t('upload'))
  $('folder').setAttribute('aria-label', t('upload_folder'))
  $('ups').setAttribute('aria-label', t('uploads'))
  next()
})
when('out', () => {
  for (const j of jobs) if (j.state === 'go' || j.state === 'off') {
    j.state = 'wait'
    j.asked = false
    stop(j)
  }
  draw()
})
when('reached', () => { for (const j of jobs) if (j.state === 'off') j.wake?.() })
when('leave', () => cancel(jobs))

// ---------------------------------------------------------------- il pannello

let drawing = 0
/** Al più quattro volte al secondo: con tanti file ogni passo costerebbe. */
function draw() {
  drawing ||= setTimeout(() => {
    drawing = 0
    paint()
  }, 100)
}

// mentre si preme non si tocca niente: di un pulsante rifatto fra giù e su il browser perde il clic
let pressed = false
$('ups').addEventListener('pointerdown', () => { pressed = true })
for (const what of ['pointerup', 'pointercancel', 'blur']) addEventListener(what, () => {
  if (!pressed) return
  pressed = false
  draw()
})

function paint() {
  if (pressed) return
  const box = $('ups')
  box.hidden = !jobs.length || !my.sign
  if (box.hidden) return box.replaceChildren()
  const left = jobs.filter(j => !over(j) && j.state !== 'bad')
  const bad = jobs.filter(j => j.state === 'bad')
  const total = jobs.reduce((n, j) => n + j.size, 0)
  const sent = jobs.reduce((n, j) => n + (j.state === 'done' ? j.size : j.sent), 0)
  const held = left.length > 0 && left.every(j => j.state === 'held' || j.state === 'again' || j.state === 'ask') && left.some(j => j.state === 'held')
  const lost = left.some(j => j.state === 'again')
  const focused = box.contains(document.activeElement) ? document.activeElement.dataset.act : null
  const act = (name, b) => {
    b.dataset.act = name
    return b
  }
  const first = !box.firstChild
  if (first) box.append(el('div', { class: 'sum' }), el('p', { class: 'again' }), el('ul', { class: 'scroll' }))
  const [sum, note, list] = box.children
  sum.replaceChildren(...[icon('Upload'), el('strong', {}, left.length ? `${t('uploads')}: ${t('position', jobs.length - left.length, jobs.length)}` : t('uploaded', jobs.length - bad.length)), bad.length > 0 && el('span', { class: 't-bad' }, t('not_done', bad.length)),
    left.length > 0 && el('progress', { max: total || 1, value: sent, 'aria-label': t('uploads') }), left.length > 0 && el('span', { class: 'dim num' }, held ? t('paused') : `${Math.floor(sent / (total || 1) * 100)}%`), el('span', { class: 'grow' }),
    left.some(j => !['again', 'ask'].includes(j.state)) && act('hold', button(t(held ? 'resume' : 'pause'), () => held ? release(jobs.filter(j => j.state === 'held')) : hold(jobs), { sign: held ? 'Play' : 'Pause', kind: 'plain small', short: true })),
    act('stop', button(t(left.length ? 'cancel_all' : 'close'), () => {
      cancel(jobs)
      paint()
    }, { kind: 'plain small' })), act('open', button(t('uploads'), () => {
      open = !open
      paint()
    }, { sign: open ? 'Down' : 'Up', bare: true, kind: 'small' }))].filter(Boolean))
  sum.lastChild.setAttribute('aria-expanded', open)
  note.hidden = !lost
  if (lost) note.replaceChildren(icon('Warning', 't-warm'), el('span', { class: 'grow' }, t('pick_again')), act('files', button(t('upload'), pickFiles, { sign: 'Upload', kind: 'small' })), act('folder', button(t('upload_folder'), pickFolder, { sign: 'Folder', kind: 'small' })))
  list.hidden = !open
  if (open) {
    // prima chi aspetta una risposta o si è fermato, in fondo quelli finiti
    const rank = j => ({ ask: 0, bad: 1, go: 2, off: 2, again: 3, held: 3, wait: 4, done: 5 })[j.state]
    const seen = [...jobs].sort((a, b) => rank(a) - rank(b)).slice(0, SHOWN)
    list.replaceChildren(...seen.map(j => line(j)), ...(jobs.length > SHOWN ? [el('li', { class: 'dim' }, `+${jobs.length - SHOWN}`)] : []))
  }
  if (focused) (box.querySelector(`[data-act="${CSS.escape(focused)}"]`) ?? box.querySelector('button')).focus({ preventScroll: true })
}

let number = 0
function line(j) {
  const n = j.number ??= ++number
  const mark = `${j.state}|${j.why}`
  // la stessa riga, finché il suo stato non cambia: chi sta per premere un pulsante non se lo vede togliere
  if (j.li && j.mark === mark) {
    if (j.bar) {
      j.bar.value = j.sent
      j.said.textContent = progress(j)
    }
    return j.li
  }
  j.mark = mark
  const name = (j.path ? j.path + '/' : '') + j.name
  const act = (what, b) => {
    b.dataset.act = `${what}-${n}`
    return b
  }
  const small = (what, sign, label, f) => act(what, button(`${label}: ${j.name}`, f, { sign, bare: true, kind: 'small' }))
  if (j.state === 'ask') {
    const alike = el('input', { type: 'checkbox' })
    const say = (what, label, kind) => act(what, button(label, () => answer(j, what, alike.checked), { kind: `small ${kind ?? ''}` }))
    const others = jobs.filter(x => x !== j && x.batch === j.batch && !x.make === !j.make && !over(x)).length
    return j.li = el('li', { class: 'ask', role: 'group', 'aria-label': `${name}: ${t('taken')}` }, icon('Warning', 't-warm'), el('span', { class: 'cut', title: name }, el('strong', {}, name), ' ', el('span', { class: 'dim' }, t('taken'))),
      el('span', { class: 'row wrap' }, others > 0 && el('label', { class: 'row' }, alike, t('all_alike')), ...(j.make ? [say('merge', t('merge')), say('both', t('both_folders'))] : [say('replace', t('replace')), say('both', t('both'))]), say('skip', t('skip'), 'plain')))
  }
  j.bar = j.state === 'bad' ? null : el('progress', { max: j.size || 1, value: j.state === 'done' ? j.size || 1 : j.sent, class: { done: 'done', go: '' }[j.state] ?? 'wait', 'aria-label': name })
  j.said = el('span', { class: `st num ${{ done: 't-ok', bad: 't-bad', off: 't-warm' }[j.state] ?? 'dim'}` }, progress(j))
  const [sign, kind] = { done: ['Check', 't-ok'], bad: ['Warning', 't-bad'] }[j.state] ?? [j.make ? 'Folder' : 'File', 'dim']
  return j.li = el('li', { class: j.state === 'bad' ? 'failed' : null }, icon(sign, kind), el('span', { class: 'cut', title: name }, name), j.bar, j.said, el('span', { class: 'row' },
    j.state === 'bad' && j.file && small('retry', 'Rotate', t('retry'), () => release([j])), j.state === 'bad' && j.make && small('retry', 'Rotate', t('retry'), () => release([j])),
    !j.make && ['go', 'wait', 'off'].includes(j.state) && small('hold', 'Pause', t('pause'), () => hold([j])), j.state === 'held' && small('hold', 'Play', t('resume'), () => release([j])), j.state !== 'done' && small('stop', 'Close', t('cancel'), () => cancel([j]))))
}
const progress = j => ({ done: () => size(j.size), wait: () => t('waiting'), held: () => t('paused'), off: () => t('resumes'), again: () => t('paused'), bad: () => j.why }[j.state] ?? (() => t('position', size(j.sent), size(j.size))))()

// ---------------------------------------------------------------- scegliere e trascinare

export const pickFiles = () => $('files').click()
export const pickFolder = () => $('folder').click()
$('files').onchange = e => {
  const all = [...e.target.files].map(file => ({ file, path: '' }))
  e.target.value = ''
  bring(all)
}
$('folder').onchange = e => {
  const all = [...e.target.files].map(file => ({ file, path: file.webkitRelativePath.split('/').slice(0, -1).join('/') })).filter(x => !hidden(x.path + '/' + x.file.name))
  e.target.value = ''
  bring(all)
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

let depth = 0
const files = e => e.dataTransfer?.types.includes('Files')
const free = e => files(e) && takes() && !$('ask').open && !$('look').open
const cover = on => {
  $('drop').hidden = !on
  if (on) $('drop').replaceChildren(icon('Upload'), t('drop'), el('small', {}, hereName()))
}
addEventListener('dragenter', e => {
  if (free(e) && !depth++) cover(true)
})
addEventListener('dragleave', e => {
  if (files(e) && depth && !--depth) cover(false)
})
// un file lasciato per sbaglio non deve prendere il posto della pagina
addEventListener('dragover', e => {
  if (!files(e)) return
  e.preventDefault()
  if (!free(e)) e.dataTransfer.dropEffect = 'none'
})
addEventListener('drop', async e => {
  if (!files(e)) return
  e.preventDefault()
  depth = 0
  cover(false)
  if (!free(e)) return
  // vanno presi subito: dopo la prima attesa il browser li ha già tolti
  const entries = [...e.dataTransfer.items].map(x => x.webkitGetAsEntry?.()).filter(Boolean)
  const found = []
  const folders = []
  try {
    for (const x of entries) await walk(x, '', found, folders)
  } catch {
    return say(t('failed'), { bad: true })
  }
  bring(found, folders)
})
