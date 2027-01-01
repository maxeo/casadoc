// Quello che si cambia di un pezzo, di un audio, di un passaggio o di tutto il video, nella colonna a destra.
import { t, el, menu, say } from '/base.js'
import { edit, run, live, limits } from './shell.js'
import { chips, seg, slider, toggle, line, hint, part, small, act, number } from './controls.js'
import { bench, project, plan, chosen, target, clock, seconds, timeIn, inside, file, whole, making, choose, trackName, passing } from './bench.js'
import { fastest, longestPassage, laid, letter, clamp, elapsedAt, lengthOf, covers, hidden, B, FRAME, SECOND, SHORTEST, PASSAGE, LONGEST_STILL } from './montage.js'
import { shapes, shaping, shapesPanel } from './zones.js'
import { addSound, replace } from './more.js'
import { heard } from './words.js'

const FADES = [500_000, SECOND, 2 * SECOND]

// ---------------------------------------------------------------- il pezzo

/** Sposta un bordo senza il mouse: di un fotogramma, o fino a dov'è l'indicatore. */
function edges(x, order, name) {
  const trim = (end, time) => run(order, { [name]: x.id, end, time: Math.round(time) })
  const step = Math.max(1, covers(x, FRAME))
  const one = (end, label) => el('div', { class: 'row edges' }, el('span', { class: 'grow' }, t(label)), el('span', { class: 'num dim' }, clock(end ? x.until : x.at, 1)), act(`trim-${end}-less`, 'Left', t('edit_frame_back'), () => trim(end, (end ? x.end : x.start) - step)),
    act(`trim-${end}-more`, 'Right', t('edit_frame_on'), () => trim(end, (end ? x.end : x.start) + step)), small(`trim-${end}-here`, t(end ? 'to_here' : 'from_here'), () => trim(end, timeIn(x)), { off: !inside(x) }))
  return [part(t('edit_edges')), !x.still || x.kind !== 'clip' ? one(false, 'start') : null, one(true, 'end')]
}

export function editPanel() {
  const x = chosen()
  if (shaping()) return shapesPanel()
  const f = file(x.file)
  if (f.missing) return [hint(t('missing', f.name)), line('relink', 'Search', t('find_file'), null, () => replace(x.file)), line('remove-missing', 'Trash', t('edit_remove_missing'), null, () => run('remove-missing', { missing: x.file, at: bench.at }))]
  const out = []
  const id = { piece: x.id }
  if (x.still) {
    const last = v => run('trim', { ...id, end: true, time: x.start + Math.round(v * SECOND) })
    out.push(slider('stays', t('text_stays'), { from: SHORTEST / SECOND, to: LONGEST_STILL / SECOND, value: x.length / SECOND, zero: 3, step: 0.1, shown: v => seconds(v * SECOND), live: v => live('trim', { ...id, end: true, time: x.start + Math.round(v * SECOND) }), done: last }))
  } else {
    const most = fastest(x, limits('speed', 'speed').to)
    out.push(part(t('speed')), chips('speed', t('speed'), [0.25, 0.5, 1, 1.5, 2, 4].map(v => [v, `${number(v, 2)}×`, null, v > most]), x.speed, speed => run('speed', { ...id, speed })),
      // a metà cursore c'è la velocità del file
      slider('speed-any', t('speed'), { from: -2, to: Math.min(2, Math.log2(most)), value: Math.log2(x.speed), zero: 0, step: 0.05, shown: v => `${number(2 ** v, 2)}×`, done: v => run('speed', { ...id, speed: Math.round(2 ** v * 100) / 100 }) }),
      hint(t('speed_length', clock(x.length, 1))), x.speed < 1 && hint(t('speed_jerky')))
  }
  out.push(...edges(x, 'trim', 'piece'))
  out.push(part(t('image_of')), line('improve', 'Improve', t('improve'), t('improve_detail'), () => run('improve', id)), line('zones', 'Hidden', t('zones_title'), t('zones_title_detail'), () => shapes('zones')), line('keep', 'Cutout', t('keep_title'), t('keep_detail'), () => shapes('keep')),
    el('div', { class: 'row wrap' }, small('turn', t('rotate'), () => run('turn', id), { sign: 'Rotate' }), small('mirror', t('mirror'), () => run('mirror', id), { sign: 'Mirror' })))
  if (!x.still) out.push(line('freeze', 'Freeze', t('freeze'), null, () => run('freeze', { at: bench.at }), x.kind !== 'clip' || !inside(x)))
  if (x.made) out.push(line('photo-original', 'Undo', t('photo_original'), null, () => run('photo-original', id)))
  if (x.patches?.length) out.push(part(t('edit_patches')), ...x.patches.flatMap((p, i) => patch(x, p, i)))
  const tracks = plan().tracks + 1
  out.push(part(t('move_to')), el('div', { class: 'row wrap' }, ...Array.from({ length: tracks + 1 }, (_, n) => n).filter(n => n !== x.track).map(n => small(`to:${n}`, n === tracks ? t('new_track') : trackName(n), () => run('move', { ...id, track: n })))))
  return out
}

/** Un fotogramma ritoccato col telefono: qui se ne cambia la durata, o lo si toglie. */
function patch(x, p, i) {
  const id = { piece: x.id, patch: p.id }
  const at = v => clock(x.at + elapsedAt(x, clamp(v, x.start, x.end)), 1)
  const one = end => el('div', { class: 'row edges' }, el('span', { class: 'grow' }, t(end ? 'end' : 'start')), el('span', { class: 'num dim' }, at(end ? p.end : p.start)), act(`patch-${i}-${end}-less`, 'Left', t('edit_tenth_back'), () => run('patch-nudge', { ...id, end, by: -100_000 })),
    act(`patch-${i}-${end}-more`, 'Right', t('edit_tenth_on'), () => run('patch-nudge', { ...id, end, by: 100_000 })), small(`patch-${i}-${end}-here`, t(end ? 'to_here' : 'from_here'), () => run('patch-edge', { ...id, end, time: timeIn(x) + (end ? 2001 : 0) }), { off: !inside(x) }))
  return [el('strong', {}, t('patch', i + 1)), one(false), one(true), line(`patch-${i}-off`, 'Trash', t('patch_remove'), null, () => run('remove-patch', id))]
}

// ---------------------------------------------------------------- l'audio

const decibel = v => t('db', number(v, 1))
const volume = (now, go) => {
  const { from, to } = limits('piece-sound', 'gain')
  return slider('gain', t('volume'), { from, to, value: now, zero: 0, step: 0.5, shown: decibel, done: gain => go({ gain }) })
}
const better = (now, go) => [toggle('clean', t('clean'), t('clean_detail'), now.clean, clean => go({ clean })), toggle('voice', t('voice_clear'), t('voice_detail'), now.voice, voice => go({ voice }))]

/** L'audio del pezzo scelto, o di tutti quelli del tratto segnato. */
export function soundPanel() {
  const w = target()
  const x = bench.span ? plan().clips.find(c => c.at < w.to && c.until > w.from) : w.x ?? chosen()
  const out = []
  if (x && !x.still && file(x.file).audio !== false) {
    const now = { gain: 0, ...x.sound }
    const go = more => bench.span ? run('sound', { from: w.from, to: w.to, ...more }) : run('piece-sound', { piece: x.id, ...more })
    out.push(volume(now.gain, go), toggle('muted', t('mute'), t(x.speed < 0.5 || x.speed > 2 ? 'speed_sound' : 'mute_detail'), now.muted, muted => go({ muted })), ...better(now, go))
  } else out.push(hint(t('edit_no_sound')))
  out.push(el('hr'), line('add-music', 'Music', t('music'), t('music_detail'), e => addSound(e.currentTarget)), hint(t('edit_no_voice')))
  return out
}

/** Un audio sotto il video. */
export function musicPanel() {
  const x = chosen()
  const f = file(x.file)
  if (f.missing) return [hint(t('missing', f.name)), line('relink', 'Search', t('find_file'), null, () => replace(x.file)), line('remove-sound', 'Trash', t('music_remove'), null, () => run('remove-sound', { sound: x.id }))]
  const go = more => run('music', { sound: x.id, ...more })
  const fade = (k, label) => [toggle(k, t(label), null, x[k] > 0, on => go({ [k]: on ? SECOND : 0 })), x[k] > 0 && seg(`${k}-length`, t('duration'), FADES.map(v => [v, seconds(v)]), x[k], v => go({ [k]: v }))]
  return [volume(x.gain ?? 0, go), !x.recorded && toggle('duck', t('music_duck'), null, x.duck, duck => go({ duck })), ...better(x, go), ...fade('fadeIn', 'fade_in'), ...fade('fadeOut', 'fade_out'),
    ...edges(x, 'trim-sound', 'sound'), el('div', { class: 'row wrap' }, small('from-start', t('music_from_start'), () => run('place-sound', { sound: x.id, at: 0 })), small('from-here', t('music_from_here'), () => run('place-sound', { sound: x.id, at: bench.at })),
      small('split-sound', t('split'), () => run('split-sound', { sound: x.id, at: bench.at }), { sign: 'Split', off: !inside(x) })), part(t('move_to')), el('div', { class: 'row wrap' }, ...Array.from({ length: plan().heard + 1 }, (_, n) => n + 1).filter(n => n !== x.track).map(n => small(`to:${n}`, n > plan().heard ? t('new_track') : t('track_sound', n), () => run('move-sound', { sound: x.id, track: n })))),
    line('remove-sound', 'Trash', t(x.recorded ? 'voice_remove' : 'music_remove'), null, () => run('remove-sound', { sound: x.id }))]
}

// ---------------------------------------------------------------- il passaggio fra due pezzi

const PASSAGES = ['DISSOLVE', 'BLACK', 'WIPE', 'STREAK', 'FLASH', 'BLUR']
export function passagePanel() {
  const x = passing()
  const now = x.transition
  const most = longestPassage(project(), x)
  const put = (kind, length = now?.length ?? PASSAGE) => run('transition', { piece: x.id, kind, length: clamp(length, SHORTEST, Math.max(SHORTEST, most)) })
  return [chips('passage', t('transition'), [[null, t('color_none')], ...PASSAGES.map(k => [k, t(`tr_${k.toLowerCase()}`)])], now?.kind ?? null, kind => kind ? put(kind) : run('transition', { piece: x.id })),
    now && seg('passage-length', t('duration'), FADES.map(v => [v, seconds(v), null, v > most]), now.length, v => put(now.kind, v)), now && slider('passage-any', t('duration'), { from: SHORTEST, to: Math.max(SHORTEST * 2, Math.min(most, 5 * SECOND)), value: now.length, zero: PASSAGE, step: 100_000, shown: v => seconds(v), done: v => put(now.kind, v) }),
    hint(t('tr_most', seconds(most))), now && small('passage-see', t('review'), () => {
      bench.at = Math.min(x.at, plan().length - 1)
      bench.view.review()
    }, { sign: 'Around' }), now && line('passage-off', 'Trash', t('tr_remove'), null, () => run('transition', { piece: x.id }))]
}

// ---------------------------------------------------------------- tutto il video

const SHAPES = [[null, 'shape_first'], ['VERTICAL', 'shape_vertical', '9:16'], ['SQUARE', 'shape_square', '1:1'], ['PORTRAIT', 'shape_portrait', '4:5'], ['HORIZONTAL', 'shape_horizontal', '16:9']]
export function wholePanel() {
  const p = project()
  const fade = (k, label) => [toggle(k, t(label), t('ends_detail'), p[k] > 0, on => run('ends', { [k]: on ? SECOND : 0 })), p[k] > 0 && seg(`${k}-length`, t('duration'), FADES.map(v => [v, seconds(v)]), p[k], v => run('ends', { [k]: v }))]
  return [hint(t('edit_choose_piece')), part(t('shape_video')), chips('shape-video', t('shape_video'), SHAPES.map(([v, k, more]) => [v, more ? `${t(k)} ${more}` : t(k)]), p.shape ?? null, shape => run('shape', { shape })),
    seg('fill', t('shape_video'), [[false, t('shape_fit')], [true, t('shape_fill')]], !!p.fill, on => run('fill', { on })), part(t('ends')), ...fade('fadeIn', 'from_black'), ...fade('fadeOut', 'to_black'),
    heard(p) && line('remove-captions', 'Trash', t('captions_remove'), null, () => run('remove-captions')), hint(t('edit_saved_by_itself'))]
}

/** «Sposta su…»: le tracce dove può andare quello che è scelto. */
export function moveMenu(from) {
  const x = chosen()
  const sound = x.kind === 'sound'
  const last = sound ? plan().heard : plan().tracks
  menu(from, Array.from({ length: last + (sound ? 1 : 2) }, (_, n) => n + !!sound).map(n => ({ label: n > last ? t('new_track') : sound ? t('track_sound', n) : trackName(n), on: n === x.track || undefined, act: () => n !== x.track && run(sound ? 'move-sound' : 'move', { [sound ? 'sound' : 'piece']: x.id, track: n }) })))
}
