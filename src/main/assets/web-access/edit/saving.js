// «Salva» e «Salva come…»: gli stessi formati dell'app, con quello che ognuno tiene e quello che perde.
import { t, el, question } from '/base.js'
import { edit, save } from './shell.js'
import { chips, seg, hint, part, slider, toggle, number, swap } from './controls.js'
import { project } from './hand.js'

const LAYERED = ['PSD', 'ORA', 'PCRAFT', 'PSB', 'XCF', 'KRA']
const FLAT = ['JPG', 'PNG', 'WEBP']
const LABELS = { ORA: 'format_ora', WEBP: 'format_webp' }
// il lato più lungo che un WebP può avere
const WEBP = 16_383
const how = { format: 'JPG', quality: 92, side: null, place: true }

export const over = () => edit.state?.over ? save({}) : saveAs()

export async function saveAs() {
  const p = project()
  const long = Math.max(p.width, p.height)
  const name = el('input', { class: 'txt', maxlength: 200, 'aria-label': t('name'), value: edit.state.title })
  const box = el('div', { class: 'pan flat' })
  if (how.side >= long) how.side = null
  const change = x => {
    Object.assign(how, x)
    show()
  }
  const show = () => {
    const f = how.format
    const flat = FLAT.includes(f)
    const choices = (k, label, all) => [part(t(label)), chips(k, t(label), all.map(x => [x, LABELS[x] ? t(LABELS[x]) : x]), f, format => change({ format }))]
    const many = p.layers.length > 1
    swap(box, ...choices('flat', 'finished', FLAT), ...choices('layered', 'keep_layers', LAYERED), hint(t(`format_${f.toLowerCase()}_detail`)),
      ...(flat ? [part(t('long_side')), seg('side', t('long_side'), [[null, `${t('side_same')} (${number(long)})`], ...[4096, 2048, 1080].filter(s => s < long).map(s => [s, number(s)])], how.side, side => change({ side })),
        f !== 'PNG' && slider('quality', t('quality'), { from: 1, to: 100, value: how.quality, zero: 92, step: 1, shown: v => number(v), live: quality => { how.quality = quality } }), f === 'JPG' && toggle('keep-place', t('keep_place'), t('keep_place_detail'), how.place, place => change({ place })),
        f === 'WEBP' && (how.side ?? long) > WEBP && el('p', { class: 'hint t-warm' }, t('webp_too_large')), many && hint(t('flat_warning'))] : [hint(t('layers_note'))]), hint(t('edit_save_where')))
  }
  show()
  if (!await question(t('save_title'), [el('label', {}, t('name'), name), box], t('save'))) return
  const flat = FLAT.includes(how.format)
  return save({ format: how.format, name: name.value.trim() || null, ...(flat && { side: how.side, place: how.place, ...(how.format !== 'PNG' && { quality: how.quality }) }) })
}
