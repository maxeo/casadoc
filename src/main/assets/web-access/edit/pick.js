// Scegliere un file da aggiungere: fra quelli del telefono, o da questo computer. Quello del computer prima sale sul telefono, accanto a quello che si sta modificando.
import { $, my, t, el, button, read, post, query, question, say, hush, call, size, yes, Problem } from '/base.js'
import { icon } from './icons.js'

/** Le cartelle del telefono e dei documenti. [fits] dice quali file si possono scegliere, [many] quanti al più; con [folder] si sceglie una cartella. Dà gli `at`, o null. */
export async function fromPhone(title, { fits = () => false, many = 1, folder, start } = {}) {
  const trail = el('div', { class: 'row wrap' })
  const list = el('ul', { class: 'choices scroll', 'aria-label': title })
  const picked = new Map()
  let at = start ?? null
  let turn = 0
  const ready = () => { const b = yes(); if (b) b.disabled = folder ? !at?.includes(':') : !picked.size }
  const go = async to => {
    const mine = ++turn
    at = to
    let r = { items: ['docs', 'phone'].map(x => ({ at: x, name: t(x === 'docs' ? 'documents' : 'phone'), folder: true })), trail: [] }
    if (to) {
      try {
        r = await read('/api/list', { at: to })
      } catch (e) {
        if (!(e instanceof Problem) || mine !== turn) return
        // una cartella che non c'è più
        if (!e.off && to) return go(null)
        return list.replaceChildren(el('li', { class: 't-bad' }, e.message))
      }
      if (mine !== turn) return
    }
    const top = to?.split(':')[0]
    const way = [{ at: null, name: t('places') }, ...(to ? [{ at: top, name: t(top === 'docs' ? 'documents' : 'phone') }] : []), ...r.trail]
    trail.replaceChildren(...way.map((x, i) => i === way.length - 1 ? el('strong', { class: 'cut' }, x.name) : button(x.name, () => go(x.at), { kind: 'plain small' })))
    const shown = r.items.filter(x => x.folder || !folder && fits(x))
    list.replaceChildren(...shown.map(x => el('li', {}, one(x))), ...(shown.length ? [] : [el('li', { class: 'dim' }, t('empty'))]))
    ready()
  }
  const one = x => {
    const b = el('button', { type: 'button', class: 'line', 'aria-pressed': x.folder ? null : `${picked.has(x.at)}` }, icon(x.folder ? 'Folder' : 'Photo'), el('span', { class: 'grow cut' }, x.name), !x.folder && el('small', { class: 'dim num' }, size(x.size)))
    if (x.picture) b.firstChild.replaceWith(el('img', { class: 'mini', src: query('/api/picture', { at: x.at, v: x.modified }), loading: 'lazy', alt: '' }))
    b.addEventListener('click', () => {
      if (x.folder) return go(x.at)
      if (picked.has(x.at)) picked.delete(x.at)
      else {
        if (many === 1) picked.clear()
        if (picked.size < many) picked.set(x.at, x)
      }
      for (const o of list.querySelectorAll('[aria-pressed]')) o.setAttribute('aria-pressed', `${picked.has(o.at)}`)
      ready()
    })
    b.at = x.at
    return b
  }
  const done = question(title, [trail, list], t(folder ? 'done' : 'add'))
  ready()
  go(at)
  if (!await done) return null
  return folder ? at : [...picked.keys()]
}

/** La scelta dei file del computer; [] se non se ne sceglie nessuno. */
export const fromHere = (accept, many) => new Promise(done => {
  const field = el('input', { type: 'file', accept, multiple: many > 1 })
  field.addEventListener('change', () => done([...field.files].slice(0, many)))
  field.addEventListener('cancel', () => done([]))
  field.click()
})

/** Manda [files] sul telefono, nella cartella [at]: dà i posti dove sono finiti, o null se si è smesso. */
export async function rise(files, at) {
  const total = files.reduce((n, f) => n + f.size, 0)
  const bar = el('progress', { max: total || 1, value: 0, 'aria-label': t('uploads') })
  let x = null
  let over = false
  say(t('edit_rising'), { inside: bar, act: [t('cancel'), () => { over = true; x?.abort() }], stay: true })
  const made = []
  let sent = 0
  try {
    await post('/api/room', { at, size: total })
    for (const f of files) {
      const p = await post('/api/part', { at, name: f.name, size: f.size, modified: f.lastModified, how: 'both' })
      const end = over ? 0 : await pour(f, p.id, n => { bar.value = sent + n }, r => { x = r })
      if (over || end !== 200) {
        post('/api/part/drop', { id: p.id }).catch(() => {})
        if (over) return null
        throw new Problem(t(end ? 'failed' : 'off'))
      }
      sent += f.size
      const r = await (await call(query('/api/part', { id: p.id }))).json()
      if (!r.done) throw new Problem(r.error ?? r.stopped ?? t('failed'))
      // il nome può essere cambiato, se ce n'era già uno
      const place = (await read('/api/list', { at })).items.find(i => !i.folder && i.name === r.name)
      if (!place) throw new Problem(t('failed'))
      made.push(place.at)
    }
  } finally {
    if (bar.isConnected) hush()
  }
  return made
}

const pour = (file, id, each, mine) => new Promise(done => {
  const x = new XMLHttpRequest()
  mine(x)
  x.open('POST', query('/api/upload', { id, from: 0 }))
  x.setRequestHeader('Content-Type', 'application/octet-stream')
  x.setRequestHeader('X-CasaDoc', my.sign)
  x.upload.onprogress = e => each(e.loaded)
  x.onloadend = () => done(x.status)
  x.send(file)
})
