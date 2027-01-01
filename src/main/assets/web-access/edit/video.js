// La pagina che modifica i video: l'anteprima e la colonna di quello che è scelto, gli strumenti, e sotto la striscia delle tracce.
import { t, el, question, say, liked } from '/base.js'
import { edit, begin, run, locked, foot } from './shell.js'
import { icon, button } from './icons.js'
import { swap, act, arrows, number } from './controls.js'
import { edged, wholeBox, insetBox, tag } from './marks.js'
import { desk } from './hand.js'
import { bench, project, plan, chosen, passing, isPiece, running, file, clock, seconds, placeOf, colorOf, tinted, nameOf, choose, hovered, seek, inside, timeIn, tidyUp } from './bench.js'
import { topAt, stack, lookAt, letter, B, FRAME, SECOND, SHORTEST } from './montage.js'
import { Screen } from './screen.js'
import { Strip } from './strip.js'
import { thumb, aspectOf } from './thumbs.js'
import { effectsPanel, near } from './effects.js'
import { pairPanel, pairTouch, pairThere, pairSeen } from './pair.js'
import { shapes, shaping, look, shapesTouch, shapesSeen } from './zones.js'
import { editPanel, soundPanel, musicPanel, passagePanel, wholePanel, moveMenu } from './piece.js'
import { addText, wordsPanel, wordsTouch, wordsSeen, wordsAt, around } from './words.js'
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
  bench.view.prepare()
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
/** C'è qualcosa da trascinare sull'immagine, o coi cursori. */
bench.movable = () => !locked() && !!(mover() || plan().titles.some(x => inside(x)) || plan().overs.some(x => inside(x)))

function inspector() {
  const x = chosen()
  const p = passing()
  const head = (picture, name, more) => el('div', { class: 'about' }, picture, el('div', { class: 'grow' }, el('strong', { class: 'cut', title: name }, name), el('small', {}, more)), act('leave', 'Close', t('edit_let_go'), () => choose(null), { key: 'Esc' }))
  const sign = name => el('span', { class: 'th adj' }, icon(name))
  // di che cosa si tratta: la traccia, il nome e da quando a quando, col colore che ha nella striscia
  const chosenHead = picture => {
    const place = x.second ? t('track', `${letter(0)} + ${letter(B)}`) : placeOf(x)
    const e = head(picture, `${place} · ${nameOf(x)}`, `${t('from_to', clock(x.at, 1), clock(x.until, 1))} · ${seconds(x.length)}`)
    e.classList.add('of')
    return tinted(e, colorOf(x))
  }
  const pane = (k, inside) => el('div', { class: 'pan scroll', 'data-k': `panel:${k}` }, ...inside.flat(3).filter(Boolean))
  if (p) return [head(sign('Passage'), t('transition'), clock(p.at, 1)), pane(bench.chosen, passagePanel())]
  if (x?.kind === 'title') return [chosenHead(sign('Words')), pane(x.id, wordsPanel())]
  if (x?.kind === 'sound') return [chosenHead(sign(x.recorded ? 'Wave' : 'Music')), pane(x.id, musicPanel())]
  const span = bench.span
  if (!x && !span) return [el('div', { class: 'about' }, sign('Film'), el('div', { class: 'grow' }, el('strong', { class: 'cut' }, t('edit_whole')), el('small', {}, `${clock(plan().length)} · ${t('edit_pieces', plan().clips.length + plan().overs.length)}`))), pane('whole', wholePanel())]
  let about
  if (span) about = head(sign('Span'), t('edit_span'), `${clock(span.from, 1)} – ${clock(span.to, 1)} · ${seconds(span.to - span.from)}`)
  else {
    const c = el('canvas', { 'aria-hidden': 'true' })
    const shown = el('span', { class: 'th' }, c)
    c.style.aspectRatio = `${aspectOf(x)}`
    about = chosenHead(shown)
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
  bench.onward = false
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

/** Quello che c'è nel punto [p] dell'immagine, dal più alto. */
const under = p => [...wordsAt(plan().titles.filter(x => inside(x)), p).map(x => ({ x, part: 'words' })), ...p.every(v => v >= 0 && v <= 1) ? stack(project(), bench.at, p, bench.view.aspect) : []]
/** Chi muove quello che è scelto, se adesso si vede. */
const mover = () => {
  const x = chosen()
  return x?.kind === 'title' ? inside(x) && wordsTouch : pairThere() && pairTouch
}
// dove e quando si è fatto l'ultimo clic: un altro lì stesso passa a quello che sta sotto
let clicked = null
/** La prima volta che si sceglie qualcosa che si può trascinare lo si dice, e poi mai più. */
function hinted() {
  if (liked.get('dragged', false)) return
  liked.set('dragged', true)
  say(t('edit_drag_hint'))
}
bench.hinted = hinted
const TWICE = 450

/** Il mouse sull'immagine: si trascina quello che c'è sotto, un clic lo sceglie. */
const grab = {
  cursor: '',
  /** Che cosa si muoverebbe da [p]: `{ by, x }`; [x] se prima va scelto. */
  find(p) {
    const by = mover()
    if (by && by.grabs(p)) return { by }
    const top = under(p).find(o => o.part !== 'whole')
    if (top) return { by: top.part === 'words' ? wordsTouch : pairTouch, x: top.x }
    // le riprese intere si inquadrano solo da «Due camere»
    return by === pairTouch && bench.tab === 'pair' ? { by } : null
  },
  hover(p, e) {
    const on = p && this.find(p)
    if (on) bench.view.prepare()
    hovered(p && (on?.x ?? (on ? chosen() : under(p)[0]?.x))?.id || null)
    this.cursor = !on ? '' : !on.x && on.by === pairTouch && pairTouch.grabs(p) === 'corner' ? 'nwse-resize' : e?.altKey && on.by === pairTouch ? 'move' : 'grab'
  },
  down(p) {
    this.on = this.find(p)
    if (this.on) bench.view.prepare(true)
    this.from = p
    this.started = false
  },
  move(p, e) {
    if (!this.on) return
    if (!this.started) {
      this.started = true
      if (this.on.x) choose(this.on.x.id, { at: bench.at })
      this.on.by.down(this.from, e)
    }
    this.on.by.move(p, e)
  },
  up(p, moved, e) {
    if (this.started) this.on.by.up(p, moved, e)
    else if (!moved) this.click(p)
    this.on = null
    this.started = false
  },
  cancel() {
    if (this.started) this.on.by.cancel()
    this.on = null
    this.started = false
  },
  click(p) {
    const all = under(p)
    if (!all.length) return choose(null)
    const { frame } = bench.view
    const again = clicked && Math.hypot((p[0] - clicked.p[0]) * frame.clientWidth, (p[1] - clicked.p[1]) * frame.clientHeight) < 6
    const now = performance.now()
    if (again && now - clicked.at < TWICE) return
    const i = again ? all.findIndex(o => o.x.id === bench.chosen) : -1
    clicked = { p, at: now }
    const { id } = all[(i + 1) % all.length].x
    if (id !== bench.chosen) choose(id, { at: bench.at })
    if (all[(i + 1) % all.length].part !== 'whole') hinted()
  },
  twice(p) {
    const top = under(p)[0]
    if (top?.part !== 'words') return
    choose(top.x.id)
    document.querySelector('[data-k=words]')?.focus()
  },
  wheel(p, k) {
    if (mover() === pairTouch && (bench.tab === 'pair' || pairTouch.grabs(p))) pairTouch.wheel(p, k)
  },
  over(w, h) {
    const x = chosen()
    const out = []
    const on = bench.hover !== bench.chosen && plan().all.find(y => y.id === bench.hover)
    if (on && inside(on) && on.kind !== 'sound') {
      const look = on.kind === 'over' || on.second ? lookAt(on, timeIn(on)) : null
      const box = on.kind === 'title' ? around(on, w, h) : look?.layout === 'INSET' ? insetBox(look, w, h) : wholeBox(w, h)
      const second = on.kind === 'clip' && look?.layout === 'INSET'
      out.push(edged('rect', box, colorOf({ ...on, beside: second }), true), tag(on, box, { faint: true, second }))
    }
    const by = mover()
    if (by) out.push(by.over(w, h))
    else if (isPiece(x) && inside(x)) out.push(edged('rect', wholeBox(w, h), colorOf(x)), tag(x, wholeBox(w, h)))
    return out
  },
}
bench.touch = () => bench.tool ?? (shaping() ? shapesTouch : grab)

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
    if (!edit.session.behind) bench.draft = null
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
    named('S', 'split', split), named('I', 'edit_mark', markIn), named('O', 'edit_mark_end', markOut), named('T', 'title_text', addText), named('M', 'edit', () => open('edit')), named('E', 'effects', () => open('effects')), named('A', 'audio', () => open('sound')), named('D', 'pair_title', () => open('pair')), named('Alt', 'edit_alt_key', () => false),
    named('Ctrl+C', 'copy', copy), named('Ctrl+V', 'paste', paste), named(['Delete', 'Backspace'], 'delete', remove), named('Ctrl+ArrowLeft', 'edit_earlier', shift(-0.1 * SECOND)), named('Ctrl+ArrowRight', 'edit_later', shift(0.1 * SECOND)), named('Ctrl+ArrowUp', 'edit_track_up', shift(0, -1)), named('Ctrl+ArrowDown', 'edit_track_down', shift(0, 1)),
    named('N', 'snap', snap, { free: true }), named(['+', '='], 'zoom_in', () => bench.strip.zoom(1.4), { free: true }), named('-', 'zoom_out', () => bench.strip.zoom(0.7), { free: true }), named('0', 'edit_all', () => bench.strip.whole(), { free: true }), named('Ctrl+S', 'export', saveAs),
  ],
})
