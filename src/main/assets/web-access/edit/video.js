// La pagina che modifica i video: l'anteprima e la colonna di quello che è scelto, gli strumenti, e sotto la striscia delle tracce.
import { t, el, question, say } from '/base.js'
import { edit, begin, run, locked, foot } from './shell.js'
import { icon, button } from './icons.js'
import { swap, act, arrows, number } from './controls.js'
import { desk } from './hand.js'
import { bench, project, plan, chosen, passing, isPiece, running, file, clock, seconds, trackName, nameOf, choose, seek, inside, tidyUp } from './bench.js'
import { topAt, FRAME, SECOND, SHORTEST } from './montage.js'
import { Screen } from './screen.js'
import { Strip } from './strip.js'
import { thumb, aspectOf } from './thumbs.js'
import { effectsPanel, near } from './effects.js'
import { pairPanel, pairTouch, pairSeen } from './pair.js'
import { shapes, shaping, look, shapesTouch, shapesSeen } from './zones.js'
import { editPanel, soundPanel, musicPanel, passagePanel, wholePanel, moveMenu } from './piece.js'
import { addText, wordsPanel, wordsTouch, wordsSeen, wordsAt } from './words.js'
import { addMenu, bring } from './more.js'
import { lift } from './adding.js'
import { saveAs } from './exporting.js'

const TABS = { pair: ['pair_title', pairPanel], edit: ['edit', editPanel], effects: ['effects', effectsPanel], sound: ['audio', soundPanel] }

let tools
let side
let zoom
let holding = false
let late = false

function build(box) {
  bench.view = new Screen()
  bench.strip = new Strip()
  bench.strip.zoomed = zoomed
  tools = el('div', { class: 'make' })
  zoom = el('div', { class: 'zoom' })
  side = el('aside', { class: 'side', 'aria-label': t('edit') })
  box.replaceChildren(el('div', { class: 'video' }, bench.view.box, side, el('div', { class: 'tools scroll', role: 'toolbar', 'aria-label': t('edit_tools') }, tools, el('span', { class: 'grow' }), zoom), bench.strip.box))
  side.addEventListener('pointerdown', e => { holding = e.target.type === 'range' })
  const release = () => setTimeout(() => {
    holding = false
    if (late) bench.draw()
  })
  addEventListener('pointerup', release)
  addEventListener('pointercancel', release)
  // un file lasciato sulla pagina non deve farla cambiare
  addEventListener('dragover', e => e.dataTransfer.types.includes('Files') && e.preventDefault())
  addEventListener('drop', e => {
    if (!e.dataTransfer.types.includes('Files')) return
    e.preventDefault()
    if (!locked()) bring([...e.dataTransfer.files], lift)
  })
  queueMicrotask(() => bench.view.look())
}

// ---------------------------------------------------------------- disegnare

/** Ridisegna striscia e pannelli; mentre si tiene un cursore, o si scrive, la colonna aspetta. */
bench.draw = desk.draw = () => {
  if (!edit.state || !side) return
  bench.strip.paint()
  bench.view.tell()
  bench.view.paint()
  buttons()
  foot()
  late = holding || side.contains(document.activeElement) && document.activeElement.matches('textarea') && side.key === keyNow()
  if (late) return
  side.key = keyNow()
  swap(side, ...inspector())
}
// quello che è scelto: cambiando, la colonna è un'altra
const keyNow = () => JSON.stringify([bench.chosen, bench.span, bench.tab])

let resting = 0
/** L'indicatore si è spostato: quello che dipende da dov'è si aggiorna quando si ferma. */
bench.moved = () => {
  clearTimeout(resting)
  resting = setTimeout(() => {
    if (bench.view.mode !== 'still') return
    if (shaping()) look()
    bench.draw()
  }, 120)
}
bench.shut = locked

function inspector() {
  const x = chosen()
  const p = passing()
  const head = (picture, name, more) => el('div', { class: 'about' }, picture, el('div', { class: 'grow' }, el('strong', { class: 'cut', title: name }, name), el('small', {}, more)), act('leave', 'Close', t('edit_let_go'), () => choose(null), { key: 'Esc' }))
  const sign = name => el('span', { class: 'th adj' }, icon(name))
  const pane = (k, inside) => el('div', { class: 'pan scroll', 'data-k': `panel:${k}` }, ...inside.flat(3).filter(Boolean))
  if (p) return [head(sign('Passage'), t('transition'), clock(p.at, 1)), pane(bench.chosen, passagePanel())]
  if (x?.kind === 'title') return [head(sign('Words'), nameOf(x), t('from_to', clock(x.at, 1), clock(x.until, 1))), pane(x.id, wordsPanel())]
  if (x?.kind === 'sound') return [head(sign(x.recorded ? 'Wave' : 'Music'), nameOf(x), `${t('track_sound', x.track)} · ${seconds(x.length)}`), pane(x.id, musicPanel())]
  const span = bench.span
  if (!x && !span) return [el('div', { class: 'about' }, sign('Film'), el('div', { class: 'grow' }, el('strong', { class: 'cut' }, t('edit_whole')), el('small', {}, `${clock(plan().length)} · ${t('edit_pieces', plan().clips.length + plan().overs.length)}`))), pane('whole', wholePanel())]
  let about
  if (span) about = head(sign('Span'), t('edit_span'), `${clock(span.from, 1)} – ${clock(span.to, 1)} · ${seconds(span.to - span.from)}`)
  else {
    const c = el('canvas', { 'aria-hidden': 'true' })
    const shown = el('span', { class: 'th' }, c)
    c.style.aspectRatio = `${aspectOf(x)}`
    about = head(shown, nameOf(x), `${x.kind === 'clip' ? t('edit_piece_of', x.index + 1, plan().clips.length) : trackName(x.track)} · ${seconds(x.length)}`)
    queueMicrotask(() => thumb(c, x, near(x)))
  }
  const tabs = Object.entries(TABS).filter(([k]) => !span || k === 'effects' || k === 'sound')
  const tab = tabs.some(([k]) => k === bench.tab) ? bench.tab : tabs[0][0]
  const row = el('div', { class: 'tabs', role: 'radiogroup', 'aria-label': t('edit') }, ...tabs.map(([k, [name]]) => el('button', { type: 'button', role: 'radio', 'aria-checked': `${k === tab}`, tabindex: k === tab ? 0 : -1, 'data-k': `tab:${k}`, onclick: () => open(k) }, t(name))))
  row.addEventListener('keydown', e => arrows(row, e))
  return [about, row, pane(tab, TABS[tab][1]())]
}

/** Apre una scheda del pezzo; se niente è scelto, di quello che si vede. */
function open(tab) {
  if (tab !== 'edit' && shaping()) shapes(null)
  if (bench.tool) bench.tool = null
  const x = chosen()
  if (!isPiece(x) && !(bench.span && (tab === 'effects' || tab === 'sound'))) {
    // un audio ha già il suo pannello
    if (x?.kind === 'sound' && tab === 'sound') return
    const c = topAt(project(), bench.at)
    if (c) choose(c.id, { tab, at: bench.at })
    return
  }
  bench.tab = tab
  bench.draw()
}

function buttons() {
  const off = locked()
  const x = chosen()
  const b = (k, sign, name, key, go, more = {}) => button(t(name), go, { sign, key, name: k, kind: 'tool', off: off || !plan().clips.length, ...more })
  swap(tools, button(t('add'), e => addMenu(e.currentTarget, addText), { sign: 'Add', name: 'add', kind: 'tool', off }), el('hr'),
    ...x || passing() || running() || bench.span ? [
      !bench.span && !passing() && x?.kind !== 'title' && b('split', 'Split', 'split', 'S', split),
      isPiece(x) && b('edit', 'Edit', 'edit', 'M', () => open('edit')), (isPiece(x) || bench.span) && b('effects', 'Effects', 'effects', 'E', () => open('effects')), (isPiece(x) || bench.span) && b('sound', 'Sound', 'audio', 'A', () => open('sound')),
      (isPiece(x) || x?.kind === 'sound') && b('move-to', 'Layers', 'move_to', null, e => moveMenu(e.currentTarget)), (isPiece(x) || bench.span) && b('copy', 'Copy', 'copy', 'Ctrl+C', copy), b('delete', 'Trash', 'delete', 'Delete', remove), b('leave-it', 'Close', 'edit_let_go', 'Esc', () => choose(null), { off: false }),
    ] : [b('split', 'Split', 'split', 'S', split), b('words', 'Words', 'title_text', 'T', addText)],
    !x && !passing() && b('span', 'Span', bench.mark == null ? 'edit_mark' : 'edit_mark_end', bench.mark == null ? 'I' : 'O', () => bench.mark == null ? markIn() : markOut(), { on: bench.mark != null }), bench.copied && b('paste', 'Paste', 'paste', 'Ctrl+V', paste))
  tools.inert = off
  swap(zoom, act('snap', 'Magnet', t('snap'), snap, { on: bench.snap, key: 'N' }), act('zoom-out', 'Minus', t('zoom_out'), () => bench.strip.zoom(0.7), { key: '-' }), button(t('edit_all'), () => bench.strip.whole(), { name: 'whole', kind: 'small', key: '0', on: bench.strip.all }), act('zoom-in', 'Add', t('zoom_in'), () => bench.strip.zoom(1.4), { key: '+' }))
}
const zoomed = () => document.querySelector('[data-k=whole]')?.setAttribute('aria-pressed', `${bench.strip.all}`)

// ---------------------------------------------------------------- che cosa si fa

function split() {
  const x = chosen()
  if (x?.kind === 'sound') return run('split-sound', { sound: x.id, at: bench.at })
  return run('split', { piece: isPiece(x) ? x.id : null, at: bench.at })
}
function markIn() {
  choose(null)
  bench.mark = bench.at
  bench.draw()
}
function markOut() {
  // senza un inizio vale quello del pezzo che si vede
  const from = bench.mark ?? plan().clips.findLast(c => c.at <= bench.at)?.at ?? 0
  const [a, b] = [Math.min(from, bench.at), Math.max(from, bench.at)]
  if (b - a < SHORTEST) return say(t('edit_mark_short'), { bad: true })
  choose(null)
  bench.span = { from: a, to: b }
  bench.tab = 'effects'
  bench.draw()
}
async function copy() {
  const x = chosen()
  const done = bench.span ? await run('copy', bench.span) : x?.kind === 'clip' ? await run('copy', { from: x.at, to: x.until }) : x?.kind === 'over' ? await run('copy-piece', { piece: x.id }) : say(t('edit_choose_piece'))
  if (!done) return
  bench.copied = true
  say(t('edit_copied'))
  bench.draw()
}
async function paste() {
  if (!bench.copied) return say(t('edit_nothing_copied'))
  if (!await run('paste', { at: bench.at })) return
  bench.copied = false
  bench.draw()
}
function remove() {
  const x = chosen()
  const r = running()
  if (r) return run('remove-effect', { over: r.over, from: r.at, to: r.until, effect: r.effect.kind })
  if (bench.span) return run('delete', bench.span)
  if (passing()) return passing().transition && run('transition', { piece: passing().id })
  if (isPiece(x)) return run('remove', { piece: x.id })
  if (x) return x.kind === 'sound' ? run('remove-sound', { sound: x.id }) : run('remove-text', { title: x.id })
  say(t('edit_choose_piece'))
}
function snap() {
  bench.snap = !bench.snap
  bench.draw()
}
async function rename() {
  const field = el('input', { class: 'txt', maxlength: 200, 'aria-label': t('name'), value: edit.state.title })
  const answer = question(t('rename'), [el('label', {}, t('name'), field)], t('save'))
  field.select()
  if (await answer && field.value.trim()) await run('rename', { name: field.value.trim() })
}

// ---------------------------------------------------------------- il mouse sull'anteprima

// un clic sceglie la scritta o il pezzo che si vede lì
const pick = {
  down() {},
  up(p, moved) {
    if (moved || shaping()) return
    const title = wordsAt(plan().titles.filter(x => inside(x)), p)
    const x = title ?? topAt(project(), bench.at)
    if (x && x.id !== bench.chosen) choose(x.id, { at: bench.at })
  },
}
let holds = null
const words = { ...wordsTouch, down: (p, e) => { holds = wordsTouch.down(p, e) === false ? pick : wordsTouch }, move: (p, e) => holds.move?.(p, e), up: (p, m, e) => holds.up(p, m, e), cancel: () => holds?.cancel?.() }
bench.touch = () => {
  if (bench.tool) return bench.tool
  if (shaping()) return shapesTouch
  const x = chosen()
  if (x?.kind === 'title') return words
  return bench.tab === 'pair' && isPiece(x) && pairTouch() || pick
}

// ---------------------------------------------------------------- tasti

const named = (key, name, run, more) => ({ key, get name() { return t(name) }, run, ...more })
// le frecce muovono anche cursori, schede ed elenchi: lì valgono per loro
const busy = e => e.target.closest?.('input, [role=radio], [role=slider], [role=menuitem]')
const step = by => e => busy(e) ? false : bench.view.step(by)
const jump = by => e => busy(e) ? false : bench.view.jump(by)
const shift = (by, tracks) => e => busy(e) ? false : void bench.strip.nudge(by, tracks)

let seen = null
begin({
  kind: 'video', build,
  draw(s) {
    bench.draft = null
    pairSeen()
    shapesSeen()
    wordsSeen()
    tidyUp()
    // il primo sguardo è già partito con la pagina; poi, a ogni modifica, il telefono manda da sé l'immagine nuova
    if (seen !== null && seen !== s.revision) bench.view.changed()
    seen = s.revision
    look()
    bench.draw()
  },
  picture: (about, bytes) => bench.view.picture(about, bytes),
  lock(on) {
    side.inert = on
    document.querySelector('.video').classList.toggle('locked', on)
    bench.draw()
  },
  bar: off => [button(t('export'), saveAs, { sign: 'Upload', name: 'export', kind: 'main', key: 'Ctrl+S', off: off || !plan().clips.length })],
  more: off => [{ sign: 'Edit', label: t('rename'), off, act: rename }, { sign: 'Add', label: t('add'), off, act: () => addMenu(document.querySelector('[data-k=add]'), addText) }],
  under: s => `${clock(s.length)} · ${t('edit_saved_by_itself')}`,
  foot: () => [el('span', { class: 'num' }, t('edit_pieces', plan().clips.length + plan().overs.length)), plan().titles.length > 0 && el('span', { class: 'num' }, t('edit_texts', number(plan().titles.length)))].filter(Boolean),
  drop: () => bench.strip?.drop() || bench.view?.drop(),
  escape() {
    if (bench.tool) bench.tool = null
    else if (shaping()) return shapes(null), true
    else if (bench.mark != null || bench.span) bench.mark = bench.span = null
    else if (bench.chosen) return choose(null), true
    else return false
    bench.draw()
    return true
  },
  keys: [
    named('Space', 'play', () => bench.view.toggle(), { free: true }), named('Shift+Space', 'review', () => bench.view.review(), { free: true }), named('F', 'full', () => bench.view.fill(), { free: true }),
    named('ArrowLeft', 'edit_frame_back', step(-FRAME), { free: true }), named('ArrowRight', 'edit_frame_on', step(FRAME), { free: true }), { key: 'Shift+ArrowLeft', run: step(-SECOND), free: true }, { key: 'Shift+ArrowRight', run: step(SECOND), free: true },
    named('ArrowUp', 'previous_edit', jump(-1), { free: true }), named('ArrowDown', 'next_edit', jump(1), { free: true }), { key: 'Home', run: e => busy(e) ? false : seek(0), free: true }, { key: 'End', run: e => busy(e) ? false : seek(plan().length), free: true },
    named('S', 'split', split), named('I', 'edit_mark', markIn), named('O', 'edit_mark_end', markOut), named('T', 'title_text', addText), named('M', 'edit', () => open('edit')), named('E', 'effects', () => open('effects')), named('A', 'audio', () => open('sound')), named('D', 'pair_title', () => open('pair')),
    named('Ctrl+C', 'copy', copy), named('Ctrl+V', 'paste', paste), named(['Delete', 'Backspace'], 'delete', remove), named('Ctrl+ArrowLeft', 'edit_earlier', shift(-0.1 * SECOND)), named('Ctrl+ArrowRight', 'edit_later', shift(0.1 * SECOND)), named('Ctrl+ArrowUp', 'edit_track_up', shift(0, -1)), named('Ctrl+ArrowDown', 'edit_track_down', shift(0, 1)),
    named('N', 'snap', snap, { free: true }), named(['+', '='], 'zoom_in', () => bench.strip.zoom(1.4), { free: true }), named('-', 'zoom_out', () => bench.strip.zoom(0.7), { free: true }), named('0', 'edit_all', () => bench.strip.whole(), { free: true }), named('Ctrl+S', 'export', saveAs),
  ],
})
