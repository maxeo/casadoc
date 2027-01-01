// La colonna a destra: quello che è scelto, da vicino.
import { $, t, el, icon, button, keys, size, day, tools } from './base.js'
import { here, inBin, fixed, hereName, way } from './files.js'
import { chosen, face, kindOf, open, how } from './list.js'
import { acts } from './actions.js'

let drawn = ''
export function detail() {
  const box = $('detail')
  if (!how.detail) return
  const all = chosen()
  // la stessa cosa di prima: l'anteprima non si ricarica
  const what = JSON.stringify([here.at, here.q, here.state, all.length ? all : here.items.length])
  if (what === drawn) return
  drawn = what
  box.setAttribute('aria-label', t('info'))
  box.replaceChildren(...(all.length === 1 ? one(all[0]) : all.length ? many(all) : [el('div', { class: 'pan' }, el('h2', {}, hereName()), el('p', { class: 'dim' }, t('items', here.items.length)), el('hr'), el('p', { class: 'dim' }, t('pick_one')))]))
}

function many(all) {
  return [el('div', { class: 'stack', 'aria-hidden': 'true' }, ...all.slice(0, 3).map(x => face(x))),
    el('div', { class: 'pan' }, el('h2', {}, t('chosen', all.length)), el('p', { class: 'dim' }, size(all.reduce((n, x) => n + x.size, 0))), acts.usable('download') && button(t('download'), acts.download, { sign: 'Save', kind: 'main' }),
      acts.usable('restore') && button(t('restore'), acts.restore, { sign: 'Restore', kind: 'main' }))]
}

function one(x) {
  const extra = inBin() || x.folder ? [] : tools.filter(y => y.fits(x))
  const [first, ...rest] = [...extra.map(y => button(y.label, () => y.open(x), { sign: y.icon, kind: 'main' })), !inBin() && button(t('open'), () => open(x), { sign: x.folder ? 'Open' : 'Eye', kind: extra.length ? '' : 'main' }), inBin() && button(t('restore'), acts.restore, { sign: 'Restore', kind: 'main' })].filter(Boolean)
  const path = inBin() ? x.from : here.q ? null : way().map(y => y.name).join(' / ')
  const facts = [[t('type'), kindOf(x)], !x.folder && [t('size'), size(x.size)], x.modified && [inBin() ? t('bin') : t('modified'), day(x.modified, true)], path && [t('path'), path]].filter(Boolean)
  const line = (name, sign, label, key) => acts.usable(name) && el('button', { type: 'button', class: 'line', onclick: () => acts[name]() }, icon(sign), el('span', { class: 'grow' }, label), key && el('kbd', { 'aria-hidden': 'true' }, keys(key)))
  const picture = face(x, true)
  picture.classList.add('big')
  return [picture, el('div', { class: 'pan' }, el('h2', {}, x.name), el('div', { class: 'two' }, first, !fixed(x) && acts.usable('download') && button(t('download'), acts.download, { sign: 'Save' })), ...rest,
    el('dl', {}, ...facts.flatMap(([a, b]) => [el('dt', {}, a), el('dd', {}, b)])), el('hr'),
    ...[line('rename', 'Edit', t('rename'), 'F2'), line('move', 'Move', t('move')), line('copyTo', 'Copy', t('copy_to')), line('trash', 'Trash', t('delete'), 'Delete')].filter(Boolean))]
}
