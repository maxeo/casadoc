// I fotogrammi piccoli dei pezzi: il telefono li dà uno per volta, con le zone nascoste già coperte; qui si tengono gli ultimi.
import { edit } from './shell.js'
import { bench, file, plan } from './bench.js'

const SIDE = 160
const MOST = 240
const kept = new Map()
// quelli che il telefono non ha dato, e a che revisione: cambiato il montaggio si richiedono
const missing = new Map()
let wanted = []
let working = false

/** Di chi si coprono le zone nel fotogramma del file [code] che serve a [x]; vuoto se quel file non ne ha in nessun pezzo, e il fotogramma vale per tutti. */
export const coveredFor = (x, code) => [...plan().clips, ...plan().overs].some(p => p.file === code && p.zones?.length || p.second?.file === code && p.second.zones?.length) ? { piece: x.id } : {}
/** Le zone di [x] e della sua altra ripresa: cambiando loro, cambia il fotogramma. */
export const hides = x => JSON.stringify([x.zones ?? [], x.second?.zones ?? []])

/** Il fotogramma del file [code] all'istante [at] per il pezzo [x], se c'è già; se no lo chiede, e quando arriva chiama [then]. */
function frame(x, code, at, then, box) {
  const whose = coveredFor(x, code)
  const key = `${edit.session.id}:${code}:${at}${whose.piece ? `:${x.id}:${hides(x)}` : ''}`
  const have = kept.get(key)
  if (have) {
    // gli ultimi guardati sono gli ultimi a essere buttati
    kept.delete(key)
    kept.set(key, have)
    return have
  }
  if (missing.get(key) !== edit.state.revision) {
    wanted.push({ key, code, at, whose, then, box })
    setTimeout(work)
  }
  return null
}

async function work() {
  if (working) return
  working = true
  try {
    for (;;) {
      wanted = wanted.filter(w => w.box.isConnected)
      // l'ultimo chiesto è quello che si guarda adesso
      const w = wanted.pop()
      if (!w) return
      if (kept.has(w.key)) {
        w.then()
        continue
      }
      // mentre si trascina o si guarda il telefono ha altro da fare
      for (let n = 0; edit.session.gesture || n < 40 && (edit.session.lost || bench.view?.mode === 'starting'); n++) await new Promise(done => setTimeout(done, 100))
      const b = await edit.session.blob('frame', { file: w.code, at: w.at, side: SIDE, ...w.whose }).catch(() => null)
      const image = b && await createImageBitmap(b).catch(() => null)
      if (!image) {
        if (!edit.session.lost && edit.session.id) missing.set(w.key, edit.state.revision)
        continue
      }
      kept.set(w.key, image)
      for (const [k, old] of kept) {
        if (kept.size <= MOST) break
        kept.delete(k)
        old.close()
      }
      w.then()
    }
  } finally {
    working = false
  }
}

/** Il fotogramma già arrivato di [x] più vicino all'istante [at] del suo file; null se non ce n'è nessuno. */
export function nearest(x, at) {
  const start = `${edit.session.id}:${x.file}:`
  const whose = coveredFor(x, x.file).piece ? `:${x.id}:${hides(x)}` : ''
  let best = null
  for (const [key, image] of kept) {
    if (!key.startsWith(start) || !key.endsWith(whose)) continue
    const rest = key.slice(start.length, key.length - whose.length)
    if (!/^\d+$/.test(rest)) continue
    const far = Math.abs(rest - at)
    if (!best || far < best.far) best = { far, image }
  }
  return best?.image ?? null
}
/** La forma dell'immagine di [x], larghezza su altezza, già dritta. */
export function aspectOf(x, second) {
  const f = file(second ? x.second.file : x.file)
  const a = f.width && f.height ? f.width / f.height : 16 / 9
  return x.turn % 180 ? 1 / a : a
}
/** Disegna [image], un fotogramma com'è nel file, dritto come dice [x], su tutto [g] largo [w] e alto [h]. */
export function straight(g, image, x, w, h) {
  g.save()
  g.translate(w / 2, h / 2)
  if (x.mirror) g.scale(-1, 1)
  g.rotate((x.turn ?? 0) * Math.PI / 180)
  const [a, b] = x.turn % 180 ? [h, w] : [w, h]
  g.drawImage(image, -a / 2, -b / 2, a, b)
  g.restore()
}

/** Il quadretto [box] col fotogramma di [x] all'istante [time] del suo file; con [second] è dell'altra ripresa. */
export function thumb(box, x, time, second) {
  const code = second ? x.second.file : x.file
  const f = file(code)
  if (f.missing) return
  const at = f.photo ? 0 : Math.max(0, Math.round(time + (second ? x.second.offset : 0)))
  const mark = JSON.stringify([code, at, x.turn, x.mirror, hides(x)])
  if (box.mark === mark) return
  box.wants = mark
  const image = frame(x, code, at, () => {
    if (box.wants === mark) thumb(box, x, time, second)
  }, box)
  if (!image) return
  box.mark = mark
  box.height = 76
  box.width = Math.max(1, Math.round(76 * aspectOf(x, second)))
  straight(box.getContext('2d'), image, x, box.width, box.height)
}
