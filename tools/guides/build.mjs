// Prepara i dati delle guide animate (src/main/assets/guides/data) dai sorgenti dell'app, così non si scollano:
// - base.js: le icone di ui/Icons.kt, i colori di ui/Theme.kt e l'elenco dei moduli di schermi e guide;
// - words/<lingua>.json: i testi delle guide (guide_*, guides_*) e quelli dell'app che schermi e guide nominano, in ogni lingua.
// Uso, dalla radice: node tools/guides/build.mjs [--check]. Con --check non scrive niente e dice se qualcosa è da rifare.
// Le immagini e i nomi dei file di prova si fanno a parte, con tools/guides/media.py.
import { readFileSync, readdirSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const src = join(root, 'src', 'main');
const out = join(src, 'assets', 'guides');
const kotlin = join(src, 'java', 'net', 'maxeo', 'casadoc', 'ui');

/** Le icone di Icons.kt, di BookIcons.kt e quella di «Dal computer», col nome scritto nell'icona: per ognuna tratto o pieno, il disegno e lo spessore. */
export function icons() {
  const text = ['Icons.kt', 'books/BookIcons.kt', 'web/WebAccessScreen.kt'].map(f => readFileSync(join(kotlin, f), 'utf8')).join('\n');
  const all = {};
  for (const m of text.matchAll(/val \w+ = (?:Icons\.)?(stroke|solid)\("(\w+)", ((?:"[^"]*"\s*\+?\s*)+)(?:, ([\d.]+)f)?\)/g))
    all[m[2]] = [m[1], [...m[3].matchAll(/"([^"]*)"/g)].map(x => x[1]).join(''), Number(m[4] || 1.9)];
  return all;
}

/** I colori dei due temi, coi nomi di Material (primary, onPrimary…). */
export function theme() {
  const text = readFileSync(join(kotlin, 'Theme.kt'), 'utf8');
  const scheme = name => {
    const body = text.slice(text.indexOf(`private val ${name} = `)).split('\n)')[0];
    const colors = {};
    for (const m of body.matchAll(/(\w+) = Color(?:\(0xFF([0-9A-Fa-f]{6})\)|\.(White|Black))/g)) colors[m[1]] = m[2] ? '#' + m[2] : m[3] == 'White' ? '#FFFFFF' : '#000000';
    return colors;
  };
  return { light: scheme('Light'), dark: scheme('Dark') };
}

/** I moduli, nell'ordine in cui si caricano: prima gli schermi, poi le guide. */
export function parts() {
  return ['screens', 'guides'].flatMap(d => readdirSync(join(out, d)).filter(f => f.endsWith('.js')).sort().map(f => `${d}/${f}`));
}

// i testi come li legge Android: virgolette, \' \n \uXXXX ed entità
const unescape = raw => {
  let s = raw.trim();
  if (s.startsWith('"') && s.endsWith('"')) s = s.slice(1, -1);
  s = s.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(+n))
    .replace(/&#x([0-9a-f]+);/gi, (_, n) => String.fromCodePoint(parseInt(n, 16))).replace(/&amp;/g, '&');
  return s.replace(/\\(u[0-9a-fA-F]{4}|.)/g, (_, c) => c.length == 5 ? String.fromCharCode(parseInt(c.slice(1), 16)) : c == 'n' ? '\n' : c == 't' ? '\t' : c);
};

/** I testi di una cartella values*: stringhe e plurali. */
export function texts(folder) {
  const all = {};
  for (const f of readdirSync(folder).filter(f => f.startsWith('strings') && f.endsWith('.xml'))) {
    const xml = readFileSync(join(folder, f), 'utf8').replace(/<!--[\s\S]*?-->/g, '');
    for (const m of xml.matchAll(/<string name="(\w+)"[^>]*>([\s\S]*?)<\/string>/g)) all[m[1]] = unescape(m[2]);
    for (const m of xml.matchAll(/<plurals name="(\w+)"[^>]*>([\s\S]*?)<\/plurals>/g))
      all[m[1]] = Object.fromEntries([...m[2].matchAll(/<item quantity="(\w+)">([\s\S]*?)<\/item>/g)].map(x => [x[1], unescape(x[2])]));
  }
  return all;
}

/** Le lingue dell'app: { tag: cartella }, l'inglese da values. */
export function languages() {
  const res = join(src, 'res');
  const found = {};
  for (const d of readdirSync(res).filter(d => d == 'values' || d.startsWith('values-'))) {
    const t = texts(join(res, d));
    if (t.language_tag) found[t.language_tag] = join(res, d);
  }
  return found;
}

/** Le chiavi che schermi e guide usano: ogni letterale che è il nome di un testo dell'app, più quelli delle guide. */
export function keys(english) {
  const used = new Set(Object.keys(english).filter(k => k.startsWith('guide_') || k.startsWith('guides_')));
  for (const p of parts()) for (const m of readFileSync(join(out, p), 'utf8').matchAll(/['"`]([a-z][a-z0-9_]*)['"`]/g)) if (m[1] in english) used.add(m[1]);
  // la barra delle parti dell'app e i tasti comuni li disegna il motore
  for (const m of readFileSync(join(out, 'engine.js'), 'utf8').matchAll(/'([a-z][a-z0-9_]*)'/g)) if (m[1] in english) used.add(m[1]);
  return [...used].sort();
}

/** Tutti i file da scrivere: percorso relativo a assets/guides → contenuto. */
export function build() {
  const files = {};
  files['data/base.js'] = `// fatto da tools/guides/build.mjs: non modificare a mano\n'use strict';\nObject.assign(CasaGuides, ${JSON.stringify({ icons: icons(), theme: theme(), parts: parts() })});\n`;
  const langs = languages(), english = texts(langs.en), wanted = keys(english);
  for (const [tag, folder] of Object.entries(langs)) {
    const own = Object.assign({}, english, texts(folder));
    files[`data/words/${tag}.json`] = JSON.stringify(Object.fromEntries(wanted.map(k => [k, own[k]])), null, 0) + '\n';
  }
  return files;
}

if (process.argv[1] && fileURLToPath(import.meta.url) == process.argv[1]) {
  const check = process.argv.includes('--check'), stale = [];
  for (const [path, text] of Object.entries(build())) {
    const at = join(out, path);
    if (existsSync(at) && readFileSync(at, 'utf8') == text) continue;
    if (check) stale.push(path);
    else {
      mkdirSync(dirname(at), { recursive: true });
      writeFileSync(at, text);
      console.log('scritto', path);
    }
  }
  if (stale.length) {
    console.error('Da rifare con node tools/guides/build.mjs: ' + stale.join(', '));
    process.exit(1);
  }
}
