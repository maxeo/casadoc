// L'immagine a livelli com'è scritta nello stato, e i conti che servono alla pagina: gli stessi dell'app (Geometry.kt, Edits.kt, Cutting.kt), così quello che si vede
// trascinando è quello che farà il telefono. Un movimento sono sei numeri: x' = a·x + b·y + c, y' = d·x + e·y + f.

export const STILL = [1, 0, 0, 0, 1, 0]
export const moveBy = (x, y) => [1, 0, x, 0, 1, y]
export const scaleBy = s => [s, 0, 0, 0, s, 0]
export const turnBy = degrees => {
  const r = degrees * Math.PI / 180
  return [Math.cos(r), -Math.sin(r), 0, Math.sin(r), Math.cos(r), 0]
}
/** Prima [m], poi [n]. */
export const then = (m, n) => [n[0] * m[0] + n[1] * m[3], n[0] * m[1] + n[1] * m[4], n[0] * m[2] + n[1] * m[5] + n[2], n[3] * m[0] + n[4] * m[3], n[3] * m[1] + n[4] * m[4], n[3] * m[2] + n[4] * m[5] + n[5]]
export const inverse = ([a, b, c, d, e, f]) => {
  const det = a * e - b * d
  return [e / det, -b / det, (b * f - c * e) / det, -d / det, a / det, (c * d - a * f) / det]
}
export const apply = (m, [x, y]) => [m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5]]
/** [m] intorno al punto [c]. */
export const about = ([x, y], m) => then(then(moveBy(-x, -y), m), moveBy(x, y))
export const zoomOf = m => Math.sqrt(Math.abs(m[0] * m[4] - m[1] * m[3]))
export const degreesOf = m => (m[0] * m[4] - m[1] * m[3] < 0 ? Math.atan2(-m[3], -m[0]) : Math.atan2(m[3], m[0])) * 180 / Math.PI

export const cornersOf = ([l, t, r, b]) => [[l, t], [r, t], [r, b], [l, b]]
export const around = points => [Math.min(...points.map(p => p[0])), Math.min(...points.map(p => p[1])), Math.max(...points.map(p => p[0])), Math.max(...points.map(p => p[1]))]
export const middle = ([l, t, r, b]) => [(l + r) / 2, (t + b) / 2]
const clamp = (v, low, high) => Math.min(high, Math.max(low, v))

// ---------------------------------------------------------------- i livelli

export const opacityOf = l => l.opacity ?? 1
export const blendOf = l => l.blend ?? 'NORMAL'
export const artOf = l => l?.picture?.made?.art
export const inside = l => l.group?.layers ?? []
/** Tutti i livelli, anche dentro i gruppi, dal più basso; un gruppo viene dopo quelli che contiene. */
export const every = layers => layers.flatMap(l => [...every(inside(l)), l])
export const find = (p, id) => id == null ? undefined : every(p.layers).find(l => l.id === id)
/** I gruppi che contengono [id], dal più largo. */
export const groupsOf = (p, id) => every(p.layers).filter(g => g.id !== id && g.group && every(inside(g)).some(l => l.id === id)).reverse()
export const siblings = (p, id) => every(p.layers).find(g => inside(g).some(l => l.id === id))?.group.layers ?? p.layers
export const shownIn = (p, id) => {
  const l = find(p, id)
  return !!l && !l.hidden && groupsOf(p, id).every(g => !g.hidden)
}
/** I quattro angoli di un livello in punti dell'immagine, anche girato; null se non ha un'immagine. */
export function corners(l) {
  if (l.picture) return cornersOf([0, 0, l.picture.pixels.width, l.picture.pixels.height]).map(p => apply(l.picture.place, p))
  const b = bounds(l)
  return b && cornersOf(b)
}
export function bounds(l) {
  const all = every([l]).filter(x => x.picture).flatMap(corners)
  return all.length ? around(all) : null
}
export const holds = (q, [x, y]) => {
  const sides = q.map((a, i) => { const b = q[(i + 1) % 4]; return (b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]) })
  return sides.every(s => s >= 0) || sides.every(s => s <= 0)
}
/** Quelli di [ids] che ci sono, dal basso; chi sta in un gruppo scelto è già compreso. */
export const picked = (p, ids) => {
  const of = all => all.flatMap(l => ids.has(l.id) ? [l.id] : of(inside(l)))
  return of(p.layers)
}
/** Se togliendo [ids] resta almeno un livello. */
export const removable = (p, ids) => every(p.layers).filter(l => !l.group).length > ids.flatMap(id => every([find(p, id)])).filter(l => !l.group).length

/** Se [id] si può unire scendendo: con quello sotto, o coi suoi agganciati. */
export function joins(p, id) {
  const l = find(p, id)
  if (!l || l.hidden) return false
  const near = siblings(p, id)
  const at = near.findIndex(x => x.id === id)
  const below = near[at - 1]
  if (l.clipped) return !!below
  return !!below && !below.clipped && !below.adjust
}

// quello che «Scontorna» ha messo dietro a un livello si ritrova dal nome, come nell'app
const BEHIND = '-behind.'
export const target = (p, selected) => {
  const all = every(p.layers)
  return all.find(l => selected?.startsWith(l.id + BEHIND)) ?? all.find(l => l.id === selected && l.picture) ?? all.filter(l => l.picture && !l.picture.made && shownIn(p, l.id) && !l.id.includes(BEHIND)).at(-1)
}
export const behind = (p, id) => every(p.layers).find(l => l.id.startsWith(id + BEHIND) && !l.id.slice((id + BEHIND).length).includes('.'))
export const behindKind = l => !l ? 'none' : l.group ? 'blur' : l.id.split('.').at(-1).startsWith('color') ? 'color' : 'photo'
export const behindColor = l => l && /\.color-([0-9a-f]+)$/.exec(l.id)?.[1]
export const softOf = (p, id) => find(p, `${id}${BEHIND}blur.soft`)

/** Di quanto aggiustare [box], che si sta spostando, perché si fermi al centro o ai bordi se è più vicino di [near]. */
export function snap(p, [l, t, r, b], near) {
  const along = (low, high, size) => [[size / 2, (low + high) / 2], [0, low], [size, high], [size, low], [0, high]].map(([guide, at]) => [guide - at, guide]).filter(([d]) => Math.abs(d) <= near).sort((x, y) => Math.abs(x[0]) - Math.abs(y[0]))[0] ?? [0, null]
  const [dx, x] = along(l, r, p.width)
  const [dy, y] = along(t, b, p.height)
  return { dx, dy, x, y }
}

// ---------------------------------------------------------------- una curva

/** La curva per i punti [knots], da 0 a 255: la stessa spline dell'app. */
export function spline(knots) {
  const [x, y] = [knots.map(k => k[0]), knots.map(k => k[1])]
  const n = x.length
  const bend = Array(n).fill(0)
  const u = Array(n).fill(0)
  for (let i = 1; i < n - 1; i++) {
    const part = (x[i] - x[i - 1]) / (x[i + 1] - x[i - 1])
    const p = part * bend[i - 1] + 2
    bend[i] = (part - 1) / p
    u[i] = (6 * ((y[i + 1] - y[i]) / (x[i + 1] - x[i]) - (y[i] - y[i - 1]) / (x[i] - x[i - 1])) / (x[i + 1] - x[i - 1]) - part * u[i - 1]) / p
  }
  for (let i = n - 2; i >= 0; i--) bend[i] = bend[i] * bend[i + 1] + u[i]
  return p => {
    if (p <= x[0]) return y[0]
    if (p >= x[n - 1]) return y[n - 1]
    let i = 0
    while (p > x[i + 1]) i++
    const h = x[i + 1] - x[i]
    const b = (p - x[i]) / h
    const a = 1 - b
    return clamp(a * y[i] + b * y[i + 1] + ((a * a * a - a) * bend[i] + (b * b * b - b) * bend[i + 1]) * h * h / 6, 0, 255)
  }
}

// ---------------------------------------------------------------- il ritaglio

export const SHAPES = { free: null, original: null, 1: 1, 43: 4 / 3, 169: 16 / 9 }

/** Il ritaglio di un'immagine [w] × [h]: `{ angle, box, shape, tall }`, con [box] com'è stato chiesto. Quello vero, senza angoli vuoti, è [frame]. */
export class Crop {
  constructor(w, h, { angle = 0, box = null, shape = 'free', tall = h > w } = {}) {
    Object.assign(this, { w, h, angle, box, shape, tall })
    const wanted = box ?? [0, 0, w, h]
    if (!angle) {
      const left = clamp(Math.round(wanted[0]), 0, w - 1)
      const top = clamp(Math.round(wanted[1]), 0, h - 1)
      this.frame = [left, top, clamp(Math.round(wanted[2]), left + 1, w), clamp(Math.round(wanted[3]), top + 1, h)]
    } else this.frame = this.#held(this.largest((wanted[2] - wanted[0]) / (wanted[3] - wanted[1])), wanted)
    this.least = clamp(Math.min(w, h) / 20, 1, 64)
  }

  get out() { return [Math.max(1, Math.floor(this.frame[2] - this.frame[0] + 1e-6)), Math.max(1, Math.floor(this.frame[3] - this.frame[1] + 1e-6))] }
  get untouched() { return !this.angle && this.frame[0] === 0 && this.frame[1] === 0 && this.frame[2] === this.w && this.frame[3] === this.h }
  get ratio() {
    if (this.shape === 'original') return this.w / this.h
    const r = SHAPES[this.shape]
    return r && this.tall ? 1 / r : r
  }
  with(change) { return new Crop(this.w, this.h, { angle: this.angle, box: this.box, shape: this.shape, tall: this.tall, ...change }) }
  shaped(shape, tall = this.tall) {
    const next = this.with({ shape, tall })
    return shape === 'free' ? next : next.with({ box: next.largest(next.ratio) })
  }

  largest(ratio) {
    const a = this.angle * Math.PI / 180
    const [c, s] = [Math.abs(Math.cos(a)), Math.abs(Math.sin(a))]
    const edge = this.angle ? 1 : 0
    const half = Math.max(0.001, Math.min((this.w / 2 - edge) / (ratio * c + s), (this.h / 2 - edge) / (ratio * s + c)))
    return [this.w / 2 - half * ratio, this.h / 2 - half, this.w / 2 + half * ratio, this.h / 2 + half]
  }
  #inside(b) {
    const back = about([this.w / 2, this.h / 2], turnBy(-this.angle))
    const edge = this.angle ? 1 - 1e-6 : -1e-6
    return cornersOf(b).map(p => apply(back, p)).every(([x, y]) => x >= edge && x <= this.w - edge && y >= edge && y <= this.h - edge)
  }
  /** [wanted], o il più vicino andando da [from], che va bene, verso di lui. */
  #held(from, wanted) {
    if (this.#inside(wanted)) return wanted
    const at = t => from.map((v, i) => v + (wanted[i] - v) * t)
    let [good, bad] = [0, 1]
    for (let i = 0; i < 40; i++) {
      const t = (good + bad) / 2
      if (this.#inside(at(t))) good = t
      else bad = t
    }
    return at(good)
  }

  /** Il riquadro dopo aver trascinato la maniglia [gx], [gy] (da -1 a 1; tutte e due zero lo sposta) a partire da [start]. */
  dragged(start, gx, gy, dx, dy) {
    const { w, h, least, ratio } = this
    const [l, t, r, b] = start
    if (!gx && !gy) {
      const x = clamp(dx, Math.min(0, -l), Math.max(0, w - r))
      const y = clamp(dy, Math.min(0, -t), Math.max(0, h - b))
      const across = this.#held(start, [l + x, t, r + x, b])
      return this.#held(across, [across[0], across[1] + y, across[2], across[3] + y])
    }
    if (!ratio) {
      const a = [...start]
      if (gx < 0) a[0] = clamp(l + dx, 0, Math.max(0, r - least))
      if (gx > 0) a[2] = clamp(r + dx, Math.min(w, l + least), w)
      const first = [...this.#held(start, a)]
      const c = [...first]
      if (gy < 0) c[1] = clamp(t + dy, 0, Math.max(0, b - least))
      if (gy > 0) c[3] = clamp(b + dy, Math.min(h, t + least), h)
      return this.#held(first, c)
    }
    const byWidth = r - l + gx * dx
    const byHeight = (b - t + gy * dy) * ratio
    const width = Math.max(least * Math.max(1, ratio), !gy ? byWidth : !gx ? byHeight : (byWidth + byHeight) / 2)
    const height = width / ratio
    const left = gx < 0 ? r - width : gx > 0 ? l : (l + r - width) / 2
    const top = gy < 0 ? b - height : gy > 0 ? t : (t + b - height) / 2
    return this.#held(start, [left, top, left + width, top + height])
  }
}
