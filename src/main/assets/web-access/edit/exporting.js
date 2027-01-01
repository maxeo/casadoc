// «Esporta»: in che formato, quanto pesa, che cosa si perde. Il file lo fa il telefono, e poi si può scaricare.
import { t, el, question, guard, size } from '/base.js'
import { edit, save } from './shell.js'
import { chips, seg, hint, part, toggle, swap, number } from './controls.js'
import { clock, plan, project } from './bench.js'

const GROUPS = ['VIDEO', 'SOUND', 'PROJECT']
// oltre, una GIF non si può fare: come nell'app
const GIF = 30_000_000
const how = { format: 'MP4', light: false, compact: false }
const nameOf = f => ['MP4_SMALL', 'XMEML', 'FCPXML', 'OTIO'].includes(f) ? t(`saveas_${f.toLowerCase()}`) : f

export const saveAs = guard(async () => {
  const box = el('div', { class: 'pan flat', 'aria-live': 'polite' })
  let all = null
  let turn = 0
  const change = async x => {
    Object.assign(how, x)
    const mine = ++turn
    show()
    const r = await edit.session.ask('formats', { light: how.light ? 1 : 0, compact: how.compact ? 1 : 0 })
    if (mine !== turn) return
    // non è arrivata risposta: si dice, e si può chiudere e riprovare
    if (!r) return swap(box, el('p', { class: 'hint t-warm' }, t('off')))
    all = r
    if (r.formats.length && !r.formats.some(f => f.name === how.format)) how.format = r.formats[0].name
    show()
  }
  const show = () => {
    const yes = box.closest('dialog')?.querySelector('.b.main')
    const f = all?.formats.find(x => x.name === how.format)
    if (yes) yes.disabled = !f?.possible
    if (!all) return swap(box, hint(t('working')))
    if (all.missing) return swap(box, el('p', { class: 'hint t-warm' }, t('studio_missing_export')))
    const warn = text => el('p', { class: 'hint t-warm' }, text)
    const groups = GROUPS.flatMap(g => {
      const mine = all.formats.filter(x => x.group === g)
      return mine.length ? [part(t(`saveas_${g.toLowerCase()}`)), chips(`format-${g}`, t(`saveas_${g.toLowerCase()}`), mine.map(x => [x.name, nameOf(x.name)]), how.format, format => change({ format }))] : []
    })
    swap(box, ...groups, hint(t(`saveas_${how.format.toLowerCase()}_detail`)), plan().length > GIF && hint(t('saveas_gif_long', clock(GIF))),
      how.format === 'MKV' && all.formats.some(x => x.name === 'MP4_SMALL') && toggle('compact', t('saveas_compact'), t('saveas_mp4_small_detail'), how.compact, compact => change({ compact })),
      f?.group === 'VIDEO' && f.name !== 'GIF' && part(t('quality')), f?.group === 'VIDEO' && f.name !== 'GIF' && seg('light', t('quality'), [[false, t('studio_same')], [true, t('studio_lighter')]], how.light, light => change({ light })),
      f?.group === 'PROJECT' && warn(t('zones_exchange')), f && (f.possible ? el('p', { class: 'num' }, f.group === 'PROJECT' ? t('saveas_zip', size(f.bytes)) : [t('studio_export_detail', clock(plan().length), size(f.bytes)), f.width && t('size_of', f.width, f.height)].filter(Boolean).join(' · ')) : warn(t('studio_export_failed'))),
      f?.plain && hint(t('studio_export_plain')), f?.sdr && warn(t('studio_export_hdr')), ...muted().map(warn), ...(f?.losses?.length ? [part(t('saveas_losses')), el('ul', { class: 'losses' }, ...f.losses.map(x => el('li', {}, x.count > 1 ? `${x.name} (${number(x.count)})` : x.name)))] : []), hint(t('edit_export_where')))
  }
  const answer = question(t('export'), [box], t('export'))
  change({})
  const yes = await answer
  turn++
  if (!yes) return
  const f = all?.formats.find(x => x.name === how.format)
  if (f?.possible) return save({ format: how.format, light: how.light, compact: how.compact && how.format === 'MKV' })
})

/** Le tracce che non si vedono o non si sentono restano fuori dal file. */
function muted() {
  const p = project()
  return [(p.hiddenFirst || p.hiddenSecond || p.hiddenTracks?.length) && t('edit_export_hidden'), (p.mutedFirst || p.mutedTracks?.length || p.mutedSounds?.length) && t('edit_export_muted')].filter(Boolean)
}
