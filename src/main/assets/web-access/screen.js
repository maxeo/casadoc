// PROVA 1B: l'app del telefono su uno schermo virtuale, disegnata qui; i tocchi, i tasti e il testo tornano indietro.
const make = (tag, props = {}, ...inside) => {
  const e = Object.assign(document.createElement(tag), props)
  e.append(...inside)
  return e
}
const pause = ms => new Promise(done => setTimeout(done, ms))
const KEYS = ['Backspace', 'Delete', 'Enter', 'Tab', 'Escape', 'ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End', 'PageUp', 'PageDown']
// un carattere che non si vede: senza niente da cancellare la tastiera del telefono non manda «cancella»
const REST = '\u200b'

export async function open({ sign, call, note }) {
  document.getElementById('screen')?.remove()
  // senza lo stile lo spazio per lo schermo non si sa
  if (!document.querySelector('link[href="/screen.css"]')) await new Promise((done, failed) => document.head.append(make('link', { rel: 'stylesheet', href: '/screen.css', onload: done, onerror: failed })))
  const canvas = make('canvas', { tabIndex: 0 })
  const type = make('textarea', { className: 'type', value: REST, autocapitalize: 'off', autocomplete: 'off', spellcheck: false })
  type.setAttribute('aria-label', 'Testo per il telefono')
  const stage = make('div', { className: 'stage' }, canvas, type)
  const state = make('span', { className: 'state' })
  const press = (label, onclick) => make('button', { type: 'button', textContent: label, onclick })
  const bar = make('div', { className: 'bar' })
  const root = make('div', { id: 'screen' }, stage, bar)
  document.body.append(root)

  const post = async (path, body = {}) => (await call(path, { method: 'POST', body: JSON.stringify(body), headers: { 'Content-Type': 'application/json', 'X-CasaDoc': sign } })).json()
  const pen = canvas.getContext('2d', { alpha: false, desynchronized: true })
  const small = make('canvas', { width: 256, height: 16 }).getContext('2d', { willReadFrequently: true })
  const stop = new AbortController()
  let over = false
  let scale = 1
  let info = {}
  let editing = false
  let measuring = false
  const watchers = new Set()
  const s = { frames: 0, bytes: 0, last: null, info: () => info, editing: () => editing }

  // ---------------------------------------------------------------- misura e apertura

  async function size() {
    scale = window.devicePixelRatio || 1
    let w = stage.clientWidth, h = stage.clientHeight
    // non più di cinque milioni di punti: oltre, il telefono rallenta
    const much = Math.sqrt(4.9e6 / (w * h * scale * scale))
    if (much < 1) scale *= much
    const width = Math.floor(w * scale / 2) * 2, height = Math.floor(h * scale / 2) * 2
    // su un computer senza zoom i caratteri restano leggibili anche a 160 punti per pollice
    info = await post('/api/screen', { width, height, dpi: Math.max(120, Math.min(640, Math.round(160 * scale))) })
    canvas.style.width = width / scale + 'px'
    canvas.style.height = height / scale + 'px'
  }

  // ---------------------------------------------------------------- immagini

  async function watch() {
    const reader = (await call('/api/screen/frames', { signal: stop.signal })).body.getReader()
    let held = new Uint8Array(0)
    const need = async n => {
      if (held.length >= n) return
      const parts = [held]
      let have = held.length
      while (have < n) {
        const { value, done } = await reader.read()
        if (done) throw new Error('finito')
        parts.push(value)
        have += value.length
      }
      held = new Uint8Array(have)
      let at = 0
      for (const p of parts) {
        held.set(p, at)
        at += p.length
      }
    }
    const words = new TextDecoder()
    while (!over) {
      await need(8)
      const v = new DataView(held.buffer, held.byteOffset)
      const head = v.getUint32(0), body = v.getUint32(4)
      await need(8 + head + body)
      const f = JSON.parse(words.decode(held.subarray(8, 8 + head)))
      const picture = held.slice(8 + head, 8 + head + body)
      held = held.slice(8 + head + body)
      if (f.editing !== undefined && f.editing !== editing) {
        editing = f.editing
        editing ? type.focus({ preventScroll: true }) : canvas.focus({ preventScroll: true })
      }
      if (!body) continue
      const got = performance.now()
      const image = await createImageBitmap(new Blob([picture], { type: 'image/jpeg' }))
      // la misura la dà l'immagine: la risposta a size() può arrivare dopo, e assegnarla lì cancellerebbe quello che c'è già
      if (f.w !== canvas.width) canvas.width = f.w
      if (f.h !== canvas.height) canvas.height = f.h
      pen.drawImage(image, 0, f.y)
      let mark = null
      if (measuring && f.y === 0) {
        small.drawImage(image, 0, 0, 256, 16, 0, 0, 256, 16)
        const row = small.getImageData(0, 8, 256, 1).data
        mark = 0
        for (let i = 0; i < 16; i++) if (row[(i * 16 + 8) * 4] > 127) mark |= 1 << i
      }
      image.close()
      const drawn = performance.now()
      s.frames++
      s.bytes += body
      s.last = { ...f, got, drawn, size: body, mark, rows: image.height }
      ack = f.n
      send()
      for (const w of [...watchers]) w(s.last)
    }
  }

  // ---------------------------------------------------------------- tocchi e testo, sempre una richiesta per volta

  let ack = 0, acked = 0, sending = false, queue = [], stamp = null
  async function send(events = [], mark = null) {
    queue.push(...events)
    if (mark !== null) stamp = mark
    if (sending || over) return
    sending = true
    try {
      while (!over && (queue.length || stamp !== null || ack !== acked)) {
        const body = { seen: acked = ack, events: queue }
        if (stamp !== null) body.mark = stamp
        queue = []
        stamp = null
        const r = await post('/api/screen/input', body)
        s.drawn = r.drawn
        if (body.events.length && r.editing !== editing) {
          editing = r.editing
          editing ? type.focus({ preventScroll: true }) : canvas.focus({ preventScroll: true })
        }
      }
    } catch (e) {
      if (!over) end(e.message)
    } finally {
      sending = false
    }
  }

  const fingers = new Map()
  const points = () => [...fingers.values()].map(f => [f.id, f.x, f.y])
  const place = e => {
    const r = canvas.getBoundingClientRect()
    return { x: (e.clientX - r.left) * scale, y: (e.clientY - r.top) * scale }
  }
  canvas.onpointerdown = e => {
    if (measuring || e.button > 0) return
    e.preventDefault()
    canvas.setPointerCapture(e.pointerId)
    const used = new Set([...fingers.values()].map(f => f.id))
    let id = 0
    while (used.has(id)) id++
    fingers.set(e.pointerId, { id, ...place(e) })
    send([{ t: 'touch', k: fingers.size === 1 ? 'down' : 'more', i: fingers.size - 1, p: points(), at: e.timeStamp }])
  }
  canvas.onpointermove = e => {
    const f = fingers.get(e.pointerId)
    if (!f) return
    const all = e.getCoalescedEvents?.() ?? []
    for (const m of all.length ? all : [e]) {
      Object.assign(f, place(m))
      send([{ t: 'touch', k: 'move', p: points(), at: m.timeStamp }])
    }
  }
  const lift = kind => e => {
    if (!fingers.has(e.pointerId)) return
    const i = [...fingers.keys()].indexOf(e.pointerId)
    if (kind === 'up') Object.assign(fingers.get(e.pointerId), place(e))
    send([{ t: 'touch', k: kind === 'cancel' ? 'cancel' : fingers.size === 1 ? 'up' : 'less', i, p: points(), at: e.timeStamp }])
    kind === 'cancel' ? fingers.clear() : fingers.delete(e.pointerId)
  }
  canvas.onpointerup = lift('up')
  canvas.onpointercancel = lift('cancel')
  canvas.oncontextmenu = e => e.preventDefault()
  canvas.addEventListener('wheel', e => {
    e.preventDefault()
    if (!measuring) send([{ t: 'wheel', ...place(e), dx: -e.deltaX / 100, dy: -e.deltaY / 100 }])
  }, { passive: false })

  const clear = () => {
    type.value = REST
    type.setSelectionRange(1, 1)
  }
  const keys = e => {
    if (e.isComposing || e.keyCode === 229) return
    const control = e.ctrlKey || e.metaKey
    if (KEYS.includes(e.key) || control && 'acxzy'.includes(e.key.toLowerCase())) {
      e.preventDefault()
      send([{ t: 'key', key: KEYS.includes(e.key) ? e.key : e.key.toLowerCase(), ctrl: control, shift: e.shiftKey }])
    }
  }
  type.onkeydown = canvas.onkeydown = keys
  type.addEventListener('compositionupdate', e => send([{ t: 'compose', text: e.data }]))
  type.addEventListener('compositionend', e => {
    send([{ t: 'text', text: e.data }])
    clear()
  })
  type.addEventListener('beforeinput', e => {
    if (e.isComposing || e.inputType === 'insertCompositionText') return
    const key = { deleteContentBackward: 'Backspace', deleteContentForward: 'Delete', insertLineBreak: 'Enter', insertParagraph: 'Enter' }[e.inputType]
    if (key) send([{ t: 'key', key }])
    else if (e.inputType === 'insertText' && e.data) send([{ t: 'text', text: e.data }])
    e.preventDefault()
    clear()
  })
  type.addEventListener('paste', e => {
    e.preventDefault()
    const text = e.clipboardData.getData('text/plain')
    if (text) send([{ t: 'text', text }])
  })

  // ---------------------------------------------------------------- la barra

  let turning = null
  const turned = () => {
    clearTimeout(turning)
    // la tastiera di questo telefono rimpicciolisce la pagina: non è una rotazione, e lo schermo di là resta com'è
    turning = setTimeout(() => { if (!over && document.activeElement !== type) size().catch(() => {}) }, 250)
  }
  addEventListener('resize', turned)

  function end(why) {
    if (over) return
    over = true
    stop.abort()
    removeEventListener('resize', turned)
    clearInterval(ticking)
    root.remove()
    post('/api/screen/stop').catch(() => {})
    if (why) note(why, true)
  }
  let before = [0, 0]
  const ticking = setInterval(() => {
    state.textContent = `${canvas.width}×${canvas.height} · ${s.frames - before[0]} al secondo · ${Math.round((s.bytes - before[1]) / 1000)} KB/s`
    before = [s.frames, s.bytes]
  }, 1000)

  bar.append(press('Indietro', () => send([{ t: 'back' }])), press('Tastiera', () => {
    type.blur()
    type.focus()
  }), press('Misura', async e => {
    e.target.disabled = true
    measuring = true
    try {
      const text = await measure({ canvas, scale: () => scale, send, watchers, s, call, state })
      const box = make('div', { className: 'result' }, make('textarea', { value: text, readOnly: true, id: 'measured' }), press('Chiudi', () => box.remove()))
      stage.append(box)
    } finally {
      measuring = false
      send([], -1)
      e.target.disabled = false
    }
  }), press('Chiudi', () => end()), state)

  await size()
  watch().catch(e => end(over ? '' : 'Lo schermo si è chiuso'))
  canvas.focus({ preventScroll: true })
  window.casadocScreen = { s, send, canvas, end }
}

// ---------------------------------------------------------------- «Misura»

const sorted = a => [...a].sort((x, y) => x - y)
const part = (a, p) => a.length ? sorted(a)[Math.min(a.length - 1, Math.floor(a.length * p))] : NaN
const ms = n => Number.isFinite(n) ? n.toFixed(n < 10 ? 1 : 0) : '-'
const line = (name, a) => `${name}: mediana ${ms(part(a, .5))} ms, 95° ${ms(part(a, .95))} ms (${a.length} prove)`

/**
 * Tutto col tempo di questo browser: si manda un tocco con un numero, il telefono lo disegna a quadretti nello stesso fotogramma dell'app, e qui
 * lo si rilegge dall'immagine già disegnata. Manca solo il tempo perché lo schermo di questo dispositivo si aggiorni.
 */
async function measure({ canvas, scale, send, watchers, s, call, state }) {
  const w = canvas.width, h = canvas.height
  let number = Math.floor(Math.random() * 30000)
  const say = text => { state.textContent = text }
  const seen = (n, time = 2000) => new Promise(done => {
    const end = f => {
      clearTimeout(late)
      watchers.delete(look)
      done(f)
    }
    const look = f => { if (f.mark === n) end(f) }
    const late = setTimeout(() => end(null), time)
    watchers.add(look)
  })
  const x = w / 2
  let y = h * .6
  const touch = k => ({ t: 'touch', k, p: [[0, x, y]], at: performance.now() })

  async function steps(count, wait, event) {
    const all = [], parts = { drew: [], waited: [], read: [], encoded: [], page: [], size: [] }
    let lost = 0
    for (let i = 0; i < count; i++) {
      const n = number = (number + 1) % 60000
      const start = performance.now()
      const arrived = seen(n)
      send([event(i)], n)
      const f = await arrived
      if (f) {
        all.push(f.drawn - start)
        parts.drew.push(f.drew / 1000)
        parts.waited.push(f.waited / 1000)
        parts.read.push(f.read / 1000)
        parts.encoded.push(f.encoded / 1000)
        parts.page.push(f.drawn - f.got)
        parts.size.push(f.size / 1000)
      } else lost++
      await pause(wait())
    }
    const sum = ['drew', 'waited', 'read', 'encoded', 'page'].reduce((t, k) => t + part(parts[k], .5), 0)
    return { all, lost, parts, net: part(all, .5) - sum }
  }

  say('Misura: ritardo…')
  // oltre la soglia, così l'elenco scorre davvero
  send([touch('down')])
  for (let i = 0; i < 6; i++) {
    y -= 12 * scale()
    send([touch('move')])
    await pause(20)
  }
  await pause(150)
  const drag = await steps(100, () => 40 + Math.random() * 60, i => {
    y += (i % 2 ? 1 : -1) * 30 * scale()
    return touch('move')
  })
  // dopo una pausa: intanto il telefono ha rimandato l'immagine più nitida
  const cold = await steps(20, () => 450, i => {
    y += (i % 2 ? 1 : -1) * 30 * scale()
    return touch('move')
  })

  say('Misura: fotogrammi…')
  const sent = new Map(), moving = [], gaps = [], sizes = []
  let last = 0
  const count = f => {
    const at = sent.get(f.mark)
    if (at !== undefined) moving.push(f.drawn - at)
    if (last) gaps.push(f.drawn - last)
    last = f.drawn
    sizes.push(f.size)
  }
  watchers.add(count)
  const from = performance.now(), drew = s.drawn
  while (performance.now() - from < 8000) {
    await new Promise(requestAnimationFrame)
    const t = (performance.now() - from) / 1000
    y = h * (.5 + .22 * Math.sin(t * 2.4))
    const n = number = (number + 1) % 60000
    sent.set(n, performance.now())
    send([touch('move')], n)
  }
  const time = (performance.now() - from) / 1000
  watchers.delete(count)
  send([touch('cancel')])
  await pause(900)

  say('Misura: nitidezza…')
  const pixels = async query => {
    const blob = await (await call('/api/screen/exact' + query)).blob()
    const c = document.createElement('canvas')
    const b = await createImageBitmap(blob)
    c.width = b.width
    c.height = b.height
    const g = c.getContext('2d', { willReadFrequently: true })
    g.drawImage(b, 0, 0)
    return { data: g.getImageData(0, 0, b.width, b.height).data, size: blob.size }
  }
  const exact = await pixels('')
  const looks = []
  for (const q of [60, 75, 85, 95]) {
    const p = await pixels('?quality=' + q)
    looks.push(`qualità ${q}: ${compare(exact.data, p.data, w, h)}, ${Math.round(p.size / 1000)} KB`)
  }

  const out = [
    'CasaDoc, prova 1B: schermo dell\'app nel browser', new Date().toLocaleString('it'), 'Telefono con l\'app: ' + s.info().phone, 'Browser: ' + navigator.userAgent,
    `Schermo: ${w}×${h}, ${scale().toFixed(2)} punti per pixel`, '',
    line('Dal tocco all\'immagine disegnata, trascinando', drag.all) + (drag.lost ? `, ${drag.lost} perse` : ''),
    `  di cui, mediane: app e disegno ${ms(part(drag.parts.drew, .5))}, attesa ${ms(part(drag.parts.waited, .5))}, lettura ${ms(part(drag.parts.read, .5))}, compressione ${ms(part(drag.parts.encoded, .5))}, browser ${ms(part(drag.parts.page, .5))}, rete e resto ${ms(drag.net)} ms`,
    `  immagine: ${ms(part(drag.parts.size, .5))} KB mediana`,
    line('Lo stesso dopo una pausa', cold.all) + (cold.lost ? `, ${cold.lost} perse` : ''),
    line('  di cui app e disegno', cold.parts.drew),
    `Fotogrammi al secondo scorrendo: ${(sizes.length / time).toFixed(1)} disegnati qui, ${((s.drawn - drew) / time).toFixed(1)} disegnati dal telefono`,
    `  fra uno e l'altro: mediana ${ms(part(gaps, .5))} ms, 95° ${ms(part(gaps, .95))} ms`, line('  ritardo scorrendo', moving),
    `  rete: ${(sizes.reduce((a, b) => a + b, 0) * 8 / time / 1e6).toFixed(1)} Mbit/s`,
    'Nitidezza, rispetto all\'immagine esatta (PNG, ' + Math.round(exact.size / 1000) + ' KB):', ...looks.map(l => '  ' + l),
    '  in movimento si usa 75, da fermo 95',
  ]
  if (s.editing()) {
    say('Misura: testo…')
    const typed = await steps(30, () => 60 + Math.random() * 60, i => ({ t: 'text', text: 'perché così è già più '[i % 22] }))
    out.push(line('Dal tasto al carattere disegnato', typed.all) + (typed.lost ? `, ${typed.lost} perse` : ''))
  } else out.push('Testo: non misurato, nessun campo aperto')
  return out.join('\n')
}

/** Somiglianza sulla luminosità, a quadretti di otto: 1 è identica. Solo dove c'è qualcosa: i fondi vuoti la farebbero sembrare migliore. */
function compare(a, b, w, h) {
  const light = (d, i) => .299 * d[i] + .587 * d[i + 1] + .114 * d[i + 2]
  let error = 0, sum = 0, many = 0
  for (let y = 0; y + 8 <= h; y += 8) for (let x = 0; x + 8 <= w; x += 8) {
    let ma = 0, mb = 0, aa = 0, bb = 0, ab = 0
    for (let j = 0; j < 8; j++) for (let i = 0; i < 8; i++) {
      const k = ((y + j) * w + x + i) * 4
      const p = light(a, k), q = light(b, k)
      ma += p; mb += q; aa += p * p; bb += q * q; ab += p * q
      error += (p - q) ** 2
    }
    ma /= 64; mb /= 64
    const va = aa / 64 - ma * ma, vb = bb / 64 - mb * mb, c = ab / 64 - ma * mb
    if (va < 20) continue
    sum += (2 * ma * mb + 6.5) * (2 * c + 58.5) / ((ma * ma + mb * mb + 6.5) * (va + vb + 58.5))
    many++
  }
  const mse = error / (Math.floor(w / 8) * Math.floor(h / 8) * 64)
  return `SSIM ${(sum / many).toFixed(4)} dove c'è testo o disegno, PSNR ${(10 * Math.log10(65025 / mse)).toFixed(1)} dB`
}
