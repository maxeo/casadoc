// I pezzi dei pannelli: cursori, scelte, interruttori, colori. Ognuno ha un nome suo, in `data-k`: quando il pannello si ridisegna chi ci stava sopra ci resta.
import { t, el, question } from '/base.js'
import { icon, button } from './icons.js'

const formats = {}
export const number = (v, digits = 0) => (formats[t('lang') + digits] ??= new Intl.NumberFormat(t('lang'), { maximumFractionDigits: digits })).format(v)
export const percent = v => t('percent', number(v * 100))
export const degrees = digits => v => t('degrees', number(v, digits))

/** Mette [inside] dentro [box] al posto di quello che c'era, lasciando il cursore della tastiera e lo scorrimento dov'erano. */
export function swap(box, ...inside) {
  const at = box.contains(document.activeElement) ? document.activeElement.closest('[data-k]')?.dataset.k : null
  const down = [...box.querySelectorAll('.scroll[data-k]')].map(x => [x.dataset.k, x.scrollTop])
  const top = box.scrollTop
  box.replaceChildren(...inside.flat().filter(Boolean))
  box.scrollTop = top
  const find = k => box.querySelector(`[data-k="${CSS.escape(k)}"]`)
  for (const [k, y] of down) if (find(k)) find(k).scrollTop = y
  if (at) (find(at) ?? box.querySelector('button:not(:disabled), input:not(:disabled), [tabindex]'))?.focus({ preventScroll: true })
}

export const hint = text => el('p', { class: 'hint' }, text)
export const part = text => el('h3', {}, text)
export const row = (...inside) => el('div', { class: 'row wrap' }, ...inside)

/**
 * Un cursore da [from] a [to]. [live] riceve ogni valore mentre si muove, [done] l'ultimo, una volta sola. [zero] è il valore di partenza: due clic sul nome
 * ci tornano. [shown] come si scrive.
 */
export function slider(k, label, { from = 0, to = 1, value, zero = from, step = (to - from) / 200, shown = percent, live = () => {}, done = () => {} }) {
  const out = el('output', {})
  const field = el('input', { type: 'range', min: from, max: to, step, 'data-k': k, 'aria-label': label })
  const at = v => `${(v - from) / (to - from) * 100}%`
  const show = () => {
    const v = +field.value
    out.textContent = shown(v)
    field.setAttribute('aria-valuetext', out.textContent)
    field.style.setProperty('--p', at(v))
  }
  field.value = value
  field.style.setProperty('--z', at(Math.min(to, Math.max(from, zero))))
  show()
  let moved = false
  field.addEventListener('input', () => {
    moved = true
    show()
    live(+field.value)
  })
  const finish = () => {
    if (!moved) return
    moved = false
    done(+field.value)
  }
  field.addEventListener('change', finish)
  // se i comandi si spengono mentre lo si tiene, quello che si è fatto vale
  field.addEventListener('blur', finish)
  const name = el('span', { title: t('reset') }, label)
  name.addEventListener('dblclick', () => {
    field.value = zero
    moved = true
    show()
    finish()
  })
  return el('label', { class: 'sl' }, name, out, field)
}

/** Una scelta fra poche, `[valore, nome, icona, spenta, di nuovo]`; con l'ultimo si può premere anche quella di adesso. */
const choice = (kind, each) => (k, label, all, now, pick) => {
  const box = el('div', { class: kind, role: 'radiogroup', 'aria-label': label })
  const go = (v, again) => (again || v !== now) && pick(v)
  const some = all.some(([v]) => v === now)
  for (const [i, [v, name, sign, off, again]] of all.entries()) box.append(el('button', { type: 'button', role: 'radio', class: each, 'data-k': `${k}:${v}`, 'aria-checked': `${v === now}`, tabindex: v === now || !some && !i ? 0 : -1, disabled: off, onclick: () => go(v, again) },
    sign && icon(sign), name))
  box.addEventListener('keydown', e => arrows(box, e))
  return box
}
/** Fra i pulsanti di una scelta ci si muove con le frecce. */
export function arrows(box, e) {
  const by = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key]
  if (!by || e.ctrlKey || e.altKey || e.metaKey) return
  const all = [...box.querySelectorAll('[role=radio]:not(:disabled)')]
  const i = all.indexOf(e.target.closest('[role=radio]'))
  if (i < 0) return
  e.preventDefault()
  e.stopPropagation()
  const to = all[(i + by + all.length) % all.length]
  to.focus()
  to.click()
}
export const chips = choice('chips', 'chip')
export const seg = choice('seg', null)

export const toggle = (k, label, detail, on, pick) => el('button', { type: 'button', role: 'switch', class: 'sw', 'data-k': k, 'aria-checked': `${!!on}`, onclick: () => pick(!on) }, el('span', { class: 'grow' }, label, detail && el('small', {}, detail)), el('i', {}))

/** Una riga che fa qualcosa. */
export const line = (k, sign, label, detail, click, off) => el('button', { type: 'button', class: 'line', 'data-k': k, disabled: off, onclick: click }, icon(sign), el('span', { class: 'grow' }, label, detail && el('small', { class: 'dim' }, detail)))
export const small = (k, label, click, more = {}) => button(label, click, { ...more, name: k, kind: `small ${more.kind ?? ''}` })
export const act = (k, sign, label, click, more = {}) => button(label, click, { sign, bare: true, name: k, ...more })

// ---------------------------------------------------------------- colori

export const SWATCHES = [['#ffffff', 'color_white'], ['#000000', 'color_black'], ['#8e8e93', 'color_gray'], ['#ff3b30', 'red'], ['#ff9500', 'color_orange'], ['#ffcc00', 'color_yellow'], ['#34c759', 'green'], ['#00c7be', 'color_teal'], ['#007aff', 'blue'],
  ['#af52de', 'color_purple'], ['#ff2d92', 'color_pink'], ['#8b5a2b', 'color_brown']]
export const hex = n => `#${(n & 0xffffff).toString(16).padStart(6, '0')}`
export const rgb = s => parseInt(s.slice(1), 16)

/** Un colore fra quelli pronti, `[colore, nome]`, o uno qualunque. [now] null: nessuno, e si può scegliere se c'è [none]. [drop]: il pulsante che lo prende dall'immagine. */
export function colors(k, label, now, pick, { none, all = SWATCHES, own = true, drop } = {}) {
  const box = el('div', { class: 'sws', role: 'radiogroup', 'aria-label': label })
  const add = (c, name) => {
    const b = el('button', { type: 'button', role: 'radio', class: c ? null : 'none', 'data-k': `${k}:${c ?? 'none'}`, 'aria-label': name, title: name, 'aria-checked': `${c === now}`, onclick: () => c !== now && pick(c) })
    if (c) b.style.setProperty('--c', c)
    box.append(b)
  }
  if (none) add(null, none)
  if (now && all.every(([c]) => c !== now)) add(now, t('color_own'))
  for (const [c, name] of all) add(c, t(name))
  for (const b of box.children) b.tabIndex = b.getAttribute('aria-checked') === 'true' || box.firstChild === b && !box.querySelector('[aria-checked=true]') ? 0 : -1
  box.addEventListener('keydown', e => arrows(box, e))
  return el('div', { class: 'row wrap' }, box, own && small(`${k}:own`, t('color_other'), async () => {
    const c = await mix(now ?? '#ff3b30')
    if (c) pick(c)
  }), drop)
}

/** Un colore qualunque: tinta, saturazione e luce, o scritto. */
async function mix(start) {
  let [h, s, v] = toHsv(start)
  const shown = el('div', { class: 'mixed' })
  const field = el('input', { class: 'txt num', maxlength: 7, 'aria-label': t('color'), spellcheck: 'false' })
  const sliders = el('div', {})
  const show = typed => {
    const c = fromHsv(h, s, v)
    shown.style.backgroundColor = c
    if (!typed) field.value = c
  }
  const rows = () => sliders.replaceChildren(slider('mix-h', t('hue_value'), { to: 360, value: h, step: 1, shown: degrees(0), live: x => { h = x; show() } }), slider('mix-s', t('saturation'), { value: s, step: 0.01, live: x => { s = x; show() } }),
    slider('mix-v', t('light_value'), { value: v, step: 0.01, live: x => { v = x; show() } }))
  field.addEventListener('input', () => {
    if (!/^#[0-9a-f]{6}$/i.test(field.value)) return
    ;[h, s, v] = toHsv(field.value)
    rows()
    show(true)
  })
  rows()
  show()
  return await question(t('color_own'), [el('div', { class: 'row' }, shown, field), sliders], t('done')) ? fromHsv(h, s, v) : null
}

function toHsv(c) {
  const [r, g, b] = [16, 8, 0].map(n => (rgb(c) >> n & 255) / 255)
  const most = Math.max(r, g, b)
  const d = most - Math.min(r, g, b)
  const h = !d ? 0 : most === r ? (g - b) / d % 6 : most === g ? (b - r) / d + 2 : (r - g) / d + 4
  return [(h * 60 + 360) % 360, most ? d / most : 0, most]
}
function fromHsv(h, s, v) {
  const part = n => {
    const k = (n + h / 60) % 6
    return Math.round((v - v * s * Math.max(0, Math.min(k, 4 - k, 1))) * 255)
  }
  return hex(part(5) << 16 | part(3) << 8 | part(1))
}
