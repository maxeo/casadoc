// Dalla pagina dei file agli editor: aggiunge «Modifica» ai file che si possono aprire.
import { t, el, tools, when, extensionOf, guard, read, question, day } from '/base.js'
import { here } from '/files.js'
import { KEY } from './open.js'

const LAYERED = new Set(['psd', 'psb', 'ora', 'xcf', 'kra', 'pcraft'])
// quelli che l'app non sa cambiare: disegni, immagini che si muovono, raw
const NOT = new Set(['svg', 'gif', 'ico', 'dng', 'cr2', 'cr3', 'nef', 'arw', 'raf', 'orf', 'rw2', 'pef', 'srw'])

const photo = x => !x.folder && (LAYERED.has(extensionOf(x.name)) || x.kind === 'photos' && !NOT.has(extensionOf(x.name)))

const video = x => !x.folder && (x.montage || x.kind === 'videos')

function launch(page, x, project = null) {
  sessionStorage.setItem(KEY, JSON.stringify({ at: project ? null : x.at, project, name: x.name, folder: here.q ? null : here.at, files: true }))
  location.assign(`/edit/${page}.html`)
}

/** Di un video già cominciato a montare si può riprendere il montaggio, invece di farne un altro. */
const montage = guard(async x => {
  const name = x.name.replace(/\.[^.]+$/, '')
  const begun = x.montage ? null : (await read('/api/edit/unfinished')).projects.find(p => !p.document && p.title === name)
  let fresh = !begun
  if (begun && !await question(name, [el('p', {}, t('montage_begun', day(begun.changed, true)))], t('montage_resume'), undefined, { others: [[t('montage_new'), () => { fresh = true }]] })) return
  launch('video', x, fresh ? null : begun.project)
})

// i nomi sono nella lingua del telefono, che si sa solo da entrati
when('in', () => {
  const add = (edits, fits, open) => tools.some(x => x.edits === edits) || tools.push({ edits, icon: 'Edit', get label() { return t('edit') }, fits, open })
  add('photo', photo, x => launch('photo', x))
  add('video', video, montage)
})

// gli spartiti non hanno un suono da tagliare
const SCORES = new Set(['mid', 'midi', 'imy', 'ota', 'xmf', 'mxmf', 'rtttl', 'rtx'])
const audio = x => !x.folder && x.kind === 'audio' && !SCORES.has(extensionOf(x.name))
when('in', () => {
  if (!tools.some(x => x.edits === 'audio')) tools.push({ edits: 'audio', icon: 'Wave', get label() { return t('cut_audio') }, fits: audio, open: x => launch('audio', x) })
})
