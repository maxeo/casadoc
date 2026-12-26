// Esegue tutte le guide, in tutte le lingue, senza browser: per ogni passo disegna lo schermo, controlla che il bersaglio ci sia e si possa
// toccare, che la frase esista coi suoi nomi, poi fa l'azione. Controlla anche quanti passi ha ogni guida e quanto pesa tutto.
// Uso, dalla radice: node tools/guides/check.mjs. Lo lancia anche GuidesAssetsTest.
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const dir = join(root, 'src', 'main', 'assets', 'guides');
const read = p => readFileSync(join(dir, p), 'utf8');

/** Il motore coi moduli, in un contesto a parte: senza pagina si usano solo stati, disegni e azioni. */
export function load() {
  const box = vm.createContext({ Intl, console });
  box.globalThis = box;
  vm.runInContext(read('engine.js'), box, { filename: 'engine.js' });
  vm.runInContext(read('data/base.js'), box, { filename: 'data/base.js' });
  for (const p of box.CasaGuides.parts) vm.runInContext(read(p), box, { filename: p });
  return box.CasaGuides;
}

// gli elementi dell'HTML con i loro attributi
const tags = html => [...html.matchAll(/<(\w+)((?:\s+[\w-]+(?:="[^"]*")?)*)\s*\/?>/g)].map(m => Object.fromEntries([...m[2].matchAll(/([\w-]+)(?:="([^"]*)")?/g)].map(a => [a[1], a[2] ?? ''])));

/** C'è un elemento che risponde a [selector] (solo la forma [attr="valore"]…), e non è spento? */
function target(html, selector, G) {
  const want = [...selector.matchAll(/\[([\w-]+)(?:="?([^"\]]*)"?)?\]/g)].map(m => [m[1], m[2] == null ? null : G.esc(m[2])]);
  if (!/^(\[[\w-]+(="[^"]*")?\])+$/.test(selector)) return `selettore non supportato: ${selector}, si usa solo [attributo="valore"]`;
  const found = tags(html).filter(t => want.every(([a, v]) => a in t && (v == null || t[a] == v)));
  if (!found.length) return `manca il bersaglio ${selector}`;
  if (found.every(t => 'disabled' in t)) return `il bersaglio ${selector} è spento`;
  return null;
}

export function check() {
  const G = load(), problems = [];
  const langs = readdirSync(join(dir, 'data', 'words')).map(f => f.replace('.json', ''));
  if (!G.order.length) problems.push('nessuna guida');
  for (const id of G.order) {
    const g = G.guides[id];
    if (!G.topics.includes(g.topic)) problems.push(`${id}: argomento sconosciuto ${g.topic}`);
    if (!G.icons[g.icon]) problems.push(`${id}: manca l'icona ${g.icon}`);
    if (g.steps.length < 3 || g.steps.length > 8) problems.push(`${id}: ha ${g.steps.length} passi, ne servono da 3 a 8`);
  }
  for (const lang of langs) {
    const words = JSON.parse(read(`data/words/${lang}.json`)), demo = JSON.parse(read(`data/demo/${lang == 'it' ? 'it' : 'en'}.json`));
    const k = G.context({ lang, words, demo });
    for (const id of G.order) {
      const g = G.guides[id], def = G.screens[g.screen], where = `${lang} ${id}`;
      try {
        if (!def) throw Error(`manca lo schermo ${g.screen}`);
        k.w(`guide_${id}`);
        k.w(`guide_${id}_detail`);
        G.sentence(k, g, g.steps.length);
        const s = Object.assign({ toast: '', fresh: [], scroll: {} }, def.start(k));
        const act = (a, v) => {
          s.toast = '';
          s.fresh = [];
          if (a == 'scroll') return;
          if (!def.act[a]) throw Error(`manca l'azione ${a}`);
          def.act[a].call(def.act, s, v, k);
        };
        g.steps.forEach((st, i) => {
          const at = `${where} passo ${i + 1}`;
          if (!['tap', 'hold', 'type', 'drag', 'scroll'].includes(st.do)) throw Error(`${at}: gesto sconosciuto ${st.do}`);
          const html = def.draw(s, k);
          for (const q of [st.at, st.do == 'drag' ? st.to : null].filter(Boolean)) {
            const p = target(html, q, G);
            if (p) throw Error(`${at}: ${p}`);
          }
          const text = G.sentence(k, g, i);
          if (/%\d*\$?[sd]/.test(text)) throw Error(`${at}: segnaposto senza nome in «${text}»`);
          const v = typeof st.arg == 'function' ? st.arg(k) : st.arg;
          if (st.do == 'type') {
            act(st.act, '');
            act(st.act, v);
          } else if (st.act) act(st.act, v);
        });
        def.draw(s, k);
        if (k.has(`guide_${id}_${g.steps.length + 1}`)) throw Error(`${where}: c'è una frase per un passo che non esiste`);
      } catch (e) {
        problems.push(e.message.startsWith(lang) ? e.message : `${where}: ${e.message}`);
      }
    }
  }
  // tutto quello che va nell'app e sul sito
  const size = d => readdirSync(d).reduce((n, f) => n + (statSync(join(d, f)).isDirectory() ? size(join(d, f)) : statSync(join(d, f)).size), 0);
  const total = size(dir);
  if (total > 1024 * 1024) problems.push(`le guide pesano ${Math.round(total / 1024)} kB, più di 1 MB`);
  return { problems, guides: G.order.length, languages: langs.length, kb: Math.round(total / 1024) };
}

if (process.argv[1] && fileURLToPath(import.meta.url) == process.argv[1]) {
  const r = check();
  if (r.problems.length) {
    console.error(r.problems.join('\n'));
    process.exit(1);
  }
  console.log(`${r.guides} guide in ${r.languages} lingue, tutte fino in fondo; ${r.kb} kB`);
}
