// Le riprese separate composte dalla pagina contro l'immagine intera del telefono, punto per punto: node pages/pieces.mjs <cartella>, con quello che PiecesDeviceTest lascia in
// `files/pieces-out`. Scrive la differenza massima di ogni forma, e accanto alle immagini quelle composte se c'è anche `--save`.
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { chromium } from "playwright-core";
import { Phone } from "./phone.mjs";

const [dir, save] = process.argv.slice(2);
const browser = process.env.CHROME ? await chromium.connectOverCDP(process.env.CHROME) : await chromium.launch({ channel: "chrome" });
const phone = await new Phone("video").start();
const context = await browser.newContext();
const page = await context.newPage();
await page.route("**/pieces/*", (r) => r.fulfill({ body: readFileSync(join(dir, r.request().url().split("/").at(-1))) }));
await page.goto(`http://phone.test:${phone.port}/edit/compose.js`);
const cases = JSON.parse(readFileSync(join(dir, "casi.json"), "utf8"));
const rows = await page.evaluate(async ([cases, save]) => {
  const { compose, unpack } = await import("/edit/scene.js");
  const { Composer } = await import("/edit/compose.js");
  const canvas = document.createElement("canvas");
  const composer = new Composer(canvas);
  const plain = new OffscreenCanvas(1, 1).getContext("2d", { willReadFrequently: true });
  const read = (image) => {
    plain.canvas.width = image.width;
    plain.canvas.height = image.height;
    plain.drawImage(image, 0, 0);
    return plain.getImageData(0, 0, image.width, image.height).data;
  };
  const rows = [];
  let pack = null;
  let all = null;
  for (const c of cases) {
    if (c.pieces !== pack) all = await unpack(composer, new Uint8Array(await (await fetch(`/pieces/${(pack = c.pieces)}`)).arrayBuffer()));
    const right = read(await createImageBitmap(await (await fetch(`/pieces/${c.picture}`)).blob()));
    const from = performance.now();
    compose(composer, all, (l) => ({ ...l.look, ...c.looks[l.id], first: { ...l.look.first, ...c.looks[l.id]?.first }, other: { ...l.look.other, ...c.looks[l.id]?.other } }), (id) => c.titles[id]);
    const made = read(canvas);
    let most = 0;
    let sum = 0;
    let far = 0;
    let light = 0;
    let at = 0;
    for (let i = 0; i < right.length; i += 4) {
      const d = Math.max(Math.abs(right[i] - made[i]), Math.abs(right[i + 1] - made[i + 1]), Math.abs(right[i + 2] - made[i + 2]));
      if (d > most) [most, at] = [d, i / 4];
      // il JPEG dimezza il colore e sporca i bordi fra due tinte; una forma fuori posto si vede anche nella luce
      const l = Math.abs((right[i] - made[i]) * 0.299 + (right[i + 1] - made[i + 1]) * 0.587 + (right[i + 2] - made[i + 2]) * 0.114);
      if (l > light) light = l;
      if (l > 24) far++;
      sum += d;
    }
    rows.push({ name: c.name, most, light, at: [at % canvas.width, Math.floor(at / canvas.width)], mean: sum / (right.length / 4), far: (far / (right.length / 4)) * 100, ms: performance.now() - from, picture: c.picture, image: save ? canvas.toDataURL("image/png") : null });
  }
  return rows;
}, [cases, !!save]);
for (const r of rows) {
  console.log(`${r.name.padEnd(42)} massima ${String(r.most).padStart(3)} in ${r.at}  media ${r.mean.toFixed(2)}  luce ${r.light.toFixed(0).padStart(3)}, oltre 24: ${r.far.toFixed(3)}%`);
  if (r.image) writeFileSync(join(dir, `pagina-${r.picture}`), Buffer.from(r.image.split(",")[1], "base64"));
}
const worst = rows.toSorted((a, b) => b.far - a.far)[0];
console.log(`${rows.length} confronti; la più lontana è «${worst.name}»`);
await context.close();
phone.stop();
await browser.close();
process.exit(rows.every((r) => r.far < 0.15) ? 0 : 1);
