'use strict'
// Nella cornice chiusa, prima del visore o dell'editor dell'app: fa le veci del telefono (window.host) e parla con la pagina a messaggi. Di qui
// passano solo notizie e comandi: la pagina non si fida di quello che riceve, e qui non arriva niente della sessione.
;(() => {
  // nessuna strada verso la rete oltre a quelle che la regola della pagina controlla
  for (const name of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'WebTransport']) {
    try {
      Object.defineProperty(window, name, { value: undefined })
    } catch { /* non c'è */ }
  }
  // Firefox lo chiama in un altro modo
  document.caretRangeFromPoint ??= (x, y) => {
    const at = document.caretPositionFromPoint?.(x, y)
    if (!at) return null
    const range = document.createRange()
    range.setStart(at.offsetNode, at.offset)
    return range
  }
  const tell = (what, ...values) => parent.postMessage({ what, values }, '*')
  const nothing = () => {}
  let info = null
  let words = ''

  // ---------------------------------------------------------------- il visore

  // la ricerca del browser, per i formati che non cercano da sé
  const find = (back, first) => {
    if (first) getSelection().removeAllRanges()
    const found = words && window.find(words, false, back, true)
    tell('found', found ? document.body.innerText.toLowerCase().split(words.toLowerCase()).length - 1 : 0)
  }
  const viewing = {
    begin: () => '',
    opened(json) {
      info = JSON.parse(json)
      tell('opened', info)
    },
    hits: (at, count) => tell('hits', at, count),
    searching: (at, count) => tell('hits', at, count),
    browser: () => find(false, true),
    place: at => tell('place', at),
    picked: index => viewer.mode('', index).then(() => tell('mode', '')),
    attachment: index => tell('attachment', index, info?.attachments[index]?.name ?? ''),
    panel: open => tell('panel', open),
    missing: () => tell('hits', 0, 0),
    tap: nothing, drawn: nothing, zoom: nothing, edit: nothing, letters: nothing, away: nothing, reading: nothing, scroll: nothing,
  }
  const own = () => info.searchable || info.layout === 'sheet'
  const commands = {
    part: index => viewer.part(index),
    sheet: index => viewer.sheet(index),
    fluid: on => viewer.fluid(on),
    mode: name => viewer.mode(name, 0),
    zoom: by => { document.documentElement.style.zoom = by },
    async find(text) {
      words = text
      if (own()) return viewer.find(text)
      if (!text) return getSelection().removeAllRanges()
      await viewer.drawAll()
      find(false, true)
    },
    step: by => own() ? viewer.step(by) : find(by < 0),
  }

  // ---------------------------------------------------------------- l'editor

  const dark = matchMedia('(prefers-color-scheme: dark)')
  const COLORS = [
    { dark: false, sheet: '#ffffff', panel: '#dfe9ed', text: '#10242e', muted: '#4a606b', accent: '#0b6b88', 'on-accent': '#ffffff', line: '#d6e1e6', tint: '#d0edf7' },
    { dark: true, sheet: '#08171f', panel: '#1d3d50', text: '#eaf2f6', muted: '#a3b7c2', accent: '#50c7e9', 'on-accent': '#04202c', line: '#1f3b4b', tint: '#123f52' },
  ]
  const editing = {
    start: () => JSON.stringify(window.began.start),
    words: () => window.began.words,
    colors: () => JSON.stringify(COLORS[+dark.matches]),
    text: text => tell('text', text),
    state: json => tell('state', JSON.parse(json)),
  }
  dark.addEventListener('change', () => window.began && editor.colors())
  addEventListener('focus', () => window.began && document.activeElement === document.body && editor.focus())

  window.host = { ...viewing, ...editing }

  // ---------------------------------------------------------------- la pagina

  addEventListener('message', e => {
    if (e.source !== parent || typeof e.data?.run !== 'string') return
    const { run, values = [] } = e.data
    if (window.began) {
      if (Object.hasOwn(editor, run)) editor[run](...values)
      if (run === 'send') tell('sent')
    } else if (info && Object.hasOwn(commands, run)) commands[run](...values)
  })
  // un collegamento verso fuori lo apre la pagina, che prima chiede
  addEventListener('click', e => {
    const a = e.target.closest?.('a[href]')
    if (!a || e.defaultPrevented || (a.getAttribute('href') ?? '').startsWith('#')) return
    e.preventDefault()
    tell('link', a.href)
  })
  addEventListener('keydown', e => {
    if (e.key === 'Escape' && !e.defaultPrevented) tell('key', 'close')
    const key = (e.ctrlKey || e.metaKey) && !e.altKey && e.key.toLowerCase()
    if (key === 's') {
      e.preventDefault()
      tell('key', 'save')
    }
    if (key === 'f' && !window.began) {
      e.preventDefault()
      tell('key', 'find')
    }
    if (!window.began && info?.layout === 'slides' && document.documentElement.classList.contains('presenting') && ['ArrowRight', 'ArrowLeft', ' '].includes(e.key)) {
      e.preventDefault()
      window.dispatchEvent(new MouseEvent('click', { clientX: e.key === 'ArrowLeft' ? 1 : innerWidth - 1 }))
    }
  })
})()
