// Che cosa si ha in mano nell'editor di foto: lo strumento e le sue misure, come in PhotoHand.kt. I valori di partenza sono quelli dell'app.
import { say, t } from '/base.js'
import { edit, run } from './shell.js'
import { find, shownIn } from './model.js'
import { draw } from './sight.js'

export const hand = {
  tool: 'layers',
  picking: 'RECTANGLE', joining: 'NEW', tolerance: 0.35, everywhere: false, edge: 10,
  brush: 'HEAL', size: 0.4, hardness: 0.6, strength: 0.5, reveal: false, keeping: true,
  /** Per clonare: il punto da cui copiare, e poi di quanto è lontano da dove si dipinge. */
  source: null, apart: null,
  /** La zona segnata per la toppa, che aspetta di essere trascinata. */
  patch: null,
  pen: 'BRUSH', ink: '#ff3b30', fill: null, width: 0.3, fineness: 0.12, softness: 0.7, density: 1,
  /** Il prossimo clic sulla foto prende il suo colore, e lo dà a questa. */
  dropper: null,
  // l'ultimo posto del mouse sulla foto, sullo schermo
  at: null,
}
/** Il raggio del pennello, e quello della penna, in punti dello schermo. */
export const reach = () => 3 + hand.size ** 2 * 95
export const nib = () => hand.pen === 'PENCIL' ? 0.5 + hand.fineness * 6 : 2 + hand.width ** 2 * 70

export const put = () => Object.assign(hand, { dropper: null, patch: null, source: null, apart: null })

/** La pagina: la riempie photo.js. [draw] ridisegna i pannelli, [take] cambia strumento. */
export const desk = { sight: null, picked: new Set(), opened: new Set(), draw() {}, take() {} }

export const project = () => edit.state.project
export const layer = () => find(project(), edit.state.selected)
export const named = l => l.name || t('unnamed')

/** Sceglie un livello: si vede subito, e il telefono lo ricorda. */
export function choose(id) {
  if (!id || id === edit.state.selected) return
  edit.state.selected = id
  desk.draw()
  return run('select', { layer: id })
}

/** Il livello scelto, se ci si può lavorare; se no dice perché. Con [picture] deve avere un'immagine. */
export function usable({ picture, mask } = {}) {
  const l = layer()
  const why = !l || picture && !l.picture ? 'choose_picture' : l.locked ? 'locked_detail' : (picture || mask) && !shownIn(project(), l.id) ? 'hidden_detail' : null
  if (!why) return l
  say(t(why), { bad: true })
  return null
}

// ---------------------------------------------------------------- segni sopra la foto

/** Una linea bianca e nera, che si vede su tutto; i punti sono dello schermo. */
export const dashed = d => [draw('path', { d, class: 'ants-back' }), draw('path', { d, class: 'ants' })]
export const pathOf = (points, closed) => points.map(([x, y], i) => `${i ? 'L' : 'M'}${x.toFixed(1)} ${y.toFixed(1)}`).join('') + (closed ? 'Z' : '')
export const ring = ([cx, cy], r) => [draw('circle', { cx, cy, r, class: 'ring-back' }), draw('circle', { cx, cy, r, class: 'ring' })]
/** Una pennellata che il telefono non ha ancora fatto vedere. */
export function trail(points, radius, { color = 'var(--main)', opacity = 0.45 } = {}) {
  return sight => {
    const all = points.map(sight.out)
    if (all.length === 1) return draw('circle', { cx: all[0][0], cy: all[0][1], r: radius * sight.zoom, fill: color, opacity })
    return draw('path', { d: pathOf(all), fill: 'none', stroke: color, 'stroke-width': radius * 2 * sight.zoom, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', opacity })
  }
}
/** Lascia [drawn] sulla foto finché non arriva l'immagine fatta da [done], che dà lo stato nuovo. */
export function ghost(drawn, done) {
  const g = { draw: drawn, until: Infinity }
  desk.sight.ghosts.push(g)
  desk.sight.paint()
  const gone = () => {
    desk.sight.ghosts = desk.sight.ghosts.filter(x => x !== g)
    desk.sight.paint()
  }
  done.then(s => {
    if (!s) return gone()
    g.until = s.revision
    if (desk.sight.last?.revision >= s.revision) gone()
    // l'immagine può essersi persa per strada
    else setTimeout(gone, 4000)
  }, gone)
}
