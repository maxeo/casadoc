// L'editor audio: sopra chi è e tutta l'onda, in mezzo i comandi e l'onda da vicino, sotto l'ascolto, i capitoli e gli altri audio, a destra il pezzo scelto.
import { t, el, menu, question, say, read, query, size, extensionOf, guard } from '/base.js'
import { edit, begin, run, live, limits, locked, save } from './shell.js'
import { icon, button } from './icons.js'
import { swap, slider, toggle, hint, part, chips, number, line, small, row } from './controls.js'
import { add } from './adding.js'
import { opened } from './open.js'
import { deck, pieces, starts, long, length, chosen, play, stop, playing, seek, renewed, silent, speed, setSpeed, SPEEDS, repeating, setRepeat, toggle as listen } from './tape.js'
import { Waves, clock, fetchWaves } from './wave.js'

const SCORES = new Set(['mid', 'midi', 'imy', 'ota', 'xmf', 'mxmf', 'rtttl', 'rtx'])
const sounds = x => !x.folder && x.kind === 'audio' && !SCORES.has(extensionOf(x.name))

let waves
let parts = {}
let queue = []
let here = null
let holding = false
let late = false
// quanti cambiamenti del pezzo sono in viaggio: lo stato che torna dal primo non deve riportare indietro il cursore che intanto è andato avanti
let sent = 0
/** Quali pause togliere, mentre si sceglie: `found` è null finché il telefono non risponde. */
let gaps = null

function build(box) {
  waves = new Waves()
  const face = el('div', { class: 'cover' }, icon('Wave'))
  const cover = el('img', { alt: '', src: query('/api/edit/picture', { id: edit.session.id, layer: 'cover' }) })
  // chi non ha una copertina resta con l'icona
  cover.addEventListener('load', () => face.replaceChildren(cover))
  parts = { name: el('div', { class: 'who' }), tools: el('div', { class: 'cuts', role: 'toolbar', 'aria-label': t('edit_tools') }), reading: el('p', { class: 'hint', role: 'status' }), time: el('output', { class: 'num time' }),
    deck: el('div', { class: 'deck' }), chapters: el('section', { class: 'songs' }), queue: el('section', { class: 'songs' }), side: el('aside', { class: 'inspector one' }) }
  box.replaceChildren(el('div', { class: 'taping' },
    el('div', { class: 'tapes' }, el('div', { class: 'heading' }, face, el('div', { class: 'grow' }, parts.name, waves.small)), parts.tools, waves.big, parts.reading, parts.deck, el('div', { class: 'below' }, parts.chapters, parts.queue)), parts.side))
  // un clic non lascia la tastiera sul pulsante: lo Spazio fa sempre partire e fermare
  box.addEventListener('mousedown', e => {
    if (!e.target.closest('button')) return
    e.preventDefault()
    document.activeElement?.blur()
  })
  parts.side.addEventListener('pointerdown', e => { holding = e.target.type === 'range' })
  const release = () => setTimeout(() => {
    holding = false
    if (late) side()
  })
  addEventListener('pointerup', release)
  addEventListener('pointercancel', release)
  addEventListener('dragover', e => e.dataTransfer.types.includes('Files') && e.preventDefault())
  addEventListener('drop', e => e.dataTransfer.types.includes('Files') && e.preventDefault())
  neighbours()
  const more = opened()?.more
  if (more?.length) {
    opened({ more: undefined })
    run('add', { files: more })
  }
  if (opened()?.play) {
    opened({ play: undefined })
    play()
  }
}

/** Gli altri audio della stessa cartella. */
const neighbours = guard(async () => {
  const at = edit.state.at
  if (!edit.folder || !at) return
  queue = (await read('/api/list', { at: edit.folder })).items.filter(sounds)
  if (queue.every(x => x.at !== at)) queue = []
  listening()
  songs()
})

// ---------------------------------------------------------------- quello che si vede

deck.moved = () => {
  if (!edit.state) return
  parts.time.textContent = `${clock(deck.at)} / ${clock(length())}`
  if (playing()) waves.follow()
  else waves.paint()
  const c = chapter()
  if (c !== here) songs()
  const b = document.querySelector('[data-k=play]')
  if (b?.dataset.on !== `${playing()}`) listening()
}
/** È cambiato quello che si è scelto. */
deck.marked = () => {
  tools()
  side()
  waves.paint()
}
deck.ended = () => {
  // come nell'app: finito uno si sente il successivo, se non si è cominciato a tagliare
  const next = queue[queue.findIndex(x => x.at === edit.state.at) + 1]
  if (next && !edit.state.changed) other(next, true)
}

function draw(s) {
  if (!chosen()) deck.piece = null
  if (deck.span && deck.span[1] > length()) deck.span = null
  if (gaps) look()
  renewed()
  fetchWaves(() => waves.paint())
  swap(parts.name, el('h2', { class: 'cut', title: s.title }, s.title), el('small', { class: 'dim num' }, clock(length(), false)))
  parts.reading.textContent = s.reading == null ? '' : `${t('sound_reading')} (${t('percent', number(s.reading * 100))})`
  songs()
  listening()
  deck.marked()
  deck.moved()
}

const sign = (k, icon, label, act, more) => button(t(label), act, { sign: icon, name: k, kind: 'small', ...more })
const brief = (k, label, long, act, more) => {
  const b = small(k, label, act, { kind: 'plain', ...more })
  b.title = long
  b.setAttribute('aria-label', long)
  return b
}
function tools() {
  const off = locked()
  const some = deck.span || chosen()
  swap(parts.tools, sign('split', 'Split', 'split', split, { key: 'S', off }), sign('from', 'From', 'span_from', () => from(), { key: 'I', off, bare: true }), sign('to', 'To', 'span_to', () => to(), { key: 'O', off, bare: true }),
    deck.span && sign('keep', 'Range', 'keep_span', () => keep(), { off }), sign('copy', 'Copy', 'copy', () => copy(), { key: 'Ctrl+C', off }), sign('paste', 'Paste', 'paste', () => paste(), { key: 'Ctrl+V', off }),
    sign('remove', 'Trash', 'remove', () => remove(), { key: 'Delete', off }), some && sign('let-go', 'Close', 'let_go', () => letGo(), { key: 'Esc' }),
    sign('add', 'Add', 'add_audio', e => addSounds(e.currentTarget), { off }), sign('quiet', 'Apart', 'quiet_add', e => quiet(e.currentTarget), { off, bare: true }), sign('pauses', 'Cut', 'pauses', () => pausing(), { off, bare: true, on: !!gaps }), sign('bed', 'Music', 'bed', e => bedding(e.currentTarget), { off, bare: true, on: !!edit.state.project.bed }),
    el('span', { class: 'grow' }), button(t('zoom_out'), () => waves.by(1 / 1.5), { sign: 'Minus', bare: true, key: '-', name: 'zoom-out' }), small('whole', t('whole'), () => waves.whole(), { kind: 'plain', key: '0' }), button(t('zoom_in'), () => waves.by(1.5), { sign: 'Add', bare: true, key: '+', name: 'zoom-in' }))
}

function listening() {
  const on = playing()
  const i = queue.findIndex(x => x.at === edit.state.at)
  const big = button(t(on ? 'pause' : 'play'), listen, { sign: on ? 'Pause' : 'Play', bare: true, key: 'Space', name: 'play', kind: 'main round' })
  big.dataset.on = `${on}`
  const s = speed()
  swap(parts.deck, parts.time, el('span', { class: 'grow' }), queue.length > 1 && button(t('previous'), () => other(queue[i - 1]), { sign: 'Previous', bare: true, off: i < 1, name: 'previous' }), brief('back', '−15 s', t('back_seconds'), () => skip(-15)), big,
    brief('on', '+15 s', t('on_seconds'), () => skip(15)), queue.length > 1 && button(t('next'), () => other(queue[i + 1]), { sign: 'Next', bare: true, off: i > queue.length - 2, name: 'next' }), el('span', { class: 'grow' }),
    brief('speed', `${number(s, 2)}×`, `${t('speed')}: ${number(s, 2)}×`, e => menu(e.currentTarget, SPEEDS.map(v => ({ label: `${number(v, 2)}×`, sign: v === speed() ? 'Check' : null, act: () => { setSpeed(v); listening() } })))),
    button(t('repeat'), () => { setRepeat(!repeating()); listening() }, { sign: 'Repeat', bare: true, on: repeating(), name: 'repeat' }),
    button(rest ? `${t('timer')}: ${t('timer_minutes', rest)}` : t('timer'), e => menu(e.currentTarget, [[0, t('timer_off')], ...[5, 15, 30, 60].map(n => [n, t('timer_minutes', n)])].map(([n, label]) => ({ label, sign: n === rest ? 'Check' : null, act: () => sleep(n) }))), { sign: 'Timer', bare: true, on: rest > 0, name: 'timer' }))
}
const skip = s => seek(deck.at + s * 1e6)

let rest = 0
let waking = 0
/** Fra [minutes] minuti si smette di ascoltare; 0 è mai. */
function sleep(minutes) {
  clearTimeout(waking)
  rest = minutes
  if (minutes) waking = setTimeout(() => {
    rest = 0
    stop()
    listening()
  }, minutes * 60_000)
  listening()
}

const chapter = () => edit.state.chapters.findLast(c => c.at <= deck.at + 50_000) ?? null
function songs() {
  here = chapter()
  const all = edit.state.chapters
  const one = (k, name, side, on, act) => el('li', {}, el('button', { type: 'button', class: 'line', 'data-k': k, 'aria-current': on ? 'true' : null, onclick: act }, icon(on ? 'Play' : 'Wave'), el('span', { class: 'grow cut' }, name), side && el('small', { class: 'dim num' }, side)))
  const list = (k, title, items) => items.length ? [part(title), el('ul', { class: 'scroll', 'data-k': k }, ...items)] : []
  swap(parts.chapters, ...list('chapters', t('chapters'), all.map((c, i) => one(`chapter:${i}`, c.title, clock(c.at, false), c === here, () => seek(c.at)))))
  swap(parts.queue, ...list('queue', t('in_folder'), queue.length > 1 ? queue.map(x => one(`song:${x.at}`, x.name, size(x.size), x.at === edit.state.at, () => x.at !== edit.state.at && other(x))) : []))
  parts.chapters.hidden = !all.length
  parts.queue.hidden = queue.length < 2
}

/** Apre un altro audio della cartella: quello che si stava facendo resta da riprendere. Con [go] si comincia ad ascoltare. */
function other(x, go = playing()) {
  if (!x) return
  stop()
  opened({ at: x.at, name: x.name, draft: null, project: null, play: go })
  // non è una ricarica: questo si chiude subito, se no passandone tanti di fila il telefono li terrebbe tutti aperti
  edit.session.close().catch(() => {}).finally(() => location.reload())
}

// ---------------------------------------------------------------- a destra: il pezzo scelto, o tutto l'audio

function side() {
  late = holding || sent > 0
  if (late || !edit.state) return
  if (gaps) return choosing()
  const p = chosen()
  const all = pieces()
  const i = all.indexOf(p)
  // di tutto l'audio si vedono i valori del primo pezzo, e le sfumature agli estremi
  const some = all.filter(x => !x.quiet)
  const one = p ?? some[0]
  const db = v => t('db', `${v > 0 ? '+' : ''}${number(v)}`)
  const seconds = v => t('seconds', number(v / 1e6, 1))
  const go = (name, values) => {
    sent++
    run(name, { piece: p?.id, ...values }).finally(() => --sent || late && side())
  }
  const set = (name, field) => ({ live: v => live(name, { piece: p?.id, [field]: v }), done: v => go(name, { [field]: v }) })
  const fade = (k, label, field) => slider(k, t(label), { to: limits('fades', field).to, value: (p ?? all.at(field === 'in' ? 0 : -1))[field], step: 100_000, shown: seconds, ...set('fades', field) })
  const dial = (k, label, name, field, step, shown, zero = 0) => {
    const { from, to } = limits(name, field)
    return slider(k, t(label), { from, to, value: one[field], zero, step, shown, ...set(name, field) })
  }
  const flag = (k, field = k) => toggle(k, t(k), t(`${k}_detail`), one[field], on => run('filters', { piece: p?.id, [field]: on }))
  const same = ['speed', 'gain', 'level', 'bass', 'mid', 'treble', 'clean', 'voice']
  const settings = () => [
    dial('pace', 'speed', 'speed', 'speed', 0.05, v => `${number(v, 2)}×`, 1), dial('volume', 'volume', 'volume', 'gain', 1, db), flag('level'),
    dial('bass', 'bass', 'tone', 'bass', 1, db), dial('mid', 'mid', 'tone', 'mid', 1, db), dial('treble', 'treble', 'tone', 'treble', 1, db),
    fade('fade-in', 'fade_in', 'in'), fade('fade-out', 'fade_out', 'out'), flag('clean'), flag('voice')]
  swap(parts.side, el('section', { class: 'panel', inert: locked() }, el('div', { class: 'head' }, icon('Wave'), el('h2', {}, p ? t('piece_of', i + 1, all.length) : t(deck.span ? 'span' : 'whole_audio'))),
    el('div', { class: 'pan scroll', 'data-k': 'panel' }, ...(p ? [
      ...(p.quiet ? [hint(t('quiet')), slider('length', t('duration'), { from: 100_000, to: Math.max(1e7, long(p)), value: long(p), zero: 1e6, step: 100_000, shown: seconds, done: v => go('trim', { end: p.start + v }) })]
        : [hint(t('piece_source', edit.state.files[p.file]?.name ?? '', clock(p.start), clock(p.end))), ...settings()]),
      all.length > 1 && row(small('before', t('move_before'), () => run('move', { piece: p.id, index: i - 1 }), { off: i < 1 }), small('after', t('move_after'), () => run('move', { piece: p.id, index: i + 1 }), { off: i === all.length - 1 })),
      hint(t('hint_piece'))] : [
      deck.span && el('p', { class: 'num' }, `${clock(deck.span[0])} – ${clock(deck.span[1])} (${clock(deck.span[1] - deck.span[0])})`),
      ...(deck.span ? [] : [all.length > 1 && hint(t('whole_detail')), some.some(x => same.some(k => x[k] !== one[k])) && hint(t('mixed')), ...settings(), ...under(), part(t('pieces')), ...all.map((x, n) => line(`piece:${n}`, x.quiet ? 'Apart' : 'Wave', t('piece', n + 1), `${x.quiet ? t('quiet') : edit.state.files[x.file]?.name ?? ''} · ${clock(long(x))}`, () => {
        deck.piece = x.id
        seek(starts()[n])
        deck.marked()
      }))]), hint(t('hint_sound'))]).filter(Boolean))))
}

// ---------------------------------------------------------------- il sottofondo

const addBed = near => add(near, 1, files => run('bed', { files }), { title: t('bed_add'), fits: sounds, accept: 'audio/*' })
/** Il primo si sceglie; quello che c'è si regola a destra, in fondo a tutto l'audio. */
function bedding(near) {
  if (!edit.state.project.bed) return addBed(near)
  letGo()
  parts.side.querySelector('[data-k=bed-volume]')?.scrollIntoView({ block: 'center' })
}
function under() {
  const b = edit.state.project.bed
  if (!b) return [part(t('bed')), hint(t('bed_detail')), small('bed-add', t('bed_add'), e => addBed(e.currentTarget))]
  const go = values => {
    sent++
    run('bed-set', values).finally(() => --sent || late && side())
  }
  const dial = (k, label, field, to, step, shown, zero = 0) => slider(k, t(label), { from: limits('bed-set', field).from, to, value: Math.min(to, b[field]), zero, step, shown, live: v => live('bed-set', { [field]: v }), done: v => go({ [field]: v }) })
  const flag = (k, field) => toggle(k, t(`bed_${field}`), null, b[field], on => run('bed-set', { [field]: on }))
  const seconds = v => t('seconds', number(v / 1e6, 1))
  const fades = limits('bed-set', 'in').to
  const far = Math.min(60, Math.floor(b.total / 1e6) - 1) * 1e6
  return [part(t('bed')), hint(t('bed_starts', edit.state.files[b.file]?.name ?? '', clock(b.at))),
    row(small('bed-start', t('bed_from_start'), () => run('bed-set', { at: 0 }), { off: !b.at }), small('bed-here', t('bed_from_here'), () => run('bed-set', { at: deck.at }))),
    dial('bed-volume', 'volume', 'gain', limits('bed-set', 'gain').to, 1, v => t('db', `${v > 0 ? '+' : ''}${number(v)}`), -10), flag('bed-duck', 'duck'), flag('bed-repeat', 'repeat'),
    dial('bed-in', 'fade_in', 'in', fades, 100_000, seconds), dial('bed-out', 'fade_out', 'out', fades, 100_000, seconds), far > 0 && slider('bed-skip', t('bed_skip'), { to: far, value: Math.min(far, b.skip), step: 500_000, shown: seconds, live: skip => live('bed-set', { skip }), done: skip => go({ skip }) }),
    small('bed-remove', t('bed_remove'), () => run('bed-remove'), { kind: 'plain' })]
}

// ---------------------------------------------------------------- le pause

/** Comincia a scegliere quali pause togliere, del pezzo scelto o di tutto; o lascia perdere. */
function pausing() {
  gaps = gaps ? null : { floor: -40, least: 1e6, found: null, reading: false }
  deck.gaps = []
  deck.span = deck.from = null
  deck.marked()
  if (gaps) look()
}
let asked = 0
const look = guard(async () => {
  const mine = ++asked
  const r = await edit.session.ask('pauses', { floor: gaps.floor, least: gaps.least, ...(chosen() && { piece: deck.piece }) })
  if (!gaps || mine !== asked || !r) return
  Object.assign(gaps, { found: r.spans, reading: r.reading })
  deck.gaps = r.spans
  found()
  waves.paint()
})
let wishing = 0
const wish = change => {
  Object.assign(gaps, change)
  clearTimeout(wishing)
  wishing = setTimeout(() => gaps && look(), 120)
}
function found() {
  const all = gaps.found ?? []
  const note = parts.side.querySelector('[data-k=found]')
  if (note) note.textContent = gaps.reading ? t('pauses_wait') : !gaps.found ? '' : all.length ? t('pauses_found', number(all.length), clock(all.reduce((n, [a, b]) => n + b - a, 0))) : t('pauses_none')
  const go = parts.side.querySelector('[data-k=pauses-go]')
  if (go) go.disabled = !all.length
}
function choosing() {
  const [floor, least] = [limits('pauses', 'floor'), limits('pauses', 'least')]
  swap(parts.side, el('section', { class: 'panel', inert: locked() }, el('div', { class: 'head' }, icon('Cut'), el('h2', {}, t('pauses'))), el('div', { class: 'pan scroll', 'data-k': 'pausing' },
    hint(t('pauses_hint')),
    slider('floor', t('pauses_floor'), { from: floor.from, to: floor.to, value: gaps.floor, zero: -40, step: 1, shown: v => t('db', number(v)), live: floor => wish({ floor }), done: floor => wish({ floor }) }),
    slider('least', t('pauses_least'), { from: least.from, to: 5e6, value: gaps.least, zero: 1e6, step: 100_000, shown: v => t('seconds', number(v / 1e6, 1)), live: least => wish({ least }), done: least => wish({ least }) }),
    el('p', { class: 'num', role: 'status', 'data-k': 'found' }),
    row(small('pauses-no', t('cancel'), pausing, { kind: 'plain' }), small('pauses-go', t('remove'), unpause)))))
  found()
}
const unpause = async () => {
  const n = gaps.found.length
  if (!await run('pauses', { floor: gaps.floor, least: gaps.least, ...(chosen() && { piece: deck.piece }) })) return
  if (gaps) pausing()
  say(t('pauses_done', number(n)))
}
/** Un silenzio dov'è il cursore. */
const quiet = near => menu(near, [0.5, 1, 2, 3, 5, 10].map(s => ({ label: t('seconds', number(s, 1)), act: () => void run('silence', { at: deck.at, length: s * 1e6 }) })))

// ---------------------------------------------------------------- i comandi

const letGo = () => {
  if (gaps) {
    pausing()
    return true
  }
  if (!deck.span && !chosen() && deck.from == null) return false
  deck.piece = deck.span = deck.from = null
  deck.marked()
  return true
}
/** Il tratto segnato, o quello del pezzo scelto; se non c'è niente lo dice. */
function span() {
  if (deck.span) return { from: deck.span[0], to: deck.span[1] }
  const i = pieces().indexOf(chosen())
  if (i >= 0) return { from: starts()[i], to: starts()[i + 1] }
  say(t('nothing_chosen'))
  return null
}
const split = () => run('split', { at: deck.at })
function from() {
  deck.span = deck.span && deck.at < deck.span[1] ? [deck.at, deck.span[1]] : null
  deck.from = deck.span ? null : deck.at
  deck.piece = null
  deck.marked()
}
function to() {
  const a = deck.from ?? deck.span?.[0] ?? 0
  deck.from = null
  deck.span = a === deck.at ? null : [Math.min(a, deck.at), Math.max(a, deck.at)]
  deck.piece = null
  deck.marked()
}
async function keep() {
  if (!deck.span) return
  const [from, to] = deck.span
  if (!await run('keep', { from, to })) return
  letGo()
  seek(0)
}
const copy = async () => {
  const s = span()
  if (s && await run('copy', s)) say(t('copied'))
}
const paste = async () => {
  if (!edit.state.copied) return say(t('nothing_copied'))
  if (await run('paste', { at: deck.at })) letGo()
}
async function remove() {
  const s = span()
  if (!s) return
  if (!await (deck.span ? run('cut', s) : run('remove', { pieces: [deck.piece] }))) return
  letGo()
  seek(s.from)
}
const addSounds = near => add(near, limits('add', 'files').most, files => run('add', { files, at: deck.at }), { title: t('add_audio'), fits: sounds, accept: 'audio/*' })

const how = { format: null }
const saveAs = guard(async () => {
  const r = await edit.session.ask('formats')
  if (!r || r.missing) return say(t('sound_missing'), { bad: true })
  const all = r.formats
  how.format = all.some(f => f.name === how.format) ? how.format : r.like
  const name = el('input', { class: 'txt', maxlength: 200, 'aria-label': t('name') })
  const box = el('div', { class: 'pan flat' })
  let typed = false
  name.addEventListener('input', () => { typed = true })
  const show = () => {
    const f = all.find(x => x.name === how.format)
    if (!typed) name.value = f.title
    swap(box, chips('format', t('save_as'), all.map(x => [x.name, x.extension.toUpperCase()]), f.name, format => {
      how.format = format
      show()
    }), hint(t(`${f.extension}_detail`)), hint(t('sound_save', clock(length()), size(f.bytes))),
    f.name === 'WAV' ? hint(t('wav_plain')) : edit.state.chapters.length > 0 && hint(t(f.name === 'M4A' ? 'chapters_kept' : 'chapters_elsewhere')), hint(t('edit_save_where')))
  }
  show()
  if (!await question(t('save_as'), [el('label', {}, t('name'), name), box], t('save'))) return
  return save({ format: how.format, name: typed && name.value.trim() || null })
})

/** Il capitolo prima o dopo, o senza capitoli il taglio. */
function jump(way) {
  const all = edit.state.chapters.length ? edit.state.chapters.map(c => c.at) : starts()
  // appena cominciato uno, si va a quello prima
  const at = way > 0 ? all.find(x => x > deck.at + 1000) : all.findLast(x => x < deck.at - 2_000_000 * speed())
  seek(at ?? (way > 0 ? length() : 0))
}

// su un cursore le frecce muovono lui
const arrow = (key, name, run) => ({ key, get name() { return name && t(name) }, run: e => e.target.closest?.('input, [role=radio]') ? false : run(), free: true })
const named = (key, name, run, more) => ({ key, get name() { return t(name) }, run, ...more })
begin({
  kind: 'audio', build, draw, picture() {},
  lock() {
    silent()
    tools()
    side()
    waves.paint()
  },
  bar: () => [], more: off => [{ sign: 'Save', label: t('save_as'), key: 'Ctrl+S', off, act: saveAs }, { sign: 'Add', label: t('add_audio'), off, act: () => addSounds(document.querySelector('[data-k=add]')) }],
  under: s => [clock(length(), false), s.changed && t('sound_draft')].filter(Boolean).join(' · '),
  foot: () => [el('span', { class: 'num' }, `${t('pieces')}: ${number(pieces().length)}`), el('span', { class: 'here cut' }, t('sound_here'))],
  save: saveAs, saveAs, drop: () => waves?.drop(), escape: letGo,
  keys: [
    named('Space', 'play', listen, { free: true }), arrow('ArrowLeft', 'back_seconds', () => skip(-15)), arrow('ArrowRight', 'on_seconds', () => skip(15)), arrow('Shift+ArrowRight', 'edit_second', () => skip(1)), arrow('Shift+ArrowLeft', null, () => skip(-1)),
    arrow('ArrowUp', 'previous_chapter', () => jump(-1)), arrow('ArrowDown', 'next_chapter', () => jump(1)),
    named('S', 'split', () => void split()), named('I', 'span_from', from), named('O', 'span_to', to), named('Ctrl+C', 'copy', () => void copy()), named('Ctrl+V', 'paste', () => void paste()), named('Delete', 'remove', () => void remove()),
    named(['+', '=', 'Ctrl++', 'Ctrl+='], 'zoom_in', () => waves.by(1.5), { free: true }), named(['-', 'Ctrl+-'], 'zoom_out', () => waves.by(1 / 1.5), { free: true }), named(['0', 'Ctrl+0'], 'whole', () => waves.whole(), { free: true }),
  ],
})
