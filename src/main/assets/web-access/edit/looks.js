// «Filtri», con gli effetti, e «Scontorna» con quello che sta dietro al soggetto.
import { t, el, say } from '/base.js'
import { edit, run, live } from './shell.js'
import { seg, chips, hint, part, slider, colors, small, arrows, percent } from './controls.js'
import { desk, hand, project, layer, choose, ring } from './hand.js'
import { target, behind, behindKind, behindColor, softOf } from './model.js'
import { opacity } from './layers.js'

import { dropper } from './pens.js'
import { add } from './adding.js'

const MOODS = ['VIVID', 'WARM', 'COLD', 'GOLDEN', 'PASTEL', 'FADED', 'VINTAGE', 'CINEMA', 'DRAMA', 'NIGHT', 'SEPIA', 'MONO', 'NOIR', 'SILVER']
const TRICKS = ['GLOW', 'PIXELS', 'MOSAIC', 'SPLIT', 'DOTS', 'SKETCH', 'POSTER']
const moodName = m => t(m === 'SEPIA' ? 'tint_sepia' : `mood_${m.toLowerCase()}`)

let effects = null

export const filters = {
  enter() { effects = layer()?.adjust?.kind === 'style' },
  panel() {
    const kind = effects ? 'style' : 'filter'
    const mine = l => l?.adjust?.kind === kind
    const p = project()
    const now = mine(layer()) ? layer() : p.layers.filter(mine).at(-1)
    const all = effects ? TRICKS : MOODS
    const chosen = now && (effects ? now.adjust.style : now.adjust.mood)
    const make = x => effects ? { kind, style: x, amount: 1, size: 0.3 } : { kind, mood: x }
    const pick = x => {
      if (!x) return now && run('remove', { layers: [now.id] })
      // restano quanto si vede e la grandezza scelte
      return now ? run('swap-filter', { layer: now.id, adjustment: make(x) }) : run('add-adjustment', { adjustment: make(x) })
    }
    // le prove cambiano solo se cambia quello che c'è sotto
    const under = JSON.stringify(p.layers.slice(0, now ? p.layers.indexOf(now) : undefined))
    const box = el('div', { class: 'samples', role: 'radiogroup', 'aria-label': t(effects ? 'effects' : 'filters') })
    for (const x of [null, ...all]) {
      const name = x ? effects ? t(`trick_${x.toLowerCase()}`) : moodName(x) : t('filter_none')
      const on = (x ?? undefined) === (chosen ?? undefined)
      const img = trial({ kind, name: x, v: mark(under) })
      box.append(el('button', { type: 'button', role: 'radio', 'aria-checked': `${on}`, tabindex: on ? 0 : -1, 'data-k': `look:${x}`, onclick: () => on || pick(x) }, el('span', { class: 'swatch' }, img), name))
    }
    box.addEventListener('keydown', e => arrows(box, e))
    const a = now?.adjust
    const move = k => ({ step: 0.01, value: a[k], live: v => live('adjust', { layer: now.id, adjustment: { ...a, [k]: v } }), done: v => run('adjust', { layer: now.id, adjustment: { ...a, [k]: v } }) })
    return [seg('effects', t('filters'), [[false, t('filters')], [true, t('effects')]], effects, v => { effects = v; desk.draw() }), hint(t(effects ? 'effects_detail' : 'filters_detail')), box,
      ...(!now ? [] : effects ? [slider('style-amount', t('amount'), { ...move('amount'), zero: 1 }), slider('style-size', t('effect_size'), { ...move('size'), zero: 0.3 })] : [opacity(now, 'strength')])]
  },
}
// Le prove dei filtri: il telefono le disegna una per volta, e solo quando la foto che si guarda è già arrivata; quelle che non servono più non si chiedono.
const made = new Map()
let wanted = []
let making = false
function trial(what) {
  const box = el('canvas', { 'aria-hidden': 'true' })
  const k = JSON.stringify([edit.session.id, what])
  if (made.has(k)) paint(box, made.get(k))
  else {
    wanted.push({ k, what, box })
    // il pannello si sta ancora montando
    setTimeout(make)
  }
  return box
}
function paint(box, image) {
  if (!image) return
  box.width = image.width
  box.height = image.height
  box.getContext('2d').drawImage(image, 0, 0)
}
async function make() {
  if (making) return
  making = true
  try {
    while ((wanted = wanted.filter(w => w.box.isConnected)).length) {
      for (let n = 0; n < 30 && (edit.session.gesture || desk.sight.last?.revision < edit.state.revision); n++) await new Promise(done => setTimeout(done, 100))
      const w = wanted.shift()
      if (!w.box.isConnected) continue
      const b = await edit.session.blob('sample', w.what).catch(() => null)
      const image = b && await createImageBitmap(b).catch(() => null)
      if (!image) continue
      if (made.size > 80) made.clear()
      made.set(w.k, image)
      paint(w.box, image)
    }
  } finally {
    making = false
  }
}
// un numero corto che cambia se cambia quello che c'è sotto
const mark = text => { let n = 7; for (let i = 0; i < text.length; i++) n = n * 31 + text.charCodeAt(i) | 0; return (n >>> 0).toString(36) }

export const cutout = {
  panel() {
    // `cutout` dice se sul telefono c'è già quello che serve; se non lo dice si prova
    if (edit.state.cutout === false) return [hint(t('edit_cutout_missing'))]
    const p = project()
    const l = target(p, edit.state.selected)
    const cut = !!l?.mask
    const back = cut ? behind(p, l.id) : null
    const kind = behindKind(back)
    const soft = kind === 'blur' && softOf(p, l.id)
    const go = async (k, e) => {
      if (k === 'none') return run('backdrop-none', { layer: l.id })
      if (k === 'color') return run('backdrop-color', { layer: l.id, color: '#ffffff' })
      if (k === 'blur') return run('backdrop-blur', { layer: l.id })
      desk.draw()
      add(document.querySelector('[data-k="behind:photo"]') ?? e, 1, files => run('backdrop-photo', { layer: l.id, file: files[0] }))
    }
    return [hint(t(cut ? 'cutout_more' : 'cutout_tap')), cut && seg('keeping', t('cutout'), [[true, t('cutout_keep')], [false, t('cutout_remove')]], hand.keeping, v => { hand.keeping = v; desk.draw() }),
      el('div', { class: 'row wrap' }, !cut && small('middle', t('cutout_center'), () => l ? run('cutout-middle', { layer: l.id }) : say(t('choose_picture'), { bad: true }), { sign: 'Cutout' }), cut && small('correct', t('cutout_correct'), () => { choose(l.id); desk.take('mask') }, { sign: 'Brush' })),
      ...(cut ? [part(t('cutout_backdrop')), chips('behind', t('cutout_backdrop'), [['none', t('cutout_transparent')], ['color', t('color')], ['photo', t('cutout_photo'), null, false, true], ['blur', t('cutout_blurred')]], kind, go)] : []),
      kind === 'color' && colors('behind-color', t('color'), `#${(behindColor(back) ?? 'ffffff').padStart(6, '0')}`, color => run('backdrop-color', { layer: l.id, color }), { drop: dropper('behind-color', color => run('backdrop-color', { layer: l.id, color })) }),
      soft?.adjust && slider('soft', t('cutout_blur_amount'), { value: soft.adjust.radius, zero: 0.6, step: 0.01, shown: percent, live: radius => live('adjust', { layer: soft.id, adjustment: { kind: 'blur', radius } }), done: radius => run('adjust', { layer: soft.id, adjustment: { kind: 'blur', radius } }) })]
  },
  touch: {
    cursor: 'crosshair',
    // un clic sceglie la cosa che c'è lì; trascinando si sposta la vista
    down() {},
    move(at, e, screen) {
      if (this.last) desk.sight.pan(screen[0] - this.last[0], screen[1] - this.last[1])
      this.last = screen
    },
    up(at, moved) {
      this.last = null
      const p = project()
      if (moved || edit.state.cutout === false || at[0] < 0 || at[1] < 0 || at[0] >= p.width || at[1] >= p.height) return
      const l = target(p, edit.state.selected)
      if (!l) return say(t('choose_picture'), { bad: true })
      if (l.locked) return say(t('locked_detail'), { bad: true })
      hand.cut = at
      desk.sight.paint()
      run('cutout', { layer: l.id, at, keep: !l.mask || hand.keeping, radius: 14 / desk.sight.zoom }).finally(() => {
        hand.cut = null
        desk.sight.paint()
      })
    },
    cancel() { this.last = null },
  },
  over: sight => hand.cut ? ring(sight.out(hand.cut), 14) : [],
}
