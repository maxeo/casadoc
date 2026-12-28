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

async function open(start, colors = LIGHT, userAgent) {
  const page = await browser.newPage({ viewport: { width: 412, height: 700 }, hasTouch: true, userAgent });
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
    // in fondo a quello che si è scritto, lo stesso tasto ne esce
    await e.run("format", "bold");
    await e.page.keyboard.type("Y");
    assert.equal(await e.text(), "uno **ciaoX**Y");
    await e.page.close();
    // una scelta fatta apposta resta scelta
    const chosen = await open({ text: "uno ciao", from: 4, to: 8 });
    await chosen.run("format", "italic");
    await chosen.page.keyboard.type("X");
    assert.equal(await chosen.text(), "uno *X*");
    await chosen.page.close();
  },
  async "il secondo tocco su uno stile smette di scriverci, con gli spazi fuori"() {
    for (const [command, sign] of [["bold", "**"], ["italic", "*"], ["underline", "++"], ["strike", "~~"], ["highlight", "=="]]) {
      for (const [word, then, result] of [["forte", " piano", `${sign}forte${sign} piano`], ["mare ", "blu", `${sign}mare${sign} blu`]]) {
        const e = await open({ text: "" });
        await e.run("format", command);
        await e.page.keyboard.type(word);
        assert.ok((await e.last()).formats.includes(command) || word.endsWith(" "));
        await e.run("format", command);
        assert.ok(!(await e.last()).formats.includes(command), `${command} resta acceso`);
        await e.page.keyboard.type(then);
        assert.equal(await e.text(), result);
        assert.equal(await e.page.locator(".cm-line").innerText(), `${word.trim()}${word.endsWith(" ") ? " " : ""}${then}`);
        await e.page.close();
      }
    }
  },
  async "subito dopo uno stile il tasto ci rientra; aperto e mai scritto si toglie"() {
    const e = await open({ text: "" });
    await e.run("format", "bold");
    await e.page.keyboard.type("ab");
    await e.run("format", "bold");
    await e.run("format", "bold");
    await e.page.keyboard.type("c");
    assert.equal(await e.text(), "**abc**");
    await e.page.close();
    for (const typed of ["", " "]) {
      const empty = await open({ text: "" });
      await empty.run("format", "bold");
      if (typed) await empty.page.keyboard.type(typed);
      await empty.run("format", "bold");
      await empty.page.keyboard.type("x");
      assert.equal(await empty.text(), `${typed}x`);
      await empty.page.close();
    }
    // una parola già scritta: si mette e si toglie, anche col cursore in fondo o in mezzo
    for (const at of [6, 8]) {
      const word = await open({ text: "uno ciao", from: at, to: at });
      await word.run("format", "bold");
      assert.equal(await word.text(), "uno **ciao**");
      await word.run("format", "bold");
      assert.equal(await word.text(), "uno ciao");
      await word.page.close();
    }
    const inside = await open({ text: "uno **ciao** due", from: 8, to: 8 });
    await inside.run("format", "bold");
    assert.equal(await inside.text(), "uno ciao due");
    await inside.page.close();
  },
  async "grassetto e corsivo insieme si lasciano senza asterischi in più"() {
    for (const [first, second] of [["bold", "italic"], ["italic", "bold"]]) {
      // tolto il grassetto, che è fuori, si esce da tutti e due; tolto il corsivo il grassetto continua
      for (const [off, left, results] of [["bold", [], ["***forte*** piano", "***mare*** blu"]], ["italic", ["bold"], ["***forte* piano**", "***mare* blu**"]]]) {
        for (const [i, [word, then]] of [["forte", " piano"], ["mare ", "blu"]].entries()) {
          const e = await open({ text: "" });
          await e.run("format", first);
          await e.run("format", second);
          await e.page.keyboard.type(word);
          await e.run("format", off);
          if (!word.endsWith(" ")) assert.deepEqual((await e.last()).formats, left);
          await e.page.keyboard.type(then);
          assert.equal(await e.text(), results[i]);
          assert.equal(await e.page.locator(".cm-line").innerText().then((x) => x.includes("*") && !left.length), false);
          await e.page.close();
        }
      }
    }
    // scritto già così, e il cursore altrove: nessun segno in vista
    const shown = await open({ text: "***tre*** e\n", from: 12, to: 12 });
    assert.equal(await shown.page.locator(".cm-line").first().innerText(), "tre e");
    assert.equal(await shown.page.locator(".cm-cd-strong .cm-cd-em, .cm-cd-em .cm-cd-strong").innerText(), "tre");
    await shown.page.close();
    // uno dentro l'altro: chiuso quello dentro, si continua in quello fuori
    const e = await open({ text: "" });
    await e.run("format", "bold");
    await e.page.keyboard.type("a ");
    await e.run("format", "underline");
    await e.page.keyboard.type("b");
    await e.run("format", "underline");
    await e.page.keyboard.type(" c");
    await e.run("format", "bold");
    await e.page.keyboard.type(" d");
    assert.equal(await e.text(), "**a ++b++ c** d");
    await e.page.close();
  },
  async "un pulsante mentre la tastiera compone conferma prima la parola"() {
    // detto Android, CodeMirror scrive con EditContext come nella WebView
    const e = await open({ text: "" }, LIGHT, "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/133.0.0.0 Mobile Safari/537.36");
    assert.ok(await e.page.evaluate(() => !!document.querySelector(".cm-content").editContext));
    await e.run("format", "bold");
    // la composizione di una tastiera vera, fatta dal protocollo di Chrome
    const cdp = await e.page.context().newCDPSession(e.page);
    await cdp.send("Input.imeSetComposition", { text: "forte", selectionStart: 5, selectionEnd: 5 });
    await e.page.evaluate(() => {
      window.ended = false;
      document.querySelector(".cm-content").editContext.addEventListener("compositionend", () => { window.ended = true; });
    });
    await e.run("format", "bold");
    assert.equal(await e.page.evaluate(() => window.ended), true);
    await e.page.keyboard.type(" piano");
    assert.equal(await e.text(), "**forte** piano");
    await e.page.close();
  },
  async "uscendo da un elenco il testo è un paragrafo a sé, e Annulla torna indietro in un colpo"() {
    for (const [text, before, result] of [
      ["- uno\n- due", "- uno\n- due\n- ", "- uno\n- due\n\nforte"],
      ["1. uno", "1. uno\n2. ", "1. uno\n\nforte"],
      ["- [x] uno", "- [x] uno\n- [ ] ", "- [x] uno\n\nforte"],
      ["- a\n  - b", "- a\n  - b\n  - ", "- a\n  - b\n\nforte"],
      ["> - a", "> - a\n> - ", "> - a\n>\n> forte"],
      [">> 1. a", ">> 1. a\n>> 2. ", ">> 1. a\n>>\n>> forte"],
    ]) {
      const e = await open({ text, from: text.length, to: text.length });
      await e.page.keyboard.press("Enter");
      await e.page.keyboard.press("Enter");
      await e.run("undo");
      assert.equal(await e.text(), before);
      await e.run("redo");
      await e.page.keyboard.type("forte");
      assert.equal(await e.text(), result);
      await e.page.close();
    }
    // a metà nota, con la riga vuota già lì, e senza niente sopra: niente righe doppie
    for (const [text, at, result] of [
      ["- a\n- \n- b", 6, "- a\n\nx\n- b"],
      ["- a\n\n- \n\nfine", 7, "- a\n\nx\n\nfine"],
      ["> - a\n>\n> - ", 12, "> - a\n>\n> x"],
      ["- ", 2, "x"],
      ["# Titolo\n- ", 11, "# Titolo\nx"],
    ]) {
      const e = await open({ text, from: at, to: at });
      await e.page.keyboard.press("Enter");
      await e.page.keyboard.type("x");
      assert.equal(await e.text(), result);
      await e.page.close();
    }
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
