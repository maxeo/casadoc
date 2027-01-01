// L'app del telefono su questo schermo: le immagini arrivano una dietro l'altra, e tocchi, tasti e testo tornano indietro. Chi entra con un telefono
// o un tablet la trova già aperta; da un computer trova la pagina. Si può sempre passare all'altra, e la scelta si ricorda.
import { $, my, t, el, button, call, post, say, hush, menu, question, shut, liked, when, pause, Out } from './base.js'

const TOUCH = matchMedia('(hover: none) and (pointer: coarse)')
const KEYS = ['Backspace', 'Delete', 'Enter', 'Tab', 'Escape', 'ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End', 'PageUp', 'PageDown']
// un carattere che non si vede: senza niente da cancellare la tastiera di un telefono non manda «cancella»
const REST = '\u200b'
const AWAY = 60000

let now = null
// un passo indietro fatto da qui, che non è di chi usa la pagina
let skip = false
// sulla finestra chi ascolta per primo sente per primo: page.js si mette dopo, e non deve sentire quello che è dell'app
addEventListener('popstate', e => {
  if (!now && !skip) return
  e.stopImmediatePropagation()
  if (skip) skip = false
  else now.back()
})

const style = new Promise((done, failed) => document.head.append(el('link', { rel: 'stylesheet', href: '/screen.css', onload: done, onerror: failed })))
style.catch(() => {})

when('in', () => {
  if (!$('leave').previousElementSibling.matches('.app')) $('leave').before(button(t('app'), () => choose(true), { sign: 'Phone', kind: 'app', short: true }))
  if (liked.get('app', TOUCH.matches)) open()
})
when('out', () => now?.close())

function choose(app) {
  liked.set('app', app)
  if (app) open()
  else now?.close()
}

/** Il testo in pezzi che stanno in una richiesta, senza spezzare un carattere doppio. */
function* pieces(text, most = 8000) {
  for (let i = 0; i < text.length;) {
    let end = Math.min(text.length, i + most)
    if (end < text.length && /[\ud800-\udbff]/.test(text[end - 1])) end--
    yield text.slice(i, end)
    i = end
  }
}

async function open() {
  if (now) return
  const canvas = el('canvas', { tabindex: 0, role: 'img', 'aria-label': t('app_view') })
  const type = el('textarea', { class: 'type', 'aria-label': t('app_paste'), autocapitalize: 'off', autocomplete: 'off', autocorrect: 'off', spellcheck: 'false' })
  const stage = el('div', { class: 'stage' }, canvas, type)
  const copy = button(t('copy'), () => send([{ t: 'key', key: 'c', ctrl: true }]), { sign: 'Copy', bare: true })
  const write = button(t('app_keyboard'), () => {
    type.blur()
    type.focus({ preventScroll: true })
  }, { sign: 'Words', bare: true })
  const tools = el('div', { class: 'tools', role: 'toolbar', 'aria-label': t('app') }, button(t('back'), () => send([{ t: 'back' }]), { sign: 'Back', bare: true }), copy, write, button(t('app_more'), e => more(e.currentTarget), { sign: 'More', bare: true }))
  const root = el('div', { id: 'screen' }, stage, tools)
  copy.hidden = write.hidden = true
  const pen = canvas.getContext('2d', { alpha: false })

  let over = false
  let scale = 1
  let editing = false
  let stop = null
  // chiuso dal telefono o preso da un altro: si riapre solo se lo si chiede
  let ended = false
  // la misura chiesta, in punti di questa pagina
  let asked = { w: 0, h: 0 }
  let covered = 0

  const mine = now = { close, back: backed }
  // ricaricando la pagina il segno resta, ma «indietro» non troverebbe il passo fatto per l'app
  if (history.state?.app) history.replaceState({ ...history.state, app: false }, '')
  // la pagina intanto non si vede e non ascolta i tasti
  $('site').hidden = true
  document.body.append(root)
  try {
    await style
  } catch {
    return close()
  }
  if (over) return
  run()

  function close() {
    if (over) return
    over = true
    if (now === mine) now = null
    quiet()
    shut()
    removeEventListener('resize', turned)
    visualViewport?.removeEventListener('resize', turned)
    document.removeEventListener('visibilitychange', looked)
    removeEventListener('pagehide', gone)
    removeEventListener('pageshow', returned)
    clearTimeout(turning)
    clearTimeout(leaving)
    root.remove()
    if (!my.sign) return
    $('site').hidden = false
    // gli elenchi si misurano mentre si vedono
    dispatchEvent(new Event('resize'))
    if (history.state?.app) {
      skip = true
      history.back()
    }
  }

  // ---------------------------------------------------------------- aprire, e riaprire quando il collegamento cade

  /** Le immagini si fermano, e il telefono spegne lo schermo. */
  function quiet() {
    stop?.abort()
    stop = null
    if (my.sign) fetch('/api/screen/stop', { method: 'POST', body: '{}', keepalive: true, credentials: 'same-origin', headers: { 'Content-Type': 'application/json', 'X-CasaDoc': my.sign } }).catch(() => {})
  }

  function told(text, ...acts) {
    stage.querySelector('.told')?.remove()
    if (text) stage.append(el('div', { class: 'told', role: 'status' }, el('p', {}, text), ...acts))
  }

  async function run(take) {
    const run = stop = new AbortController()
    const live = () => !over && stop === run
    let wait = 500
    let asking = false
    while (live()) {
      try {
        const { busy, private: hidden } = await size(take)
        if (!live()) return
        // là si sta usando la Cassaforte: risponde chi ha in mano il telefono
        if (hidden === 'no') {
          stop = null
          ended = true
          return told(t('app_denied'), button(t('retry'), () => {
            told()
            ended = false
            resume(take)
          }, { kind: 'main' }), button(t('app_page'), close))
        }
        if (hidden) {
          if (!asking) told(t('app_wait'), button(t('app_page'), close))
          asking = true
          await pause(2000)
          continue
        }
        if (busy != null) {
          if (await question(t('app_busy_title'), [el('p', {}, t('app_busy', busy))], t('app_here'), undefined, { no: t('app_page') })) {
            take = true
            continue
          }
          return close()
        }
        take = false
        const r = await call('/api/screen/frames', { signal: run.signal })
        told()
        wait = 500
        if (!liked.get('app_told', false)) {
          liked.set('app_told', true)
          say(t('app_sound'))
        }
        const end = await watch(r.body.getReader(), live)
        if (!live()) return
        if (end === 'taken' || end === 'phone') {
          stop = null
          ended = true
          return told(t(end === 'taken' ? 'app_taken' : 'app_closed'), button(t('app_here'), () => {
            told()
            ended = false
            resume(end === 'taken')
          }, { kind: 'main' }), button(t('app_page'), close))
        }
      } catch (e) {
        if (!live() || e instanceof Out) return
        if (e.status === 503) {
          close()
          return say(t('app_cannot'), { bad: true })
        }
        // finché non torna: la rete di un telefono va e viene
        if (wait >= 2000) told(t('off'), button(t('app_page'), close))
      }
      await pause(wait)
      wait = Math.min(wait * 2, 5000)
    }
  }
  function resume(take) { if (!over && !stop) run(take) }

  // chi lascia la pagina per un po' ritrova l'app dov'era; intanto il telefono non tiene acceso niente
  let leaving = 0
  function looked() {
    clearTimeout(leaving)
    if (document.hidden) leaving = setTimeout(quiet, AWAY)
    else if (!ended) resume()
  }
  function gone() { quiet() }
  function returned(e) { if (e.persisted && !ended) resume() }
  document.addEventListener('visibilitychange', looked)
  addEventListener('pagehide', gone)
  addEventListener('pageshow', returned)

  // ---------------------------------------------------------------- misura, tastiera, rotazione

  // alta come quando la tastiera di questo dispositivo non c'è
  const full = () => ({ w: stage.clientWidth, h: stage.clientHeight + Math.max(0, innerHeight - root.offsetHeight) })

  function fit() {
    const v = visualViewport
    if (!v) return
    root.style.height = `${v.height}px`
    root.style.transform = v.offsetTop ? `translateY(${v.offsetTop}px)` : ''
  }

  function size(take) {
    fit()
    const { w, h } = asked = full()
    scale = window.devicePixelRatio || 1
    // oltre cinque milioni di punti il telefono rallenta
    const much = Math.sqrt(4.9e6 / (w * h * scale * scale))
    if (much < 1) scale *= much
    const width = Math.floor(w * scale / 2) * 2, height = Math.floor(h * scale / 2) * 2
    canvas.style.width = `${width / scale}px`
    canvas.style.height = `${height / scale}px`
    return post('/api/screen', { width, height, dpi: Math.max(120, Math.min(640, Math.round(160 * scale))), take: !!take }).then(r => {
      cover(true)
      return r
    })
  }

  function cover(always) {
    const h = document.activeElement === type ? Math.max(0, Math.round((asked.h - stage.clientHeight) * scale)) : 0
    if (h !== covered || always && h) send([{ t: 'keyboard', h: covered = h }])
  }

  let turning = 0
  function turned() {
    fit()
    clearTimeout(turning)
    turning = setTimeout(() => {
      if (over || !stop) return
      const { w, h } = full()
      // più bassa mentre si scrive: è la tastiera, e lo schermo di là resta com'è
      if (w !== asked.w || h !== asked.h && !(TOUCH.matches && document.activeElement === type && h < asked.h)) size().catch(() => {})
      else cover()
    }, 200)
  }
  addEventListener('resize', turned)
  visualViewport?.addEventListener('resize', turned)

  // ---------------------------------------------------------------- immagini

  /** Ogni pezzo: due lunghezze, la testa in JSON e l'immagine, che può mancare. Dice come mai è finita, se il telefono l'ha detto. */
  async function watch(reader, live) {
    let held = new Uint8Array(0)
    const need = async n => {
      if (held.length >= n) return true
      const parts = [held]
      let have = held.length
      while (have < n) {
        const { value, done } = await reader.read()
        if (done) return false
        parts.push(value)
        have += value.length
      }
      held = new Uint8Array(have)
      let at = 0
      for (const p of parts) {
        held.set(p, at)
        at += p.length
      }
      return true
    }
    const words = new TextDecoder()
    while (live()) {
      if (!await need(8)) return null
      const v = new DataView(held.buffer, held.byteOffset)
      const head = v.getUint32(0), body = v.getUint32(4)
      if (!await need(8 + head + body)) return null
      const f = JSON.parse(words.decode(held.subarray(8, 8 + head)))
      const picture = held.slice(8 + head, 8 + head + body)
      held = held.slice(8 + head + body)
      if (f.end) return f.end
      if (body) {
        const image = await createImageBitmap(new Blob([picture], { type: 'image/jpeg' }))
        // la misura la dà l'immagine: assegnarla alla risposta di size() cancellerebbe quello che c'è già
        if (f.w !== canvas.width) canvas.width = f.w
        if (f.h !== canvas.height) canvas.height = f.h
        pen.drawImage(image, 0, f.y)
        image.close()
        seen = f.n
        send()
      } else if (f.beat) {
        alive = true
        send()
      } else if (f.editing != null) edit(f.editing)
      else if (f.selecting != null) copy.hidden = !f.selecting
      else if (f.copied != null) take(f.copied)
      else if (f.left) {
        close()
        return null
      }
    }
  }

  function edit(on) {
    write.hidden = !on
    if (on === editing) return
    editing = on
    if ($('ask').open) return
    on ? type.focus({ preventScroll: true }) : canvas.focus({ preventScroll: true })
  }

  // ---------------------------------------------------------------- quello che torna al telefono, sempre una richiesta per volta

  let seen = 0, answered = 0, alive = false, sending = false, queue = []
  async function send(events = []) {
    queue.push(...events)
    if (sending || over) return
    sending = true
    try {
      while (!over && (queue.length || alive || seen !== answered)) {
        alive = false
        await post('/api/screen/input', { seen: answered = seen, events: queue.splice(0, 200) })
      }
    } catch {
      // le immagini si fermano anche loro, e si ricomincia da lì; un tocco vecchio non deve arrivare dopo
      queue = []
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
  canvas.addEventListener('pointerdown', e => {
    if (e.button > 0) return
    e.preventDefault()
    canvas.setPointerCapture(e.pointerId)
    const used = new Set([...fingers.values()].map(f => f.id))
    let id = 0
    while (used.has(id)) id++
    fingers.set(e.pointerId, { id, ...place(e) })
    send([{ t: 'touch', k: fingers.size === 1 ? 'down' : 'more', i: fingers.size - 1, p: points(), at: e.timeStamp }])
  })
  // da qui «indietro» torna indietro nell'app
  root.addEventListener('pointerdown', () => { if (!history.state?.app) history.pushState({ ...history.state, app: true }, '') }, true)
  // il fuoco resta dov'è: la tastiera non deve chiudersi a ogni tocco
  canvas.addEventListener('mousedown', e => e.preventDefault())
  canvas.addEventListener('pointermove', e => {
    const f = fingers.get(e.pointerId)
    if (!f) return
    const all = e.getCoalescedEvents?.() ?? []
    for (const m of all.length ? all : [e]) {
      Object.assign(f, place(m))
      send([{ t: 'touch', k: 'move', p: points(), at: m.timeStamp }])
    }
  })
  const lift = kind => e => {
    if (!fingers.has(e.pointerId)) return
    const i = [...fingers.keys()].indexOf(e.pointerId)
    if (kind === 'up') Object.assign(fingers.get(e.pointerId), place(e))
    send([{ t: 'touch', k: kind === 'cancel' ? 'cancel' : fingers.size === 1 ? 'up' : 'less', i, p: points(), at: e.timeStamp }])
    kind === 'cancel' ? fingers.clear() : fingers.delete(e.pointerId)
  }
  canvas.addEventListener('pointerup', lift('up'))
  canvas.addEventListener('pointercancel', lift('cancel'))
  canvas.addEventListener('contextmenu', e => e.preventDefault())
  canvas.addEventListener('wheel', e => {
    e.preventDefault()
    send([{ t: 'wheel', ...place(e), dx: -e.deltaX / 100, dy: -e.deltaY / 100 }])
  }, { passive: false })

  function backed() {
    history.pushState({ ...history.state, app: true }, '')
    if ($('ask').open) return $('ask').close()
    if (!$('menu').hidden) return shut()
    stop ? send([{ t: 'back' }]) : close()
  }

  // ---------------------------------------------------------------- scrivere

  const clear = () => {
    type.value = REST
    type.setSelectionRange(1, 1)
  }
  clear()
  const text = all => send([...pieces(all)].map(text => ({ t: 'text', text })))
  root.addEventListener('keydown', e => {
    if (e.target !== type && e.target !== canvas || e.isComposing || e.keyCode === 229) return
    const control = e.ctrlKey || e.metaKey
    const key = KEYS.includes(e.key) ? e.key : control && !e.altKey && 'acxzy'.includes(e.key.toLowerCase()) ? e.key.toLowerCase() : null
    if (!key) return
    e.preventDefault()
    send([{ t: 'key', key, ctrl: control, shift: e.shiftKey }])
  })
  type.addEventListener('compositionupdate', e => send([{ t: 'compose', text: e.data }]))
  type.addEventListener('compositionend', e => {
    send([{ t: 'text', text: e.data }])
    clear()
  })
  type.addEventListener('beforeinput', e => {
    if (e.isComposing || e.inputType === 'insertCompositionText') return
    e.preventDefault()
    const key = { deleteContentBackward: 'Backspace', deleteWordBackward: 'Backspace', deleteContentForward: 'Delete', insertLineBreak: 'Enter', insertParagraph: 'Enter' }[e.inputType]
    const said = e.data ?? e.dataTransfer?.getData('text/plain')
    if (key) send([{ t: 'key', key }])
    else if (said && e.inputType.startsWith('insert')) text(said)
    clear()
  })
  type.addEventListener('paste', e => {
    e.preventDefault()
    text(e.clipboardData.getData('text/plain'))
  })
  // se la tastiera si apre o si chiude lo dice la misura, ma chi ne ha una vera non la cambia
  type.addEventListener('blur', () => setTimeout(() => !over && cover(), 250))

  /** Quello che si è copiato nell'app. Senza cifratura il browser lascia scrivere negli appunti solo così, e solo poco dopo un tocco. */
  function put(words) {
    let done = false
    const set = e => {
      e.clipboardData.setData('text/plain', words)
      e.preventDefault()
      e.stopImmediatePropagation()
      done = true
    }
    addEventListener('copy', set, true)
    try { document.execCommand('copy') } catch { /* si chiede un tocco */ }
    removeEventListener('copy', set, true)
    return done
  }
  function take(words) {
    if (put(words)) return say(t('app_copied'))
    say(t('app_take_copy'), { act: [t('copy'), () => {
      if (put(words)) return say(t('app_copied'))
      const box = el('textarea', { class: 'txt pasting', readonly: true, 'aria-label': t('app_take_copy') })
      box.value = words
      question(t('copy'), [box], t('close'), undefined, { no: null })
      box.select()
    }] })
  }

  function paste() {
    const box = el('textarea', { class: 'txt pasting', id: 'pasting' })
    question(t('app_paste'), [el('label', { for: 'pasting' }, t('app_paste_how')), box], t('app_send'), () => text(box.value))
    box.focus()
  }

  function more(from) {
    hush()
    menu(from, [
      { label: t('app_paste'), sign: 'Edit', off: !editing, act: paste },
      document.fullscreenEnabled && { label: t('app_full'), sign: 'Panel', on: !!document.fullscreenElement, act: () => (document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen()).catch(() => {}) },
      null,
      { label: t('app_page'), sign: 'Folder', act: () => choose(false) },
      { label: t('app_sound'), sign: 'Music', off: true },
    ])
  }
}
