// Modificare un testo o una tabella. Il testo sta nell'editor dell'app, nella sua cornice chiusa; salva il telefono, con le sue regole. Se intanto il
// file è cambiato là, non si scrive sopra: si tiene anche questa versione, in un file nuovo.
import { t, el, button, post, say, question, Problem, Out } from './base.js'
import { table } from './table.js'

// i passi sulla tabella che il telefono fa in un salvataggio: se sono di più si salva in più volte
const STEPS = 2000

const FORMATS = [['bold', 'B'], ['italic', 'I'], ['h2', 'H'], ['bullet', '•'], ['task', '☑'], ['quote', '”'], ['link', '🔗']]
const NAMES = { bold: 'bold', italic: 'italic', h2: 'heading', bullet: 'bullet', task: 'task', quote: 'quote', link: 'link_text' }

/** Prepara la modifica di [x] in [stage], coi suoi pulsanti in [own]; [renamed] quando si passa a un file nuovo, [leave] per uscire. */
export async function editor(x, { stage, own, renamed, leave }) {
  let d = await post('/api/edit', { at: x.at })
  let sheet = null
  let frame = null
  let dirty = false
  let text = null
  let version = 0
  let saving = null
  let sent = null
  let ready = false

  const state = el('span', { class: 'dim', role: 'status' })
  const save = button(t('save'), () => made.save(), { sign: 'Save', kind: 'main', key: 'Ctrl+S' })
  const undo = button(t('undo_step'), () => sheet ? sheet.undo() : run('undo'), { sign: 'Undo', bare: true, off: true })
  const redo = button(t('redo'), () => sheet ? sheet.redo() : run('redo'), { sign: 'Redo', bare: true, off: true })
  const run = (name, ...values) => {
    frame?.contentWindow.postMessage({ run: name, values }, '*')
    if (name !== 'send') enter()
  }
  // sulla cornice che ce l'ha già il fuoco non arriverebbe
  const enter = () => {
    frame?.blur()
    frame?.focus()
  }
  const touched = on => {
    dirty = on
    save.disabled = !on
    state.textContent = on ? t('not_saved') : ''
  }
  const steps = (canUndo, canRedo) => {
    undo.disabled = !canUndo
    redo.disabled = !canRedo
  }

  function put() {
    frame = sheet = text = null
    ready = false
    steps(false, false)
    touched(false)
    const mark = /\.(md|markdown)$/i.test(x.name) || x.kind === 'document'
    const formats = mark && !d.table ? FORMATS.map(([name, sign]) => {
      const b = el('button', { type: 'button', class: 'b icon plain wide', title: t(NAMES[name]), 'aria-label': t(NAMES[name]), 'aria-pressed': 'false', onclick: () => run('format', name) }, sign)
      b.dataset.format = name
      return b
    }) : []
    // una tabella si può scrivere anche come testo
    const other = d.table || d.asText ? [button(t(d.table ? 'as_text' : 'table'), () => turn(!!d.table), { sign: d.table ? 'Words' : 'Grid', short: true })] : []
    if (d.table) {
      sheet = table(d.table, { changed: () => touched(sheet.steps().length > 0), steps })
      stage.replaceChildren(sheet.element)
      own.replaceChildren(undo, redo, ...other, state, save)
    } else {
      frame = el('iframe', { title: x.name, sandbox: 'allow-scripts', src: `/view/${d.id}/` })
      stage.replaceChildren(frame)
      own.replaceChildren(undo, redo, ...formats, button(t('find'), () => run('search'), { sign: 'Search', bare: true, key: 'Ctrl+F' }), ...other, state, save)
    }
  }

  async function turn(asText) {
    if (dirty && !await question(t('leave_title'), [el('p', {}, t('leave_text', x.name))], t('leave_anyway'), undefined, { bad: true, no: t('stay') })) return enter()
    try {
      gone()
      d = { ...await post('/api/edit', { at: x.at, text: asText }), asText }
      put()
    } catch (e) {
      if (e instanceof Problem) say(e.message, { bad: true })
      else if (!(e instanceof Out)) throw e
    }
  }

  // l'editor manda il testo un attimo dopo che si è scritto: prima di salvare lo si chiede subito
  const latest = () => sheet ? null : new Promise(done => {
    sent = done
    run('send')
  })

  async function keep(both) {
    if (!sheet) await latest()
    const at = version
    const body = sheet ? { steps: sheet.steps().slice(0, STEPS), separator: d.table.separator } : { text: text ?? '' }
    if (!sheet && text == null) return {}
    const r = await post('/api/save', { at: x.at, digest: d.digest, ...body, ...(both && { both: true, base: d.base }) })
    if (r.conflict) return r
    Object.assign(d, { digest: r.digest, base: r.base })
    sheet?.saved(body.steps.length)
    // scritto ancora mentre si salvava
    touched(sheet ? sheet.steps().length > 0 : version !== at)
    if (r.at) renamed(x = { ...x, at: r.at, name: r.name })
    if (body.steps?.length === STEPS && sheet?.steps().length) return { ...r, ...await keep(false) }
    return r
  }

  const made = {
    changed: () => dirty,
    /** Chiusa una domanda si continua a scrivere: nella cornice non tutti i browser ci tornano da soli. */
    again: enter,
    shown: () => sheet ? sheet.focus() : enter(),
    async save() {
      if (saving || !dirty) return
      saving = true
      save.disabled = true
      state.textContent = t('saving')
      try {
        const r = await keep(false)
        if (r.conflict) {
          touched(true)
          let kept = null
          if (await question(t('clash_title'), [el('p', {}, t('clash', x.name))], t('keep_two'), async () => { kept = await keep(true) }, { no: t('stay') })) say(t('kept', kept.name))
          enter()
        } else if (!dirty) state.textContent = t('saved')
      } catch (e) {
        touched(true)
        if (e instanceof Problem) say(`${t('not_saved')}. ${e.message}`, { bad: true })
        else if (!(e instanceof Out)) throw e
      } finally {
        saving = null
      }
    },
    /** Un messaggio dalla cornice dell'editor. */
    told(e) {
      if (!frame || e.source !== frame.contentWindow) return
      const [value] = e.data.values
      if (e.data.what === 'text' && typeof value === 'string') {
        if (value === text || text == null && value === d.base.replace(/\r\n?/g, '\n')) return
        text = value
        version++
        touched(true)
      }
      if (e.data.what === 'state' && value) {
        // appena pronto si scrive subito: il fuoco dato prima che ci fosse la pagina è andato perso
        if (!ready) {
          ready = true
          if (document.activeElement === frame || document.activeElement === document.body) enter()
        }
        steps(!!value.undo, !!value.redo)
        for (const b of own.querySelectorAll('[data-format]')) b.setAttribute('aria-pressed', Array.isArray(value.formats) && value.formats.includes(b.dataset.format))
      }
      if (e.data.what === 'sent') sent?.()
      if (e.data.what === 'key' && value === 'save') made.save()
      if (e.data.what === 'key' && value === 'close') leave()
    },
    gone,
  }
  function gone() {
    if (d.id) post('/api/close', { id: d.id }).catch(() => {})
    d.id = null
  }
  put()
  return made
}
