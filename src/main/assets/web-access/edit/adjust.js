// «Regola»: le regolazioni da aggiungere, e i cursori di quella scelta. I limiti dei cursori sono quelli di AdjustPanel.kt. I cursori servono anche a chi colora i video.
import { t, el } from '/base.js'
import { edit, run, live } from './shell.js'
import { chips, seg, hint, part, line, small, act, slider, toggle, colors, number, percent, degrees } from './controls.js'
import { desk, project, layer, named, choose } from './hand.js'
import { spline, siblings } from './model.js'
import { opacity, remove } from './layers.js'
import { draw } from './sight.js'

const LINE = [[0, 0], [255, 255]]
const RANGE = [0, 1, 255, 0, 255]
const shift = () => [0, 0, 0]
const HUE_BANDS = Array.from({ length: 6 }, (_, i) => [-45, -15, 15, 45].map(x => (x + i * 60 + 360) % 360))
/** Ogni regolazione: icona, nome, spiegazione, e com'è appena aggiunta. */
export const KINDS = {
  light: { icon: 'Colors', start: { light: 0, contrast: 0, shadows: 0, highlights: 0, saturation: 0, warmth: 0 } },
  levels: { icon: 'Levels', start: { ranges: Array.from({ length: 4 }, () => [...RANGE]) } },
  curves: { icon: 'Curves', start: { curves: Array.from({ length: 4 }, () => LINE) } },
  hue: { icon: 'Drop', start: { all: shift(), each: Array.from({ length: 6 }, shift), bands: HUE_BANDS } },
  balance: { icon: 'Balance', start: { tones: Array.from({ length: 3 }, shift), keepLight: true } },
  gray: { icon: 'BlackWhite', start: { each: [40, 60, 40, 60, 20, 80] } },
  exposure: { icon: 'Exposure', start: { exposure: 0, offset: 0, gamma: 1 } },
  sharpen: { icon: 'Sharpen', start: { amount: 0.5, radius: 0.3 } },
  blur: { icon: 'Blur', start: { radius: 0.3 } },
  grain: { icon: 'Grain', start: { amount: 0.4, size: 0.3 } },
  vignette: { icon: 'Vignette', start: { amount: 0.5, size: 0.5 } },
  mixer: { icon: 'Mixer', start: { rows: [0, 1, 2].map(r => [0, 1, 2, 3].map(c => c === r ? 100 : 0)) } },
  invert: { icon: 'Invert', start: {} },
  filter: { icon: 'Filters', hidden: true },
  style: { icon: 'Effects', hidden: true },
}
export const kindOf = a => a.kind
const fresh = kind => ({ kind, ...structuredClone(KINDS[kind].start) })

const signed = v => number(v)
const CHANNELS = ['channel_all', 'red', 'green', 'blue']
const TINTS = ['#ffffff', '#ff6b6b', '#6bd66b', '#7aa2ff']
const HUES = ['reds', 'yellows', 'greens', 'cyans', 'blues', 'magentas']
const GRAYS = [['#e1d3b3', 'tint_sepia'], ['#b3c9e1', 'tint_blue'], ['#bfe1c4', 'tint_green'], ['#e1b9c6', 'tint_pink']]
const set = (all, i, v) => all.map((x, n) => n === i ? v : x)

// che cosa si sta guardando di una regolazione: il canale, il colore, i toni, il punto della curva
const view = { channel: 0, hue: -1, tone: 1, row: 0, knot: 0 }
const look = change => {
  Object.assign(view, change)
  desk.draw()
}

/**
 * I cursori di [a]. [change] riceve la regolazione cambiata, e se il gesto è ancora in corso; [bars] sono i quattro istogrammi di quello che sta sotto, o null.
 */
export function controls(a, change, bars) {
  const s = (k, label, value, from, to, zero, make, { shown = signed, step = 1 } = {}) => slider(`a-${k}`, t(label), { from, to, value, zero, step, shown, live: v => change(make(v), true), done: v => change(make(v), false) })
  const field = (k, label, from, to, zero, more) => s(k, label, a[k] ?? 0, from, to, zero, v => ({ ...a, [k]: v }), more)
  const parts = { shown: percent, step: 0.01 }
  const channels = names => chips('channel', t('edit_channel'), names.map((x, i) => [i, t(x)]), view.channel, channel => look({ channel, knot: 0 }))
  switch (a.kind) {
    case 'light': return [['light', 'light_value'], ['contrast', 'contrast'], ['shadows', 'shadows'], ['highlights', 'highlights'], ['saturation', 'saturation'], ['warmth', 'warmth']].map(([k, label]) => field(k, label, -1, 1, 0, parts))
    case 'levels': {
      const c = view.channel
      const r = a.ranges[c]
      const one = (k, label, i, from, to, zero, fit = v => v) => s(k, label, r[i], from, to, zero, v => ({ ...a, ranges: set(a.ranges, c, set(r, i, fit(Math.round(v)))) }))
      return [channels(CHANNELS), histogram(bars?.[c], c, [r[0], r[2]]), one('black', 'black', 0, 0, 253, 0, v => Math.min(v, r[2] - 2)),
        s('gamma', 'midtones', Math.log2(r[1]), -3, 3, 0, v => ({ ...a, ranges: set(a.ranges, c, set(r, 1, Math.round(2 ** v * 100) / 100)) }), { shown: v => number(2 ** v, 2), step: 0.02 }),
        one('white', 'white', 2, 2, 255, 255, v => Math.max(v, r[0] + 2)), one('low', 'out_black', 3, 0, 255, 0), one('high', 'out_white', 4, 0, 255, 255)]
    }
    case 'curves': return curves(a, change, bars, channels(CHANNELS))
    case 'hue': {
      const i = a.colorize ? -1 : view.hue
      const now = i < 0 ? a.all : a.each[i]
      const one = (k, label, n, from, to, zero, shown) => s(k, label, now[n], from, to, zero, v => i < 0 ? { ...a, all: set(now, n, v) } : { ...a, each: set(a.each, i, set(now, n, v)) }, { shown })
      return [!a.colorize && chips('hue', t('hue_value'), [[-1, t('all_colors')], ...HUES.map((x, n) => [n, t(x)])], view.hue, hue => look({ hue })),
        one('tint', 'hue_value', 0, a.colorize ? 0 : -180, a.colorize ? 360 : 180, a.colorize ? 210 : 0, degrees(0)), one('full', 'saturation', 1, a.colorize ? 0 : -100, 100, a.colorize ? 25 : 0), one('clear', 'lightness', 2, -100, 100, 0),
        toggle('colorize', t('colorize'), t('colorize_detail'), a.colorize, on => change({ ...a, colorize: on, all: on ? [210, 25, 0] : shift() }, false))]
    }
    case 'balance': {
      const now = a.tones[view.tone]
      return [seg('tone', t('balance'), [[0, t('shadows')], [1, t('midtones')], [2, t('highlights')]], view.tone, tone => look({ tone })),
        ...['cyan_red', 'magenta_green', 'yellow_blue'].map((label, i) => s(`way${i}`, label, now[i], -100, 100, 0, v => ({ ...a, tones: set(a.tones, view.tone, set(now, i, v)) }))), toggle('keep-light', t('keep_light'), null, a.keepLight, on => change({ ...a, keepLight: on }, false))]
    }
    case 'gray': return [...HUES.map((label, i) => s(`gray${i}`, label, a.each[i], -100, 200, KINDS.gray.start.each[i], v => ({ ...a, each: set(a.each, i, v) }))), part(t('hue_value')),
      colors('gray-tint', t('hue_value'), a.tint == null ? null : `#${a.tint.toString(16).padStart(6, '0')}`, c => change(c ? { ...a, tint: parseInt(c.slice(1), 16) } : { kind: 'gray', each: a.each }, false), { none: t('tint_none'), all: GRAYS, own: false })]
    case 'exposure': return [field('exposure', 'exposure', -4, 4, 0, { shown: v => number(v, 2), step: 0.01 }), field('offset', 'offset', -0.3, 0.3, 0, { shown: v => number(v, 3), step: 0.001 }), field('gamma', 'gamma', 0.2, 3, 1, { shown: v => number(v, 2), step: 0.01 })]
    case 'mixer': return [chips('row', t('mixer'), [0, 1, 2].map(r => [r, t('output', t(CHANNELS[r + 1]))]), view.row, r => look({ row: r })),
      ...[0, 1, 2, 3].map(c => s(`mix${c}`, c === 3 ? 'constant' : CHANNELS[c + 1], a.rows[view.row][c], -200, 200, c === view.row ? 100 : 0, v => ({ ...a, rows: set(a.rows, view.row, set(a.rows[view.row], c, v)) })))]
    case 'sharpen': return [field('amount', 'amount', 0, 1, 0.5, parts), field('radius', 'radius', 0, 1, 0.3, parts)]
    case 'blur': return [field('radius', 'amount', 0, 1, 0.3, parts)]
    case 'grain': return [field('amount', 'amount', 0, 1, 0.4, parts), field('size', 'grain_size', 0, 1, 0.3, parts)]
    case 'vignette': return [field('amount', 'amount', -1, 1, 0, parts), field('size', 'softness', 0, 1, 0.5, parts)]
    case 'style': return [field('amount', 'amount', 0, 1, 1, parts), field('size', 'effect_size', 0, 1, 0.3, parts)]
    case 'filter': return [hint(t('filters_detail'))]
    default: return [hint(t('invert_detail'))]
  }
}

// ---------------------------------------------------------------- istogramma e curva

// i bianchi o i neri bruciati non devono schiacciare tutto il resto
const barsPath = (v, w, h) => {
  const top = Math.max(1, [...v].sort((a, b) => b - a)[3])
  return v.map((n, i) => `M${((i + 0.5) * w / 256).toFixed(1)} ${h}v${(-Math.min(1, n / top) * h).toFixed(1)}`).join('')
}
function histogram(v, c, marks) {
  const g = draw('svg', { class: 'hist', viewBox: '0 0 300 72', preserveAspectRatio: 'none', role: 'img', 'aria-label': t('histogram') })
  if (v) g.append(draw('path', { d: barsPath(v, 300, 72), stroke: TINTS[c], 'stroke-width': 1.3, opacity: 0.8 }))
  for (const x of marks) g.append(draw('path', { d: `M${(x + 0.5) * 300 / 256} 0v72`, stroke: '#ffb300', 'stroke-width': 1.5 }))
  return g
}

const MOST = 16
function curves(a, change, bars, channels) {
  const c = view.channel
  const points = a.curves[c]
  const i = Math.min(view.knot, points.length - 1)
  const put = k => ({ ...a, curves: set(a.curves, c, k) })
  const [W, H] = [300, 216]
  const X = x => 8 + x / 255 * (W - 16)
  const Y = y => H - 8 - y / 255 * (H - 16)
  const box = draw('svg', { class: 'curve', viewBox: `0 0 ${W} ${H}`, preserveAspectRatio: 'none', role: 'img', 'aria-label': t('curves') })
  const paint = (k, on) => {
    const s = spline(k)
    box.replaceChildren(...[bars && draw('path', { d: barsPath(bars[c], W - 16, H - 16), transform: 'translate(8 8)', stroke: '#fff', 'stroke-width': 1.3, opacity: 0.14 }), draw('path', { d: [1, 2, 3].map(n => `M${X(n * 63.75)} 8v${H - 16}M8 ${Y(n * 63.75)}h${W - 16}`).join(''), class: 'net' }),
      draw('path', { d: Array.from({ length: 129 }, (_, n) => `${n ? 'L' : 'M'}${X(n * 255 / 128).toFixed(1)} ${Y(s(n * 255 / 128)).toFixed(1)}`).join(''), fill: 'none', stroke: TINTS[c], 'stroke-width': 2.5 }),
      ...k.map(([x, y], n) => draw('circle', { cx: X(x), cy: Y(y), r: 6, fill: n === on ? '#ffb300' : TINTS[c], stroke: '#000', 'stroke-width': 2 }))].filter(Boolean))
  }
  paint(points, i)
  box.addEventListener('pointerdown', e => {
    if (e.button) return
    e.preventDefault()
    const r = box.getBoundingClientRect()
    const at = m => [((m.clientX - r.left) / r.width * W - 8) / (W - 16) * 255, (H - 8 - (m.clientY - r.top) / r.height * H) / (H - 16) * 255]
    // il riquadro non è quadrato: la distanza si misura sullo schermo
    const far = ([x, y]) => Math.hypot(X(x) / W * r.width + r.left - e.clientX, Y(y) / H * r.height + r.top - e.clientY)
    let k = points
    let n = k.reduce((best, q, j) => far(q) < 18 && (best < 0 || far(q) < far(k[best])) ? j : best, -1)
    const from = at(e)
    if (n < 0) {
      const x = Math.min(255, Math.max(0, Math.round(from[0])))
      if (k.length >= MOST || k.some(q => Math.abs(q[0] - x) < 4)) return
      k = [...k, [x, Math.round(spline(k)(x))]].sort((p, q) => p[0] - q[0])
      n = k.findIndex(q => q[0] === x)
    }
    view.knot = n
    const start = k[n]
    let now = k
    paint(now, n)
    box.setPointerCapture(e.pointerId)
    const move = m => {
      const to = at(m)
      const low = n ? k[n - 1][0] + 4 : 0
      const high = n < k.length - 1 ? k[n + 1][0] - 4 : 255
      now = set(k, n, [Math.round(Math.min(high, Math.max(low, start[0] + to[0] - from[0]))), Math.round(Math.min(255, Math.max(0, start[1] + to[1] - from[1])))])
      paint(now, n)
      change(put(now), true)
    }
    const end = m => {
      box.removeEventListener('pointermove', move)
      box.removeEventListener('pointerup', end)
      box.removeEventListener('pointercancel', end)
      if (now !== points) change(put(now), false)
      else desk.draw()
    }
    box.addEventListener('pointermove', move)
    box.addEventListener('pointerup', end)
    box.addEventListener('pointercancel', end)
  })
  const p = points[i]
  const high = v => put(set(points, i, [p[0], Math.round(v)]))
  return [channels, box, hint(t('curves_hint')),
    // coi cursori la curva si fa anche senza trascinare
    slider('a-point', t('point', i + 1, points.length), { from: 0, to: 255, value: p[1], zero: p[0], step: 1, shown: v => `${p[0]} → ${number(v)}`, live: v => { paint(set(points, i, [p[0], v]), i); change(high(v), true) }, done: v => change(high(v), false) }),
    el('div', { class: 'row wrap' }, small('next', t('next_point'), () => look({ knot: (i + 1) % points.length })), small('add-knot', t('add_point'), () => {
      const gaps = points.slice(1).map((q, n) => q[0] - points[n][0])
      const n = gaps.indexOf(Math.max(...gaps))
      const x = Math.floor((points[n][0] + points[n + 1][0]) / 2)
      view.knot = n + 1
      change(put([...points.slice(0, n + 1), [x, Math.round(spline(points)(x))], ...points.slice(n + 1)]), false)
    }, { off: points.length >= MOST }), small('drop-knot', t('remove_point'), () => {
      view.knot = 0
      change(put(points.filter((_, n) => n !== i)), false)
    }, { off: !i || i === points.length - 1 }))]
}

// quello che c'è sotto la regolazione, contato dal telefono: cambia solo se cambia quello che sta sotto
let counted = { key: null, bars: null }
function barsOf(l) {
  const near = siblings(project(), l.id)
  const key = JSON.stringify([edit.session.id, near === project().layers ? near.slice(0, near.findIndex(x => x.id === l.id)) : edit.state.revision, l.id])
  if (counted.key !== key) {
    const mine = counted = { key, bars: counted.bars }
    edit.session.ask('bars', { layer: l.id }).then(r => {
      if (counted !== mine || !r?.bars) return
      mine.bars = r.bars
      // trascinando la curva il pannello deve restare quello
      if (!edit.session.gesture && layer()?.id === l.id) desk.draw()
    }, () => {})
  }
  return counted.bars
}

// ---------------------------------------------------------------- il pannello

let alone = false
export const editing = () => layer()?.adjust

/** Il titolo e i comandi sopra il pannello, quando c'è una regolazione scelta. */
export function heading() {
  const l = layer()
  const kind = l.adjust.kind
  const clean = KINDS[kind].start && JSON.stringify(fresh(kind))
  return { icon: KINDS[kind].icon, title: t(kind === 'style' ? 'effects' : kind === 'filter' ? 'filters' : kind), acts: [act('adjust-show', l.hidden ? 'Hidden' : 'Eye', t(l.hidden ? 'show' : 'hide'), () => run('show', { layers: [l.id], on: !!l.hidden })),
    clean && act('adjust-again', 'Restore', t('start_again'), () => run('adjust', { layer: l.id, adjustment: fresh(kind) })), act('adjust-delete', 'Trash', t('delete'), () => remove(l)),
    small('adjust-done', t('done'), () => choose(project().layers.find(x => !x.adjust)?.id), { kind: 'plain' })].filter(Boolean) }
}

export function panel() {
  const l = layer()
  const p = project()
  if (l?.adjust) return [...controls(l.adjust, (adjustment, moving) => (moving ? live : run)('adjust', { layer: l.id, adjustment }), ['levels', 'curves'].includes(l.adjust.kind) ? barsOf(l) : null), opacity(l, 'strength')]
  const only = alone && l && p.layers.length > 1
  const add = kind => run('add-adjustment', { adjustment: fresh(kind), layer: only ? l.id : null })
  return [hint(t('adjust_detail')), p.selection && hint(t('adjust_selection')), l && p.layers.length > 1 && chips('alone', t('adjust'), [[false, t('on_everything')], [true, t('only_on', named(l))]], only, v => { alone = v; desk.draw() }),
    el('div', {}, line('improve', 'Improve', t('improve'), t('improve_detail'), () => run('improve', { layer: only ? l.id : null })), ...Object.entries(KINDS).filter(([, k]) => !k.hidden).map(([kind, k]) => line(`add-${kind}`, k.icon, t(kind), t(`${kind}_detail`), () => add(kind))))]
}
