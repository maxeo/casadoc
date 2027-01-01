// I livelli: l'elenco in basso a destra, sempre in vista, il menu di ognuno, e il pannello «Livelli».
import { $, t, el, menu, question, say, query } from '/base.js'
import { icon } from './icons.js'
import { edit, run, live, locked, limits } from './shell.js'
import { hint, part, line, small, act, slider } from './controls.js'
import { desk, project, layer, named, choose } from './hand.js'
import { find, every, siblings, groupsOf, picked, removable, joins, inside, opacityOf, blendOf } from './model.js'
import { KINDS, kindOf } from './adjust.js'

export const BLENDS = ['NORMAL', 'MULTIPLY', 'SCREEN', 'OVERLAY', 'SOFT_LIGHT', 'LIGHTEN', 'DARKEN', 'DIFFERENCE', 'COLOR', 'LUMINOSITY']
export const blendName = b => t(BLENDS.includes(b) ? `blend_${b.toLowerCase()}` : 'blend_other')
const TAGS = [['#e5534b', 'red'], ['#f0883e', 'color_orange'], ['#e3b341', 'color_yellow'], ['#57ab5a', 'green'], ['#539bf5', 'blue'], ['#986ee2', 'color_purple'], ['#909dab', 'color_gray'], ['#4cc3a5'], ['#5c6bc0'], ['#d6409f'], ['#f062b8']]

// ---------------------------------------------------------------- l'elenco

const thumbs = new Map()
/** Che cosa c'è in un livello, in piccolo: si richiede solo se i suoi punti sono cambiati. */
function thumb(l) {
  if (l.group) return el('span', { class: 'th adj' }, icon('Folder'))
  if (l.adjust) return el('span', { class: 'th adj' }, icon(KINDS[kindOf(l.adjust)]?.icon ?? 'Adjustment'))
  const now = l.picture.pixels.name
  let x = thumbs.get(l.id)
  if (x?.now !== now || x.from !== edit.session.id) {
    const img = el('img', { alt: '', draggable: 'false', src: query('/api/edit/picture', { id: edit.session.id, layer: l.id, v: now }) })
    img.addEventListener('error', () => img.remove())
    thumbs.set(l.id, x = { now, from: edit.session.id, e: el('span', { class: 'th' }, img) })
  }
  return x.e
}

function rowOf(l, depth) {
  const many = desk.picked.size > 1
  const on = many ? desk.picked.has(l.id) : l.id === edit.state.selected
  const what = [l.group && t('group'), l.adjust && t('adjustment'), l.clipped && t('clipped'), blendOf(l) !== 'NORMAL' && blendName(l.blend), l.mask && t('masked'), l.locked && t('locked')].filter(Boolean).join(' · ')
  const open = desk.opened.has(l.id)
  const off = locked()
  const e = el('div', { class: `lay ${l.hidden ? 'off' : ''}`, role: 'option', tabindex: on ? 0 : -1, 'aria-selected': `${on}`, 'data-k': `lay:${l.id}`, draggable: off ? null : 'true', 'aria-level': depth + 1, 'aria-expanded': l.group ? `${open}` : null },
    act(`eye:${l.id}`, l.hidden ? 'Hidden' : 'Eye', t(l.hidden ? 'show_named' : 'hide_named', named(l)), () => run('show', { layers: [l.id], on: !!l.hidden }), { off }),
    l.group && act(`open:${l.id}`, open ? 'Down' : 'Right', t(open ? 'close_group' : 'open_group', named(l)), () => unfold(l.id, !open)),
    l.clipped && icon('Clipped', 'tiny'), thumb(l), el('span', { class: 'grow' }, el('span', { class: 'cut', title: named(l) }, named(l)), what && el('small', { class: 'cut' }, what)), l.locked && icon('Lock', 'tiny'),
    act(`menu:${l.id}`, 'More', t('layer_menu', named(l)), x => layerMenu(x.currentTarget, l), { off }))
  e.style.setProperty('--tag', TAGS[(l.tag ?? 0) - 1]?.[0] ?? 'transparent')
  e.style.setProperty('--deep', Math.min(depth, 4))
  e.id = l.id
  return e
}
const unfold = (id, on) => {
  on ? desk.opened.add(id) : desk.opened.delete(id)
  desk.draw()
}

export function list() {
  const rows = []
  const add = (all, depth) => { for (const l of [...all].reverse()) { rows.push(rowOf(l, depth)); if (l.group && desk.opened.has(l.id)) add(inside(l), depth + 1) } }
  add(project().layers, 0)
  // senza niente di scelto ci si arriva comunque con Tab
  if (!rows.some(r => r.tabIndex === 0) && rows[0]) rows[0].tabIndex = 0
  return rows
}

/** Ascolta l'elenco [box], una volta per tutte. */
export function listen(box) {
  const rowAt = e => e.target.closest?.('.lay')
  const ids = () => [...box.querySelectorAll('.lay')].map(r => r.id)
  const pick = (id, e) => {
    const all = desk.picked
    if (e.ctrlKey || e.metaKey || e.shiftKey) {
      if (!all.size && edit.state.selected) all.add(edit.state.selected)
      if (e.shiftKey) {
        const order = ids()
        const [a, b] = [order.indexOf(edit.state.selected), order.indexOf(id)].sort((x, y) => x - y)
        for (const x of order.slice(Math.max(0, a), b + 1)) all.add(x)
      } else all.has(id) ? all.delete(id) : all.add(id)
      if (all.size > 1) return desk.take('layers')
      return desk.draw()
    }
    const many = all.size > 1
    all.clear()
    if (id === edit.state.selected) return many && desk.draw()
    choose(id)
  }
  box.addEventListener('click', e => {
    const r = rowAt(e)
    if (!r || e.target.closest('button') || locked()) return
    pick(r.id, e)
    document.getElementById(r.id)?.focus()
  })
  box.addEventListener('dblclick', e => {
    const r = rowAt(e)
    if (r && !e.target.closest('button') && !locked()) rename(find(project(), r.id))
  })
  box.addEventListener('contextmenu', e => {
    const r = rowAt(e)
    if (!r) return
    e.preventDefault()
    if (locked()) return
    choose(r.id)
    layerMenu({ x: e.clientX, y: e.clientY }, find(project(), r.id))
  })
  box.addEventListener('keydown', e => {
    const r = rowAt(e)
    if (!r || e.target !== r) return
    const order = ids()
    const i = order.indexOf(r.id)
    const l = find(project(), r.id)
    const to = { ArrowDown: i + 1, ArrowUp: i - 1, Home: 0, End: order.length - 1 }[e.key]
    if (to != null && e.altKey && !locked()) move(l, e.key === 'ArrowUp' ? 1 : -1)
    else if (to != null) {
      const id = order[Math.min(order.length - 1, Math.max(0, to))]
      if (!locked()) pick(id, e.shiftKey ? e : {})
      document.getElementById(id)?.focus()
    } else if (l.group && (e.key === 'ArrowRight' || e.key === 'ArrowLeft')) unfold(l.id, e.key === 'ArrowRight')
    else if (locked()) return
    else if (e.key === 'F2') rename(l)
    else if (e.key === ' ') pick(l.id, { ctrlKey: true })
    else if (e.key === 'ContextMenu' || e.key === 'F10' && e.shiftKey) layerMenu(r, l)
    else return
    e.preventDefault()
    e.stopPropagation()
  })
  // trascinandolo si cambia il suo posto: sopra a quello su cui si lascia, o in cima a un gruppo
  let from = null
  box.addEventListener('dragstart', e => {
    from = rowAt(e)?.id ?? null
    e.dataTransfer.setData('text/plain', '')
    e.dataTransfer.effectAllowed = 'move'
  })
  box.addEventListener('dragover', e => {
    const r = rowAt(e)
    if (!from || !r) return
    e.preventDefault()
    for (const x of box.querySelectorAll('.into')) x.classList.remove('into')
    r.classList.add('into')
  })
  const end = () => {
    from = null
    for (const x of box.querySelectorAll('.into')) x.classList.remove('into')
  }
  box.addEventListener('dragend', end)
  box.addEventListener('drop', e => {
    e.preventDefault()
    const to = rowAt(e)?.id
    const id = from
    end()
    if (!to || !id || to === id || locked()) return
    const p = project()
    const near = siblings(p, id)
    const [a, b] = [near.findIndex(l => l.id === id), near.findIndex(l => l.id === to)]
    if (b >= 0 && !(near[b].group && desk.opened.has(to))) return run('shift', { layer: id, by: b - a })
    const g = b >= 0 ? to : groupsOf(p, to).at(-1)?.id
    if (g && !groupsOf(p, g).some(x => x.id === id)) return run('into', { layer: id, group: g })
    if (!g) return run('out', { layer: id })
  })
}

// ---------------------------------------------------------------- che cosa si fa con un livello

const move = (l, by) => run('shift', { layer: l.id, by })
export const duplicate = l => run('duplicate', { layers: [l.id] })
export function remove(l) {
  if (!removable(project(), [l.id])) return
  const near = siblings(project(), l.id)
  const below = near[near.findIndex(x => x.id === l.id) - 1] ?? near.find(x => x.id !== l.id)
  // poi si sceglie quello sotto, che scegliere non è un passo
  return edit.session.all([edit.session.order('remove', { layers: [l.id] }), ...(below ? [edit.session.order('select', { layer: below.id })] : [])])
}

export async function rename(l) {
  const field = el('input', { class: 'txt', maxlength: limits('rename', 'name').most, 'aria-label': t('layer_name'), value: l.name })
  queueMicrotask(() => field.select())
  if (await question(t('rename'), [field], t('rename')) && field.value.trim()) run('rename', { layer: l.id, name: field.value.trim() })
}

async function tag(ids) {
  const now = new Set(ids.map(id => find(project(), id)?.tag ?? 0))
  const box = el('div', { class: 'sws', role: 'radiogroup', 'aria-label': t('tag') })
  for (let n = 0; n <= limits('tag', 'tag').to; n++) {
    const name = n ? t(TAGS[n - 1][1]) : t('color_none')
    const b = el('button', { type: 'button', role: 'radio', class: n ? null : 'none', title: name, 'aria-label': name, 'aria-checked': `${now.size === 1 && now.has(n)}`, onclick: () => {
      $('ask').close()
      run('tag', { layers: ids, tag: n })
    } })
    if (n) b.style.setProperty('--c', TAGS[n - 1][0])
    box.append(b)
  }
  box.addEventListener('keydown', e => e.key.startsWith('Arrow') && (e.preventDefault(), box.children[([...box.children].indexOf(document.activeElement) + (/Right|Down/.test(e.key) ? 1 : -1) + box.children.length) % box.children.length].focus()))
  await question(t('tag'), [box], t('close'), undefined, { no: null })
}

export function layerMenu(from, l) {
  const p = project()
  const near = siblings(p, l.id)
  const i = near.findIndex(x => x.id === l.id)
  const last = near.length - 1
  const go = (sign, label, name, values, more) => ({ sign, label: t(label), act: () => run(name, { layer: l.id, ...values }), ...more })
  menu(from, [
    { sign: 'Edit', label: t('rename'), key: 'F2', act: () => rename(l) }, { sign: 'Words', label: t('tag'), act: () => tag([l.id]) }, { sign: 'Copy', label: t('duplicate'), key: 'Ctrl+J', act: () => duplicate(l) },
    go(l.locked ? 'Unlock' : 'Lock', l.locked ? 'unlock' : 'lock', 'lock', { on: !l.locked }), null,
    go('Up', 'up', 'shift', { by: 1 }, { off: i === last, key: 'Alt+↑' }), go('Down', 'down', 'shift', { by: -1 }, { off: !i, key: 'Alt+↓' }), go('Up', 'top', 'shift', { by: near.length }, { off: i === last }), go('Down', 'bottom', 'shift', { by: -near.length }, { off: !i }), null,
    l.clipped ? go('Right', 'unclip', 'clip', { on: false }) : go('Right', 'clip', 'clip', { on: true }, { off: !i }), joins(p, l.id) && go('Down', 'merge_down', 'merge-down'), l.group && go('Down', 'merge_group', 'merge-group'), l.group && go('Folder', 'ungroup', 'ungroup'),
    ...near.map((g, n) => [g, Math.abs(n - i)]).filter(([g]) => g.group && g.id !== l.id).sort((a, b) => a[1] - b[1]).slice(0, 3).map(([g]) => ({ sign: 'Folder', label: t('into_group', named(g)), act: () => run('into', { layer: l.id, group: g.id }) })),
    groupsOf(p, l.id).length > 0 && go('Folder', 'out_of_group', 'out'), null,
    { sign: 'Trash', label: t('delete'), key: 'Delete', bad: true, off: !removable(p, [l.id]), act: () => remove(l) },
  ].filter(x => x !== false))
}

export const blendMenu = (from, l) => menu(from, BLENDS.map(b => ({ label: blendName(b), small: t(`blend_${b.toLowerCase()}_detail`), on: blendOf(l) === b, act: () => run('blend', { layer: l.id, blend: b }) })))

export const opacity = (l, label = 'opacity') => slider('opacity', t(label), { ...limits('opacity', 'value'), zero: 1, value: opacityOf(l), step: 0.01, live: value => live('opacity', { layer: l.id, value }), done: value => run('opacity', { layer: l.id, value }) })

/** Sotto l'elenco: quanto si vede il livello scelto, e come si fonde. */
export const mixing = (l, bare) => el('div', { class: 'laybox' }, !bare && opacity(l), !l.group?.through && el('button', { type: 'button', class: 'line', 'data-k': 'blend', onclick: e => blendMenu(e.currentTarget, l) }, el('span', { class: 'grow' }, t('blend_now', blendName(blendOf(l)))), icon('Down')))

// ---------------------------------------------------------------- il pannello

const together = ids => {
  const near = siblings(project(), ids[0])
  const at = ids.map(id => near.findIndex(l => l.id === id))
  if (at.includes(-1) || near[at[0]].clipped) return null
  const all = near.slice(at[0], at.at(-1) + 1)
  return all.every(l => ids.includes(l.id) || l.clipped) ? all : null
}

function many(ids) {
  const p = project()
  const all = ids.map(id => find(p, id))
  const step = (name, values) => () => {
    desk.picked.clear()
    return run(name, { layers: ids, ...values })
  }
  const seen = all.some(l => !l.hidden)
  const near = (name, ok, why) => () => {
    const x = together(ids)
    if (!x || !ok(x)) return say(t(x ? why : 'not_together'), { bad: true })
    step(name)()
  }
  return [part(t('chosen', ids.length)), el('div', { class: 'chips' }, small('many-show', t(seen ? 'hide' : 'show'), step('show', { on: !seen })), small('many-copy', t('duplicate'), step('duplicate')), small('many-group', t('make_group'), near('group', () => true)),
    small('many-merge', t('merge_picked'), near('merge', x => x.every(l => !l.hidden) && !x[0].adjust, 'not_merged')), small('many-tag', t('color'), () => tag(ids)), small('many-delete', t('delete'), step('remove'), { kind: 'bad', off: !removable(p, ids) }),
    small('many-none', t('clear'), () => { desk.picked.clear(); desk.draw() }))]
}

export function panel() {
  const p = project()
  const l = layer()
  // quelli scelti che nel frattempo non ci sono più
  const ids = picked(p, desk.picked)
  const all = every(p.layers)
  return [hint(t('layers_detail')), all.length > 1 && hint(t('edit_pick_more')),
    ...(ids.length > 1 ? many(ids) : l ? [part(named(l)), opacity(l), mixing(l, true), line('layer-use', l.adjust ? 'Colors' : 'MoveLayer', t(l.adjust ? 'change_values' : 'move'), null, () => desk.take(l.adjust ? 'adjust' : 'move'))] : []),
    all.length > 1 && el('hr'), all.length > 1 && line('merge-all', 'Merge', t('merge_all'), null, () => run('merge-all'))]
}
