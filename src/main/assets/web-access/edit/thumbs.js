// I fotogrammi piccoli dei pezzi: il telefono li dà uno per volta, qui si tengono gli ultimi. Le zone nascoste si coprono prima di disegnarli.
import { edit } from './shell.js'
import { bench, file } from './bench.js'
import { zoneAt, covering, outline } from './montage.js'

const SIDE = 160
const MOST = 240
const kept = new Map()
const missing = new Set()
let wanted = []
let working = false

const keyOf = (code, at) => `${edit.session.id}:${code}:${at}`
/** Il fotogramma del file [code] all'istante [at], se c'è già; se no lo chiede, e quando arriva chiama [then]. */
function frame(code, at, then, box) {
  const key = keyOf(code, at)
  const have = kept.get(key)
  if (have) {
    // gli ultimi guardati sono gli ultimi a essere buttati
    kept.delete(key)
    kept.set(key, have)
    return have
  }
  if (!missing.has(key)) {
    wanted.push({ key, code, at, then, box })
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
      for (let n = 0; n < 40 && (edit.session.gesture || edit.session.lost || bench.view?.mode === 'starting'); n++) await new Promise(done => setTimeout(done, 100))
      const b = await edit.session.blob('frame', { file: w.code, at: w.at, side: SIDE }).catch(() => null)
      const image = b && await createImageBitmap(b).catch(() => null)
      if (!image) {
        if (!edit.session.lost && edit.session.id) missing.add(w.key)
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

/** Il quadretto [box] col fotogramma di [x] all'istante [time] del suo file; con [second] è dell'altra ripresa. Le zone nascoste di quell'istante sono coperte. */
export function thumb(box, x, time, second) {
  const code = second ? x.second.file : x.file
  const f = file(code)
  if (f.missing) return
  const at = f.photo ? 0 : Math.max(0, Math.round(time + (second ? x.second.offset : 0)))
  const zones = (second ? x.second.zones : x.zones) ?? []
  const mark = JSON.stringify([code, at, x.turn, x.mirror, zones])
  if (box.mark === mark) return
  const image = frame(code, at, () => {
    if (box.wants === mark) thumb(box, x, time, second)
  }, box)
  box.wants = mark
  if (!image) return
  box.mark = mark
  const aspect = aspectOf(x, second)
  box.height = 76
  box.width = Math.max(1, Math.round(76 * aspect))
  const g = box.getContext('2d')
  straight(g, image, x, box.width, box.height)
  g.fillStyle = '#05080a'
  for (const z of zones) if (covering(z, time)) {
    g.beginPath()
    for (const [px, py] of outline(z.shape, zoneAt(z, time), aspect)) g.lineTo(px * box.width, py * box.height)
    g.fill()
    // il fotogramma può essere quello accanto: si copre anche un filo più in là
    g.lineWidth = 6
    g.strokeStyle = g.fillStyle
    g.closePath()
    g.stroke()
  }
}
