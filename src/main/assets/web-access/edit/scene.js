// L'immagine ferma del montaggio in pezzi: le riprese una per una, come le dà il telefono con gli effetti e le zone già coperte, e i testi già disegnati. Mentre si trascina le
// rimette insieme la pagina, senza chiedere niente; i conti sono quelli di PairGeometry.
import { edit } from './shell.js'
import { bench, project, timeIn } from './bench.js'
import { find, laid, clipAt, lookAt, inset, across, extent, clamp } from './montage.js'
import { messages, NEWS } from './wire.js'
import { Composer, BELOW } from './compose.js'

const FULL = [0, 0, 1, 1]
const plain = f => f.x === 0.5 && f.y === 0.5 && f.zoom === 1

// ---------------------------------------------------------------- le misure, uguali a quelle del telefono

/** La parte del fotogramma dalla parte di [first] della linea di [l], come poligono. */
function region(l, first, aspect) {
  const n = across(l.tilt, aspect)
  const far = (l.split - 0.5) * extent(n, aspect)
  const side = ([x, y]) => (n[0] * (x - 0.5) * aspect + n[1] * (y - 0.5) - far) * (first ? 1 : -1)
  const box = [[0, 0], [1, 0], [1, 1], [0, 1]]
  return box.flatMap((a, i) => {
    const b = box[(i + 1) % 4]
    const [p, q] = [side(a), side(b)]
    const f = p / (p - q)
    return [...p <= 0 ? [a] : [], ...p * q < 0 ? [[a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f]] : []]
  })
}
/** Dove sta la ripresa [i], `[sinistra, alto, destra, basso]`; null se non si vede. */
export function slot(l, i, aspect) {
  if (l.layout === 'INSET') {
    if ((i === 0) !== l.swapped) return FULL
    const r = inset(l, aspect)
    return [r.x, r.y, r.x + r.w, r.y + r.h]
  }
  if (l.layout !== 'HALVES') return (l.layout === 'FIRST') === (i === 0) ? FULL : null
  const part = region(l, (i === 0) !== l.swapped, aspect)
  const [xs, ys] = [part.map(p => p[0]), part.map(p => p[1])]
  return [Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys)]
}
/** Che parte di una ripresa di forma [source] riempie [to], con l'inquadratura [f]. */
export function windowOf(to, source, f, aspect, keep = false) {
  const target = (to[2] - to[0]) * aspect / (to[3] - to[1])
  const [width, height] = [Math.min(1, target / source), Math.min(1, source / target)]
  const zoom = clamp(keep ? Math.max(f.zoom, width / (2 * Math.min(f.x, 1 - f.x)), height / (2 * Math.min(f.y, 1 - f.y))) : f.zoom, 1, 4)
  const [w, h] = [width / zoom, height / zoom]
  const [x, y] = [clamp(f.x, w / 2, 1 - w / 2), clamp(f.y, h / 2, 1 - h / 2)]
  return [x - w / 2, y - h / 2, x + w / 2, y + h / 2]
}
/** Lo stesso nell'immagine già adattata al fotogramma, che attorno può avere le bande. */
function crop(to, source, f, aspect, framed, fill) {
  if (!fill && to === FULL && plain(f) && !framed) return FULL
  const [w, h] = [Math.min(1, source / aspect), Math.min(1, aspect / source)]
  const r = windowOf(to, source, f, aspect, framed)
  return [(1 - w) / 2 + r[0] * w, (1 - h) / 2 + r[1] * h, (1 - w) / 2 + r[2] * w, (1 - h) / 2 + r[3] * h]
}
/** La ripresa [i] si sposta dentro il suo posto di [dx], [dy], da 0 a 1 del fotogramma, e si ferma dove finisce. */
export function framedBy(l, i, source, dx, dy, aspect, scale = 1) {
  const to = slot(l, i, aspect)
  if (!to) return l
  const k = i ? 'other' : 'first'
  const now = windowOf(to, source, l[k], aspect)
  const zoom = clamp(l[k].zoom * scale, 1, 4)
  const next = { x: (now[0] + now[2]) / 2 - dx / (to[2] - to[0]) * (now[2] - now[0]), y: (now[1] + now[3]) / 2 - dy / (to[3] - to[1]) * (now[3] - now[1]), zoom }
  const r = windowOf(to, source, next, aspect)
  return { ...l, [k]: { x: (r[0] + r[2]) / 2, y: (r[1] + r[3]) / 2, zoom } }
}
/** Se la ripresa [i] ha altro da far vedere: `[in orizzontale, in verticale]`. */
export function roomOf(l, i, source, aspect) {
  const to = slot(l, i, aspect)
  if (!to) return [false, false]
  const r = windowOf(to, source, l[i ? 'other' : 'first'], aspect)
  return [r[2] - r[0] < 0.999, r[3] - r[1] < 0.999]
}

/**
 * Compone [all], che dice il telefono, con [composer]: [lookOf] dà la disposizione di ogni pezzo, [titleAt] il posto di ogni testo, `{ x, y, scale }`.
 * Del pezzo [ghost] si vede, attenuata, anche la parte della ripresa che resta fuori dal riquadro. */
export function compose(composer, all, lookOf, titleAt, ghost = null) {
  const { width, height } = all
  const aspect = width / height
  const thick = 4 * Math.min(width, height) / 720
  composer.start(width, height, all.layers[0].ground)
  for (const x of all.layers) {
    const ground = x.ground
    const name = i => i === 0 && x.over ? BELOW : `${x.id}:${i}`
    const there = i => i === 0 && x.over || composer.has(name(i))
    // una ripresa sola
    if (!x.look) {
      const f = x.framing ?? { x: 0.5, y: 0.5, zoom: 1 }
      if (there(0)) composer.pair({ over: { name: name(0), to: FULL, from: crop(FULL, x.shape ?? aspect, f, aspect, !!x.framing || all.fill, false) }, ground })
      continue
    }
    const l = lookOf(x)
    const halves = l.layout === 'HALVES'
    const soft = halves ? l.feather > 0 : l.layout === 'INSET' && (l.feather > 0 || l.opacity < 1)
    const shot = (i, look = l) => {
      const to = slot(look, i, aspect)
      const f = l[i ? 'other' : 'first']
      if (!to || !there(i)) return null
      const from = crop(to, (i ? x.otherShape : x.shape) ?? aspect, f, aspect, all.fill && plain(f), halves)
      const { width: w, height: h } = i === 0 && x.over ? all : composer.sizeOf(name(i))
      // il telefono prende punti interi, tranne quando mescola
      return { name: name(i), to, from: soft ? from : from.map((v, k) => Math.round(v * (k % 2 ? h : w)) / (k % 2 ? h : w)) }
    }
    if (halves) {
      const n = across(l.tilt, aspect)
      const reach = (n[0] * aspect / 2 + n[1] / 2 + (l.split - 0.5) * extent(n, aspect)) * height
      // mescolando sopra c'è la prima, se no l'altra
      const top = soft ? 0 : 1
      const way = (top === 0) !== l.swapped ? 1 : -1
      composer.pair({ under: shot(1 - top), over: shot(top), soft, ground, line: { x: n[0] * way, y: n[1] * way, reach: reach * way, feather: l.feather * Math.min(aspect, 1) / 4 * height } })
    } else if (l.layout === 'INSET') {
      const top = l.swapped ? 0 : 1
      const r = inset(l, aspect)
      const over = shot(top)
      let under = shot(1 - top)
      if (ghost === x.id && over) {
        composer.pair({ over: under, ground })
        under = { name: BELOW, to: FULL, from: FULL }
        const { width: w, height: h } = composer.sizeOf(over.name) ?? all
        const [sx, sy] = [(over.to[2] - over.to[0]) * width / (over.from[2] - over.from[0]) / w, (over.to[3] - over.to[1]) * height / (over.from[3] - over.from[1]) / h]
        const source = (top ? x.otherShape : x.shape) ?? aspect
        const [pw, ph] = [Math.min(1, source / aspect), Math.min(1, aspect / source)]
        composer.place(over.name, [sx, 0, 0, sy, over.to[0] * width - over.from[0] * w * sx, over.to[1] * height - over.from[1] * h * sy], 0.35, [(1 - pw) / 2, (1 - ph) / 2, (1 + pw) / 2, (1 + ph) / 2])
      }
      composer.pair({ under, over, soft, ground, inset: { to: slot(l, top, aspect), radius: l.shape === 'CIRCLE' ? 1 : l.corner, feather: l.feather * Math.min(r.w * aspect, r.h) / 2 * height, opacity: l.opacity,
        thick, ink: l.border === 'NONE' || l.feather > 0 || !there(top) && !soft ? null : l.border === 'ACCENT' ? x.accent : x.white } })
    } else if (l.layout === 'FIRST') {
      if (!x.over || !plain(l.first)) composer.pair({ over: shot(0), ground })
    } else composer.pair({ under: x.clear ? shot(0, { ...l, layout: 'FIRST' }) : null, over: shot(1), ground })
  }
  for (const x of all.titles) {
    const name = `title:${x.id}`
    const size = composer.sizeOf(name)
    const at = size && titleAt(x.id)
    if (!at) continue
    const s = at.scale ?? 1
    composer.place(name, [s, 0, 0, s, Math.round(at.x * width - size.width * s / 2), Math.round(at.y * height - size.height * s / 2)])
  }
  composer.show(Math.trunc(all.dark * 255) / 255)
}

/** Mette in [composer] le immagini che arrivano in [bytes], e dà le notizie che le descrivono. */
export async function unpack(composer, bytes) {
  let all = null
  const shots = []
  messages((kind, about, data) => {
    if (kind === NEWS) all = about
    else shots.push(createImageBitmap(new Blob([data], { type: about.type }), { premultiplyAlpha: 'premultiply' }))
  })(bytes)
  const images = await Promise.all(shots)
  composer.free()
  const put = (name, i) => i != null && composer.put(name, images[i])
  for (const x of all.layers) {
    put(`${x.id}:0`, x.first)
    put(`${x.id}:1`, x.other)
  }
  for (const x of all.titles) put(`title:${x.id}`, x.shot)
  for (const i of images) i.close()
  return all
}

// ---------------------------------------------------------------- quella di adesso

// quello che si sposta senza rifare le riprese
const free = ({ x, y, size, corner, split, tilt, feather, opacity, shape, border, first, other, moves, ...rest }) => rest

export class Scene {
  #all = null
  #key = null
  #wanted = null
  #cut = null
  #wait = 0
  #refused = false

  constructor(canvas) { this.composer = new Composer(canvas) }

  /** Da che cosa dipendono le riprese: finché è uguale valgono ancora. */
  #keyNow() {
    const p = project()
    const { clips, overlays, sounds, titles, name, ...whole } = p
    const m = laid(p)
    const at = bench.at
    const bare = x => {
      const l = x.kind === 'over' || x.second ? lookAt(x, timeIn(x)) : null
      return [x.kind === 'over' ? free(x) : { ...x, second: x.second && free(x.second) }, l && [l.layout, l.swapped]]
    }
    const c = clipAt(p, at)
    return JSON.stringify([at, m.length, whole, c && bare(c), m.overs.filter(x => at >= x.at && at < x.until).map(bare), m.titles.filter(x => at >= x.at && at < x.until).map(({ x, y, ...rest }) => rest)])
  }

  get ready() { return this.composer.ready && !!this.#all && this.#key === this.#keyNow() }
  /** Le forme delle riprese del pezzo [id], senza le bande; null se non si sanno ancora. */
  shapes(id) {
    const x = this.#all?.layers.find(l => l.id === id)
    const whole = x && this.#all.width / this.#all.height
    return x ? [x.shape ?? whole, x.otherShape ?? whole] : null
  }

  /** Le riprese di adesso stanno arrivando. */
  get coming() { return !!this.#wanted && this.#wanted === this.#keyNow() && !this.#refused }

  /** Chiede le riprese di adesso, se non ci sono già, appena è un momento tranquillo; o subito, con [now]. */
  want(side, now) {
    clearTimeout(this.#wait)
    if (!this.composer.ready) return
    if (now) return void this.#fetch(side)
    this.#wait = setTimeout(() => this.#fetch(side), 150)
  }
  async #fetch(side) {
    const key = this.#keyNow()
    if (edit.session.gesture || key === this.#key || key === this.#wanted) return
    this.#cut?.abort()
    const cut = this.#cut = new AbortController()
    this.#wanted = key
    this.#refused = false
    try {
      const b = await edit.session.blob('pieces', { at: bench.at, side }, cut.signal)
      if (cut.signal.aborted) return
      // se il telefono non le dà si resta come prima, e non si insiste finché non cambia qualcosa
      if (!b) return void (this.#refused = true)
      const bytes = new Uint8Array(await b.arrayBuffer())
      if (cut.signal.aborted || key !== this.#keyNow()) return void (this.#wanted = null)
      this.#all = null
      const all = await unpack(this.composer, bytes)
      if (cut.signal.aborted || this.#cut !== cut) return
      this.#all = all
      this.#key = key
      this.#wanted = null
      bench.view.paint()
    } catch (e) {
      if (this.#cut === cut) this.#wanted = null
      if (!e.off && e.name !== 'AbortError' && e.name !== 'InvalidStateError') throw e
    }
  }
  /** Lascia le riprese: ci si è spostati, o il video va. */
  free() {
    clearTimeout(this.#wait)
    this.#cut?.abort()
    this.#wanted = null
    if (!this.#all) return
    this.#all = this.#key = null
    this.composer.free()
  }

  /** Disegna com'è il montaggio con [looks], la disposizione di qualche pezzo, e [titles], il posto di qualche testo. */
  draw({ looks = {}, titles = {}, ghost = null }) {
    const p = project()
    compose(this.composer, this.#all, layer => {
      const x = find(p, layer.id)
      const now = looks[layer.id] ?? (x && lookAt(x, timeIn(x)))
      // con una traccia nascosta, o una ripresa che lì non c'è, la vista la decide il telefono
      return now ? { ...now, layout: layer.look.layout, swapped: layer.look.swapped } : layer.look
    }, id => titles[id] ?? find(p, id), ghost)
  }
}
