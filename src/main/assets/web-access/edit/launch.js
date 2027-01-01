// Dalla pagina dei file agli editor: aggiunge «Modifica» ai file che si possono aprire.
import { $, t, el, icon, button, tools, when, extensionOf, guard, read, post, question, day } from '/base.js'
import { here, extras, takes } from '/files.js'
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
  if (!tools.some(x => x.edits === 'audio')) tools.push({ edits: 'audio', icon: 'Wave', get label() { return t('edit_audio') }, fits: audio, open: x => launch('audio', x) })
  if (!extras.length) extras.push({ at: 'tool:audio', sign: 'Wave', get name() { return t('sound_editor') }, open: sounds })
})

function audioPage(what) {
  sessionStorage.setItem(KEY, JSON.stringify({ at: null, project: null, name: '', folder: null, files: true, ...what }))
  location.assign('/edit/audio.html')
}

/** «Editor audio»: gli audio lasciati a metà, e «Nuovo» con uno o più file, del telefono o di questo computer. Il microfono del telefono da qui non si usa. */
const sounds = guard(async () => {
  const left = (await read('/api/edit/unfinished')).sounds
  // un'altra domanda si fa solo quando questa si è chiusa davvero
  const shut = () => new Promise(done => {
    $('ask').addEventListener('close', done, { once: true })
    $('ask').close()
  })
  const row = (sign, name, detail, act) => el('button', { type: 'button', class: 'line', onclick: act }, icon(sign), el('span', { class: 'grow' }, name, detail && el('small', { class: 'dim' }, detail)))
  const from = many => guard(async () => {
    await shut()
    const { fromPhone, fromHere, rise } = await import('./pick.js')
    if (many === 'phone') return begin(await fromPhone(t('sound_new'), { fits: audio, many: 50, start: here.at.includes(':') ? here.at : null }))
    const files = await fromHere('audio/*', 50)
    const folder = files.length && (takes() && here.at.includes(':') ? here.at : await fromPhone(t('edit_where'), { folder: true }))
    if (folder) begin(await rise(files, folder), folder)
  })
  const begin = (all, folder = null) => all?.length && audioPage({ at: all[0], more: all.slice(1), folder })
  const drop = x => guard(async () => {
    await shut()
    if (await question(t('sound_delete_title'), [el('p', {}, t('sound_delete_text', x.title))], t('delete'), () => post('/api/edit/drop', { draft: x.draft }), { bad: true })) sounds()
  })
  question(t('sound_editor'), [
    left.length ? el('ul', { class: 'choices works' }, ...left.map(x => el('li', { class: 'row' }, row('Wave', x.title, day(x.changed, true), () => audioPage({ draft: x.draft, name: x.title })), button(`${t('delete')}: ${x.title}`, drop(x), { sign: 'Trash', bare: true })))) : el('p', { class: 'dim' }, t('sound_works_empty')),
    el('h3', {}, t('new')), row('Phone', t('sound_from_phone'), null, from('phone')), row('Upload', t('edit_from_here'), null, from('here')),
  ], t('close'), undefined, { no: null })
})
