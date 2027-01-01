// «Effetti»: colori, immagine e stili, sul pezzo scelto, sul tratto segnato o su quello di un effetto. Un effetto è un passo solo, e mentre si muove un cursore si vede.
import { t, el } from '/base.js'
import { run, live } from './shell.js'
import { seg, part, hint, line, slider, colors, act } from './controls.js'
import { icon } from './icons.js'
import { KINDS, controls } from './adjust.js'
import { bench, project, applies, target, chosen, isPiece, timeIn } from './bench.js'
import { effectOver, paired, clamp, SECOND } from './montage.js'
import { PRESETS, PICTURE, STYLES, MOODS, GRADES, groupOf, moodName, kindName, gradeName } from './names.js'
import { thumb } from './thumbs.js'

const KEY = { color: '#00b140', tolerance: 0.4, softness: 0.2, spill: 0.6 }
const first = kind => ({ kind, amount: PICTURE.includes(kind) && kind !== 'BLUR' ? 0.5 : 1 })
// un'idea di come viene, sul fotogramma del pezzo: quello vero si vede nell'anteprima
const ALIKE = {
  GRAY: 'grayscale(1)', SEPIA: 'sepia(1)', BRIGHTER: 'brightness(1.4)', VIVID: 'saturate(1.7) contrast(1.08)', FILM: 'sepia(.35) contrast(1.15)', BLUR: 'blur(2px)', SHARPEN: 'contrast(1.25)', GLOW: 'brightness(1.25) saturate(1.2)',
  'mood:VIVID': 'saturate(1.6)', 'mood:WARM': 'sepia(.3) saturate(1.3)', 'mood:COLD': 'hue-rotate(15deg) saturate(.9)', 'mood:GOLDEN': 'sepia(.5) saturate(1.5)', 'mood:PASTEL': 'saturate(.7) brightness(1.2)', 'mood:FADED': 'contrast(.75) brightness(1.1)',
  'mood:VINTAGE': 'sepia(.5) contrast(.9)', 'mood:CINEMA': 'contrast(1.15) saturate(.85)', 'mood:DRAMA': 'contrast(1.5)', 'mood:NIGHT': 'brightness(.6) hue-rotate(20deg)', 'mood:SEPIA': 'sepia(1)', 'mood:MONO': 'grayscale(1)', 'mood:NOIR': 'grayscale(1) contrast(1.6)', 'mood:SILVER': 'grayscale(1) brightness(1.15)',
}

/** L'effetto [kind] sul tratto di adesso, o null. */
const now = kind => {
  const w = target()
  return effectOver(project(), w.over, w.from, w.to, kind)
}
const plain = ({ start, end, ...e }) => e
const values = effect => {
  const w = target()
  return { over: w.over, from: w.from, to: w.to, effect }
}
const put = effect => run('effect', values(plain(effect)))
const trying = effect => live('effect', values(plain(effect)))
async function add(effect) {
  bench.opened = effect.kind
  await run('add-effect', values(plain(effect)))
  // col nuovo il tratto può chiamarsi in un altro modo
  bench.draw()
}
const remove = kind => run('remove-effect', values(kind))

const withGrade = (a, strength) => {
  const e = now('GRADE') ?? { kind: 'GRADE', grade: [] }
  const all = e.grade ?? []
  const i = all.findIndex(x => x.kind === a.kind)
  const x = { ...a, ...((strength ?? all[i]?.strength ?? 1) !== 1 && { strength: strength ?? all[i]?.strength }) }
  return { ...e, grade: i < 0 ? [...all, x] : all.map((y, n) => n === i ? x : y) }
}
const bare = ({ strength, ...a }) => a

/** Un fotogramma vicino a quello che si guarda: gli stessi per un secondo, così non si chiedono di continuo. */
export const near = x => x.still ? 0 : clamp(Math.round(timeIn(x) / SECOND) * SECOND, x.start, x.end - 1)

/** Le prove, quattro per riga: `[nome, scritta, scelta, come, icona, azione]`. */
function tiles(k, label, all) {
  const x = chosen()
  const box = el('div', { class: 'samples', role: 'group', 'aria-label': label })
  for (const [name, text, on, alike, sign, go] of all) {
    const c = isPiece(x) && !sign && el('canvas', { 'aria-hidden': 'true' })
    if (c) {
      c.style.filter = ALIKE[alike] ?? ''
      thumb(c, x, near(x))
    }
    box.append(el('button', { type: 'button', 'aria-pressed': `${!!on}`, 'data-k': `${k}:${name}`, onclick: go }, el('span', { class: 'swatch' }, c || icon(sign ?? 'Effects')), text))
  }
  return box
}

export function effectsPanel() {
  const w = target()
  if (!w) return [hint(t('edit_choose_piece'))]
  const e = bench.opened && now(bench.opened)
  const group = bench.group ?? (e ? groupOf(e.kind) : 'colors')
  const open = (kind, make = () => first(kind)) => () => {
    bench.opened = kind
    return now(kind) ? bench.draw() : add(make())
  }
  const out = [hint(applies(w)), seg('fx-group', t('effects'), [['colors', t('fx_colors')], ['picture', t('fx_picture')], ['styles', t('fx_styles')]], group, g => {
    bench.group = g
    bench.opened = null
    bench.draw()
  })]
  const here = now('GRADE')?.grade ?? []
  if (group === 'colors') {
    out.push(tiles('fx', t('fx_colors'), [['COLOR', kindName('COLOR'), now('COLOR'), null, null, open('COLOR', () => ({ kind: 'COLOR', amount: 1, tuning: { brightness: 0, contrast: 0, saturation: 0, warmth: 0 } }))],
      ...PRESETS.map(k => [k, kindName(k), now(k), k, null, open(k)])]), part(t('filters')),
    tiles('mood', t('filters'), MOODS.map(m => [m, moodName(m), here.some(a => a.kind === 'filter' && a.mood === m), `mood:${m}`, null, () => {
      bench.grade = 'filter'
      add(withGrade({ kind: 'filter', mood: m }))
    }])), part(t('adjust')),
    tiles('grade', t('adjust'), GRADES.map(k => [k, t(k), here.some(a => a.kind === k), null, KINDS[k].icon, () => {
      bench.grade = k
      bench.opened = 'GRADE'
      if (here.some(a => a.kind === k)) bench.draw()
      else add(withGrade({ kind: k, ...structuredClone(KINDS[k].start) }))
    }])))
  } else if (group === 'picture') {
    out.push(tiles('fx', t('fx_picture'), PICTURE.map(k => [k, kindName(k), now(k), k, ALIKE[k] ? null : { VIGNETTE: 'Vignette', MOSAIC: 'Mosaic', GRAIN: 'Grain', SPLIT: 'Split' }[k], open(k)])))
    // un colore si toglie solo a una ripresa che ne ha un'altra sotto
    const x = chosen()
    if (x && paired(x) || now('KEY')) out.push(line('fx:KEY', 'Dropper', kindName('KEY'), t('fx_key_where'), open('KEY', () => ({ kind: 'KEY', amount: 1, key: KEY }))))
  } else out.push(tiles('style', t('fx_styles'), STYLES.map(s => [s, t(`trick_${s.toLowerCase()}`), now('STYLE')?.style === s, null, 'Effects', () => add({ kind: 'STYLE', amount: 1, size: 0.3, ...now('STYLE'), style: s })])))
  if (e && groupOf(e.kind) === group) out.push(...settings(e))
  return out.filter(Boolean)
}

/** I cursori dell'effetto aperto. */
function settings(e) {
  const move = (k, label, value, make, zero = 0, from = 0) => slider(`fx-${k}`, t(label), { from, to: 1, value, zero, step: 0.01, live: v => trying(make(v)), done: v => put(make(v)) })
  const off = (label, go) => line('fx-off', 'Trash', label, null, go)
  const head = text => el('div', { class: 'row apart' }, part(text))
  switch (e.kind) {
    case 'COLOR': {
      const u = { brightness: 0, contrast: 0, saturation: 0, warmth: 0, ...e.tuning }
      return [head(kindName('COLOR')), ...[['brightness', 'brightness'], ['contrast', 'contrast'], ['saturation', 'saturation'], ['warmth', 'warmth']].map(([k, label]) => move(k, label, u[k], v => ({ ...e, tuning: { ...u, [k]: v } }), 0, -1)), off(t('fx_remove'), () => remove('COLOR'))]
    }
    case 'KEY': {
      const k = { ...KEY, ...e.key }
      const set = (n, v) => ({ ...e, key: { ...k, [n]: v } })
      const on = bench.tool?.kind === 'dropper'
      return [head(kindName('KEY')), hint(t('fx_key_where')), colors('fx-key', t('fx_key'), k.color.toLowerCase(), c => put(set('color', c)), { all: [['#00b140', 'green'], ['#0047bb', 'blue'], ['#ffffff', 'color_white']], drop: act('fx-drop', 'Dropper', t('dropper'), () => dropper(c => put(set('color', c))), { on }) }),
        on && hint(t('edit_pick_color')), move('tolerance', 'fx_tolerance', k.tolerance, v => set('tolerance', v), 0.4), move('softness', 'fx_softness', k.softness, v => set('softness', v), 0.2), move('spill', 'fx_spill', k.spill, v => set('spill', v), 0.6), off(t('fx_remove'), () => remove('KEY'))]
    }
    case 'GRADE': {
      const all = e.grade ?? []
      const a = all.find(x => x.kind === bench.grade) ?? all.at(-1)
      if (!a) return []
      const change = (x, moving) => (moving ? trying : put)(withGrade(x))
      return [head(gradeName(a)), ...(a.kind === 'filter' ? [] : controls(bare(a), change, null)), move('strength', 'strength', a.strength ?? 1, v => withGrade(bare(a), v), 1), off(t('fx_remove'), () => {
        const rest = all.filter(x => x !== a)
        bench.grade = null
        return rest.length ? put({ ...e, grade: rest }) : remove('GRADE')
      })]
    }
    case 'STYLE': return [head(t(`trick_${e.style.toLowerCase()}`)), move('amount', 'amount', e.amount ?? 1, v => ({ ...e, amount: v }), 1), move('size', 'effect_size', e.size ?? 0.3, v => ({ ...e, size: v }), 0.3), off(t('fx_remove'), () => remove('STYLE'))]
  }
  return [head(kindName(e.kind)), move('amount', 'amount', e.amount ?? 1, v => ({ ...e, amount: v }), first(e.kind).amount), off(t('fx_remove'), () => remove(e.kind))]
}

/** Il prossimo clic sull'anteprima prende il suo colore. */
function dropper(use) {
  bench.tool = bench.tool?.kind === 'dropper' ? null : {
    kind: 'dropper', cursor: 'crosshair',
    down() {},
    up(at) {
      bench.tool = null
      if (at[0] >= 0 && at[0] <= 1 && at[1] >= 0 && at[1] <= 1) use(bench.view.color(at))
      else bench.draw()
    },
  }
  bench.draw()
}
