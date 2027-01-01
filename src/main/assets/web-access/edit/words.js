// Le scritte: che cosa dicono, quanto restano, come sono. Sull'immagine si trascinano dove si vuole.
import { t, el, question } from '/base.js'
import { edit, run, live, cancel, limits } from './shell.js'
import { chips, seg, slider, toggle, colors, line, hint, part, hex, rgb, number } from './controls.js'
import { draw } from './sight.js'
import { edged, tag } from './marks.js'
import { bench, project, chosen, seconds, making, inside, colorOf } from './bench.js'
import { clamp, SECOND } from './montage.js'

const PLAIN = { size: 1, color: 0xffffff, back: 'SHADOW', bold: true, align: 'CENTER' }
const SIZES = [[0.7, 'title_small'], [1, 'title_medium'], [1.4, 'title_large']]
const STAYS = [2, 3, 5]
const COLORS = [['#ffffff', 'color_white'], ['#000000', 'color_black'], ['#ffd400', 'color_yellow'], ['#e53935', 'red'], ['#43a047', 'green'], ['#1e88e5', 'blue'], ['#ec407a', 'color_pink'], ['#26c6da', 'color_teal']]
// quanto si può scrivere a mano, come nell'app
const TYPED = 200

/** Ci sono sottotitoli, e con loro lo stile di tutti. */
export const heard = p => p.titles.some(x => x.caption)
// i campi uguali a quelli di sempre si lasciano fuori: il telefono fa lo stesso
const styleOf = x => ({ ...PLAIN, ...x.style })

/** Un testo nuovo, dall'istante che si guarda. */
export async function addText() {
  const field = el('textarea', { class: 'txt', rows: 3, maxlength: TYPED, 'aria-label': t('title_text'), placeholder: t('text_hint') })
  const yes = question(t('title_text'), [field], t('add'))
  field.focus()
  if (!await yes || !field.value.trim()) return
  await making('add-text', { text: field.value.trim(), at: bench.at }, 'title')
}

export function wordsPanel() {
  const x = chosen()
  const id = { title: x.id }
  const s = styleOf(x)
  const style = (change, moving) => {
    const to = { ...id, style: { ...s, ...change } }
    // ingrandendola è quella di adesso, più grande; lasciando arriva quella vera
    if (!moving) return settled(run('text', to))
    if (!bench.view.attempt({ titles: { [x.id]: { x: x.x, y: x.y, scale: (change.size ?? s.size) / s.size } } })) live('text', to)
  }
  const field = el('textarea', { class: 'txt', rows: 3, maxlength: Math.max(TYPED, x.text.length), 'aria-label': t('title_text'), placeholder: t('text_hint'), 'data-k': 'words' })
  field.value = x.text
  field.addEventListener('input', () => field.value.trim() && live('text', { ...id, text: field.value }))
  const done = () => {
    const text = field.value.trim()
    if (!text) field.value = x.text
    else if (text !== x.text) run('text', { ...id, text })
  }
  field.addEventListener('change', done)
  // Invio va a capo; con Ctrl si finisce
  field.addEventListener('keydown', e => {
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) field.blur()
    else if (e.key === 'Escape') {
      field.value = x.text
      cancel()
      field.blur()
    } else return
    e.preventDefault()
    e.stopPropagation()
  })
  const place = (k, label) => slider(`words-${k}`, t(label), { ...limits('text', k), value: x[k], zero: 0.5, step: 0.01, live: v => put(x, { [k]: v }, true), done: v => put(x, { [k]: v }) })
  return [field, x.caption && hint(t('captions_all')), part(t('text_stays')), seg('stays', t('text_stays'), STAYS.map(v => [v * SECOND, seconds(v * SECOND)]), x.length, length => run('text', { ...id, length })),
    slider('stays-any', t('text_stays'), { from: 0.2, to: Math.max(20, x.length / SECOND), value: x.length / SECOND, zero: 3, step: 0.1, shown: v => seconds(v * SECOND), live: v => live('text', { ...id, length: v * SECOND }), done: v => run('text', { ...id, length: v * SECOND }) }),
    part(t('title_size')), seg('words-size', t('title_size'), SIZES.map(([v, k]) => [v, t(k)]), s.size, size => style({ size })), slider('words-any', t('title_size'), { from: 0.5, to: 2.5, value: s.size, zero: 1, step: 0.05, shown: v => `${number(v, 2)}×`, live: size => style({ size }, true), done: size => style({ size }) }),
    part(t('title_color')), colors('words-color', t('title_color'), hex(s.color), c => style({ color: rgb(c) }), { all: COLORS }), part(t('title_back')), seg('words-back', t('title_back'), [['NONE', t('title_back_none')], ['SHADOW', t('title_back_shadow')], ['BOX', t('title_back_box')]], s.back, back => style({ back })),
    part(t('title_align')), seg('words-align', t('title_align'), [['LEFT', t('title_left')], ['CENTER', t('title_center')], ['RIGHT', t('title_right')]], s.align, align => style({ align })), toggle('words-bold', t('title_bold'), null, s.bold, bold => style({ bold })),
    part(t('edit_place')), hint(t('edit_text_drag')), place('x', 'pair_x'), place('y', 'pair_y'), line('remove-text', 'Trash', t('text_remove'), null, () => run('remove-text', id)), x.caption && line('remove-captions', 'Trash', t('captions_remove'), null, () => run('remove-captions'))]
}

// ---------------------------------------------------------------- sull'immagine

const pen = document.createElement('canvas').getContext('2d')
/** Il riquadro di una scritta nel fotogramma largo [w] e alto [h], come la disegna il telefono. */
export function around(x, w, h) {
  const s = styleOf(x)
  const size = Math.min(w, h) * 0.075 * s.size
  pen.font = `${s.bold ? 'bold ' : ''}${size}px Roboto, system-ui, sans-serif`
  const most = w * 0.9
  let wide = 1
  let lines = 0
  for (const line of x.text.split('\n')) {
    const n = pen.measureText(line).width
    lines += Math.max(1, Math.ceil(n / most))
    wide = Math.max(wide, Math.min(n, most))
  }
  const [a, b] = [wide + size * 0.8, Math.min(h, lines * size * 1.17 + size * 0.8)]
  return { x: x.x * w - a / 2, y: x.y * h - b / 2, width: a, height: b }
}

let held = null
let trying = null
const settled = done => {
  bench.view.settle(done)
  return done
}
/** La scritta [x] va in [to], `{ x, y }` o uno dei due. */
function put(x, to, moving) {
  if (moving) return bench.view.attempt({ titles: { [x.id]: { x: x.x, y: x.y, ...to } } }) || live('text', { title: x.id, ...to })
  const p = project()
  bench.draft = { ...p, titles: p.titles.map(y => y.id === x.id ? { ...y, ...to } : y) }
  return settled(run('text', { title: x.id, ...to }))
}
export const wordsTouch = {
  /** La scritta scelta è nel punto [p], o lì accanto. */
  grabs(p) {
    const [w, h] = [bench.view.frame.clientWidth, bench.view.frame.clientHeight]
    const r = around(chosen(), w, h)
    return p[0] * w >= r.x - 8 && p[0] * w <= r.x + r.width + 8 && p[1] * h >= r.y - 8 && p[1] * h <= r.y + r.height + 8
  },
  down(p) { held = { x: chosen(), from: p } },
  move(q) {
    const { from, to } = limits('text', 'x')
    const near = v => Math.abs(v - 0.5) < 0.012 ? 0.5 : v
    trying = { x: near(clamp(held.x.x + q[0] - held.from[0], from, to)), y: near(clamp(held.x.y + q[1] - held.from[1], from, to)) }
    put(held.x, trying, true)
  },
  up(q, moved) {
    if (moved && trying) put(held.x, trying)
    held = null
  },
  cancel() {
    if (trying) cancel()
    bench.view.release()
    held = trying = null
  },
  over(w, h) {
    const x = chosen()
    if (!inside(x)) return []
    const r = { ...around({ ...x, ...trying }, w, h), rx: 4 }
    return [edged('rect', r, colorOf(x)), tag(x, r), trying?.x === 0.5 && draw('path', { d: `M${w / 2} 0v${h}`, class: 'guide' }), trying?.y === 0.5 && draw('path', { d: `M0 ${h / 2}h${w}`, class: 'guide' })]
  },
}
export const wordsSeen = () => { if (!held) trying = null }
/** Le scritte sotto il punto [p] dell'immagine, dalla più alta. */
export function wordsAt(titles, [x, y]) {
  const [w, h] = [bench.view.frame.clientWidth, bench.view.frame.clientHeight]
  return titles.filter(one => {
    const r = around(one, w, h)
    return x * w >= r.x && x * w <= r.x + r.width && y * h >= r.y && y * h <= r.y + r.height
  }).reverse()
}
