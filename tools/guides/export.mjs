// La cartella delle guide animate per il sito: motore, schermi, guide, immagini, testi e nomi dei tasti in italiano e inglese, più
// mount.js con la funzione che monta un telefono in un elemento (come si usa è scritto lì). Sono gli stessi file dell'app.
// Uso, dalla radice: node tools/guides/export.mjs [cartella], di base build/guides-site. Prima controlla che i dati siano aggiornati.
import { cpSync, mkdirSync, rmSync, readdirSync, copyFileSync, existsSync, readFileSync } from 'node:fs';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { build } from './build.mjs';
import { check } from './check.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, '..', '..');
const src = join(root, 'src', 'main', 'assets', 'guides');
const out = resolve(process.argv[2] || join(root, 'build', 'guides-site'));

const stale = Object.entries(build()).filter(([p, text]) => !existsSync(join(src, p)) || readFileSync(join(src, p), 'utf8') != text).map(([p]) => p);
if (stale.length) {
  console.error('Prima: node tools/guides/build.mjs (da rifare: ' + stale.join(', ') + ')');
  process.exit(1);
}
const { problems } = check();
if (problems.length) {
  console.error(problems.join('\n'));
  process.exit(1);
}

rmSync(out, { recursive: true, force: true });
mkdirSync(join(out, 'data', 'words'), { recursive: true });
for (const f of ['engine.js', 'engine.css', 'data/base.js']) copyFileSync(join(src, f), join(out, f));
for (const d of ['screens', 'guides', 'img', 'data/demo']) cpSync(join(src, d), join(out, d), { recursive: true });
for (const lang of ['it', 'en']) copyFileSync(join(src, 'data', 'words', `${lang}.json`), join(out, 'data', 'words', `${lang}.json`));
copyFileSync(join(here, 'mount.js'), join(out, 'mount.js'));
console.log(`Guide per il sito in ${out}: ${readdirSync(join(out, 'guides')).length} file di guide`);
