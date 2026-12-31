/*
 * Più foto insieme: si scelgono in Telefono (ui/files/FilesScreen.kt) e dal loro menu si fa un collage (ui/collage/CollageScreen.kt) o un
 * video (ui/ready/ReadyScreen.kt).
 */
'use strict';
(() => {
  const G = CasaGuides, PHOTOS = ['lighthouse', 'lake', 'dunes', 'aurora', 'meadow', 'mountains'];
  const dark = () => Object.entries(G.theme.dark).map(([n, c]) => `--${n}:${c}`).join(';');
  const CSS = `<style>
.mn-black{position:absolute;inset:0;display:flex;flex-direction:column;background:#000;color:#fff}.mn-black .top{color:var(--onSurface)}.mn-black .top b{font-size:17px}
.mn-area{flex:1;min-height:0;display:grid;place-items:center;position:relative}
.mn-panel{flex:none;background:var(--surfaceContainer);color:var(--onSurface);padding:12px 16px 26px;display:grid;gap:9px;font-size:14px}.mn-panel h5{margin:2px 0 0;font-size:14px;font-weight:500}.mn-panel small{font-size:14px;color:var(--onSurfaceVariant)}
.mn-row{display:flex;flex-wrap:wrap;gap:8px}.mn-row .chip{min-height:38px;border-color:var(--outline)!important}.mn-row .chip.on{border-color:transparent!important}
.mn-out{display:inline-flex!important;align-items:center;gap:8px;min-height:44px;padding:0 18px!important;border:1px solid var(--outline)!important;border-radius:99px!important;color:var(--primary)!important;font-weight:500}.mn-out svg{width:18px;height:18px}
.mn-lay{width:52px;height:52px;border-radius:8px!important;border:1px solid var(--outlineVariant)!important;padding:7px!important}.mn-lay.on{border:2px solid var(--primary)!important;padding:6px!important}
.mn-lay div{position:relative;width:36px;height:36px}.mn-lay i{position:absolute;border:1px solid var(--surfaceContainer);background:var(--onSurfaceVariant)}.mn-lay.on i{background:var(--primary)}
.mn-page{position:relative;width:320px;height:320px;background:#fff}.mn-cell{position:absolute!important;background-size:cover!important}.mn-cell.on{outline:3px solid var(--primary)!important;outline-offset:-3px}
.mn-to{position:absolute;width:1px;height:1px}
.mn-sl{height:28px;position:relative}.mn-sl:before{content:"";position:absolute;left:0;right:0;top:12px;height:4px;border-radius:2px;background:var(--secondaryContainer)}.mn-sl:after{content:"";position:absolute;left:18%;top:2px;width:4px;height:24px;border-radius:2px;background:var(--primary)}
.mn-play{display:flex;align-items:center;gap:8px;padding:0 8px;flex:none;font-size:14px}
.mn-show{position:absolute;inset:0;opacity:0;background-size:cover;background-position:center;animation:mn-show 6s infinite}@keyframes mn-show{0%{opacity:0;transform:scale(1)}8%,33%{opacity:1}42%{opacity:0;transform:scale(1.12)}100%{opacity:0}}
</style>`;
  // gli schemi per tre foto, come Collage.layouts: [sinistra, alto, larghezza, altezza]
  const LAYOUTS = [[[0, 0, 1 / 3, 1], [1 / 3, 0, 1 / 3, 1], [2 / 3, 0, 1 / 3, 1]], [[0, 0, 1, 1 / 3], [0, 1 / 3, 1, 1 / 3], [0, 2 / 3, 1, 1 / 3]],
    [[0, 0, .62, 1], [.62, 0, .38, .5], [.62, .5, .38, .5]], [[0, 0, 1, .62], [0, .62, .5, .38], [.5, .62, .5, .38]]];
  const place = ([x, y, w, h], gap) => `left:calc(${x * 100}% + ${gap}px);top:calc(${y * 100}% + ${gap}px);width:calc(${w * 100}% - ${2 * gap}px);height:calc(${h * 100}% - ${2 * gap}px)`;

  const files = (s, k) => {
    const day = new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, 18)), n = s.sel.length;
    const top = n ? k.top(k.btn('none', 'Close', k.w('common_close')), k.n('common_selected_count', n), k.btn('none', 'Todo', k.w('files_select_all')) + k.btn('more', 'More', k.w('common_more'), null, { t: 'more' }), 'sel')
      : k.top('none', k.d.names.photos, k.btn('none', 'Search', k.w('common_search')) + k.btn('none', 'More', k.w('common_more')));
    const rows = PHOTOS.map(p => k.row({ t: p, a: n ? 'mark' : 'none', v: p, h: 'mark', on: s.sel.includes(p), title: `${k.d.names[p]}.jpg`, sub: `213 kB · ${day}`, thumb: k.img(p) })).join('');
    const menu = s.menu ? `<div class="menu">${[['none', 'Convert', 'convert_action'], ['collage', 'Grid', 'collage_title'], ['ready', 'Film', 'ready_title']].map(([a, i, l]) => `<button${k.on(a, null, { t: a == 'none' ? null : a })}>${k.ico(i, 22)}${k.w(l)}</button>`).join('')}</div>` : '';
    const acts = n ? `<div class="acts">${[['Copy', 'common_copy'], ['Move', 'files_move'], ['Share', 'common_share'], ['Trash', 'common_delete']].map(([i, l], x) => `<button data-a="none"${x == 3 ? ' class="del"' : ''}>${k.ico(i)}${k.w(l)}</button>`).join('')}</div>` : k.nav(1);
    return k.status() + top + `<div class="list">${rows}</div>` + k.toast(s) + acts + menu;
  };

  const chips = (k, all, on, act) => `<div class="mn-row">${all.map(([v, label]) => `<button class="chip${v == on ? ' on' : ''}"${k.on(act, v, { t: act == 'none' ? null : `${act}-${v}` })}>${label}</button>`).join('')}</div>`;

  const collage = (s, k) => {
    const cells = LAYOUTS[s.layout].map((c, i) => `<button class="mn-cell${s.on == i ? ' on' : ''}"${k.on('choose', i, { t: 'cell' + i })} style="${place(c, 4)};background:url('${k.img(s.sel[i])}') ${i ? 50 : s.pan}% 50%/cover"></button>`).join('');
    const layouts = LAYOUTS.map((l, i) => `<button class="mn-lay${i == s.layout ? ' on' : ''}"${k.on('layout', i, { t: 'layout' + i })} aria-label="${k.w('collage_layout_of', i + 1, 4)}"><div>${l.map(c => `<i style="${place(c, 0)}"></i>`).join('')}</div></button>`).join('');
    return k.top('back', k.w('collage_title'), k.btn('none', 'Undo', k.w('document_undo')) + `<button class="btn"${k.on('save', null, { t: 'save' })}>${k.w('common_save')}</button>`)
      + `<div class="mn-area"><div class="mn-page">${cells}<span class="mn-to" data-t="cell-to" style="left:16%;top:50%"></span></div></div>`
      + `<div class="mn-panel"><small>${s.on < 0 ? k.w('collage_hint') : k.w('collage_photo_of', s.on + 1, 3, `${k.d.names[s.sel[s.on]]}.jpg`)}</small><h5>${k.w('collage_layout')}</h5><div class="mn-row">${layouts}</div>`
      + `<h5>${k.w('collage_shape')}</h5>${chips(k, [['s', k.w('collage_square')], ['p', k.w('collage_portrait')], ['l', k.w('collage_landscape')]], 's', 'none')}<h5>${k.w('collage_gap')}</h5><div class="mn-sl"></div></div>` + k.toast(s);
  };

  const ready = (s, k) => {
    const pictures = s.sel.map((p, i) => `<div class="mn-show" style="background-image:url('${k.img(s.sel[(i + s.turn) % s.sel.length])}');animation-delay:${i * 2}s"></div>`).join('');
    const length = { 15: '0:15', 30: '0:30', 60: '1:00' }[s.length];
    return k.top('back', k.w('ready_title'), `<button class="btn"${k.on('edit', null, { t: 'edit' })}>${k.w('common_edit')}</button>`)
      + `<div class="mn-area" style="overflow:hidden"><div style="position:relative;height:100%;aspect-ratio:9/16;overflow:hidden;background:url('${k.img(s.sel[s.turn % s.sel.length])}') center/cover">${pictures}</div></div>`
      + `<div class="mn-play">${k.btn('none', 'Pause', k.w('studio_pause'))}0:04 / ${length}</div>`
      + `<div class="mn-panel"><button class="btn wide"${k.on('again', null, { t: 'again' })}>${k.w('ready_again')}</button><small>${k.w('ready_used', s.sel.length)}</small>`
      + `<h5>${k.w('ready_music_title')}</h5>${s.song ? `<div style="font-size:16px">${k.esc(k.d.names.song)}.mp3</div>` : ''}<div class="mn-row"><button class="mn-out"${k.on('music', null, { t: 'music' })}>${k.ico('Music')}${k.w('ready_music')}</button></div>`
      + `<h5>${k.w('ready_length')}</h5>${chips(k, [[15, k.w('ready_seconds', 15)], [30, k.w('ready_seconds', 30)], [60, k.w('ready_minutes', 1)]], s.length, 'length')}</div>`;
  };

  const songs = (s, k) => k.top('unmusic', k.w('books_choose_audio'), k.btn('none', 'Search', k.w('common_search'))) + `<div class="list">${k.row({ t: 'song', a: 'song', title: `${k.d.names.song}.mp3`, sub: '3,1 MB', icon: 'Music', kind: 'g' })}</div>`;

  G.screen('many', {
    start: () => ({ at: 'files', sel: [], menu: false, layout: 0, on: -1, pan: 50, song: false, length: 30, turn: 0 }),
    act: {
      none() {},
      mark(s, p) { s.sel = s.sel.includes(p) ? s.sel.filter(x => x != p) : [...s.sel, p]; },
      more(s) { s.menu = !s.menu; },
      back(s) { Object.assign(s, { at: 'files', menu: false }); },
      collage(s) {
        if (s.sel.length < 3) s.sel = PHOTOS.slice(0, 3);
        Object.assign(s, { at: 'collage', menu: false, sel: s.sel.slice(0, 3) });
      },
      layout(s, i) { s.layout = +i; },
      choose(s, i) { s.on = +i; },
      pan(s) { Object.assign(s, { on: 0, pan: 95 }); },
      save(s, v, k) { Object.assign(s, { at: 'files', sel: [], toast: k.w('collage_saved') }); },
      ready(s) {
        if (s.sel.length < 2) s.sel = PHOTOS.slice(0, 3);
        Object.assign(s, { at: 'ready', menu: false });
      },
      music(s) { s.at = 'songs'; },
      unmusic(s) { s.at = 'ready'; },
      song(s) { Object.assign(s, { at: 'ready', song: true }); },
      length(s, v) { s.length = +v; },
      again(s) { s.turn++; },
      edit(s) { s.at = 'studio'; },
    },
    draw(s, k) {
      if (s.at == 'files') return CSS + files(s, k);
      if (s.at == 'songs') return k.status() + songs(s, k);
      if (s.at == 'studio') return G.studio.editor(G.studio.of(s.sel, k), k);
      return `${CSS}<div class="mn-black" style="${dark()}">${k.status()}${s.at == 'collage' ? collage(s, k) : ready(s, k)}</div>`;
    },
  });
})();
