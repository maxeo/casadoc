// L'unico script che parte in una pagina scritta da altri.
(() => {
  const say = what => parent.postMessage(what, '*')
  const measure = () => document.body && say({ height: Math.max(document.documentElement.offsetHeight, document.body.scrollHeight) })
  addEventListener('DOMContentLoaded', () => {
    measure()
    new ResizeObserver(measure).observe(document.body)
  })
  addEventListener('load', measure)
  addEventListener('click', e => {
    const a = e.target.closest?.('a[href], area[href]')
    if (!a) return
    e.preventDefault()
    const to = a.getAttribute('href')
    if (!to.startsWith('#')) return say({ link: a.href })
    const target = document.getElementById(decodeURIComponent(to.slice(1))) ?? document.getElementsByName(to.slice(1))[0]
    if (target) say({ at: target.getBoundingClientRect().top + scrollY })
  }, true)
})()
