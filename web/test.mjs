// Prove dell'editor costruito, nel Chrome del PC con un'app finta al posto di TextPage.kt: npm test (dopo npm run build).
//   npm test -- --speed [nome]   misura invece la scrittura nei testi lunghi, col processore rallentato di 4 volte
import { chromium } from "playwright-core";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const assets = fileURLToPath(new URL("../src/main/assets/editor/", import.meta.url));
const TYPES = { html: "text/html", js: "text/javascript", css: "text/css" };
const LIGHT = { dark: false, sheet: "#f3f7f9", panel: "#e9f0f3", text: "#10242e", muted: "#4a606b", accent: "#0b6b88", "on-accent": "#ffffff", line: "#d6e1e6", tint: "#d0edf7" };
const WORDS = { lang: "it", label: "Testo", empty: "Scrivi qui…", phrases: { Find: "Cerca", "replace all": "Tutti", "replace all matches": "Sostituisci tutti", "replaced $ matches": "Sostituiti: $" } };
const browser = await chromium.launch({ channel: "chrome" });

async function open(start, colors = LIGHT) {
  const page = await browser.newPage({ viewport: { width: 412, height: 700 }, hasTouch: true });
  page.on("pageerror", (e) => { throw e; });
  await page.route("**/*", (route) => {
    const name = new URL(route.request().url()).pathname.slice(1);
    if (!/^[\w.]+$/.test(name)) return route.fulfill({ status: 404 });
    return route.fulfill({ contentType: TYPES[name.split(".").pop()], body: readFileSync(assets + name) });
  });
  await page.addInitScript(([s, c, w]) => {
    window.seen = { texts: [], states: [] };
    window.said = w;
    window.host = { start: () => JSON.stringify(s), colors: () => JSON.stringify(c), words: () => JSON.stringify(window.said),
      text: (...x) => window.seen.texts.push(x), state: (x) => window.seen.states.push(JSON.parse(x)) };
  }, [{ from: 0, to: 0, top: 0, mode: "live", name: "a.md", markdown: true, formats: true, wrap: true, focus: true, images: [], ...start }, colors, WORDS]);
  await page.goto("https://editor.test/index.html");
  await page.locator(".cm-content").waitFor();
  return { page, run: (name, ...x) => page.evaluate(([n, a]) => window.editor[n](...a), [name, x]),
    async text() { await page.evaluate(() => window.editor.send()); return page.evaluate(() => window.seen.texts.at(-1)[0]); },
    last: () => page.evaluate(() => window.seen.states.at(-1)) };
}

const tests = {
  async "dal vivo: i segni si vedono solo sulla riga del cursore, l'HTML resta testo"() {
    const text = "Inizio\n\n# Titolo\n\n**forte** <img src=x onerror=alert(1)>\n\n- [ ] latte\n";
    const e = await open({ text });
    assert.equal(await e.page.locator(".cm-cd-h1").innerText(), "Titolo");
    assert.equal(await e.page.locator("img[src=x]").count(), 0);
    await e.page.locator(".cm-cd-check").click();
    assert.equal(await e.text(), text.replace("[ ]", "[x]"));
    assert.equal((await e.last()).undo, true);
    await e.page.close();
  },
  async "A capo continua l'elenco, i pulsanti si accendono"() {
    const e = await open({ text: "- uno", from: 5, to: 5 });
    await e.page.keyboard.press("Enter");
    await e.page.keyboard.type("due");
    assert.equal(await e.text(), "- uno\n- due");
    await e.run("format", "bold");
    assert.equal(await e.text(), "- uno\n- **due**");
    assert.deepEqual((await e.last()).formats.sort(), ["bold", "bullet"]);
    await e.page.close();
  },
  async "i pulsanti di riga lasciano il cursore dopo il segno, anche in testa alla riga"() {
    for (const [kind, sign] of [["task", "- [ ] "], ["number", "1. "], ["bullet", "- "], ["quote", "> "], ["h1", "# "]]) {
      const e = await open({ text: "" });
      await e.run("format", kind);
      await e.page.keyboard.type("Ciao");
      assert.equal(await e.text(), `${sign}Ciao`);
      await e.page.close();
      const full = await open({ text: "latte", from: 0, to: 0 });
      await full.run("format", kind);
      await full.page.keyboard.type("X");
      assert.equal(await full.text(), `${sign}Xlatte`);
      // tolto e rimesso, il cursore resta dov'era nel testo
      await full.run("format", kind);
      await full.page.keyboard.type("Y");
      assert.equal(await full.text(), "XYlatte");
      await full.page.close();
    }
    // da un segno all'altro
    const e = await open({ text: "- ", from: 2, to: 2 });
    await e.run("format", "task");
    await e.page.keyboard.type("Ciao");
    assert.equal(await e.text(), "- [ ] Ciao");
    await e.page.close();
  },
  async "grassetto su una parola: il cursore resta dov'era e la parola non si perde"() {
    const e = await open({ text: "uno ciao", from: 8, to: 8 });
    await e.run("format", "bold");
    await e.page.keyboard.type("X");
    assert.equal(await e.text(), "uno **ciaoX**");
    await e.run("format", "bold");
    await e.page.keyboard.type("Y");
    assert.equal(await e.text(), "uno ciaoXY");
    await e.page.close();
    // una scelta fatta apposta resta scelta
    const chosen = await open({ text: "uno ciao", from: 4, to: 8 });
    await chosen.run("format", "italic");
    await chosen.page.keyboard.type("X");
    assert.equal(await chosen.text(), "uno *X*");
    await chosen.page.close();
  },
  async "A capo in fondo a uno stile non ne spezza i segni"() {
    const e = await open({ text: "- ciao", from: 6, to: 6 });
    await e.run("format", "bold");
    await e.run("format", "italic");
    await e.page.keyboard.type("X");
    await e.page.keyboard.press("Enter");
    await e.page.keyboard.type("due");
    assert.equal(await e.text(), "- ***ciaoX***\n- due");
    await e.page.close();
    const half = await open({ text: "un **testo forte** qui", from: 10, to: 10 });
    await half.page.keyboard.press("Enter");
    assert.equal(await half.text(), "un **testo \nforte** qui".replace("testo \n", "testo\n "));
    await half.page.close();
  },
  async "un elenco numerato continua quello sopra"() {
    const e = await open({ text: "1. uno\n2. due\n", from: 14, to: 14 });
    await e.run("format", "number");
    await e.page.keyboard.type("tre");
    assert.equal(await e.text(), "1. uno\n2. due\n3. tre");
    await e.page.close();
  },
  async "dal vivo al codice e ritorno: stesso testo, cursore, storia e punto"() {
    const text = Array.from({ length: 400 }, (_, i) => `Riga **${i}** di prova`).join("\n\n");
    const at = text.indexOf("Riga **200**");
    const e = await open({ text, from: at, to: at, top: at });
    await e.page.keyboard.type("X");
    await e.run("mode", "code");
    assert.ok(await e.page.locator(".cm-lineNumbers").isVisible());
    assert.ok(await e.page.locator(".cm-activeLine", { hasText: "XRiga **200**" }).isVisible());
    await e.page.keyboard.type("Y");
    await e.run("mode", "live");
    assert.equal(await e.page.locator(".cm-lineNumbers").count(), 0);
    assert.equal(await e.text(), `${text.slice(0, at)}XY${text.slice(at)}`);
    await e.run("undo");
    await e.run("undo");
    assert.equal(await e.text(), text);
    assert.equal((await e.last()).redo, true);
    await e.page.close();
  },
  async "codice: colori, rientro, spazi in fondo mai toccati, cerca"() {
    const text = "function a() {  \n    return 1;   \n}\n\t \n";
    const e = await open({ text, name: "a.js", mode: "code", markdown: false, from: 14, to: 14 });
    assert.ok(await e.page.locator(".tk-k", { hasText: "function" }).count());
    await e.page.keyboard.press("Enter");
    assert.equal(await e.text(), "function a() {\n      \n    return 1;   \n}\n\t \n");
    await e.run("undo");
    await e.run("insert", "\"");
    assert.equal(await e.text(), `${text.slice(0, 14)}"${text.slice(14)}`);
    await e.run("undo");
    await e.run("search");
    assert.ok(await e.page.locator("[main-field]").evaluate((field) => field === document.activeElement));
    await e.page.locator("[main-field]").fill("return");
    await e.page.locator("[name=replace]").first().fill("throw");
    await e.page.locator("button[name=replaceAll]").click();
    assert.equal(await e.text(), text.replace("return", "throw"));
    assert.equal((await e.last()).search, true);
    await e.page.close();
  },
  async "le frasi sono quelle dell'app, e cambiano senza perdere testo e storia"() {
    const e = await open({ text: "" });
    assert.equal(await e.page.locator(".cm-placeholder").innerText(), "Scrivi qui…");
    await e.page.keyboard.type("- [ ] uno");
    await e.run("mode", "code");
    await e.run("search");
    assert.equal(await e.page.locator("[main-field]").getAttribute("placeholder"), "Cerca");
    assert.equal(await e.page.locator("button[name=replaceAll]").innerText(), "Tutti");
    assert.equal(await e.page.locator("button[name=replaceAll]").getAttribute("aria-label"), "Sostituisci tutti");
    await e.page.evaluate(() => { window.said = { lang: "de", label: "Text", empty: "Hier schreiben…", phrases: { Find: "Suchen", "replace all matches": "Alle ersetzen", "Da fare": "Zu erledigen" } }; });
    await e.run("words");
    await e.run("search");
    assert.equal(await e.page.locator("[main-field]").getAttribute("placeholder"), "Suchen");
    assert.equal(await e.page.locator("button[name=replaceAll]").getAttribute("aria-label"), "Alle ersetzen");
    assert.equal(await e.page.locator(".cm-content").getAttribute("aria-label"), "Text");
    assert.equal(await e.page.locator("html").getAttribute("lang"), "de");
    await e.run("mode", "live");
    await e.run("insert", "\n");
    assert.equal(await e.page.locator(".cm-cd-check").getAttribute("aria-label"), "Zu erledigen");
    assert.equal(await e.text(), "- [ ] uno\n");
    assert.equal((await e.last()).undo, true);
    await e.page.close();
  },
  async "ogni linguaggio si carica"() {
    const names = [...readFileSync(new URL("src/languages.ts", import.meta.url), "utf8").matchAll(/^ {2}\["([^"]+)"/gm)].flatMap((m) => m[1].split(" "));
    assert.ok(names.length > 80);
    // uno per linguaggio, a gruppi
    const firsts = [...readFileSync(new URL("src/languages.ts", import.meta.url), "utf8").matchAll(/^ {2}\["([^" ]+)/gm)].map((m) => m[1]);
    for (let i = 0; i < firsts.length; i += 8) await Promise.all(firsts.slice(i, i + 8).map(async (x) => {
      const e = await open({ text: "# a = \"b\" // 1\n; if (x) {\n<a b='c'>\n+aggiunta\n\\sezione{a}", name: `a.${x}`, mode: "code", markdown: false });
      assert.ok(await e.page.locator("[class*=tk-]").count(), x);
      await e.page.close();
    }));
  },
};

async function speed() {
  const line = "Una riga con **grassetto**, *corsivo* e un [collegamento](https://esempio.it) di prova.\n";
  const code = "    if (value.length > 10) { call(\"testo\", 42); } // commento\n";
  const make = (unit, size) => unit.repeat(Math.ceil(size / unit.length)).slice(0, size);
  const cases = [
    ...[20, 50, 100, 200, 400].map((k) => [`live ${k} KB`, { mode: "live", text: make(`${line}\n- [ ] voce\n\n`, k * 1024) }]),
    ["code .md 1 MB", { mode: "code", formats: false, text: make(`${line}\n## Titolo\n\n- voce\n\n`, 1 << 20) }],
    ["code .js 1 MB", { mode: "code", name: "a.js", markdown: false, text: make(code, 1 << 20) }],
    ["plain 1 MB", { mode: "plain", name: "a.txt", markdown: false, text: make(line, 1 << 20) }],
    ["code .json 1 MB, una riga", { mode: "code", name: "a.json", markdown: false, text: `[${"{\"a\":1,\"b\":\"testo\"},".repeat(52000)}0]`.slice(0, 1 << 20) }],
    ["plain 1 MB, una riga", { mode: "plain", name: "a.txt", markdown: false, text: make(line.trim(), 1 << 20) }],
  ];
  const wanted = process.argv[process.argv.indexOf("--speed") + 1] ?? "";
  for (const [name, start] of cases.filter(([x]) => x.includes(wanted))) {
    const middle = start.text.indexOf(" ", start.text.length / 2);
    const e = await open({ ...start, from: middle, to: middle, top: middle });
    const cdp = await e.page.context().newCDPSession(e.page);
    await cdp.send("Emulation.setCPUThrottlingRate", { rate: 4 });
    const times = await e.page.evaluate(async () => {
      const out = [], frame = () => new Promise((r) => requestAnimationFrame(() => setTimeout(r)));
      for (let i = 0; i < 12; i++) {
        await frame();
        const t = performance.now();
        window.editor.insert("a");
        document.querySelector(".cm-content").getBoundingClientRect();
        out.push(performance.now() - t);
        await frame();
      }
      const t = performance.now();
      window.editor.send();
      return { keys: out.slice(2).sort((a, b) => a - b), send: performance.now() - t };
    });
    console.log(`${name.padEnd(28)} tasto ${times.keys[5].toFixed(0)} ms (max ${times.keys.at(-1).toFixed(0)}), invio del testo ${times.send.toFixed(0)} ms`);
    await e.page.close();
  }
}

let failed = 0;
if (process.argv.includes("--speed")) await speed();
else await Promise.all(Object.entries(tests).map(async ([name, run]) => {
  try { await run(); console.log(`ok   ${name}`); } catch (e) { failed++; console.log(`NO   ${name}\n${e.stack}`); }
}));
await browser.close();
if (!process.argv.includes("--speed")) console.log(`${Object.keys(tests).length - failed} su ${Object.keys(tests).length}`);
process.exitCode = failed ? 1 : 0;
