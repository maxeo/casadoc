// @ts-check
// Da una voce di una visita (appunto, cosa da fare, voce di una sezione) al tratto di registrazione in cui se ne parla. Funzioni pure,
// senza DOM né dipendenze: le usano la schermata della visita e, con ./passages-cli.mjs, gli strumenti in Python. Le regole
// stanno in docs/casadoc-format.md §8 («Collegamenti all'audio»), gli esempi in ../test/passages.json.

/**
 * Un intervento di `visit.json`. `end` uguale a `start` (o assente) vuol dire che la fine non si sa.
 * @typedef {{ id: string, audio?: string | null, start?: number, end?: number }} Turn
 */
/**
 * Una registrazione, nell'ordine del manifesto. `duration` in secondi; 0 o null se non si sa.
 * @typedef {{ id: string, duration?: number | null }} Recording
 */
/** @typedef {{ id: string, start: number, end: number }} Cited */
/**
 * `segments`: gli intervalli da ascoltare di seguito, in secondi. `turns`: gli interventi citati, in ordine di tempo.
 * @typedef {{ recording: string, segments: [number, number][], turns: Cited[] }} Passage
 */

/** La pausa più lunga, in secondi, che non divide un passaggio. */
const MAX_PAUSE = 1.5;
/** Le differenze fra decimali non sono esatte: 1,5 s deve restare 1,5 s. */
const ROUNDING = 1e-6;
/** Un intervento si accende appena prima del suo inizio: il tempo del lettore arriva a scatti. */
const EARLY = 0.05;

/** Un numero scritto nel file può essere troppo grande (1e400 si legge Infinity): vale come non saputo. @param {number | null | undefined} x */
const finite = (x) => (typeof x === "number" && Number.isFinite(x) ? x : 0);

/** @param {Cited} a @param {Cited} b */
const byTime = (a, b) => a.start - b.start || a.end - b.end;

/**
 * Gli interventi con la loro fine: quella scritta, se no l'inizio del primo che comincia dopo, se no la durata. Chi resta senza
 * fine, o ha un inizio non finito, non c'è.
 * @param {readonly Turn[]} turns quelli di una registrazione sola, in qualunque ordine
 * @param {number | null | undefined} duration
 * @returns {Cited[]}
 */
function timed(turns, duration) {
  const placed = turns.filter((t) => Number.isFinite(t.start ?? 0));
  const starts = placed.map((t) => t.start ?? 0).sort((a, b) => a - b);
  return placed.flatMap((t) => {
    const start = t.start ?? 0, written = finite(t.end);
    const end = written > start ? written : starts.find((s) => s > start) ?? finite(duration);
    return end > start ? [{ id: t.id, start, end }] : [];
  }).sort(byTime);
}

/**
 * Il passaggio degli interventi citati in `sources`; null se la voce non è collegata a niente che si possa ascoltare.
 * @param {readonly string[]} sources
 * @param {readonly Turn[]} turns
 * @param {readonly Recording[]} recordings
 * @returns {Passage | null}
 */
export function passageOf(sources, turns, recordings) {
  const wanted = new Set(sources);
  // con una registrazione sola gli interventi sono tutti suoi, anche se non lo dicono
  const turnsOf = (/** @type {Recording} */ r) => (recordings.length === 1 ? turns : turns.filter((t) => t.audio === r.id));
  const recording = recordings.find((r) => turnsOf(r).some((t) => wanted.has(t.id)));
  if (!recording) return null;
  const all = timed(turnsOf(recording), recording.duration);
  const cited = all.filter((t) => wanted.has(t.id)), others = all.filter((t) => !wanted.has(t.id));
  /** @type {[number, number][]} */
  const segments = [];
  for (const { start, end } of cited) {
    const last = segments.at(-1);
    if (last && joined(last[1], start, others)) last[1] = Math.max(last[1], end);
    else segments.push([start, end]);
  }
  return segments.length ? { recording: recording.id, segments, turns: cited } : null;
}

/**
 * Da `from` a `to` si continua: si toccano, si sovrappongono, o la pausa è breve e non ci parla un altro.
 * @param {number} from @param {number} to @param {readonly Cited[]} others
 */
function joined(from, to, others) {
  if (to <= from) return true;
  return to - from <= MAX_PAUSE + ROUNDING && !others.some((t) => t.start < to && t.end > from);
}

/**
 * L'id dell'intervento da mettere in evidenza al secondo `time`: fra i citati in corso l'ultimo cominciato, nelle pause l'ultimo
 * finito, prima di tutti il primo.
 * @param {Passage} passage
 * @param {number} time
 * @returns {string}
 */
export function highlightedTurn({ turns }, time) {
  const running = turns.filter((t) => t.start <= time + EARLY && time < t.end).at(-1);
  if (running) return running.id;
  const over = turns.filter((t) => t.end <= time);
  return over.length ? over.reduce((a, b) => (b.end >= a.end ? b : a)).id : turns[0].id;
}

/**
 * I collegamenti degli appunti, uno per appunto. Se `noteSources` manca o ha un'altra lunghezza nessun appunto è collegato: meglio
 * così che collegamenti spostati di una riga.
 * @param {readonly string[]} notes
 * @param {readonly (readonly string[])[] | null | undefined} noteSources
 * @returns {(readonly string[])[]}
 */
export const sourcesOfNotes = (notes, noteSources) => notes.map((_, i) => (noteSources?.length === notes.length ? noteSources[i] : []));
