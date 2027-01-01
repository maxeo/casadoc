// Il montaggio come lo dà il telefono, e i suoi conti: gli stessi di FileSpan, Edits e Overlays, in microsecondi. Servono a disegnare la striscia e a far vedere un gesto
// prima che il telefono risponda: quello che vale è sempre la sua risposta.

export const SECOND = 1_000_000
/** Il pezzo più corto, la durata di partenza di una foto e la sua più lunga, di un passaggio. */
export const SHORTEST = 100_000
export const LONGEST_STILL = 60 * SECOND
export const PASSAGE = SECOND
/** Un fotogramma, se non si sa quanti ce ne sono. */
export const FRAME = 33_334
/** La traccia B, dove sta anche l'altra ripresa di un pezzo a due camere. */
export const B = 1

const units = x => Math.round((x.speed ?? 1) * 1000)
export const clamp = (v, from, to) => Math.min(Math.max(v, from), Math.max(from, to))

// ---------------------------------------------------------------- i tempi di un pezzo

export const lengthOf = x => Math.floor((x.end - x.start) * 1000 / units(x))
export const covers = (x, elapsed) => Math.floor(elapsed * units(x) / 1000)
/** L'istante del file che si vede [elapsed] dopo l'inizio del pezzo. */
export const fileAt = (x, elapsed) => elapsed === lengthOf(x) ? x.end : x.start + covers(x, elapsed)
/** Quanto dopo l'inizio del pezzo si vede l'istante [time] del file. */
export const elapsedAt = (x, time) => {
  const e = Math.ceil((time - x.start) * 1000 / units(x))
  return time <= x.end ? Math.min(e, lengthOf(x)) : e
}
/** La più alta velocità di [x] senza che diventi troppo corto. */
export const fastest = (x, most) => Math.min(most, Math.floor((x.end - x.start) / SHORTEST * 1000) / 1000)

// ---------------------------------------------------------------- tutto il montaggio

const made = new WeakMap()
/**
 * Il montaggio pronto da disegnare: `clips`, `overs`, `sounds` e `titles`, ognuno con `kind`, `at`, `until`, `length` e la sua traccia; `tracks` e `heard` sono quante
 * tracce video sopra la A e quante audio.
 */
export function laid(p) {
  if (made.has(p)) return made.get(p)
  let at = 0
  const clips = p.clips.map((c, index) => {
    const length = lengthOf(c)
    const x = { speed: 1, turn: 0, ...c, kind: 'clip', track: 0, index, at, length, until: at + length }
    at += length
    return x
  })
  const placed = (kind, all) => (all ?? []).map(o => {
    const length = lengthOf(o)
    return { speed: 1, turn: 0, track: 1, ...o, kind, length, until: o.at + length }
  })
  const out = { clips, length: at, overs: placed('over', p.overlays), sounds: placed('sound', p.sounds), titles: p.titles.map(x => ({ ...x, kind: 'title', at: x.start, until: x.end, length: x.end - x.start })) }
  out.tracks = Math.max(B, ...out.overs.map(x => x.track))
  out.heard = Math.max(0, ...out.sounds.map(x => x.track))
  out.all = [...clips, ...out.overs, ...out.sounds, ...out.titles]
  made.set(p, out)
  return out
}
export const find = (p, id) => id ? laid(p).all.find(x => x.id === id) ?? null : null
/** Il pezzo di A a [at]; in fondo, l'ultimo. */
export const clipAt = (p, at) => laid(p).clips.findLast(c => at >= c.at) ?? laid(p).clips[0] ?? null
/** Quello che si vede più in alto a [at], fra le tracce accese. */
export const topAt = (p, at) => laid(p).overs.filter(x => at >= x.at && at < x.until && !hidden(p, x.track)).sort((a, b) => b.track - a.track)[0] ?? clipAt(p, at)

export const hidden = (p, track) => !!(track === 0 ? p.hiddenFirst : track === B ? p.hiddenSecond : p.hiddenTracks?.includes(track))
export const silent = (p, track) => !!(track === 0 ? p.mutedFirst : p.mutedTracks?.includes(track))
/** La lettera di una traccia video: 0 è A, e dopo la Z viene AA. */
export function letter(n) {
  let s = ''
  do {
    s = String.fromCharCode(65 + n % 26) + s
    n = Math.floor(n / 26) - 1
  } while (n >= 0)
  return s
}

/** Gli istanti dove comincia o finisce qualcosa, in ordine: ci si aggancia, e con le frecce ci si salta. */
export function points(p) {
  const m = laid(p)
  const all = new Set([0, m.length, ...m.all.flatMap(x => [x.at, x.until]), ...runs(p).flatMap(x => [x.at, x.until])])
  return [...all].filter(x => x >= 0 && x <= m.length).sort((a, b) => a - b)
}

const same = (a, b) => {
  const plain = ({ start, end, ...x }) => JSON.stringify(x)
  return plain(a) === plain(b)
}
/** Gli effetti nel montaggio, `{ id, effect, at, until, over }`: uno uguale che continua nel pezzo dopo è uno solo. */
export function runs(p) {
  const out = []
  for (const c of laid(p).clips) for (const e of c.effects ?? []) {
    const [at, until] = [c.at + elapsedAt(c, Math.max(e.start, c.start)), c.at + elapsedAt(c, Math.min(e.end, c.end))]
    const before = out.find(x => x.until === at && same(x.effect, e))
    if (before) before.until = until
    else if (until > at) out.push({ effect: e, at, until, over: null })
  }
  for (const o of laid(p).overs) for (const e of o.effects ?? []) {
    const at = o.at + elapsedAt(o, e.start)
    const until = Math.min(o.at + elapsedAt(o, e.end), laid(p).length)
    if (until > at) out.push({ effect: e, at, until, over: o.id })
  }
  for (const x of out) x.id = `fx:${x.over ?? ''}:${x.at}:${x.effect.kind}`
  return out
}
// i tempi di un pezzo rallentato, andando e tornando, possono scartare di poco
const SLACK = 4
/** L'effetto [kind] che copre tutto il tratto da [from] a [to], sempre uguale; null se non c'è. */
export const effectOver = (p, over, from, to, kind) => runs(p).find(x => x.over === over && x.effect.kind === kind && x.at <= from + SLACK && x.until >= to - SLACK)?.effect ?? null

/** Quanto può durare il passaggio prima del pezzo [c]. */
export const longestPassage = (p, c) => c.index ? Math.floor(Math.min(laid(p).clips[c.index - 1].length, c.length) / 2) : 0

// ---------------------------------------------------------------- i gesti, prima che risponda il telefono

const changed = (p, id, change) => ({ ...p, clips: p.clips.map(x => x.id === id ? change(x) : x), overlays: (p.overlays ?? []).map(x => x.id === id ? change(x) : x), sounds: (p.sounds ?? []).map(x => x.id === id ? change(x) : x) })

/** Chi sta nella stessa traccia di [x], in ordine, senza di lui: nella B contano anche le riprese a due camere. */
function taken(p, kind, track, except) {
  const m = laid(p)
  const all = (kind === 'sound' ? m.sounds : [...m.overs, ...(track === B ? m.clips.filter(c => c.second).map(c => ({ ...c, track: B })) : [])]).filter(x => x.track === track && x.id !== except)
  return all.map(x => [x.at, x.until]).sort((a, b) => a[0] - b[0])
}

/** Un bordo di [id] all'istante [time] del suo file, fin dove può andare; [length] è quanto dura il file, 0 se non si sa. Dà il montaggio com'è intanto. */
export function trimmed(p, id, end, time, length) {
  const x = find(p, id)
  const least = covers(x, SHORTEST)
  const far = Math.max(x.end, length || 0)
  if (x.kind === 'clip') {
    const to = x.still ? clamp(time, x.start + least, x.start + LONGEST_STILL) : end ? clamp(time, x.start + least, far) : clamp(time, 0, x.end - least)
    return changed(p, id, c => end ? { ...c, end: to } : x.still ? c : { ...c, start: to })
  }
  const all = taken(p, x.kind, x.track, id)
  if (end) {
    const next = Math.min(...all.filter(y => y[0] >= x.until).map(y => y[0]), x.kind === 'sound' ? laid(p).length : Infinity)
    const most = Math.min(x.still ? x.start + LONGEST_STILL : far, next === Infinity ? Infinity : x.start + covers(x, next - x.at))
    return changed(p, id, o => ({ ...o, end: clamp(time, x.start + least, most) }))
  }
  const before = Math.max(0, ...all.filter(y => y[1] <= x.at).map(y => y[1]))
  const start = clamp(time, Math.max(x.start + covers(x, before - x.at), x.still ? x.end - LONGEST_STILL : 0), x.end - least)
  return changed(p, id, o => ({ ...o, start, at: x.until - lengthOf({ ...x, start }) }))
}

/** Dove finirebbe [x] lasciandolo sulla traccia [track] ad [at]: `{ from, to }`, o null se lì non c'è posto. Su A è il taglio più vicino. */
export function landing(p, x, track, at) {
  const m = laid(p)
  if (x.kind !== 'sound' && track === 0) {
    const cuts = [...m.clips.map(c => c.at), m.length]
    const cut = cuts.reduce((a, b) => Math.abs(b - at) < Math.abs(a - at) ? b : a, 0)
    return { from: cut, to: cut }
  }
  const last = x.kind === 'sound' ? m.length - x.length : m.length - SHORTEST
  let from = 0
  const places = []
  for (const [a, b] of taken(p, x.kind, track, x.id)) {
    if (a - from >= x.length) places.push(clamp(at, from, a - x.length))
    from = Math.max(from, b)
  }
  if (from <= last) places.push(clamp(at, from, last))
  const best = places.filter(y => y <= last).sort((a, b) => Math.abs(a - at) - Math.abs(b - at))[0]
  return best == null ? null : { from: best, to: best + x.length }
}

// ---------------------------------------------------------------- due riprese

const LOOK = { layout: 'INSET', x: 0.78, y: 0.28, swapped: false, shape: 'TALL', size: 0.32, corner: 0, border: 'WHITE', split: 0.5, tilt: 0, feather: 0, opacity: 1 }
const framing = f => ({ x: 0.5, y: 0.5, zoom: 1, ...f })
/** Solo quello che dice come stanno insieme due riprese: un pezzo di un'altra traccia ha i campi mescolati ai suoi. */
export const lookOf = o => ({ ...Object.fromEntries(Object.entries(LOOK).map(([k, v]) => [k, o[k] ?? v])), first: framing(o.first), other: framing(o.other) })
export const mix = (a, b, f) => a + (b - a) * f

/** Come stanno insieme all'istante [time] del file del pezzo. [x] è un pezzo sopra, o uno di A a due camere. */
export function lookAt(x, time) {
  const t = x.second ?? x
  const moves = t.moves ?? []
  const next = moves.findIndex(m => m.at >= time)
  if (!moves.length || !next && moves[0].at > time) return lookOf(t)
  if (next < 0) return lookOf(moves.at(-1).look)
  if (moves[next].at === time) return lookOf(moves[next].look)
  const [a, b] = [moves[next - 1], moves[next]]
  const f = (time - a.at) / (b.at - a.at)
  const [p, q] = [lookOf(a.look), lookOf(b.look)]
  const shot = k => Object.fromEntries(['x', 'y', 'zoom'].map(n => [n, mix(p[k][n], q[k][n], f)]))
  return { ...p, ...Object.fromEntries(['x', 'y', 'size', 'corner', 'split', 'tilt', 'feather', 'opacity'].map(k => [k, mix(p[k], q[k], f)])), first: shot('first'), other: shot('other') }
}

/** Perché [x] non si può dividere a [at]: `outside`, `start` o `short`; null se si può. */
export const undivided = (x, at) => at < x.at || at >= x.until ? 'outside' : at - x.at < 1000 ? 'start' : at - x.at < SHORTEST || x.until - at < SHORTEST ? 'short' : null
const sudden = (moves, i, look) => {
  const before = i ? lookOf(moves[i - 1].look) : look
  const now = lookOf(moves[i].look)
  return JSON.stringify(before) !== JSON.stringify(now) && (!i || moves[i].at - moves[i - 1].at <= 1 || ['layout', 'swapped', 'shape', 'border'].some(k => before[k] !== now[k]))
}
/** Gli istanti del file dove dentro [x] l'aspetto cambia di colpo: nei montaggi di prima una modifica valeva da un punto in poi. */
export function changes(x) {
  const t = x.second ?? x
  const moves = t.moves ?? []
  const room = covers(x, SHORTEST)
  let last = x.start
  return moves.flatMap((m, i) => {
    if (m.at < last + room || m.at > x.end - room || !sudden(moves, i, lookOf(t))) return []
    last = m.at
    return [m.at]
  })
}
/** L'altra ripresa c'è, a [time]. */
export const paired = x => x.kind === 'over' || !!x.second

/** Il riquadro, da 0 a 1 del fotogramma, in un video di forma [aspect]. */
export function inset(l, aspect) {
  const w = l.shape === 'TALL' ? l.size : l.size / Math.max(1, aspect)
  const h = l.shape === 'TALL' ? l.size : l.size * Math.min(1, aspect)
  return { x: l.x - w / 2, y: l.y - h / 2, w, h }
}
/** Il punto [p] è dentro il riquadro, con la sua forma. */
export function within(l, [x, y], aspect) {
  const r = inset(l, aspect)
  if (x < r.x || x > r.x + r.w || y < r.y || y > r.y + r.h) return false
  const [a, b] = [r.w * aspect / 2, r.h / 2]
  const round = Math.min(a, b) * (l.shape === 'CIRCLE' ? 1 : l.corner)
  return Math.hypot(Math.max(0, Math.abs(x - l.x) * aspect - a + round), Math.max(0, Math.abs(y - l.y) - b + round)) <= round + 1e-6
}
/** Quello che si vede nel punto [p] all'istante [at], dal più alto: `{ x, part }`, dove [part] è `inset` se è un riquadro, se no `whole`. */
export function stack(p, at, point, aspect) {
  const m = laid(p)
  const out = []
  const piece = (x, track) => {
    const l = lookAt(x, clamp(fileAt(x, at - x.at), x.start, x.end - 1))
    if (l.layout === 'INSET') {
      if (within(l, point, aspect)) out.push({ x, part: 'inset' })
    } else if (l.layout !== 'FIRST') out.push({ x, part: 'whole' })
  }
  for (const x of m.overs.filter(x => at >= x.at && at < x.until && !hidden(p, x.track)).sort((a, b) => b.track - a.track)) piece(x)
  const c = clipAt(p, at)
  if (c?.second && !hidden(p, B)) piece(c)
  if (c && !out.some(o => o.x === c)) out.push({ x: c, part: 'whole' })
  return out
}
// la linea fra le due metà: la sua perpendicolare, e quanto è lontana dal centro
export const across = (tilt, aspect) => {
  const a = tilt * Math.PI / 180
  return aspect >= 1 ? [Math.cos(a), Math.sin(a)] : [-Math.sin(a), Math.cos(a)]
}
export const extent = ([x, y], aspect) => Math.abs(x) * aspect + Math.abs(y)
/** I due capi della linea, sui bordi del fotogramma. */
export function ends(l, aspect) {
  const n = across(l.tilt, aspect)
  const far = (l.split - 0.5) * extent(n, aspect)
  const side = ([x, y]) => n[0] * (x - 0.5) * aspect + n[1] * (y - 0.5) - far
  const box = [[0, 0], [1, 0], [1, 1], [0, 1]]
  return box.flatMap((a, i) => {
    const b = box[(i + 1) % 4]
    const [p, q] = [side(a), side(b)]
    return p * q < 0 || p === 0 ? [[mix(a[0], b[0], p / (p - q || 1)), mix(a[1], b[1], p / (p - q || 1))]] : []
  }).slice(0, 2)
}
/** La linea che passa da [at], girata di [tilt]. */
export function lineThrough(l, [x, y], tilt, aspect) {
  const n = across(tilt, aspect)
  return { ...l, tilt, split: clamp(0.5 + (n[0] * (x - 0.5) * aspect + n[1] * (y - 0.5)) / extent(n, aspect), 0.15, 0.85) }
}
/** Da che parte della linea sta [at]: 0 la prima ripresa, 1 l'altra. */
export function sideOf(l, [x, y], aspect) {
  const n = across(l.tilt, aspect)
  const first = n[0] * (x - 0.5) * aspect + n[1] * (y - 0.5) - (l.split - 0.5) * extent(n, aspect) < 0
  return first !== l.swapped ? 0 : 1
}
/** Trascinando il riquadro: vicino al centro o a un bordo del fotogramma ci va preciso. Dà la disposizione e le righe da mostrare, `{ look, x, y }`, null dove non si aggancia. */
export function snapped(l, aspect) {
  const r = inset(l, aspect)
  const near = (at, size) => [[0.5, 0.5], [size / 2, 0], [1 - size / 2, 1]].map(([to, line]) => ({ to, line, far: Math.abs(at - to) })).filter(s => s.far < 0.012).sort((a, b) => a.far - b.far)[0]
  const [x, y] = [near(l.x, r.w), near(l.y, r.h)]
  return { look: { ...l, x: x?.to ?? l.x, y: y?.to ?? l.y }, x: x?.line ?? null, y: y?.line ?? null }
}
/** Dove si ferma lasciandolo: il riquadro uscito appena si appoggia al bordo, la linea quasi dritta si raddrizza. */
export function settled(l, aspect) {
  if (l.layout === 'HALVES') {
    const step = Math.round(l.tilt / 45) * 45
    return { ...l, split: Math.abs(l.split - 0.5) < 0.02 ? 0.5 : l.split, tilt: Math.abs(l.tilt - step) < 3 ? step : l.tilt }
  }
  if (l.layout !== 'INSET') return l
  const r = inset(l, aspect)
  const back = (from, to) => from < 0 && from > -0.03 ? -from : to > 1 && to < 1.03 ? 1 - to : 0
  return { ...l, x: l.x + back(r.x, r.x + r.w), y: l.y + back(r.y, r.y + r.h) }
}

// ---------------------------------------------------------------- zone nascoste, e la parte da tenere

/** Quante per pezzo, e quanti punti ha una forma libera. */
export const MOST_ZONES = 8
const FREE = 32
const EDGE = 50_000
export const tidy = v => Math.round(v * 10_000) / 10_000
export const pairs = flat => Array.from({ length: flat.length / 2 }, (_, i) => [flat[i * 2], flat[i * 2 + 1]])
const turning = (a, b) => ((b - a) % 360 + 540) % 360 - 180

/** Com'è la zona [z] all'istante [time] del file: `{ x, y, scale, turn, points }`. */
export function zoneAt(z, time) {
  const own = k => ({ x: k.x, y: k.y, scale: k.scale, turn: k.turn, points: k.points ?? z.points })
  const next = z.keys.findIndex(k => k.at >= time)
  if (next <= 0) return own(next < 0 ? z.keys.at(-1) : z.keys[0])
  const [a, b] = [z.keys[next - 1], z.keys[next]]
  if (b.at === time) return own(b)
  const f = (time - a.at) / (b.at - a.at)
  const [p, q] = [own(a), own(b)]
  return { x: mix(p.x, q.x, f), y: mix(p.y, q.y, f), scale: mix(p.scale, q.scale, f), turn: p.turn + turning(p.turn, q.turn) * f, points: p.points.map((v, i) => mix(v, q.points[i], f)) }
}
/** Il bordo di una zona nell'immagine del pezzo, che ha la forma [aspect]. */
export function outline(shape, now, aspect) {
  const [w, h] = now.points
  const base = shape === 'FREE' ? pairs(now.points) : shape === 'RECTANGLE' ? [[-w, -h], [w, -h], [w, h], [-w, h]]
    : Array.from({ length: 48 }, (_, i) => [w * Math.cos(Math.PI * i / 24), h * Math.sin(Math.PI * i / 24)])
  const r = now.turn * Math.PI / 180
  const [c, s] = [Math.cos(r) * now.scale, Math.sin(r) * now.scale]
  return base.map(([x, y]) => [now.x + (x * aspect * c - y * s) / aspect, now.y + x * aspect * s + y * c])
}
/** Con la zona messa com'è [now] all'istante [at]: fra una correzione e l'altra si muove da sola. */
export function corrected(z, at, now) {
  const key = { at: Math.round(at), x: clamp(now.x, -1, 2), y: clamp(now.y, -1, 2), scale: clamp(now.scale, 0.02, 50), turn: now.turn, ...(now.points.some((v, i) => v !== z.points[i]) && { points: now.points.map(tidy) }) }
  return { ...z, keys: [...z.keys.filter(k => k.at !== key.at), key].sort((a, b) => a.at - b.at) }
}
/** La zona intera, spostata di quanto [now] è lontana da com'era all'istante [at]: le correzioni si muovono tutte insieme. Con [now].drawn la forma è nuova per tutte. */
export function shifted(z, at, now) {
  const was = zoneAt(z, at)
  const turn = v => ((v % 360) + 360) % 360
  return { ...z, ...(now.drawn && { points: now.points }), keys: z.keys.map(({ points, ...k }) => ({ ...k, x: clamp(k.x + now.x - was.x, -1, 2), y: clamp(k.y + now.y - was.y, -1, 2), scale: clamp(k.scale * now.scale / was.scale, 0.02, 50), turn: turn(k.turn + now.turn - was.turn), ...(points && !now.drawn && { points }) })) }
}
/** Una zona si vede a [time]: nel dubbio sì. */
export const covering = (z, time) => time >= z.start - EDGE && time <= z.end + EDGE

/** La forma da [line], i punti di un bordo disegnato a mano, o due angoli opposti: `{ x, y, points }`, o null se è troppo piccola. */
export function shaped(shape, line, aspect) {
  const [xs, ys] = [line.map(p => p[0]), line.map(p => p[1])]
  const [l, r, t, b] = [Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)]
  const [x, y] = [tidy((l + r) / 2), tidy((t + b) / 2)]
  if (r - l < 0.01 || b - t < 0.01) return null
  if (shape !== 'FREE') return { x, y, points: [tidy((r - l) / 2), tidy((b - t) / 2)] }
  if (line.length < 3) return null
  const points = resampled(line, aspect).flatMap(p => [tidy(p[0] - x), tidy(p[1] - y)])
  const all = pairs(points)
  const area = Math.abs(all.reduce((n, p, i) => n + p[0] * all[(i + 1) % FREE][1] - all[(i + 1) % FREE][0] * p[1], 0)) / 2
  return area < 0.00001 ? null : { x, y, points }
}
/** Punti alla stessa distanza lungo il bordo chiuso [line]. */
function resampled(line, aspect) {
  const sides = line.map((a, i) => Math.hypot((line[(i + 1) % line.length][0] - a[0]) * aspect, line[(i + 1) % line.length][1] - a[1]))
  const step = sides.reduce((a, b) => a + b, 0) / FREE
  let side = 0
  let before = 0
  return Array.from({ length: FREE }, (_, i) => {
    while (side < sides.length - 1 && before + sides[side] < step * i) before += sides[side++]
    const f = sides[side] ? clamp((step * i - before) / sides[side], 0, 1) : 0
    const [a, b] = [line[side], line[(side + 1) % line.length]]
    return [mix(a[0], b[0], f), mix(a[1], b[1], f)]
  })
}

// ---------------------------------------------------------------- come si scrivono i tempi

const two = n => `${n}`.padStart(2, '0')
/** `0:02`, o `1:02:03`; con [digits] anche le frazioni, col segno [dot]. */
export function clock(time, digits = 0, dot = ',') {
  const unit = 10 ** digits
  // un tempo appena prima del secondo non è ancora quello dopo
  const n = Math.floor(Math.max(0, time) / SECOND * unit + 1e-6)
  const s = Math.floor(n / unit)
  const [h, m] = [Math.floor(s / 3600), Math.floor(s / 60) % 60]
  return (h ? `${h}:${two(m)}` : `${m}`) + `:${two(s % 60)}` + (digits ? dot + `${n % unit}`.padStart(digits, '0') : '')
}
