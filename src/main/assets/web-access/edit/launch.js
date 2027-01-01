// Dalla pagina dei file agli editor: aggiunge «Modifica» ai file che si possono aprire.
import { t, tools, when, extensionOf } from '/base.js'
import { here } from '/files.js'
import { KEY } from './open.js'

const LAYERED = new Set(['psd', 'psb', 'ora', 'xcf', 'kra', 'pcraft'])
// quelli che l'app non sa cambiare: disegni, immagini che si muovono, raw
const NOT = new Set(['svg', 'gif', 'ico', 'dng', 'cr2', 'cr3', 'nef', 'arw', 'raf', 'orf', 'rw2', 'pef', 'srw'])

const photo = x => !x.folder && (LAYERED.has(extensionOf(x.name)) || x.kind === 'photos' && !NOT.has(extensionOf(x.name)))

function launch(page, x) {
  sessionStorage.setItem(KEY, JSON.stringify({ at: x.at, name: x.name, folder: here.q ? null : here.at, files: true }))
  location.assign(`/edit/${page}.html`)
}

// i nomi sono nella lingua del telefono, che si sa solo da entrati
when('in', () => {
  if (!tools.some(x => x.edits === 'photo')) tools.push({ edits: 'photo', icon: 'Edit', get label() { return t('edit') }, fits: photo, open: x => launch('photo', x) })
})

// gli spartiti non hanno un suono da tagliare
const SCORES = new Set(['mid', 'midi', 'imy', 'ota', 'xmf', 'mxmf', 'rtttl', 'rtx'])
const audio = x => !x.folder && x.kind === 'audio' && !SCORES.has(extensionOf(x.name))
when('in', () => {
  if (!tools.some(x => x.edits === 'audio')) tools.push({ edits: 'audio', icon: 'Wave', get label() { return t('cut_audio') }, fits: audio, open: x => launch('audio', x) })
})
