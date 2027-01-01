// La foto sul tavolo: la si vede, la si ingrandisce e la si sposta. Sopra c'è un disegno a parte per maniglie, riquadri e pennelli. I punti sono quelli dell'immagine.
import { el, t } from '/base.js'
import { button } from './icons.js'
import { number } from './controls.js'

const SVG = 'http://www.w3.org/2000/svg'
const LARGEST = 2560
export const draw = (tag, props, ...inside) => {
  const e = document.createElementNS(SVG, tag)
  for (const [k, v] of Object.entries(props)) if (v != null) e.setAttribute(k, v)
  e.append(...inside)
  return e
}

export class Sight {
  width = 1
  height = 1
  zoom = 1
  x = 0
  y = 0
  fit = true
  /** La foto girata di tanti gradi intorno al centro, mentre la si raddrizza. */
  tilt = 0
  /** Com'era prima: finché si tiene premuto. */
  plain = false
  /** Quello che sta sopra la foto: riceve questo, e dà elementi SVG. */
  over = () => []
  /** I segni di quello che si è appena dipinto, finché non arriva l'immagine che li ha dentro. */
  ghosts = []

  #whole = null
  #near = null
  #mask = null
  #turn = 0
  #asked = 0
  #painted = 0

  /** [ask] chiede al telefono una zona; [tool] dà lo strumento in mano, coi suoi `down`, `move`, `up`, `cancel`, `hover`; [quick] apre gli strumenti rapidi. */
  constructor({ ask, tool, quick }) {
    this.ask = ask
    this.canvas = el('canvas', { role: 'img' })
    this.svg = draw('svg', { class: 'over', 'aria-hidden': 'true' })
    this.level = button('100%', () => this.to(1), { kind: 'plain num', name: 'zoom' })
    this.level.title = t('percent', number(100))
    const bar = el('div', { class: 'zoomer' }, button(t('zoom_out'), () => this.by(0.8), { sign: 'Minus', bare: true, key: 'Ctrl+-' }), this.level, button(t('zoom_in'), () => this.by(1.25), { sign: 'Add', bare: true, key: 'Ctrl++' }),
      button(t('fit'), () => this.whole(), { kind: 'plain', key: '0' }))
    this.badge = el('div', { class: 'badge', role: 'status', hidden: true })
    this.box = el('section', { class: 'stage', tabindex: 0, 'aria-label': t('layer_photo') }, this.canvas, this.svg, this.badge, bar)
    this.#listen(tool, quick)
    new ResizeObserver(() => this.#resized()).observe(this.box)
  }

  // ---------------------------------------------------------------- dove si guarda

  point = ([x, y]) => [(x - this.x) / this.zoom, (y - this.y) / this.zoom]
  out = ([x, y]) => [x * this.zoom + this.x, y * this.zoom + this.y]

  size(w, h) {
    if (w === this.width && h === this.height) return
    Object.assign(this, { width: w, height: h })
    this.#whole = this.#near = null
    this.canvas.setAttribute('aria-label', t('image', w, h))
    this.whole()
  }
  #resized() {
    const dense = devicePixelRatio || 1
    this.canvas.width = Math.round(this.box.clientWidth * dense)
    this.canvas.height = Math.round(this.box.clientHeight * dense)
    if (this.fit) this.whole()
    else this.#moved()
  }
  whole() {
    this.fit = true
    const [w, h] = [this.box.clientWidth, this.box.clientHeight]
    if (!w || !h) return
    const room = w < 500 ? 12 : 24
    this.zoom = Math.max(0.001, Math.min((w - room * 2) / this.width, (h - room - 64) / this.height))
    this.x = (w - this.width * this.zoom) / 2
    this.y = (h - 44 - this.height * this.zoom) / 2
    this.#moved()
  }
  /** Tanti punti dello schermo per ogni punto della foto, tenendo fermo quello in ([cx], [cy]). */
  to(zoom, cx = this.box.clientWidth / 2, cy = this.box.clientHeight / 2) {
    const least = Math.min(0.05, 40 / Math.max(this.width, this.height))
    const z = Math.min(32, Math.max(least, zoom))
    this.x = cx - (cx - this.x) * z / this.zoom
    this.y = cy - (cy - this.y) * z / this.zoom
    this.zoom = z
    this.fit = false
    this.#moved()
  }
  by(k, cx, cy) { this.to(this.zoom * k, cx, cy) }
  pan(dx, dy) {
    this.x += dx
    this.y += dy
    this.fit = false
    this.#moved()
  }
  #moved() {
    // un pezzo della foto resta sempre in vista
    const edge = 60
    this.x = Math.min(this.box.clientWidth - edge, Math.max(edge - this.width * this.zoom, this.x))
    this.y = Math.min(this.box.clientHeight - edge, Math.max(edge - this.height * this.zoom, this.y))
    this.level.textContent = `${number(this.zoom * 100, this.zoom < 0.1 ? 1 : 0)}%`
    this.paint()
    clearTimeout(this.#asked)
    this.#asked = setTimeout(() => this.look(), 60)
    this.seen?.()
  }

  /** La zona che si vede, nei punti della foto; null se si vede tutta. */
  area() {
    const [l, t] = this.point([0, 0])
    const [r, b] = this.point([this.box.clientWidth, this.box.clientHeight])
    const box = [Math.max(0, Math.floor(l)), Math.max(0, Math.floor(t)), Math.min(this.width, Math.ceil(r)), Math.min(this.height, Math.ceil(b))]
    return this.tilt || box[2] <= box[0] || box[3] <= box[1] || box[2] - box[0] >= this.width * 0.98 && box[3] - box[1] >= this.height * 0.98 ? null : box
  }
  look(moving) {
    const box = this.area()
    const long = box ? Math.max(box[2] - box[0], box[3] - box[1]) : Math.max(this.width, this.height)
    this.ask({ box, side: Math.round(Math.min(LARGEST, Math.max(64, long * this.zoom * (devicePixelRatio || 1)))), plain: this.plain, moving: !!moving })
    this.seen?.(true)
  }
  before(on) {
    if (this.plain === on) return
    this.plain = on
    this.badge.textContent = t('before')
    this.badge.hidden = !on
    this.paint()
    this.look()
  }

  // ---------------------------------------------------------------- disegnare

  async show(about, bytes) {
    const turn = ++this.#turn
    const image = await createImageBitmap(new Blob([bytes], { type: 'image/jpeg' })).catch(() => null)
    // intanto ne è arrivata una più nuova e già disegnata
    if (!image || turn < this.#painted) return
    this.#painted = turn
    const [l, t, r, b] = about.box
    const all = l <= 0 && t <= 0 && r >= this.width && b >= this.height
    if (all) this.#whole = { image, box: about.box }
    this.#near = all ? null : { image, box: about.box }
    this.last = about
    this.ghosts = this.ghosts.filter(g => !(about.revision >= g.until))
    this.paint()
  }
  /** La zona scelta: una maschera grigia con la zona che copre; null se non c'è. [dim]: quello che resta fuori si scurisce. */
  mask(image, box, dim) {
    this.#mask = image && { image: shade(image, dim), box }
    this.paint()
  }

  paint() {
    this.#frame ||= requestAnimationFrame(() => {
      this.#frame = 0
      this.#paint()
    })
  }
  #frame = 0
  #paint() {
    const g = this.canvas.getContext('2d')
    const dense = devicePixelRatio || 1
    g.setTransform(1, 0, 0, 1, 0, 0)
    g.clearRect(0, 0, this.canvas.width, this.canvas.height)
    g.setTransform(dense * this.zoom, 0, 0, dense * this.zoom, dense * this.x, dense * this.y)
    if (this.tilt) {
      g.translate(this.width / 2, this.height / 2)
      g.rotate(this.tilt * Math.PI / 180)
      g.translate(-this.width / 2, -this.height / 2)
    }
    const put = x => {
      if (!x) return
      // ingranditi molto i punti si vedono come sono
      g.imageSmoothingEnabled = this.zoom * (x.box[2] - x.box[0]) / x.image.width < 6
      g.drawImage(x.image, x.box[0], x.box[1], x.box[2] - x.box[0], x.box[3] - x.box[1])
    }
    put(this.#whole)
    put(this.#near)
    if (!this.plain) put(this.#mask)
    this.svg.replaceChildren(...this.plain ? [] : [...this.ghosts.map(x => x.draw(this)), ...this.over(this)].flat().filter(Boolean))
  }

  // ---------------------------------------------------------------- mouse, penna e dita

  #listen(tool, quick) {
    const box = this.box
    const fingers = new Map()
    let way = null
    // lo strumento di un gesto resta quello fino in fondo, anche se intanto i comandi si spengono
    let held = null
    let from = null
    let moved = false
    let pinch = null
    this.space = false
    const at = e => {
      const r = box.getBoundingClientRect()
      return [e.clientX - r.left, e.clientY - r.top]
    }
    const stop = () => {
      if (way === 'tool') held.cancel?.()
      way = null
    }
    this.drop = () => {
      const on = way === 'tool'
      stop()
      return on
    }
    box.addEventListener('pointerdown', e => {
      if (e.target.closest('.zoomer') || e.button === 2) return
      e.preventDefault()
      box.focus({ preventScroll: true })
      box.setPointerCapture(e.pointerId)
      fingers.set(e.pointerId, at(e))
      if (fingers.size === 2) {
        // due dita ingrandiscono e spostano, qualunque strumento ci sia
        stop()
        pinch = [...fingers.values()]
        return
      }
      if (fingers.size > 2) return
      from = at(e)
      moved = false
      held = tool()
      way = e.button === 1 || this.space || !held || held.down(this.point(from), e, from) === false ? 'pan' : 'tool'
      box.classList.toggle('grab', way === 'pan')
    })
    box.addEventListener('pointermove', e => {
      const now = at(e)
      if (!fingers.has(e.pointerId)) {
        tool()?.hover?.(this.point(now), now)
        return
      }
      const old = fingers.get(e.pointerId)
      fingers.set(e.pointerId, now)
      if (pinch) {
        if (fingers.size < 2) return
        const next = [...fingers.values()]
        const far = ([a, b]) => Math.hypot(a[0] - b[0], a[1] - b[1]) || 1
        const mid = ([a, b]) => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]
        const [p, q] = [mid(pinch), mid(next)]
        this.pan(q[0] - p[0], q[1] - p[1])
        this.by(far(next) / far(pinch), q[0], q[1])
        pinch = next
        return
      }
      if (!way) return
      if (!moved && Math.hypot(now[0] - from[0], now[1] - from[1]) < 3) return
      moved = true
      if (way === 'pan') return this.pan(now[0] - old[0], now[1] - old[1])
      // fra un evento e l'altro la penna ha fatto altri punti: la linea li vuole tutti
      const all = held.fine && e.getCoalescedEvents?.() || []
      for (const x of all.length ? all : [e]) held.move?.(this.point(at(x)), e, at(x))
    })
    const end = e => {
      if (!fingers.delete(e.pointerId)) return
      if (pinch) {
        if (!fingers.size) pinch = null
        return
      }
      if (way === 'tool') e.type === 'pointercancel' ? held.cancel?.() : held.up?.(this.point(at(e)), moved, e)
      way = null
      box.classList.remove('grab')
    }
    box.addEventListener('pointerup', end)
    box.addEventListener('pointercancel', end)
    box.addEventListener('pointerleave', () => fingers.size || tool()?.hover?.(null))
    box.addEventListener('wheel', e => {
      e.preventDefault()
      const k = e.deltaMode === 1 ? 24 : 1
      if (e.shiftKey && !e.ctrlKey) return this.pan(-(e.deltaX || e.deltaY) * k, 0)
      const [x, y] = at(e)
      this.by(Math.exp(-e.deltaY * k / (e.ctrlKey ? 200 : 500)), x, y)
    }, { passive: false })
    box.addEventListener('contextmenu', e => {
      e.preventDefault()
      stop()
      quick(e.clientX, e.clientY)
    })
    box.addEventListener('dblclick', e => e.target.closest('.zoomer') || tool()?.twice?.(this.point(at(e))))
  }
  /** Il punto della foto in mezzo a quello che si vede. */
  get middle() { return this.point([this.box.clientWidth / 2, this.box.clientHeight / 2]) }
}

/** Da una maschera grigia a quello che si stende sulla foto: una riga a tratti sul bordo, e con [dim] scuro dove non si è scelto. */
function shade(image, dim) {
  const [w, h] = [image.width, image.height]
  const c = new OffscreenCanvas(w, h)
  const g = c.getContext('2d', { willReadFrequently: true })
  g.drawImage(image, 0, 0)
  const all = g.getImageData(0, 0, w, h)
  const d = all.data
  const on = new Uint8Array(w * h)
  for (let i = 0; i < on.length; i++) on[i] = d[i * 4]
  for (let y = 0, i = 0; y < h; y++) for (let x = 0; x < w; x++, i++) {
    const v = on[i]
    const edge = v >= 128 && (x > 0 && on[i - 1] < 128 || x < w - 1 && on[i + 1] < 128 || y > 0 && on[i - w] < 128 || y < h - 1 && on[i + w] < 128)
    const c = edge && (x + y >> 2) % 2 ? 255 : 0
    d[i * 4] = d[i * 4 + 1] = d[i * 4 + 2] = c
    d[i * 4 + 3] = edge ? 255 : dim ? (255 - v) * 0.4 : 0
  }
  g.putImageData(all, 0, 0)
  return c
}
