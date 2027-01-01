// I segni di quello che è scelto sull'immagine: il contorno del colore della sua traccia, le maniglie piene e la targhetta col nome. Un riquadro può avere un bordo
// bianco o azzurro suo: per questo il contorno è doppio, e la targhetta dice di chi è.
import { t, el } from '/base.js'
import { draw } from './sight.js'
import { bench, colorOf, tinted, nameOf, file } from './bench.js'
import { inset, letter, B } from './montage.js'

/** Il contorno [shape], un `rect`, una `line` o un `path`; [faint]: quello di chi sta solo sotto il mouse. */
export const edged = (kind, shape, color, faint) => [draw(kind, { ...shape, class: `sel-back ${faint ? 'faint' : ''}` }), tinted(draw(kind, { ...shape, class: `sel ${faint ? 'faint' : ''}` }), color)]
export const handle = (x, y, color = 'var(--main)') => tinted(draw('circle', { cx: x, cy: y, r: 8, class: 'handle' }), color)

/** Le righe dove si è agganciato quello che si trascina, da 0 a 1; null dove non c'è. */
export const guides = (x, y, w, h) => [x != null && draw('path', { d: `M${x * w} 0v${h}`, class: 'guide' }), y != null && draw('path', { d: `M0 ${y * h}h${w}`, class: 'guide' })]

/** Un riquadro con l'aspetto [l], in punti, in un fotogramma largo [w] e alto [h]. */
export function insetBox(l, w, h) {
  const r = inset(l, bench.view.aspect)
  const half = Math.min(r.w * w, r.h * h) / 2
  return { x: r.x * w, y: r.y * h, width: r.w * w, height: r.h * h, rx: l.shape === 'CIRCLE' ? half : half * l.corner }
}
/** Tutto il fotogramma, appena dentro il bordo. */
export const wholeBox = (w, h) => ({ x: 3, y: 3, width: Math.max(0, w - 6), height: Math.max(0, h - 6), rx: 2 })

/** La targhetta di [x] attaccata al riquadro [box]: la lettera della traccia e il nome. [second]: è l'altra ripresa di un pezzo a due camere;
 * [text] al posto del nome, la misura mentre si trascina. */
export function tag(x, box, { faint, second, text } = {}) {
  const at = second ? { ...x, beside: true } : x
  const name = second ? file(x.second.file).name ?? t('unnamed') : nameOf(x)
  const e = el('div', { class: `tag ${faint ? 'faint' : ''}` }, el('b', {}, x.kind === 'title' ? 'T' : letter(second ? B : x.track)), el('span', {}, text ?? name))
  e.box = box
  return tinted(e, colorOf(at))
}
