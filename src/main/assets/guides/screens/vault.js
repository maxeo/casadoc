/* La Cassaforte la prima volta: da Documenti (ui/LibraryScreen.kt) ai passi per crearla (ui/vault/VaultSetupPages.kt). Il codice è inventato. */
'use strict';
(() => {
  const G = CasaGuides, CODE = ['7KQM', 'X2RD', 'P9TA', 'W4HN', 'C6VE', '3JBZ', 'M8GF'], CHECK = [1, 4];
  const CSS = `<style>
.vt{flex:1;overflow-y:auto;scrollbar-width:none;min-height:0;padding:6px 16px 12px;display:flex;flex-direction:column;gap:12px}.vt::-webkit-scrollbar{display:none}.vt>*{flex:none}.vt>p{margin:0;font-size:15.5px;color:var(--onSurfaceVariant)}
.vt-foot{flex:none;padding:10px 16px 26px;display:grid;gap:4px}.vt-foot .btn{padding:15px!important;font-size:15.5px!important}.vt-foot .tb{text-align:center!important;padding:12px!important}
.vt-fact{display:flex;gap:14px;align-items:flex-start}.vt-fact b{display:block;font-size:16px;font-weight:500}.vt-fact small{font-size:14px;color:var(--onSurfaceVariant)}
.vt-lev{display:grid!important;gap:6px;width:100%;padding:12px 14px!important;border-radius:14px!important;border:2px solid var(--outlineVariant)!important;background:var(--surfaceContainerLow)!important;font-size:13.5px}.vt-lev.on{border-color:var(--primary)!important}
.vt-lev>div{display:flex;align-items:center;gap:12px}.vt-lev b{font-size:16px;font-weight:500;flex:1}.vt-lev.on .ic{background:var(--primary);color:var(--onPrimary)}.vt-lev em{font-style:normal;font-size:12px;background:var(--secondaryContainer);color:var(--onSecondaryContainer);border-radius:10px;padding:2px 8px}
.vt-code{display:flex;flex-wrap:wrap;gap:8px}.vt-code div{background:var(--surfaceContainerHigh);border-radius:10px;padding:7px 12px;font:500 20px monospace;letter-spacing:1px}.vt-code small{display:block;font:400 11px Roboto,system-ui;color:var(--onSurfaceVariant)}
.vt-warn{display:flex;gap:12px;padding:12px 14px;border-radius:14px;background:var(--tertiaryContainer);color:var(--onTertiaryContainer);font-size:14px}
.vt-line{flex:1;display:flex!important;align-items:center;justify-content:center;gap:8px;min-height:50px;border:1px solid var(--outline)!important;border-radius:99px!important;color:var(--primary)!important;font-weight:500}
</style>`;
  const fact = (k, icon, title, detail, warn) => `<div class="vt-fact"><div class="ic${warn ? ' a' : ''}">${k.ico(icon)}</div><span><b>${k.w(title)}</b><small>${k.w(detail)}</small></span></div>`;
  const page = (s, k, title, body, foot) => k.top('back', k.w(title)) + `<div class="vt">${body}</div><div class="vt-foot">${foot}</div>`;
  const main = (k, act, label, disabled) => `<button class="btn wide"${k.on(act, null, { t: act, disabled })}>${k.w(label)}</button>`;
  const quiet = (k, label) => `<button class="tb" data-a="none">${k.w(label)}</button>`;

  // i nomi scritti per intero: build.mjs prende solo i testi che trova così
  const LEVELS = [['easy', 'Clock', 'vault_level_easy', 'vault_level_easy_pro'], ['recommended', 'Lock', 'vault_level_recommended', 'vault_level_recommended_pro'], ['maximum', 'Key', 'vault_level_maximum', 'vault_level_maximum_pro']];

  const PAGES = {
    what: (s, k) => page(s, k, 'vault_title', `<p>${k.w('vault_what_lead')}</p>${fact(k, 'Safe', 'vault_what_sealed', 'vault_what_sealed_detail')}${fact(k, 'Finger', 'vault_what_yours', 'vault_what_yours_detail')}${fact(k, 'Warning', 'vault_what_lost', 'vault_what_lost_detail', 1)}`, main(k, 'level', 'vault_next') + quiet(k, 'vault_not_now')),
    level: (s, k) => page(s, k, 'vault_choose_level', `<p>${k.w('vault_choose_level_lead')}</p>` + LEVELS.map(([l, i, name, pro]) => `<button class="vt-lev${s.level == l ? ' on' : ''}"${k.on('choose', l, { t: l })}><div><span class="ic">${k.ico(i)}</span><b>${k.w(name)}</b>`
      + `${l == 'recommended' ? `<em>${k.w('vault_level_tag')}</em>` : ''}</div>${k.w(pro)}</button>`).join(''), main(k, 'reserve', 'vault_next')),
    reserve: (s, k) => page(s, k, 'vault_code', `<p>${k.w('vault_code_lead')}</p>${fact(k, 'Restore', 'vault_code_phone', 'vault_code_phone_detail')}${fact(k, 'Lock', 'vault_code_lock', 'vault_code_lock_detail')}${fact(k, 'Warning', 'vault_code_broken', 'vault_code_broken_detail', 1)}`, main(k, 'show', 'vault_code_create') + quiet(k, 'vault_without_code')),
    show: (s, k) => page(s, k, 'vault_show_title', `<p>${k.w('vault_show_lead')}</p><div class="vt-code">${CODE.map((g, i) => `<div><small>${i + 1}</small>${g}</div>`).join('')}</div><div style="display:flex;gap:10px">${[['Print', 'common_print'], ['Save', 'common_save']].map(([i, l]) => `<button class="vt-line" data-a="none">${k.ico(i, 20)}${k.w(l)}</button>`).join('')}</div>`
      + `<div class="vt-warn">${k.ico('Warning')}<span>${k.w('vault_show_note')}</span></div>`, main(k, 'check', 'vault_show_kept')),
    check: (s, k) => page(s, k, 'vault_check_title', `<p>${k.w('vault_check_lead')}</p>${CHECK.map((g, i) => `<label class="fx-field${s.on == i ? ' on' : ''}"><em>${k.w('vault_code_group', g + 1)}</em><input data-in="g${i}" data-t="g${i}" value="${k.esc(s.g[i])}" style="font-family:monospace;letter-spacing:1px" autocomplete="off" spellcheck="false"></label>`).join('')}`,
      main(k, 'verify', 'vault_check') + quiet(k, 'vault_check_again')),
    ready: (s, k) => `<div class="vt" style="justify-content:center;align-items:center;text-align:center"><div class="ic" style="width:72px;height:72px;border-radius:22px">${k.ico('Check', 42)}</div><b style="font-size:24px;font-weight:400">${k.w('vault_ready_title')}</b><p>${k.w('vault_ready_lead', k.w(LEVELS.find(x => x[0] == s.level)[2]))}</p></div>`,
  };
  const BEFORE = { what: 'library', level: 'what', reserve: 'level', show: 'reserve', check: 'show', ready: 'library' };

  G.screen('vault', {
    start: () => ({ at: 'library', level: 'recommended', g: ['', ''], on: -1 }),
    act: {
      none() {}, settings() {}, templates() {}, create() {},
      vault(s) { s.at = 'what'; },
      back(s) { s.at = BEFORE[s.at]; },
      level(s) { s.at = 'level'; },
      choose(s, l) { s.level = l; },
      reserve(s) { s.at = 'reserve'; },
      show(s) { s.at = 'show'; },
      check(s) { s.at = 'check'; },
      g0(s, v) { Object.assign(s, { g: [v.toUpperCase(), s.g[1]], on: 0 }); },
      g1(s, v) { Object.assign(s, { g: [s.g[0], v.toUpperCase()], on: 1 }); },
      verify(s, v, k) {
        const wrong = CHECK.findIndex((g, i) => s.g[i] != CODE[g]);
        if (wrong < 0) s.at = 'ready'; else s.toast = k.w('vault_check_wrong', CHECK[wrong] + 1);
      },
    },
    draw: (s, k) => s.at == 'library' ? G.documents.css + k.status() + G.documents.library(s, k, [{ t: 'vault', a: 'vault', icon: 'Safe', title: k.w('vault_title'), sub: k.w('vault_state_closed') }])
      : G.fx.css + CSS + k.status() + PAGES[s.at](s, k) + k.toast(s),
  });
  G.vault = { groups: CHECK.map(i => CODE[i]) };
})();
