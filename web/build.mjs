// Costruisce l'editor dell'app in un file JS e uno CSS dentro ../src/main/assets/editor, tracciati: per l'app non serve node.
//   npm ci && npm run build
import { build, transform } from "esbuild";
import { readFileSync, readdirSync, existsSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

const here = fileURLToPath(new URL(".", import.meta.url));
const out = `${here}../src/main/assets/editor/`;
const common = { bundle: true, write: false, charset: "utf8", legalComments: "none", logLevel: "warning" };
// come la WebView dei telefoni più vecchi che l'app accetta, purché aggiornata
const target = "chrome111";

const js = await build({ ...common, entryPoints: [`${here}src/editor.ts`], format: "iife", minify: true, target, metafile: true });
const styles = await build({ ...common, entryPoints: [`${here}src/casadoc-style.ts`], format: "esm" });
const { LIVE_STYLE } = await import(`data:text/javascript;base64,${Buffer.from(styles.outputFiles[0].contents).toString("base64")}`);
const live = [...LIVE_STYLE.replace(/\/\*[^]*?\*\//g, "").matchAll(/([^{};]+)\{([^{}]*)\}/g)]
  .filter(([, selector]) => selector.includes("cm-") && !selector.includes("cm-cd-peer")).map(([rule]) => rule.trim());
if (live.length < 30) throw new Error(`Solo ${live.length} regole .cm-* in casadoc-style.ts: è cambiato il modo di scriverle?`);
const css = await transform(`${live.join("\n")}\n${readFileSync(`${here}src/editor.css`, "utf8")}`, { loader: "css", minify: true, target });

// le licenze di quello che finisce davvero nel file
const packages = [...new Set(Object.keys(js.metafile.inputs).map((x) => /node_modules\/((?:@[^/]+\/)?[^/]+)/.exec(x)?.[1]).filter(Boolean))].sort();
const texts = new Map();
for (const name of packages) {
  const folder = `${here}node_modules/${name}/`, file = readdirSync(folder).find((x) => /^licen[sc]e/i.test(x));
  if (!file || !existsSync(folder + file)) throw new Error(`Manca la licenza di ${name}`);
  const text = readFileSync(folder + file, "utf8").replace(/\r\n/g, "\n").trim();
  texts.set(text, [...(texts.get(text) ?? []), `${name} ${JSON.parse(readFileSync(`${folder}package.json`, "utf8")).version}`]);
}
const licenses = [...texts].map(([text, names]) => `${names.join("\n")}\n\n${text}\n`).join(`\n${"-".repeat(72)}\n\n`);

writeFileSync(`${out}editor.js`, js.outputFiles[0].contents);
writeFileSync(`${out}editor.css`, css.code);
writeFileSync(`${out}LICENSES.txt`, licenses);
console.log(`editor.js ${(js.outputFiles[0].contents.length / 1024).toFixed(0)} KB, editor.css ${(css.code.length / 1024).toFixed(1)} KB, ${packages.length} pacchetti`);
if (process.argv.includes("--sizes")) {
  const sizes = {};
  for (const [file, x] of Object.entries(Object.values(js.metafile.outputs)[0].inputs)) {
    const name = /legacy-modes\/mode\/[^.]+/.exec(file)?.[0] ?? /node_modules\/((?:@[^/]+\/)?[^/]+)/.exec(file)?.[1] ?? "nostro";
    sizes[name] = (sizes[name] ?? 0) + x.bytesInOutput;
  }
  for (const [name, n] of Object.entries(sizes).sort((a, b) => b[1] - a[1]).slice(0, 25)) console.log(`${(n / 1024).toFixed(1).padStart(7)}  ${name}`);
}
