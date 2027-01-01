// La pagina che modifica le foto: gli strumenti a sinistra, la foto in mezzo, il pannello e i livelli a destra.
import { t, el, liked } from '/base.js'
import { edit, begin, run, locked } from './shell.js'
import { icon, button } from './icons.js'
import { swap, act, arrows, percent } from './controls.js'
import { Sight } from './sight.js'
import { desk, hand, project, layer, put } from './hand.js'
import { picked, removable } from './model.js'
import * as layers from './layers.js'
import * as adjust from './adjust.js'
import { filters, cutout } from './looks.js'
import { select, retouch, mask, erase, resize } from './brushes.js'
import { draw, text, dropping } from './pens.js'
import { move, crop, size, looker, nudge, applyCrop } from './place.js'
import { addPictures, dropped } from './adding.js'
import { over, saveAs } from './saving.js'

// ogni strumento: l'icona, il nome, il tasto, e chi lo fa: `panel()`, e se servono `touch`, `over(sight)`, `enter()`, `leave()`
const TOOLS = {
  layers: ['Layers', 'layers', 'L', { panel: layers.panel, touch: looker }], move: ['MoveLayer', 'move', 'V', move], filters: ['Filters', 'filters', 'F', filters], adjust: ['Colors', 'adjust', 'R', { panel: adjust.panel, touch: looker }],
  text: ['Words', 'text', 'T', text], draw: ['Pencil', 'draw', 'D', draw], cutout: ['Cutout', 'cutout', 'O', cutout], select: ['Select', 'select', 'S', select], retouch: ['Plaster', 'retouch', 'K', retouch],
  mask: ['Mask', 'mask', 'M', mask], crop: ['Crop', 'crop', 'C', crop], size: ['ImageSize', 'size', 'G', size],
}
const tool = () => TOOLS[hand.tool][3]

let rail
let panel
let list
let under
let holding = false
let late = false

function build(box) {
  desk.sight = new Sight({
    ask: what => edit.session.look(Object.fromEntries(Object.entries(what).filter(([, v]) => v))), quick: (x, y) => locked() || wheel(x, y),
    tool: () => locked() || desk.sight.plain ? null : hand.dropper ? dropping : tool().touch,
  })
  desk.sight.over = s => [...(tool().over?.(s) ?? [])]
  desk.sight.seen = () => marked()
  rail = el('nav', { class: 'rail scroll', role: 'radiogroup', 'aria-label': t('edit_tools') })
  rail.addEventListener('keydown', e => arrows(rail, e))
  panel = el('section', { class: 'panel' })
  list = el('div', { class: 'scroll lays', role: 'listbox', 'aria-label': t('layers'), 'aria-multiselectable': 'true' })
  under = el('div', { class: 'under-list' })
  const head = el('div', { class: 'head' }, el('h2', {}, t('layers')), act('add-photo', 'Gallery', t('add_photo'), e => addPictures(e.currentTarget)), act('add-empty', 'Add', t('add_empty'), () => run('add-empty', { over: edit.state.selected })),
    act('layer-more', 'More', t('menu'), e => layer() && layers.layerMenu(e.currentTarget, layer())))
  const inspector = el('aside', { class: 'inspector' }, panel, grip(), el('section', { 'aria-label': t('layers') }, head, list, under))
  layers.listen(list)
  box.replaceChildren(el('div', { class: 'photo' }, rail, desk.sight.box, inspector))
  box.addEventListener('pointerdown', e => { holding = e.target.type === 'range' })
  const release = () => setTimeout(() => {
    holding = false
    if (late) desk.draw()
  })
  addEventListener('pointerup', release)
  addEventListener('pointercancel', release)
  // un file lasciato sulla pagina non deve farla cambiare
  addEventListener('dragover', e => e.dataTransfer.types.includes('Files') && e.preventDefault())
  addEventListener('drop', e => {
    if (!e.dataTransfer.types.includes('Files')) return
    e.preventDefault()
    if (!locked()) dropped([...e.dataTransfer.files])
  })
}

/** Ridisegna i pannelli; mentre si tiene un cursore si aspetta che lo si lasci. */
desk.draw = () => {
  if (!edit.state) return
  late = holding
  if (late) return
  const l = layer()
  const off = locked()
  swap(rail, ...Object.entries(TOOLS).map(([k, [sign, name, key]]) => el('button', { type: 'button', role: 'radio', 'aria-checked': `${k === hand.tool}`, tabindex: k === hand.tool ? 0 : -1, 'data-k': `tool:${k}`, title: `${t(name)} (${key})`, onclick: () => desk.take(k) }, icon(sign), el('span', {}, t(name)), el('kbd', { 'aria-hidden': 'true' }, key))),
    el('hr'), el('button', { type: 'button', 'data-k': 'tool-add', onclick: e => addPictures(e.currentTarget) }, icon('Gallery'), el('span', {}, t('add_photo'))))
  const own = hand.tool === 'adjust' && adjust.editing() && adjust.heading()
  const [sign, name] = TOOLS[hand.tool]
  swap(panel, el('div', { class: 'head' }, icon(own ? own.icon : sign), el('h2', {}, own ? own.title : t(name)), ...(own ? own.acts : [])), el('div', { class: 'pan scroll', 'data-k': `panel:${hand.tool}` }, ...tool().panel().flat().filter(Boolean)))
  swap(list, ...layers.list())
  // l'intensità di una regolazione sta già fra i suoi cursori
  swap(under, l && layers.mixing(l, !!own))
  desk.sight.box.style.cursor = off ? 'grab' : hand.dropper ? 'crosshair' : tool().touch?.cursor ?? 'grab'
  desk.sight.paint()
}
desk.take = k => {
  if (!edit.state || !TOOLS[k]) return
  if (k !== hand.tool) {
    tool().leave?.()
    hand.dropper = null
    hand.tool = k
    tool().enter?.()
    marked()
  }
  desk.draw()
}

/** La riga fra il pannello e i livelli: si trascina, o si muove con le frecce. */
function grip() {
  const tall = () => liked.get('photo', {}).lay ?? 318
  const set = v => {
    const h = Math.round(Math.min(innerHeight * 0.65, Math.max(120, v)))
    liked.set('photo', { ...liked.get('photo', {}), lay: h })
    show(h)
  }
  const show = h => {
    b.parentNode?.style.setProperty('--lay', `${h}px`)
    b.setAttribute('aria-valuenow', h)
  }
  const b = el('div', { class: 'grip', role: 'separator', tabindex: 0, 'aria-orientation': 'horizontal', 'aria-label': t('edit_grip'), 'aria-valuemin': 120 })
  b.addEventListener('pointerdown', e => {
    b.setPointerCapture(e.pointerId)
    const from = tall() + e.clientY
    b.onpointermove = m => set(from - m.clientY)
    b.onpointerup = b.onpointercancel = () => { b.onpointermove = null }
  })
  b.addEventListener('keydown', e => {
    const by = { ArrowUp: 24, ArrowDown: -24 }[e.key]
    if (!by) return
    e.preventDefault()
    set(tall() + by)
  })
  if (liked.get('photo', {}).lay) queueMicrotask(() => show(tall()))
  return b
}

// ---------------------------------------------------------------- la zona scelta

let marks = ''
let asking = 0
/** Chiede al telefono il contorno della selezione, per la parte che si vede. */
function marked() {
  const s = project()?.selection
  const sight = desk.sight
  if (!s) {
    marks = ''
    return sight.mask(null)
  }
  const box = sight.area()
  // mentre si guardano i colori la foto deve restare com'è
  const dim = hand.tool === 'select'
  const key = JSON.stringify([edit.session.id, s, box, sight.width, sight.height, dim])
  if (key === marks) return
  marks = key
  clearTimeout(asking)
  asking = setTimeout(async () => {
    const all = box ?? [0, 0, sight.width, sight.height]
    const side = Math.round(Math.min(1600, Math.max(64, Math.max(all[2] - all[0], all[3] - all[1]) * sight.zoom)))
    const b = await edit.session.blob('selection', { box: box?.join(','), side })
    const image = b && await createImageBitmap(b).catch(() => null)
    if (key !== marks) return
    if (image) sight.mask(image, all, dim)
    // non è arrivata: alla prossima si richiede
    else marks = ''
  }, 80)
}

// ---------------------------------------------------------------- gli strumenti rapidi

let wheeling = null
/** Nove strumenti in cerchio intorno al mouse. */
function wheel(x, y) {
  wheeling?.()
  const items = [['Select', 'select', () => desk.take('select')], ['Plaster', 'quick_heal', () => { put(); hand.brush = 'HEAL'; desk.take('retouch') }], ['Dodge', 'brush_dodge', () => { put(); hand.brush = 'DODGE'; desk.take('retouch') }], ['Pencil', 'draw', () => desk.take('draw')], ['Words', 'text', () => desk.take('text')],
    ['Colors', 'adjust', () => desk.take('adjust')], ['Layers', 'layers', () => desk.take('layers')], ['Crop', 'crop', () => desk.take('crop')], ['Undo', 'undo_step', () => edit.state.undo && edit.session.step('undo')]]
  const name = el('span', {}, t('dot'))
  const box = el('div', { class: 'wheel', role: 'menu', 'aria-label': t('dot') }, name)
  const back = document.activeElement
  for (const [i, [sign, label, go]] of items.entries()) {
    const show = () => { name.textContent = t(label) }
    const b = el('button', { type: 'button', role: 'menuitem', 'aria-label': t(label), onclick: () => { close(); go() }, onpointerenter: show, onfocus: show }, icon(sign))
    b.style.left = `${132 + 98 * Math.sin(i / items.length * Math.PI * 2)}px`
    b.style.top = `${132 - 98 * Math.cos(i / items.length * Math.PI * 2)}px`
    box.append(b)
  }
  const away = e => box.contains(e.target) || close()
  const close = wheeling = () => {
    wheeling = null
    removeEventListener('pointerdown', away, true)
    const mine = box.contains(document.activeElement)
    box.remove()
    if (mine) back?.focus?.({ preventScroll: true })
  }
  box.addEventListener('keydown', e => {
    const all = [...box.querySelectorAll('button')]
    const by = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key]
    if (by) all[(all.indexOf(document.activeElement) + by + all.length) % all.length].focus()
    else if (e.key === 'Escape' || e.key === 'Tab') close()
    else return
    e.preventDefault()
    e.stopPropagation()
  })
  box.style.left = `${Math.min(innerWidth - 136, Math.max(136, x))}px`
  box.style.top = `${Math.min(innerHeight - 136, Math.max(136, y))}px`
  document.body.append(box)
  box.querySelector('button').focus()
  addEventListener('pointerdown', away, true)
}

// ---------------------------------------------------------------- barra, tasti

const before = on => {
  if (!desk.sight) return
  desk.sight.before(on)
  document.querySelector('[data-k=before]')?.setAttribute('aria-pressed', `${on}`)
}
addEventListener('pointerup', () => pressed && (pressed = false, before(false)))
addEventListener('pointercancel', () => pressed && (pressed = false, before(false)))
let pressed = false
function beforeButton(off) {
  // col mouse si tiene premuto; con la tastiera una volta lo mostra e una lo toglie
  const b = button(t('before'), e => e.detail || before(!desk.sight.plain), { sign: 'Two', key: 'P', on: desk.sight?.plain ?? false, off, name: 'before', kind: 'mid' })
  b.addEventListener('pointerdown', () => { pressed = true; before(true) })
  return b
}

const onStage = e => e.target === desk.sight?.box
const arrow = (x, y) => e => {
  if (!onStage(e)) return false
  const pace = e.shiftKey ? 10 : 1
  if (!locked() && ['move', 'text', 'draw'].includes(hand.tool) && nudge(x * pace, y * pace) !== false) return
  desk.sight.pan(-x * 40, -y * 40)
}
const trash = () => {
  const p = project()
  const ids = picked(p, desk.picked)
  if (hand.tool === 'select' && p.selection) return erase(false)
  if (ids.length > 1) {
    if (!removable(p, ids)) return
    desk.picked.clear()
    return run('remove', { layers: ids })
  }
  if (layer()) layers.remove(layer())
}
const named = (key, name, run, more) => ({ key, get name() { return t(name) }, run, ...more })

begin({
  kind: 'photo', build,
  draw(s) {
    const p = s.project
    if (desk.sight.width !== p.width || desk.sight.height !== p.height) put()
    desk.sight.size(p.width, p.height)
    desk.draw()
    marked()
  },
  picture: (about, bytes) => desk.sight.show(about, bytes),
  lock(on) {
    for (const x of [rail, ...document.querySelectorAll('.inspector > section')]) x.inert = on
    document.querySelector('.photo').classList.toggle('locked', on)
    desk.draw()
  },
  bar: off => [beforeButton(off && !edit.session.id)],
  more: off => [{ sign: 'Save', label: t('save_as'), key: 'Ctrl+Shift+S', off, act: saveAs }, { sign: 'Gallery', label: t('add_photo'), off, act: () => addPictures(document.querySelector('[data-k=add-photo]')) },
    { sign: 'Down', label: t('merge_all'), off: off || project().layers.length < 2, act: () => run('merge-all') }],
  under: s => s.changed ? t('edit_draft') : [t('size_of', s.project.width, s.project.height), s.format].filter(Boolean).join(' · '),
  foot: s => [el('span', { class: 'num' }, t('size_of', s.project.width, s.project.height)), el('span', { class: 'num' }, `${t('layers')}: ${s.project.layers.length}`)],
  save: over, saveAs, drop: () => desk.sight?.drop(),
  escape() {
    if (wheeling) wheeling()
    else if (hand.dropper) {
      hand.dropper = null
      desk.draw()
    } else if (hand.tool === 'crop' && crop.back()) return true
    else if (hand.tool !== 'layers') desk.take('layers')
    else return false
    return true
  },
  keys: [
    ...Object.entries(TOOLS).map(([k, [, name, key]]) => named(key, name, () => desk.take(k))),
    named('P', 'before', () => before(true), { up: () => before(false), free: true }), named(['Ctrl++', 'Ctrl+=', 'Ctrl+Shift++'], 'zoom_in', () => desk.sight.by(1.25), { free: true }), named('Ctrl+-', 'zoom_out', () => desk.sight.by(0.8), { free: true }),
    named(['0', 'Ctrl+0'], 'fit', () => desk.sight.whole(), { free: true }), { key: '1', get name() { return percent(1) }, run: () => desk.sight.to(1), free: true },
    named('Space', 'edit_pan', () => { desk.sight.space = true; desk.sight.box.classList.add('grab') }, { up: () => { desk.sight.space = false; desk.sight.box.classList.remove('grab') }, free: true }),
    named(',', 'edit_smaller', () => resize(-0.05)), named('.', 'edit_larger', () => resize(0.05)), named('X', 'mask_invert', () => hand.tool === 'mask' && (hand.reveal = !hand.reveal, desk.draw())),
    named('Ctrl+J', 'duplicate', () => layer() && layers.duplicate(layer())), named('Delete', 'delete', trash), named('Ctrl+A', 'select_all_points', () => run('select-all')), named('Ctrl+D', 'select_none', () => project().selection && run('select-none')),
    { key: 'Enter', run: () => hand.tool === 'crop' ? void applyCrop() : false },
    ...[['ArrowLeft', -1, 0], ['ArrowRight', 1, 0], ['ArrowUp', 0, -1], ['ArrowDown', 0, 1]].map(([key, x, y]) => ({ key: [key, `Shift+${key}`], run: arrow(x, y), free: true })),
  ],
})
