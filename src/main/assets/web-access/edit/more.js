// Quello che si aggiunge al montaggio, dal telefono o da questo computer: video, foto, musica, sottotitoli. La voce e le riprese si fanno solo col telefono.
import { t, menu, extensionOf } from '/base.js'
import { run, limits } from './shell.js'
import { add } from './adding.js'
import { bench, making } from './bench.js'

const CAPTIONS = ['srt', 'vtt', 'ass', 'ssa', 'sub']
const still = x => x.kind === 'photos' && !['svg', 'gif'].includes(extensionOf(x.name))
export const filmed = x => x.kind === 'videos' || still(x)
const spoken = x => x.kind === 'audio' || x.kind === 'recordings'
// un audio può stare anche dentro un video
const sounding = x => spoken(x) || x.kind === 'videos'

const pieces = from => add(from, limits('add', 'files').most, files => run('add', { files }), { title: t('add_video'), fits: filmed, accept: 'video/*,image/*' })
/** Una musica o un audio sotto il video, da dove si è. */
export const addSound = from => add(from, 1, files => making('add-sound', { file: files[0], at: bench.at }, 'sound'), { title: t('add_audio'), fits: sounding, accept: 'audio/*,video/*' })
const captions = from => add(from, 1, files => run('add-captions', { file: files[0] }), { title: t('captions_add'), fits: x => CAPTIONS.includes(extensionOf(x.name)), accept: CAPTIONS.map(x => `.${x}`).join() })
/** Un file al posto di [missing], che manca. */
export const replace = missing => add(document.querySelector('[data-k=relink]'), 1, files => run('relink', { missing, file: files[0] }), { title: t('find_file'), fits: x => filmed(x) || sounding(x), accept: 'video/*,image/*,audio/*' })

/** «Aggiungi». */
export function addMenu(from, write) {
  menu(from, [{ sign: 'Film', label: t('edit_add_pieces'), small: t('edit_add_pieces_detail'), act: () => pieces(from) }, { sign: 'Music', label: t('add_audio'), small: t('add_audio_detail'), act: () => addSound(from) }, { sign: 'Document', label: t('captions_add'), small: t('captions_detail'), act: () => captions(from) },
    { sign: 'Edit', label: t('title_text'), key: 'T', act: write }])
}
/** I file trascinati qui dal computer: video e foto in fondo, un audio dove si è. */
export async function bring(files, lift) {
  const seen = files.filter(f => /^(video|image)\//.test(f.type)).slice(0, limits('add', 'files').most)
  const sound = files.find(f => f.type.startsWith('audio/'))
  const all = [...seen, ...(sound ? [sound] : [])]
  const up = all.length && await lift(all)
  if (!up) return
  if (seen.length) await run('add', { files: up.slice(0, seen.length) })
  if (sound) await making('add-sound', { file: up.at(-1), at: bench.at }, 'sound')
}
