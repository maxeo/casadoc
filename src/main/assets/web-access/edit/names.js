// I nomi e le icone di effetti e regolazioni dei video.
import { t } from '/base.js'
import { KINDS } from './adjust.js'

export const PRESETS = ['GRAY', 'SEPIA', 'BRIGHTER', 'VIVID', 'FILM']
export const PICTURE = ['BLUR', 'SHARPEN', 'GLOW', 'VIGNETTE', 'MOSAIC', 'GRAIN', 'SPLIT']
export const STYLES = ['DOTS', 'SKETCH', 'POSTER', 'MOSAIC']
export const MOODS = ['VIVID', 'WARM', 'COLD', 'GOLDEN', 'PASTEL', 'FADED', 'VINTAGE', 'CINEMA', 'DRAMA', 'NIGHT', 'SEPIA', 'MONO', 'NOIR', 'SILVER']
/** Le regolazioni dell'editor di foto che un video può avere: quelle che cambiano un punto per volta. */
export const GRADES = ['light', 'levels', 'curves', 'hue', 'balance', 'gray', 'exposure', 'mixer']
/** In che gruppo sta ogni effetto. */
export const groupOf = kind => kind === 'STYLE' ? 'styles' : kind === 'KEY' || PICTURE.includes(kind) ? 'picture' : 'colors'

export const moodName = m => t(m === 'SEPIA' ? 'tint_sepia' : `mood_${m.toLowerCase()}`)
export const gradeName = a => a.kind === 'filter' ? moodName(a.mood) : t(a.kind)
export const gradeIcon = a => KINDS[a.kind].icon
export const kindName = kind => t(`fx_${kind.toLowerCase()}`)
export const effectName = e => e.kind === 'GRADE' ? (e.grade ?? []).map(gradeName).join(', ') : e.kind === 'STYLE' ? t(`trick_${e.style.toLowerCase()}`) : kindName(e.kind)
