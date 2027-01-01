// «Aggiungi foto»: dal telefono, o da questo computer. Serve anche a chi aggiunge pezzi a un montaggio.
import { t, menu, guard, extensionOf } from '/base.js'
import { edit, run, limits } from './shell.js'
import { fromPhone, fromHere, rise } from './pick.js'

const photos = x => x.kind === 'photos' && extensionOf(x.name) !== 'svg'

/** I file del computer salgono nella cartella di quello che è aperto; dà i loro posti, o niente se si lascia perdere. */
export async function lift(files) {
  // di una bozza non sempre si sa la cartella: la si sceglie una volta
  edit.folder ??= await fromPhone(t('edit_where'), { folder: true })
  return edit.folder && rise(files, edit.folder)
}

/** Un menu vicino a [from] per scegliere al più [many] file; [use] riceve i loro posti. [fits] e [accept] dicono quali, sul telefono e qui. */
export function add(from, many, use, { title = t('add_photo'), fits = photos, accept = 'image/*' } = {}) {
  const phone = guard(async () => {
    const all = await fromPhone(title, { fits, many, start: edit.folder })
    if (all?.length) await use(all)
  })
  const here = guard(async () => {
    const files = await fromHere(accept, many)
    const all = files.length && await lift(files)
    if (all?.length) await use(all)
  })
  menu(from, [{ sign: 'Phone', label: t('edit_from_phone'), act: phone }, { sign: 'Upload', label: t('edit_from_here'), act: here }])
}

const stack = files => run('add-pictures', { files, over: edit.state.selected })
/** Foto in più, ognuna su un livello suo. */
export const addPictures = from => add(from, limits('add-pictures', 'files').most, stack)
/** Le foto trascinate qui dal computer. */
export const dropped = guard(async files => {
  const all = files.filter(f => f.type.startsWith('image/')).slice(0, limits('add-pictures', 'files').most)
  const up = all.length && await lift(all)
  if (up?.length) await stack(up)
})
