/*
 * La fotocamera (ui/camera): i comandi in fila (CameraCommands.kt), la foto (PhotoCameraContent.kt) e il video (CameraContent.kt),
 * il cerchio del fuoco col cursore del sole (Viewfinder.kt, CameraOverlays.kt) e il foglio «Altro» (CameraToolsSheet.kt).
 */
'use strict';
(() => {
  const G = CasaGuides;

  // le icone disegnate accanto alla fotocamera, che data/base.js non ha (CameraCommands.kt, CameraContent.kt, CameraOverlays.kt)
  const OWN = {
    Flash: 'M13 2 4 14h7l-1 8 10-12h-7z',
    FlashOff: 'M13 2 9 8m5 2h6l-3 4m-3 3-4 5 1-8H4l2-3M3 3l18 18',
    Flip: 'M4 9a8 8 0 0 1 14-3l2 2M20 3v5h-5M20 15a8 8 0 0 1-14 3l-2-2M4 21v-5h5',
    Spark: 'M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 3v4M17 5h4',
    Format: 'M5 5h14q2 0 2 2v10q0 2-2 2H5q-2 0-2-2V7q0-2 2-2zM7 12V9h3M17 12v3h-3',
    Quality: 'M5 5h14q2 0 2 2v10q0 2-2 2H5q-2 0-2-2V7q0-2 2-2zM7 9v6M7 12h4M11 9v6M14 9v6h1a3 3 0 0 0 0-6z',
    Rules: 'M4 4h16v16H4zM9.3 4v16M14.7 4v16M4 9.3h16M4 14.7h16',
    Level: 'M2 12h5M17 12h5M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 5v1M12 18v1',
    SlowZoom: 'M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0Zm-2 5 6 6M10 6.5V10l2.5 1.5',
    Mirror: 'M12 3v18M9 7v10H3zM15 7v10h6z',
    Steady: 'M8 7h8q1 0 1 1v8q0 1-1 1H8q-1 0-1-1V8q0-1 1-1zM4 9q-2 3 0 6M20 9q2 3 0 6',
    Two: 'M4 4h16v16H4zM12 12h5v5h-5z',
    Sun: 'M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6 7 7M17 17l1.4 1.4M18.4 5.6 17 7M7 17l-1.4 1.4',
  };
  const icon = (k, name, size) => OWN[name] ? `<svg viewBox="0 0 24 24" aria-hidden="true" style="width:${size}px;height:${size}px" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="${OWN[name]}"/></svg>`
    : k.ico(name, size);

  // il pannello «Altro», nell'ordine di CameraTool: icona, nome, spiegazione, dove si vede
  const TOOLS = {
    lock: ['Lock', 'cam_tool_lock', 'cam_tool_lock_detail'],
    timer: ['Clock', 'cam_timer', 'cam_timer_detail', 'video'],
    grid: ['Rules', 'cam_grid', 'cam_grid_detail'],
    level: ['Level', 'cam_level', 'cam_level_detail'],
    slow: ['SlowZoom', 'cam_slow_zoom', 'cam_slow_zoom_detail', 'video'],
    mirror: ['Mirror', 'cam_mirror', 'cam_mirror_detail', 'photo'],
    steady: ['Steady', 'cam_steady', 'cam_steady_detail', 'video'],
  };
  const FLASH = ['auto', 'on', 'off'], SAID = { auto: 'cam_flash_auto', on: 'cam_flash_on', off: 'cam_flash_off' };
  const FORMATS = [['cam_four_three', '3/4'], ['cam_widescreen', '9/16'], ['cam_square', '1']];
  const after = (list, now) => list[(list.indexOf(now) + 1) % list.length];

  const onOff = (k, on) => k.w(on ? 'office_on' : 'office_off');
  const seconds = (k, n) => n ? new Intl.NumberFormat(k.lang, { style: 'unit', unit: 'second', unitDisplay: 'short' }).format(n) : onOff(k, false);
  const stops = (k, x) => (x > 0 ? '+' : '') + new Intl.NumberFormat(k.lang, { minimumFractionDigits: 1, maximumFractionDigits: 1 }).format(x);
  // «Nome: valore»: [value] è già un testo, k.w lo ripasserebbe da esc
  const pair = (k, key, value) => k.w('cam_said', G.plain(k.w(key)), G.plain(value));
  // quanti secondi di ripresa: lo stato rifatto passo per passo non ha aspettato niente
  const elapsed = s => s.taken + (s.rec == 'on' ? (Date.now() - s.since) / 1000 : 0);
  const clock = n => `${Math.floor(n / 60)}:${String(Math.floor(n) % 60).padStart(2, '0')}`;

  /** Come Fitted: una scritta corta che va a capo fra le parole e, se non basta, rimpicciolisce. */
  const fitted = (text, width, cls = '') => {
    const units = w => [...w].reduce((n, c) => n + (c > '\u2e80' ? 1 : .57), 0);
    const size = Math.max(8, Math.min(11, width / Math.max(...G.plain(text).split(' ').map(units))));
    return `<span class="cm-f ${text.includes(' ') ? '' : 'one '}${cls}" style="font-size:${size.toFixed(1)}px">${text}</span>`;
  };

  // un comando: { i, n, st, act, t, on, off, level }
  const command = (k, c, count) => `<button class="cm-c${c.on ? ' on' : ''}${c.off ? ' off' : ''}"${k.on(c.act || 'none', null, { t: c.t, disabled: c.off })}>${icon(k, c.i, 22)}`
    + `${c.level ? '<i class="cm-lv"><i></i></i>' : ''}${fitted(k.w(c.n), 344 / count - 5)}${c.st ? fitted(c.st, 344 / count - 5, 'v') : ''}</button>`;

  function commands(s, k) {
    const more = { i: 'More', n: 'common_more', act: 'more', t: 'more' }, still = !!s.rec;
    const effects = { i: 'Spark', n: 'cam_effects', st: k.w('cam_none') };
    const list = s.video ? [
      { i: s.light ? 'Flash' : 'FlashOff', n: 'cam_light', st: onOff(k, s.light), act: 'light', t: 'light', on: s.light },
      { i: 'Quality', n: 'convert_quality', st: k.w('cam_format', 'Full HD', 30), off: still },
      { i: 'Mic', n: 'intro_microphone', st: onOff(k, true), level: 1, off: still },
      effects, { i: 'Two', n: 'cam_dual', st: onOff(k, false) }, more,
    ] : [
      { i: s.flash == 'off' ? 'FlashOff' : 'Flash', n: 'cam_flash', st: s.flash == 'auto' ? k.w('cam_auto') : onOff(k, s.flash == 'on'), act: 'flash', t: 'flash', on: s.flash == 'on' },
      { i: 'Clock', n: 'cam_timer', st: seconds(k, s.timer), act: 'timer', t: 'timer', on: s.timer > 0 },
      { i: 'Format', n: 'model_format', st: k.w(FORMATS[s.format][0]), act: 'format', t: 'format' }, effects, more,
    ];
    return `<div class="cm-bar">${list.map(c => command(k, c, list.length)).join('')}</div>`;
  }

  /** Il cerchio del punto toccato, col cursore accanto: il sole sta più in alto quanto più si schiarisce, da −2 a +2. */
  const focus = (s, k) => {
    const y = v => 12 + 144 * (1 - (v + 2) / 4);
    return `<i class="cm-spot"></i><div class="cm-sun"><i style="top:0;height:${y(s.exposure) - 17}px"></i><i style="top:${y(s.exposure) + 17}px;bottom:0"></i>`
      + `<span data-t="sun-to" style="top:${y(1)}px"></span><b data-t="sun" style="top:${y(s.exposure)}px">${icon(k, 'Sun', 24)}</b></div>`;
  };

  const marks = (s, k) => {
    const list = [];
    if (s.on.lock) list.push(['Lock', k.w('cam_tool_lock')]);
    const step = Math.round(s.exposure * 3) / 3;
    if (step) list.push(['Sun', pair(k, 'video_brightness', stops(k, step))]);
    return `<div class="cm-marks">${list.map(([i, t]) => `<span class="cm-pill">${icon(k, i, 18)}${t}</span>`).join('')}</div>`;
  };

  // la foto si vede nel formato in cui uscirà, il video riempie lo schermo
  const picture = (s, k) => `<img src="${k.img('lighthouse')}" alt="" style="filter:brightness(${1 + s.exposure * .4})">`
    + `${s.on.grid ? '<div class="cm-grid"><i></i><i></i><i></i><i></i></div>' : ''}${s.on.level ? '<div class="cm-level"></div>' : ''}`;

  const zoom = (s, k) => `<div class="cm-zoom">${[.5, 1, 2].map(z => `<button class="${z == s.zoom ? 'on' : ''}"${k.on('zoom', z, { t: 'z-' + z })}><span>${new Intl.NumberFormat(k.lang).format(z)}×</span></button>`).join('')}</div>`;

  const round = (k, i, label, act, off) => `<button class="cm-r${off ? ' off' : ''}"${k.on(act, null, { t: act == 'none' ? null : act, disabled: off })}><i>${icon(k, i, 24)}</i>${fitted(k.w(label), 86)}</button>`;

  function shutter(s, k) {
    const left = s.rec ? round(k, s.rec == 'on' ? 'Pause' : 'Play', s.rec == 'on' ? 'audio_pause' : 'audio_resume', 'pause') : round(k, 'Close', 'common_close', 'none');
    const label = k.w(!s.video ? 'document_take_photo' : s.rec ? 'audio_recording_stop' : 'document_record');
    return `<div class="cm-sh">${left}<button class="cm-go${s.video ? ' red' : ''}${s.rec ? ' stop' : ''}"${k.on(s.video ? 'record' : 'none', null, { t: 'shutter' })} aria-label="${label}"><i></i></button>`
      + `${round(k, 'Flip', 'cam_flip', 'none', !!s.rec)}</div><div class="cm-mode">${[['common_photo', 0], ['common_video', 1]].map(([l, v]) =>
        `<button class="${v == s.video ? 'on' : s.rec ? 'off' : ''}"${k.on('mode', v, { t: 'mode-' + v, disabled: !!s.rec })}><span>${k.w(l)}</span></button>`).join('')}</div>`;
  }

  /** Il tempo della ripresa scorre da solo, senza ridisegnare: le cifre sono una striscia che sale di una riga al secondo. */
  const time = (s, k) => {
    const n = elapsed(s);
    if (s.rec == 'paused') return `<span class="cm-pill">${clock(n)} · ${k.w('cam_paused')}</span>`;
    return `<span class="cm-pill"><i class="cm-dot"></i><span class="cm-clock"><span style="animation-delay:-${(n % 60).toFixed(2)}s">${[...Array(60)].map((_, i) => `<b>${clock(i)}</b>`).join('')}</span></span></span>`;
  };

  // toccando una scheda il foglio resta un attimo, che si veda com'è cambiata, e poi scende
  function sheet(s, k) {
    const leaving = s.fresh.includes('sheet');
    if (!s.sheet && !leaving) return '';
    const state = id => id == 'timer' ? seconds(k, s.timer) : id == 'slow' ? seconds(k, 0) : onOff(k, s.on[id]);
    const cards = Object.entries(TOOLS).filter(([, t]) => !t[3] || (t[3] == 'video') == !!s.video).map(([id, [i, name, detail]]) =>
      `<button class="cm-card${s.on[id] ? ' on' : ''}"${k.on('use', id, { t: id })}>${icon(k, i, 24)}<b>${k.w(name)}</b><strong>${state(id)}</strong><small>${k.w(detail)}</small></button>`).join('');
    return `<div class="sheet cm-sheet${leaving ? ' out' : ''}" data-a="close"><div data-a="none"><div class="cm-top"><b>${k.w('common_more')}</b>`
      + `${s.rec ? '' : `<span>${k.ico('Info', 20)}${k.w('guides_how')}</span>`}</div><div class="cm-cards">${cards}</div></div></div>`;
  }

  const css = `<style>
.cm{flex:1;display:flex;flex-direction:column;min-height:0;background:#000;color:#fff;position:relative}.cm .st{color:#ddd;position:relative}
.cm-in{flex:1;display:flex;flex-direction:column;align-items:center;min-height:0;padding:4px 8px 10px;position:relative}
.cm-bar{display:flex;width:100%;flex:none}
.cm .cm-c{flex:1 1 0;min-width:0;display:flex;flex-direction:column;align-items:center;margin:0 1px;padding:5px 1px;min-height:56px;border-radius:14px}
.cm .cm-c.on{background:#fff3}.cm-c.on svg,.cm-c.on .v{color:#fbe3b0!important}.cm .off{opacity:.5}
.cm-f{display:block;line-height:13px;text-align:center;word-break:keep-all;max-width:100%}.cm-f.one{white-space:nowrap}.cm-f.v{font-weight:600;color:#fffc}
.cm-lv{width:34px;height:4px;margin-top:2px;border-radius:9px;background:#ffffff4d;overflow:hidden}.cm-lv i{display:block;height:100%;width:45%;background:#6de789;animation:cm-lv 1.1s ease-in-out infinite alternate}@keyframes cm-lv{from{width:20%}60%{width:65%}to{width:40%}}
.cm-mid{flex:1;min-height:0;width:100%;display:grid;place-items:center;position:relative}
.cm-pic{position:relative;overflow:hidden;max-width:100%;max-height:100%}.cm img{width:100%;height:100%;object-fit:cover;display:block}
.cm-back{position:absolute;inset:0}.cm-back:after{content:"";position:absolute;inset:0;background:linear-gradient(#000000a3,#0000 170px),linear-gradient(#0000 60%,#000000a3)}
.cm-back img{object-position:78% 50%}
.cm-tap{position:absolute;width:44px;height:44px;margin:-22px;left:73%;top:33%;border-radius:50%!important}
.cm-spot{position:absolute;left:73%;top:33%;width:78px;height:78px;margin:-39px;border:2px solid #fbe3b0;border-radius:50%;pointer-events:none}
.cm-sun{position:absolute;left:calc(73% + 39px);top:calc(33% - 84px);width:48px;height:168px;color:#fbe3b0}
.cm-sun>i{position:absolute;left:23px;width:2px;border-radius:2px;background:#fbe3b0cc}.cm-sun>b,.cm-sun>span{position:absolute;left:12px;width:24px;height:24px;margin-top:-12px;border-radius:50%}
.cm-grid i{position:absolute;background:#ffffff8c}.cm-grid i:nth-child(-n+2){top:0;bottom:0;width:1px;left:33.33%}.cm-grid i:nth-child(2){left:66.66%}.cm-grid i:nth-child(n+3){left:0;right:0;height:1px;top:33.33%}.cm-grid i:nth-child(4){top:66.66%}
.cm-level{position:absolute;left:34%;right:34%;top:50%;height:2px;border-radius:2px;background:#6de789}.cm-level:before,.cm-level:after{content:"";position:absolute;width:18px;height:2px;border-radius:2px;background:#6de789;left:-28px}.cm-level:after{left:auto;right:-28px}
.cm-marks{position:absolute;left:4px;right:4px;bottom:8px;display:flex;flex-wrap:wrap;gap:6px;justify-content:center}
.cm-pill{display:inline-flex;align-items:center;gap:6px;min-height:40px;padding:4px 12px;border-radius:99px;background:#000000a3;font-size:13px;font-weight:600}
.cm-dot{width:9px;height:9px;border-radius:50%;background:#e5382c}
.cm-clock{height:18px;overflow:hidden;font-variant-numeric:tabular-nums}.cm-clock>span{display:block;animation:cm-clock 60s steps(60) infinite}.cm-clock b{display:block;height:18px;line-height:18px;font-weight:600}@keyframes cm-clock{to{transform:translateY(-100%)}}
.cm-zoom{display:flex;gap:6px;padding:3px 0;flex:none}.cm .cm-zoom button{width:48px;height:48px;display:grid;place-items:center;border-radius:50%}
.cm-zoom span{display:grid;place-items:center;width:44px;height:44px;border-radius:50%;background:#000000a3;font-size:13px;font-weight:600}.cm-zoom .on span{background:#fff;color:#000}
.cm-sh{display:flex;justify-content:space-between;width:100%;padding-top:8px;flex:none}
.cm .cm-r{width:88px;display:flex;flex-direction:column;align-items:center;border-radius:16px}.cm-r i{width:54px;height:54px;display:grid;place-items:center;border-radius:50%;background:#000000a3}
.cm .cm-go{width:76px;height:76px;border:4px solid #fff;border-radius:50%;display:grid;place-items:center}.cm-go i{width:58px;height:58px;border-radius:29px;background:#fff;transition:.3s}
.cm-go.red i{background:#e5382c}.cm-go.stop i{width:30px;height:30px;border-radius:8px}
.cm-mode{display:flex;flex:none}.cm .cm-mode button{min-width:72px;height:48px;display:grid;place-items:center;border-radius:99px}
.cm-mode span{padding:5px 16px;border-radius:99px;font-size:14px;font-weight:600;white-space:nowrap}.cm-mode .on span{background:#fff;color:#000}
.cm-live{position:absolute;inset:0;border:4px solid #e5382c;border-radius:22px;pointer-events:none;z-index:2}
.cm-said{position:absolute;left:50%;top:50%;transform:translate(-50%,-50%);max-width:92%;width:max-content;padding:10px 20px;border-radius:99px;background:#000000b8;color:#fff;font-size:16px;font-weight:500;text-align:center;z-index:3}
.cm-sheet{color:var(--onSurface)}.cm-sheet>div{background:var(--surfaceContainer);padding:10px 16px 28px}
.cm-top{display:flex;align-items:center;min-height:48px;margin-bottom:12px}.cm-top b{flex:1;padding-left:8px;font-size:22px;font-weight:400}.cm-top span{display:flex;align-items:center;gap:8px;padding:0 12px;color:var(--primary);font-size:14px;font-weight:500}
.cm-cards{display:grid;grid-template-columns:1fr 1fr;gap:8px}
.cm-sheet .cm-card{display:flex;flex-direction:column;gap:4px;padding:12px;border-radius:12px;background:var(--surfaceContainerHigh);min-width:0}.cm-card svg{color:var(--onSurfaceVariant)}
.cm-card b{font-size:14px;font-weight:500;overflow-wrap:anywhere}.cm-card strong{font-size:14px;color:var(--primary)}.cm-card small{font-size:12px;line-height:16px;color:var(--onSurfaceVariant)}
.cm-sheet .cm-card.on{background:var(--secondaryContainer);box-shadow:inset 0 0 0 2px var(--primary)}.cm-card.on svg{color:var(--primary)}
.cm-sheet.out{visibility:hidden;pointer-events:none;animation:cm-fade 1.2s}.cm-sheet.out>div{animation:cm-down 1.2s}
@keyframes cm-fade{from,75%{visibility:visible;background:#0006}to{visibility:visible;background:#0000}}@keyframes cm-down{from,75%{transform:none}to{transform:translateY(100%)}}
</style>`;

  G.screen('camera', {
    start: () => ({ video: 0, flash: 'auto', timer: 0, format: 0, zoom: 1, light: false, exposure: 0, focus: false, on: { lock: false, grid: false, level: false, mirror: false, steady: true }, sheet: false, rec: '', taken: 0, since: 0 }),
    draw(s, k) {
      const said = s.toast ? `<div class="cm-said" role="status">${s.toast}</div>` : '';
      const tap = `<button class="cm-tap"${k.on('focus', null, { t: 'spot' })}></button>${s.focus ? focus(s, k) : ''}`;
      const body = s.video
        ? `<div class="cm-back" data-a="focus">${picture(s, k)}</div>${k.status()}<div class="cm-in">${commands(s, k)}${s.rec ? `<div style="padding-top:4px">${time(s, k)}</div>` : ''}`
          + `<div class="cm-mid">${tap}${marks(s, k)}</div>`
        : `${k.status()}<div class="cm-in">${commands(s, k)}<div class="cm-mid"><div class="cm-pic" data-a="focus" style="aspect-ratio:${FORMATS[s.format][1]};${s.format == 1 ? 'height' : 'width'}:100%">${picture(s, k)}${tap}${marks(s, k)}</div></div>`;
      return css + `<div class="cm">${body}${zoom(s, k)}${shutter(s, k)}</div>${s.rec == 'on' ? '<div class="cm-live"></div>' : ''}${said}</div>${sheet(s, k)}`;
    },
    act: {
      none() {},
      focus(s) { s.focus = true; },
      expose(s, v) { s.exposure = v; },
      flash(s, v, k) { s.focus = false; s.flash = after(FLASH, s.flash); s.toast = k.w(SAID[s.flash]); },
      light(s, v, k) { s.focus = false; s.light = !s.light; s.toast = pair(k, 'cam_light', onOff(k, s.light)); },
      timer(s, v, k) { s.focus = false; s.timer = after([0, 3, 10], s.timer); s.toast = pair(k, 'cam_timer', seconds(k, s.timer)); },
      format(s, v, k) { s.focus = false; s.format = (s.format + 1) % FORMATS.length; s.toast = pair(k, 'model_format', k.w(FORMATS[s.format][0])); },
      zoom(s, v) { s.zoom = +v; },
      more(s) { s.focus = false; s.sheet = true; },
      close(s) { s.sheet = false; },
      use(s, id, k) {
        if (id == 'timer') return this.timer(s, null, k);
        if (!(id in s.on)) return;
        s.on[id] = !s.on[id];
        s.toast = pair(k, TOOLS[id][1], onOff(k, s.on[id]));
        s.sheet = false;
        s.fresh = ['sheet'];
      },
      // cambiando modo la fotocamera riparte: la luminosità torna a zero, la griglia resta
      mode(s, v) { s.video = +v; s.focus = false; s.exposure = 0; s.zoom = 1; s.on.lock = false; },
      record(s) {
        s.focus = false;
        Object.assign(s, s.rec ? { rec: '', taken: 0 } : { rec: 'on', taken: 0, since: Date.now() });
      },
      pause(s, v, k) {
        if (s.rec == 'on') Object.assign(s, { taken: Math.max(3, elapsed(s)), rec: 'paused', toast: k.w('cam_paused') });
        else Object.assign(s, { rec: 'on', since: Date.now(), toast: k.w('audio_resume') });
      },
    },
  });
})();
