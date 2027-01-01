// Il banco dell'editor di video: dov'è l'indicatore, che cosa è scelto, su che tratto si lavora. Lo usano la striscia, l'anteprima e i pannelli, che riempie video.js.
import { t } from '/base.js'
import { edit, run } from './shell.js'
import { number } from './controls.js'
import { laid, find, runs, clipAt, clock as plain, clamp, letter, lengthOf } from './montage.js'

export const bench = {
  /** L'istante che si guarda. */
  at: 0,
  /** Il nome di quello che è scelto; un passaggio è `tr:` e il pezzo che viene dopo. */
  chosen: null,
  /** La scheda aperta: `pair`, `edit`, `effects`, `sound`. */
  tab: 'edit',
  /** Dove comincia il tratto che si sta segnando, e quello segnato, `{ from, to }`. */
  mark: null,
  span: null,
  /** L'effetto scelto nella striscia, col nome che gli dà `runs`. */
  run: null,
  /** C'è qualcosa da incollare. */
  copied: false,
  snap: true,
  /** Il montaggio durante un gesto, prima che il telefono risponda. */
  draft: null,
  /** Quello che si fa col mouse sull'immagine al posto del solito: `{ down, move, up, cancel, over, cursor }`. */
  tool: null,
  view: null,
  strip: null,
  /** Ridisegna pannelli e striscia. */
  draw() {},
}

export const project = () => bench.draft ?? edit.state.project
export const plan = () => laid(project())
/** Il pezzo, l'audio o la scritta scelti; null se non c'è più, o se è un passaggio. */
export const chosen = () => find(project(), bench.chosen)
/** Il pezzo dopo il passaggio scelto. */
export const passing = () => bench.chosen?.startsWith('tr:') ? find(project(), bench.chosen.slice(3)) : null
export const isPiece = x => x?.kind === 'clip' || x?.kind === 'over'
export const file = code => edit.state.files?.[code] ?? {}
/** Quanto dura il file di [x]; 0 se non si sa. */
export const whole = x => file(x.file).length ?? 0

/** L'effetto scelto nella striscia, finché c'è. */
export const running = () => bench.run && runs(project()).find(r => r.id === bench.run) || null

/** Su che cosa si lavora adesso: il tratto dell'effetto, quello segnato, o il pezzo scelto. `{ from, to, over, x }`; null se niente. */
export function target() {
  const r = running()
  if (r) return { from: r.at, to: r.until, over: r.over, x: null }
  if (bench.span) return { ...bench.span, over: null, x: null }
  const x = chosen()
  return isPiece(x) ? { from: x.at, to: x.until, over: x.kind === 'over' ? x.id : null, x } : null
}

const dot = () => number(1.1, 1)[1]
export const clock = (time, digits = 0) => plain(time, digits, dot())
/** Una durata: «2,4 s». */
export const seconds = (time, digits = 1) => t('seconds', number(time / 1e6, digits))
export const trackName = n => t('track', letter(n))
/** Come si chiama [x] a chi legge. */
export const nameOf = x => x.kind === 'title' ? x.text.replace(/\s+/g, ' ') : x.recorded ? t('voice') : file(x.file).name ?? t('unnamed')

/** Sceglie [id], o niente. Se non si vede dall'istante di adesso ci si va. */
export function choose(id, { tab, at } = {}) {
  const fresh = id !== bench.chosen
  bench.chosen = id
  bench.span = bench.mark = bench.run = null
  if (tab) bench.tab = tab
  if (fresh) bench.tool?.leave?.()
  if (fresh) bench.tool = null
  const x = chosen()
  if (x && (bench.at < x.at || bench.at >= x.until)) seek(at != null && at >= x.at && at < x.until ? at : x.at)
  bench.draw()
}

/** Porta l'indicatore ad [at]. */
export function seek(at) {
  bench.at = Math.round(clamp(at, 0, plan().length - 1))
  bench.view?.went()
  bench.strip?.head()
  bench.moved?.()
}

/** L'istante del file di [x] che si vede adesso; il più vicino, se l'indicatore è fuori. */
export const timeIn = (x, at = bench.at) => clamp(x.start + Math.floor(clamp(at - x.at, 0, x.length) * Math.round(x.speed * 1000) / 1000), x.start, x.end - 1)
export const inside = (x, at = bench.at) => at >= x.at && at < x.until

/** Quello che si era scelto può non esserci più, e quello nuovo può avere un altro nome. */
export function tidyUp() {
  const m = plan()
  if (bench.chosen && !chosen() && !passing()) {
    bench.chosen = null
    bench.tool?.leave?.()
    bench.tool = null
  }
  if (bench.at >= m.length) bench.at = Math.max(0, m.length - 1)
  if (bench.span && (bench.span.to > m.length || bench.span.from >= m.length)) bench.span = null
  if (bench.mark != null && bench.mark >= m.length) bench.mark = null
}

/** Fa [name], e sceglie quello che ne nasce, se [fresh] lo riconosce fra i nuovi. */
export async function making(name, values, kind) {
  const before = new Set(plan().all.map(x => x.id))
  const s = await run(name, values)
  const x = s && laid(s.project).all.find(y => y.kind === kind && !before.has(y.id))
  if (x) choose(x.id)
  return s
}
export { clipAt, lengthOf }
