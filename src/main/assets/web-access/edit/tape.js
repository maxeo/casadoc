// L'audio che si ascolta mentre lo si taglia: il telefono lo manda com'è adesso, e quando cambia si va avanti da dove si era. I tempi sono in microsecondi.
import { t, el, liked, query, say } from '/base.js'
import { edit, locked } from './shell.js'

/** Dove si è, il pezzo scelto, e il tratto segnato `[da, a]`; `from` è l'inizio di un tratto che non ha ancora una fine, `gaps` le pause che si stanno per togliere. */
export const deck = { at: 0, piece: null, span: null, from: null, gaps: [], moved() {}, marked() {}, ended() {} }
export const SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]
const QUIET = 700

const player = el('audio', { preload: 'none' })
let loaded = null
let wanted = false
let frame = 0
// il lettore ci mette un attimo ad andare dove gli si è detto: intanto vale quello
let heading = false

export const pieces = () => edit.state?.project.pieces ?? []
export const length = () => edit.state?.length ?? 0
/** Quanto dura il pezzo [p]: la velocità è quella del telefono, coi suoi decimali. */
export const long = p => p.speed === 1 ? p.end - p.start : Math.round((p.end - p.start) / Math.fround(p.speed))
/** Dove comincia ogni pezzo, e in fondo dove finisce tutto. */
export function starts() {
  let at = 0
  return [0, ...pieces().map(p => at += long(p))]
}
/** Il numero del pezzo che si sente a [at]. */
export const pieceAt = at => {
  const s = starts()
  const i = s.findIndex((_, n) => n + 1 < s.length && at < s[n + 1])
  return i < 0 ? pieces().length - 1 : i
}
export const chosen = () => pieces().find(p => p.id === deck.piece) ?? null

export const playing = () => wanted
export const speed = () => liked.get('audio', {}).speed ?? 1
export const setSpeed = v => {
  liked.set('audio', { ...liked.get('audio', {}), speed: v })
  player.playbackRate = player.defaultPlaybackRate = v
}
export const repeating = () => player.loop
export const setRepeat = on => { player.loop = on }

function load() {
  const key = `${edit.session.id}:${edit.state.sound}`
  if (loaded === key) return
  loaded = key
  player.src = query('/api/edit/hear', { id: edit.session.id, v: edit.state.sound })
  player.defaultPlaybackRate = player.playbackRate = speed()
  head()
}
function head() {
  if (!player.seeking && Math.abs(player.currentTime - deck.at / 1e6) < 0.02) return
  heading = true
  player.currentTime = deck.at / 1e6
}

export async function play() {
  if (!edit.session?.id || edit.session.lost) return
  if (deck.at >= length() - 50_000) deck.at = 0
  wanted = true
  load()
  head()
  tick()
  deck.moved()
  try {
    await player.play()
  } catch (e) {
    // fermato prima di cominciare, o il browser vuole un clic
    if (e.name !== 'AbortError') stop()
  }
}
export function stop() {
  wanted = false
  player.pause()
  cancelAnimationFrame(frame)
  deck.moved()
}
export const toggle = () => wanted ? stop() : play()

/** Va a [at]; se si stava ascoltando si va avanti da lì. */
export function seek(at) {
  deck.at = Math.round(Math.min(length(), Math.max(0, at)))
  if (loaded) head()
  deck.moved()
}

function tick() {
  cancelAnimationFrame(frame)
  if (!wanted) return
  if (!heading) deck.at = Math.min(length(), Math.round(player.currentTime * 1e6))
  deck.moved()
  frame = requestAnimationFrame(tick)
}
for (const arrived of ['seeked', 'playing']) player.addEventListener(arrived, () => { if (!player.seeking) heading = false })
player.addEventListener('ended', () => {
  deck.at = length()
  stop()
  deck.ended()
})
player.addEventListener('error', () => {
  if (!loaded) return
  loaded = null
  // se è caduta la rete lo dice già la fascia, e quando torna si riprova
  const was = wanted
  stop()
  setTimeout(() => was && edit.session?.id && !edit.session.lost && !loaded && say(t('sound_cannot_play'), { bad: true }), QUIET)
})

/** L'audio è cambiato: se si stava ascoltando si va avanti con quello nuovo. */
export function renewed() {
  deck.at = Math.min(deck.at, length())
  if (loaded === `${edit.session.id}:${edit.state.sound}`) return
  if (wanted) return play()
  loaded = null
  player.removeAttribute('src')
}
/** Il comando l'ha un altro, o la rete è caduta: quello che si sentiva finisce. */
export const silent = () => wanted && locked() && stop()
