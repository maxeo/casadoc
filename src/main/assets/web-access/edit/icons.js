// Le icone degli editor, quelle che la pagina dei file non ha: gli stessi disegni dell'app.
import { icon as plain, button as basic } from '/base.js'

const ICONS = {
  Hidden: 'M3 12q9-13 18 0-9 13-18 0zM4 20 20 4',
  Layers: 'M12 3 3 8l9 5 9-5zM3 12.5l9 5 9-5M3 17l9 5 9-5',
  MoveLayer: 'M12 3v18M3 12h18M9 6l3-3 3 3M9 18l3 3 3-3M6 9l-3 3 3 3M18 9l3 3-3 3',
  ImageSize: 'M4 9V4h5M20 15v5h-5M4 4l6 6M20 20l-6-6M14 4h6v6M10 20H4v-6',
  Clipped: 'M8 4v11q0 2 2 2h8m-4-4 4 4-4 4',
  Adjustment: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 3v18M12 7h6.5M12 12h9M12 17h6.5',
  Levels: 'M3 19h18M5 19v-4M8 19v-8M11 19V5M14 19V9M17 19v-6M20 19v-3',
  Curves: 'M4 4v16h16M4 18q8 0 9-7t7-7',
  Drop: 'M12 3q7 8 7 12a7 7 0 1 1-14 0q0-4 7-12zM8.5 15a3.5 3.5 0 0 0 3.5 3.5',
  Balance: 'M12 4v16M7 20h10M4 7h16M4 7l-2 7h5zM20 7l-3 7h5z',
  BlackWhite: 'M4 4h16v16H4zM4 20 20 4M13 20l7-7M17 20l3-3',
  Exposure: 'M4 4h16v16H4zM4 20 20 4M7 9h5M9.5 6.5v5M13 16h5',
  Invert: 'M4 4h16v16H4zM12 8a4 4 0 0 1 0 8zM12 4v4M12 16v4',
  Mixer: 'M16 9a5 5 0 1 1-10 0 5 5 0 1 1 10 0M13 15a5 5 0 1 1-10 0 5 5 0 1 1 10 0M21 15a5 5 0 1 1-10 0 5 5 0 1 1 10 0',
  Sharpen: 'M12 3 3 20h18zM12 3v17',
  Blur: 'M5 8h.01M5 12h.01M5 16h.01M9 5h.01M9 9h.01M9 13h.01M9 17h.01M13 5h.01M13 9h.01M13 13h.01M13 17h.01M17 8h.01M17 12h.01M17 16h.01M13 21h.01M9 21h.01M21 12h.01',
  Grain: 'M5 5h.01M10 8h.01M16 5h.01M20 9h.01M6 12h.01M13 12h.01M18 14h.01M4 18h.01M9 17h.01M14 19h.01M20 19h.01',
  Vignette: 'M3 5h18v14H3zM19 12a7 5 0 1 1-14 0 7 5 0 1 1 14 0',
  Select: 'M4 8V4h4M12 4h2M18 4h2v2M20 10v3M20 17v3h-3M13 20h-3M6 20H4v-2M4 14v-2',
  SelectEllipse: 'M21 12c0 1-.4 2-1 3M17.5 17.3q-1.5.9-3.5 1.3M10 18.6q-2-.4-3.5-1.3M4 15q-1-1.3-1-3 0-1.7 1-3M6.5 6.7Q8 5.8 10 5.4M14 5.4q2 .4 3.5 1.3M20 9q1 1.3 1 3',
  Lasso: 'M7 15.5C4.6 14.5 3 12.9 3 11c0-3.3 4-6 9-6s9 2.7 9 6-4 6-9 6q-1.5 0-3-.3M9 16a2 2 0 1 1-4 0 2 2 0 1 1 4 0M7 18q.5 2-1.5 3',
  Wand: 'M4 20 14 10M12.5 8.5l3 3M17 3v3M15.5 4.5h3M20 9v3M18.5 10.5h3M10 3v2M9 4h2',
  Brush: 'M20 4q-6 3-10 9l2 2q6-4 8-11zM9.5 14.5q-3-.5-4 2T3 20q5.5 1 7.5-1t1-3.5z',
  Plaster: 'M14.5 4.5a3.5 3.5 0 0 1 5 5l-10 10a3.5 3.5 0 0 1-5-5zM9 9l6 6M12 10.5h.01M12 13.5h.01M10.5 12h.01M13.5 12h.01',
  Patch: 'M5 5h9v9H5zM7.5 5v2M11 5v2M5 8h2M5 11h2M18 10h1v9h-9v-1M14 14l5 5',
  Clone: 'M12 3a3 3 0 0 1 2 5.2V11h4q1.5 0 1.5 1.5V15h-15v-2.5Q4.5 11 6 11h4V8.2A3 3 0 0 1 12 3zM5 19h14',
  Dodge: 'M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6 7 7M17 17l1.4 1.4M5.6 18.4 7 17M17 7l1.4-1.4',
  Burn: 'M20 14.5A8.5 8.5 0 1 1 9.5 4 7 7 0 0 0 20 14.5z',
  BlurBrush: 'M12 3q7 8 7 12a7 7 0 1 1-14 0q0-4 7-12zM9 13h.01M12 11h.01M15 13h.01M12 15h.01M9 17h.01M15 17h.01',
  Eraser: 'M8 20h12M13.5 4.5l6 6-8 8H8l-4-4q-1-1 0-2zM9 9l6 6',
  Mask: 'M3 5h18v14H3zM16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0',
  Pencil: 'M4 20l1-5L16 4l4 4L9 19zM13.5 6.5l4 4',
  Line: 'M4 20 20 4',
  Arrow: 'M4 20 20 4M11 4h9v9',
  Rectangle: 'M4 6h16v12H4z',
  Oval: 'M21 12a9 7 0 1 1-18 0 9 7 0 1 1 18 0',
  Dropper: 'M4 20l1-4 8-8 3 3-8 8zM11.5 6.5l6 6M15 9l3.5-3.5a2.1 2.1 0 0 0-3-3L12 6',
  Filters: 'M16 9a5 5 0 1 1-10 0 5 5 0 1 1 10 0M12.5 15.5a5 5 0 1 0 5-5M6.5 10.5a5 5 0 1 0 5 5',
  Effects: 'M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 16v4M17 18h4M5 4v3M3.5 5.5h3',
  Improve: 'M4 20 14 10M12.5 8.5l3 3M17 3v5M14.5 5.5h5M7 4v3M5.5 5.5h3M19 13v4M17 15h4',
  Cutout: 'M4 8V5q0-1 1-1h3M16 4h3q1 0 1 1v3M4 16v3q0 1 1 1h2M20 16v3q0 1-1 1h-2M14.8 9.5a2.8 2.8 0 1 1-5.6 0 2.8 2.8 0 1 1 5.6 0M7.5 20q0-5 4.5-5t4.5 5',
  Crop: 'M7 2v13q0 2 2 2h13M2 7h13q2 0 2 2v13',
  Mirror: 'M12 3v18M9 7v10H3zM15 7v10h6z',
  Colors: 'M4 7h9M19 7h1M4 17h1M11 17h9M19 7a3 3 0 1 1-6 0 3 3 0 1 1 6 0M11 17a3 3 0 1 1-6 0 3 3 0 1 1 6 0',
  FlipShape: 'M4 9h7v11H4zM14 13h6v7h-6M9 4h6q4 0 4 5m-2.5-2L19 9.5 21.5 7',
  Merge: 'M5 3v2q0 6 7 8M19 3v2q0 6-7 8M12 13v8m-4-4 4 4 4-4',
  From: 'M6 4v16M20 12H10M14 8l-4 4 4 4',
  To: 'M18 4v16M4 12h10M10 8l4 4-4 4',
  Range: 'M6 4H4v16h2M18 4h2v16h-2M9 12h6',
  Previous: 'M6 5v14M19 5 9 12l10 7z',
  Next: 'M18 5v14M5 5l10 7-10 7z',
  Repeat: 'M17 3l3 3-3 3M20 6H8q-4 0-4 4v1M7 21l-3-3 3-3M4 18h12q4 0 4-4v-1',
  Timer: 'M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5z',
  Two: 'M4 4h16v16H4zM12 12h5v5h-5z',
  Full: 'M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5',
  Before: 'M6 5v14M19 5 9 12l10 7z',
  After: 'M18 5v14M5 5l10 7-10 7z',
  Around: 'M7 5H4v14h3M17 5h3v14h-3M10 8.500l5 3.500-5 3.500z',
  Sound: 'M4 9.500v5h3.500L12 18.500v-13L7.500 9.500zM15.500 9q2 3 0 6M18 6.500q4 5.500 0 11',
  Mute: 'M4 9.500v5h3.500L12 18.500v-13L7.500 9.500zM16 9.500l5 5M21 9.500l-5 5',
  Passage: 'M3 6h8l10 12h-8zM3 18h8M13 6h8',
  Mosaic: 'M4 4h16v16H4zM4 9.300h16M4 14.600h16M9.300 4v16M14.600 4v16',
  Split: 'M12 3v18M8.500 8 4 12l4.500 4M15.500 8l4.500 4-4.500 4',
  Span: 'M4 5v14M20 5v14M7 12h10M9.500 9l-3 3 3 3M14.500 9l3 3-3 3',
  Swap: 'M4 8h15l-4-4M20 16H5l4 4',
  Apart: 'M3 7h8v10H3zM15 7h6v10h-6M13 4v16',
  Lift: 'M5 13h14v7H5zM12 10V3M8.500 6.500 12 3l3.500 3.500',
  Magnet: 'M5 4h4v8a3 3 0 0 0 6 0V4h4v8a7 7 0 0 1-14 0zM5 8h4M15 8h4',
  Freeze: 'M12 3v18M4.200 7.500l15.600 9M19.800 7.500l-15.600 9M9.500 4.500 12 7l2.500-2.500M9.500 19.500 12 17l2.500 2.500',
  Paste: 'M9 4H7q-2 0-2 2v13q0 2 2 2h10q2 0 2-2V6q0-2-2-2h-2M9 3h6v4H9zM9 12h6M9 16h4',
}
const SVG = 'http://www.w3.org/2000/svg'

export function icon(name, kind = '') {
  if (!Object.hasOwn(ICONS, name)) return plain(name, kind)
  const s = document.createElementNS(SVG, 'svg')
  s.setAttribute('viewBox', '0 0 24 24')
  s.setAttribute('class', `i ${kind}`)
  s.setAttribute('aria-hidden', 'true')
  const p = document.createElementNS(SVG, 'path')
  p.setAttribute('d', ICONS[name])
  s.append(p)
  return s
}

/** Come il pulsante della pagina dei file, anche con queste icone; [name] serve a ritrovarlo quando il pannello si ridisegna. */
export function button(label, click, { sign, name, ...more } = {}) {
  const b = basic(label, click, more)
  if (sign) b.prepend(icon(sign))
  if (name) b.dataset.k = name
  return b
}
