// Scegliere una zona, ritoccare i punti, e la maschera: tutto quello che si fa a pennellate.
import { t, el } from '/base.js'
import { run, live, cancel, limits } from './shell.js'
import { chips, seg, hint, part, line, small, slider, toggle, number } from './controls.js'
import { desk, hand, project, layer, choose, usable, put, reach, dashed, pathOf, ring, trail, ghost } from './hand.js'
import { every, holds, corners, shownIn } from './model.js'
import { draw } from './sight.js'

const keep = (k, name, label, range, zero) => slider(k, t(label), { ...range, value: hand[name], zero, step: 0.01, live: v => { hand[name] = v; desk.sight.paint() } })
const size = () => keep('size', 'size', 'brush_size', {}, 0.4)
const hardness = name => keep('hardness', 'hardness', 'hardness', limits(name, 'hardness'), 0.6)
const strength = name => keep('strength', 'strength', 'strength', { ...limits(name, 'strength'), from: 0.05 }, 0.5)
const sizes = () => hint(t('edit_size_keys'))
const set = (name, value) => {
  hand[name] = value
  desk.draw()
}

/** Il cerchio grande come il pennello, dove sta il mouse. */
const nose = radius => hand.at ? ring(hand.at, radius) : []
const hover = (_, screen) => {
  hand.at = screen ?? null
  desk.sight.paint()
}

// ---------------------------------------------------------------- selezioni

const PICKS = [['RECTANGLE', 'Select', 'pick_rectangle', 'edit_pick_shape'], ['ELLIPSE', 'SelectEllipse', 'pick_ellipse', 'edit_pick_shape'], ['LASSO', 'Lasso', 'pick_lasso', 'edit_pick_lasso'], ['WAND', 'Wand', 'pick_wand', 'edit_pick_wand'], ['BRUSH', 'Brush', 'pick_brush', 'edit_pick_brush']]
const JOINS = [['NEW', 'join_new'], ['ADD', 'join_add'], ['SUBTRACT', 'join_subtract'], ['INTERSECT', 'join_intersect']]
const again = () => project().selection && run('wand-again', { tolerance: hand.tolerance, everywhere: hand.everywhere })

/** Il pezzo scelto in un livello nuovo. */
export const separate = move => { const l = layer(); if (l) run('separate', { layer: l.id, move }) }
export const erase = outside => { const l = usable(); if (l) run('erase', { layer: l.id, outside }) }

let points = []
let radius = 0
let joining = 'NEW'

export const select = {
  panel() {
    const p = project()
    const some = !!p.selection
    const l = layer()
    const free = !!l && !l.locked && !l.adjust
    const edge = limits('grow', 'by').to
    return [chips('pick', t('select'), PICKS.map(([v, sign, name]) => [v, t(name), sign]), hand.picking, v => set('picking', v)), hint(t(PICKS.find(x => x[0] === hand.picking)[3])), chips('join', t('select'), JOINS.map(([v, name]) => [v, t(name)]), hand.joining, v => set('joining', v)), hint(t('edit_join_keys')),
      hand.picking === 'WAND' && slider('tolerance', t('tolerance'), { ...limits('select-wand', 'tolerance'), value: hand.tolerance, zero: 0.35, step: 0.01, done: v => { hand.tolerance = v; again() } }),
      hand.picking === 'WAND' && toggle('everywhere', t('everywhere'), t('everywhere_detail'), hand.everywhere, on => { set('everywhere', on); again() }), ...(hand.picking === 'BRUSH' ? [size(), hardness('select-brush'), sizes()] : []),
      el('div', { class: 'row wrap' }, small('all', t('select_all_points'), () => run('select-all'), { key: 'Ctrl+A' }), small('none', t('select_none'), () => run('select-none'), { key: 'Ctrl+D', off: !some }), small('invert', t('select_invert'), () => run('select-inverted'))),
      ...(!some ? [] : [part(t('use_selection')), hint(t(free ? 'use_selection_detail' : l?.locked ? 'locked_detail' : 'choose_picture')), el('div', {}, line('erase', 'Eraser', t('erase_inside'), null, () => erase(false), !free), line('erase-out', 'Eraser', t('erase_outside'), null, () => erase(true), !free),
        line('cut', 'Cut', t('cut_layer'), null, () => separate(true), !free), line('copy', 'Copy', t('copy_layer'), null, () => separate(false), !l || !!l.adjust), line('here', 'Adjustment', t('adjust_here'), null, () => {
          const under = p.layers.filter(x => !x.adjust).at(-1)
          if (under) choose(under.id)
          desk.take('adjust')
        })), part(t('edges')), slider('edge', t('edge_by'), { from: 1, to: Math.min(edge, Math.max(20, Math.min(p.width, p.height) / 12)), value: hand.edge, zero: 10, step: 1, shown: v => number(v), done: v => { hand.edge = Math.round(v) }, live: v => { hand.edge = Math.round(v) } }),
      el('div', { class: 'row wrap' }, small('grow', t('grow'), () => run('grow', { by: hand.edge })), small('shrink', t('shrink'), () => run('grow', { by: -hand.edge })), small('feather', t('feather'), () => run('feather', { by: hand.edge })))])]
  },
  touch: {
    cursor: 'crosshair', fine: true, hover,
    down(at, e, screen) {
      points = [at]
      radius = reach() / desk.sight.zoom
      // Maiusc aggiunge, Alt toglie, tutti e due tengono la parte in comune
      joining = e.shiftKey && e.altKey ? 'INTERSECT' : e.shiftKey ? 'ADD' : e.altKey ? 'SUBTRACT' : hand.joining
      hover(at, screen)
    },
    move(at, e, screen) {
      if (hand.picking === 'RECTANGLE' || hand.picking === 'ELLIPSE') points = [points[0], at]
      else if (hand.picking !== 'WAND') points.push(at)
      hover(at, screen)
    },
    up(at, moved) {
      const all = points
      const kind = hand.picking
      points = []
      desk.sight.paint()
      if (kind === 'WAND') {
        const p = project()
        if (!moved && at[0] >= 0 && at[1] >= 0 && at[0] < p.width && at[1] < p.height) run('select-wand', { at, tolerance: hand.tolerance, everywhere: hand.everywhere, joining })
        return
      }
      if (kind === 'BRUSH') return ghost(trail(all, radius), run('select-brush', { line: all.flat(), radius, hardness: hand.hardness, joining }))
      // un clic fuori da tutto toglie la selezione
      if (!moved) return joining === 'NEW' && project().selection && run('select-none')
      if (kind === 'LASSO') return all.length > 2 && ghost(sight => dashed(pathOf(all.map(sight.out), true)), run('select-shape', { line: all.flat(), joining }))
      const box = [Math.min(all[0][0], all[1][0]), Math.min(all[0][1], all[1][1]), Math.max(all[0][0], all[1][0]), Math.max(all[0][1], all[1][1])]
      if (box[2] > box[0] && box[3] > box[1]) ghost(frame(kind, all), run(kind === 'RECTANGLE' ? 'select-rectangle' : 'select-ellipse', { box, joining }))
    },
    cancel() { points = [] },
  },
  over: sight => [...(!points.length || hand.picking === 'WAND' ? [] : hand.picking === 'BRUSH' ? [trail(points, radius)(sight)] : hand.picking === 'LASSO' ? dashed(pathOf(points.map(sight.out), true)) : points[1] ? frame(hand.picking, points)(sight) : []), ...(hand.picking === 'BRUSH' ? nose(reach()) : [])],
}
const frame = (kind, [a, b]) => sight => {
  const [[x, y], [X, Y]] = [sight.out(a), sight.out(b)]
  if (kind === 'RECTANGLE') return dashed(`M${x} ${y}H${X}V${Y}H${x}Z`)
  const [cx, cy, rx, ry] = [(x + X) / 2, (y + Y) / 2, Math.abs(X - x) / 2, Math.abs(Y - y) / 2]
  return ['ants-back', 'ants'].map(c => draw('ellipse', { cx, cy, rx, ry, class: c }))
}

// ---------------------------------------------------------------- ritocchi

const BRUSHES = [['HEAL', 'Plaster'], ['PATCH', 'Patch'], ['CLONE', 'Clone'], ['DODGE', 'Dodge'], ['BURN', 'Burn'], ['BLUR', 'BlurBrush'], ['ERASE', 'Eraser']]
const about = () => hand.brush === 'PATCH' ? hand.patch ? 'brush_patch_drag' : 'edit_patch' : hand.brush === 'CLONE' ? hand.source || hand.apart ? 'brush_clone_detail' : 'edit_clone_from' : hand.brush === 'ERASE' ? 'brush_erase_detail' : `edit_${hand.brush.toLowerCase()}`

/** Un gesto col pennello: [order] dà il comando per la linea fatta fin qui, o null. */
function stroke(order) {
  return {
    cursor: 'none', fine: true, hover,
    down(at, e, screen) {
      hover(at, screen)
      radius = reach() / desk.sight.zoom
      points = [at]
      this.go = order(at, e)
      if (!this.go) points = []
      else this.send()
    },
    send() { const [name, values] = this.go; live(name, { ...values, line: points.flat(), radius, hardness: hand.hardness }) },
    move(at, e, screen) {
      hover(at, screen)
      if (!this.go) return
      points.push(at)
      this.send()
    },
    up() {
      if (!this.go) return
      const [name, values] = this.go
      const all = points
      points = []
      this.go = null
      const done = run(name, { ...values, line: all.flat(), radius, hardness: hand.hardness })
      if (values.brush === 'HEAL') ghost(trail(all, radius), done)
      desk.sight.paint()
    },
    cancel() {
      if (this.go) cancel()
      this.go = null
      points = []
    },
  }
}

const painting = stroke((at, e) => {
  // con una regolazione scelta si dipinge sull'immagine che c'è sotto il mouse
  const p = project()
  if (!layer()?.picture) {
    const hit = every(p.layers).filter(l => l.picture && !l.locked && shownIn(p, l.id) && holds(corners(l), at)).at(-1)
    if (hit) choose(hit.id)
  }
  const l = usable({ picture: true })
  if (!l) return null
  if (hand.brush === 'CLONE') {
    if (e.altKey || !hand.source && !hand.apart) {
      Object.assign(hand, { source: at, apart: null })
      desk.draw()
      return null
    }
    hand.apart ??= [hand.source[0] - at[0], hand.source[1] - at[1]]
  }
  return ['brush', { layer: l.id, brush: hand.brush, strength: hand.brush === 'HEAL' ? 1 : hand.strength, from: hand.brush === 'CLONE' ? hand.apart : null }]
})

// la toppa: prima si segna la zona, poi la si trascina dove prendere
const patching = {
  cursor: 'crosshair', fine: true,
  down(at) {
    this.layer = usable({ picture: true })
    if (!this.layer) return
    if (hand.patch && within(hand.patch, at)) this.from = at
    else {
      hand.patch = null
      points = [at]
    }
  },
  move(at) {
    if (!this.layer) return
    if (!this.from) points.push(at)
    else {
      hand.apart = [at[0] - this.from[0], at[1] - this.from[1]]
      live('patch', { layer: this.layer.id, line: hand.patch.flat(), from: hand.apart })
    }
    desk.sight.paint()
  },
  up(at, moved) {
    if (!this.layer) return
    if (this.from) {
      const [line, from] = [hand.patch, hand.apart]
      this.from = null
      if (moved && from) {
        put()
        run('patch', { layer: this.layer.id, line: line.flat(), from })
      }
    } else {
      if (moved && points.length > 2) hand.patch = points
      points = []
    }
    desk.draw()
  },
  cancel() {
    if (this.from) cancel()
    this.from = null
    hand.apart = null
    points = []
  },
}
const within = (q, [x, y]) => q.reduce((on, [ax, ay], i) => { const [bx, by] = q[(i + q.length - 1) % q.length]; return ay > y !== by > y && x < (bx - ax) * (y - ay) / (by - ay) + ax ? !on : on }, false)

export const retouch = {
  panel: () => [chips('brush', t('retouch'), BRUSHES.map(([v, sign]) => [v, t(`brush_${v.toLowerCase()}`), sign]), hand.brush, v => { put(); set('brush', v) }), hint(t(about())),
    hand.brush === 'CLONE' && (hand.source || hand.apart) && small('clone-again', t('clone_again'), () => { put(); desk.draw() }),
    ...(hand.brush === 'PATCH' ? [small('patch-again', t('patch_again'), () => { put(); desk.draw() }, { off: !hand.patch })] : [size(), hardness('brush'), hand.brush !== 'HEAL' && strength('brush'), sizes()]), project().selection && hint(t('brush_selection'))],
  get touch() { return hand.brush === 'PATCH' ? patching : painting },
  over(sight) {
    if (hand.brush === 'PATCH') {
      const line = (q, [dx, dy] = [0, 0]) => dashed(pathOf(q.map(([x, y]) => sight.out([x + dx, y + dy])), true))
      return [...(points.length ? line(points) : []), ...(hand.patch ? line(hand.patch) : []), ...(hand.patch && hand.apart ? line(hand.patch, hand.apart) : [])]
    }
    const from = hand.brush !== 'CLONE' ? null : hand.apart ? hand.at && [hand.at[0] + hand.apart[0] * sight.zoom, hand.at[1] + hand.apart[1] * sight.zoom] : hand.source && sight.out(hand.source)
    return [...(hand.brush === 'HEAL' && points.length ? [trail(points, radius)(sight)] : []), ...nose(reach()), ...(from ? [...ring(from, 10), ...['ring-back', 'ring'].map(c => draw('path', { class: c, d: `M${from[0] - 16} ${from[1]}h32M${from[0]} ${from[1] - 16}v32` }))] : [])]
  },
  leave: put,
}

// ---------------------------------------------------------------- maschera

export const mask = {
  panel() {
    const l = layer()
    const m = l?.mask
    const go = (k, sign, label, name) => line(k, sign, t(label), null, () => run(name, { layer: l.id }))
    return [hint(t('mask_detail')), ...(!l ? [hint(t('choose_picture'))] : l.locked ? [hint(t('locked_detail'))] : [seg('reveal', t('mask'), [[false, t('mask_hide')], [true, t('mask_reveal')]], hand.reveal, v => set('reveal', v)), hint(t('edit_mask_key')), size(), hardness('mask-brush'), strength('mask-brush'), sizes(),
      m && toggle('mask-on', t('mask_on'), t('mask_on_detail'), !m.off, on => run('mask-on', { layer: l.id, on })), el('div', {}, project().selection && go('mask-selection', 'Select', 'mask_selection', 'mask-selection'), m && go('mask-invert', 'Invert', 'mask_invert', 'mask-invert'),
        m && go('mask-pick', 'Select', 'mask_to_selection', 'mask-to-selection'), m && go('mask-remove', 'Trash', 'mask_remove', 'mask-remove'))])]
  },
  touch: stroke(() => {
    const l = usable({ mask: true })
    return l && ['mask-brush', { layer: l.id, strength: hand.strength, reveal: hand.reveal }]
  }),
  over: () => nose(reach()),
}

/** Con i tasti: la misura di quello che si ha in mano. */
export function resize(by) {
  const name = hand.tool === 'draw' ? hand.pen === 'PENCIL' ? 'fineness' : 'width' : 'size'
  set(name, Math.min(1, Math.max(0, hand[name] + by)))
}
