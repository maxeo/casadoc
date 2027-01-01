// Le caselle di un CSV. Di una tabella lunga ci sono sulla pagina solo le righe che si vedono, più qualcuna. Al telefono si mandano i passi fatti,
// non la tabella: quello che non si è toccato nel file resta scritto com'era.
import { t, el, button, menu, say } from './base.js'

const HEIGHT = 34
const MORE = 15
// quanto può crescere, per il telefono: una tabella più grande non si riaprirebbe a caselle
const CELLS = 20_000
const COLUMNS = 100

/** [changed] a ogni passo, [steps] dice se si può annullare e ripetere. */
export function table({ rows: read }, { changed, steps: can }) {
  // com'era all'ultimo salvataggio, i passi fatti da allora e quelli annullati
  let base = read
  let done = []
  let undone = []
  let rows = copy(read)
  let from = -1
  let at = [0, 0]
  const columns = () => rows[0]?.length ?? 0

  const heads = el('div', { class: 'line head', role: 'row' })
  const body = el('div', { class: 'cells', role: 'rowgroup' })
  const element = el('div', { class: 'sheet scroll', role: 'grid', 'aria-label': t('table') }, heads, body)

  function apply(list, s) {
    const [what, a, b, text] = s
    if (what === 'set') {
      while (list[a].length <= b) for (const r of list) r.push('')
      list[a][b] = text
    } else if (what === 'row') list.splice(a, 0, Array(Math.max(1, list[0]?.length ?? 1)).fill(''))
    else if (what === 'column') list.length ? list.forEach(r => r.splice(a, 0, '')) : list.push([''])
    else if (what === 'no_row') list.splice(a, 1)
    else if (what === 'no_column') {
      list.forEach(r => r.splice(a, 1))
      if (!list[0].length) list.length = 0
    }
  }
  function act(...s) {
    const [r, c] = [rows.length + (s[0] === 'row'), columns() + (s[0] === 'column')]
    if ((s[0] === 'row' || s[0] === 'column') && (c > COLUMNS || r * c > CELLS)) return say(t('table_full'), { bad: true })
    done.push(s)
    undone = []
    apply(rows, s)
    told(s[0] !== 'set')
  }
  function told(shape) {
    can(done.length > 0, undone.length > 0)
    changed()
    if (shape) draw(true)
  }
  function again() {
    rows = copy(base)
    for (const s of done) apply(rows, s)
    told(true)
  }

  const letter = n => (n >= 26 ? letter(Math.floor(n / 26) - 1) : '') + String.fromCharCode(65 + n % 26)

  function draw(all) {
    element.setAttribute('aria-rowcount', rows.length + 1)
    element.setAttribute('aria-colcount', columns())
    if (all) {
      from = -1
      element.style.setProperty('--columns', columns())
      heads.replaceChildren(el('span', { class: 'corner' }), ...Array.from({ length: columns() }, (_, c) => el('button', { type: 'button', role: 'columnheader', title: t('column', letter(c)), onclick: e => menu(e.currentTarget, ofColumn(c)) }, letter(c))))
      body.style.height = `${rows.length * HEIGHT}px`
    }
    if (!rows.length || !columns()) return body.replaceChildren(el('p', { class: 'dim' }, t('table_empty')), button(t('add_row'), () => act('row', 0), { sign: 'Add' }))
    const first = Math.max(0, Math.floor(element.scrollTop / HEIGHT) - MORE)
    if (first === from) return
    // si ridisegna solo quando si è vicini al bordo di quello che c'è
    if (from >= 0 && Math.abs(first - from) < MORE / 2) return
    from = first
    const last = Math.min(rows.length, first + Math.ceil((element.clientHeight || 800) / HEIGHT) + MORE * 2)
    const held = body.contains(document.activeElement)
    body.replaceChildren(...Array.from({ length: last - first }, (_, i) => line(first + i)))
    if (held) cell(...at)?.focus({ preventScroll: true })
  }

  function line(r) {
    const e = el('div', { class: 'line', role: 'row', 'aria-rowindex': r + 2 }, el('button', { type: 'button', role: 'rowheader', title: t('row', r + 1), onclick: e => menu(e.currentTarget, ofRow(r)) }, `${r + 1}`), ...rows[r].map((text, c) => {
      const f = el('textarea', { rows: 1, spellcheck: 'false', 'aria-label': t('cell', letter(c) + (r + 1)), tabindex: r === at[0] && c === at[1] ? 0 : -1 })
      f.value = text
      f.dataset.at = `${r},${c}`
      return el('div', { role: 'gridcell' }, f)
    }))
    e.style.top = `${r * HEIGHT}px`
    return e
  }
  const cell = (r, c) => body.querySelector(`[data-at="${r},${c}"]`)
  const placeOf = e => e.target.dataset?.at?.split(',').map(Number)

  function go(r, c) {
    r = Math.max(0, Math.min(rows.length - 1, r))
    c = Math.max(0, Math.min(columns() - 1, c))
    const up = r * HEIGHT
    if (up < element.scrollTop) element.scrollTop = up
    else if (up + HEIGHT * 2 > element.scrollTop + element.clientHeight) element.scrollTop = up + HEIGHT * 2 - element.clientHeight
    draw()
    at = [r, c]
    const f = cell(r, c)
    f?.focus()
    f?.select()
  }

  const ofRow = r => [{ sign: 'Up', label: t('row_above'), act: () => act('row', r) }, { sign: 'Down', label: t('row_below'), act: () => act('row', r + 1) }, null, { sign: 'Trash', label: t('row_delete'), bad: true, act: () => act('no_row', r) }]
  const ofColumn = c => [{ sign: 'Left', label: t('column_left'), act: () => act('column', c) }, { sign: 'Right', label: t('column_right'), act: () => act('column', c + 1) }, null, { sign: 'Trash', label: t('column_delete'), bad: true, act: () => act('no_column', c) }]

  body.addEventListener('focusin', e => {
    const p = placeOf(e)
    if (!p) return
    cell(...at)?.setAttribute('tabindex', -1)
    at = p
    e.target.tabIndex = 0
    e.target.was = e.target.value
  })
  body.addEventListener('input', e => {
    const p = placeOf(e)
    if (!p) return
    // scrivendo in una casella il passo è uno solo
    const last = done.at(-1)
    if (last?.[0] === 'set' && last[1] === p[0] && last[2] === p[1] && e.target.typing) {
      last[3] = rows[p[0]][p[1]] = e.target.value
      undone = []
      told()
    } else act('set', ...p, e.target.value)
    e.target.typing = true
  })
  body.addEventListener('focusout', e => { e.target.typing = false })
  body.addEventListener('keydown', e => {
    const p = placeOf(e)
    if (!p) return
    const f = e.target
    const [r, c] = p
    const whole = f.selectionStart === 0 && f.selectionEnd === f.value.length
    const edge = { ArrowLeft: whole || f.selectionEnd === 0, ArrowRight: whole || f.selectionStart === f.value.length, ArrowUp: !f.value.slice(0, f.selectionStart).includes('\n'), ArrowDown: !f.value.slice(f.selectionEnd).includes('\n') }
    const to = { ArrowLeft: [r, c - 1], ArrowRight: [r, c + 1], ArrowUp: [r - 1, c], ArrowDown: [r + 1, c], Enter: [r + (e.shiftKey ? -1 : 1), c] }[e.key]
    const key = (e.ctrlKey || e.metaKey) && e.key.toLowerCase()
    if (key === 'z' || key === 'y') {
      e.preventDefault()
      return key === 'y' || e.shiftKey ? self.redo() : self.undo()
    }
    if (e.key === 'Escape' && f.value !== f.was && f.typing) {
      e.preventDefault()
      e.stopPropagation()
      return self.undo()
    }
    if (e.key === 'Enter' && e.altKey) {
      e.preventDefault()
      f.setRangeText('\n', f.selectionStart, f.selectionEnd, 'end')
      return f.dispatchEvent(new Event('input', { bubbles: true }))
    }
    if (!to || e.isComposing || e.ctrlKey || e.metaKey || e.altKey || e.shiftKey && e.key !== 'Enter' || edge[e.key] === false) return
    e.preventDefault()
    go(...to)
  })
  element.addEventListener('scroll', () => draw(), { passive: true })
  new ResizeObserver(() => {
    from = -1
    draw()
  }).observe(element)

  const self = {
    element,
    steps: () => done,
    undo() {
      if (!done.length) return
      undone.push(done.pop())
      again()
    },
    redo() {
      if (!undone.length) return
      done.push(undone.pop())
      again()
    },
    /** I primi [count] passi adesso sono nel file: da lì in poi si ricomincia. */
    saved(count) {
      const rest = done.slice(count)
      for (const s of done.slice(0, count)) apply(base, s)
      base = copy(base)
      done = rest
      undone = []
      can(done.length > 0, false)
    },
    focus: () => rows.length && columns() ? go(0, 0) : element.querySelector('button')?.focus(),
  }
  draw(true)
  return self
}
const copy = rows => rows.map(r => [...r])
