// L'onda di un audio: quella grande coi suoi pezzi, da cui si sceglie, si segna e si taglia, e sopra una riga con tutto l'audio.
import { t, el, call, query } from '/base.js'
import { edit, live, run, locked, cancel } from './shell.js'
import { deck, pieces, starts, long, pieceAt, length, chosen, seek } from './tape.js'

const PEAKS = 100
// fin dove si ingrandisce, in punti al secondo
const CLOSEST = 800
const REACH = 8
const TOP = 22
// di un pezzo non resta mai meno di così
const SHORTEST = 20_000
const EVERY = [1e5, 2e5, 5e5, 1e6, 2e6, 5e6, 1e7, 3e7, 6e7, 3e8, 6e8, 18e8]

export const clock = (at, fine = true) => {
  const n = Math.max(0, Math.floor(at / 1e5))
  const [h, m, s] = [Math.floor(n / 36000), Math.floor(n / 600) % 60, Math.floor(n / 10) % 60]
  return `${h ? `${h}:${`${m}`.padStart(2, '0')}` : m}:${`${s}`.padStart(2, '0')}${fine ? `${comma()}${n % 10}` : ''}`
}
let mark = ''
const comma = () => mark ||= (1.5).toLocaleString(t('lang'))[1]

// ---------------------------------------------------------------- i picchi

const waves = new Map()
/** Chiede al telefono le onde che ha e che qui ancora non ci sono. */
export function fetchWaves(done) {
  for (const [file, f] of Object.entries(edit.state.files)) {
    if (!f.wave || waves.has(file)) continue
    waves.set(file, null)
    call(query('/api/edit/wave', { id: edit.session.id, file })).then(r => r.arrayBuffer()).then(b => {
      waves.set(file, new Uint8Array(b))
      done()
    }).catch(() => waves.delete(file))
  }
}

/** Quanto è alto il suono del pezzo [p] fra [from] e [to], tempi del pezzo, da 0 a 1: col suo volume e le sue sfumature. */
function tall(peaks, p, from, to) {
  if (!peaks?.length) return 0.04
  const last = peaks.length - 1
  const a = Math.min(last, Math.floor((p.start + from * p.speed) * PEAKS / 1e6))
  const b = Math.min(last, Math.max(a, Math.floor((p.start + to * p.speed) * PEAKS / 1e6)))
  let top = 0
  for (let i = a; i <= b; i++) if (peaks[i] > top) top = peaks[i]
  let level = top / 255 * 10 ** (p.gain / 20)
  if (from < p.in) level *= from / p.in
  const left = long(p) - to
  if (left < p.out) level *= Math.max(0, left) / p.out
  // il parlato è quasi tutto piano: così si vede anche quello
  return Math.max(0.03, Math.min(1, level) ** 0.7)
}

function bars(g, width, top, room, x, ink) {
  const all = starts()
  pieces().forEach((p, i) => {
    const [a, b] = [x(all[i]), x(all[i + 1])]
    if (b < 0 || a > width || b <= a) return
    const peaks = waves.get(p.file)
    const each = long(p) / ((b - a) / 3)
    g.fillStyle = ink(p)
    // le barre stanno ferme rispetto al pezzo: scorrendo non tremano
    for (let n = Math.max(0, Math.floor(-a / 3)); a + n * 3 < Math.min(b, width); n++) {
      const h = tall(peaks, p, n * each, Math.min((n + 1) * each, long(p))) * room
      g.fillRect(a + n * 3, top + (room - h) / 2, Math.min(2, b - a), h)
    }
  })
}

function sheet(canvas) {
  const [w, h, d] = [canvas.clientWidth, canvas.clientHeight, devicePixelRatio || 1]
  if (canvas.width !== Math.round(w * d) || canvas.height !== Math.round(h * d)) Object.assign(canvas, { width: Math.round(w * d), height: Math.round(h * d) })
  const g = canvas.getContext('2d')
  g.setTransform(d, 0, 0, d, 0, 0)
  g.clearRect(0, 0, w, h)
  return [g, w, h]
}
const colors = {}
const ink = name => colors[name] ??= getComputedStyle(document.documentElement).getPropertyValue(`--${name}`).trim()

// ---------------------------------------------------------------- le due onde

/** Quello che si vede: `zoom` in punti al secondo, `left` l'istante a sinistra. Con zoom null si vede tutto. */
const sight = { zoom: null, left: 0 }
export class Waves {
  constructor() {
    this.small = el('canvas', { class: 'tape small', role: 'slider', tabindex: 0, 'aria-label': t('sound_overview'), 'data-k': 'overview' })
    this.big = el('canvas', { class: 'tape', role: 'slider', tabindex: 0, 'aria-label': t('sound_wave'), 'data-k': 'wave' })
    this.#overview()
    this.#strip()
    new ResizeObserver(() => this.paint()).observe(this.big)
  }

  get width() { return this.big.clientWidth || 1 }
  get least() { return this.width / Math.max(length() / 1e6, 0.02) }
  get zoom() { return Math.max(this.least, sight.zoom ?? this.least) }
  x = at => (at - sight.left) / 1e6 * this.zoom
  time = x => sight.left + x / this.zoom * 1e6

  /** Ingrandisce di [by] tenendo fermo l'istante sotto [x], o il cursore. */
  by(by, x = this.x(deck.at)) {
    if (x < 0 || x > this.width) x = this.width / 2
    const at = this.time(x)
    const z = Math.min(Math.max(CLOSEST, this.least), this.zoom * by)
    sight.zoom = z <= this.least * 1.001 ? null : z
    sight.left = at - x / this.zoom * 1e6
    this.paint()
  }
  whole() {
    sight.zoom = null
    this.paint()
  }
  scroll(by) {
    sight.left += by / this.zoom * 1e6
    this.paint()
  }
  /** Porta in vista il cursore, se non c'è; ascoltando si gira pagina. */
  follow() {
    const x = this.x(deck.at)
    if (x < 0 || x > this.width - 4) sight.left = deck.at - this.width * 0.1 / this.zoom * 1e6
    this.paint()
  }

  #asked = 0
  paint() {
    this.#asked ||= requestAnimationFrame(() => {
      this.#asked = 0
      if (edit.state) this.#draw()
    })
  }

  #draw() {
    const room = this.width / this.zoom * 1e6
    sight.left = Math.max(0, Math.min(sight.left, length() - room))
    const said = `${clock(deck.at)} / ${clock(length())}`
    for (const c of [this.small, this.big]) {
      c.setAttribute('aria-valuemin', 0)
      c.setAttribute('aria-valuemax', Math.round(length() / 1e6))
      c.setAttribute('aria-valuenow', Math.round(deck.at / 1e6))
      c.setAttribute('aria-valuetext', said)
    }
    const all = starts()
    {
      const [g, w, h] = sheet(this.small)
      const x = at => at / Math.max(1, length()) * w
      bars(g, w, 3, h - 6, x, () => ink('dim'))
      g.fillStyle = ink('warm')
      for (const [a, b] of deck.gaps) g.fillRect(x(a), 0, Math.max(1, x(b) - x(a)), 3)
      g.fillStyle = ink('back')
      for (const at of all.slice(1, -1)) g.fillRect(x(at) - 1, 0, 2, h)
      const [a, b] = [x(sight.left), x(sight.left + room)]
      g.globalAlpha = 0.16
      g.fillStyle = ink('main')
      g.fillRect(a, 0, Math.max(3, b - a), h)
      g.globalAlpha = 1
      g.strokeStyle = ink('main')
      g.strokeRect(a + 0.5, 0.5, Math.max(3, b - a) - 1, h - 1)
      g.fillRect(x(deck.at) - 1, 0, 2, h)
    }
    const [g, w, h] = sheet(this.big)
    const tall = h - TOP
    const mine = chosen()
    const every = EVERY.find(e => e / 1e6 * this.zoom >= 76) ?? EVERY.at(-1)
    g.font = '11px system-ui, sans-serif'
    g.textBaseline = 'middle'
    for (let at = Math.floor(sight.left / every) * every; this.x(at) < w && at <= length(); at += every) {
      g.fillStyle = ink('edge')
      g.fillRect(this.x(at), 0, 1, TOP - 4)
      g.fillStyle = ink('dim')
      g.fillText(clock(at, every < 1e6), this.x(at) + 4, 9)
    }
    pieces().forEach((p, i) => {
      const [a, b] = [this.x(all[i]), this.x(all[i + 1])]
      if (b < 0 || a > w) return
      const gap = b - a > 6 ? 1 : 0
      g.fillStyle = ink(p === mine ? 'pick' : 'soft')
      g.beginPath()
      g.roundRect(a + gap, TOP, Math.max(1, b - a - gap * 2), tall, 7)
      g.fill()
    })
    bars(g, w, TOP + 20, tall - 26, this.x, p => ink(p === mine ? 'pick-text' : 'main'))
    pieces().forEach((p, i) => {
      const [a, b] = [Math.max(0, this.x(all[i])), this.x(all[i + 1])]
      if (b - a < 60 || a > w) return
      g.fillStyle = ink(p === mine ? 'pick-text' : 'dim')
      g.fillText(p.quiet ? t('quiet') : t('piece', i + 1), a + 9, TOP + 11)
    })
    // quello che si sente sotto è una riga in fondo
    g.fillStyle = ink('warm')
    const bed = edit.state.project.bed
    if (bed && bed.at < length()) g.fillRect(this.x(bed.at), h - 4, this.x(bed.repeat ? length() : Math.min(length(), bed.at + bed.total - bed.skip)) - this.x(bed.at), 3)
    for (const [a, b] of deck.gaps.map(s => s.map(this.x))) {
      if (b < 0 || a > w) continue
      g.globalAlpha = 0.25
      g.fillRect(a, TOP, b - a, tall)
      g.globalAlpha = 1
      for (const x of [a, b]) g.fillRect(x - 0.5, TOP, 1, tall)
    }
    const span = deck.span ?? (deck.from != null ? [Math.min(deck.from, deck.at), Math.max(deck.from, deck.at)] : null)
    if (span) {
      const [a, b] = span.map(this.x)
      g.globalAlpha = 0.25
      g.fillStyle = ink('warm')
      g.fillRect(a, TOP, b - a, tall)
      g.globalAlpha = 1
      for (const x of [a, b]) g.fillRect(x - 1, TOP, 2, tall)
    }
    if (mine) {
      const i = pieces().indexOf(mine)
      for (const x of [this.x(all[i]), this.x(all[i + 1])]) {
        g.fillStyle = ink('main')
        g.beginPath()
        g.roundRect(x - 4, TOP, 8, tall, 4)
        g.fill()
        g.fillStyle = ink('on')
        g.fillRect(x - 0.5, TOP + tall / 2 - 9, 1, 18)
      }
    }
    g.fillStyle = ink('text')
    g.fillRect(this.x(deck.at) - 1, 0, 2, h)
  }

  // ---------------------------------------------------------------- le mani

  #overview() {
    const c = this.small
    c.addEventListener('pointerdown', e => {
      if (e.button) return
      c.setPointerCapture(e.pointerId)
      const go = m => {
        seek((m.clientX - c.getBoundingClientRect().left) / c.clientWidth * length())
        sight.left = deck.at - this.width / 2 / this.zoom * 1e6
        this.paint()
      }
      go(e)
      c.onpointermove = go
      c.onpointerup = c.onpointercancel = () => { c.onpointermove = null }
    })
  }

  /** Quale bordo del pezzo scelto c'è sotto [x]: `start`, `end` o null. */
  #edge(x) {
    const p = chosen()
    if (!p || locked()) return null
    const i = pieces().indexOf(p)
    const all = starts()
    return Math.abs(this.x(all[i + 1]) - x) <= REACH ? 'end' : Math.abs(this.x(all[i]) - x) <= REACH ? 'start' : null
  }

  #drop = null
  /** Lascia perdere quello che si sta trascinando; vero se c'era. */
  drop() {
    if (!this.#drop) return false
    this.#drop()
    return true
  }

  #strip() {
    const c = this.big
    const place = e => e.clientX - c.getBoundingClientRect().left
    c.addEventListener('pointermove', e => { if (!this.#drop) c.style.cursor = this.#edge(place(e)) ? 'ew-resize' : 'text' })
    c.addEventListener('pointerdown', e => {
      if (e.button) return
      c.setPointerCapture(e.pointerId)
      const from = place(e)
      const edge = this.#edge(from)
      const piece = edge && { ...chosen() }
      const first = this.time(from)
      const was = [deck.span, deck.piece]
      let moved = false
      let last = null
      const end = () => {
        c.onpointermove = c.onpointerup = c.onpointercancel = null
        this.#drop = null
      }
      this.#drop = () => {
        end()
        if (edge) cancel()
        ;[deck.span, deck.piece] = was
        deck.marked()
      }
      c.onpointermove = m => {
        const x = place(m)
        if (!moved && Math.abs(x - from) < 4) return
        moved = true
        if (edge) {
          const by = (x - from) / this.zoom * 1e6 * piece.speed
          const least = Math.min(SHORTEST * piece.speed, piece.end - piece.start)
          const now = chosen()
          if (!now) return this.#drop?.()
          // la pagina lo mostra subito; il telefono fa lo stesso conto
          const at = Math.round(edge === 'start' ? Math.min(piece.end - least, Math.max(0, piece.start + by)) : Math.max(piece.start + least, Math.min(piece.total, piece.end + by)))
          now[edge] = at
          edit.state.length = starts().at(-1)
          live('trim', last = { piece: piece.id, [edge]: at })
        } else {
          const at = Math.min(length(), Math.max(0, this.time(Math.min(this.width, Math.max(0, x)))))
          deck.span = [Math.round(Math.min(first, at)), Math.round(Math.max(first, at))]
          deck.from = deck.piece = null
        }
        this.paint()
      }
      c.onpointerup = () => {
        end()
        if (edge) return last && run('trim', last)
        if (moved) return deck.marked()
        deck.span = deck.from = null
        const at = this.time(from)
        if (at <= length()) deck.piece = pieces()[pieceAt(at)].id
        seek(at)
        deck.marked()
      }
      c.onpointercancel = () => this.drop()
    })
    c.addEventListener('wheel', e => {
      e.preventDefault()
      if (e.ctrlKey || e.metaKey) this.by(e.deltaY < 0 ? 1.25 : 0.8, place(e))
      else this.scroll(Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY)
    }, { passive: false })
  }
}
