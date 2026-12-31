/*
 * I codici QR e a barre: il lettore (ui/code/ReadCodeScreen.kt, ui/code/CodeResult.kt) e «Crea un codice» (ui/code/CreateCodeScreen.kt), a
 * partire da Strumenti. I due QR sono veri e si leggono: contengono LINK e la rete NET con la password PASS. L'EAN si calcola qui, coi numeri
 * da 20 a 29 che i negozi usano al loro interno: non è di nessun prodotto.
 */
'use strict';
(() => {
  const G = CasaGuides;
  const LINK = 'https://example.com/menu', NET = 'Casa-WiFi', PASS = 'Ospiti2026', NUMBER = '200123456789';
  // una riga per numero, in esadecimale: i bit accesi sono i quadretti neri
  const QR = {
    link: '1fc897f 105bf41 174e45d 175ae5d 174595d 1054641 1fd557f 1500 1f7d8aa 18288a2 a5bf2b cbe761 16eaed7 129d92a 156c67b 16b97f1 1c51df4 14318 1fdf557 1046519 1753ff4 1759adf 1754e0d 10581b9 1fd0cff',
    wifi: '1fc8ca7f 105bbd41 174e405d 175a125d 1745835d 1054e441 1fd5557f 19700 1f7d7caa 5980956 14b2de8 60e44d3 eda323c 81dcfb6 940e9a4 115a348 e61792b 1e2401da 16472db0 11064111 1bda3bfc 11c114 1fdcf754 1049a518 175d49f8 175c1e1b 175b247e 1056719a 1fd63a58',
  };
  const CSS = `<style>
.cd-view{flex:1;position:relative;overflow:hidden;background:linear-gradient(160deg,#6b5642,#3e3024);min-height:0}
.cd-card{position:absolute;left:50%;top:50%;width:120px;padding:12px 12px 8px;background:#fbfaf6;color:#2b2b2b;border-radius:8px;box-shadow:0 6px 18px #0006;text-align:center;font-size:11px;transition:transform .25s}
.cd-card svg{width:100%!important;height:auto!important}
.cd-under{padding:14px 16px 30px;display:grid;gap:12px;text-align:center;font-size:16px;flex:none}
.cd-zoom{position:relative;height:44px;margin:0 8px}.cd-zoom:before{content:"";position:absolute;left:0;right:0;top:20px;height:5px;border-radius:3px;background:var(--secondaryContainer)}
.cd-zoom i{position:absolute;top:0;width:44px;height:44px;margin-left:-22px;display:grid;place-items:center}.cd-zoom i.k:after{content:"";width:5px;height:36px;border-radius:3px;background:var(--primary)}
.cd-b{display:flex!important;align-items:center;justify-content:center;gap:8px;min-height:48px;border-radius:99px!important;border:1px solid var(--outline)!important;color:var(--primary)!important;font-size:14px;font-weight:500;padding:0 16px!important}
.cd-b.fill{background:var(--primary)!important;color:var(--onPrimary)!important;border:0!important}.cd-b.soft{background:var(--secondaryContainer)!important;color:var(--onSecondaryContainer)!important;border:0!important}.cd-b svg{width:20px;height:20px}
.cd-page{flex:1;overflow-y:auto;scrollbar-width:none;min-height:0;padding:10px 16px 28px;display:flex;flex-direction:column;gap:10px}.cd-page::-webkit-scrollbar{display:none}.cd-page>*{flex:none}
.cd-page h5{margin:4px 0 0;font-size:14px;font-weight:500}
.cd-in{background:var(--surfaceContainer);border-radius:16px;padding:16px;display:grid;gap:8px;font-size:16px;overflow-wrap:anywhere}.cd-in small{display:block;font-size:12px;color:var(--onSurfaceVariant)}
.cd-chips{display:flex;flex-wrap:wrap;gap:8px}.cd-chips .chip{min-height:36px}
.cd-code{align-self:center;background:#fff;border-radius:8px;overflow:hidden}.cd-code svg{width:100%!important;height:auto!important}
.cd-acts{display:flex;flex-wrap:wrap;gap:8px;justify-content:center}
</style>`;

  const qr = name => {
    const rows = QR[name].split(' ').map(x => parseInt(x, 16)), n = rows.length;
    let d = '';
    rows.forEach((r, y) => { for (let x = 0; x < n; x++) if (r >> (n - 1 - x) & 1) d += `M${x + 2} ${y + 2}h1v1h-1z`; });
    return `<svg viewBox="0 0 ${n + 4} ${n + 4}" shape-rendering="crispEdges"><path fill="#000" d="${d}"/></svg>`;
  };

  /** Le 13 cifre di [text], con quella di controllo; null finché non ne ha 12. */
  const ean = text => {
    const t = text.replace(/\D/g, '').slice(0, 12);
    if (t.length < 12) return null;
    return t + (10 - [...t].reduce((n, c, i) => n + c * (i % 2 ? 3 : 1), 0) % 10) % 10;
  };
  /** Il disegno di un EAN-13, con le cifre divise come sulle confezioni. */
  const bars = (digits, caption) => {
    const L = ['0001101', '0011001', '0010011', '0111101', '0100011', '0110001', '0101111', '0111011', '0110111', '0001011'];
    const flip = s => [...s].map(c => 1 - c).join(''), back = s => [...s].reverse().join('');
    const odd = ['LLLLLL', 'LLGLGG', 'LLGGLG', 'LLGGGL', 'LGLLGG', 'LGGLLG', 'LGGGLL', 'LGLGLG', 'LGLGGL', 'LGGLGL'][digits[0]];
    const bits = '101' + [...digits.slice(1, 7)].map((c, i) => odd[i] == 'L' ? L[c] : back(flip(L[c]))).join('') + '01010' + [...digits.slice(7)].map(c => flip(L[c])).join('') + '101';
    const d = [...bits].map((b, x) => b == '1' ? `M${x + 11} 6h1v50h-1z` : '').join('');
    const word = (x, t, w) => `<text x="${x}" y="66" text-anchor="middle" font-size="9" font-family="Roboto,system-ui,sans-serif" fill="#000"${w ? ` textLength="${w}"` : ''}>${t}</text>`;
    return `<svg viewBox="0 0 117 ${caption ? 72 : 62}" shape-rendering="crispEdges"><path fill="#000" d="${d}"/>${caption ? word(6, digits[0]) + word(35, digits.slice(1, 7), 38) + word(82, digits.slice(7), 38) : ''}</svg>`;
  };

  const top = (k, title) => k.top('home', k.w(title));

  const read = (s, k) => top(k, 'codes_read').replace('</b>', `</b>${k.btn('none', 'Torch', k.w('codes_torch'))}`)
    + `<div class="cd-view"><div class="cd-card" style="transform:translate(-50%,-50%) scale(${(0.5 + s.zoom * 1.1).toFixed(2)})">${qr('link')}</div></div>`
    + `<div class="cd-under"><div>${k.w('codes_point')}</div><div class="cd-zoom"><i data-t="far" style="left:70%"></i><i class="k" data-t="zoom" style="left:${s.zoom * 100}%"></i></div>`
    + `<button class="cd-b soft"${k.on('photos', null, { t: 'photos' })}>${k.ico('Gallery')}${k.w('codes_from_photo')}</button></div>`;

  const button = (k, a, icon, label, cls = '') => `<button class="cd-b${cls}"${k.on(a, null, { t: a == 'none' ? null : a })}>${k.ico(icon)}${k.w(label)}</button>`;
  const result = (s, k) => {
    const wifi = s.found == 'wifi';
    const inside = wifi ? `<div><small>${k.w('codes_network_name')}</small>${NET}</div><div style="display:flex;align-items:center"><div style="flex:1"><small>${k.w('codes_password')}</small>••••••••</div>${k.btn('none', 'Eye', k.w('common_password_show'))}</div>` : LINK;
    return top(k, 'codes_read') + `<div class="cd-page"><b style="font-weight:500;font-size:16px">${k.w(wifi ? 'codes_wifi' : 'codes_kind_link')} · QR</b><div class="cd-in">${inside}</div>`
      + (wifi ? button(k, 'copy', 'Copy', 'codes_copy_password', ' fill') + button(k, 'none', 'Settings', 'codes_wifi_settings')
        : button(k, 'none', 'Globe', 'common_open', ' fill') + button(k, 'copy', 'Copy', 'common_copy') + button(k, 'none', 'Share', 'common_share'))
      + `<button class="cd-b" style="border:0!important"${k.on('again', null, { t: 'again' })}>${k.w('codes_again')}</button></div>` + k.toast(s);
  };

  // la foto si sceglie come dappertutto (ui/files/PickerScreen.kt)
  const photos = (s, k) => {
    const day = new Intl.DateTimeFormat(k.lang, { day: 'numeric', month: 'short' }).format(new Date(2026, 11, 26));
    const code = k.row({ t: 'photo', a: 'pick', title: 'Wi-Fi.jpg', sub: `213 kB · ${day}`, icon: 'Photo' }).replace(/<div class="ic">[\s\S]*?<\/div>/, `<div class="ic" style="background:#fff">${qr('wifi')}</div>`);
    return k.top('again', k.w('files_pick_photos'), k.btn('none', 'Search', k.w('common_search')))
      + `<div class="list">${code}${['lighthouse', 'lake', 'dunes'].map(n => k.row({ a: 'none', title: `${k.d.names[n]}.jpg`, sub: `213 kB · ${day}`, thumb: k.img(n) })).join('')}</div>`;
  };

  const create = (s, k) => {
    const chip = (a, v, label, on) => `<button class="chip${on ? ' on' : ''}"${k.on(a, v, { t: v })}>${label}</button>`;
    const field = (id, label, secret) => `<label class="fx-field${s.on == id ? ' on' : ''}" style="margin:0"><em>${k.w(label)}</em><input data-in="${id}" data-t="${id}" value="${k.esc(s[id])}"${secret ? ' type="password"' : ''} autocomplete="off" spellcheck="false"></label>`;
    const product = s.code == 'EAN-13', number = product ? ean(s.text) : null;
    const kinds = list => `<div class="cd-chips">${list.map(x => chip('code', x, x, s.code == x)).join('')}</div>`;
    const wifi = s.making == 'wifi';
    const form = wifi ? field('network', 'codes_network_name') + field('password', 'codes_password', 1) + G.fx.toggle(' data-a="none" style="padding:0!important"', k.w('codes_open_network'), false) + G.fx.toggle(' data-a="none" style="padding:0!important"', k.w('codes_hidden_network'), false)
        + `<div style="font-size:12px;color:var(--onSurfaceVariant)">${k.w('codes_wifi_where')}</div><div style="display:flex">${button(k, 'none', 'Settings', 'codes_wifi_settings')}</div>`
      : field('text', product ? 'codes_number' : 'codes_make_text') + (product ? `<div style="font-size:12px;color:var(--onSurfaceVariant)">${k.w('codes_number_hint', 'EAN-13', 13)}</div>` : '')
        + `<h5>${k.w('codes_square')}</h5>` + kinds(['QR', 'Aztec', 'PDF417', 'Data Matrix']) + `<h5>${k.w('codes_bars')}</h5>` + kinds(['Code 128', 'Code 39', 'ITF', 'EAN-13', 'EAN-8', 'UPC-A', 'UPC-E'])
        + (product ? G.fx.toggle(k.on('caption') + ' style="padding:0!important"', k.w('codes_caption'), s.caption, null, 'caption') : '');
    const drawn = wifi ? s.network && s.password && `<div class="cd-code" style="width:230px">${qr('wifi')}</div>` : number && `<div class="cd-code" style="width:300px">${bars(number, s.caption)}</div>`;
    const made = drawn ? drawn + `<div class="cd-acts">${button(k, 'save', 'Save', 'codes_save_png')}${[['Save', 'codes_save_svg'], ['Share', 'common_share'], ['Print', 'common_print'], ['Notes', 'codes_to_note'], ['Gallery', 'codes_to_photo']].map(([i, l]) => button(k, 'none', i, l)).join('')}</div>`
      : `<div style="text-align:center;padding:12px 0">${k.w('codes_fill')}</div>`;
    return top(k, 'codes_create') + `<div class="cd-page" data-scroll="code"><div class="cd-chips">${chip('making', 'text', k.w('codes_make_text'), !wifi)}${chip('making', 'wifi', k.w('codes_wifi'), wifi)}${chip('making', 'contact', k.w('codes_contact'), false)}</div>${form}${made}</div>` + k.toast(s);
  };

  G.screen('codes', {
    start: () => ({ at: 'tools', zoom: 0.1, found: 'link', making: 'text', code: 'QR', text: '', network: '', password: '', caption: true, on: '' }),
    act: {
      none() {},
      home(s) { s.at = 'tools'; },
      // il lettore
      readcode(s) { s.at = 'read'; s.zoom = 0.1; },
      zoom(s, v) { s.zoom = v; },
      see(s) { s.at = 'result'; s.found = 'link'; },
      again(s) { s.at = 'read'; s.zoom = 0.1; },
      photos(s) { s.at = 'photos'; },
      pick(s) { s.at = 'result'; s.found = 'wifi'; },
      copy(s, v, k) { s.toast = k.w('common_copied'); },
      // la creazione
      createcode(s) { s.at = 'create'; },
      making(s, v) { if (v != 'contact') s.making = v; },
      code(s, v) { s.code = v; },
      text(s, v) { s.text = v; s.on = 'text'; },
      network(s, v) { s.network = v; s.on = 'network'; },
      password(s, v) { s.password = v; s.on = 'password'; },
      caption(s) { s.caption = !s.caption; s.on = ''; },
      save(s, v, k) { s.toast = k.w('common_copy_saved'); },
      // gli altri strumenti di questa pagina
      scan() {}, ocr() {},
    },
    draw(s, k) {
      const views = { tools: G.scan.tools, read, result, photos, create };
      return G.fx.css + G.scan.css + CSS + k.status() + views[s.at](s, k);
    },
  });
  G.codes = { NET, PASS, NUMBER };
})();
