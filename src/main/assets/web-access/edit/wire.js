// Quello che arriva a pezzi dal telefono: il canale delle immagini e degli avvisi, e le righe di un lavoro che dura.

export const EMPTY = 0
export const PICTURE = 1
export const SOUND = 2
export const NEWS = 3
const HEAD = 9
// più grande di così non è un messaggio nostro: si è perso il filo
const MOST = 64 * 1024 * 1024

/** Rimette insieme i messaggi: a quello che dà si passano i pezzi come arrivano, e chiama [each] con tipo, JSON e dati. */
export function messages(each) {
  let parts = []
  let have = 0
  let need = HEAD
  const join = () => {
    if (parts.length === 1) return parts[0]
    const all = new Uint8Array(have)
    let at = 0
    for (const p of parts) {
      all.set(p, at)
      at += p.length
    }
    parts = [all]
    return all
  }
  return piece => {
    parts.push(piece)
    have += piece.length
    while (have >= need) {
      const all = join()
      const v = new DataView(all.buffer, all.byteOffset, all.byteLength)
      const [text, data] = [v.getUint32(1), v.getUint32(5)]
      if (text + data > MOST) throw new Error('canale')
      const end = HEAD + text + data
      if (have < end) {
        need = end
        return
      }
      each(v.getUint8(0), text ? JSON.parse(new TextDecoder().decode(all.subarray(HEAD, HEAD + text))) : null, all.slice(HEAD + text, end))
      parts = [all.subarray(end)]
      have -= end
      need = HEAD
    }
  }
}

/** Legge [body] fino in fondo; [each] riceve ogni pezzo. */
export async function drain(body, each) {
  const reader = body.getReader()
  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) return
      each(value)
    }
  } finally {
    reader.cancel().catch(() => {})
  }
}

/** Le righe di JSON di un lavoro che dura: [each] le riceve tutte, e torna l'ultima; null se non ne è arrivata nessuna. */
export async function lines(body, each) {
  const words = new TextDecoder()
  let rest = ''
  let last = null
  await drain(body, piece => {
    const all = (rest + words.decode(piece, { stream: true })).split('\n')
    rest = all.pop()
    for (const line of all) if (line) each(last = JSON.parse(line))
  })
  return last
}
