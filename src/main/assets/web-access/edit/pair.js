// «Due camere»: come stanno insieme la ripresa sotto e quella sopra. Il riquadro e la linea si trascinano sull'immagine, o si muovono coi cursori.
import { t, el, say } from '/base.js'
import { run, live, cancel } from './shell.js'
import { chips, seg, slider, line, hint, part, small, number, degrees, percent } from './controls.js'
import { edged, handle, guides, insetBox, wholeBox, tag } from './marks.js'
import { framedBy, roomOf, slot, windowOf } from './scene.js'
import { aspectOf } from './thumbs.js'
import { bench, project, chosen, clock, timeIn, inside, colorOf, notOnward, choose, plan } from './bench.js'
import { lookAt, paired, inset, within, ends, lineThrough, sideOf, settled, snapped, clamp, letter, changes, laid } from './montage.js'

// la disposizione mentre la si muove: quella del telefono arriva dopo
let trying = null

const usable = () => {
  const x = chosen()
  return x && paired(x) ? x : null
}
/** Il pezzo scelto e com'è adesso. */
function now() {
  const x = usable()
  return { x, look: lookAt(x, timeIn(x)) }
}
// da qui in poi: il telefono divide il pezzo e cambia la seconda parte
const onward = x => bench.onward && !notOnward(x)
const values = (x, more) => ({ piece: x.id, ...(onward(x) && { at: Math.round(bench.at) }), ...more })

/** Fa [name] su tutto il pezzo, o da qui in poi: allora si sceglie la parte nuova, tutta. */
async function give(name, x, more) {
  const part = onward(x)
  const before = new Set(plan().all.map(y => y.id))
  const s = await run(name, values(x, more))
  const made = part && s && laid(s.project).all.find(y => y.kind === x.kind && !before.has(y.id))
  if (made) choose(made.id, { at: bench.at })
  return s
}
function change(at, look, moving, ghost) {
  trying = moving ? look : null
  bench.view.paint()
  const { x } = at
  const order = { was: at.look, look }
  // la fa vedere la pagina; il telefono lo sa quando si lascia
  if (moving) return bench.view.attempt({ looks: { [x.id]: look }, ghost: ghost ? x.id : null }) || live('look', values(x, order))
  const t = x.second ?? x
  // intanto che risponde, per la pagina è già così
  if (!onward(x) && !t.moves?.length) {
    const p = project()
    const put = y => y.id !== x.id ? y : y.second ? { ...y, second: { ...y.second, ...(y.second.look ? { look } : look) } } : { ...y, ...look }
    bench.draft = { ...p, clips: p.clips.map(put), overlays: (p.overlays ?? []).map(put) }
  }
  const done = give('look', x, order)
  bench.view.settle(done)
  return done
}
/** La forma delle due riprese di [x], quella sotto e quella sopra. */
const shapes = x => bench.view.scene.shapes(x.id) ?? (x.kind === 'clip' ? [aspectOf(x), aspectOf(x, true)] : [bench.view.aspect, aspectOf(x)])

/** «Vale per»: tutto il pezzo, o da qui in poi; e che cosa comporta. */
function extent(x) {
  const why = notOnward(x)
  const on = onward(x)
  const inner = changes(x).length > 0
  return [part(t('pair_span')), seg('pair-span', t('pair_span'), [[false, t('pair_whole')], [true, t('pair_onward'), null, !!why]], on, v => {
    bench.onward = v
    bench.draw()
  }), (why || on) && hint(why ? t({ outside: 'pair_outside', start: 'pair_onward_start', short: 'pair_onward_short' }[why]) : t('pair_onward_detail', clock(bench.at, 1))),
  inner && !on && el('p', { class: 'hint t-warm' }, t('pair_changes')), inner && !on && el('div', { class: 'row wrap' }, small('split-looks', t('pair_changes_split'), () => run('split-looks', { piece: x.id }), { sign: 'Split' }))]
}

export function pairPanel() {
  const x = usable()
  if (!x) return [hint(t('pair_single'))]
  const at = now()
  const { look } = at
  const [under, over] = x.kind === 'clip' ? ['A', 'B'] : [letter(0), letter(x.track)]
  const move = (k, label, from, to, zero, more = {}) => slider(`pair-${k}`, t(label), { from, to, value: look[k], zero, step: 0.01, ...more, live: v => change(at, { ...look, [k]: v }, true), done: v => change(at, { ...look, [k]: v }) })
  const shots = { INSET: [0, 1], HALVES: [0, 1], FIRST: [0], SECOND: [1] }[look.layout]
  const both = shots.length === 2
  const zoom = i => {
    const k = i ? 'other' : 'first'
    const f = look[k]
    const set = (n, v, moving) => change(at, { ...look, [k]: { ...f, [n]: v } }, moving)
    const one = (n, label, from, to, zero, shown) => slider(`pair-${k}-${n}`, t(label), { from, to, value: f[n], zero, step: 0.01, shown, live: v => set(n, v, true), done: v => set(n, v) })
    // i due cursori ci sono quando c'è spazio, e vanno da un bordo all'altro
    const { aspect } = bench.view
    const source = shapes(x)[i]
    const room = roomOf(look, i, source, aspect)
    const r = windowOf(slot(look, i, aspect), source, f, aspect)
    const place = (n, label, a) => {
      const half = (r[a + 2] - r[a]) / 2
      return slider(`pair-${k}-${n}`, t(label), { from: half, to: 1 - half, value: clamp(f[n], half, 1 - half), zero: 0.5, step: 0.001, shown: v => percent((v - half) / (1 - 2 * half)), live: v => set(n, v, true), done: v => set(n, v) })
    }
    return [part(t('pair_shot', i ? over : under)), one('zoom', 'pair_zoom', 1, 4, 1, v => `${number(v, 1)}×`), room[0] && place('x', 'pair_x', 0), room[1] && place('y', 'pair_y', 1)]
  }
  return [
    ...extent(x),
    chips('layout', t('layout'), [['INSET', t('inset')], ['HALVES', t('halves')], ['FIRST', t('only', under)], ['SECOND', t('only', over)]], look.layout, layout => give('layout', x, { was: look, layout })),
    both && line('swap', 'Swap', t('swap'), null, () => give('swap', x)),
    ...(look.layout === 'INSET' ? [part(t('inset')), chips('frame', t('pair_shape'), [['TALL', t('pair_tall')], ['SQUARE', t('pair_square')], ['CIRCLE', t('pair_circle')]], look.shape, frame => give('frame', x, { frame })),
      chips('border', t('pair_border'), [['NONE', t('pair_border_none')], ['WHITE', t('pair_border_white')], ['ACCENT', t('pair_border_accent')]], look.border, border => give('border', x, { border })),
      move('size', 'pair_size', 0.18, 1.2, 0.32), move('x', 'pair_x', 0, 1, 0.78), move('y', 'pair_y', 0, 1, 0.28), look.shape !== 'CIRCLE' && move('corner', 'pair_corners', 0, 1, 0), move('feather', 'pair_feather', 0, 1, 0), move('opacity', 'pair_opacity', 0, 1, 1)] : []),
    ...(look.layout === 'HALVES' ? [part(t('halves')), move('split', 'pair_split', 0.15, 0.85, 0.5), move('tilt', 'pair_tilt', Math.min(-180, look.tilt), Math.max(180, look.tilt), 0, { step: 1, shown: degrees(0) }), move('feather', 'pair_feather', 0, 1, 0)] : []),
    ...shots.flatMap(zoom),
    el('div', { class: 'row wrap' }, small('reset-look', t('pair_reset'), () => give('reset-look', x, { layout: look.layout }), { sign: 'Restore' })),
    hint(t(both ? 'edit_pair_mouse' : 'edit_pair_zoom')), look.layout === 'INSET' && hint(t('edit_alt')),
    x.kind === 'clip' && line('separate', 'Apart', t('separate'), t('separate_detail'), () => run('separate', { piece: x.id })),
  ]
}

// ---------------------------------------------------------------- col mouse

/** Il pezzo scelto ha un'altra ripresa, e adesso si vede. */
export const pairThere = () => {
  const x = usable()
  return !!x && inside(x)
}
let held = null
const CORNERS = [[0, 0], [1, 0], [1, 1], [0, 1]]
// una maniglia si prende anche un po' fuori
const REACH = 16
const points = () => [bench.view.frame.clientWidth, bench.view.frame.clientHeight]
/** Quello che del pezzo scelto si trascina sull'immagine. */
export const pairTouch = {
  /** Che cosa c'è nel punto [p]: `corner`, `turn`, `line`, `inset`; null se ci sono solo le riprese. */
  grabs(p) {
    const l = now().look
    const { aspect } = bench.view
    const [w, h] = points()
    const close = ([x, y], reach = REACH) => Math.hypot((p[0] - x) * w, (p[1] - y) * h) < reach
    if (l.layout === 'INSET') {
      const r = inset(l, aspect)
      return CORNERS.some(([a, b]) => close([r.x + a * r.w, r.y + b * r.h])) ? 'corner' : within(l, p, aspect) ? 'inset' : null
    }
    if (l.layout !== 'HALVES') return null
    const [a, b] = ends(l, aspect)
    return close(a, 20) || close(b, 20) ? 'turn' : near(p, a, b, w, h) < 14 ? 'line' : null
  },
  down(p) {
    const at = now()
    const l = at.look
    const { aspect } = bench.view
    const what = this.grabs(p)
    const source = shapes(at.x)
    const shot = i => ({ at, from: p, move: q => framedBy(l, i, source[i], q[0] - p[0], q[1] - p[1], aspect) })
    const far = q => Math.hypot((q[0] - l.x) * aspect, q[1] - l.y)
    if (what === 'corner') held = { at, from: p, sizing: true, move: q => ({ ...l, size: clamp(l.size * far(q) / Math.max(0.01, far(p)), 0.18, 5) }) }
    else if (what === 'inset') {
      // con Alt il riquadro resta fermo e si sposta la ripresa dentro; cambiando a metà si riparte da com'è adesso
      const i = l.swapped ? 0 : 1
      held = { at, look: l, from: p, alt: null, source: source[i], move(q, e) {
        if (!!e?.altKey !== this.alt) {
          this.look = this.last ?? l
          if (this.alt !== null) this.from = this.point
          this.alt = !!e?.altKey
          if (this.alt && !this.told && !roomOf(this.look, i, this.source, aspect).some(Boolean)) {
            this.told = true
            say(t('pair_inside_no_room'))
          }
        }
        this.point = q
        this.settle = !this.alt
        const [dx, dy] = [q[0] - this.from[0], q[1] - this.from[1]]
        this.lines = null
        if (this.alt) return framedBy(this.look, i, this.source, dx, dy, aspect)
        const to = { ...this.look, x: clamp(this.look.x + dx, 0, 1), y: clamp(this.look.y + dy, 0, 1) }
        if (!bench.snap) return to
        this.lines = snapped(to, aspect)
        return this.lines.look
      } }
    }
    else if (what) {
      const [a, b] = ends(l, aspect)
      const mid = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]
      const angle = q => Math.atan2(q[1] - mid[1], (q[0] - mid[0]) * aspect) * 180 / Math.PI
      held = { at, from: p, settle: true, move: what === 'turn' ? q => lineThrough(l, mid, l.tilt + angle(q) - angle(p), aspect) : q => lineThrough(l, [mid[0] + q[0] - p[0], mid[1] + q[1] - p[1]], l.tilt, aspect) }
    } else held = shot(l.layout === 'INSET' ? l.swapped ? 1 : 0 : l.layout === 'HALVES' ? sideOf(l, p, aspect) : l.layout === 'FIRST' ? 0 : 1)
  },
  move(q, e) { change(held.at, held.last = held.move(q, e), true, held.alt) },
  /** Alt premuto o lasciato senza muovere il mouse. */
  turn(alt) { if (held?.point && held.alt !== alt) this.move(held.point, { altKey: alt }) },
  up(q, moved) {
    const h = held
    held = null
    if (moved && h.last) change(h.at, h.settle ? settled(h.last, bench.view.aspect) : h.last)
  },
  cancel() {
    if (held?.last) cancel()
    held = trying = null
    bench.view.release()
    bench.view.paint()
  },
  // la rotella ingrandisce quello che c'è sotto il mouse
  wheel(p, k) {
    wheeling ??= { at: now(), k: 1, p }
    wheeling.k *= k
    const { at, k: all } = wheeling
    const l = at.look
    const over = l.layout === 'INSET' && within(l, wheeling.p, bench.view.aspect)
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
    const { x, look } = now()
    const l = trying ?? look
    const second = x.kind === 'clip'
    const color = colorOf({ ...x, beside: second })
    const grip = (x, y) => handle(x, y, color)
    if (l.layout === 'INSET') {
      const box = insetBox(l, w, h)
      // mentre si trascina, al posto del nome c'è la misura, o dov'è il centro
      const k = l.swapped ? 'first' : 'other'
      const text = !held?.last ? null : held.sizing ? percent(l.size) : held.alt ? `${percent(l[k].x)} · ${percent(l[k].y)}` : `${percent(l.x)} · ${percent(l.y)}`
      return [held?.lines && guides(held.lines.x, held.lines.y, w, h), edged('rect', box, color), CORNERS.map(([a, b]) => grip(box.x + a * box.width, box.y + b * box.height)), tag(x, box, { second, text })]
    }
    if (l.layout !== 'HALVES') return [edged('rect', wholeBox(w, h), color), tag(x, wholeBox(w, h))]
    const [a, b] = ends(l, bench.view.aspect)
    const way = { x1: a[0] * w, y1: a[1] * h, x2: b[0] * w, y2: b[1] * h }
    return [edged('line', way, color), grip(way.x1, way.y1), grip(way.x2, way.y2), tag(x, wholeBox(w, h))]
  },
}
let wheeling = null
let rest = 0
const near = (p, a, b, w, h) => {
  const [x, y, ax, ay, bx, by] = [p[0] * w, p[1] * h, a[0] * w, a[1] * h, b[0] * w, b[1] * h]
  const f = clamp(((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / (Math.hypot(bx - ax, by - ay) ** 2 || 1), 0, 1)
  return Math.hypot(x - ax - f * (bx - ax), y - ay - f * (by - ay))
}
/** Lo stato nuovo è arrivato: vale quello. */
export const pairSeen = () => { if (!held && !wheeling) trying = null }

// Alt da solo apre il menu del browser: non mentre serve qui
for (const kind of ['keydown', 'keyup']) addEventListener(kind, e => {
  if (e.key !== 'Alt' || !held && !(pairThere() && bench.hover && bench.view.stage.matches(':hover'))) return
  e.preventDefault()
  pairTouch.turn(kind === 'keydown')
})
