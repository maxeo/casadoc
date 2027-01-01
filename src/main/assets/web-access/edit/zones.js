// «Nascondi una zona» e «Tieni solo questa parte»: le forme si disegnano sull'immagine intera del pezzo, com'è nel suo file, e lo seguono. I tempi sono quelli del file.
import { t, el, say } from '/base.js'
import { edit, run } from './shell.js'
import { chips, seg, slider, line, hint, part, small, act, percent } from './controls.js'
import { draw } from './sight.js'
import { bench, chosen, clock, timeIn, inside, seek, file } from './bench.js'
import { zoneAt, outline, corrected, shifted, covering, shaped, MOST_ZONES, elapsedAt, clamp, letter, FRAME } from './montage.js'
import { aspectOf, straight, coveredFor, hides } from './thumbs.js'
import { handle } from './marks.js'

// che cosa si sta facendo: `kind` è `zones` o `keep`, `second` se è dell'altra ripresa, `zone` quella scelta, `drawing` la forma che si sta per disegnare
let now = null
/** La forma come sta diventando sotto il mouse. */
let trying = null
let shape = 'OVAL'

const piece = () => {
  const x = chosen()
  return now && x?.id === now.id ? x : null
}
const own = x => now.second ? x.second : x
const zones = x => own(x).zones ?? []
const keep = x => own(x).keep ?? null
/** La forma scelta, come zona: quella da tenere vale per tutto il pezzo. */
const current = x => now.kind === 'keep' ? keep(x) && { id: 'keep', start: x.start, end: x.end, ...keep(x) } : zones(x).find(z => z.id === now.zone) ?? null

/** «Vale per»: solo questo punto, o tutta la zona. Una che segue già qualcosa si corregge punto per punto: spostarla tutta scoprirebbe il resto. */
const spot = z => now.spot ?? z.keys.length > 1
const placed = (x, z, to) => put(x, (spot(z) ? corrected : shifted)(z, timeIn(x), to))

const send = (x, name, more) => run(name, { piece: x.id, second: !!now.second, ...more })
function put(x, z) {
  if (now.kind === 'zones') return send(x, 'zones', { zones: zones(x).some(y => y.id === z.id) ? zones(x).map(y => y.id === z.id ? z : y) : [...zones(x), z] })
  const { shape, points, keys, soft = 0.1 } = z
  return send(x, 'keep', { keep: { shape, points, keys, soft } })
}

/** Comincia, o finisce: `zones`, `keep`, o null. */
export function shapes(kind) {
  const x = chosen()
  now = kind ? { kind, id: x.id, second: false, zone: x.zones?.[0]?.id ?? null, drawing: !(kind === 'keep' ? x.keep : x.zones?.length) } : null
  trying = null
  look()
  bench.draw()
}
/** Che cosa si sta disegnando; null se niente. */
export const shaping = () => piece() && now.kind

/** Con una forma in mano si vede l'immagine intera del pezzo, all'istante esatto. */
export function look() {
  const x = piece()
  if (!x) {
    if (now) now = trying = null
    return bench.view.show(null)
  }
  const code = own(x).file ?? x.file
  const time = file(code).photo ? 0 : Math.max(0, timeIn(x) + (now.second ? x.second.offset : 0))
  const aspect = aspectOf(x, now.second)
  bench.view.show({
    key: JSON.stringify([code, time, x.turn, x.mirror, hides(x)]), aspect,
    async load() {
      const b = await edit.session.blob('frame', { file: code, at: time, side: 640, ...coveredFor(x, code) })
      const image = b && await createImageBitmap(b).catch(() => null)
      if (!image) return null
      const c = document.createElement('canvas')
      c.width = Math.round(aspect >= 1 ? 640 : 640 * aspect)
      c.height = Math.round(c.width / aspect)
      straight(c.getContext('2d'), image, x, c.width, c.height)
      image.close()
      return c
    },
  })
}

// ---------------------------------------------------------------- il pannello

export function shapesPanel() {
  const x = piece()
  const z = current(x)
  const keeping = now.kind === 'keep'
  const time = timeIn(x)
  const at = f => clock(x.at + elapsedAt(x, clamp(f, x.start, x.end)), 1)
  const pick = change => {
    if ('zone' in change) now.spot = null
    Object.assign(now, change)
    trying = null
    look()
    bench.draw()
  }
  const out = [x.second && seg('shape-of', t('pair_shape_of'), [[false, t('pair_shot', letter(0))], [true, t('pair_shot', letter(1))]], now.second, second => {
    const o = second ? x.second : x
    pick({ second, zone: o.zones?.[0]?.id ?? null, drawing: !(keeping ? o.keep : o.zones?.length) })
  })]
  if (!keeping) out.push(el('div', { class: 'row wrap' }, zones(x).length > 0 && chips('zone', t('zones'), zones(x).map((y, i) => [y.id, t('zone', i + 1)]), now.drawing ? null : now.zone, zone => pick({ zone, drawing: false })),
    small('zone-new', t('add'), () => zones(x).length >= MOST_ZONES ? say(t('zones_most', MOST_ZONES), { bad: true }) : pick({ drawing: true, zone: null }), { sign: 'Add', on: now.drawing })))
  if (now.drawing || !z) {
    out.push(chips('shape', t('shape'), [['OVAL', t('zones_oval'), 'Oval'], ['RECTANGLE', t('zones_rectangle'), 'Rectangle'], ['FREE', t('zones_free'), 'Lasso']], shape, s => {
      shape = s
      bench.draw()
    }), hint(t(keeping ? shape === 'FREE' ? 'edit_keep_free' : 'keep_draw' : shape === 'FREE' ? 'edit_zones_free' : 'zones_draw')), small('shape-middle', t('zones_center'), () => made(x, { x: 0.5, y: 0.5, points: shape === 'FREE' ? null : [0.18, 0.18] }), { off: shape === 'FREE' }))
  } else {
    const n = zoneAt(z, time)
    // spostare e girare anche senza mouse
    const nudge = (k, sign, label, change, more) => act(k, sign, t(label), () => placed(x, z, change(n)), more)
    const one = z.keys.find(k => k.at === time)
    if (!keeping) out.push(chips('zone-kind', t('hide_as'), [['BLUR', t('hide_blur')], ['PIXELS', t('hide_pixels')], ['COVER', t('hide_solid')]], z.kind, kind => put(x, { ...z, kind })))
    out.push(part(t('pair_span')), seg('zone-span', t('pair_span'), [[false, t('zones_apply_all')], [true, t('zones_apply_here')]], spot(z), v => pick({ spot: v })), hint(t(!spot(z) ? 'zones_apply_hint' : keeping ? 'keep_follow' : 'zones_follow')))
    out.push(part(t('edit_place')), el('div', { class: 'row wrap' }, nudge('z-left', 'Left', 'pair_left', v => ({ ...v, x: v.x - 0.01 })), nudge('z-right', 'Right', 'pair_right', v => ({ ...v, x: v.x + 0.01 })), nudge('z-up', 'Up', 'pair_up', v => ({ ...v, y: v.y - 0.01 })),
      nudge('z-down', 'Down', 'pair_down', v => ({ ...v, y: v.y + 0.01 })), nudge('z-small', 'Minus', 'smaller', v => ({ ...v, scale: v.scale / 1.05 })), nudge('z-big', 'Add', 'bigger', v => ({ ...v, scale: v.scale * 1.05 })), nudge('z-turn', 'Rotate', 'zones_turn_right', v => ({ ...v, turn: v.turn + 5 }))),
    part(t('edit_fixes')), el('div', { class: 'row wrap' }, small('key-before', t('zones_key_before'), () => toKey(x, z, -1), { sign: 'Left', off: !z.keys.some(k => k.at < time - 1) }), small('key-after', t('zones_key_after'), () => toKey(x, z, 1), { sign: 'Right', off: !z.keys.some(k => k.at > time + 1) }),
      small('key-drop', t('zones_key_remove'), () => put(x, { ...z, keys: z.keys.filter(k => k !== one) }), { sign: 'Trash', off: !one || z.keys.length < 2 }), small('key-redraw', t('zones_redraw'), () => pick({ drawing: true }), { sign: 'Pencil' })))
    if (keeping) out.push(slider('soft', t('keep_soft'), { value: z.soft ?? 0.1, zero: 0.1, step: 0.05, shown: percent, done: soft => put(x, { ...z, soft }) }), line('keep-off', 'Trash', t('keep_remove'), null, async () => {
      await send(x, 'keep', {})
      shapes(null)
    }), x.kind === 'clip' && !x.second && line('lift', 'Lift', t('keep_lift'), t('edit_lift_detail'), () => run('lift', { piece: x.id })))
    else {
      const all = z.start <= x.start && z.end >= x.end
      const bound = (start, end) => end > start ? put(x, { ...z, start: Math.round(start), end: Math.round(end) }) : say(t('zones_span_empty'), { bad: true })
      out.push(part(t('edit_when')), hint(all ? t('zones_span_whole') : t('zones_span', at(z.start), at(z.end))), !covering(z, time) && hint(t('zones_outside')), el('div', { class: 'row wrap' }, small('zone-from', t('from_here'), () => bound(time, Math.max(z.end, time + FRAME))), small('zone-to', t('to_here'), () => bound(Math.min(z.start, time), time + FRAME)),
        small('zone-all', t('pair_whole'), () => bound(x.start, x.end), { off: all })), line('zone-off', 'Trash', t('zones_remove'), null, async () => {
        const rest = zones(x).filter(y => y !== z)
        await send(x, 'zones', { zones: rest })
        pick({ zone: rest[0]?.id ?? null, drawing: !rest.length })
      }))
    }
  }
  out.push(!inside(x) && hint(t('video_freeze_move')))
  return out
}

function toKey(x, z, by) {
  const time = timeIn(x)
  const k = by < 0 ? z.keys.findLast(y => y.at < time - 1) : z.keys.find(y => y.at > time + 1)
  if (k) seek(x.at + elapsedAt(x, clamp(k.at, x.start, x.end - 1)))
}

/** La forma disegnata diventa una zona nuova, o la correzione di quella scelta. */
function made(x, s) {
  const time = timeIn(x)
  const old = current(x)
  // una forma da un altro disegno non si mescola con quella di prima: si ricomincia da lei
  if (old && old.shape === shape) {
    now.drawing = false
    return placed(x, old, { ...s, scale: 1, turn: 0, drawn: true })
  }
  const z = { id: old?.id ?? crypto.getRandomValues(new Uint32Array(2)).join('-'), start: old?.start ?? x.start, end: old?.end ?? x.end, kind: old?.kind ?? 'BLUR', shape, points: s.points, keys: [{ at: Math.round(time), x: s.x, y: s.y, scale: 1, turn: 0 }], ...(now.kind === 'keep' && { soft: old?.soft ?? 0.1 }) }
  Object.assign(now, { zone: z.id, drawing: false, spot: null })
  return put(x, z)
}

// ---------------------------------------------------------------- col mouse

let held = null
/** Disegnare una forma, spostarla, ingrandirla e girarla sull'immagine. */
export const shapesTouch = {
  get cursor() { return now?.drawing ? 'crosshair' : 'move' },
  down(p) {
    const x = piece()
    const z = !now.drawing && current(x)
    const aspect = aspectOf(x, now.second)
    if (!z) {
      held = { x, line: [p], from: p }
      return
    }
    const n = zoneAt(z, timeIn(x))
    const [w, h] = [bench.view.frame.clientWidth, bench.view.frame.clientHeight]
    const g = grips(z, n, aspect)
    const close = ([a, b]) => Math.hypot((p[0] - a) * w, (p[1] - b) * h) < 14
    const far = q => Math.hypot((q[0] - n.x) * aspect, q[1] - n.y)
    const angle = q => Math.atan2(q[1] - n.y, (q[0] - n.x) * aspect) * 180 / Math.PI
    held = { x, z, move: close(g.size) ? q => ({ ...n, scale: clamp(n.scale * far(q) / Math.max(0.005, far(p)), 0.02, 50) }) : close(g.turn) ? q => ({ ...n, turn: n.turn + angle(q) - angle(p) }) : q => ({ ...n, x: n.x + q[0] - p[0], y: n.y + q[1] - p[1] }) }
  },
  move(q) {
    if (held.z) trying = held.now = held.move(q)
    else if (shape === 'FREE') held.line.push(q.map(v => clamp(v, 0, 1)))
    else held.line = [held.from, q.map(v => clamp(v, 0, 1))]
  },
  up(q, moved) {
    const h = held
    held = null
    if (!moved) return
    if (h.z) return void placed(h.x, h.z, h.now)
    const s = shaped(shape, h.line, aspectOf(h.x, now.second))
    if (s) made(h.x, s)
    else say(t('zones_small'), { bad: true })
  },
  cancel() { held = trying = null },
  over(w, h) {
    const x = piece()
    if (!x) return []
    const aspect = aspectOf(x, now.second)
    const time = timeIn(x)
    const path = points => points.map(([a, b], i) => `${i ? 'L' : 'M'}${(a * w).toFixed(1)} ${(b * h).toFixed(1)}`).join('') + 'Z'
    const out = []
    const chosenOne = current(x)
    const list = now.kind === 'keep' ? chosenOne ? [chosenOne] : [] : zones(x)
    for (const z of list) {
      const on = z.id === chosenOne?.id
      const n = on && trying ? trying : zoneAt(z, time)
      const d = path(outline(z.shape, n, aspect))
      if (now.kind === 'keep') out.push(draw('path', { d: `M0 0H${w}V${h}H0Z${d}`, class: 'outside' }))
      else if (covering(z, time)) out.push(draw('path', { d, class: 'covered' }))
      out.push(draw('path', { d, class: 'ring-back' }), draw('path', { d, class: on ? 'ring' : 'ring faint' }))
      if (on && !now.drawing) {
        const g = grips(z, n, aspect)
        out.push(draw('line', { x1: n.x * w, y1: n.y * h, x2: g.turn[0] * w, y2: g.turn[1] * h, class: 'ring faint' }), handle(g.size[0] * w, g.size[1] * h), handle(g.turn[0] * w, g.turn[1] * h))
      }
    }
    if (held?.line?.length > 1) {
      const [a, b] = held.line
      const line = shape === 'FREE' ? held.line : outline(shape, { x: (a[0] + b[0]) / 2, y: (a[1] + b[1]) / 2, scale: 1, turn: 0, points: [Math.abs(a[0] - b[0]) / 2, Math.abs(a[1] - b[1]) / 2] }, 1)
      out.push(draw('path', { d: path(line), class: 'ants-back' }), draw('path', { d: path(line), class: 'ants' }))
    }
    return out
  },
}
/** Le due maniglie di una forma: in basso a destra per la grandezza, in alto per girarla. */
function grips(z, n, aspect) {
  const points = outline(z.shape === 'OVAL' ? 'RECTANGLE' : z.shape, { ...n, turn: 0 }, aspect)
  const [xs, ys] = [points.map(p => p[0]), points.map(p => p[1])]
  const r = n.turn * Math.PI / 180
  const spin = ([x, y]) => {
    const [a, b] = [(x - n.x) * aspect, y - n.y]
    return [n.x + (a * Math.cos(r) - b * Math.sin(r)) / aspect, n.y + a * Math.sin(r) + b * Math.cos(r)]
  }
  return { size: spin([Math.max(...xs), Math.max(...ys)]), turn: spin([n.x, Math.min(...ys) - 0.07]) }
}
/** Lo stato nuovo è arrivato. */
export const shapesSeen = () => { if (!held) trying = null }
