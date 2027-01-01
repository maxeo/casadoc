// L'anteprima: in pausa l'immagine ferma che manda il telefono, con «Riproduci» il video che va. Sopra c'è un disegno per spostare scritte, riquadri e zone col mouse.
import { t, el, say, Problem, Out } from '/base.js'
import { edit } from './shell.js'
import { icon, button } from './icons.js'
import { draw } from './sight.js'
import { bench, plan, project, seek, clock } from './bench.js'
import { points, FRAME, SECOND, clamp } from './montage.js'
import { Film, playable, Unplayable } from './film.js'

// il lato più lungo che si chiede, fermo e mentre ci si sposta
const STILL = 1600
const MOVING = 640

export class Screen {
  /** Ferma, in attesa di partire, o che va. */
  mode = 'still'
  aspect = 16 / 9
  /** L'immagine di un pezzo solo, com'è nel suo file, al posto del montaggio: `{ key, aspect, load() }`. */
  raw = null
  #until = null
  #back = null
  #turn = 0
  #painted = 0
  #waiting = 0
  #idle = 0
  #again = null
  // il lato chiesto per l'ultima immagine ferma
  #asked = STILL
  #tries = 0
  #want = null

  constructor() {
    this.canvas = el('canvas', { role: 'img', 'aria-label': t('preview') })
    this.video = el('video', { playsinline: true, tabindex: -1, 'aria-hidden': 'true', preload: 'auto' })
    this.svg = draw('svg', { class: 'over', 'aria-hidden': 'true' })
    this.wait = el('div', { class: 'waiting', role: 'status', hidden: true }, el('i', {}), el('span', {}, t('working')))
    this.frame = el('div', { class: 'shown' }, this.video, this.canvas, this.svg)
    this.stage = el('div', { class: 'show', tabindex: 0, role: 'group', 'aria-label': t('preview') }, this.frame, this.wait)
    this.time = el('div', { class: 'time num', role: 'timer' }, el('strong', {}), el('span', {}))
    this.go = button(t('play'), () => this.toggle(), { sign: 'Play', bare: true, key: 'Space', name: 'play', kind: 'play' })
    this.full = button(t('full'), () => this.fill(), { sign: 'Full', bare: true, key: 'F', name: 'full' })
    this.bar = el('div', { class: 'player' }, this.time, el('div', { class: 'row' }, button(t('previous_edit'), () => this.jump(-1), { sign: 'Before', bare: true, key: '↑', name: 'previous' }), this.go,
      button(t('next_edit'), () => this.jump(1), { sign: 'After', bare: true, key: '↓', name: 'next' })), el('div', { class: 'row end' }, button(t('review'), () => this.review(), { sign: 'Around', bare: true, key: 'Shift+Space', name: 'review' }), this.full))
    this.box = el('section', { class: 'viewer' }, this.stage, this.bar)
    this.film = new Film(this.video, { broken: () => this.#cut() })
    this.#listen()
    new ResizeObserver(() => this.#fit()).observe(this.stage)
  }

  // ---------------------------------------------------------------- l'immagine ferma

  /** L'indicatore si è spostato, o si guarda altro. */
  went() {
    this.tell()
    this.#again = null
    if (this.mode !== 'still') return this.play(bench.at)
    this.look(true)
    this.paint()
  }
  /** Chiede l'immagine di adesso: piccola se ci si sta spostando, e poi com'è. */
  look(moving) {
    clearTimeout(this.#idle)
    if (moving) this.#idle = setTimeout(() => this.look(), 220)
    if (this.raw) {
      if (!moving) this.#loadRaw()
      return
    }
    if (!moving) this.#asked = this.#side()
    edit.session.look({ at: bench.at, side: Math.min(this.#side(), moving ? MOVING : STILL) })
    this.#want = bench.at
    this.#expect()
  }
  /** Il lato che serve per vederla bene, com'è grande adesso il riquadro. */
  #side() {
    return clamp(Math.round(Math.max(this.frame.clientWidth, this.frame.clientHeight) * (devicePixelRatio || 1)), 64, STILL)
  }
  async #loadRaw() {
    const { raw } = this
    this.#expect()
    const turn = ++this.#turn
    const image = await raw.load()
    if (raw !== this.raw || turn < this.#painted) return
    this.#arrived()
    if (!image) return
    this.#painted = turn
    this.#put(image)
  }
  /** Un'immagine dal telefono. */
  async picture(about, bytes) {
    if (this.raw) return
    const turn = ++this.#turn
    const image = await createImageBitmap(new Blob([bytes], { type: 'image/jpeg' })).catch(() => null)
    // mentre il video va, o ne è già arrivata una più nuova
    if (!image || this.raw || this.mode === 'playing' || turn < this.#painted) return image?.close()
    this.#painted = turn
    if (about.at === this.#want && this.mode === 'still') this.#arrived()
    if (Math.abs(this.aspect - about.width / about.height) > 0.01) {
      this.aspect = about.width / about.height
      this.#fit()
    }
    this.#put(image)
    image.close()
  }
  #put(image) {
    this.canvas.width = image.width
    this.canvas.height = image.height
    this.canvas.getContext('2d').drawImage(image, 0, 0)
    this.paint()
  }
  /** Al posto del montaggio l'immagine [raw], o di nuovo lui. */
  show(raw) {
    if (raw?.key === this.raw?.key) return
    this.raw = raw
    if (raw && this.mode !== 'still') this.pause()
    this.#fit()
    this.look()
  }
  /** Il colore del punto [x], [y], da 0 a 1. */
  color([x, y]) {
    const [r, g, b] = this.canvas.getContext('2d').getImageData(clamp(Math.floor(x * this.canvas.width), 0, this.canvas.width - 1), clamp(Math.floor(y * this.canvas.height), 0, this.canvas.height - 1), 1, 1).data
    return `#${(r << 16 | g << 8 | b).toString(16).padStart(6, '0')}`
  }

  // un'attesa si dice solo se dura
  #expect() {
    clearTimeout(this.#waiting)
    this.#waiting = setTimeout(() => { this.wait.hidden = false }, 400)
  }
  #arrived() {
    clearTimeout(this.#waiting)
    this.wait.hidden = true
  }

  // ---------------------------------------------------------------- il video che va

  toggle() {
    if (this.mode !== 'still') return this.pause()
    // dalla fine si ricomincia
    this.play(bench.at >= plan().length - FRAME * 2 ? 0 : bench.at)
  }
  /** Due secondi prima e due dopo, e poi si torna qui. */
  review() {
    const at = this.#back ?? bench.at
    this.play(Math.max(0, at - 2 * SECOND), Math.min(plan().length, at + 2 * SECOND), at)
  }

  async play(at, until = null, back = null) {
    if (!edit.session?.id || !plan().length) return
    if (!playable()) return say(t('edit_cannot_play'), { bad: true })
    this.raw = null
    this.#freeze()
    this.mode = 'starting'
    this.#until = until
    this.#back = back
    bench.at = at
    this.tell()
    this.#expect()
    bench.strip?.head()
    const turn = this.#run = {}
    try {
      await this.film.start(Math.round(at))
      await this.video.play()
      if (turn !== this.#run) return
      await new Promise(done => this.video.requestVideoFrameCallback ? this.video.requestVideoFrameCallback(done) : requestAnimationFrame(() => requestAnimationFrame(done)))
      if (turn !== this.#run) return
      this.mode = 'playing'
      this.canvas.style.visibility = 'hidden'
      this.#painted = ++this.#turn
      this.#arrived()
      this.tell()
      this.paint()
      this.#follow(turn)
    } catch (e) {
      if (turn !== this.#run || e.name === 'AbortError' || e instanceof Out) return
      if (e.off || e instanceof Problem && e.status === 410) return this.#cut()
      this.pause()
      say(e instanceof Problem ? e.message : t('edit_cannot_play'), { bad: true })
      if (!(e instanceof Problem || e instanceof Unplayable || e instanceof DOMException)) throw e
    }
  }
  #run = null
  #follow(turn) {
    if (turn !== this.#run || this.mode !== 'playing') return
    const at = Math.min(Math.round(this.video.currentTime * 1e6), plan().length - 1)
    if (at > bench.at + SECOND) this.#tries = 0
    if (Math.abs(at - bench.at) > 1000) {
      bench.at = at
      this.tell()
      bench.strip?.head(true)
    }
    if (this.#until != null && at >= this.#until - FRAME) {
      const back = this.#back ?? this.#until
      this.pause()
      return seek(back)
    }
    requestAnimationFrame(() => this.#follow(turn))
  }

  /** Si ferma dov'è. */
  pause() {
    if (this.mode === 'still') return
    this.#freeze()
    this.#run = null
    this.mode = 'still'
    this.#until = this.#back = this.#again = null
    this.film.close()
    this.tell()
    this.look()
    this.paint()
    bench.moved?.()
  }
  /** L'ultima immagine del video passa sotto, ferma: cambiando non si vede mai il nero. */
  #freeze() {
    if (this.mode !== 'playing') return
    if (this.video.videoWidth) {
      this.canvas.width = this.video.videoWidth
      this.canvas.height = this.video.videoHeight
      this.canvas.getContext('2d').drawImage(this.video, 0, 0)
    }
    this.canvas.style.visibility = ''
    this.mode = 'starting'
  }
  /** Il collegamento è caduto mentre si guardava: appena torna si riparte da qui. */
  #cut() {
    if (this.mode === 'still') return
    const [at, until, back] = [bench.at, this.#until, this.#back]
    this.#freeze()
    this.#run = null
    this.film.close()
    if (++this.#tries > 4) {
      this.#tries = 0
      this.pause()
      return say(t('edit_cannot_play'), { bad: true })
    }
    this.mode = 'starting'
    this.#expect()
    this.tell()
    edit.session.refresh()
    const again = this.#again = () => {
      if (this.#again !== again) return
      if (edit.session.lost || !edit.session.id) return setTimeout(again, 400)
      this.#again = null
      this.play(at, until, back)
    }
    setTimeout(again, 700 * this.#tries)
  }
  /** Il montaggio è cambiato: quello che va si rifà da qui. */
  changed() {
    if (this.mode !== 'still') this.play(bench.at, this.#until, this.#back)
  }

  /** Alla modifica prima o dopo. */
  jump(by) {
    const all = points(project())
    const to = by < 0 ? all.findLast(x => x < bench.at - 50_000) : all.find(x => x > bench.at + 50_000)
    if (to != null) seek(to)
  }
  step(by) {
    if (this.mode !== 'still') this.pause()
    seek(bench.at + by)
  }
  fill() {
    if (document.fullscreenElement) document.exitFullscreen()
    else this.box.requestFullscreen?.().catch(() => {})
  }

  // ---------------------------------------------------------------- la cornice

  tell() {
    const on = this.mode !== 'still'
    this.time.firstChild.textContent = clock(bench.at, 1)
    this.time.lastChild.textContent = ` / ${clock(plan().length, 1)}`
    if (this.on === on) return
    this.on = on
    const label = t(on ? 'pause' : 'play')
    this.go.replaceChildren(icon(on ? 'Pause' : 'Play'))
    this.go.setAttribute('aria-label', label)
    this.go.title = label
  }
  #fit() {
    const aspect = this.raw?.aspect ?? this.aspect
    const [w, h] = [this.stage.clientWidth, this.stage.clientHeight]
    if (!w || !h) return
    const wide = Math.min(w, h * aspect)
    this.frame.style.width = `${Math.round(wide)}px`
    this.frame.style.height = `${Math.round(wide / aspect)}px`
    this.paint()
    // allargato il riquadro, quella di prima si vedrebbe sgranata
    if (this.mode === 'still' && !this.raw && this.#side() > this.#asked * 1.1) {
      clearTimeout(this.#idle)
      this.#idle = setTimeout(() => this.look(), 220)
    }
  }
  /** Ridisegna i segni sopra l'immagine. */
  paint() {
    this.#frame ||= requestAnimationFrame(() => {
      this.#frame = 0
      const tool = this.mode === 'still' && bench.touch?.()
      const [w, h] = [this.frame.clientWidth, this.frame.clientHeight]
      this.svg.setAttribute('viewBox', `0 0 ${w || 1} ${h || 1}`)
      this.svg.replaceChildren(...[tool?.over?.(w, h)].flat(3).filter(Boolean))
      this.stage.style.cursor = tool?.cursor ?? ''
    })
  }
  #frame = 0

  #listen() {
    this.video.addEventListener('ended', () => {
      if (this.mode !== 'playing') return
      bench.at = plan().length - 1
      const back = this.#back
      this.pause()
      if (back != null) seek(back)
    })
    this.video.addEventListener('waiting', () => this.mode === 'playing' && this.#expect())
    this.video.addEventListener('playing', () => this.mode === 'playing' && this.#arrived())
    // col suono fermo il browser può mettere in pausa da sé, per esempio staccando le cuffie
    this.video.addEventListener('pause', () => this.mode === 'playing' && !this.video.ended && this.pause())
    let held = null
    let moved = false
    let from = null
    const at = e => {
      const r = this.frame.getBoundingClientRect()
      return [(e.clientX - r.left) / r.width, (e.clientY - r.top) / r.height]
    }
    this.drop = () => {
      const on = !!held
      held?.cancel?.()
      held = null
      this.paint()
      return on
    }
    this.stage.addEventListener('pointerdown', e => {
      if (e.button) return
      e.preventDefault()
      this.stage.focus({ preventScroll: true })
      const tool = this.mode === 'still' && !bench.shut?.() ? bench.touch?.() : null
      from = at(e)
      moved = false
      if (!tool || tool.down?.(from, e) === false) return
      held = tool
      this.stage.setPointerCapture(e.pointerId)
    })
    this.stage.addEventListener('pointermove', e => {
      if (!held) return
      const now = at(e)
      if (!moved && Math.hypot((now[0] - from[0]) * this.frame.clientWidth, (now[1] - from[1]) * this.frame.clientHeight) < 3) return
      moved = true
      held.move?.(now, e)
      this.paint()
    })
    const end = e => {
      const tool = held
      held = null
      if (!tool) return
      if (e.type === 'pointercancel') tool.cancel?.()
      else tool.up?.(at(e), moved, e)
      this.paint()
    }
    this.stage.addEventListener('pointerup', end)
    this.stage.addEventListener('pointercancel', end)
    this.stage.addEventListener('dblclick', e => bench.touch?.()?.twice?.(at(e)))
    this.stage.addEventListener('wheel', e => {
      const tool = this.mode === 'still' && !bench.shut?.() && bench.touch?.()
      if (!tool?.wheel) return
      e.preventDefault()
      tool.wheel(at(e), Math.exp(-e.deltaY * (e.deltaMode === 1 ? 24 : 1) / 600))
    }, { passive: false })
  }
}
