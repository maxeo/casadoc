// «Disegna» e «Testo», e il contagocce che prende un colore dalla foto.
import { t, el, say, question } from '/base.js'
import { edit, run, live } from './shell.js'
import { chips, hint, part, row, small, slider, toggle, colors, hex, rgb, number } from './controls.js'
import { desk, hand, project, layer, choose, nib, trail, ring, ghost } from './hand.js'
import { every, artOf, shownIn, moveBy, then, inverse, zoomOf } from './model.js'
import { mover, handles } from './place.js'
import { draw as svg } from './sight.js'

// ---------------------------------------------------------------- il contagocce

/** Il pulsante «Prendi dalla foto» per il colore [k]: il prossimo clic sulla foto lo dà a [use]. */
export function dropper(k, use) {
  const on = hand.dropper?.k === k
  return small(`${k}:drop`, t('dropper'), () => {
    hand.dropper = on ? null : { k, use }
    desk.draw()
  }, { sign: 'Dropper', on })
}
export const dropping = {
  cursor: 'crosshair',
  down() {},
  move() {},
  async up(at) {
    const use = hand.dropper?.use
    const p = project()
    if (!use || at[0] < 0 || at[1] < 0 || at[0] >= p.width || at[1] >= p.height) return
    const hit = await edit.session.ask('point', { x: at[0], y: at[1] })
    if (!hit?.color) return
    hand.dropper = null
    desk.draw()
    use(hit.color)
  },
  cancel() {},
}
const ink = (k, label, now, pick, more) => [part(t(label)), colors(k, t(label), now, pick, { ...more, drop: dropper(k, pick) }), hand.dropper?.k === k && hint(t('edit_dropper'))]

// ---------------------------------------------------------------- disegnare

const PENS = [['BRUSH', 'Brush', 'pen_brush', 'edit_pen_brush'], ['PENCIL', 'Pencil', 'pen_pencil', 'pen_pencil_detail'], ['ERASER', 'Eraser', 'brush_erase', 'pen_eraser_detail'], ['LINE', 'Line', 'pen_line', 'pen_line_detail'], ['ARROW', 'Arrow', 'pen_arrow', 'pen_line_detail'],
  ['RECTANGLE', 'Rectangle', 'pick_rectangle', 'pen_shape_detail'], ['ELLIPSE', 'Oval', 'pick_ellipse', 'pen_shape_detail']]
const freehand = () => ['BRUSH', 'PENCIL', 'ERASER'].includes(hand.pen)
const keep = (name, label, zero, from = 0) => slider(name, t(label), { from, value: hand[name], zero, step: 0.01, live: v => { hand[name] = v; desk.sight.paint() } })
const inkOf = l => artOf(l)?.kind === 'ink' && !l.locked && shownIn(project(), l.id)
const figureOf = l => artOf(l)?.kind === 'figure' ? artOf(l) : null
const wordsOf = l => artOf(l)?.kind === 'words' ? artOf(l) : null

// quanto è grande sull'immagine un punto del testo o della forma
const scaleOf = l => zoomOf(then(inverse(l.picture.made.place), l.picture.place))
const short = () => Math.min(project().width, project().height)

/** I comandi che cambiano una scritta o una forma: uno mentre si trascina, uno alla fine. */
const changes = l => ({ live: art => live('art', { layer: l.id, art }), step: art => run('art', { layer: l.id, art }) })

let points = []
let box = null
let drawing = Promise.resolve()
const grips = mover({ grips: true })
let gripped = false

const figure = ([x, y], [X, Y]) => ({ kind: 'figure', figure: hand.pen, width: X - x, height: Y - y, color: rgb(hand.ink), thick: Math.max(1, nib() / desk.sight.zoom), ...(hand.fill && (hand.pen === 'RECTANGLE' || hand.pen === 'ELLIPSE') && { fill: rgb(hand.fill) }) })
/** La forma disegnata qui, finché non arriva quella del telefono. */
const sketch = (f, [x, y]) => sight => {
  const [[a, b], [c, d]] = [sight.out([x, y]), sight.out([x + f.width, y + f.height])]
  const w = f.thick * sight.zoom
  const look = { stroke: hex(f.color), 'stroke-width': w, fill: f.fill == null ? 'none' : hex(f.fill), 'stroke-linecap': 'round', 'stroke-linejoin': 'round' }
  if (f.figure === 'ELLIPSE') return svg('ellipse', { cx: (a + c) / 2, cy: (b + d) / 2, rx: Math.abs(c - a) / 2, ry: Math.abs(d - b) / 2, ...look })
  if (f.figure === 'RECTANGLE') return svg('path', { d: `M${a} ${b}H${c}V${d}H${a}Z`, ...look })
  const turn = Math.atan2(d - b, c - a)
  const head = f.figure === 'ARROW' ? [0.45, -0.45].map(k => `M${c} ${d}L${c - Math.cos(turn + k) * w * 4} ${d - Math.sin(turn + k) * w * 4}`).join('') : ''
  return svg('path', { d: `M${a} ${b}L${c} ${d}${head}`, ...look })
}

const look = () => hand.pen === 'ERASER' ? { opacity: 0.35 } : { color: hand.ink, opacity: hand.pen === 'PENCIL' ? 1 : hand.density }

function stroke(all) {
  const erasing = hand.pen === 'ERASER'
  const radius = nib() / desk.sight.zoom
  const values = { line: all.flat(), radius, hardness: hand.pen === 'PENCIL' ? 1 : hand.softness, strength: hand.pen === 'PENCIL' ? 1 : hand.density, color: hand.ink, erasing }
  // la prima pennellata fa un livello nuovo: quelle che arrivano intanto devono finire lì
  const done = drawing.then(() => {
    const own = inkOf(layer()) ? layer() : erasing ? every(project().layers).filter(inkOf).at(-1) : null
    if (erasing && !own) return say(t('nothing_drawn'), { bad: true })
    return run('draw', { ...values, layer: own?.id, over: edit.state.selected })
  })
  drawing = done.catch(() => {})
  ghost(trail(all, radius, look()), done)
}

export const draw = {
  panel() {
    const l = layer()
    const f = figureOf(l)
    const first = [chips('pen', t('draw'), PENS.map(([v, sign, name]) => [v, t(name), sign]), hand.pen, v => { hand.pen = v; hand.dropper = null; desk.draw() }), hint(t(PENS.find(x => x[0] === hand.pen)[3]))]
    const own = ink('ink', 'color', hand.ink, c => { hand.ink = c; desk.draw() })
    if (hand.pen === 'PENCIL') return [...first, ...own, keep('fineness', 'thickness', 0.12)]
    if (freehand()) return [...first, ...(hand.pen === 'ERASER' ? [] : own), keep('width', 'brush_size', 0.3), keep('softness', 'hardness', 0.7), keep('density', 'opacity', 1, 0.05), hint(t('edit_size_keys'))]
    if (!f) return [...first, ...own, keep('width', 'thickness', 0.3), ...(hand.pen === 'RECTANGLE' || hand.pen === 'ELLIPSE' ? ink('fill', 'fill_color', hand.fill, c => { hand.fill = c; desk.draw() }, { none: t('color_none') }) : [])]
    const go = changes(l)
    const open = f.figure === 'LINE' || f.figure === 'ARROW'
    const unit = 0.12 * short() / scaleOf(l)
    const thick = make => v => make({ ...f, thick: v * v * unit })
    return [...first, part(t('chosen_shape')), ...ink('art-color', 'color', hex(f.color), c => go.step({ ...f, color: rgb(c) })), slider('art-thick', t('thickness'), { from: open || f.fill == null ? 0.05 : 0, value: Math.min(1, Math.sqrt(f.thick / unit)), zero: 0.25, step: 0.01, live: thick(go.live), done: thick(go.step) }),
      ...(open ? [] : ink('art-fill', 'fill_color', f.fill == null ? null : hex(f.fill), c => go.step({ ...f, fill: c ? rgb(c) : undefined }), { none: f.thick > 0 && t('color_none') })),
      f.figure === 'RECTANGLE' && slider('art-round', t('corners'), { value: f.round ?? 0, zero: 0, step: 0.01, live: round => go.live({ ...f, round }), done: round => go.step({ ...f, round }) }), toggle('art-shadow', t('shadow'), null, f.shadow, shadow => go.step({ ...f, shadow })),
      small('new-shape', t('new_shape'), () => choose(project().layers.find(x => !x.adjust && x.id !== l.id)?.id))]
  },
  touch: {
    cursor: 'crosshair', get fine() { return freehand() },
    down(at, e, screen) {
      gripped = !freehand() && !!figureOf(layer()) && grips.down(at, e, screen) !== false
      if (gripped) return
      if (freehand()) points = [at]
      else box = [at, at]
      this.hover(at, screen)
    },
    move(at, e, screen) {
      if (gripped) return grips.move(at, e, screen)
      if (freehand()) points.push(at)
      else {
        let [dx, dy] = [at[0] - box[0][0], at[1] - box[0][1]]
        // con Maiusc: un quadrato, un cerchio, una linea a 45 gradi
        if (e.shiftKey) {
          const d = Math.max(Math.abs(dx), Math.abs(dy))
          const flat = (hand.pen === 'LINE' || hand.pen === 'ARROW') && Math.min(Math.abs(dx), Math.abs(dy)) < d * 0.41
          ;[dx, dy] = flat ? Math.abs(dx) > Math.abs(dy) ? [dx, 0] : [0, dy] : [Math.sign(dx || 1) * d, Math.sign(dy || 1) * d]
        }
        box = [box[0], [box[0][0] + dx, box[0][1] + dy]]
      }
      this.hover(at, screen)
    },
    up(at, moved) {
      if (gripped) return grips.up(at, moved)
      if (freehand()) {
        const all = points
        points = []
        if (all.length) stroke(all)
        return
      }
      const [a, b] = box
      box = null
      desk.sight.paint()
      if (!moved) return
      const art = figure(a, b)
      const name = PENS.find(x => x[0] === hand.pen)[2]
      ghost(sketch(art, a), run('add-art', { art, way: moveBy(...a), name: t(name), over: edit.state.selected }))
    },
    cancel() {
      if (gripped) grips.cancel()
      points = []
      box = null
      desk.sight.paint()
    },
    hover(_, screen) {
      hand.at = screen ?? null
      desk.sight.paint()
    },
  },
  over: sight => [points.length && trail(points, nib() / sight.zoom, look())(sight), box && sketch(figure(...box), box[0])(sight), ...(freehand() ? hand.at ? ring(hand.at, nib()) : [] : figureOf(layer()) ? handles(sight) : [])],
  leave() { hand.dropper = null },
}

// ---------------------------------------------------------------- scrivere

const FACES = ['PLAIN', 'LIGHT', 'NARROW', 'HEAVY', 'SERIF', 'MONO', 'HAND', 'CURSIVE', 'CAPITALS']

/** La finestra dove si scrive: un testo nuovo nel punto [at], o quello del livello [l] cambiato. */
async function write(at, l) {
  const old = l && wordsOf(l)
  const field = el('textarea', { class: 'txt', rows: 4, maxlength: 2000, required: true, 'aria-label': t('text') }, old?.text ?? '')
  queueMicrotask(() => field.select())
  // Invio va a capo, come sul telefono; con Ctrl si finisce
  field.addEventListener('keydown', e => e.key === 'Enter' && (e.ctrlKey || e.metaKey) && field.form.requestSubmit())
  if (!await question(t(old ? 'text_change' : 'text_new'), [field], t('done'))) return
  const text = field.value.trimEnd()
  if (!text.trim()) return
  if (old) return run('art', { layer: l.id, art: { ...old, text } })
  run('add-art', { art: { kind: 'words', text, size: short() * 0.08, color: rgb(hand.ink), face: 'PLAIN', align: 'CENTER', spacing: 1.1 }, way: moveBy(...at), name: text.trim().split('\n')[0].slice(0, 30), over: edit.state.selected })
}

const letters = mover({ only: l => !!wordsOf(l) })
export const text = {
  panel() {
    const p = project()
    const l = layer()
    const a = wordsOf(l)
    const first = [hint(t('edit_text')), row(a && small('text-change', t('text_change'), () => write(null, l), { kind: 'main' }), small('text-new', t('text_new'), () => write([p.width / 2, p.height / 2])))]
    if (!a) return first
    const go = changes(l)
    const unit = 0.6 * short() / scaleOf(l)
    const sized = make => v => make({ ...a, size: v * v * unit })
    const flag = (k, label) => small(`text-${k}`, t(label), () => go.step({ ...a, [k]: !a[k] }), { on: !!a[k] })
    const spaced = make => v => make({ ...a, spacing: Math.round(v * 100) / 100 })
    return [...first, ...ink('text-color', 'color', hex(a.color), c => go.step({ ...a, color: rgb(c) })), slider('text-size', t('text_size'), { from: 0.05, value: Math.min(1, Math.max(0.05, Math.sqrt(a.size / unit))), zero: 0.37, step: 0.01, live: sized(go.live), done: sized(go.step) }),
      chips('face', t('text'), FACES.map(f => [f, t(`face_${f.toLowerCase()}`)]), a.face, face => go.step({ ...a, face })), row(flag('bold', 'text_bold'), flag('italic', 'text_italic')),
      ...(a.text.includes('\n') ? [chips('align', t('line_spacing'), [['START', t('align_start')], ['CENTER', t('align_center')], ['END', t('align_end')]], a.align, align => go.step({ ...a, align })),
        slider('spacing', t('line_spacing'), { from: 0.7, to: 2, value: a.spacing, zero: 1.1, step: 0.01, shown: v => number(v, 2), live: spaced(go.live), done: spaced(go.step) })] : []),
      slider('outline', t('outline'), { value: a.outline ?? 0, zero: 0, step: 0.01, live: outline => go.live({ ...a, outline }), done: outline => go.step({ ...a, outline }) }), ...(a.outline > 0 ? ink('outline-color', 'outline_color', hex(a.outlineColor ?? 0), c => go.step({ ...a, outlineColor: rgb(c) })) : []),
      ...ink('text-back', 'text_back', a.back == null ? null : hex(a.back), c => go.step({ ...a, back: c ? rgb(c) : undefined }), { none: t('color_none') }), toggle('text-shadow', t('shadow'), null, a.shadow, shadow => go.step({ ...a, shadow }))]
  },
  touch: {
    cursor: 'text',
    down(at, e, screen) { this.held = letters.down(at, e, screen) !== false },
    move(at, e, screen) { if (this.held) letters.move(at, e, screen) },
    up(at, moved) {
      if (this.held) return letters.up(at, moved)
      if (!moved) write(at)
    },
    cancel() { if (this.held) letters.cancel() },
    twice() { if (this.held !== false && wordsOf(layer())) write(null, layer()) },
  },
  over: sight => wordsOf(layer()) ? handles(sight) : [],
  leave() { hand.dropper = null },
}
