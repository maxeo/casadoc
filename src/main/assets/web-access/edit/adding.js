// «Aggiungi foto»: dal telefono, o da questo computer. Serve anche a chi aggiunge pezzi a un montaggio.
import { t, menu, guard, extensionOf } from '/base.js'
import { edit, limits } from './shell.js'
import { fromPhone, fromHere, rise } from './pick.js'

const photos = x => x.kind === 'photos' && extensionOf(x.name) !== 'svg'

/** Un menu vicino a [from] per scegliere al più [many] file; [use] riceve i loro posti. [fits] e [accept] dicono quali, sul telefono e qui. */
export function add(from, many, use, { title = t('add_photo'), fits = photos, accept = 'image/*' } = {}) {
  const phone = guard(async () => {
    const all = await fromPhone(title, { fits, many, start: edit.folder })
    if (all?.length) await use(all)
  })
  const here = guard(async () => {
    const files = await fromHere(accept, many)
    if (!files.length) return
    // di una bozza non si sa la cartella: la si sceglie una volta
    edit.folder ??= await fromPhone(t('edit_where'), { folder: true })
    if (!edit.folder) return
    const all = await rise(files, edit.folder)
    if (all?.length) await use(all)
  })
  menu(from, [{ sign: 'Phone', label: t('edit_from_phone'), act: phone }, { sign: 'Upload', label: t('edit_from_here'), act: here }])
}
export const mostPictures = () => limits('add-pictures', 'files').most
