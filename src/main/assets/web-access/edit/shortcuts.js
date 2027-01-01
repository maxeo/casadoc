// I tasti rapidi di un editor. Quelli di una lettera sola si possono spegnere, e valgono insieme a quelli della pagina dei file: danno fastidio a chi detta.
import { $, t, el, keys, question, liked } from '/base.js'

const letters = () => liked.get('look', {}).letters !== false
const writing = e => e.target.closest?.('textarea, select, [contenteditable], input:not([type=range], [type=checkbox])')
const named = e => {
  const key = e.key === ' ' ? 'Space' : e.key.length === 1 ? e.key.toUpperCase() : e.key
  return [(e.ctrlKey || e.metaKey) && 'Ctrl', e.altKey && 'Alt', e.shiftKey && (e.key.length > 1 || e.key === ' ' || e.ctrlKey || e.metaKey) && 'Shift', key].filter(Boolean).join('+')
}

/**
 * [all] sono i tasti, `{ key, name, run, up, free }`: [key] come `Ctrl+Z`, o più d'uno; [name] per l'elenco (senza, non c'è); [up] quando si lascia, per quelli da tenere
 * premuti; [free]: vale anche quando i comandi sono spenti. [open] dice se adesso si possono usare, [locked] se i comandi sono spenti.
 */
export function shortcuts(all, { open, locked }) {
  const by = new Map(all.flatMap(x => [x.key].flat().map(k => [k, x])))
  let held = null
  // sul pulsante ci si è arrivati con Tab o con le frecce, e non facendoci clic: solo allora la Spazio è sua
  let walked = false
  let taken = false
  addEventListener('pointerdown', () => { walked = false }, true)
  const plain = k => !/Ctrl|Alt/.test(k) && k.split('+').at(-1).length === 1
  addEventListener('keydown', e => {
    if (e.key === 'Tab' || e.key.startsWith('Arrow')) walked = true
    if (e.defaultPrevented || e.isComposing || !open() || writing(e)) return
    const key = named(e)
    const x = by.get(key)
    if (!x || plain(key) && !letters()) return
    // su un pulsante Invio e Spazio lo premono; a un cursore non servono
    if ((key === 'Enter' || key === 'Space' && walked) && e.target.closest?.('button, a, input:not([type=range]), [role=option]')) return
    if (held === x) return e.preventDefault()
    if (locked() && !x.free) return
    if (x.run(e) === false) return
    e.preventDefault()
    taken = key === 'Space'
    if (x.up) held = x
  })
  const leave = () => {
    held?.up()
    held = null
  }
  addEventListener('keyup', e => {
    // c'è chi preme il pulsante quando si lascia
    if (taken && e.key === ' ') e.preventDefault()
    if (e.key === ' ') taken = false
    // il tasto si lascia anche dopo il suo Maiusc: basta la lettera
    if (held && [held.key].flat().some(k => k.split('+').at(-1) === (e.key === ' ' ? 'Space' : e.key.length === 1 ? e.key.toUpperCase() : e.key))) leave()
  })
  addEventListener('blur', leave)
  return () => help(all)
}

function help(all) {
  const on = el('input', { type: 'checkbox', onchange: () => liked.set('look', { ...liked.get('look', {}), letters: on.checked }) })
  on.checked = letters()
  return question(t('keys'), [el('div', { class: 'keys' }, ...all.filter(x => x.name).map(x => el('div', { class: 'row' }, el('span', { class: 'grow' }, x.name), el('kbd', {}, keys([x.key].flat()[0]))))), el('label', { class: 'row' }, on, t('letters'))], t('close'), undefined, { no: null })
}
export const asking = () => $('ask').open
