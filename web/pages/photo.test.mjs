// Prove della pagina che modifica le foto, nel Chrome del PC con un telefono finto: npm run pages
//   CHROME=http://127.0.0.1:9377 npm run pages [parola]   usa un Chrome già aperto, e fa solo le prove che hanno quella parola nel nome
import { chromium } from "playwright-core";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { Phone } from "./phone.mjs";

// come una pagina vera: da un indirizzo che per il browser non è sicuro
const browser = process.env.CHROME ? await chromium.connectOverCDP(process.env.CHROME) : await chromium.launch({ channel: "chrome", args: ["--host-resolver-rules=MAP phone.test 127.0.0.1"] });
let jpeg;

async function open({ change, width = 1440, height = 900 } = {}) {
  const context = await browser.newContext({ viewport: { width, height }, acceptDownloads: true });
  const page = await context.newPage();
  page.setDefaultTimeout(10_000);
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.stack));
  page.on("console", (m) => m.type() === "error" && !/Failed to load resource|ERR_/.test(m.text()) && errors.push(m.text()));
  const phone = await new Phone().start();
  const site = `http://phone.test:${phone.port}`;
  await page.goto(site);
  jpeg ??= Buffer.from(await page.evaluate(() => {
    const c = Object.assign(document.createElement("canvas"), { width: 1600, height: 1200 });
    const g = c.getContext("2d");
    for (let i = 0; i < 12; i++) { g.fillStyle = `hsl(${i * 30} 60% 50%)`; g.fillRect((i % 4) * 400, Math.floor(i / 4) * 400, 400, 400); }
    return c.toDataURL("image/jpeg", 0.8).split(",")[1];
  }), "base64");
  phone.jpeg = jpeg;
  change?.(phone);
  await page.evaluate(() => sessionStorage.setItem("editing", JSON.stringify({ at: "phone:prova/faro.jpg", name: "faro.jpg", folder: "phone:prova", files: true })));
  await page.goto(`${site}/edit/photo.html`);
  const p = {
    page, phone, errors, context,
    k: (name) => page.locator(`[data-k="${name}"]`),
    click: (name, more) => page.locator(`[data-k="${name}"]`).first().click(more),
    ready: () => page.locator(".stage").waitFor(),
    /** Aspetta che la pagina abbia visto lo stato di adesso. */
    settled: () => page.waitForFunction(async (r) => (await import("/edit/shell.js")).edit.state?.revision >= r, phone.revision),
    /** Fa [work] e aspetta che ne venga il comando [name], intero; lo dà. */
    async does(name, work) {
      const from = phone.orders.length;
      await work();
      const end = Date.now() + 8000;
      for (;;) {
        const o = phone.orders.slice(from).find((x) => x.do === name && !x.live);
        if (o) {
          await p.settled();
          return o;
        }
        if (Date.now() > end) throw new Error(`non è arrivato «${name}»; sono arrivati ${phone.orders.slice(from).map((x) => x.do)}; ${errors}; ${phone.wrong}`);
        await page.waitForTimeout(15);
      }
    },
    /** I punti della foto [all] sullo schermo. */
    spots: (all) => page.evaluate(async (all) => {
      const { desk } = await import("/edit/hand.js");
      const r = desk.sight.box.getBoundingClientRect();
      return all.map((x) => desk.sight.out(x)).map(([x, y]) => [x + r.left, y + r.top]);
    }, all),
    async tap(at, more) {
      const [[x, y]] = await p.spots([at]);
      await page.mouse.click(x, y, more);
    },
    async drag(...all) {
      const [first, ...rest] = await p.spots(all);
      await page.mouse.move(...first);
      await page.mouse.down();
      for (const s of rest) await page.mouse.move(...s, { steps: 4 });
      await page.mouse.up();
    },
    async slide(name, by = 5) {
      await p.k(name).focus();
      for (let i = 0; i < Math.abs(by); i++) await page.keyboard.press(by > 0 ? "ArrowRight" : "ArrowLeft");
    },
    menu: (label) => page.locator("#menu button", { hasText: label }).first().click(),
    answer: () => page.locator("#ask .end button").last().click(),
    draw: (kind) => page.evaluate(async (k) => (await import("/edit/hand.js")).hand.tool === k, kind),
    async end() {
      await page.waitForTimeout(50);
      const missing = await page.evaluate(() => [...(window.missing ?? [])]);
      await context.close();
      phone.stop();
      assert.deepEqual(errors, []);
      assert.deepEqual(phone.wrong, []);
      assert.deepEqual(missing, [], `testi che mancano: ${missing}`);
    },
  };
  return p;
}

/** I comandi che la pagina ha mandato in tutte le prove. */
const given = new Set();

const layered = (phone) => phone.fresh((x) => {
  const l = (id, name, more) => x.project.layers.push({ id, name, picture: { pixels: { name: `${id}.px`, width: 1000, height: 800 }, place: [1, 0, 600, 0, 1, 500] }, ...more });
  l("due", "Due");
  l("tre", "Tre");
  l("quattro", "Quattro");
  x.selected = "tre";
});

const tests = {
  async "il nome del file non resta nella cronologia"() {
    const p = await open();
    await p.ready();
    await p.settled();
    const kept = await p.page.evaluate(() => JSON.stringify(history.state) + document.title + location.href);
    assert.ok(!/faro|phone:/.test(kept), kept);
    // ricaricando si ritrova lo stesso, e tornando ai file si dimentica
    await p.page.reload();
    await p.ready();
    assert.ok(await p.page.evaluate(() => JSON.stringify(Object.values(sessionStorage)).includes("faro.jpg")));
    await p.click("close");
    await p.page.waitForURL((u) => u.pathname === "/", { waitUntil: "commit" });
    assert.equal(await p.page.evaluate(() => JSON.stringify(Object.values(sessionStorage)).includes("faro")), false);
    await p.end();
  },

  async "ogni testo scritto nei moduli c'è"() {
    const folder = new URL("../../src/main/assets/web-access/edit/", import.meta.url);
    const known = new Phone();
    const all = readdirSync(folder).filter((f) => f.endsWith(".js")).flatMap((f) => [...readFileSync(new URL(f, folder), "utf8").matchAll(/\bt\('(\w+)'|'(edit_\w+)'/g)].map((m) => m[1] ?? m[2]));
    assert.deepEqual([...new Set(all)].filter((k) => !(k in known.edit) && !(k in known.web)), []);
  },

  async "ogni comando ha un posto: livelli e foto in più"() {
    const p = await open({ change: layered });
    const { page, phone, click, does, k, menu, answer, drag, slide } = p;
    await p.ready();
    const T = phone.edit;
    const of = (name) => T[name].split("%")[0];
    const more = (id, label) => async () => { await click(`menu:${id}`); await menu(of(label)); };

    // i livelli, dall'elenco e dal loro menu
    await does("select", () => click("lay:due", { position: { x: 120, y: 20 } }));
    await does("show", () => click("eye:due"));
    await does("show", () => click("eye:due"));
    await does("rename", async () => { await k("lay:due").focus(); await page.keyboard.press("F2"); await page.locator("#ask input").fill("Secondo"); await answer(); });
    await does("tag", async () => { await more("due", "tag")(); await page.locator("#ask .sws button").nth(3).click(); });
    await does("duplicate", more("due", "duplicate"));
    await does("lock", more("due", "lock"));
    await does("lock", more("due", "unlock"));
    await does("shift", more("due", "up"));
    await does("clip", more("due", "clip"));
    await does("clip", more("due", "unclip"));
    await does("merge-down", more("due", "merge_down"));
    await does("opacity", () => slide("opacity", -10));
    await does("blend", async () => { await click("blend"); await menu(T.blend_multiply); });
    await click("lay:tre", { position: { x: 120, y: 20 } });
    await click("lay:quattro", { position: { x: 120, y: 20 }, modifiers: ["Shift"] });
    await does("group", () => click("many-group"));
    const group = phone.selected;
    await click(`open:${group}`);
    await does("out", more("quattro", "out_of_group"));
    await does("into", more("quattro", "into_group"));
    await does("out", more("quattro", "out_of_group"));
    await does("ungroup", more(group, "ungroup"));
    await click("lay:tre", { position: { x: 120, y: 20 } });
    await click("lay:quattro", { position: { x: 120, y: 20 }, modifiers: ["Shift"] });
    await does("group", () => click("many-group"));
    await does("merge-group", more(phone.selected, "merge_group"));
    await does("add-empty", () => click("add-empty"));
    const blank = phone.selected;
    await click("lay:base", { position: { x: 120, y: 20 }, modifiers: ["Shift"] });
    await does("merge", () => click("many-merge"));
    await does("remove", async () => { await does("add-empty", () => click("add-empty")); await k(`lay:${phone.selected}`).focus(); await page.keyboard.press("Delete"); });
    assert.ok(blank);

    // foto in più, dal telefono e da questo computer
    await does("add-pictures", async () => {
      await click("add-photo");
      await menu(T.edit_from_phone);
      await page.locator("#ask .choices button", { hasText: "prova.jpg" }).click();
      await answer();
    });
    const up = await does("add-pictures", async () => {
      await click("tool-add");
      const chosen = page.waitForEvent("filechooser");
      await menu(T.edit_from_here);
      await (await chosen).setFiles({ name: "aggiunta.png", mimeType: "image/png", buffer: Buffer.from("x") });
    });
    assert.deepEqual(up.files, ["phone:prova/aggiunta.png"]);

    // spostare
    await click("tool:move");
    const moved = await does("move", () => drag([1900, 1500], [2160, 1603]));
    assert.deepEqual(moved.way.map(Math.round), moved.way);
    await does("move", () => click("left"));
    await does("move", () => slide("turned", 9));

    for (const x of phone.sent) given.add(x);
    await p.end();
  },

  async "ogni comando ha un posto: colori, scritte e disegni"() {
    const p = await open({ change: layered });
    const { page, phone, click, does, k, answer, tap, drag, slide } = p;
    await p.ready();
    const T = phone.edit;

    await click("tool:filters");
    await does("add-adjustment", () => click("look:WARM"));
    await does("swap-filter", () => click("look:NOIR"));
    await click("effects:true");
    await does("add-adjustment", () => click("look:GLOW"));
    await does("adjust", () => slide("style-size"));
    await does("remove", () => click("look:null"));
    await click("tool:adjust");
    if (await k("adjust-done").count()) await click("adjust-done");
    await does("improve", () => click("improve"));
    for (const kind of ["light", "levels", "curves", "hue", "balance", "gray", "exposure", "sharpen", "blur", "grain", "vignette", "mixer", "invert"]) {
      if (await k("adjust-done").count()) await does("select", () => click("adjust-done"));
      const o = await does("add-adjustment", () => click(`add-${kind}`));
      assert.equal(o.adjustment.kind, kind);
      const first = page.locator(".panel .pan input[type=range]").first();
      if (kind !== "invert") await does("adjust", async () => { await first.focus(); await page.keyboard.press("ArrowRight"); });
    }

    // scrivere e disegnare
    await click("tool:text");
    await does("add-art", async () => { await tap([2600, 2600]); await page.locator("#ask textarea").fill("Ciao\nmare"); await answer(); });
    await does("art", () => slide("text-size", 4));
    await does("art", () => click("text-bold"));
    await click("tool:draw");
    const line = await does("draw", () => drag([400, 400], [900, 500], [1200, 900]));
    assert.ok(line.line.length >= 12);
    await click("pen:ERASER");
    await does("draw", () => drag([600, 400], [800, 500]));
    for (const [i, pen] of ["LINE", "ARROW", "RECTANGLE", "ELLIPSE"].entries()) {
      await click(`pen:${pen}`);
      const o = await does("add-art", () => drag([300 + i * 700, 300 + i * 400], [1500 + i * 700, 900 + i * 400]));
      assert.equal(o.art.figure, pen);
      assert.ok(Math.abs(o.art.width - 1200) < 10);
      await does("art", () => slide("art-thick", 3));
    }

    for (const x of phone.sent) given.add(x);
    await p.end();
  },

  async "ogni comando ha un posto: zone, ritocchi, scontorno e misure"() {
    const p = await open({ change: layered });
    const { page, phone, click, does, k, menu, answer, tap, drag, slide } = p;
    await p.ready();
    const T = phone.edit;

    await click("tool:select");
    await does("select-rectangle", () => drag([500, 500], [2000, 1800]));
    await page.waitForTimeout(200);
    await click("pick:ELLIPSE");
    await does("select-ellipse", () => drag([500, 500], [2000, 1800]));
    await click("pick:LASSO");
    await does("select-shape", () => drag([500, 500], [2000, 700], [1500, 1800]));
    await click("pick:BRUSH");
    await does("select-brush", () => drag([500, 500], [2000, 700]));
    await click("pick:WAND");
    await does("select-wand", () => tap([1000, 1000]));
    await does("wand-again", () => slide("tolerance", 3));
    await does("grow", () => click("grow"));
    await does("grow", () => click("shrink"));
    await does("feather", () => click("feather"));
    await does("select-inverted", () => click("invert"));
    await does("select-none", () => click("none"));
    await does("select-all", () => page.keyboard.press("Control+a"));
    const base = "base";
    const pick = async () => { if (phone.selected !== base) await does("select", () => click(`lay:${base}`, { position: { x: 120, y: 20 } })); };
    await pick();
    await does("erase", () => click("erase"));
    await does("separate", () => click("copy"));
    await pick();

    // maschera
    await click("tool:mask");
    await does("mask-selection", () => click("mask-selection"));
    await does("mask-invert", () => click("mask-invert"));
    await does("mask-on", () => click("mask-on"));
    await does("mask-on", () => click("mask-on"));
    await does("mask-to-selection", () => click("mask-pick"));
    await does("mask-remove", () => click("mask-remove"));
    await does("mask-brush", () => drag([700, 700], [1200, 900]));
    await does("mask-remove", () => click("mask-remove"));

    // ritocchi
    await click("tool:retouch");
    for (const brush of ["HEAL", "DODGE", "BURN", "BLUR", "ERASE"]) {
      await click(`brush:${brush}`);
      assert.equal((await does("brush", () => drag([700, 700], [1200, 900]))).brush, brush);
    }
    await click("brush:CLONE");
    await tap([500, 500]);
    const clone = await does("brush", () => drag([1500, 900], [1700, 1000]));
    assert.ok(Math.abs(clone.from[0] + 1000) < 10 && Math.abs(clone.from[1] + 400) < 10, `${clone.from}`);
    await click("brush:PATCH");
    await drag([1000, 1000], [1400, 1000], [1400, 1400], [1000, 1400]);
    const patch = await does("patch", () => drag([1300, 1200], [2300, 1200]));
    assert.ok(Math.abs(patch.from[0] - 1000) < 12, `${patch.from}`);

    // scontornare
    await click("tool:cutout");
    await does("cutout-middle", () => click("middle"));
    await does("cutout", () => tap([2000, 1500]));
    await does("backdrop-color", () => click("behind:color"));
    await does("backdrop-blur", () => click("behind:blur"));
    await does("adjust", () => slide("soft", 3));
    await does("backdrop-photo", async () => { await click("behind:photo"); await menu(T.edit_from_phone); await page.locator("#ask .choices button", { hasText: "altra.png" }).click(); await answer(); });
    // l'altra foto resta scelta, e ripremendola se ne prende una diversa
    assert.equal(await k("behind:photo").getAttribute("aria-checked"), "true");
    await click("behind:photo");
    await page.keyboard.press("Escape");
    await does("backdrop-none", () => click("behind:none"));

    // ritaglio e misure
    await click("tool:crop");
    await does("crop", async () => { await click("shape:1"); await click("crop-apply"); });
    await does("turn", () => click("crop-turn"));
    await does("mirror", () => click("crop-flip"));
    await click("tool:size");
    const size = await does("resize", async () => { await k("width").fill("1500"); await page.keyboard.press("Enter"); });
    assert.equal(size.height, 1500);
    await click("canvas:true");
    const canvas = await does("canvas", async () => { await k("height").fill("1800"); await k("anchor:4").focus(); await page.keyboard.press("ArrowUp"); await click("size-apply"); });
    assert.deepEqual([canvas.width, canvas.height, canvas.anchor], [1500, 1800, 1]);
    await does("merge-all", async () => { await click("tool:layers"); await click("merge-all"); });

    for (const x of phone.sent) given.add(x);
    await p.end();
  },

  async "un gesto è un passo solo, e Esc lo lascia perdere"() {
    const p = await open({ change: layered });
    await p.ready();
    await p.click("tool:move");
    const steps = p.phone.past.length;
    await p.does("move", () => p.drag([1000, 900], [1300, 1000], [1500, 1300]));
    assert.equal(p.phone.past.length, steps + 1);
    assert.ok(p.phone.orders.some((o) => o.live));
    const now = JSON.stringify(p.phone.project);
    const [a, b] = await p.spots([[1600, 1400], [2200, 1500]]);
    await p.page.mouse.move(...a);
    await p.page.mouse.down();
    await p.page.mouse.move(...b, { steps: 5 });
    await p.page.waitForTimeout(150);
    await p.page.keyboard.press("Escape");
    await p.page.waitForTimeout(150);
    await p.page.mouse.up();
    await p.page.waitForTimeout(150);
    assert.equal(JSON.stringify(p.phone.project), now);
    await p.page.keyboard.press("Control+z");
    await p.page.waitForTimeout(150);
    assert.equal(p.phone.past.length, steps);
    await p.page.keyboard.press("Control+Shift+z");
    await p.page.waitForTimeout(150);
    assert.equal(JSON.stringify(p.phone.project), now);
    await p.end();
  },

  async "la rete cade in mezzo a un gesto: si riprende da sola e il passo arriva una volta"() {
    const p = await open({ change: layered });
    await p.ready();
    await p.click("tool:move");
    const [a, b, c] = await p.spots([[1000, 900], [1300, 1000], [1700, 1300]]);
    await p.page.mouse.move(...a);
    await p.page.mouse.down();
    await p.page.mouse.move(...b, { steps: 4 });
    await p.page.waitForTimeout(100);
    p.phone.cut(true);
    await p.page.mouse.move(...c, { steps: 6 });
    await p.page.mouse.up();
    await p.page.locator(".banner.bad").waitFor();
    assert.equal(p.phone.past.length, 0);
    await p.does("move", () => { p.phone.cut(false); return p.click("retry", { timeout: 1000 }).catch(() => {}); });
    await p.page.locator(".banner").waitFor({ state: "hidden" });
    assert.equal(p.phone.past.length, 1);
    // fatto, ma la risposta si è persa: non si rifà
    p.phone.lose = true;
    await p.click("left");
    await p.page.waitForTimeout(1200);
    await p.settled();
    assert.equal(p.phone.past.length, 2);
    await p.end();
  },

  async "mentre il telefono lavora la pagina resta dov'è"() {
    const p = await open();
    await p.ready();
    const where = () => p.page.evaluate(() => JSON.stringify([".rail", ".stage", ".inspector"].map((x) => document.querySelector(x).getBoundingClientRect())));
    const before = await where();
    p.phone.slow = 900;
    await p.click("add-empty");
    await p.page.locator("#working").waitFor();
    assert.equal(await where(), before);
    await p.page.locator("#working").waitFor({ state: "hidden" });
    await p.end();
  },

  async "si salva, si ferma, e se la rete cade si riprova"() {
    const p = await open();
    await p.ready();
    const T = p.phone.edit;
    await p.page.keyboard.press("Control+s");
    await p.click("quality").catch(() => {});
    await p.slide("quality", -12);
    await p.page.locator("#ask input.txt").fill("mare");
    await p.answer();
    const toast = p.page.locator("#toast");
    await toast.getByText(`${T.photo_saved}: Faro al tramonto.jpg`).waitFor();
    assert.equal(p.phone.saves[0].format, "JPG");
    assert.equal(p.phone.saves[0].name, "mare");
    assert.ok(p.phone.saves[0].quality < 92);
    p.phone.saving = 200;
    const again = async () => { await p.page.keyboard.press("Control+Shift+s"); await p.click("layered:PSD"); await p.answer(); await toast.locator("progress").waitFor(); };
    await again();
    await toast.locator("button").click();
    await toast.getByText(T.edit_save_stopped).waitFor();
    await again();
    p.phone.cut(true);
    await toast.getByText(T.edit_save_cut).waitFor();
    p.phone.cut(false);
    p.phone.saving = 5;
    await p.page.locator(".banner").waitFor({ state: "hidden", timeout: 8000 });
    await toast.locator("button").click();
    await toast.getByText(T.photo_saved).waitFor();
    assert.equal(p.phone.saves.at(-1).format, "PSD");
    await p.end();
  },

  async "il comando: chi non ce l'ha lo chiede, chi ce l'ha risponde"() {
    const p = await open({ change: (x) => { x.held = { by: "phone" }; } });
    const T = p.phone.edit;
    await p.page.locator("#banner").getByText(T.edit_phone_has).waitFor();
    await p.click("ask");
    await p.ready();
    await p.page.locator("#banner").waitFor({ state: "hidden" });
    p.phone.news({ asks: "n1", name: "Firefox su Windows" });
    await p.page.locator("#ask").getByText("Firefox su Windows").waitFor();
    await p.answer();
    await p.page.waitForTimeout(100);
    assert.equal(p.phone.answered, true);
    p.phone.held = { by: "browser", name: "Firefox su Windows" };
    p.phone.news({ taken: "browser", name: "Firefox su Windows" });
    await p.page.locator("#banner").getByText("Firefox su Windows").waitFor();
    assert.equal(await p.page.locator(".rail").evaluate((x) => x.inert), true);
    await p.click("ask");
    await p.page.locator("#banner").waitFor({ state: "hidden" });
    assert.equal(await p.page.locator(".rail").evaluate((x) => x.inert), false);
    await p.end();
  },

  async "una modifica a metà si riprende, e uscendo si può buttare"() {
    const p = await open({ change: (x) => { x.unfinished = "bozza"; } });
    await p.answer();
    await p.ready();
    await p.page.keyboard.press("t");
    assert.ok(await p.draw("text"));
    await p.does("add-empty", () => p.click("add-empty"));
    await p.click("close");
    await p.page.locator("#ask .end button", { hasText: p.phone.edit.edit_discard }).click();
    await p.page.waitForURL(/\/$/, { waitUntil: "commit" });
    assert.equal(p.phone.closed.at(-1).discard, true);
    await p.end();
  },

  async "ricaricando si ritrova lo stesso lavoro, coi passi da annullare"() {
    const p = await open();
    await p.ready();
    await p.page.keyboard.press("t");
    await p.does("add-empty", () => p.click("add-empty"));
    await p.does("add-empty", () => p.click("add-empty"));
    const id = p.phone.id;
    const again = async () => {
      await p.page.reload();
      await p.ready();
      await p.settled();
      await p.page.waitForTimeout(300);
      for (const where of ["#ask", "#banner"]) assert.equal(await p.page.locator(where).isVisible(), false, where);
      assert.equal(await p.page.locator("[role=alert]").count(), 0);
    };
    await again();
    assert.equal(p.phone.id, id);
    assert.equal(p.phone.project.layers.length, 3);
    await p.click("undo");
    await p.page.locator('[data-k="redo"]:not([disabled])').waitFor();
    assert.equal(p.phone.project.layers.length, 2);
    await again();
    await p.click("redo");
    await p.page.locator('[data-k="redo"][disabled]').waitFor();
    assert.equal(p.phone.project.layers.length, 3);
    // tornando tardi la sessione è finita: si riprende la modifica, senza chiedere niente
    await p.page.goto("about:blank");
    p.phone.shut();
    await p.page.goBack();
    await p.ready();
    await p.settled();
    assert.notEqual(p.phone.id, id);
    assert.equal(p.phone.project.layers.length, 3);
    // se non c'è più, lo si dice
    p.phone.gone = "Il file non c'è più.";
    p.phone.shut();
    await p.page.reload();
    await p.page.locator("[role=alert]").getByText(p.phone.gone).waitFor();
    await p.end();
  },

  async "tasti, «Prima» e strumenti rapidi"() {
    const p = await open({ change: layered });
    await p.ready();
    const { page, phone } = p;
    await page.keyboard.down("p");
    await page.locator(".badge").waitFor();
    await page.waitForTimeout(100);
    assert.equal(phone.looks.at(-1).plain, true);
    await page.keyboard.up("p");
    await page.locator(".badge").waitFor({ state: "hidden" });
    await page.keyboard.press("1");
    await page.waitForTimeout(150);
    assert.ok(phone.looks.at(-1).box);
    await page.keyboard.press("0");
    await page.waitForTimeout(150);
    assert.equal(phone.looks.at(-1).box, undefined);
    await p.tap([1000, 900], { button: "right" });
    await page.locator(".wheel button").nth(3).click();
    assert.ok(await p.draw("draw"));
    await page.keyboard.press("?");
    await page.locator("#ask .keys").waitFor();
    await page.locator("#ask input[type=checkbox]").uncheck();
    await p.answer();
    await page.keyboard.press("t");
    assert.ok(await p.draw("draw"));
    await p.does("duplicate", () => page.keyboard.press("Control+j"));
    await p.end();
  },

  async "da 1024 in su e stretta ci sta tutto, e ogni comando ha un nome"() {
    for (const [width, height] of [[1024, 700], [1280, 720], [390, 800]]) {
      const p = await open({ change: layered, width, height });
      await p.ready();
      for (const tool of ["layers", "move", "filters", "adjust", "text", "draw", "cutout", "select", "retouch", "mask", "crop", "size"]) {
        await p.click(`tool:${tool}`);
        const bad = await p.page.evaluate(() => {
          const named = (x) => x.getAttribute("aria-label") || x.textContent.trim() || x.labels?.[0]?.textContent;
          const out = [...document.querySelectorAll("button, input, [role=option], [role=separator]")].filter((x) => x.checkVisibility() && !named(x)).map((x) => x.outerHTML.slice(0, 120));
          const wide = document.documentElement.scrollWidth > innerWidth || [...document.querySelectorAll(".inspector, .panel .pan")].some((x) => x.scrollWidth > x.clientWidth + 1);
          return wide ? [...out, "largo"] : out;
        });
        assert.deepEqual(bad, [], `${width} ${tool}`);
      }
      const stage = await p.page.locator(".stage").boundingBox();
      assert.ok(stage.width >= Math.min(width, 600) * 0.95 && stage.height > 200, JSON.stringify(stage));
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
  const none = new Phone().commands.map((c) => c.do).filter((c) => !given.has(c));
  if (none.length) failed++;
  console.log(none.length ? `NO    comandi senza un posto nella pagina: ${none}` : "ok    nessun comando resta senza un posto");
}
await browser.close();
process.exit(failed ? 1 : 0);
