// La striscia del montaggio: le tracce video, l'audio, gli effetti e le scritte. Pezzi e bordi si trascinano, o si muovono coi tasti. Si disegna solo quello che si vede.
import { t, el, say } from '/base.js'
import { edit, run, hold, cancel, locked } from './shell.js'
import { icon, button } from './icons.js'
import { bench, project, plan, choose, chosen, seek, clock, nameOf, trackName, placeOf, colorOf, tint, tinted, hovered, file, whole } from './bench.js'
import { find, points, runs, trimmed, landing, clipAt, letter, hidden, silent, covers, clamp, fileAt, B, FRAME, SECOND, SHORTEST } from './montage.js'
import { thumb, aspectOf } from './thumbs.js'
import { effectName } from './names.js'

const TALL = { 0: 58, 1: 46, sound: 30, effects: 20, titles: 24 }
// punti per secondo: da tutto il video a un fotogramma per volta
const CLOSEST = 600
const STEPS = [0.1, 0.2, 0.5, 1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1200, 1800, 3600]
const NEAR = 8

/** Quello che si accavalla va su righe diverse. */
function stacked(all) {
  const ends = []
  return all.map(x => {
    let n = ends.findIndex(e => e <= x.at)
    if (n < 0) n = ends.length
    ends[n] = x.until
    return { ...x, row: n }
  })
}

// quanto fuori dalla striscia si lascia perdere quello che si sposta, in punti
const AWAY = 60

export class Strip {
  /** Punti per secondo; null finché si vede tutto. */
  #scale = null
  #drag = null
  #ghost = null
  #snapped = null
  #frame = 0
  #keys = null

  constructor() {
    this.ruler = el('div', { class: 'ruler' })
    this.lanes = el('div', { class: 'rows' })
    this.needle = el('div', { class: 'needle', 'aria-hidden': 'true' }, el('i', {}))
    this.sheet = el('div', { class: 'sheet' }, this.ruler, this.lanes, this.needle)
    this.box = el('section', { class: 'lanes scroll', tabindex: -1, 'aria-label': t('timeline') }, this.sheet)
    this.box.addEventListener('scroll', () => this.paint())
    new ResizeObserver(() => this.paint()).observe(this.box)
    this.#listen()
  }

  get names() { return this.ruler.firstChild?.offsetWidth || 152 }
  get fits() { return Math.max(0.001, (this.box.clientWidth - this.names - 24) / Math.max(0.1, plan().length / SECOND)) }
  // accorciando un pezzo ne entra di più: finché lo si tiene la misura resta quella, se no il bordo scappa dal mouse
  get scale() { return this.#scale ?? this.#drag?.scale ?? this.fits }
  x = time => time / SECOND * this.scale

  // ---------------------------------------------------------------- quanto se ne vede

  zoom(by) {
    const next = clamp(this.scale * by, this.fits, Math.max(CLOSEST, this.fits))
    this.#to(next <= this.fits * 1.001 ? null : next)
  }
  whole() { this.#to(null) }
  #to(scale) {
    // l'indicatore resta dov'è sullo schermo, o va in mezzo
    const was = this.x(bench.at) - this.box.scrollLeft
    const wide = this.box.clientWidth - this.names
    this.#scale = scale
    this.#paint()
    this.box.scrollLeft = this.x(bench.at) - (was >= 0 && was <= wide ? was : wide / 2)
    this.zoomed?.()
    this.paint()
  }
  get all() { return this.#scale == null }

  /** L'indicatore si è spostato; con [follow] la striscia gli va dietro. */
  head(follow) {
    const x = this.x(bench.at)
    this.needle.style.transform = `translateX(${x}px)`
    const wide = this.box.clientWidth - this.names
    const at = x - this.box.scrollLeft
    this.needle.style.visibility = at < -1 ? 'hidden' : ''
    if (this.#drag || at >= 0 && at <= wide) return
    this.box.scrollLeft = follow ? x - 40 : x - wide / 2
  }

  // ---------------------------------------------------------------- disegnare

  paint() {
    this.#frame ||= requestAnimationFrame(() => {
      this.#frame = 0
      if (edit.state) this.#paint()
    })
  }

  #paint() {
    const p = project()
    const m = plan()
    const wide = this.x(m.length)
    this.sheet.style.width = `${Math.max(this.box.clientWidth, this.names + wide + 24)}px`
    const from = this.box.scrollLeft / this.scale * SECOND
    const to = (this.box.scrollLeft + this.box.clientWidth - this.names) / this.scale * SECOND
    this.#ticks(from, to, m.length)

    const moving = this.#drag?.kind === 'move' && this.#drag.moved ? this.#drag.x.kind : null
    const rows = []
    const track = n => ({ key: `v${n}`, tall: TALL[n] ?? TALL[1], track: n, video: true, items: n ? [...m.overs.filter(x => x.track === n), ...(n === B ? m.clips.filter(c => c.second).map(c => ({ ...c, beside: true })) : [])] : m.clips })
    for (let n = 0; n <= m.tracks; n++) rows.push(track(n))
    if (moving && moving !== 'sound') rows.push({ ...track(m.tracks + 1), fresh: true })
    for (let n = 1; n <= m.heard; n++) rows.push({ key: `s${n}`, tall: TALL.sound, track: n, sound: true, items: m.sounds.filter(x => x.track === n) })
    if (moving === 'sound') rows.push({ key: `s${m.heard + 1}`, tall: TALL.sound, track: m.heard + 1, sound: true, items: [], fresh: true })
    const over = (key, all, sign, name) => {
      const items = stacked(all)
      if (items.length) rows.push({ key, tall: TALL[key], lines: Math.max(...items.map(x => x.row)) + 1, items, sign, name })
    }
    over('effects', runs(p).map(r => ({ ...r, kind: 'run'})).sort((a, b) => a.at - b.at), 'Effects', 'effects')
    over('titles', [...m.titles].sort((a, b) => a.at - b.at), 'Words', 'title_text')

    keyed(this.lanes, rows, r => r.key, r => this.#row(r), (e, r) => {
      e.style.height = `${r.tall * (r.lines ?? 1) + 8}px`
      e.row = r
      this.#head(e.firstChild, r, p)
      // un margine, perché scorrendo ci siano già
      const near = (to - from) * 0.3
      const items = r.items.filter(x => x.until >= from - near && x.at <= to + near)
      const inside = items.flatMap(x => x.kind === 'clip' && !x.beside && x.index ? [{ cut: x, id: `tr:${x.id}` }, x] : [x])
      // i passaggi stanno sopra i pezzi
      inside.sort((a, b) => !!a.cut - !!b.cut)
      keyed(e.lastChild, inside, x => x.cut ? x.id : x.beside ? `other:${x.id}` : x.id, x => x.cut ? this.#joint(x) : this.#piece(x), (b, x) => x.cut ? this.#joined(b, x) : this.#place(b, x, r, from - near, to + near))
    })
    this.#marks(p)
    this.lit()
    this.head()
  }

  /** Accende quello che è scelto e quello che sta sotto il mouse, con la loro traccia. */
  lit() {
    const x = chosen()
    this.lanes.classList.toggle('picking', !!x)
    for (const e of this.lanes.children) {
      const r = e.row
      const on = !!x && (r.video ? x.kind === 'over' ? r.track === x.track : x.kind === 'clip' && (r.track === 0 || !!x.second && r.track === B) : r.sound ? x.kind === 'sound' && r.track === x.track : r.key === 'titles' && x.kind === 'title')
      e.classList.toggle('on', on)
      e.firstChild.classList.toggle('on', on)
      for (const b of e.lastChild.children) b.classList.toggle('hover', !!bench.hover && b.item?.id === bench.hover)
    }
  }

  #ticks(from, to, length) {
    const step = STEPS.find(s => s * this.scale >= 84) ?? 3600
    const first = Math.max(0, Math.floor(from / SECOND / step))
    const all = []
    for (let n = first; n * step * SECOND <= Math.min(to, length); n++) all.push(n * step)
    if (!this.ruler.firstChild) this.ruler.append(el('div', { class: 'named' }), el('div', { class: 'ticks' }))
    keyed(this.ruler.lastChild, all, n => `${n}`, () => el('span', { class: 'num' }), (e, n) => {
      e.textContent = clock(n * SECOND, step < 1 ? 1 : 0)
      e.style.left = `${n * this.scale}px`
    })
  }

  #row(r) {
    return el('div', { class: `row-of ${r.video ? 'video' : r.sound ? 'sound' : r.key}`, role: 'group' }, el('div', { class: 'named' }), el('div', { class: 'held' }))
  }
  #head(box, r, p) {
    const say = r.fresh ? t('new_track') : r.video ? trackName(r.track) : r.sound ? t('track_sound', r.track) : t(r.name)
    const off = r.video && hidden(p, r.track)
    const mute = r.video ? silent(p, r.track) : r.sound && !!p.mutedSounds?.includes(r.track)
    const mark = JSON.stringify([say, off, mute, r.fresh, locked()])
    if (box.mark === mark) return
    box.mark = mark
    box.parentNode.setAttribute('aria-label', say)
    const at = box.contains(document.activeElement) ? document.activeElement.dataset.k : null
    const way = (k, on, signs, label, order) => button(label, () => run(order, { track: r.track, on: !on }), { sign: signs[on ? 0 : 1], bare: true, on, off: locked(), name: `${k}:${r.key}`, kind: 'small' })
    box.replaceChildren(...[r.video ? tinted(el('b', { class: 'badge-of', 'aria-hidden': 'true' }, letter(r.track)), tint(r.track)) : icon(r.sound ? 'Music' : r.sign), el('span', { class: 'grow cut' }, say),
      !r.fresh && (r.video || r.sound) && way('hear', !mute, ['Sound', 'Mute'], r.video ? t('hear_track', letter(r.track)) : t('hear_sound', r.track), r.video ? 'hear-track' : 'hear-sounds'),
      !r.fresh && r.video && way('show', !off, ['Eye', 'Hidden'], t('show_track', letter(r.track)), 'show-track')].filter(Boolean))
    box.parentNode.classList.toggle('off', off || !!r.sound && mute)
    if (at) box.querySelector(`[data-k="${CSS.escape(at)}"]`)?.focus()
  }

  #piece(x) {
    const b = el('div', { class: `bit ${x.kind}`, role: 'button', tabindex: 0, 'data-k': `bit:${x.beside ? 'other:' : ''}${x.id}` }, el('div', { class: 'film' }), el('span', { class: 'label' }))
    b.addEventListener('keydown', e => {
      // su quello già scelto lo Spazio fa andare il video, come dappertutto
      if (e.target !== b || e.key !== 'Enter' && (e.key !== ' ' || b.classList.contains('on'))) return
      e.preventDefault()
      e.stopPropagation()
      this.#pick(b.item)
    })
    b.addEventListener('pointerenter', () => this.#drag || b.item.kind === 'run' || hovered(b.item.id))
    b.addEventListener('pointerleave', () => this.#drag || hovered(null))
    return b
  }
  #place(b, x, r, from, to) {
    b.item = x
    const on = bench.chosen === x.id || x.kind === 'run' && bench.run === x.id
    const wide = Math.max(3, this.x(x.until - x.at) - (r.video ? 2 : 1))
    tinted(b, x.kind === 'run' ? 'var(--fx)' : colorOf(x))
    b.style.left = `${this.x(x.at)}px`
    b.style.width = `${wide}px`
    b.style.top = `${4 + (x.row ?? 0) * r.tall}px`
    b.style.height = `${r.tall - (r.lines ? 2 : 0)}px`
    const lost = x.file && file(x.file).missing
    b.classList.toggle('on', on)
    b.classList.toggle('other', !!x.beside)
    b.classList.toggle('voice', !!x.recorded)
    b.classList.toggle('lost', !!lost)
    const up = this.#drag?.kind === 'move' && this.#drag.moved && this.#drag.x.id === x.id && this.#drag.lift
    b.classList.toggle('moving', !!up)
    b.style.transform = up ? `translate(${up[0]}px, ${up[1]}px)` : ''
    // quello corto non ha posto per le maniglie né per il nome: stanno fuori
    b.classList.toggle('tight', on && wide < 70)
    b.classList.toggle('low', r.track === 0 && !!r.video)
    b.setAttribute('aria-pressed', `${on}`)
    const name = x.kind === 'run' ? effectName(x.effect) : x.beside ? file(x.second.file).name ?? '' : nameOf(x)
    const more = [x.speed && x.speed !== 1 && `${x.speed}×`, x.kind !== 'run' && !x.beside && (x.zones?.length || x.keep) && '◐'].filter(Boolean).join(' ')
    const text = [name, more].filter(Boolean).join(' · ')
    if (b.lastText !== text) b.querySelector('.label').textContent = b.lastText = text
    const flag = b.querySelector('.flag')
    if (on && wide < 70 && x.kind !== 'run') {
      const e = flag ?? b.appendChild(el('span', { class: 'flag', 'aria-hidden': 'true' }))
      e.textContent = [r.video ? letter(r.track) : '', name].filter(Boolean).join(' · ')
    } else flag?.remove()
    b.title = name
    b.setAttribute('aria-label', [x.kind !== 'run' && placeOf(x), name, lost && t('missing', name), t('from_to', clock(x.at, 1), clock(x.until, 1))].filter(Boolean).join(', '))
    if (r.video) this.#film(b.firstChild, x, r.tall, from, to)
    // i bordi si prendono solo sul pezzo scelto
    const edges = on && !x.beside && x.kind !== 'run' && !(x.kind === 'title' && !x.length)
    if (edges && !b.querySelector('.edge')) b.append(...(x.kind === 'title' || x.kind === 'clip' && x.still ? [true] : [false, true]).map(end => this.#edge(end)))
    if (!edges) for (const e of b.querySelectorAll('.edge')) e.remove()
    for (const e of b.querySelectorAll('.edge')) {
      const at = e.end ? x.until : x.at
      e.setAttribute('aria-valuenow', Math.round(at / 1000))
      e.setAttribute('aria-valuemax', Math.round(plan().length / 1000))
      e.setAttribute('aria-valuetext', clock(at, 2))
    }
  }

  /** I fotogrammi del pezzo, solo quelli che si vedono. */
  #film(box, x, tall, from, to) {
    const wide = Math.max(24, tall * aspectOf(x, x.beside))
    const first = Math.max(0, Math.floor(this.x(Math.max(from, x.at) - x.at) / wide))
    const last = Math.min(Math.ceil(this.x(x.length) / wide), Math.ceil(this.x(Math.min(to, x.until) - x.at) / wide))
    // istanti tondi: spostandosi o allargando poco i fotogrammi restano quelli
    const step = SECOND / 4 * 2 ** Math.max(0, Math.ceil(Math.log2(wide / this.scale * 2)))
    keyed(box, Array.from({ length: Math.max(0, last - first) }, (_, i) => first + i), n => `${n}`, () => el('canvas', { 'aria-hidden': 'true' }), (c, n) => {
      c.style.left = `${n * wide}px`
      c.style.width = `${wide}px`
      const time = fileAt(x, Math.round(Math.min(x.length - 1, (n + 0.5) * wide / this.scale * SECOND)))
      thumb(c, x, x.still ? 0 : clamp(Math.round(time / step) * step, x.start, x.end - 1), x.beside)
    })
  }

  #edge(end) {
    const e = el('span', { class: `edge ${end ? 'end' : ''}`, role: 'slider', tabindex: 0, 'aria-label': t(end ? 'end' : 'start'), 'aria-valuemin': 0, 'data-k': `edge:${end}` })
    e.end = end
    e.addEventListener('keydown', k => {
      const by = { ArrowLeft: -1, ArrowRight: 1 }[k.key]
      if (!by || k.ctrlKey || k.altKey || k.metaKey || locked()) return
      k.preventDefault()
      k.stopPropagation()
      const pace = (k.shiftKey ? SECOND : FRAME) * by
      // il pezzo com'è adesso, anche se il telefono non ha ancora risposto alla pressione di prima
      this.#keys ??= { x: find(project(), e.parentNode.item.id), end, by: 0, base: project() }
      this.#keys.by += pace
      this.#trim(this.#keys, true)
    })
    const done = () => {
      const k = this.#keys
      this.#keys = null
      if (k) this.#trim(k, false)
    }
    e.addEventListener('keyup', k => k.key.startsWith('Arrow') && done())
    e.addEventListener('blur', () => done())
    return e
  }

  /** Il quadratino fra due pezzi: il passaggio che c'è, o dove se ne può mettere uno. */
  #joint(x) {
    return el('button', { type: 'button', class: 'joint', 'data-k': x.id, onclick: () => locked() || choose(x.id) })
  }
  #joined(b, { cut, id }) {
    const on = cut.transition
    const mark = `${on?.kind}`
    b.style.left = `${this.x(cut.at)}px`
    b.classList.toggle('on', bench.chosen === id)
    b.hidden = this.x(Math.min(cut.length, plan().clips[cut.index - 1].length)) < 26
    if (b.mark === mark) return
    b.mark = mark
    const name = on ? `${t('transition')}: ${t(`tr_${on.kind.toLowerCase()}`)}` : t('add_transition')
    b.replaceChildren(icon(on ? 'Passage' : 'Add'))
    b.classList.toggle('there', !!on)
    b.title = name
    b.setAttribute('aria-label', name)
  }

  /** Il tratto segnato, dove si aggancia, dove cadrebbe quello che si sposta. */
  #marks() {
    const all = []
    const put = (kind, from, to, top, tall, text) => all.push({ kind, from, to, top, tall, text })
    if (bench.span) put('span', bench.span.from, bench.span.to)
    else if (bench.mark != null) put('span open', Math.min(bench.mark, bench.at), Math.max(bench.mark, bench.at))
    if (this.#snapped != null) put('snap', this.#snapped, this.#snapped)
    const g = this.#ghost
    if (g) put(g.why ? 'land no' : g.from === g.to ? 'land cut' : 'land', g.from, g.to, g.top, g.tall, g.why ?? clock(g.from, 1))
    for (const e of this.sheet.querySelectorAll(':scope > .sign')) e.remove()
    for (const s of all) {
      const e = el('div', { class: `sign ${s.kind}`, 'aria-hidden': 'true' })
      e.style.left = `${this.names + this.x(s.from)}px`
      e.style.width = `${Math.max(2, this.x(s.to - s.from))}px`
      if (s.tall) {
        e.style.top = `${s.top}px`
        e.style.height = `${s.tall}px`
      }
      // il tempo dove cadrebbe, o perché non può
      if (s.text) e.append(el('span', { class: 'when' }, s.text))
      this.sheet.append(e)
    }
  }

  // ---------------------------------------------------------------- scegliere e spostare

  #pick(x, at) {
    if (x.kind === 'run') {
      choose(x.over ?? clipAt(project(), at ?? x.at).id, { at, tab: 'effects' })
      // l'effetto può durare più pezzi, o meno di uno: si lavora sul suo tratto
      bench.run = x.id
      bench.opened = x.effect.kind
      return bench.draw()
    }
    if (x.beside) return choose(x.id, { tab: 'pair', at })
    choose(x.id, { at })
    bench.hinted()
  }

  /** L'istante sotto il mouse. */
  #time(e) { return (e.clientX - this.box.getBoundingClientRect().left - this.names + this.box.scrollLeft) / this.scale * SECOND }

  /** [time] sul punto vicino, se l'aggancio è acceso; [not]: quelli da non contare. */
  snap(time, not = []) {
    this.#snapped = null
    if (!bench.snap) return time
    const reach = NEAR / this.scale * SECOND
    let best = null
    for (const x of [...points(edit.state.project), bench.at]) if (!not.includes(x) && Math.abs(x - time) < reach && (best == null || Math.abs(x - time) < Math.abs(best - time))) best = x
    this.#snapped = best
    return best ?? time
  }

  /** Il bordo di [x] si sposta di [by], tempi del montaggio; [base] è il montaggio prima del gesto. */
  #trim({ x, end, by, base }, moving) {
    // finché si trascina lo sa solo la pagina
    const go = (name, values) => moving ? hold() : run(name, values)
    if (x.kind === 'title') {
      const length = Math.max(SHORTEST, Math.round(x.length + by))
      bench.draft = { ...base, titles: base.titles.map(y => y.id === x.id ? { ...y, end: y.start + length } : y) }
      go('text', { title: x.id, length })
    } else {
      const time = (end ? x.end : x.start) + covers(x, Math.round(by))
      bench.draft = trimmed(base, x.id, end, time, whole(x))
      go(x.kind === 'sound' ? 'trim-sound' : 'trim', { [x.kind === 'sound' ? 'sound' : 'piece']: x.id, end, time })
      // si guarda il fotogramma che resta sul bordo
      const now = chosen()
      if (now && x.kind !== 'sound') {
        bench.at = clamp(end ? now.until - 1 : now.at, 0, plan().length - 1)
        if (moving) bench.view.peek(now)
        else bench.view.went()
      }
    }
    this.paint()
  }

  /** Lascia perdere quello che si sta trascinando. */
  drop() {
    const d = this.#drag
    this.#drag = this.#ghost = this.#snapped = this.#keys = null
    if (!d) return false
    bench.draft = null
    if (d.moved && d.kind === 'trim') {
      cancel()
      seek(d.at)
    }
    this.paint()
    return d.moved
  }

  #listen() {
    const box = this.box
    box.addEventListener('pointerdown', e => {
      if (e.button || e.target.closest('.named, .joint')) return
      const edge = e.target.closest('.edge')
      const bit = e.target.closest('.bit')
      // sulla barra di scorrimento
      if (e.target === box && (e.offsetX > box.clientWidth || e.offsetY > box.clientHeight)) return
      e.preventDefault()
      const from = this.#time(e)
      const { scale } = this
      if (edge && !locked()) this.#drag = { kind: 'trim', x: find(project(), bit.item.id), end: edge.end, from, base: project(), at: bench.at }
      else if (bit && !e.target.closest('.ruler')) this.#drag = { kind: 'move', x: bit.item, from }
      else {
        if (bench.view.mode !== 'still') bench.view.pause()
        this.#drag = { kind: 'seek', moved: true }
        seek(this.snap(from))
        this.#marks()
      }
      ;(edge ?? bit)?.focus({ preventScroll: true })
      Object.assign(this.#drag, { scale, id: e.pointerId, startX: e.clientX, startY: e.clientY })
      box.setPointerCapture(e.pointerId)
    })
    box.addEventListener('pointermove', e => {
      const d = this.#drag
      if (!d || e.pointerId !== d.id) return
      if (!d.moved && Math.hypot(e.clientX - d.startX, e.clientY - d.startY) < 4) return
      d.moved = true
      d.last = e
      this.#dragged(e)
      this.#edgeScroll()
    })
    const end = e => {
      const d = this.#drag
      if (!d || e.pointerId !== d.id) return
      if (e.type === 'pointercancel') return void this.drop()
      const ghost = this.#ghost
      this.#drag = this.#ghost = this.#snapped = null
      if (d.kind === 'trim') {
        if (d.moved) this.#trim(d, false)
      } else if (d.kind === 'move') {
        if (!d.moved) this.#pick(d.x, d.from)
        else if (ghost?.why) say(ghost.why, { bad: true })
        else if (ghost) ghost.go()
      }
      this.paint()
    }
    box.addEventListener('pointerup', end)
    box.addEventListener('pointercancel', end)
    box.addEventListener('wheel', e => {
      if (!e.ctrlKey && !e.metaKey) {
        // una rotella sola: in verticale scorrono le tracce se ce ne sono altre, se no il tempo
        if (e.shiftKey || e.deltaX || box.scrollHeight > box.clientHeight + 1) return
        e.preventDefault()
        box.scrollLeft += e.deltaY
        return
      }
      e.preventDefault()
      const at = this.#time(e)
      const x = e.clientX - box.getBoundingClientRect().left - this.names
      const next = clamp(this.scale * Math.exp(-e.deltaY * (e.deltaMode === 1 ? 24 : 1) / 300), this.fits, Math.max(CLOSEST, this.fits))
      this.#scale = next <= this.fits * 1.001 ? null : next
      this.#paint()
      box.scrollLeft = this.x(at) - x
      this.zoomed?.()
    }, { passive: false })
  }

  #dragged(e) {
    const d = this.#drag
    const time = this.#time(e)
    if (d.kind === 'seek') {
      seek(this.snap(time, [bench.at]))
      return this.#marks()
    }
    if (d.kind === 'trim') {
      const at = d.end ? d.x.until : d.x.at
      d.by = this.snap(at + time - d.from, [at, bench.at]) - at
      return this.#trim(d, true)
    }
    if (locked() || ['run', 'title'].includes(d.x.kind) || d.x.beside) return
    const y = e.clientY
    // il pezzo si solleva e va col mouse; fuori dalla striscia si lascia perdere
    const box = this.box.getBoundingClientRect()
    d.lift = [this.x(time - d.from), y - d.startY]
    if (y < box.top - AWAY || y > box.bottom + AWAY) {
      this.#ghost = this.#snapped = null
      return this.#paint()
    }
    const sound = d.x.kind === 'sound'
    const fits = [...this.lanes.children].filter(r => sound ? r.row.sound : r.row.video)
    const row = fits.find(r => r.getBoundingClientRect().bottom > y) ?? fits.at(-1)
    const track = row.row.track
    // si aggancia la testa o la coda, quella più vicina
    const at = Math.max(0, d.x.at + time - d.from)
    let to = this.snap(at, [d.x.at, d.x.until])
    if (to === at) {
      const tail = this.snap(at + d.x.length, [d.x.at, d.x.until])
      if (tail !== at + d.x.length) to = tail - d.x.length
    }
    const place = Math.round(d.x.kind === 'clip' && track === 0 ? Math.max(0, time) : to)
    const land = landing(edit.state.project, d.x, track, place)
    const still = d.x.track === track && land && (track === 0 && !sound ? land.from === d.x.at || land.from === d.x.until : land.from === d.x.at)
    const where = { top: row.getBoundingClientRect().top - this.sheet.getBoundingClientRect().top + 4, tall: row.row.tall }
    this.#ghost = still ? null : !land ? { from: place, to: place + d.x.length, why: sound ? t('edit_no_room_sound', track) : t('edit_no_room', letter(track)), ...where } : { ...land, ...where, go: () => sound ? run('move-sound', { sound: d.x.id, track, at: place }) : run('move', { piece: d.x.id, track, at: place }) }
    this.#paint()
  }

  /** Trascinando fino al bordo la striscia scorre. */
  #edgeScroll() {
    if (this.#scrolling) return
    this.#scrolling = true
    const go = () => {
      const d = this.#drag
      const r = this.box.getBoundingClientRect()
      const by = !d?.last ? 0 : d.last.clientX > r.right - 30 ? 12 : d.last.clientX < r.left + this.names + 20 ? -12 : 0
      const was = this.box.scrollLeft
      if (by) this.box.scrollLeft += by
      if (!by || this.box.scrollLeft === was) return void (this.#scrolling = false)
      this.#dragged(d.last)
      requestAnimationFrame(go)
    }
    requestAnimationFrame(go)
  }
  #scrolling = false

  /** Sposta il pezzo scelto coi tasti: nel tempo di [by], o di [tracks] tracce. */
  nudge(by, tracks = 0) {
    const x = chosen()
    if (!x || x.kind === 'title') return false
    const m = plan()
    if (x.kind === 'sound') return tracks ? x.track + tracks >= 1 && run('move-sound', { sound: x.id, track: x.track + tracks }) : run('move-sound', { sound: x.id, track: x.track, at: Math.max(0, x.at + by) })
    if (tracks) return x.track + tracks >= 0 && run('move', { piece: x.id, track: x.track + tracks })
    if (x.kind === 'over') return run('move', { piece: x.id, track: x.track, at: Math.max(0, x.at + by) })
    const next = m.clips[x.index + Math.sign(by)]
    return !!next && run('move', { piece: x.id, track: 0, at: by < 0 ? next.at : next.until })
  }
}

/** Fa corrispondere i figli di [box] ad [all]: quelli che restano sono gli stessi, così non si perdono il fuoco né quello che si trascina. */
function keyed(box, all, key, make, fill) {
  const old = box.kids ?? new Map()
  const now = new Map(all.map(x => [key(x), null]))
  const on = document.activeElement
  for (const [k, e] of old) if (!now.has(k)) {
    // tolto il pezzo che aveva il fuoco, i tasti devono valere ancora
    if (e.contains(on)) box.closest('.lanes')?.focus({ preventScroll: true })
    e.remove()
  }
  let before = null
  for (const x of all) {
    const k = key(x)
    const e = old.get(k) ?? make(x)
    now.set(k, e)
    if (before ? before.nextSibling !== e : box.firstChild !== e) before ? before.after(e) : box.prepend(e)
    before = e
    fill(e, x)
  }
  box.kids = now
}
