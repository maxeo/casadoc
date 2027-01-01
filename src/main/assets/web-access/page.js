// La pagina di «Dal computer»: mette insieme i pezzi e ascolta i tasti.
import { $, my, t, el, keys, question, shut } from './base.js'
import { start } from './door.js'
import { go, here, news, up } from './files.js'
import { how, inList, openChosen, pickAll, pickNone, set, step, toggle, chosen } from './list.js'
import { acts, clipped, pasted, forgetClip } from './actions.js'
import { backed, unsaved } from './look.js'
import { busy, pickFiles } from './uploads.js'
import './screen.js'
import './edit/launch.js'

const writing = e => e.target.closest?.('input, textarea, select, [contenteditable]')
const inside = () => my.sign && !$('look').open && !$('ask').open && !$('site').hidden

const ALL = [
  ['↑ ↓ ← →', 'key_move'], ['Shift+↓', 'key_extend'], ['Space', 'key_toggle'], ['Ctrl+A', 'select_all'], ['Esc', 'clear'], ['Enter', 'open'], ['Alt+↑', 'up'], ['Ctrl+C', 'copy'], ['Ctrl+X', 'cut'], ['Ctrl+V', 'paste'], ['Ctrl+Z', 'undo'],
  ['F2', 'rename'], ['Delete', 'delete'], ['Ctrl+K', 'search'], ['U', 'upload', true], ['G', 'tiles', true], ['E', 'list', true], ['I', 'info', true], ['?', 'keys', true],
]
/** L'elenco dei tasti, dove quelli di una lettera sola si possono anche spegnere: danno fastidio a chi detta. */
function help() {
  const letters = el('input', { type: 'checkbox', checked: how.letters, onchange: () => set({ letters: letters.checked }) })
  question(t('keys'), [el('div', { class: 'keys' }, ...ALL.map(([key, name]) => el('div', { class: 'row' }, el('span', { class: 'grow' }, t(name)), el('kbd', {}, keys(key))))), el('label', { class: 'row' }, letters, t('letters'))], t('close'), undefined, { no: null })
}

const LETTERS = { u: pickFiles, g: () => set({ rows: false }), e: () => set({ rows: true }), i: () => set({ detail: !how.detail }), '?': help }

addEventListener('keydown', e => {
  if (!inside() || e.defaultPrevented || e.isComposing) return
  const ctrl = e.ctrlKey || e.metaKey
  const key = e.key.length === 1 ? e.key.toLowerCase() : e.key
  const done = work => {
    e.preventDefault()
    work()
  }
  if (ctrl && !e.altKey && key === 'k') return done(() => $('query').select())
  if (writing(e)) return key === 'Escape' && e.target.blur()
  if (e.altKey && key === 'ArrowUp') return done(up)
  // su un pulsante Invio e Spazio lo premono, e le frecce restano sue
  const free = inList() || !e.target.closest?.('button, a, [role=toolbar]')
  if (ctrl && !e.altKey) {
    if (key === 'a') return done(pickAll)
    if (key === 'z' && !e.shiftKey) return done(acts.undo)
  }
  if (e.altKey) return
  if (free && ['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(key) && !e.target.closest?.('.heads')) return step(e) && e.preventDefault()
  if (free && key === ' ') return done(toggle)
  if (ctrl) return
  if (free && key === 'Enter' && !e.target.closest?.('button')) return done(openChosen)
  if (key === 'Escape') return chosen().length ? pickNone() : forgetClip()
  if (key === 'F2') return done(acts.rename)
  if (key === 'Delete') return done(acts.trash)
  if (how.letters && Object.hasOwn(LETTERS, key)) done(LETTERS[key])
})
// i menu del browser copiano e incollano anche senza tasti
for (const [name, f] of [['copy', e => clipped(e, false)], ['cut', e => clipped(e, true)], ['paste', pasted]]) addEventListener(name, e => {
  // del testo scelto col mouse si copia il testo
  if (inside() && !writing(e) && (name === 'paste' || getSelection().isCollapsed)) f(e)
})

addEventListener('popstate', e => {
  if (!my.sign) return
  shut()
  if ($('ask').open) $('ask').close()
  if (backed()) return
  // chiudendo quello che si guardava si torna qui: la cartella è già questa
  const [at, q] = [e.state?.at ?? 'docs', e.state?.q ?? null]
  if (at !== here.at || q !== here.q) go(at, q, true)
})
addEventListener('beforeunload', e => {
  if (busy() || unsaved()) e.preventDefault()
})
addEventListener('pagehide', () => news.stop())
addEventListener('pageshow', e => e.persisted && news.start())
// una pagina nuova comincia senza quello che si guardava
if (history.state?.look) history.replaceState({ ...history.state, look: false }, '')

start()
