// Dove stanno le cose: spostare un livello, ritagliare, cambiare le misure. I conti sono quelli di PhotoTouches.kt e SizePanels.kt.
import { t, el, say } from '/base.js'
import { edit, run, live, cancel, limits } from './shell.js'
import { chips, seg, hint, small, act, slider, number, degrees } from './controls.js'
import { button } from './icons.js'
import { desk, project, layer, choose, pathOf } from './hand.js'
import { moveBy, scaleBy, turnBy, then, apply, about, zoomOf, degreesOf, around, middle, every, find, shownIn, corners, bounds, holds, snap, Crop } from './model.js'
import { draw } from './sight.js'

// quanto lontano dal livello sta il pallino che lo gira, e da quanto vicino si prendono le maniglie, in punti dello schermo
const FAR = 30
const near = e => e.pointerType === 'mouse' ? 12 : 24

/** Un livello che si sta muovendo: dove sta finché il telefono non dice dov'è arrivato. */
let moving = null
const seat = l => {
  const q = l && corners(l)
  return q && moving?.id === l.id ? q.map(p => apply(moving.way, p)) : q
}
const knob = q => {
  const [x, y] = [(q[0][0] + q[1][0]) / 2, (q[0][1] + q[1][1]) / 2]
  const [cx, cy] = [(q[0][0] + q[2][0]) / 2, (q[0][1] + q[2][1]) / 2]
  // un livello schiacciato non dice da che parte è il sopra
  const far = Math.hypot(x - cx, y - cy)
  const [dx, dy] = far > 0.5 ? [(x - cx) / far, (y - cy) / far] : [0, -1]
  return [x + dx * FAR, y + dy * FAR]
}

/** Muove il livello scelto. [only]: solo i livelli che vanno bene, presi da tutto il loro riquadro; [grips]: solo dalle maniglie. */
export function mover({ only, grips } = {}) {
  let way = 'move'
  let held = null
  let from = null
  let center = null
  let last = null
  return {
    cursor: 'move',
    get held() { return held },
    down(at, e, screen) {
      const p = project()
      let l = layer()
      if (only && l && !only(l)) l = null
      from = at
      last = null
      way = 'move'
      const q = l && corners(l)
      const still = l && (l.locked || !shownIn(p, l.id))
      if (q) {
        center = middle(around(q))
        if (!still) {
          const shown = q.map(desk.sight.out)
          const close = s => Math.hypot(s[0] - screen[0], s[1] - screen[1]) <= near(e)
          if (close(knob(shown))) way = 'turn'
          else if (shown.some(close)) way = 'scale'
        }
      }
      if (grips && way === 'move') return false
      if (only && (!q || way === 'move' && (still || !holds(q, at)))) {
        // fuori dal livello scelto si prende quello che c'è lì sotto
        l = every(p.layers).filter(x => only(x) && !x.locked && shownIn(p, x.id) && holds(corners(x), at)).at(-1)
        if (!l) return false
        center = middle(around(corners(l)))
        choose(l.id)
      }
      held = l && corners(l) ? l : null
      return true
    },
    move(at, e, screen) {
      const l = held
      if (!l) {
        // senza un'immagine scelta si sposta la vista
        if (last) desk.sight.pan(screen[0] - last[0], screen[1] - last[1])
        last = screen
        return
      }
      if (l.locked || !shownIn(project(), l.id)) return
      let change
      let guide = null
      if (way === 'move') {
        let [dx, dy] = [at[0] - from[0], at[1] - from[1]]
        // con Maiusc va dritto
        if (e.shiftKey) Math.abs(dx) > Math.abs(dy) ? dy = 0 : dx = 0
        const [x, y, r, b] = around(corners(l))
        // con Alt non si attacca ai bordi
        guide = e.altKey ? null : snap(project(), [x + dx, y + dy, r + dx, b + dy], 8 / desk.sight.zoom)
        // di punti interi, così i colori restano esatti
        change = moveBy(Math.round(dx + (guide?.dx ?? 0)), Math.round(dy + (guide?.dy ?? 0)))
      } else if (way === 'scale') {
        const far = p => Math.hypot(p[0] - center[0], p[1] - center[1])
        change = about(center, scaleBy(Math.min(50, Math.max(0.02, far(at) / Math.max(1, far(from))))))
      } else {
        const angle = p => Math.atan2(p[1] - center[1], p[0] - center[0]) * 180 / Math.PI
        const before = l.picture ? degreesOf(l.picture.place) : 0
        let to = before + angle(at) - angle(from)
        const straight = Math.round(to / 90) * 90
        // vicino al dritto ci si ferma
        if (e.shiftKey) to = Math.round(to / 15) * 15
        else if (Math.abs(to - straight) < 2.5) to = straight
        change = about(center, turnBy(to - before))
      }
      moving = { id: l.id, way: change, guide }
      live('move', { layer: l.id, way: change })
      desk.sight.paint()
    },
    up(at, moved) {
      const l = held
      held = null
      if (l && moved && moving) {
        moving.guide = null
        const mine = moving
        return run('move', { layer: l.id, way: moving.way }).finally(() => {
          if (moving === mine) moving = null
          desk.sight.paint()
        })
      }
      if (l && moved) return say(t(l.locked ? 'locked_detail' : 'hidden_detail'), { bad: true })
      if (!moved && !only) touched(at)
    },
    cancel() {
      if (moving) cancel()
      moving = held = null
      desk.sight.paint()
    },
  }
}

/** Sceglie il livello che si vede in quel punto: lo sa il telefono, che guarda anche dove è trasparente. */
async function touched(at) {
  const p = project()
  if (at[0] < 0 || at[1] < 0 || at[0] >= p.width || at[1] >= p.height) return
  const hit = await edit.session.ask('point', { x: at[0], y: at[1] })
  if (hit?.layer && find(project(), hit.layer)) choose(hit.layer)
}

/** Senza uno strumento in mano: trascinando si sposta la vista, un clic sceglie il livello. */
export const looker = {
  cursor: 'grab',
  down() {},
  move(at, e, screen) {
    if (this.last) desk.sight.pan(screen[0] - this.last[0], screen[1] - this.last[1])
    this.last = screen
  },
  up(at, moved) {
    this.last = null
    if (!moved) touched(at)
  },
  cancel() { this.last = null },
}

/** Il riquadro del livello scelto con le maniglie, e le guide a cui si è fermato. */
export function handles(sight, l = layer()) {
  if (!l || !shownIn(project(), l.id)) return []
  const q = seat(l)?.map(sight.out)
  if (!q) return []
  const out = [draw('path', { d: pathOf(q, true), class: 'frame-back' }), draw('path', { d: pathOf(q, true), class: 'frame' })]
  const g = moving?.guide
  if (g?.x != null) out.push(draw('path', { d: `M${sight.out([g.x, 0])[0]} 0V${sight.box.clientHeight}`, class: 'guide' }))
  if (g?.y != null) out.push(draw('path', { d: `M0 ${sight.out([0, g.y])[1]}H${sight.box.clientWidth}`, class: 'guide' }))
  if (l.locked) return out
  const k = knob(q)
  out.push(draw('path', { d: `M${(q[0][0] + q[1][0]) / 2} ${(q[0][1] + q[1][1]) / 2}L${k[0]} ${k[1]}`, class: 'frame' }))
  for (const [cx, cy] of [...q, k]) out.push(draw('circle', { cx, cy, r: 6, class: 'handle' }))
  return out
}

/** Di un poco, coi tasti o coi pulsanti. */
export function nudge(x, y) {
  const l = layer()
  if (!l || !corners(l) || l.locked || !shownIn(project(), l.id)) return false
  run('move', { layer: l.id, way: moveBy(Math.round(x), Math.round(y)) })
}

export const move = {
  panel() {
    const p = project()
    const l = layer()
    const b = l && bounds(l)
    const first = hint(t('move_detail'))
    if (!b) return [first, hint(t('move_none'))]
    if (l.locked) return [first, hint(t('locked_detail'))]
    if (!shownIn(p, l.id)) return [first, hint(t('hidden_detail'))]
    const c = middle(b)
    const pace = Math.max(1, Math.floor(Math.max(p.width, p.height) / 400))
    const step = way => run('move', { layer: l.id, way })
    const place = l.picture?.place
    const both = (k, label, more, make) => slider(k, t(label), { ...more, live: v => { const way = make(v); moving = { id: l.id, way }; live('move', { layer: l.id, way }); desk.sight.paint() }, done: v => run('move', { layer: l.id, way: make(v) }).finally(() => { moving = null; desk.sight.paint() }) })
    return [first, el('div', { class: 'row wrap' }, act('left', 'Left', t('move_left'), () => nudge(-pace, 0)), act('right', 'Right', t('move_right'), () => nudge(pace, 0)), act('up', 'Up', t('move_up'), () => nudge(0, -pace)), act('down', 'Down', t('move_down'), () => nudge(0, pace)),
      act('quarter', 'Rotate', t('rotate'), () => step(about(c, [0, -1, 0, 1, 0, 0]))), act('flip', 'Mirror', t('mirror'), () => step(about(c, [-1, 0, 0, 0, 1, 0])))),
    el('div', { class: 'row wrap' }, small('center', t('center'), () => nudge(p.width / 2 - c[0], p.height / 2 - c[1])), small('cover', t('fill'), () => step(then(then(moveBy(-c[0], -c[1]), scaleBy(Math.max(p.width / (b[2] - b[0]), p.height / (b[3] - b[1])))), moveBy(p.width / 2, p.height / 2))))),
    place && both('scale', 'scale', { from: -5, to: 3, value: Math.log2(zoomOf(place)), zero: 0, step: 0.01, shown: v => t('percent', number(2 ** v * 100)) }, v => about(c, scaleBy(2 ** v / zoomOf(place)))),
    place && both('turned', 'turn', { from: -180, to: 180, value: degreesOf(place), zero: 0, step: 0.1, shown: degrees(1) }, v => about(c, turnBy(v - degreesOf(place))))]
  },
  touch: mover(),
  over: sight => handles(sight),
}

// ---------------------------------------------------------------- ritaglio

let cropping = null
const now = () => {
  const p = project()
  return cropping?.w === p.width && cropping.h === p.height ? cropping : cropping = new Crop(p.width, p.height)
}
const recrop = c => {
  cropping = c
  desk.sight.tilt = c.angle
  desk.sight.paint()
}
const GRIPS = [[-1, -1], [0, -1], [1, -1], [1, 0], [1, 1], [0, 1], [-1, 1], [-1, 0], [0, 0]]
let grip = null

export async function applyCrop() {
  const c = now()
  if (c.untouched) return
  await run('crop', { angle: c.angle, box: c.box })
  cropping = null
  desk.sight.tilt = 0
  desk.draw()
}

export const crop = {
  enter() {
    cropping = null
    desk.sight.whole()
  },
  leave() {
    cropping = null
    desk.sight.tilt = 0
    desk.sight.look()
  },
  /** Con Esc si torna a com'era, prima di lasciare lo strumento. */
  back() {
    if (now().untouched) return false
    cropping = null
    desk.sight.tilt = 0
    desk.draw()
    return true
  },
  panel() {
    const c = now()
    const go = next => { recrop(next); desk.draw() }
    const size = () => t('size_of', c.out[0], c.out[1])
    const out = el('strong', { class: 'num grow' }, size())
    const ready = button(t('apply'), applyCrop, { kind: 'main', key: 'Enter', off: c.untouched, name: 'crop-apply' })
    crop.shown = () => { out.textContent = t('size_of', ...now().out); ready.disabled = now().untouched }
    const ratio = c.shape === '43' || c.shape === '169'
    return [hint(t('edit_crop')), chips('shape', t('crop'), [['free', t('shape_free')], ['original', t('shape_original')], ['1', '1:1'], ['43', c.tall ? '3:4' : '4:3'], ['169', c.tall ? '9:16' : '16:9']], c.shape, s => go(c.shaped(s))),
      el('div', { class: 'row' }, act('crop-turn', 'Rotate', t('rotate'), async () => { await run('turn'); crop.back(); cropping = null; desk.draw() }), act('crop-flip', 'Mirror', t('mirror'), () => run('mirror')),
        act('crop-swap', 'FlipShape', t('swap_shape'), () => go(c.shaped(c.shape, !c.tall)), { off: !ratio }), out), slider('straighten', t('straighten'), { from: -45, to: 45, value: c.angle, zero: 0, step: 0.1, shown: degrees(1), live: v => { recrop(now().with({ angle: Math.round(v * 10) / 10 })); crop.shown() } }), ready]
  },
  touch: {
    down(at, e, screen) {
      const [l, t, r, b] = now().frame
      const [[x, y], [X, Y]] = [desk.sight.out([l, t]), desk.sight.out([r, b])]
      const reach = near(e)
      const on = (v, low, high) => v > low - reach && v < high + reach
      if (!on(screen[0], x, X) || !on(screen[1], y, Y)) return false
      // si prende la maniglia più vicina; lontano da tutte, il riquadro intero
      const side = (v, low, high) => Math.abs(v - low) <= reach && Math.abs(v - low) <= Math.abs(v - high) ? -1 : Math.abs(v - high) <= reach ? 1 : 0
      grip = { at: [side(screen[0], x, X), side(screen[1], y, Y)], start: now().frame, before: now(), from: at }
    },
    move(at) {
      const c = grip.before
      recrop(c.with({ box: c.dragged(grip.start, ...grip.at, at[0] - grip.from[0], at[1] - grip.from[1]) }))
      crop.shown?.()
    },
    up(_, moved) { if (moved) desk.draw() },
    cancel() { recrop(grip.before); desk.draw() },
    hover(_, screen) {
      if (!screen) return
      const [l, t, r, b] = now().frame
      const [[x, y], [X, Y]] = [desk.sight.out([l, t]), desk.sight.out([r, b])]
      const side = (v, low, high) => Math.abs(v - low) < 12 ? -1 : Math.abs(v - high) < 12 ? 1 : 0
      const [a, c] = [side(screen[0], x, X), side(screen[1], y, Y)]
      desk.sight.box.style.cursor = a && c ? a === c ? 'nwse-resize' : 'nesw-resize' : a ? 'ew-resize' : c ? 'ns-resize' : 'move'
    },
  },
  over(sight) {
    const [l, t, r, b] = now().frame
    const [[x, y], [X, Y]] = [sight.out([l, t]), sight.out([r, b])]
    const [w, h] = [X - x, Y - y]
    const thirds = [1, 2].map(i => `M${x + w * i / 3} ${y}V${Y}M${x} ${y + h * i / 3}H${X}`).join('')
    return [draw('path', { d: `M0 0H${sight.box.clientWidth}V${sight.box.clientHeight}H0ZM${x} ${y}V${Y}H${X}V${y}Z`, class: 'outside' }), draw('path', { d: thirds, class: 'thirds' }), draw('path', { d: `M${x} ${y}H${X}V${Y}H${x}Z`, class: 'frame' }),
      ...GRIPS.slice(0, 8).map(([gx, gy]) => draw('circle', { cx: x + w * (gx + 1) / 2, cy: y + h * (gy + 1) / 2, r: gx && gy ? 7 : 5, class: 'handle' }))]
  },
}

// ---------------------------------------------------------------- misure

const ANCHORS = ['top_left', 'top', 'top_right', 'left', 'center', 'right', 'bottom_left', 'bottom', 'bottom_right']
// quanti punti può avere un'immagine: lo stesso numero dell'app
const POINTS = 120_000_000
let canvas = false
let anchor = 4

export const size = {
  panel() {
    const p = project()
    const most = limits('resize', 'width').to
    const field = (k, label, value) => el('input', { class: 'txt num', type: 'text', inputmode: 'numeric', maxlength: 5, 'data-k': k, 'aria-label': t(label), value })
    const [w, h] = [field('width', 'width', p.width), field('height', 'height', p.height)]
    const warn = el('p', { class: 'hint t-warm', role: 'status' })
    const go = el('button', { class: 'b main', 'data-k': 'size-apply' }, t('apply'))
    const check = () => {
      const [a, b] = [+w.value, +h.value]
      const fits = a >= 1 && b >= 1 && a <= most && b <= most && a * b <= POINTS
      warn.textContent = fits || !a || !b ? '' : t('size_limit', number(most), number(POINTS / 1e6))
      go.disabled = !fits || a === p.width && b === p.height
      for (const x of [w, h]) x.setAttribute('aria-invalid', `${!fits}`)
    }
    const typed = (x, other, k) => x.addEventListener('input', () => {
      x.value = x.value.replace(/\D/g, '')
      // le proporzioni restano: l'altro lato segue
      if (!canvas && +x.value) other.value = Math.max(1, Math.round(x.value * k))
      check()
    })
    typed(w, h, p.height / p.width)
    typed(h, w, p.width / p.height)
    check()
    const box = el('div', { class: 'anchor', role: 'radiogroup', 'aria-label': t('canvas') })
    for (const [i, name] of ANCHORS.entries()) {
      const label = t(`anchor_${name}`)
      box.append(el('button', { type: 'button', role: 'radio', 'aria-checked': `${i === anchor}`, tabindex: i === anchor ? 0 : -1, 'aria-label': label, title: label, 'data-k': `anchor:${i}`, onclick: () => pick(i) }))
    }
    const pick = i => {
      anchor = i
      for (const [n, b] of [...box.children].entries()) {
        b.setAttribute('aria-checked', `${n === i}`)
        b.tabIndex = n === i ? 0 : -1
      }
      box.children[i].focus()
    }
    box.addEventListener('keydown', e => {
      const [x, y] = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key] ?? [0, 0]
      if (!x && !y) return
      e.preventDefault()
      pick(Math.min(2, Math.max(0, anchor % 3 + x)) + 3 * Math.min(2, Math.max(0, Math.floor(anchor / 3) + y)))
    })
    return [hint(t('size_detail')), seg('canvas', t('size'), [[false, t('resize')], [true, t('canvas')]], canvas, v => { canvas = v; desk.draw() }), hint(t(canvas ? 'canvas_detail' : 'resize_detail')), el('form', { class: 'pan flat', onsubmit: e => {
      e.preventDefault()
      if (!go.disabled) run(canvas ? 'canvas' : 'resize', { width: +w.value, height: +h.value, ...(canvas && { anchor }) })
    } }, el('div', { class: 'pair' }, el('label', {}, t('width'), w), el('label', {}, t('height'), h)), warn, canvas && el('div', { class: 'row' }, box, el('p', { class: 'hint grow' }, t('anchor'))), go)]
  },
  touch: null,
}
