// «Due camere»: come stanno insieme la ripresa sotto e quella sopra. Il riquadro e la linea si trascinano sull'immagine, o si muovono coi cursori.
import { t, el } from '/base.js'
import { run, live, cancel } from './shell.js'
import { chips, seg, slider, line, hint, part, small, number, degrees } from './controls.js'
import { draw } from './sight.js'
import { bench, chosen, clock, timeIn, inside } from './bench.js'
import { lookAt, spanAt, paired, inset, ends, lineThrough, sideOf, settled, clamp, elapsedAt, letter } from './montage.js'

let whole = false
// la disposizione mentre la si muove: quella del telefono arriva dopo
let trying = null

const usable = () => {
  const x = chosen()
  return x && paired(x) ? x : null
}
/** Il pezzo, com'è adesso, e il tratto su cui valgono le modifiche, tempi del file. */
function now() {
  const x = usable()
  const time = timeIn(x)
  return { x, look: lookAt(x, time), span: spanAt(x, time, whole) }
}
const values = (at, more) => ({ piece: at.x.id, from: at.span.from, to: at.span.to, ...more })

function change(at, look, moving) {
  trying = moving ? look : null
  bench.view.paint()
  return (moving ? live : run)('look', values(at, { was: at.look, look }))
}

export function pairPanel() {
  const x = usable()
  if (!x) return [hint(t('pair_single'))]
  if (!inside(x)) return [hint(t('pair_outside'))]
  const at = now()
  const { look, span } = at
  const [under, over] = x.kind === 'clip' ? ['A', 'B'] : [letter(0), letter(x.track)]
  const move = (k, label, from, to, zero, more = {}) => slider(`pair-${k}`, t(label), { from, to, value: look[k], zero, step: 0.01, ...more, live: v => change(at, { ...look, [k]: v }, true), done: v => change(at, { ...look, [k]: v }) })
  const shots = { INSET: [0, 1], HALVES: [0, 1], FIRST: [0], SECOND: [1] }[look.layout]
  const both = shots.length === 2
  const zoom = i => {
    const k = i ? 'other' : 'first'
    const f = look[k]
    const set = (n, v, moving) => change(at, { ...look, [k]: { ...f, [n]: v } }, moving)
    const one = (n, label, from, to, zero, shown) => slider(`pair-${k}-${n}`, t(label), { from, to, value: f[n], zero, step: 0.01, shown, live: v => set(n, v, true), done: v => set(n, v) })
    return [part(t('pair_shot', i ? over : under)), one('zoom', 'pair_zoom', 1, 4, 1, v => `${number(v, 1)}×`), f.zoom > 1 && one('x', 'pair_x', 0, 1, 0.5), f.zoom > 1 && one('y', 'pair_y', 0, 1, 0.5)]
  }
  return [
    chips('layout', t('layout'), [['INSET', t('inset')], ['HALVES', t('halves')], ['FIRST', t('only', under)], ['SECOND', t('only', over)]], look.layout, layout => run('layout', values(at, { was: look, layout }))),
    seg('pair-span', t('pair_span'), [[false, t(spanAt(x, timeIn(x)).last ? 'pair_to_end' : 'pair_to_change')], [true, t('pair_whole')]], whole, v => {
      whole = v
      bench.draw()
    }), hint(t('pair_applies', clock(x.at + elapsedAt(x, span.from), 1), clock(x.at + elapsedAt(x, span.to), 1))),
    both && line('swap', 'Swap', t('swap'), null, () => run('swap', values(at))),
    ...(look.layout === 'INSET' ? [part(t('inset')), chips('frame', t('pair_shape'), [['TALL', t('pair_tall')], ['SQUARE', t('pair_square')], ['CIRCLE', t('pair_circle')]], look.shape, frame => run('frame', values(at, { frame }))),
      chips('border', t('pair_border'), [['NONE', t('pair_border_none')], ['WHITE', t('pair_border_white')], ['ACCENT', t('pair_border_accent')]], look.border, border => run('border', values(at, { border }))),
      move('size', 'pair_size', 0.18, 1.2, 0.32), move('x', 'pair_x', 0, 1, 0.78), move('y', 'pair_y', 0, 1, 0.28), look.shape !== 'CIRCLE' && move('corner', 'pair_corners', 0, 1, 0), move('feather', 'pair_feather', 0, 1, 0), move('opacity', 'pair_opacity', 0, 1, 1)] : []),
    ...(look.layout === 'HALVES' ? [part(t('halves')), move('split', 'pair_split', 0.15, 0.85, 0.5), move('tilt', 'pair_tilt', Math.min(-180, look.tilt), Math.max(180, look.tilt), 0, { step: 1, shown: degrees(0) }), move('feather', 'pair_feather', 0, 1, 0)] : []),
    ...shots.flatMap(zoom),
    el('div', { class: 'row wrap' }, small('reset-look', t('pair_reset'), () => run('reset-look', values(at, { layout: look.layout })), { sign: 'Restore' })),
    hint(t(both ? 'edit_pair_mouse' : 'edit_pair_zoom')),
    x.kind === 'clip' && line('separate', 'Apart', t('separate'), t('separate_detail'), () => run('separate', { piece: x.id })),
  ]
}

// ---------------------------------------------------------------- col mouse

/** Quello che si trascina sull'immagine quando è scelto un pezzo con un'altra ripresa; null se non c'è niente da spostare. */
export function pairTouch() {
  const x = usable()
  if (!x || !inside(x)) return null
  return touch
}
let held = null
const CORNERS = [[0, 0], [1, 0], [1, 1], [0, 1]]
const touch = {
  kind: 'pair',
  cursor: 'grab',
  down(p) {
    const at = now()
    const l = at.look
    const { aspect } = bench.view
    const [w, h] = [bench.view.frame.clientWidth, bench.view.frame.clientHeight]
    const close = ([x, y], reach = 14) => Math.hypot((p[0] - x) * w, (p[1] - y) * h) < reach
    const shot = i => ({ at, from: p, move: q => framed(l, i, q[0] - p[0], q[1] - p[1]) })
    if (l.layout === 'INSET') {
      const r = inset(l, aspect)
      const corner = CORNERS.find(([a, b]) => close([r.x + a * r.w, r.y + b * r.h]))
      const far = q => Math.hypot((q[0] - l.x) * aspect, q[1] - l.y)
      if (corner) held = { at, from: p, move: q => ({ ...l, size: clamp(l.size * far(q) / Math.max(0.01, far(p)), 0.18, 5) }) }
      else if (p[0] > r.x && p[0] < r.x + r.w && p[1] > r.y && p[1] < r.y + r.h) held = { at, from: p, settle: true, move: q => ({ ...l, x: clamp(l.x + q[0] - p[0], 0, 1), y: clamp(l.y + q[1] - p[1], 0, 1) }) }
      else held = shot(l.swapped ? 1 : 0)
    } else if (l.layout === 'HALVES') {
      const [a, b] = ends(l, aspect)
      const mid = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]
      const angle = q => Math.atan2(q[1] - mid[1], (q[0] - mid[0]) * aspect) * 180 / Math.PI
      if (close(a, 20) || close(b, 20)) held = { at, from: p, settle: true, move: q => lineThrough(l, mid, l.tilt + angle(q) - angle(p), aspect) }
      else if (near(p, a, b, w, h) < 14) held = { at, from: p, settle: true, move: q => lineThrough(l, [mid[0] + q[0] - p[0], mid[1] + q[1] - p[1]], l.tilt, aspect) }
      else held = shot(sideOf(l, p, aspect))
    } else held = shot(l.layout === 'FIRST' ? 0 : 1)
  },
  move(q) { change(held.at, held.last = held.move(q), true) },
  up(q, moved) {
    const h = held
    held = null
    if (moved && h.last) change(h.at, h.settle ? settled(h.last, bench.view.aspect) : h.last)
  },
  cancel() {
    if (held?.last) cancel()
    held = trying = null
    bench.view.paint()
  },
  // la rotella ingrandisce quello che c'è sotto il mouse
  wheel(p, k) {
    wheeling ??= { at: now(), k: 1, p }
    wheeling.k *= k
    const { at, k: all } = wheeling
    const l = at.look
    const r = l.layout === 'INSET' && inset(l, bench.view.aspect)
    const over = r && wheeling.p[0] > r.x && wheeling.p[0] < r.x + r.w && wheeling.p[1] > r.y && wheeling.p[1] < r.y + r.h
    const i = l.layout === 'HALVES' ? sideOf(l, wheeling.p, bench.view.aspect) : l.layout === 'FIRST' ? 0 : l.layout === 'SECOND' ? 1 : l.swapped ? 1 : 0
    const key = i ? 'other' : 'first'
    const next = over ? { ...l, size: clamp(l.size * all, 0.18, 5) } : { ...l, [key]: { ...l[key], zoom: clamp(l[key].zoom * all, 1, 4) } }
    change(at, next, true)
    clearTimeout(rest)
    rest = setTimeout(() => {
      wheeling = null
      change(at, next)
    }, 300)
  },
  over(w, h) {
    const l = trying ?? now().look
    const { aspect } = bench.view
    if (l.layout === 'INSET') {
      const r = inset(l, aspect)
      const radius = l.shape === 'CIRCLE' ? Math.min(r.w * w, r.h * h) / 2 : Math.min(r.w * w, r.h * h) / 2 * l.corner
      const box = { x: r.x * w, y: r.y * h, width: r.w * w, height: r.h * h, rx: radius }
      return [draw('rect', { ...box, class: 'frame-back' }), draw('rect', { ...box, class: 'frame' }), CORNERS.map(([a, b]) => handle((r.x + a * r.w) * w, (r.y + b * r.h) * h))]
    }
    if (l.layout !== 'HALVES') return []
    const [a, b] = ends(l, aspect)
    const way = { x1: a[0] * w, y1: a[1] * h, x2: b[0] * w, y2: b[1] * h }
    return [draw('line', { ...way, class: 'frame-back' }), draw('line', { ...way, class: 'frame' }), handle(way.x1, way.y1), handle(way.x2, way.y2)]
  },
}
let wheeling = null
let rest = 0
export const handle = (x, y, r = 6) => draw('circle', { cx: x, cy: y, r, class: 'handle' })
const near = (p, a, b, w, h) => {
  const [x, y, ax, ay, bx, by] = [p[0] * w, p[1] * h, a[0] * w, a[1] * h, b[0] * w, b[1] * h]
  const f = clamp(((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / (Math.hypot(bx - ax, by - ay) ** 2 || 1), 0, 1)
  return Math.hypot(x - ax - f * (bx - ax), y - ay - f * (by - ay))
}
/** L'inquadratura della ripresa [i] segue il mouse. */
function framed(l, i, dx, dy) {
  const k = i ? 'other' : 'first'
  const f = l[k]
  const small = l.layout === 'INSET' && (i === 0) === l.swapped
  const size = small ? inset(l, bench.view.aspect) : { w: 1, h: 1 }
  return { ...l, [k]: { ...f, x: clamp(f.x - dx / size.w / f.zoom, 0, 1), y: clamp(f.y - dy / size.h / f.zoom, 0, 1) } }
}
/** Lo stato nuovo è arrivato: vale quello. */
export const pairSeen = () => { if (!held && !wheeling) trying = null }
