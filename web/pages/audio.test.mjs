// Prove della pagina che taglia l'audio, nel Chrome del PC con un telefono finto: npm run pages. Il browser è muto.
//   CHROME=http://127.0.0.1:9377 node pages/audio.test.mjs [parola]   usa un Chrome già aperto, e fa solo le prove che hanno quella parola nel nome
import { chromium } from "playwright-core";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { SoundPhone, SOUND } from "./sound.mjs";

const S = 1_000_000;
const browser = process.env.CHROME ? await chromium.connectOverCDP(process.env.CHROME) : await chromium.launch({ channel: "chrome", args: ["--mute-audio", "--autoplay-policy=no-user-gesture-required", "--host-resolver-rules=MAP phone.test 127.0.0.1"] });

async function open({ change, files, width = 1440, height = 900 } = {}) {
  const context = await browser.newContext({ viewport: { width, height }, acceptDownloads: true });
  const page = await context.newPage();
  page.setDefaultTimeout(10_000);
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.stack));
  page.on("console", (m) => m.type() === "error" && !/Failed to load resource|ERR_/.test(m.text()) && errors.push(m.text()));
  const phone = await new SoundPhone().start();
  const site = `http://phone.test:${phone.port}`;
  await page.goto(site);
  change?.(phone);
  if (!files) await page.evaluate(() => sessionStorage.setItem("editing", JSON.stringify({ at: "phone:prova/Intervista al faro.m4a", name: "Intervista al faro.m4a", folder: "phone:prova", files: true })));
  await page.goto(`${site}/${files ? "page" : "edit/audio"}.html`);
  const p = {
    page, phone, errors, context,
    k: (name) => page.locator(`[data-k="${name}"]`),
    click: (name, more) => page.locator(`[data-k="${name}"]`).first().click(more),
    ready: () => page.locator(".taping").waitFor(),
    /** Aspetta che [test] sia vero: waitForFunction non aspetta quelle asincrone. */
    async until(test, value) {
      const end = Date.now() + 10_000;
      while (!await page.evaluate(test, value)) {
        if (Date.now() > end) throw new Error(`non è mai vero: ${test} (${JSON.stringify(await p.deck())})`);
        await page.waitForTimeout(15);
      }
    },
    settled: () => p.until(async (r) => (await import("/edit/shell.js")).edit.state?.revision >= r, phone.revision),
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
    deck: () => page.evaluate(async () => { const { deck, playing, speed, repeating } = await import("/edit/tape.js"); return { at: deck.at, piece: deck.piece, span: deck.span, gaps: deck.gaps, playing: playing(), speed: speed(), repeating: repeating() }; }),
    seek: (at) => page.evaluate(async (at) => (await import("/edit/tape.js")).seek(at), at),
    /** Il punto dell'onda grande dove sta l'istante [at], quando si vede tutto. */
    async spot(at) {
      const b = await p.k("wave").boundingBox();
      return [b.x + (at / phone.length) * b.width, b.y + b.height / 2];
    },
    async tap(at) { await page.mouse.click(...(await p.spot(at))); },
    async drag(from, to, drop = true) {
      const [a, b] = [await p.spot(from), await p.spot(to)];
      await page.mouse.move(...a);
      await page.mouse.down();
      await page.mouse.move(...b, { steps: 8 });
      if (drop) await page.mouse.up();
    },
    async slide(name, by = 5) {
      await p.k(name).focus();
      for (let i = 0; i < Math.abs(by); i++) await page.keyboard.press(by > 0 ? "ArrowRight" : "ArrowLeft");
    },
    menu: (label) => page.locator("#menu button", { hasText: label }).first().click(),
    answer: () => page.locator("#ask .end button").last().click(),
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
const near = (a, b, by = 0.3 * S) => assert.ok(Math.abs(a - b) <= by, `${a} invece di ${b}`);

/** I comandi che la pagina ha mandato in tutte le prove. */
const given = new Set();

const three = (phone) => phone.fresh((x) => {
  const [one] = x.project.pieces;
  x.project.pieces = [{ ...one, end: 30 * S }, { ...one, id: "due", file: "f2", start: 0, end: 12 * S, total: 12 * S }, { ...one, id: "tre", start: 40 * S, end: 70 * S }];
});

const tests = {
  async "ogni testo scritto nei moduli c'è"() {
    const folder = new URL("../../src/main/assets/web-access/edit/", import.meta.url);
    const known = new SoundPhone();
    const all = SOUND.concat("shell.js", "session.js", "controls.js", "shortcuts.js", "pick.js").flatMap((f) => [...readFileSync(new URL(f, folder), "utf8").matchAll(/\bt\('(\w+)'|'(edit_\w+)'/g)].map((m) => m[1] ?? m[2]));
    // i colori li usano solo le pagine che disegnano
    const colors = /^(color|red|green|blue|hue_value|saturation|light_value|degrees)/;
    assert.deepEqual([...new Set(all)].filter((k) => !(k in known.edit) && !(k in known.web) && !colors.test(k)), []);
    assert.ok(readdirSync(folder).includes("audio.css"));
  },

  async "ogni comando ha un posto"() {
    const p = await open();
    const { page, phone, click, does, k, menu, answer, tap, drag, slide } = p;
    await p.ready();
    const T = phone.edit;
    await tap(30 * S);
    near((await does("split", () => click("split"))).at, 30 * S);
    await tap(60 * S);
    await does("split", () => page.keyboard.press("s"));
    assert.equal(phone.project.pieces.length, 3);
    // il pezzo scelto: volume, sfumature, filtri, posto, bordi
    await tap(45 * S);
    const mine = (await p.deck()).piece;
    assert.equal(mine, phone.project.pieces[1].id);
    await does("volume", () => slide("volume", -6));
    await does("fades", () => slide("fade-in", 5));
    await does("fades", () => slide("fade-out", 10));
    for (const end = Date.now() + 5000; phone.project.pieces[1].out !== 1_000_000 && Date.now() < end;) await page.waitForTimeout(20);
    const set = phone.project.pieces[1];
    assert.deepEqual([set.gain, set.in, set.out], [-6, 500_000, 1_000_000]);
    assert.equal((await does("filters", () => click("clean"))).clean, true);
    assert.equal((await does("filters", () => click("voice"))).voice, true);
    assert.equal((await does("move", () => click("after"))).index, 2);
    assert.equal((await does("move", () => click("before"))).index, 1);
    const at = phone.project.pieces[1].end;
    const trim = await does("trim", () => drag(60 * S, 55 * S));
    near(trim.end, at - 5 * S);
    // la velocità accorcia il pezzo, i toni no; tutto l'audio è quello che resta quando non si è scelto niente
    const before = phone.length;
    await does("speed", () => slide("pace", 10));
    await p.until(async () => (await import("/edit/tape.js")).chosen()?.speed === 1.5);
    assert.deepEqual(phone.project.pieces.map((x) => x.speed), [1, 1.5, 1]);
    assert.ok(phone.length < before - 5 * S);
    for (const name of ["bass", "mid", "treble"]) await does("tone", () => slide(name, -3));
    await p.until(async () => (await import("/edit/tape.js")).chosen()?.treble === -3);
    assert.deepEqual(["bass", "mid", "treble"].map((k) => phone.project.pieces[1][k]), [-3, -3, -3]);
    await page.keyboard.press("Escape");
    await page.locator("#ask, .inspector").getByText(T.mixed).waitFor();
    const all = await does("filters", () => click("level"));
    assert.deepEqual([all.piece, all.level, phone.project.pieces.every((x) => x.level)], [undefined, true, true]);
    await does("speed", () => slide("pace", 0).then(() => page.keyboard.press("Home")));
    await p.until(async () => (await import("/edit/tape.js")).pieces().every((x) => x.speed === 0.5));
    await does("speed", () => slide("pace", 10));
    await p.until(async () => (await import("/edit/tape.js")).pieces().every((x) => x.speed === 1));
    await does("fades", () => slide("fade-out", 20));
    await p.until(async () => (await import("/edit/tape.js")).pieces().at(-1).out === 2_000_000);
    // un silenzio, e quanto dura
    await p.seek(phone.length);
    const still = phone.length;
    await click("quiet");
    assert.equal((await does("silence", () => menu("3"))).length, 3 * S);
    assert.deepEqual([phone.length, phone.project.pieces.at(-1).quiet], [still + 3 * S, true]);
    await tap(phone.length - S);
    assert.equal(await k("pace").count(), 0);
    await does("trim", () => slide("length", 10));
    await p.until(async (to) => (await import("/edit/tape.js")).length() === to, still + 4 * S);
    await does("remove", () => click("remove"));
    // le pause: prima si vedono, poi se ne vanno in un passo
    await click("pauses");
    await p.until(async () => (await import("/edit/tape.js")).deck.gaps.length > 0);
    const few = (await p.deck()).gaps.length;
    const passi = phone.past.length;
    await slide("least", 15);
    await p.until(async (n) => (await import("/edit/tape.js")).deck.gaps.length < n, few);
    const gone = (await p.deck()).gaps.reduce((n, [a, b]) => n + b - a, 0);
    const whole = phone.length;
    const order = await does("pauses", () => click("pauses-go"));
    assert.deepEqual([order.floor, order.least, order.piece], [-40, 2.5 * S, undefined]);
    near(phone.length, whole - gone, 2);
    assert.deepEqual([phone.past.length, (await p.deck()).gaps], [passi + 1, []]);
    await page.keyboard.press("Control+z");
    await p.until(async (n) => (await import("/edit/tape.js")).length() === n, whole);
    await click("pauses");
    await page.keyboard.press("Escape");
    assert.equal(await k("pausing").count(), 0);
    // il sottofondo: si sceglie, si regola, si toglie
    await click("bed");
    await menu(T.edit_from_phone);
    await page.locator("#ask .choices button", { hasText: "onde.mp3" }).click();
    assert.deepEqual((await does("bed", answer)).files, ["phone:prova/onde.mp3"]);
    await p.seek(20 * S);
    assert.equal((await does("bed-set", () => click("bed-here"))).at, 20 * S);
    await does("bed-set", () => click("bed-repeat"));
    await does("bed-set", () => click("bed-duck"));
    await does("bed-set", () => slide("bed-volume", 4));
    await does("bed-set", () => slide("bed-in", 5));
    await does("bed-set", () => slide("bed-out", 10));
    await does("bed-set", () => slide("bed-skip", 6));
    await p.until(async () => (await import("/edit/shell.js")).edit.state.project.bed.skip === 3_000_000);
    const { file, ...bed } = phone.project.bed;
    assert.deepEqual(bed, { at: 20 * S, skip: 3 * S, gain: -6, in: 500_000, out: S, repeat: true, duck: false, total: 12 * S });
    await does("bed-remove", () => click("bed-remove"));
    await k("bed-add").waitFor();
    // un tratto: copia, incolla, togli, tieni
    await drag(5 * S, 15 * S);
    const copied = await does("copy", () => page.keyboard.press("Control+c"));
    near(copied.from, 5 * S);
    near(copied.to, 15 * S);
    await tap(20 * S);
    const long = phone.length;
    await does("paste", () => page.keyboard.press("Control+v"));
    near(phone.length, long + copied.to - copied.from, 2);
    await p.seek(40 * S);
    await page.keyboard.press("i");
    await p.seek(50 * S);
    await page.keyboard.press("o");
    assert.deepEqual((await p.deck()).span, [40 * S, 50 * S]);
    await does("cut", () => page.keyboard.press("Delete"));
    near(phone.length, long + copied.to - copied.from - 10 * S, 2);
    assert.deepEqual([(await p.deck()).at, (await p.deck()).span], [40 * S, null]);
    await tap(2 * S);
    await does("remove", () => click("remove"));
    await drag(10 * S, 20 * S);
    const kept = await does("keep", () => click("keep"));
    near(phone.length, kept.to - kept.from, 2);
    assert.equal((await p.deck()).at, 0);
    // un altro file, dal telefono; gli spartiti non si possono scegliere
    await click("add");
    await menu(T.edit_from_phone);
    await page.locator("#ask .choices button", { hasText: "onde.mp3" }).waitFor();
    await page.locator("#ask .choices button", { hasText: "onde.mp3" }).click();
    assert.equal(await page.locator("#ask .choices button:enabled", { hasText: "suoneria.mid" }).count(), 0);
    assert.deepEqual((await does("add", answer)).files, ["phone:prova/onde.mp3"]);
    for (const x of phone.sent) given.add(x);
    await p.end();
  },

  async "un gesto è un passo solo, e Esc lo lascia perdere"() {
    const p = await open({ change: three });
    await p.ready();
    await p.tap(10 * S);
    const now = JSON.stringify(p.phone.project);
    await p.drag(30 * S, 20 * S, false);
    await p.page.waitForTimeout(150);
    assert.ok(p.phone.orders.some((o) => o.live && o.do === "trim"));
    await p.page.keyboard.press("Escape");
    await p.page.mouse.up();
    await p.page.waitForTimeout(200);
    assert.equal(JSON.stringify(p.phone.project), now);
    assert.equal(p.phone.past.length, 0);
    await p.does("trim", () => p.drag(30 * S, 20 * S));
    assert.equal(p.phone.past.length, 1);
    await p.page.keyboard.press("Control+z");
    await p.page.waitForTimeout(200);
    assert.equal(JSON.stringify(p.phone.project), now);
    await p.page.keyboard.press("Control+Shift+z");
    await p.page.waitForTimeout(200);
    assert.notEqual(JSON.stringify(p.phone.project), now);
    await p.end();
  },

  async "si ascolta: barra, salti, velocità, ripeti, capitoli, e cambiando l'audio si va avanti"() {
    const p = await open();
    const { page, phone } = p;
    await p.ready();
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/tape.js")).deck.at > 300_000);
    assert.equal((await p.deck()).playing, true);
    await page.keyboard.press("ArrowRight");
    await page.waitForTimeout(500);
    const on = await p.deck();
    assert.ok(on.at > 15.3 * S && on.at < 19 * S, `${on.at}`);
    // si toglie un pezzo più avanti: continua da dove era
    const heard = phone.heard.at(-1).sound;
    await p.drag(40 * S, 50 * S);
    await p.does("cut", () => page.keyboard.press("Delete"));
    await p.seek(20 * S);
    await p.until(async () => { const { deck, playing } = await import("/edit/tape.js"); return playing() && deck.at > 20_300_000 && deck.at < 23_000_000; });
    assert.ok(phone.heard.at(-1).sound > heard);
    await page.keyboard.press("Space");
    const still = (await p.deck()).at;
    await page.waitForTimeout(200);
    assert.deepEqual([(await p.deck()).playing, (await p.deck()).at], [false, still]);
    await p.click("speed");
    await p.menu("1,5×");
    assert.equal((await p.deck()).speed, 1.5);
    await p.click("repeat");
    assert.equal((await p.deck()).repeating, true);
    await p.click("repeat");
    await p.click("timer");
    await p.menu("15");
    assert.match(await p.k("timer").getAttribute("aria-label"), /15/);
    await p.click("timer");
    await p.menu(phone.edit.timer_off);
    await p.click("chapter:1");
    assert.equal((await p.deck()).at, 30 * S);
    await page.keyboard.press("ArrowDown");
    near((await p.deck()).at, 52 * S, 2);
    await page.keyboard.press("ArrowUp");
    assert.equal((await p.deck()).at, 30 * S);
    await p.click("whole");
    for (let i = 0; i < 6; i++) await page.keyboard.press("+");
    await page.keyboard.press("0");
    await page.keyboard.press("Shift+ArrowRight");
    assert.equal((await p.deck()).at, 31 * S);
    await p.end();
  },

  async "mosso un cursore da tastiera, lo Spazio fa partire l'ascolto"() {
    const p = await open();
    await p.ready();
    await p.tap(30 * S);
    await p.page.locator("#editor input[type=range]:visible").first().focus();
    await p.page.keyboard.press("ArrowRight");
    await p.page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/tape.js")).playing());
    await p.end();
  },

  async "finito uno si passa al successivo, ma non se si è cominciato a tagliare"() {
    const p = await open();
    await p.ready();
    await p.k("song:phone:prova/onde.mp3").waitFor();
    assert.equal(await p.k("song:phone:prova/suoneria.mid").count(), 0);
    await p.tap(45 * S);
    await p.does("split", () => p.click("split"));
    await p.seek(89.6 * S);
    await p.page.keyboard.press("Space");
    await p.until(async () => !(await import("/edit/tape.js")).playing());
    assert.equal((await p.deck()).at, 90 * S);
    await p.page.keyboard.press("Control+z");
    await p.page.waitForTimeout(200);
    await p.seek(89.6 * S);
    await Promise.all([p.page.waitForEvent("load"), p.page.keyboard.press("Space")]);
    await p.ready();
    const known = () => p.page.evaluate(() => Object.values(sessionStorage).join());
    assert.match(await known(), /"name":"onde\.mp3"/);
    // quello di prima si è chiuso davvero, non è rimasto ad aspettare una ricarica
    assert.equal(p.phone.closed.length, 1);
    assert.ok(!p.phone.closed[0].leaving);
    await p.end();
  },

  async "ricaricando si ritrova lo stesso audio, coi passi da annullare, anche mentre va"() {
    const p = await open();
    const { page, phone } = p;
    await p.ready();
    await p.tap(45 * S);
    await p.does("split", () => p.click("split"));
    const id = phone.id;
    const again = async () => {
      await page.reload();
      await p.ready();
      await p.settled();
      await page.waitForTimeout(300);
      for (const where of ["#ask", "#banner"]) assert.equal(await page.locator(where).isVisible(), false, where);
      assert.equal(await page.locator("[role=alert]").count(), 0);
      assert.equal(phone.id, id);
      assert.equal(phone.project.pieces.length, 2);
      assert.equal((await p.deck()).playing, false);
    };
    await again();
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/tape.js")).deck.at > 200_000);
    await again();
    // e di nuovo si ascolta, e si annulla
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/tape.js")).deck.at > 200_000);
    await p.click("undo");
    await page.locator('[data-k="redo"]:not([disabled])').waitFor();
    assert.equal(phone.project.pieces.length, 1);
    assert.ok(!/faro|phone:/.test(await page.evaluate(() => JSON.stringify(history.state) + location.href)));
    await p.end();
  },

  async "la rete cade mentre si ascolta e si taglia: torna e il passo arriva una volta"() {
    const p = await open({ change: three });
    const { page, phone } = p;
    await p.ready();
    await p.tap(10 * S);
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/tape.js")).deck.at > 10_200_000);
    const [a, b] = [await p.spot(30 * S), await p.spot(24 * S)];
    await page.mouse.move(...a);
    await page.mouse.down();
    await page.mouse.move(...b, { steps: 4 });
    await page.waitForTimeout(80);
    phone.cut(true);
    await page.mouse.move(b[0] - 20, b[1], { steps: 4 });
    await page.mouse.up();
    await page.locator(".banner.bad").waitFor();
    assert.equal(phone.past.length, 0);
    assert.equal((await p.deck()).playing, false);
    await p.does("trim", () => { phone.cut(false); return p.click("retry", { timeout: 1000 }).catch(() => {}); });
    await page.locator(".banner").waitFor({ state: "hidden" });
    assert.equal(phone.past.length, 1);
    // fatto, ma la risposta si è persa: non si rifà
    phone.lose = true;
    await p.seek(5 * S);
    await p.click("split");
    await page.waitForTimeout(1200);
    await p.settled();
    assert.equal(phone.past.length, 2);
    await page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/tape.js")).deck.at > 5_200_000);
    await p.end();
  },

  async "una notizia arrivata prima della risposta non si perde"() {
    const p = await open();
    await p.ready();
    p.phone.reading = 0;
    p.phone.ahead = () => { p.phone.reading = null; p.phone.ahead = null; };
    await p.seek(20 * S);
    await p.click("split");
    await p.until(async () => { const { edit } = await import("/edit/shell.js"); return edit.state.project.pieces.length === 2 && edit.state.reading == null; });
    await p.end();
  },

  async "si salva come un file nuovo, nel formato che si vuole"() {
    const p = await open();
    const { page, phone } = p;
    const T = phone.edit;
    await p.ready();
    assert.equal(await p.k("save-as").count(), 0);
    await page.keyboard.press("Control+s");
    const box = page.locator("#ask");
    await box.getByText(T.chapters_kept).waitFor();
    assert.equal(await box.locator("input.txt").inputValue(), "Intervista al faro tagliato");
    await p.click("format:WAV");
    await box.getByText(T.wav_plain).waitFor();
    await p.click("format:MP3");
    await box.getByText(T.chapters_elsewhere).waitFor();
    await p.answer();
    await page.locator("#toast").getByText(T.photo_saved).waitFor();
    assert.deepEqual([phone.saves[0].format, phone.saves[0].name ?? null], ["MP3", null]);
    await p.click("save");
    await box.locator("input.txt").fill("mare");
    await p.answer();
    await page.locator("#toast").getByText(T.photo_saved).waitFor();
    while (phone.saves.length < 2) await page.waitForTimeout(20);
    assert.deepEqual([phone.saves[1].format, phone.saves[1].name], ["MP3", "mare"]);
    await p.end();
  },

  async "chi non ha il comando guarda, e riprendere o ricominciare si sceglie"() {
    const p = await open({ change: (x) => { x.unfinished = "bozza"; } });
    const T = p.phone.edit;
    await p.page.locator("#ask").getByText(T.unfinished_text).waitFor();
    await p.page.locator("#ask button", { hasText: T.discard }).click();
    await p.ready();
    p.phone.held = { by: "phone" };
    p.phone.news({ taken: "phone" });
    await p.page.locator("#banner").getByText(T.edit_phone_has).waitFor();
    assert.equal(await p.k("split").isDisabled(), true);
    await p.page.keyboard.press("s");
    await p.page.waitForTimeout(150);
    assert.equal(p.phone.orders.length, 0);
    await p.end();
  },

  async "due ore e mille pezzi si muovono senza scatti"() {
    const p = await open({ change: (phone) => phone.fresh((x) => {
      x.files.f1.length = 7200 * S;
      x.project.pieces = Array.from({ length: 1000 }, (_, i) => ({ ...x.project.pieces[0], id: `p${i}`, start: i * 7.2 * S, end: (i + 1) * 7.2 * S, total: 7200 * S }));
      x.chapters = Array.from({ length: 60 }, (_, i) => ({ at: i * 120 * S, title: `Capitolo ${i + 1}` }));
    }) });
    await p.ready();
    await p.page.waitForTimeout(500);
    const slow = await p.page.evaluate(async () => {
      const wave = document.querySelector('[data-k=wave]');
      const all = [];
      for (let i = 0, was = performance.now(); i < 40; i++) {
        wave.dispatchEvent(new WheelEvent('wheel', { deltaY: i < 20 ? -120 : 120, ctrlKey: i < 20, clientX: 500, clientY: 400, cancelable: true }));
        await new Promise(requestAnimationFrame);
        const now = performance.now();
        all.push(now - was);
        was = now;
      }
      return all.sort((a, b) => a - b)[35];
    });
    console.log(`      un quadro con 1000 pezzi: ${slow.toFixed(1)} ms (36° su 40)`);
    assert.ok(slow < 60, `${slow}`);
    await p.seek(5000 * S);
    await p.page.keyboard.press("Space");
    await p.until(async () => (await import("/edit/tape.js")).deck.at > 5000_200_000);
    await p.end();
  },

  async "da 1024 in su e stretta ci sta tutto, e ogni comando ha un nome"() {
    for (const [width, height] of [[1024, 700], [1280, 720], [390, 800]]) {
      const p = await open({ change: three, width, height });
      await p.ready();
      for (const step of ["niente", "pezzo", "tratto"]) {
        if (step === "pezzo") { await p.k("wave").scrollIntoViewIfNeeded(); await p.tap(10 * S); }
        if (step === "tratto") await p.drag(5 * S, 20 * S);
        await p.page.waitForTimeout(100);
        const bad = await p.page.evaluate(() => {
          const named = (x) => x.getAttribute("aria-label") || x.textContent.trim() || x.labels?.[0]?.textContent;
          const out = [...document.querySelectorAll("button, input, canvas")].filter((x) => x.checkVisibility() && !named(x)).map((x) => x.outerHTML.slice(0, 120));
          const wide = [document.documentElement, ...document.querySelectorAll(".taping, .tapes, .inspector, .pan, .cuts, .deck")].filter((x) => x.scrollWidth > x.clientWidth + 1).map((x) => `largo: ${x.className} ${x.scrollWidth}>${x.clientWidth}`);
          return [...out, ...wide];
        });
        assert.deepEqual(bad, [], `${width} ${step}: ${bad}`);
      }
      const wave = await p.k("wave").boundingBox();
      assert.ok(wave.width >= Math.min(width, 600) * 0.85 && wave.height >= 120, JSON.stringify(wave));
      if (process.env.SHOTS) await p.page.screenshot({ path: `${process.env.SHOTS}/finto-${width}.png` });
      await p.end();
    }
  },

  async "dalla pagina dei file: «Modifica l'audio», i lavori a metà, e «Nuovo» con più file"() {
    const p = await open({ files: true });
    const { page, phone } = p;
    const T = phone.web;
    const ask = page.locator("#ask");
    const sounds = async () => {
      await page.locator('[data-spot="tool:audio"]').click();
      await ask.getByRole("heading", { name: T.sound_editor }).waitFor();
    };
    await page.locator('[data-spot="tool:audio"]').waitFor();
    const fits = await page.evaluate(async () => (await import("/base.js")).tools.filter((x) => x.edits === "audio").map((x) => [x.label, ...["a.mp3", "b.mid", "c.pdf"].map((name) => x.fits({ name, kind: name === "c.pdf" ? "documents" : "audio" }))]));
    assert.deepEqual(fits, [[T.edit_audio, true, false, false]]);
    await sounds();
    await ask.getByText(T.sound_works_empty).waitFor();
    await ask.locator(".end button").click();
    // uno si riprende, l'altro si butta
    phone.works = [{ draft: "bozza", title: "Intervista al faro", changed: 1e12 }, { draft: "vecchia", title: "Prova", changed: 9e11 }];
    await sounds();
    await ask.getByRole("button", { name: `${T.delete}: Prova` }).click();
    await ask.getByText(T.sound_delete_text.replace("%1$s", "Prova")).waitFor();
    await ask.locator(".end button").last().click();
    await ask.getByRole("heading", { name: T.sound_editor }).waitFor();
    assert.deepEqual(phone.works.map((x) => x.draft), ["bozza"]);
    await page.waitForTimeout(100);
    await ask.locator(".choices .line").first().click();
    await p.ready();
    assert.deepEqual(phone.opened.at(-1).draft, "bozza");
    await p.click("close");
    await page.locator('[data-spot="tool:audio"]').waitFor();
    // due file dal telefono: il primo si apre, l'altro gli va dietro
    await sounds();
    await ask.getByRole("button", { name: T.sound_from_phone }).click();
    await ask.locator(".choices button", { hasText: T.phone }).click();
    await ask.locator(".choices button", { hasText: "Prova" }).click();
    for (const name of ["onde.mp3", "vento.wav"]) await ask.locator(".choices button", { hasText: name }).click();
    await p.does("add", p.answer);
    await p.ready();
    assert.equal(phone.opened.at(-1).at, "phone:prova/onde.mp3");
    assert.deepEqual(phone.orders.filter((o) => o.do === "add").map((o) => o.files), [["phone:prova/vento.wav"]]);
    // e ricaricando non si aggiunge due volte
    await page.reload();
    await p.ready();
    await page.waitForTimeout(300);
    assert.equal(phone.orders.filter((o) => o.do === "add").length, 1);
    await p.end();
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
  const none = new SoundPhone().commands.map((c) => c.do).filter((c) => !given.has(c));
  if (none.length) failed++;
  console.log(none.length ? `NO    comandi senza un posto nella pagina: ${none}` : "ok    nessun comando resta senza un posto");
}
await browser.close();
process.exit(failed ? 1 : 0);
