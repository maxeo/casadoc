// Prove della pagina che modifica i video, nel Chrome del PC con un telefono finto: npm run pages
//   CHROME=http://127.0.0.1:9377 node pages/video.test.mjs [parola]   usa un Chrome già aperto, e fa solo le prove che hanno quella parola nel nome
import { chromium } from "playwright-core";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { Phone, modules } from "./phone.mjs";
import { total } from "./montage.mjs";

const S = 1_000_000;
const browser = process.env.CHROME ? await chromium.connectOverCDP(process.env.CHROME) : await chromium.launch({ channel: "chrome", args: ["--host-resolver-rules=MAP phone.test 127.0.0.1", "--mute-audio"] });

/** L'immagine ferma, di un colore, e un video che va, di un altro: così si vede quale delle due si sta guardando. */
async function shots(page, long) {
  return page.evaluate(async (long) => {
    const text = async (blob) => new Promise((done) => { const r = new FileReader(); r.onload = () => done(r.result.split(",")[1]); r.readAsDataURL(blob); });
    const c = Object.assign(document.createElement("canvas"), { width: 1600, height: 900 });
    const g = c.getContext("2d");
    for (let i = 0; i < 12; i++) { g.fillStyle = `hsl(${i * 30} 60% 50%)`; g.fillRect((i % 4) * 400, Math.floor(i / 4) * 300, 400, 300); }
    const still = c.toDataURL("image/jpeg", 0.8).split(",")[1];
    const m = Object.assign(document.createElement("canvas"), { width: 320, height: 180 });
    const n = m.getContext("2d");
    const type = "video/webm;codecs=vp8";
    const r = new MediaRecorder(m.captureStream(25), { mimeType: type });
    const parts = [];
    r.ondataavailable = (e) => parts.push(e.data);
    let on = true;
    const from = performance.now();
    const go = () => { n.fillStyle = `rgb(0 ${160 + ((performance.now() - from) / 100) % 60} 0)`; n.fillRect(0, 0, 320, 180); if (on) setTimeout(go, 30); };
    go();
    r.start(200);
    await new Promise((ok) => setTimeout(ok, long));
    const end = new Promise((ok) => { r.onstop = ok; });
    r.stop();
    await end;
    on = false;
    return { still, film: await text(new Blob(parts)), type };
  }, long);
}
const kept = {};
const made = async (site, long) => {
  const page = await (await browser.newContext()).newPage();
  await page.goto(site);
  const x = await shots(page, long);
  await page.context().close();
  return { jpeg: Buffer.from(x.still, "base64"), film: { type: x.type, bytes: Buffer.from(x.film, "base64") } };
};

async function open({ change, width = 1440, height = 900, before, film } = {}) {
  const context = await browser.newContext({ viewport: { width, height }, acceptDownloads: true });
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.stack));
  page.on("console", (m) => m.type() === "error" && !/Failed to load resource|ERR_/.test(m.text()) && errors.push(m.text()));
  const phone = await new Phone("video").start();
  const site = `http://phone.test:${phone.port}`;
  Object.assign(phone, await (kept[!!film] ??= made(site, film ? 6000 : 50)));
  change?.(phone);
  if (before) await page.addInitScript(before);
  await page.goto(site);
  await page.evaluate(() => sessionStorage.setItem("editing", JSON.stringify({ at: "phone:prova/faro.mp4", name: "faro.mp4", folder: "phone:prova", files: true })));
  await page.goto(`${site}/edit/video.html`);
  const p = {
    page, phone, errors, context,
    k: (name) => page.locator(`[data-k="${name}"]`),
    click: (name, more) => page.locator(`[data-k="${name}"]`).first().click(more),
    ready: () => page.locator('[data-k="bit:uno"]').waitFor(),
    settled: () => page.waitForFunction(async (r) => (await import("/edit/shell.js")).edit.state?.revision >= r, phone.revision),
    /** La pagina ha finito di mandare i comandi del gesto di prima: più colpi dello stesso tasto sono più comandi, e quello dopo non va scambiato con uno di loro. */
    async quiet() {
      for (let n = -1, same = 0; same < 3; await page.waitForTimeout(30)) {
        same = n === phone.orders.length ? same + 1 : 0;
        n = phone.orders.length;
      }
      await p.settled();
    },
    async does(name, work) {
      await p.quiet();
      const from = phone.orders.length;
      await work();
      const end = Date.now() + 6000;
      for (;;) {
        const o = phone.orders.slice(from).find((x) => x.do === name && !x.live);
        if (o) {
          await p.settled();
          await page.waitForTimeout(40);
          return o;
        }
        if (Date.now() > end) throw new Error(`non è arrivato «${name}»; sono arrivati ${phone.orders.slice(from).map((x) => x.do)}; ${errors}; ${phone.wrong}`);
        await page.waitForTimeout(15);
      }
    },
    /** Aspetta che [f], nella pagina, dica di sì. */
    async until(f) {
      for (const end = Date.now() + 8000; !(await page.evaluate(f)); await page.waitForTimeout(30)) if (Date.now() > end) throw new Error(`non succede: ${f}`);
    },
    bench: (f, x) => page.evaluate(`(async () => (${f})((await import("/edit/bench.js")).bench, ${JSON.stringify(x ?? null)}))()`),
    /** Porta l'indicatore a [at] secondi. */
    async go(at) {
      await page.evaluate(async (at) => (await import("/edit/bench.js")).seek(at), at * S);
      await page.waitForTimeout(160);
    },
    async choose(id) {
      const b = page.locator(`[data-k="bit:${id}"]`);
      await b.focus();
      await page.keyboard.press("Enter");
      await page.waitForTimeout(30);
    },
    /** Trascina [what] di tanti punti. */
    async drag(what, dx, dy = 0, { end = true } = {}) {
      const r = await (typeof what === "string" ? page.locator(what).first() : what).boundingBox();
      await page.mouse.move(r.x + r.width / 2, r.y + r.height / 2);
      await page.mouse.down();
      await page.mouse.move(r.x + r.width / 2 + dx, r.y + r.height / 2 + dy, { steps: 6 });
      if (end) await page.mouse.up();
    },
    /** Trascina sull'immagine fra punti da 0 a 1. */
    async pull(...all) {
      const r = await page.locator(".shown").boundingBox();
      const at = ([x, y]) => [r.x + x * r.width, r.y + y * r.height];
      await page.mouse.move(...at(all[0]));
      await page.mouse.down();
      for (const a of all.slice(1)) await page.mouse.move(...at(a), { steps: 5 });
      await page.mouse.up();
    },
    async slide(name, by = 3) {
      await p.k(name).focus();
      for (let i = 0; i < Math.abs(by); i++) await page.keyboard.press(by > 0 ? "ArrowRight" : "ArrowLeft");
    },
    menu: (label) => page.locator("#menu button", { hasText: label }).first().click(),
    answer: () => page.locator("#ask .end button").last().click(),
    async file(from, name) {
      await from();
      await p.menu(phone.edit.edit_from_phone);
      await page.locator("#ask .choices button", { hasText: name }).click();
      await p.answer();
    },
    async end() {
      await page.waitForTimeout(50);
      const missing = await page.evaluate(() => [...(window.missing ?? [])]);
      await context.close();
      phone.stop();
      for (const x of phone.sent) given.add(x);
      assert.deepEqual(errors, []);
      assert.deepEqual(phone.wrong, []);
      assert.deepEqual(missing, [], `testi che mancano: ${missing}`);
    },
  };
  return p;
}

/** I comandi che la pagina ha mandato in tutte le prove. */
const given = new Set();

const tests = {
  async "ogni testo scritto nei moduli dei video c'è"() {
    const known = new Phone("video");
    // «adding» porta con sé i livelli delle foto, che qui nessuno apre
    const all = [...modules("video.js")].filter(([f]) => f !== "layers.js").flatMap(([, code]) => [...code.matchAll(/\bt\('(\w+)'|'(edit_\w+)'/g)].map((m) => m[1] ?? m[2]));
    assert.deepEqual([...new Set(all)].filter((k) => !(k in known.edit) && !(k in known.web)), []);
  },

  async "ogni comando ha un posto: tracce, pezzi e passaggi"() {
    const p = await open();
    const { page, phone, click, does, k, menu, answer, slide, go, choose } = p;
    await p.ready();
    const T = phone.edit;
    const on = phone.project.clips;
    await does("rename", async () => { await click("more"); await menu(phone.web.rename); await page.locator("#ask input").fill("Il mare"); await answer(); });
    await does("shape", () => click("shape-video:VERTICAL"));
    await does("shape", () => click("shape-video:null"));
    await does("fill", () => click("fill:true"));
    await does("ends", () => click("fadeIn"));
    await does("ends", () => click("fadeOut"));
    await does("show-track", () => click("show:v1"));
    await does("show-track", () => click("show:v0"));
    await does("show-track", () => click("show:v0"));
    await does("show-track", () => click("show:v1"));
    await does("hear-track", () => click("hear:v1"));
    await does("hear-track", () => click("hear:v1"));
    await does("hear-sounds", () => click("hear:s1"));
    await does("hear-sounds", () => click("hear:s1"));

    await go(2);
    assert.equal((await does("split", () => page.keyboard.press("s"))).piece, undefined);
    assert.equal(phone.project.clips.length, on.length + 1);
    await choose("uno");
    await does("turn", () => click("turn"));
    await does("mirror", () => click("mirror"));
    await does("improve", () => click("improve"));
    assert.equal((await does("speed", () => click("speed:0.5"))).speed, 0.5);
    await does("speed", () => slide("speed-any", 4));
    await does("freeze", async () => { await go(1); await click("freeze"); });
    await choose("uno");
    const trim = await does("trim", () => click("trim-true-less"));
    assert.ok(trim.end && trim.piece === "uno");
    await go(0.5);
    await does("trim", () => click("trim-true-here"));
    await does("move", () => page.keyboard.press("Control+ArrowRight"));
    assert.notEqual(phone.project.clips[0].id, "uno");
    const moved = await does("move", async () => { await click("move-to"); await menu(T.over_new_track ?? T.new_track); });
    assert.ok(moved.track >= 2);
    await choose("sopra");
    await does("copy-piece", () => page.keyboard.press("Control+c"));
    await go(6);
    await does("paste", () => page.keyboard.press("Control+v"));
    await does("remove", async () => { await choose("sopra"); await page.keyboard.press("Delete"); });
    await choose("due");
    await does("copy", () => click("copy"));
    await does("paste", () => click("paste"));

    // un tratto
    await page.keyboard.press("Escape");
    await go(3);
    await page.keyboard.press("i");
    await go(5);
    await page.keyboard.press("o");
    await does("sound", async () => { await click("tab:sound"); await click("muted"); });
    await does("delete", () => page.keyboard.press("Delete"));

    // un passaggio fra due pezzi
    // non accanto al pezzo corto, dove mezzo secondo non ci sta
    const next = "due";
    await page.locator(`.joint[data-k$=":${next}"]`).click();
    await does("transition", () => click("passage:DISSOLVE"));
    assert.equal(phone.project.clips.find((c) => c.id === next).transition.kind, "DISSOLVE");
    await does("transition", () => click("passage-length:500000"));
    await does("transition", () => click("passage-off"));
    await p.end();
  },

  async "ogni comando ha un posto: effetti, due camere e zone"() {
    const p = await open();
    const { page, phone, click, does, k, slide, go, choose, pull } = p;
    await p.ready();
    await choose("due");
    await page.keyboard.press("e");
    for (const fx of ["COLOR", "GRAY", "VIVID"]) await does("add-effect", () => click(`fx:${fx}`));
    await does("effect", () => slide("fx-amount", -3));
    assert.ok(phone.orders.some((o) => o.do === "effect" && o.live));
    await does("add-effect", () => click("mood:WARM"));
    await does("effect", () => slide("fx-strength", -2));
    for (const kind of ["light", "levels", "curves", "hue", "balance", "gray", "exposure", "mixer"]) {
      await does("add-effect", () => click(`grade:${kind}`));
      await does("effect", async () => { await page.locator(".side .pan input[type=range]").first().focus(); await page.keyboard.press("ArrowRight"); });
    }
    await click("fx-group:picture");
    for (const fx of ["BLUR", "SHARPEN", "GLOW", "VIGNETTE", "MOSAIC", "GRAIN", "SPLIT", "KEY"]) await does("add-effect", () => click(`fx:${fx}`));
    await click("fx-drop");
    await page.waitForTimeout(300);
    assert.match((await does("effect", () => pull([0.6, 0.5]))).effect.key.color, /^#[0-9a-f]{6}$/);
    await does("remove-effect", () => click("fx-off"));
    await click("fx-group:styles");
    for (const s of ["DOTS", "SKETCH", "POSTER", "MOSAIC"]) await does("add-effect", () => click(`style:${s}`));
    await does("effect", () => slide("fx-size", 3));
    // un effetto scelto nella striscia si toglie lui, e non il pezzo
    const pieces = phone.project.clips.length;
    await page.locator(".bit.run").first().focus();
    await page.keyboard.press("Enter");
    await does("remove-effect", () => page.keyboard.press("Delete"));
    assert.equal(phone.project.clips.length, pieces);

    await page.keyboard.press("Escape");
    await choose("due");
    await page.keyboard.press("d");
    await does("swap", () => click("swap"));
    await does("swap", () => click("swap"));
    await does("frame", () => click("frame:CIRCLE"));
    await does("border", () => click("border:ACCENT"));
    await does("look", () => slide("pair-size", 4));
    const drag = await does("look", () => pull([0.78, 0.28], [0.5, 0.5], [0.3, 0.6]));
    assert.ok(Math.abs(drag.look.x - 0.3) < 0.05 && Math.abs(drag.look.y - 0.6) < 0.05, JSON.stringify(drag.look));
    await does("layout", () => click("layout:HALVES"));
    const line = await does("look", () => pull([0.5, 0.5], [0.4, 0.5], [0.3, 0.5]));
    assert.ok(Math.abs(line.look.split - 0.3) < 0.03, JSON.stringify(line.look));
    await does("reset-look", () => click("reset-look"));
    await does("separate", () => click("separate"));

    // zone e parte da tenere
    await choose("tre");
    await page.keyboard.press("m");
    await click("zones");
    await page.waitForTimeout(300);
    const zone = (await does("zones", () => pull([0.3, 0.3], [0.5, 0.6]))).zones[0];
    assert.ok(Math.abs(zone.keys[0].x - 0.4) < 0.02 && Math.abs(zone.points[0] - 0.1) < 0.02 && zone.start === 6 * S && zone.end === 10 * S, JSON.stringify(zone));
    await go(await p.bench((b) => b.at / 1e6 + 2));
    // le miniature le copre il telefono: gli si dice di che pezzo, e cambiate le zone si richiedono
    for (let n = 0; n < 50 && !phone.framed.piece; n++) await page.waitForTimeout(100);
    assert.ok(phone.framed.piece, JSON.stringify(phone.framed));
    // di partenza si sposta tutta la zona; per seguire qualcosa lo si dice
    const all = (await does("zones", () => pull([0.4, 0.45], [0.5, 0.45]))).zones[0];
    assert.equal(all.keys.length, 1);
    assert.ok(all.keys[0].at === zone.keys[0].at && Math.abs(all.keys[0].x - 0.5) < 0.02, JSON.stringify(all));
    await page.keyboard.press("Control+z");
    await page.waitForTimeout(600);
    await click("zone-span:true");
    const two = (await does("zones", () => pull([0.4, 0.45], [0.6, 0.45]))).zones[0];
    assert.equal(two.keys.length, 2);
    assert.ok(Math.abs(two.keys[1].x - 0.6) < 0.02);
    await does("zones", () => click("zone-kind:COVER"));
    await does("zones", () => click("z-left"));
    await does("zones", () => click("zone-to"));
    await click("zone-new");
    await click("shape:FREE");
    await does("zones", () => pull([0.6, 0.2], [0.8, 0.2], [0.8, 0.5], [0.6, 0.5]));
    await does("zones", () => click("zone-off"));
    await page.keyboard.press("Escape");
    await click("keep");
    await click("shape:RECTANGLE");
    await does("keep", () => pull([0.2, 0.2], [0.7, 0.8]));
    await does("keep", () => slide("soft", 2));
    await does("keep", () => click("keep-off"));
    await click("keep");
    await does("keep", () => click("shape-middle"));
    await does("lift", () => click("lift"));
    await p.end();
  },

  async "ogni comando ha un posto: audio, testi, aggiunte e file che mancano"() {
    const p = await open({ change: (x) => {
      const c = x.project.clips;
      c[0].patches = [{ id: "ritocco", start: S, end: 2 * S }];
      c[2].made = { original: "f4", layers: "f4" };
    } });
    const { page, phone, click, does, k, menu, answer, slide, go, choose, pull, file } = p;
    await p.ready();
    const T = phone.edit;
    await choose("uno");
    await does("patch-nudge", () => click("patch-0-true-more"));
    await go(1.5);
    await does("patch-edge", () => click("patch-0-false-here"));
    await does("remove-patch", () => click("patch-0-off"));
    await page.keyboard.press("a");
    await does("piece-sound", () => slide("gain", 4));
    for (const x of ["clean", "voice", "muted"]) await does("piece-sound", () => click(x));
    await choose("foto");
    await page.keyboard.press("m");
    await does("photo-original", () => click("photo-original"));

    await choose("musica");
    await does("music", () => slide("gain", -4));
    for (const x of ["duck", "clean", "voice", "fadeIn", "fadeOut"]) await does("music", () => click(x));
    await does("music", () => click("fadeIn-length:2000000"));
    await does("trim-sound", () => click("trim-true-less"));
    await go(4);
    await does("split-sound", () => click("split-sound"));
    await does("place-sound", () => click("from-here"));
    await does("move-sound", () => page.keyboard.press("Control+ArrowDown"));
    await does("remove-sound", () => page.keyboard.press("Delete"));
    await file(async () => { await click("add"); await menu(T.add_audio); }, "onde.mp3");
    await page.waitForTimeout(200);
    assert.ok(phone.sent.has("add-sound"));

    // testi
    await page.keyboard.press("Escape");
    await go(1);
    const text = await does("add-text", async () => { await page.keyboard.press("t"); await page.locator("#ask textarea").fill("Che mare"); await answer(); });
    assert.equal(text.at, S);
    await page.waitForTimeout(100);
    assert.equal(await k("words").inputValue(), "Che mare");
    const put = await does("text", () => pull([0.5, 0.5], [0.4, 0.3], [0.3, 0.2]));
    assert.ok(Math.abs(put.x - 0.3) < 0.02 && Math.abs(put.y - 0.2) < 0.02, JSON.stringify(put));
    await does("text", async () => { await k("words").fill("Che bel mare"); await page.keyboard.press("Control+Enter"); });
    await does("text", () => click("stays:5000000"));
    await does("text", () => click("words-size:1.4"));
    await does("text", () => click("words-color:#ffd400"));
    await does("text", () => click("words-back:BOX"));
    await does("text", () => click("words-align:LEFT"));
    await does("text", () => click("words-bold"));
    await does("remove-text", () => page.keyboard.press("Delete"));
    await does("add-captions", () => file(async () => { await click("add"); await menu(T.captions_add); }, "parole.srt"));
    await does("remove-captions", () => click("remove-captions"));

    // pezzi in più, dal telefono e da questo computer
    await does("add", () => file(async () => { await click("add"); await menu(T.edit_add_pieces); }, "mare.mp4"));
    const up = await does("add", async () => {
      await click("add");
      await menu(T.edit_add_pieces);
      const chosen = page.waitForEvent("filechooser");
      await menu(T.edit_from_here);
      await (await chosen).setFiles({ name: "aggiunta.png", mimeType: "image/png", buffer: Buffer.from("x") });
    });
    assert.deepEqual(up.files, ["phone:prova/aggiunta.png"]);

    // un file che non c'è più
    phone.files.f2 = { name: "mare.mp4", missing: true };
    phone.revision++;
    phone.news({ revision: phone.revision });
    await p.settled();
    await choose("due");
    await does("relink", () => file(() => click("relink"), "mare.mp4"));
    phone.files.f2 = { name: "mare.mp4", missing: true };
    phone.revision++;
    phone.news({ revision: phone.revision });
    await p.settled();
    await page.keyboard.press("Escape");
    await choose("due");
    await does("remove-missing", () => click("remove-missing"));
    await p.end();
  },

  async "un cambio d’aspetto vale per tutto il pezzo; «Da qui in poi» lo divide, e si annulla in un passo"() {
    const p = await open();
    const { page, phone, click, does, k, go, choose, pull } = p;
    await p.ready();
    const over = () => phone.project.overlays;
    await choose("sopra");
    await click("tab:pair");
    // a 1,7 secondi diventa un cerchio: lo è anche prima
    await go(2.7);
    assert.equal(await k("pair-span:false").getAttribute("aria-checked"), "true");
    const whole = await does("frame", () => click("frame:CIRCLE"));
    assert.ok(!("at" in whole), JSON.stringify(whole));
    assert.deepEqual(over().map((o) => [o.shape, o.moves.length]), [["CIRCLE", 0]]);
    await go(1.2);
    assert.equal(await k("frame:CIRCLE").getAttribute("aria-checked"), "true");

    // all'inizio non c'è niente da dividere, e troppo vicino al bordo non si può
    await go(1);
    assert.ok(await k("pair-span:true").isDisabled());
    await page.locator(".side").getByText(phone.edit.pair_onward_start).waitFor();
    await go(1.05);
    await page.locator(".side").getByText(phone.edit.pair_onward_short).waitFor();
    // fuori dal pezzo si modifica tutto, e la scelta è spenta
    await go(6);
    assert.ok(await k("pair-span:true").isDisabled());
    await page.locator(".side").getByText(phone.edit.pair_outside).waitFor();
    await does("border", () => click("border:ACCENT"));

    await go(2.5);
    await click("pair-span:true");
    const steps = phone.past.length;
    const part = await does("frame", () => click("frame:SQUARE"));
    assert.equal(part.at, 2.5 * S);
    assert.deepEqual(over().map((o) => [o.at, o.start, o.end, o.shape]), [[S, 0, 1.5 * S, "CIRCLE"], [2.5 * S, 1.5 * S, 3 * S, "SQUARE"]]);
    assert.equal(phone.past.length, steps + 1);
    // adesso è scelta la parte nuova, tutta
    assert.equal(await p.bench((b) => b.chosen), over()[1].id);
    assert.equal(await k("pair-span:false").getAttribute("aria-checked"), "true");
    await page.keyboard.press("Control+z");
    await p.quiet();
    assert.deepEqual(over().map((o) => o.shape), ["CIRCLE"]);

    // anche trascinando, e col pezzo di sotto
    await choose("sopra");
    await go(2.5);
    await click("pair-span:true");
    const before = phone.past.length;
    const drag = await does("look", () => pull([0.78, 0.28], [0.5, 0.5], [0.3, 0.6]));
    assert.equal(drag.at, 2.5 * S);
    assert.deepEqual(over().map((o) => +o.x.toFixed(2)), [0.78, 0.3]);
    assert.equal(phone.past.length, before + 1);

    // cambiando pezzo si torna a tutto il pezzo
    await go(3);
    await click("pair-span:true");
    await choose("due");
    await choose(over()[1].id);
    assert.equal(await k("pair-span:false").getAttribute("aria-checked"), "true");
    await p.end();
  },

  async "il contorno cambia forma insieme all'immagine, non prima"() {
    const p = await open();
    const { page, phone, click, go, does, choose } = p;
    await p.ready();
    // le riprese separate non arrivano mai, e l'immagine arriva tardi
    await page.route("**/pieces**", () => {});
    await go(2);
    await choose("sopra");
    await click("tab:pair");
    const round = () => page.locator("svg.over rect.sel").first().evaluate((x) => x.getAttribute("rx") * 2 >= Math.min(x.getAttribute("width"), x.getAttribute("height")) - 1);
    await page.waitForTimeout(600);
    phone.late = 900;
    for (const [shape, before] of [["CIRCLE", false], ["TALL", true]]) {
      assert.equal(await round(), before);
      await does("frame", () => click(`frame:${shape}`));
      await p.settled();
      await page.waitForTimeout(100);
      assert.equal(await round(), before, "il contorno è già cambiato e l'immagine no");
      await page.waitForTimeout(1000);
      assert.equal(await round(), !before);
    }
    await p.end();
  },
  async "un montaggio di prima coi cambi dentro un pezzo lo dice, e li divide"() {
    const p = await open({ change: (x) => {
      const o = x.project.overlays[0];
      const look = { ...Object.fromEntries(Object.entries(o).filter(([n]) => ["layout", "x", "y", "swapped", "shape", "size", "corner", "border", "first", "other", "split", "tilt"].includes(n))) };
      o.moves = [{ at: 1.7 * S - 1, look }, { at: 1.7 * S, look: { ...look, shape: "CIRCLE" } }];
    } });
    const { page, phone, click, does, k, go, choose } = p;
    await p.ready();
    await choose("sopra");
    await click("tab:pair");
    await go(1.5);
    assert.equal(await k("frame:TALL").getAttribute("aria-checked"), "true");
    await go(3);
    assert.equal(await k("frame:CIRCLE").getAttribute("aria-checked"), "true");
    await page.locator(".side").getByText(phone.edit.pair_changes).waitFor();
    // cambia solo quello che si tocca
    await does("border", () => click("border:NONE"));
    assert.deepEqual(phone.project.overlays[0].moves.map((m) => [m.look.shape, m.look.border]), [["TALL", "NONE"], ["CIRCLE", "NONE"]]);
    await does("split-looks", () => click("split-looks"));
    assert.deepEqual(phone.project.overlays.map((o) => o.start), [0, 1.7 * S]);
    await p.end();
  },

  async "quello che è scelto si vede nella striscia, sull’immagine e nel pannello, con lo stesso colore"() {
    const p = await open({ change: (x) => x.project.overlays.push({ ...structuredClone(x.project.overlays[0]), id: "corto", track: 2, at: 2 * S, start: 0, end: 0.3 * S, x: 0.7, y: 0.35, size: 0.4 }) });
    const { page, phone, go, choose, k, pull } = p;
    await p.ready();
    await go(2.1);
    const at = async (x, y) => { const r = await page.locator(".shown").boundingBox(); return [r.x + x * r.width, r.y + y * r.height]; };
    const tint = (e) => e.evaluate((x) => getComputedStyle(x).getPropertyValue("--t").trim());
    // sotto il mouse si accende, qui e nella striscia, prima di sceglierlo
    await page.mouse.move(...(await at(0.72, 0.3)));
    await page.waitForTimeout(60);
    assert.equal(await p.bench((b) => b.hover), "corto");
    assert.ok(await k("bit:corto").evaluate((e) => e.classList.contains("hover")));
    assert.equal(await page.locator(".tag").count(), 1);
    assert.equal(await p.bench((b) => b.chosen), null);
    // un clic sceglie il più alto, un altro lì stesso quello sotto, e poi quello sotto ancora
    const press = async () => { await page.mouse.down(); await page.mouse.up(); await page.waitForTimeout(500); return p.bench((b) => b.chosen); };
    assert.equal(await press(), "corto");
    const C = await tint(page.locator(".tag"));
    assert.equal(await tint(k("bit:corto")), C);
    assert.equal(await tint(page.locator(".about")), C);
    assert.match(await page.locator(".about strong").textContent(), /^Traccia C · frontale/);
    assert.match(await page.locator(".about small").textContent(), /^Da 0:02,0 a 0:02,3/);
    assert.ok(await page.locator('[data-k="bit:corto"] .flag').isVisible());
    assert.ok(await page.locator(".row-of.on").getAttribute("aria-label") === "Traccia C");
    // le maniglie di un pezzo corto stanno fuori
    const [bit, edge] = [await k("bit:corto").boundingBox(), await page.locator('[data-k="bit:corto"] .edge.end').boundingBox()];
    assert.ok(edge.x >= bit.x + bit.width, JSON.stringify([bit, edge]));
    assert.equal(await press(), "sopra");
    assert.notEqual(await tint(page.locator(".about")), C);
    assert.equal(await press(), "uno");
    assert.equal(await press(), "corto");
    // dalla striscia all'immagine
    await k("bit:sopra").hover();
    await page.waitForTimeout(60);
    assert.equal(await page.locator(".tag").count(), 2);
    // si trascina senza sceglierlo prima, da qualunque scheda
    await page.keyboard.press("Escape");
    const o = await p.does("look", () => pull([0.72, 0.3], [0.5, 0.4], [0.4, 0.5]));
    assert.equal(o.piece, "corto");
    // fuori dall'immagine non c'è niente
    const r = await page.locator(".show").boundingBox();
    await page.mouse.click(r.x + 4, r.y + 4);
    assert.equal(await p.bench((b) => b.chosen), null);
    // la linea dell'indicatore sta davanti ai pezzi
    assert.ok(await page.evaluate(() => +getComputedStyle(document.querySelector(".needle")).zIndex > 3));
    await p.end();
  },

  async "la voce e le riprese non si chiedono mai dal browser, e la pagina lo dice"() {
    const p = await open();
    await p.ready();
    await p.choose("uno");
    await p.page.keyboard.press("a");
    await p.page.locator(".side").getByText(p.phone.edit.edit_no_voice).waitFor();
    assert.deepEqual(p.phone.commands.filter((c) => c.phone).map((c) => c.do), ["add-voice", "record"]);
    await p.end();
  },

  async "pezzi e bordi si trascinano: un gesto è un passo solo, e Esc lo lascia perdere"() {
    const p = await open();
    const { page, phone, does, choose, drag } = p;
    await p.ready();
    // col mouse si sceglie ogni cosa della striscia
    for (const id of ["sopra", "musica", "scritta", "foto"]) {
      await page.locator(`[data-k="bit:${id}"]`).click();
      assert.equal(await p.bench((b) => b.chosen), id);
    }
    await choose("uno");
    const scale = await page.evaluate(async () => (await import("/edit/bench.js")).bench.strip.scale);
    const steps = phone.past.length;
    const t = await does("trim", () => drag('[data-k="bit:uno"] .edge.end', -1.5 * scale));
    assert.ok(Math.abs(t.time - 3.5 * S) < 0.15 * S, `${t.time}`);
    assert.equal(phone.past.length, steps + 1);
    assert.ok(!phone.orders.some((o) => o.live), "mentre si trascina il telefono non ne sa niente");
    const now = JSON.stringify(phone.project);
    await drag('[data-k="bit:uno"] .edge.end', -scale, 0, { end: false });
    await page.waitForTimeout(150);
    await page.keyboard.press("Escape");
    await page.waitForTimeout(150);
    await page.mouse.up();
    await page.waitForTimeout(200);
    assert.equal(JSON.stringify(phone.project), now);
    // un pezzo di A oltre quello dopo, e poi sulla traccia nuova
    const first = await does("move", () => drag('[data-k="bit:uno"]', 8.5 * scale));
    assert.equal(first.track, 0);
    assert.notEqual(phone.project.clips[0].id, "uno");
    const over = await does("move", () => drag('[data-k="bit:sopra"]', -0.5 * scale));
    assert.ok(Math.abs(over.at - 0.5 * S) < 0.3 * S, JSON.stringify(over));
    const up = await does("move", () => drag('[data-k="bit:sopra"]', 0, 54));
    assert.equal(up.track, 2);
    const s = await does("move-sound", () => drag('[data-k="bit:musica"]', scale));
    assert.ok(Math.abs(s.at - S) < 0.3 * S, JSON.stringify(s));
    await page.keyboard.press("Control+z");
    await page.waitForTimeout(150);
    assert.equal(phone.project.sounds[0].at, 0);
    await p.end();
  },

  async "trascinando si vede dove si finisce: righe, tempo, posto che manca, e fuori non succede niente"() {
    const p = await open({ change: (q) => q.project.overlays.push({ ...structuredClone(q.project.overlays[0]), id: "lungo", at: 0, start: 0, end: 40 * S, track: 2 }) });
    const { page, phone, go, drag, does } = p;
    await p.ready();
    await go(2);
    const hints = page.locator("#said, .said, [role=status]", { hasText: phone.edit.edit_drag_hint });
    const scale = await page.evaluate(async () => (await import("/edit/bench.js")).bench.strip.scale);
    const same = async (go) => {
      const before = JSON.stringify(phone.project);
      const n = phone.orders.length;
      await go();
      await page.mouse.up();
      await page.waitForTimeout(250);
      assert.equal(JSON.stringify(phone.project), before);
      assert.equal(phone.orders.length, n);
    };
    // il suggerimento la prima volta, e poi mai più
    await page.locator('[data-k="bit:sopra"]').click();
    await hints.first().waitFor();
    await page.locator('[data-k="bit:uno"]').click();
    await hints.first().waitFor({ state: "hidden", timeout: 12000 });
    await page.locator('[data-k="bit:sopra"]').click();
    await page.waitForTimeout(300);
    assert.equal(await hints.count() && await hints.first().isVisible(), false);
    // dove finirà, col tempo
    await same(async () => {
      await drag('[data-k="bit:sopra"]', 2 * scale, 0, { end: false });
      assert.match(await page.locator(".land").first().innerText(), /0:0[23]/);
      const [land, row] = [await page.locator(".land").first().boundingBox(), await page.locator('[data-k="bit:sopra"]').locator("xpath=..").boundingBox()];
      assert.ok(land.y >= row.y && land.y + land.height <= row.y + row.height + 1, JSON.stringify([land, row]));
      await page.keyboard.press("Escape");
    });
    // la traccia sotto è piena: lo si vede, si dice perché, e non succede niente
    await same(async () => {
      await drag('[data-k="bit:sopra"]', 0, 54, { end: false });
      assert.equal(await page.locator(".land.no").innerText(), phone.edit.edit_no_room.replace(/%1\$s|\{0\}/, "C"));
    });
    // lontano dalla striscia il gesto si lascia perdere
    await same(async () => {
      await drag('[data-k="bit:sopra"]', scale, -400, { end: false });
      assert.equal(await page.locator(".land").count(), 0);
    });
    // sull'immagine: vicino al centro ci si ferma proprio lì, con le righe
    const box = await page.locator(".shown").boundingBox();
    const at = (x, y) => [box.x + x * box.width, box.y + y * box.height];
    await page.locator('[data-k="bit:sopra"]').click();
    const look = await does("look", async () => {
      await page.mouse.move(...at(0.78, 0.28));
      await page.mouse.down();
      await page.mouse.move(...at(0.508, 0.492), { steps: 12 });
      assert.equal(await page.locator(".guide").count(), 2);
      await page.mouse.up();
    });
    assert.deepEqual([look.look.x, look.look.y], [0.5, 0.5]);
    assert.equal(await page.locator(".guide").count(), 0);
    await p.end();
  },

  async "trascinare e muovere i cursori non chiede niente al telefono: un comando solo, lasciando"() {
    const p = await open();
    const { page, phone, go, choose, k, settled } = p;
    await p.ready();
    await go(2);
    await choose("sopra");
    await page.keyboard.press("d");
    const ready = () => p.until(async () => (await import("/edit/bench.js")).bench.view.scene.ready);
    const glass = () => page.evaluate(() => !document.querySelector(".glass").hidden);
    const box = await page.locator(".shown").boundingBox();
    const at = (x, y) => [box.x + x * box.width, box.y + y * box.height];
    const still = async () => {
      for (let n = -1; n !== phone.asked.length; await page.waitForTimeout(350)) n = phone.asked.length;
      return phone.asked.length;
    };
    const gestures = [
      ["il riquadro", at(0.78, 0.28), at(0.4, 0.5), (l) => assert.ok(Math.abs(l.x - 0.4) < 0.01 && Math.abs(l.y - 0.5) < 0.01, JSON.stringify(l))],
      ["la maniglia", at(0.4 + 0.16, 0.5 + 0.16), at(0.4 + 0.24, 0.5 + 0.24), (l) => assert.ok(Math.abs(l.size - 0.48) < 0.01, JSON.stringify(l))],
    ];
    for (const [name, from, to, right] of gestures) {
      await ready();
      const before = await still();
      const orders = phone.orders.length;
      await page.mouse.move(...from);
      await page.mouse.down();
      await page.mouse.move(...to, { steps: 30 });
      await page.waitForTimeout(150);
      assert.deepEqual(phone.asked.slice(before), [], name);
      assert.ok(await glass(), `${name}: si vede quello che compone la pagina`);
      await page.mouse.up();
      await settled();
      await p.until(async () => document.querySelector(".glass").hidden);
      assert.deepEqual(phone.orders.slice(orders).map((o) => [o.do, o.live]), [["look", false]], name);
      right(phone.project.overlays[0]);
    }
    for (const name of ["pair-opacity", "pair-feather", "pair-corner", "pair-size", "pair-other-zoom"]) {
      await ready();
      const before = await still();
      const orders = phone.orders.length;
      await k(name).scrollIntoViewIfNeeded();
      const r = await k(name).boundingBox();
      await page.mouse.move(r.x + r.width * 0.5, r.y + r.height / 2);
      await page.mouse.down();
      await page.mouse.move(r.x + r.width * 0.6, r.y + r.height / 2, { steps: 15 });
      await page.waitForTimeout(100);
      assert.deepEqual(phone.asked.slice(before), [], name);
      assert.ok(await glass(), name);
      await page.mouse.up();
      await settled();
      assert.deepEqual(phone.orders.slice(orders).map((o) => [o.do, o.live]), [["look", false]], name);
    }
    // una scritta
    await choose("scritta");
    await ready();
    let before = await still();
    const r = await page.locator(".shown").boundingBox();
    await page.mouse.move(r.x + r.width * 0.5, r.y + r.height * 0.8);
    await page.mouse.down();
    await page.mouse.move(r.x + r.width * 0.3, r.y + r.height * 0.3, { steps: 20 });
    assert.deepEqual(phone.asked.slice(before), []);
    assert.ok(await glass());
    await page.keyboard.press("Escape");
    await page.mouse.up();
    await page.waitForTimeout(200);
    assert.equal(phone.project.titles[0].x, 0.5);
    assert.equal(await glass(), false);
    // se il telefono non dà le riprese si fa come si può: la modifica arriva lo stesso
    phone.closedPieces = true;
    await go(2.5);
    await page.waitForTimeout(500);
    await p.pull([0.5, 0.8], [0.4, 0.4]);
    await settled();
    assert.ok(Math.abs(phone.project.titles[0].x - 0.4) < 0.02);
    await p.end();
  },

  async "con Alt il riquadro resta fermo e si sposta la ripresa dentro, fino al bordo"() {
    const p = await open();
    const { page, phone, go, choose, settled } = p;
    await p.ready();
    await go(2);
    await choose("sopra");
    await page.keyboard.press("d");
    const box = await page.locator(".shown").boundingBox();
    const over = () => phone.project.overlays[0];
    const pull = async (...steps) => {
      await p.until(async () => (await import("/edit/bench.js")).bench.view.scene.ready);
      await p.quiet();
      const orders = phone.orders.length;
      let on = false;
      for (const [x, y, alt, release] of steps) {
        if (!!alt !== on) await page.keyboard[alt ? "down" : "up"]("Alt");
        on = !!alt;
        await page.mouse.move(box.x + x * box.width, box.y + y * box.height, { steps: 6 });
        if (release === undefined && steps[0][0] === x && steps[0][1] === y) await page.mouse.down();
      }
      const last = await page.evaluate(async () => { const { bench } = await import("/edit/bench.js"); return !document.querySelector(".glass").hidden && bench.view.mode; });
      assert.equal(last, "still");
      await page.mouse.up();
      if (on) await page.keyboard.up("Alt");
      await settled();
      await page.waitForTimeout(60);
      assert.equal(phone.orders.length - orders, 1);
      return over();
    };
    const near = (a, b) => assert.ok(Math.abs(a - b) < 0.004, `${a} ≠ ${b}`);
    // la ripresa è alta e il riquadro largo: c'è spazio solo in verticale, anche senza ingrandire
    const high = (1080 / 1920) / (16 / 9);
    let l = await pull([0.78, 0.28, true], [0.78 + 0.05, 0.28 + 0.032, true]);
    assert.deepEqual([l.x, l.y], [0.78, 0.28]);
    near(l.other.y, 0.5 - (0.032 / 0.32) * high);
    near(l.other.x, 0.5);
    // oltre il bordo si ferma proprio lì
    l = await pull([0.78, 0.28, true], [0.78, 0.9, true]);
    near(l.other.y, high / 2);
    l = await pull([0.78, 0.28, true], [0.78, 0.01, true]);
    near(l.other.y, high / 2 + (0.27 / 0.32) * high);
    await pull([0.78, 0.28, true], [0.78, 0.01, true]);
    await pull([0.78, 0.28, true], [0.78, 0.01, true]);
    l = await pull([0.78, 0.28, true], [0.78, 0.01, true]);
    near(l.other.y, 1 - high / 2);
    // Alt lasciato e ripreso a metà: niente salti, e un passo solo
    l = await pull([0.78, 0.28, true], [0.78, 0.28 + 0.064, true], [0.68, 0.344, false], [0.68, 0.344 + 0.032, true]);
    near(l.other.y, 1 - high / 2 - (0.096 / 0.32) * high);
    near(l.x, 0.68);
    near(l.y, 0.28);
    await p.quiet();
    await page.keyboard.press("Control+z");
    await p.quiet();
    near(over().x, 0.78);
    near(over().other.y, 1 - high / 2);
    // scambiate: nel riquadro c'è quella sotto, larga come lui. Non c'è spazio, e si dice
    await page.evaluate(async () => (await import("/edit/shell.js")).run("swap", { piece: "sopra" }));
    await p.quiet();
    l = await pull([0.78, 0.28, true], [0.7, 0.35, true]);
    for (const [a, b] of [[l.x, 0.78], [l.y, 0.28], [l.first.x, 0.5], [l.first.y, 0.5]]) near(a, b);
    await page.locator("#said, .said, [role=status]", { hasText: phone.edit.pair_inside_no_room }).first().waitFor();
    await p.end();
  },

  async "le frecce sui bordi non perdono un passo, anche se il telefono è lento"() {
    const p = await open();
    const { page, phone, choose } = p;
    await p.ready();
    await choose("uno");
    phone.slow = 200;
    const { start, end } = phone.project.clips[0];
    const press = async (edge, keys) => {
      await page.locator(`[data-k="bit:uno"] .edge${edge}`).focus();
      for (const k of keys) await page.keyboard.press(k);
      // mentre il telefono risponde la striscia non torna indietro
      const now = await page.evaluate(async () => { const { project } = await import("/edit/bench.js"); return project().clips[0]; });
      await page.waitForTimeout(250);
      assert.deepEqual(await page.evaluate(async () => { const { project } = await import("/edit/bench.js"); const { start, end } = project().clips[0]; return { start, end }; }), { start: now.start, end: now.end });
      await p.quiet();
      while (phone.slow && (await page.evaluate(async () => (await import("/edit/shell.js")).edit.session.behind))) await page.waitForTimeout(30);
      await page.waitForTimeout(500);
      await p.quiet();
    };
    await press(".end", ["Shift+ArrowLeft", "Shift+ArrowLeft", "ArrowLeft", "ArrowLeft", "ArrowLeft"]);
    assert.equal(phone.project.clips[0].end, end - 2 * S - 3 * 33_334);
    await press(":not(.end)", ["Shift+ArrowRight", "ArrowRight", "ArrowRight", "ArrowLeft"]);
    assert.equal(phone.project.clips[0].start, start + S + 33_334);
    await p.end();
  },

  async "mosso un cursore da tastiera, lo Spazio fa partire il video"() {
    const p = await open({ film: true });
    await p.ready();
    await p.choose("uno");
    const range = p.page.locator("#editor input[type=range]:visible").first();
    await range.focus();
    await p.page.keyboard.press("ArrowRight");
    await p.page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/bench.js")).bench.view.mode === "playing");
    await p.end();
  },

  async "tutto anche da tastiera: bordi, pezzi, indicatore e ingrandimento"() {
    const p = await open();
    const { page, phone, does, choose } = p;
    await p.ready();
    await choose("uno");
    await page.locator('[data-k="bit:uno"] .edge.end').focus();
    const t = await does("trim", async () => { for (let i = 0; i < 3; i++) await page.keyboard.press("Shift+ArrowLeft"); });
    assert.equal(t.time, 4 * S);
    await page.waitForTimeout(300);
    assert.equal(phone.project.clips[0].end, 2 * S);
    await choose("sopra");
    const m = await does("move", () => page.keyboard.press("Control+ArrowRight"));
    assert.equal(m.at, 1.1 * S);
    assert.equal((await does("move", () => page.keyboard.press("Control+ArrowDown"))).track, 2);
    await page.keyboard.press("Escape");
    const at = () => p.bench((b) => b.at);
    await page.keyboard.press("Home");
    assert.equal(await at(), 0);
    await page.keyboard.press("ArrowRight");
    assert.equal(await at(), 33_334);
    await page.keyboard.press("Shift+ArrowRight");
    assert.equal(await at(), 1_033_334);
    await page.keyboard.press("ArrowDown");
    assert.equal(await at(), 1.1 * S);
    await page.keyboard.press("End");
    assert.equal(await at(), total(phone.project) - 1);
    await page.keyboard.press("+");
    assert.equal(await p.bench((b) => b.strip.all), false);
    await page.keyboard.press("0");
    assert.equal(await p.bench((b) => b.strip.all), true);
    await page.keyboard.press("n");
    assert.equal(await p.bench((b) => b.snap), false);
    await p.end();
  },

  async "il video va e si ferma senza un fotogramma nero"() {
    // un file a pezzi si dichiara cortissimo: il punto chiesto prima che ci sia qualcosa Chrome lo perde
    const p = await open({ film: true, before: () => {
      const { get, set } = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, "currentTime");
      Object.defineProperty(HTMLMediaElement.prototype, "currentTime", { get, set(v) { if (this.buffered.length) set.call(this, v); } });
    } });
    const { page, phone } = p;
    await p.ready();
    await page.waitForTimeout(400);
    // si guarda il pixel in mezzo, a ogni giro dello schermo: nero non deve esserlo mai
    await page.evaluate(() => {
      const box = document.querySelector(".shown");
      const c = Object.assign(document.createElement("canvas"), { width: 8, height: 8 });
      const g = c.getContext("2d", { willReadFrequently: true });
      window.seen = { black: 0, still: 0, film: 0 };
      const look = () => {
        const [video, still] = [box.querySelector("video"), box.querySelector("canvas")];
        g.clearRect(0, 0, 8, 8);
        const on = still.style.visibility !== "hidden";
        g.drawImage(on ? still : video, 0, 0, 8, 8);
        const [r, gr, b, a] = g.getImageData(4, 4, 1, 1).data;
        if (!a || r + gr + b < 60) window.seen.black++;
        else window.seen[on ? "still" : "film"]++;
        window.look = requestAnimationFrame(look);
      };
      look();
    });
    await page.keyboard.press("Space");
    await p.until(() => window.seen.film > 20);
    await page.waitForTimeout(2200);
    const at = await p.bench((b) => b.at);
    assert.ok(at > 1.5 * S, `${at}`);
    assert.ok(phone.reached.length >= 1);
    await page.keyboard.press("Space");
    await page.waitForTimeout(400);
    await page.keyboard.press("Space");
    await page.waitForTimeout(900);
    assert.equal(phone.watched.length, 2);
    assert.ok(Math.abs(phone.watched[1] - at) < 0.6 * S, `${phone.watched} ${at}`);
    // spostandosi mentre va si riparte da lì
    await p.go(9);
    await page.waitForTimeout(700);
    assert.equal(phone.watched.at(-1), 9 * S);
    await p.until(async () => { const { view, at } = (await import("/edit/bench.js")).bench; return view.mode === "playing" && at > 9.2e6; });
    await page.keyboard.press("Space");
    await page.waitForTimeout(200);
    const seen = await page.evaluate(() => (cancelAnimationFrame(window.look), window.seen));
    assert.equal(seen.black, 0, JSON.stringify(seen));
    assert.ok(seen.film > 40);
    // dopo un clic su un pulsante la Spazio fa andare il video; se ci si è arrivati con Tab preme lui
    const mode = () => p.bench((b) => b.view.mode);
    await page.locator('[data-k="shape-video:SQUARE"]').click();
    await page.waitForTimeout(300);
    const steps = phone.orders.length;
    await page.keyboard.press("Space");
    assert.notEqual(await mode(), "still");
    await page.keyboard.press("Space");
    assert.equal(await mode(), "still");
    assert.equal(phone.orders.length, steps);
    await page.keyboard.press("Tab");
    await page.keyboard.press("Space");
    assert.equal(await mode(), "still");
    await p.end();
  },

  async "cambiando il montaggio mentre va, il video si rifà da lì; l'attesa si vede"() {
    const p = await open({ film: true });
    const { page, phone } = p;
    await p.ready();
    phone.slow = 900;
    await page.keyboard.press("Space");
    await page.locator(".waiting").waitFor();
    await p.until(async () => (await import("/edit/bench.js")).bench.view.mode === "playing");
    await page.locator(".waiting").waitFor({ state: "hidden" });
    phone.slow = 0;
    await p.does("hear-track", () => p.click("hear:v0"));
    await page.waitForTimeout(600);
    assert.equal(phone.watched.length, 2);
    await page.keyboard.press("Shift+Space");
    await page.waitForTimeout(300);
    await page.keyboard.press("Space");
    await p.end();
  },

  async "dove il video non può andare resta l'immagine ferma, e la pagina lo dice"() {
    const p = await open({ before: () => { delete window.MediaSource; delete window.ManagedMediaSource; } });
    const { page, phone } = p;
    await p.ready();
    await page.keyboard.press("Space");
    await page.locator("#toast").getByText(phone.edit.edit_cannot_play).waitFor();
    assert.equal(phone.watched, undefined);
    await p.go(3);
    await page.waitForTimeout(350);
    assert.equal(phone.looks.at(-1).at, 3 * S);
    await p.does("split", () => page.keyboard.press("s"));
    await p.end();
    // il telefono scrive in un modo che qui non si legge
    const q = await open({ change: (x) => { x.film = { ...x.film, type: 'video/mp4; codecs="boh.1"' }; } });
    await q.ready();
    await q.page.keyboard.press("Space");
    await q.page.locator("#toast").getByText(q.phone.edit.edit_cannot_play).waitFor();
    assert.equal(await q.bench((b) => b.view.mode), "still");
    await q.end();
  },

  async "il telefono rifiuta di far vedere: si dice perché, e resta l'immagine ferma"() {
    const p = await open({ change: (x) => { x.refuse = "Una zona nascosta non si riesce a disegnare."; } });
    await p.ready();
    await p.page.keyboard.press("Space");
    await p.page.locator("#toast").getByText("Una zona nascosta").waitFor();
    assert.equal(await p.bench((b) => b.view.mode), "still");
    await p.end();
  },

  async "la rete cade mentre si trascina un bordo, mentre si guarda e mentre si esporta"() {
    const p = await open({ film: true });
    const { page, phone, choose, drag, does } = p;
    await p.ready();
    const T = phone.edit;
    await choose("uno");
    await drag('[data-k="bit:uno"] .edge.end', -60, 0, { end: false });
    await page.waitForTimeout(100);
    phone.cut(true);
    await page.mouse.move(500, 580, { steps: 4 });
    await page.mouse.up();
    await page.locator(".banner.bad").waitFor();
    assert.equal(phone.past.length, 0);
    await does("trim", () => phone.cut(false));
    await page.locator(".banner").waitFor({ state: "hidden" });
    assert.equal(phone.past.length, 1);

    await page.keyboard.press("Escape");
    await p.go(1);
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/bench.js")).bench.view.mode === "playing");
    await page.waitForTimeout(800);
    phone.slow = 0;
    phone.film = { ...phone.film };
    phone.cut(true);
    await page.locator(".banner.bad").waitFor();
    phone.cut(false);
    await page.locator(".banner").waitFor({ state: "hidden" });
    await p.until(async () => (await import("/edit/bench.js")).bench.view.mode === "playing");
    await page.keyboard.press("Space");

    phone.saving = 200;
    await page.keyboard.press("Control+s");
    await page.locator('[data-k="format-VIDEO:MP4"]').waitFor();
    await page.waitForTimeout(150);
    await p.answer();
    const toast = page.locator("#toast");
    await toast.locator("progress").waitFor();
    phone.cut(true);
    await toast.getByText(T.edit_save_cut).waitFor();
    phone.cut(false);
    phone.saving = 5;
    await page.locator(".banner").waitFor({ state: "hidden" });
    await toast.locator("button").click();
    await toast.getByText(T.photo_saved).waitFor();
    // la stessa richiesta, rimandata: se il file era già fatto il telefono non ne fa un altro
    assert.equal(phone.saves.length, 2);
    assert.ok(phone.saves[0].once && phone.saves[0].once === phone.saves[1].once);

    // non cade, ma tace
    phone.mute = true;
    await page.keyboard.press("Control+s");
    await page.locator('[data-k="format-VIDEO:MP4"]').waitFor();
    await page.waitForTimeout(150);
    await p.answer();
    await toast.getByText(T.edit_save_cut).waitFor();
    phone.mute = false;
    await page.locator(".banner").waitFor({ state: "hidden" });
    assert.notEqual(phone.saves[2].once, phone.saves[0].once);
    // nel frattempo si cambia qualcosa: è un altro file
    await does("hear-track", () => p.click("hear:v0"));
    await toast.locator("button").click();
    await toast.getByText(T.photo_saved).waitFor();
    assert.notEqual(phone.saves[3].once, phone.saves[2].once);
    await p.end();
  },

  async "si esporta: formati, avvisi, quello che si perde, scaricare e fermare"() {
    const p = await open({ change: (x) => { x.project.mutedFirst = true; } });
    const { page, phone, k, click } = p;
    await p.ready();
    const T = phone.edit;
    await click("export");
    await k("format-VIDEO:MP4").waitFor();
    await page.locator("#ask").getByText(T.edit_export_muted).waitFor();
    await click("format-PROJECT:XMEML");
    await page.locator("#ask").getByText(T.zones_exchange).waitFor();
    await page.locator("#ask").getByText("Effetti sull’immagine (2)").waitFor();
    await click("format-SOUND:MP3");
    await click("format-VIDEO:MKV");
    await click("compact");
    await click("light:true");
    await page.waitForTimeout(200);
    await p.answer();
    const toast = page.locator("#toast");
    await toast.getByText("Gita al faro.mp4").waitFor();
    assert.deepEqual([phone.saves[0].format, phone.saves[0].light, phone.saves[0].compact], ["MKV", true, true]);
    assert.ok(await toast.locator("button").innerText());
    phone.saving = 200;
    await click("export");
    await k("format-VIDEO:MP4").click();
    await page.waitForTimeout(200);
    await p.answer();
    await toast.locator("progress").waitFor();
    await toast.locator("button").click();
    await toast.getByText(T.edit_save_stopped).waitFor();
    await p.end();
  },

  async "ricaricando si ritrova lo stesso montaggio, anche mentre va"() {
    const p = await open({ film: true });
    const { page, phone } = p;
    await p.ready();
    await p.choose("uno");
    await p.does("mirror", () => p.click("mirror"));
    const id = phone.id;
    const again = async () => {
      await page.reload();
      await p.ready();
      await page.waitForTimeout(300);
      for (const where of ["#ask", "#banner"]) assert.equal(await page.locator(where).isVisible(), false, where);
      assert.equal(phone.id, id);
      assert.equal(await p.bench((b) => b.view.mode), "still");
    };
    await again();
    await page.locator('[data-k="undo"]:not([disabled])').waitFor();
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/bench.js")).bench.view.mode === "playing");
    await again();
    // e di nuovo si guarda
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/bench.js")).bench.view.mode === "playing");
    await page.keyboard.press("Space");
    await p.end();
  },

  async "senza il comando si guarda e basta"() {
    const p = await open();
    const { page, phone } = p;
    await p.ready();
    phone.held = { by: "phone" };
    phone.news({ taken: "phone" });
    await page.locator("#banner").getByText(phone.edit.edit_phone_has).waitFor();
    assert.equal(await page.locator(".side").evaluate((x) => x.inert), true);
    const n = phone.orders.length;
    await page.keyboard.press("s");
    await p.choose("uno");
    await page.keyboard.press("Delete");
    await p.drag('[data-k="bit:uno"]', 300);
    await page.waitForTimeout(150);
    assert.equal(phone.orders.length, n);
    await p.click("ask");
    await page.locator("#banner").waitFor({ state: "hidden" });
    await p.does("remove", async () => { await p.choose("uno"); await page.keyboard.press("Delete"); });
    await p.end();
  },

  async "da 1024 in su e stretta ci sta tutto, e ogni comando ha un nome"() {
    for (const [width, height] of [[1024, 700], [1280, 720], [390, 800]]) {
      const p = await open({ width, height });
      await p.ready();
      // all'inizio, e allargando la finestra, l'immagine ferma si chiede grande quanto il suo riquadro
      const sharp = async () => {
        await p.page.waitForTimeout(600);
        const r = await p.page.locator(".shown").boundingBox();
        assert.ok(p.phone.looks.at(-1).side >= Math.max(r.width, r.height) / 1.1 - 1, `${p.phone.looks.at(-1).side} ${JSON.stringify(r)}`);
      };
      await sharp();
      if (width === 1024) {
        await p.page.setViewportSize({ width: 1700, height: 1100 });
        await sharp();
        await p.page.setViewportSize({ width, height });
      }
      const check = async (what) => {
        await p.page.waitForTimeout(60);
        const bad = await p.page.evaluate(() => {
          const named = (x) => x.getAttribute("aria-label") || x.textContent.trim() || x.labels?.[0]?.textContent;
          const out = [...document.querySelectorAll("button, input, textarea, [role=button], [role=slider]")].filter((x) => x.checkVisibility() && !named(x)).map((x) => x.outerHTML.slice(0, 120));
          const wide = document.documentElement.scrollWidth > innerWidth || [...document.querySelectorAll(".side, .side .pan")].some((x) => x.scrollWidth > x.clientWidth + 1);
          return wide ? [...out, "largo"] : out;
        });
        assert.deepEqual(bad, [], `${width} ${what}`);
      };
      await check("niente");
      for (const id of ["due", "sopra", "foto", "musica", "scritta"]) {
        await p.choose(id);
        await check(id);
        if (id === "due") for (const tab of ["pair", "edit", "effects", "sound"]) { await p.click(`tab:${tab}`); await check(tab); }
      }
      const r = await p.page.locator(".show").boundingBox();
      assert.ok(r.height > 120 && r.width > 300, JSON.stringify(r));
      await p.end();
    }
  },
};

const only = process.argv[2];
let failed = 0;
// ognuna ha il suo telefono: vanno due per volta, di più il browser non sta dietro
const all = Object.entries(tests).filter(([name]) => !only || name.includes(only));
await Promise.all([0, 1].map(async () => {
  for (let x; (x = all.shift()); ) {
    const [name, test] = x;
    const from = Date.now();
    try {
      await test();
      console.log(`ok    ${name} (${Date.now() - from} ms)`);
    } catch (e) {
      failed++;
      console.log(`NO    ${name}\n${e.stack}`);
    }
  }
}));
if (!only) {
  // quelli che si danno solo dal telefono non devono averne
  const none = new Phone("video").commands.filter((c) => !c.phone).map((c) => c.do).filter((c) => !given.has(c));
  if (none.length) failed++;
  console.log(none.length ? `NO    comandi senza un posto nella pagina: ${none}` : "ok    nessun comando resta senza un posto");
}
await browser.close();
process.exit(failed ? 1 : 0);
