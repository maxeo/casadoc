// Al posto di quello del visore: qui dentro la pagina scritta da altri non si può guardare, e quanto è alta lo dice lei (inner.js).
export function fitForeign(foreign, showZoomed, tapped) {
  let tall = 0
  let grown = 0
  let since = 0
  const listen = e => {
    if (!foreign.isConnected) return removeEventListener('message', listen)
    if (e.source !== foreign.contentWindow || typeof e.data !== 'object') return
    const { height, link, at } = e.data ?? {}
    if (typeof link === 'string') parent.postMessage({ what: 'link', values: [link] }, '*')
    if (Number.isFinite(at)) scrollTo({ top: foreign.getBoundingClientRect().top + scrollY + at })
    if (!Number.isFinite(height) || Math.abs(height - tall) < 1) return
    // se cresce con la cornice inseguirla non finirebbe mai: dopo qualche giro il resto scorre dentro
    const now = performance.now()
    if (now - since > 3000) [grown, since] = [0, now]
    if (height > tall && ++grown > 8) return
    tall = Math.min(Math.max(height, 40), 5e6)
    foreign.style.height = `${tall}px`
  }
  addEventListener('message', listen)
}
