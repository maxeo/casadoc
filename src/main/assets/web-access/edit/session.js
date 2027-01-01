// Una foto o un montaggio aperti sul telefono e comandati da qui: i comandi in fila, il gesto in corso, il canale delle immagini. Non disegna niente:
// quello che succede lo dice a chi la usa. Se la rete cade si riprende da sola, e quello che si stava facendo parte appena torna.
import { t, call, query, read, send, pause, Problem, Out } from '/base.js'
import { messages, drain, lines, PICTURE, SOUND, NEWS } from './wire.js'

const ROOT = '/api/edit/'
// senza niente dal canale per così tanto, millisecondi, la rete è caduta anche se il browser non lo sa: il telefono scrive ogni 10 secondi
const SILENT = 25_000
/** Lo stesso per chi salva, che dà notizie di continuo. */
const SILENCE = 5_000
/** Il nome di una richiesta: rimandata con lo stesso, il telefono non la rifà se era già fatta. */
export const code = () => Array.from(crypto.getRandomValues(new Uint8Array(12)), b => b.toString(16).padStart(2, '0')).join('')

/** Un comando con un nome che il telefono non conosce, o senza un valore che gli serve: è un errore della pagina. */
export class Wrong extends Error {}

/**
 * [heard] sono le funzioni da chiamare, tutte facoltative: `state(s)` c'è uno stato nuovo, `picture(about, bytes)`, `sound(about, bytes)`,
 * `held(by)` lo modifica qualcun altro (`{ by, name }`) o di nuovo noi (null), `lost(on)` il collegamento è caduto o tornato, `asks(n, name)` qualcuno
 * chiede il comando, `said(text, bad)`, `busy(on)`, `over(text)` non si può più continuare.
 */
export class Session {
  id = null
  state = null
  /** Come sono fatti i comandi: `{ live, fields: { nome: { kind, from, to, of, most, optional } }, phone }`. */
  limits = new Map()
  lost = false
  held = null
  /** Si sta trascinando qualcosa: gli stati che arrivano intanto non si mostrano. */
  gesture = false
  /** Del gesto in corso il telefono non sa niente. */
  alone = false

  #heard
  #what = null
  #chain = Promise.resolve()
  #queued = 0
  /** L'ultimo stato di cui si è avuta notizia. */
  #news = 0
  #next = null
  #pumping = false
  #refused = false
  #seen = 0
  #run = 0
  #stop = null
  #waking = null
  #wake = () => {}
  #busy = false
  #timer = 0
  #look = null
  #looked = null
  #looking = false
  #reading = 0

  constructor(kind, heard) {
    this.kind = kind
    this.#heard = heard
  }

  /** Dopo il comando a cui si sta rispondendo ce ne sono altri: lo stato che arriva è già vecchio. */
  get behind() { return this.#queued > 1 }

  #tell(name, ...values) { this.#heard[name]?.(...values) }

  // ---------------------------------------------------------------- aprire e chiudere

  /** Apre [what], `{ at }`, `{ draft }` o `{ project }`. Dice `ready`, `held`, o `{ unfinished }` se c'è una modifica a metà. */
  async open(what) {
    if (!this.limits.size) for (const c of await read(ROOT + 'commands', { kind: this.kind })) this.limits.set(c.do, { live: c.live, phone: c.phone, fields: Object.fromEntries(c.fields.map(f => [f.name, f])) })
    this.#what = what
    const r = await (await send(ROOT + 'open', what)).json()
    if (r.unfinished) return { unfinished: r.unfinished }
    if (r.held) {
      this.#hold(r.held)
      return 'held'
    }
    this.id = r.id
    this.#hold(null)
    this.state = null
    this.#news = 0
    this.#take(r)
    this.#listen(++this.#run)
    return 'ready'
  }

  /** Dopo essere rientrati: la sessione era di chi è uscito, e il telefono la lascia dopo qualche secondo. */
  async again() {
    const { fresh, ...what } = this.what
    this.#end()
    for (let n = 0; ; n++) {
      const o = await this.open(what)
      if (o !== 'held' || this.held.by === 'phone' || n > 2) return o
      await pause(2500)
    }
  }

  /** Lo stesso di adesso, da aprire di nuovo. */
  get what() {
    const s = this.state
    if (s?.draft) return { draft: s.draft }
    if (s?.project?.id) return { project: s.project.id }
    // un audio che non si è ancora cambiato non ha una bozza
    return s?.kind === 'audio' && s.at ? { at: s.at } : this.#what
  }

  /** «Chiedi il comando»: vero se è arrivato, e allora la sessione è già aperta. */
  async claim() {
    // senza `fresh`: quello che c'è si continua
    const { fresh, ...what } = this.what
    const r = await (await send(ROOT + 'claim', what)).json()
    if (!r.given) return false
    const o = await this.open(what)
    if (o.unfinished) return await this.open({ draft: o.unfinished }) === 'ready'
    return o === 'ready'
  }

  answer(n, give) { return send(ROOT + 'answer', { id: this.id, asks: n, give }) }

  /** Chiude; quello che si è fatto resta da riprendere, o con [discard] si butta. Con [leaving] la pagina se ne sta andando: se è solo ricaricata, ritrova tutto. */
  async close(discard = false, leaving = false) {
    const id = this.id
    this.#end()
    if (!id) return
    await send(ROOT + 'close', { id, discard, leaving }, { keepalive: leaving }).catch(e => { if (!e.off && e.status !== 410 && !(e instanceof Out)) throw e })
  }

  #end() {
    this.#run++
    this.id = null
    this.#stop?.abort()
    this.#wake()
  }

  #hold(by) {
    if (!by && !this.held) return
    this.held = by
    this.#tell('held', by)
  }

  // ---------------------------------------------------------------- il canale

  async #listen(run) {
    const mine = () => this.#run === run
    for (let n = 0; mine(); n++) {
      const stop = this.#stop = new AbortController()
      let quiet = 0
      const alive = () => {
        clearTimeout(quiet)
        quiet = setTimeout(() => stop.abort(), SILENT)
      }
      try {
        alive()
        const r = await call(query(ROOT + 'stream', { id: this.id }), { signal: stop.signal })
        await drain(r.body, (feed => piece => {
          alive()
          if (!mine()) return
          if (n >= 0) this.#back()
          n = -1
          feed(piece)
        })(messages((kind, about, data) => mine() && this.#arrived(kind, about, data))))
      } catch (e) {
        if (!mine() || e instanceof Out) return
        if (e.status === 410 || e.status === 404) return this.#gone(e.message)
      } finally {
        clearTimeout(quiet)
      }
      if (!mine()) return
      // un canale che si chiude da solo può voler dire che la sessione è finita: lo dice la prossima richiesta
      this.#fell()
      await Promise.race([pause(Math.min(5000, 300 * 2 ** Math.max(0, n))), new Promise(done => { this.#wake = done })])
    }
  }

  /** Riprova adesso, senza aspettare. */
  retry() { this.#wake() }

  #fell() {
    if (this.lost) return
    this.lost = true
    this.#waking ??= Promise.withResolvers?.() ?? deferred()
    this.#seen = 0
    this.#tell('lost', true)
  }

  #back() {
    const was = this.lost
    this.lost = false
    this.#waking?.resolve()
    this.#waking = null
    if (was) this.#tell('lost', false)
    // un canale nuovo non sa che cosa si stava guardando
    if (this.#looked) this.look(this.#looked)
    if (was) this.refresh()
  }

  #arrived(kind, about, data) {
    if (kind === PICTURE) {
      this.#seen = about.number
      this.#tell('picture', about, data)
    } else if (kind === SOUND) this.#tell('sound', about, data)
    else if (kind === NEWS) {
      if (about.said) this.#tell('said', about.said)
      if (about.asks) this.#tell('asks', about.asks, about.name)
      if (about.taken) {
        this.#end()
        this.#hold({ by: about.taken, name: about.name })
      } else if (about.closed) this.#gone(t('edit_closed'))
      else if (about.revision) {
        this.#news = about.revision
        this.#behind()
      }
    }
  }

  /** Il telefono non la tiene più: si riapre da dove si era, se si può. */
  async #gone(text) {
    const what = this.what
    this.#end()
    const run = this.#run
    try {
      const o = await this.open(what)
      if (o === 'ready') {
        this.lost = true
        return this.#back()
      }
      if (o === 'held') return
    } catch (e) {
      if (e instanceof Out || this.#run !== run) return
      if (e.off) {
        this.#fell()
        await pause(2000)
        return this.#run === run && this.#gone(text)
      }
    }
    this.#waking?.resolve()
    this.#waking = null
    this.#tell('over', text)
  }

  // ---------------------------------------------------------------- lo stato

  #take(s) {
    if (this.state && s.revision < this.state.revision) return
    this.state = s
    for (const text of s.said ?? []) this.#tell('said', text)
    if (!this.gesture) this.#tell('state', s)
    this.#working()
  }

  /** Rilegge se c'è uno stato più nuovo; coi comandi in coda si aspetta la loro risposta, che però può essere di prima. */
  #behind() {
    if (!this.#queued && this.#news > (this.state?.revision ?? 0)) this.refresh()
  }

  /** Rilegge lo stato; tante richieste insieme sono una sola. */
  refresh() {
    if (this.#reading) return
    this.#reading = setTimeout(async () => {
      this.#reading = 0
      if (!this.id || this.#queued) return
      const id = this.id
      try {
        const s = await read(ROOT + 'state', { id })
        if (id === this.id) this.#take(s)
      } catch (e) {
        this.#failed(e)
      }
    }, 40)
  }

  // un lavoro si dice solo se dura
  #working() {
    const on = this.#queued > 0 || this.state?.busy > 0
    if (on === this.#busy) return
    this.#busy = on
    clearTimeout(this.#timer)
    if (on) this.#timer = setTimeout(() => this.#tell('busy', true), 350)
    else this.#tell('busy', false)
  }

  // ---------------------------------------------------------------- i comandi

  /** Un comando pronto da mandare: i nomi si controllano, i valori si riportano nei limiti. Quelli null si lasciano fuori. */
  order(name, values = {}) {
    const c = this.limits.get(name)
    if (!c || c.phone) throw new Wrong(name)
    const out = { do: name }
    for (const [k, v] of Object.entries(values)) {
      if (v == null) continue
      const f = c.fields[k]
      if (!f) throw new Wrong(`${name}.${k}`)
      out[k] = fitted(f, v)
    }
    for (const f of Object.values(c.fields)) if (!f.optional && !(f.name in out)) throw new Wrong(`${name}.${f.name}`)
    return out
  }

  #queue(work) {
    this.#queued++
    this.#working()
    const p = this.#chain.then(work).finally(() => {
      this.#queued--
      this.#working()
      this.#behind()
    })
    this.#chain = p.catch(() => {})
    return p
  }

  /**
   * Fa [name] coi suoi [values], un passo intero; se era il comando del gesto in corso lo chiude. Dà lo stato nuovo, o null se non si è potuto: il perché è già
   * stato detto.
   */
  run(name, values) { return this.all([this.order(name, values)]) }

  /** Più comandi, uno dopo l'altro: ognuno è un passo. */
  all(orders) {
    this.#next = null
    this.gesture = false
    const refused = this.#refused
    this.#refused = false
    return this.#queue(async () => {
      if (!refused) return this.#sure('do', { orders, once: code() })
      // quello che si era spostato sulla pagina torna com'è sul telefono
      if (this.state) this.#tell('state', this.state)
      return null
    })
  }

  /** Il gesto in corso: parte quando il telefono ha finito con quello di prima, e di quelli in mezzo conta solo l'ultimo. */
  live(name, values) {
    if (this.held || !this.id) return
    if (!this.limits.get(name)?.live) throw new Wrong(name)
    if (!this.gesture) this.#refused = false
    this.gesture = true
    this.alone = false
    if (this.#refused) return
    this.#next = this.order(name, values)
    if (this.#pumping) return
    this.#pumping = true
    this.#queue(async () => {
      try {
        while (this.#next && !this.lost && this.id) {
          const orders = [this.#next]
          this.#next = null
          const r = await (await send(ROOT + 'do', { id: this.id, live: true, orders, seen: this.#seen || null })).json()
          if (this.state && r.revision > this.state.revision) this.state.revision = r.revision
        }
      } catch (e) {
        // rifiutato una volta, non si insiste a ogni movimento
        if (!e.off) this.#refused = true
        this.#failed(e)
      } finally {
        this.#pumping = false
      }
    }).catch(() => {})
  }

  /** Il gesto in corso lo fa vedere la pagina da sola: al telefono non si dice niente fino a [run]. */
  hold() {
    if (this.held || !this.id) return
    if (!this.gesture) this.alone = true
    this.gesture = true
  }

  /** Il gesto in corso si lascia perdere. */
  drop() {
    if (!this.gesture) return
    if (!this.alone) return this.step('cancel')
    this.gesture = this.alone = false
    // gli stati arrivati intanto
    if (this.state) this.#tell('state', this.state)
  }

  /** Il gesto finisce dov'è (`settle`) o si lascia perdere (`cancel`); `undo` e `redo`. */
  step(way) {
    this.#next = null
    this.gesture = false
    this.#refused = false
    return this.#queue(() => this.#sure('step', { way, once: code() }))
  }

  /** Manda finché il telefono non risponde: se la rete cade si aspetta che torni, e `once` fa sì che non si faccia due volte. */
  async #sure(path, body) {
    for (;;) {
      if (!this.id) return null
      const id = this.id
      try {
        const s = await (await send(ROOT + path, { ...body, id, seen: this.#seen || null })).json()
        if (id === this.id) this.#take(s)
        return this.state
      } catch (e) {
        if (e.off) {
          this.#fell()
          this.#stop?.abort()
          await this.#waking?.promise
          continue
        }
        if (e.status === 410 && !this.held && this.id === id) {
          await this.#gone(e.message)
          continue
        }
        this.#failed(e)
        this.refresh()
        return null
      }
    }
  }

  #failed(e) {
    if (e instanceof Out || e.name === 'AbortError') return
    if (e.off) {
      this.#fell()
      // il canale può non essersene ancora accorto
      this.#stop?.abort()
    } else if (e.status === 410) {
      if (!this.held && this.id) this.#gone(e.message)
    } else if (e instanceof Problem) this.#tell('said', e.message, true)
    else throw e
  }

  // ---------------------------------------------------------------- guardare

  /** Che cosa si vuole vedere: una zona della foto, un istante del video. Di tante richieste conta l'ultima. */
  async look(what) {
    this.#look = this.#looked = what
    if (this.#looking) return
    this.#looking = true
    try {
      while (this.#look && this.id && !this.lost) {
        const now = this.#look
        this.#look = null
        await send(ROOT + 'view', { ...now, id: this.id, seen: this.#seen || null })
      }
    } catch (e) {
      this.#failed(e)
    } finally {
      this.#looking = false
    }
  }

  /** Una delle immagini a parte, come la miniatura di un livello; null se il telefono non ce l'ha. */
  async blob(path, values, signal) {
    if (!this.id) return null
    try {
      return await (await call(query(ROOT + path, { ...values, id: this.id }), { signal })).blob()
    } catch (e) {
      if (e instanceof Problem || e.name === 'AbortError') return null
      throw e
    }
  }

  /** Lo stesso, per quello che è JSON. */
  async ask(path, values) {
    const b = await this.blob(path, values)
    return b && JSON.parse(await b.text())
  }

  // ---------------------------------------------------------------- salvare

  /** Salva come dice [how]; [each] riceve quanto è fatto. Dà `{ name, at }`; se non riesce lancia un [Problem] con le parole da mostrare. */
  async save(how, each, signal) {
    await this.#chain
    const cut = new AbortController()
    const stop = () => cut.abort()
    signal.addEventListener('abort', stop)
    // il telefono manda due righe al secondo: se tace il collegamento è caduto, anche se nessuno lo dice
    let silence
    const heard = () => {
      clearTimeout(silence)
      silence = setTimeout(stop, SILENCE)
    }
    let last
    try {
      heard()
      const r = await send(ROOT + 'save', { ...how, id: this.id }, { signal: cut.signal })
      last = await lines(r.body, x => {
        heard()
        if (x.total > 0) each(x.done, x.total)
      })
    } catch (e) {
      if (signal.aborted || e instanceof Problem) throw e
      this.#fell()
      this.#stop?.abort()
      throw Object.assign(new Problem(t('off')), { off: true })
    } finally {
      clearTimeout(silence)
      signal.removeEventListener('abort', stop)
    }
    if (last?.error) throw new Problem(last.error)
    if (!last?.name) throw Object.assign(new Problem(t('off')), { off: true })
    this.refresh()
    return last
  }
}

const deferred = () => {
  const d = {}
  d.promise = new Promise(done => { d.resolve = done })
  return d
}

/** [v] nei limiti del campo [f]: un gesto può andare un poco oltre. */
export function fitted(f, v) {
  if (f.kind === 'number' || f.kind === 'whole' || f.kind === 'time') {
    const n = Math.min(f.to, Math.max(f.from, +v))
    if (Number.isNaN(n)) throw new Wrong(f.name)
    return f.kind === 'number' ? n : Math.round(n)
  }
  if (f.kind === 'text') return `${v}`.slice(0, f.most)
  if (f.kind === 'choice' && !f.of.includes(v)) throw new Wrong(`${f.name}=${v}`)
  if (f.kind === 'line' && v.length > f.to * 2) return thinned(v, f.to)
  return v
}

/** Una linea con al più [most] punti: se ne toglie uno ogni tanto, mai i capi. */
function thinned(v, most) {
  const n = v.length / 2
  return Array.from({ length: most }, (_, i) => Math.round(i * (n - 1) / (most - 1))).flatMap(i => [v[i * 2], v[i * 2 + 1]])
}
