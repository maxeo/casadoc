// Entrare: il codice da inquadrare, la password o la richiesta al telefono. E uscire.
import { $, my, t, el, button, read, post, pause, letGo, tab } from './base.js'

let doorRun = 0
const visible = () => document.hidden ? new Promise(done => document.addEventListener('visibilitychange', done, { once: true })).then(visible) : null

/** Non si è più dentro: di quello che si vedeva non resta niente, salvo quello che si stava scrivendo o caricando, che aspetta il rientro. */
my.out = message => {
  my.sign = null
  tab.clear()
  letGo('out')
  start(message)
}

export async function start(message) {
  const run = ++doorRun
  let state
  try {
    state = await read('/api/state')
  } catch (e) {
    door(run, null, e.message || message)
    return
  }
  if (run !== doorRun) return
  my.texts = state.texts
  document.documentElement.lang = my.texts.lang
  if (state.inside) enter(state.sign)
  else {
    // scollegati mentre la pagina era chiusa
    tab.clear()
    door(run, state, message)
  }
}

function enter(sign) {
  doorRun++
  my.sign = sign
  $('door').hidden = true
  $('door').replaceChildren()
  $('site').hidden = false
  letGo('in')
}

function doorShow(...inside) {
  $('site').hidden = true
  $('door').hidden = false
  $('door').replaceChildren(el('img', { src: '/icon.svg', alt: '', width: 56, height: 56 }), ...inside)
}

const said = text => el('p', { role: 'status' }, text ?? '')

function door(run, state, message) {
  const retry = () => start()
  if (!state) return doorShow(el('h1', {}, 'CasaDoc'), said(message ?? ''), button(my.texts.retry ?? '↻', retry, { kind: 'main' }))
  // la password è bloccata: resta il codice, se il telefono lo sa inquadrare
  if (state.shut && !state.scan) return doorShow(el('h1', {}, 'CasaDoc'), said(t('shut')), button(t('retry'), retry, { kind: 'main' }))
  const inside = []
  const canvas = state.scan ? el('canvas', { role: 'img', 'aria-label': t('code') }) : null
  if (canvas) inside.push(el('h1', {}, t('scan')), canvas, el('p', { class: 'dim' }, t('scan_how')))
  else inside.push(el('h1', {}, 'CasaDoc'))
  const status = said(message ?? (state.shut ? t('shut') : ''))
  inside.push(status)
  let asked = false
  if (state.password && !state.shut) {
    const field = el('input', { type: 'password', class: 'txt', id: 'password', maxlength: 100, autocomplete: 'current-password', required: true })
    const show = el('input', { type: 'checkbox', id: 'show', onchange: e => { field.type = e.target.checked ? 'text' : 'password' } })
    const go = el('button', { class: 'b main' }, t('enter'))
    const form = el('form', { onsubmit: async e => {
      e.preventDefault()
      go.disabled = true
      try {
        const r = await post('/api/login', { password: field.value })
        if (r.sign) return enter(r.sign)
        if (r.shut) return start()
        status.textContent = t(r.slow ? 'slow' : 'wrong')
        field.select()
      } catch (e) {
        status.textContent = e.message
      } finally {
        go.disabled = false
      }
    } }, el('label', { for: 'password' }, t('password')), field, el('label', { class: 'row' }, show, t('show')), go)
    if (canvas) {
      form.hidden = true
      const open = button(t('use_password'), () => {
        open.remove()
        form.hidden = false
        field.focus()
      })
      inside.push(open)
    }
    inside.push(form)
  } else if (state.open) {
    const ask = button(t('ask'), async () => {
      ask.disabled = true
      try {
        const r = await post('/api/ask')
        if (r.number == null) {
          status.textContent = t('later')
          ask.disabled = false
          return
        }
        asked = true
        ask.replaceWith(el('p', { class: 'number' }, String(r.number)))
        status.textContent = t('asked', r.number)
      } catch (e) {
        status.textContent = e.message
        ask.disabled = false
      }
    }, { kind: 'main' })
    inside.push(ask)
  } else if (!canvas) status.textContent = t('need_password')
  inside.push(el('p', { class: 'dim' }, t('insecure')))
  doorShow(...inside)
  if (canvas || state.open) knock(run, canvas, status, () => asked).catch(e => {
    if (run === doorRun) door(run, null, e.message)
  })
}

/** Finché si è fuori: un codice nuovo quando il vecchio scade, e ogni secondo si chiede se si è entrati. */
async function knock(run, canvas, status, asked) {
  while (run === doorRun) {
    await visible()
    const page = await post('/api/page')
    if (run !== doorRun) return
    if (canvas && page.code) draw(canvas, page.code)
    while (run === doorRun) {
      await pause(1000)
      if (run !== doorRun) return
      const r = await post('/api/claim')
      if (run !== doorRun) return
      if (r.sign) return enter(r.sign)
      if (r.refused) return start(t('refused'))
      // chi aveva chiesto e non ha avuto risposta ricomincia da capo
      if (r.gone && asked()) return start(t('later'))
      if (r.gone) break
    }
  }
}

function draw(canvas, rows) {
  const edge = 4
  canvas.width = rows[0].length + edge * 2
  canvas.height = rows.length + edge * 2
  const g = canvas.getContext('2d')
  g.fillStyle = '#fff'
  g.fillRect(0, 0, canvas.width, canvas.height)
  g.fillStyle = '#000'
  rows.forEach((row, y) => [...row].forEach((c, x) => { if (c === '1') g.fillRect(x + edge, y + edge, 1, 1) }))
}
