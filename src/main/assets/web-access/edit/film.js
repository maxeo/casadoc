// Il montaggio che va: il telefono lo scrive mentre si guarda, e qui si dà al lettore del browser un pezzo per volta. Quello già visto si butta.
import { send, Problem } from '/base.js'
import { edit } from './shell.js'

const ROOT = '/api/edit/'
// quanto si tiene di quello già visto, secondi
const BEHIND = 6
/** Il browser sa mettere insieme un video dai pezzi che arrivano. Su certi iPhone no: lì si guardano le immagini ferme. */
export const playable = () => typeof MediaSource === 'function'
/** Il telefono scrive in un modo che questo browser non legge. */
export class Unplayable extends Error {}

const once = (x, name, signal) => new Promise((done, fail) => {
  x.addEventListener(name, done, { once: true })
  signal.addEventListener('abort', () => fail(signal.reason), { once: true })
})

export class Film {
  #stop = null
  #url = null
  #timer = 0
  // da dove si comincia, finché il lettore non c'è arrivato
  #from = null

  /** [heard]: `broken()` il collegamento è caduto a metà. Il resto lo dice il lettore coi suoi eventi. */
  constructor(video, heard) {
    this.video = video
    this.heard = heard
  }
  get on() { return !!this.#stop }

  /** Comincia a [at], microsecondi; torna quando ci sono i primi byte. Lancia se non si può. */
  async start(at) {
    this.close()
    const stop = this.#stop = new AbortController()
    const { signal } = stop
    const r = await send(ROOT + 'watch', { id: edit.session.id, at }, { signal })
    const type = r.headers.get('Content-Type')
    try {
      if (!MediaSource.isTypeSupported(type)) throw new Unplayable(type)
      const source = new MediaSource()
      const open = once(source, 'sourceopen', signal)
      this.#url = URL.createObjectURL(source)
      this.video.src = this.#url
      await open
      const b = source.addSourceBuffer(type)
      b.timestampOffset = +r.headers.get('X-Offset') / 1e6
      b.appendWindowStart = +r.headers.get('X-From') / 1e6
      this.#from = at / 1e6
      this.video.currentTime = this.#from
      this.#pour(r.body.getReader(), source, b, signal)
    } catch (e) {
      // il telefono smette quando nessuno legge più
      stop.abort()
      throw e
    }
    this.#timer = setInterval(() => this.#reached(), 1000)
  }

  #reached() {
    send(ROOT + 'reached', { id: edit.session.id, at: Math.round((this.#from ?? this.video.currentTime) * 1e6) }).catch(e => {
      if (!(e instanceof Problem)) return
      // che la rete è caduta lo scopre chi tiene la sessione
      if (e.off) edit.session.refresh()
    })
  }

  async #pour(reader, source, b, signal) {
    signal.addEventListener('abort', () => reader.cancel().catch(() => {}))
    try {
      for (;;) {
        const { done, value } = await reader.read()
        if (signal.aborted) return
        if (done) break
        await this.#add(b, value, signal)
        // all'inizio il file si dichiara cortissimo, e il lettore non va oltre: si va al punto giusto quando c'è davvero
        if (this.#from != null && b.buffered.length) {
          const from = Math.max(this.#from, b.buffered.start(0))
          if (Math.abs(this.video.currentTime - from) > 0.01) this.video.currentTime = from
          this.#from = null
        }
      }
      if (source.readyState === 'open') source.endOfStream()
    } catch (e) {
      if (!signal.aborted) this.heard.broken()
    }
  }

  async #add(b, piece, signal) {
    const work = async go => {
      const end = once(b, 'updateend', signal)
      try {
        go()
      } catch (e) {
        end.catch(() => {})
        throw e
      }
      await end
    }
    for (let n = 0; ; n++) {
      const seen = (this.#from ?? this.video.currentTime) - (n ? 1 : BEHIND)
      if (b.buffered.length && b.buffered.start(0) < seen - (n ? 0 : BEHIND)) await work(() => b.remove(0, seen))
      try {
        return await work(() => b.appendBuffer(piece))
      } catch (e) {
        // la memoria è piena: si aspetta che se ne guardi un po'
        if (e.name !== 'QuotaExceededError' || n > 120) throw e
        await new Promise(done => setTimeout(done, 500))
      }
    }
  }

  /** Non arriva più niente; quello che c'è resta nel lettore. */
  end() {
    this.#stop?.abort()
    this.#stop = null
    clearInterval(this.#timer)
  }
  /** Finisce, e libera la memoria. */
  close() {
    this.end()
    if (!this.#url) return
    URL.revokeObjectURL(this.#url)
    this.#url = null
    this.video.removeAttribute('src')
    this.video.load()
  }
}
