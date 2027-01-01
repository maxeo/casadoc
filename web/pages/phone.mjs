// Un telefono finto per provare le pagine degli editor: dà i file dell'app, i suoi testi e i suoi comandi, letti dai sorgenti, e fa il minimo perché la pagina
// abbia qualcosa da mostrare. Rifiuta quello che rifiuterebbe l'app: un comando sbagliato finisce in `wrong`.
import { createServer } from "node:http";
import { deflateSync, crc32 } from "node:zlib";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { randomUUID } from "node:crypto";
import { LOOK, lengthOf, videoCommands, VIDEO_FITS, FILES, montage, make, total, formats } from "./montage.mjs";

const root = fileURLToPath(new URL("../../src/main/", import.meta.url));
const code = (path) => readFileSync(`${root}java/net/maxeo/casadoc/${path}`, "utf8");

// ---------------------------------------------------------------- dai sorgenti

/** Le parole di una pagina, nella lingua della cartella [values], meno l'elenco [not]. */
export function words(path, values = "values-it", not = null) {
  const all = {};
  for (const f of readdirSync(`${root}res/${values}`)) for (const [, k, v] of readFileSync(`${root}res/${values}/${f}`, "utf8").matchAll(/<string name="(\w+)"[^>]*>([\s\S]*?)<\/string>/g))
    all[k] = v.replace(/\\(['"])/g, "$1").replaceAll("\\n", "\n").replaceAll("&lt;", "<").replaceAll("&amp;", "&");
  return Object.fromEntries([...code(path).replace(not ?? "", "").matchAll(/"(\w+)" to R\.string\.(\w+)/g)].map(([, k, id]) => {
    if (!(id in all)) throw new Error(`testo che non c'è: ${id}`);
    return [k, path.includes("edit") ? all[id].replaceAll("%%", "%") : all[id]];
  }));
}

const entries = (path, name) => new RegExp(`enum class ${name}\\b[^{]*\\{([^}]*)`).exec(code(path))[1].split(";")[0].replace(/\([^)]*\)/g, "").split(",").map((x) => x.trim()).filter((x) => /^[A-Z_]+$/.test(x));
const CHOICES = { blend: entries("photoedit/PhotoProject.kt", "Blend").slice(0, 10), joining: entries("photoedit/Selections.kt", "Joining"), brush: entries("photoedit/Brushes.kt", "Brush").filter((x) => x !== "PATCH" && x !== "PAINT") };

/** I comandi della foto come li dà `commands`. */
export function photoCommands() {
  const text = code("photoedit/PhotoCommands.kt");
  const number = (x) => (x === "PhotoProject.LONGEST" ? 30000 : x === "Tags.OFFERED" ? 7 : x === "WORDS" ? 5000 : +x.replace(/_|f$/g, ""));
  const fields = {};
  for (const [, id, kind, name, rest] of text.matchAll(/val ([A-Z]+) = Field\.(\w+)\("(\w+)"(.*)/g)) {
    const f = { name, kind, optional: rest.includes(".maybe()") };
    const range = /(-?[\w.]+?)\.\.(-?[\w.]+)/.exec(rest);
    if (range && kind !== "data") Object.assign(f, { from: number(range[1]), to: number(range[2]) });
    if (kind === "line") Object.assign(f, { from: +(/least = (\d+)/.exec(rest)?.[1] ?? 1), to: 20000 });
    if (kind === "text") f.most = rest.includes("PLACE") ? 4000 : +/, (\d+)/.exec(rest)[1];
    if (kind === "ids") f.most = +(/, (\d+)/.exec(rest)?.[1] ?? 2000);
    if (kind === "choice") f.of = CHOICES[name];
    if (kind === "data") Object.assign(f, { kind: name, most: 5000 });
    fields[id] = f;
  }
  const out = [...text.matchAll(/= (?:command|change)\("([\w-]+)"((?:, (?:[A-Z]+(?:\.maybe\(\))?|live = true))*)\)/g)].map(([, name, rest]) => ({
    do: name, live: rest.includes("live = true"),
    fields: rest.split(", ").filter((x) => /^[A-Z]/.test(x)).map((x) => ({ ...fields[x.replace(".maybe()", "")], ...(x.includes(".maybe()") && { optional: true }) })),
  }));
  const allowed = [.../val photo = setOf\(([\s\S]*?)\)/.exec(code("webedit/BrowserCommands.kt"))[1].matchAll(/"([\w-]+)"/g)].map((x) => x[1]);
  const lost = allowed.filter((x) => out.every((c) => c.do !== x));
  if (lost.length || !out.length) throw new Error(`comandi non letti: ${lost}`);
  return out.filter((c) => allowed.includes(c.do));
}

const numbers = (v, n) => Array.isArray(v) && (n == null || v.length === n) && v.every(Number.isFinite);
const FITS = {
  time: (v, f) => Number.isInteger(v) && v >= f.from && v <= f.to,
  flag: (v) => typeof v === "boolean", number: (v, f) => Number.isFinite(v) && v >= f.from && v <= f.to, whole: (v, f) => Number.isInteger(v) && v >= f.from && v <= f.to, text: (v, f) => typeof v === "string" && v.trim() && v.length <= f.most,
  id: (v) => typeof v === "string" && v.length > 0 && v.length <= 200, ids: (v, f) => Array.isArray(v) && v.length > 0 && v.length <= f.most && v.every((x) => typeof x === "string" && x), color: (v) => /^#[0-9a-f]{6}$/i.test(v), choice: (v, f) => f.of.includes(v),
  spot: (v) => numbers(v, 2), line: (v, f) => numbers(v) && v.length % 2 === 0 && v.length / 2 >= f.from && v.length / 2 <= f.to, box: (v) => numbers(v, 4) && v[2] > v[0] && v[3] > v[1], way: (v) => numbers(v, 6) && Math.abs(v[0] * v[4] - v[1] * v[3]) >= 1e-6,
  ...VIDEO_FITS, adjustment: (v) => typeof v?.kind === "string", art: (v) => v?.kind === "figure" || (v?.kind === "words" && v.text.trim() && v.text.length <= 5000),
};

/** I moduli che la pagina [page] usa davvero, uno dall'altro. */
export function modules(page) {
  const all = new Map();
  const read = (f) => {
    if (all.has(f)) return;
    all.set(f, readFileSync(`${root}assets/web-access/edit/${f}`, "utf8"));
    for (const [, next] of all.get(f).matchAll(/(?:from|import)\s*\(?\s*'\.\/([a-z]+\.js)'/g)) read(next);
  };
  read(page);
  return all;
}

// ---------------------------------------------------------------- immagini

const chunk = (name, data) => {
  const body = Buffer.concat([Buffer.from(name), data]);
  const out = Buffer.alloc(8 + body.length);
  out.writeUInt32BE(data.length);
  body.copy(out, 4);
  out.writeUInt32BE(crc32(body), body.length + 4);
  return out;
};
/** Un PNG in grigio: [at] dà il valore di ogni punto. */
function grey(w, h, at) {
  const rows = Buffer.alloc((w + 1) * h);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) rows[y * (w + 1) + x + 1] = at(x / w, y / h);
  const head = Buffer.alloc(13);
  head.writeUInt32BE(w);
  head.writeUInt32BE(h, 4);
  head[8] = 8;
  return Buffer.concat([Buffer.from("89504e470d0a1a0a", "hex"), chunk("IHDR", head), chunk("IDAT", deflateSync(rows)), chunk("IEND", Buffer.alloc(0))]);
}

// ---------------------------------------------------------------- il telefono

const copy = (x) => structuredClone(x);
const every = (all) => all.flatMap((l) => [...every(l.group?.layers ?? []), l]);
const pixels = (w, h) => ({ name: `${randomUUID()}.px`, width: w, height: h });
const STILL = [1, 0, 0, 0, 1, 0];
const then = (m, n) => [n[0] * m[0] + n[1] * m[3], n[0] * m[1] + n[1] * m[4], n[0] * m[2] + n[1] * m[5] + n[2], n[3] * m[0] + n[4] * m[3], n[3] * m[1] + n[4] * m[4], n[3] * m[2] + n[4] * m[5] + n[5]];
const TYPES = { html: "text/html; charset=utf-8", js: "text/javascript; charset=utf-8", css: "text/css; charset=utf-8", svg: "image/svg+xml" };
const RULES = /"Content-Security-Policy" to "([^"]+)"/.exec(code("web/WebSite.kt"))[1];

/** Un messaggio come quelli del canale. */
function message(kind, about, data = Buffer.alloc(0)) {
  const text = Buffer.from(JSON.stringify(about));
  const head = Buffer.alloc(9);
  head[0] = kind;
  head.writeUInt32BE(text.length, 1);
  head.writeUInt32BE(data.length, 5);
  return Buffer.concat([head, text, data]);
}
/** L'istante [at] in pezzi: le riprese sono tutte la stessa immagine, [Phone.shot] se c'è. */
function pieces(phone, at) {
  const p = phone.project;
  let from = 0;
  const base = p.clips.find((c) => at < (from += lengthOf(c))) ?? p.clips.at(-1);
  const shape = (f) => phone.files[f].width / phone.files[f].height;
  const look = (x) => Object.fromEntries(Object.keys(LOOK()).map((k) => [k, x[k]]));
  const colors = { white: "#ffffff", accent: "#0b6b88", ground: "#000000" };
  const layers = [{ id: base.id, over: false, look: base.second ? look(base.second.look ?? base.second) : undefined, first: 0, other: base.second ? 1 : undefined, shape: shape(base.file), otherShape: base.second && shape(base.second.file), clear: false, ...colors },
    ...p.overlays.filter((o) => at >= o.at && at < o.at + lengthOf(o)).map((o) => ({ id: o.id, over: true, look: look(o), other: 1, shape: 16 / 9, otherShape: shape(o.file), clear: false, ...colors }))];
  const titles = p.titles.filter((x) => at >= x.start && at < x.end).map((x) => ({ id: x.id, shot: 2 }));
  const shot = { type: "image/jpeg" };
  return Buffer.concat([message(3, { revision: phone.revision, at, width: 1600, height: 900, fill: false, dark: 0, layers, titles }), message(1, shot, phone.jpeg), message(1, shot, phone.shot ?? phone.jpeg), message(1, shot, phone.word ?? phone.jpeg)]);
}

/** Il telefono acceso, su una porta sua. */
export class Phone {
  width = 4000;
  height = 3000;
  /** Comandi mandati, comandi sbagliati, file che mancano, testi che la pagina ha cercato e non c'erano. */
  sent = new Set();
  orders = [];
  wrong = [];
  texts = new Set();
  /** La foto che si vede, un JPEG: la fa chi prova. */
  jpeg = Buffer.alloc(0);
  held = null;
  unfinished = null;
  cutout = true;
  off = false;
  /** Quanto ci mette a rispondere a un comando, millisecondi; [lose]: il prossimo lo fa ma non risponde. */
  slow = 0;
  lose = false;
  saves = [];
  closed = [];
  /** La pagina se n'è andata, e non si sa se torna. */
  left = false;
  /** Resta cambiata anche senza passi da annullare: è stata ripresa. */
  kept = false;
  looks = [];

  constructor(kind = "photo") {
    this.kind = kind;
    this.commands = kind === "video" ? videoCommands(entries) : photoCommands();
    this.edit = words("webedit/EditTexts.kt", "values-it", kind === "video" ? /val PHOTO = listOf\([\s\S]*?\n\)/ : /val VIDEO = listOf\([\s\S]*?\n\)/);
    this.web = { ...words("web/WebTexts.kt"), scan_how: "…", shut: "…" };
    this.fresh();
  }

  fresh(change) {
    const l = { id: "base", name: "Foto", picture: { pixels: pixels(this.width, this.height), place: STILL } };
    this.project = { version: 1, width: this.width, height: this.height, density: 72, layers: [l] };
    if (this.kind === "video") {
      this.project = montage();
      this.files = copy(FILES);
      this.copied = null;
    }
    this.selected = "base";
    this.past = [];
    this.future = [];
    this.kept = false;
    this.revision = 1;
    this.done = new Map();
    this.live = null;
    change?.(this);
  }

  async start() {
    this.server = createServer((q, r) => this.#answer(q, r).catch((e) => {
      this.wrong.push(`${q.url}: ${e.stack}`);
      r.destroy();
    }));
    this.sockets = new Set();
    this.server.on("connection", (s) => this.sockets.add(s) && s.on("close", () => this.sockets.delete(s)));
    await new Promise((ok) => this.server.listen(0, "127.0.0.1", ok));
    this.port = this.server.address().port;
    return this;
  }
  /** La sessione finisce: resta la modifica, e non i passi da annullare. */
  shut() {
    this.kept ||= this.past.length > 0;
    this.past = [];
    this.future = [];
    this.id = null;
  }
  /** La rete cade, o torna. */
  cut(on) {
    this.off = on;
    if (on) for (const s of this.sockets) s.destroy();
  }
  stop() {
    this.cut(true);
    this.server.close();
  }

  state() {
    if (this.kind === "video") return { id: this.id, kind: "video", title: this.project.name, revision: this.revision, undo: this.past.length > 0, redo: this.future.length > 0, busy: 0, saved: true, document: false, length: total(this.project), project: this.project, files: this.files, ...this.more };
    return { id: this.id, kind: "photo", draft: "bozza", title: "Faro al tramonto", revision: this.revision, undo: this.past.length > 0, redo: this.future.length > 0, busy: 0, changed: this.kept || this.past.length > 0, over: false, selected: this.selected, at: "phone:prova/faro.jpg", cutout: this.cutout, project: this.project, ...this.more };
  }

  /** Un messaggio sul canale. */
  news(what) { this.#write(3, what); }
  #write(kind, about, data = Buffer.alloc(0)) {
    const text = Buffer.from(JSON.stringify(about));
    const head = Buffer.alloc(9);
    head[0] = kind;
    head.writeUInt32BE(text.length, 1);
    head.writeUInt32BE(data.length, 5);
    this.channel?.write(Buffer.concat([head, text, data]));
  }
  #number = 0;
  #picture() {
    if (this.kind === "video") return this.#write(1, { number: ++this.#number, revision: this.revision, still: true, at: Math.min(this.looks.at(-1)?.at ?? 0, total(this.project) - 1), width: 1600, height: 900 }, this.jpeg);
    this.#write(1, { number: ++this.#number, revision: this.revision, still: true, box: [0, 0, this.project.width, this.project.height], width: 1600, height: 1200 }, this.jpeg);
  }

  async #answer(q, r) {
    if (this.off) return r.destroy();
    const url = new URL(q.url, "http://phone");
    const v = Object.fromEntries(url.searchParams);
    const json = (x, status = 200) => r.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store" }).end(JSON.stringify(x));
    const bytes = [];
    for await (const b of q) bytes.push(b);
    const body = Buffer.concat(bytes);
    const path = url.pathname;
    if (!path.startsWith("/api/")) return this.#file(path, r);
    (this.asked ??= []).push(path.replace("/api/edit/", ""));
    const b = body.length && q.headers["content-type"] === "application/json" ? JSON.parse(body) : {};
    if (q.method === "POST" && q.headers["x-casadoc"] !== "segno") return json({}, 403);
    const own = path.replace("/api/edit/", "");
    if ((b.id ?? v.id) && path.startsWith("/api/edit/") && (b.id ?? v.id) !== this.id) return json({ error: "La sessione è finita." }, 410);
    // le strade che un altro editor ha in più, o fa a modo suo
    if (this.also && await this.also(own, { v, b, q, r, json })) return;
    switch (own) {
      case "/api/state": return json({ inside: true, sign: "segno", texts: this.web });
      case "/api/list": return json(this.#list(v.at));
      case "/api/room": return json({});
      case "/api/part": return json(q.method === "POST" ? { id: "pezzo", from: 0 } : { done: true, name: "aggiunta.png" });
      case "/api/upload": return json({});
      case "texts": return json(this.edit);
      case "commands": return json(this.commands);
      case "open":
        if (this.gone) return json({ error: this.gone }, 404);
        if (this.held) return json({ held: this.held });
        // ricaricando si ritrova la stessa; la pagina aperta altrove di nuovo no
        if (this.id && this.left) {
          this.left = false;
          return json(this.state());
        }
        if (this.unfinished && !b.fresh && !b.draft) return json({ unfinished: this.unfinished });
        if (b.fresh) this.fresh();
        this.unfinished = null;
        this.id = randomUUID();
        return json(this.state());
      case "claim": {
        const given = this.give ?? true;
        if (given) this.held = null;
        return setTimeout(() => json({ given }), 100);
      }
      case "answer": this.answered = b.give; return json({});
      case "state": return json(this.state());
      case "stream":
        r.writeHead(200, { "Content-Type": "application/octet-stream" });
        this.channel = r;
        return this.#picture();
      case "view": this.looks.push(b); this.#picture(); return json({});
      case "do": case "step": {
        if (this.slow) await new Promise((ok) => setTimeout(ok, this.slow));
        if (b.once && this.done.has(b.once)) return json(this.state());
        const said = own === "do" ? this.#orders(b) : this.#step(b.way);
        if (said) return json(said, 400);
        if (b.once) this.done.set(b.once, true);
        this.revision++;
        if (this.late) setTimeout(() => this.#picture(), this.late);
        else this.#picture();
        if (this.lose && !b.live) {
          this.lose = false;
          return r.destroy();
        }
        const answer = b.live ? { revision: this.revision } : this.state();
        // mentre la risposta è in viaggio sul telefono cambia ancora qualcosa
        if (this.ahead) {
          this.revision++;
          this.ahead();
          this.news({ revision: this.revision });
          await new Promise((ok) => setTimeout(ok, 150));
        }
        return json(answer);
      }
      case "frame":
        this.frames = (this.frames ?? 0) + 1;
        this.framed = v;
        return this.files[v.file] ? r.writeHead(200, { "Content-Type": "image/jpeg" }).end(this.jpeg) : json({}, 404);
      case "pieces": {
        if (this.slow) await new Promise((ok) => setTimeout(ok, this.slow));
        if (this.closedPieces) return json({}, 404);
        return r.writeHead(200, { "Content-Type": "application/octet-stream" }).end(pieces(this, +v.at));
      }
      case "formats": return json(formats(this.project, v.light === "1"));
      case "watch": {
        this.watched = [...(this.watched ?? []), b.at];
        if (this.refuse) return json({ error: this.refuse }, 409);
        if (this.slow) await new Promise((ok) => setTimeout(ok, this.slow));
        r.writeHead(200, { "Content-Type": this.film.type, "X-From": `${b.at}`, "X-Offset": `${b.at}`, "X-Revision": `${this.revision}` });
        for (let i = 0; i < this.film.bytes.length && !r.destroyed; i += 20_000) {
          r.write(this.film.bytes.subarray(i, i + 20_000));
          await new Promise((ok) => setTimeout(ok, 5));
        }
        return r.end();
      }
      case "reached": (this.reached ??= []).push(b.at); return json({});
      case "picture": case "sample": return r.writeHead(200, { "Content-Type": "image/jpeg" }).end(this.jpeg);
      case "selection": {
        if (!this.project.selection) return json({}, 404);
        const [w, h] = [300, 225];
        return r.writeHead(200, { "Content-Type": "image/png" }).end(grey(w, h, (x, y) => (x > 0.25 && x < 0.6 && y > 0.25 && y < 0.7 ? 255 : 0)));
      }
      case "point": return json({ layer: this.hit ?? "base", color: "#8040c0" });
      case "bars": return json({ bars: [1, 2, 3, 4].map((k) => Array.from({ length: 256 }, (_, i) => Math.round(1000 * Math.exp(-(((i - 60 * k) / 40) ** 2))))) });
      case "save": {
        this.saves.push(b);
        r.writeHead(200, { "Content-Type": "application/x-ndjson" });
        for (let n = 0; n <= 10; n++) {
          if (this.off || r.destroyed) return r.destroy();
          // appeso: il collegamento sembra ancora su, ma non arriva più niente
          if (this.mute) return;
          r.write(`${JSON.stringify({ done: n, total: 10 })}\n`);
          await new Promise((ok) => setTimeout(ok, this.saving ?? 10));
        }
        return r.end(`${JSON.stringify(this.kind === "video" ? { name: "Gita al faro.mp4", at: "phone:prova/Gita al faro.mp4" } : { name: "Faro al tramonto.jpg", at: "phone:prova/Faro al tramonto.jpg" })}\n`);
      }
      case "close":
        this.closed.push(b);
        if (b.leaving) this.left = true;
        else this.shut();
        return json({});
    }
    this.wrong.push(`strada: ${q.method} ${path}`);
    json({}, 404);
  }

  #file(path, r) {
    if (path === "/") return r.writeHead(200, { "Content-Type": TYPES.html }).end("<title>File</title>");
    if (path === "/favicon.ico") return r.writeHead(204).end();
    const name = path.slice(1);
    let data;
    try {
      if (!/^(edit\/)?[a-z]+\.(html|js|css|svg)$/.test(name)) throw 0;
      data = readFileSync(`${root}assets/web-access/${name}`);
    } catch {
      this.wrong.push(`file che manca: ${path}`);
      return r.writeHead(404).end();
    }
    // le parole cercate che non ci sono si segnano
    if (name === "base.js") data = `${data}\n{ let now = my.texts; window.missing = new Set(); Object.defineProperty(my, "texts", { get: () => new Proxy(now, { get: (o, k) => (typeof k === "string" && !(k in o) && window.missing.add(k), o[k]) }), set: (v) => { now = v } }) }\n`;
    r.writeHead(200, { "Content-Type": TYPES[name.split(".").at(-1)], "Content-Security-Policy": RULES, "Cache-Control": "no-store" }).end(data);
  }

  #list(at) {
    const files = ["prova.jpg", "altra.png", "aggiunta.png", "nota.txt", ...(this.kind === "video" ? ["mare.mp4", "onde.mp3", "parole.srt"] : [])].map((name, i) => ({ at: `${at}/${name}`, name, folder: false, kind: i < 3 ? "photos" : ["documents", "videos", "audio", "other"][i - 3], size: 1e6 * (i + 1), modified: 1, picture: false }));
    return at === "phone" ? { items: [{ at: "phone:prova", name: "Prova", folder: true }], trail: [] } : { items: files, trail: [{ at: "phone:prova", name: "Prova" }] };
  }

  // ---------------------------------------------------------------- i comandi

  #orders(b) {
    for (const o of b.orders) {
      const c = this.commands.find((x) => x.do === o.do);
      const no = (field) => {
        this.wrong.push(`comando: ${JSON.stringify(o).slice(0, 300)} (${field ?? ""})`);
        return { command: o.do, field };
      };
      if (!c || c.phone || (b.live && !c.live)) return no();
      for (const k of Object.keys(o)) if (k !== "do" && c.fields.every((f) => f.name !== k)) return no(k);
      for (const f of c.fields) if (f.name in o ? !FITS[f.kind](o[f.name], f) : !f.optional) return no(f.name);
      this.sent.add(o.do);
      this.orders.push({ ...o, live: !!b.live });
      // un gesto riparte ogni volta da com'era
      const from = (this.live ??= copy(this.project));
      const was = this.selected;
      this.project = copy(from);
      this.#make(o);
      if (b.live) continue;
      this.live = null;
      if (JSON.stringify(from) !== JSON.stringify(this.project)) {
        this.past.push([from, was]);
        this.future = [];
      }
    }
  }
  #step(way) {
    if (this.live) {
      if (way === "cancel") this.project = this.live;
      else this.past.push([this.live, this.selected]);
      this.live = null;
      if (way !== "undo") return;
    }
    const [a, b] = way === "undo" ? [this.past, this.future] : [this.future, this.past];
    if ((way === "undo" || way === "redo") && a.length) {
      b.push([this.project, this.selected]);
      [this.project, this.selected] = a.pop();
    }
  }

  #make(o) {
    if (this.make) return this.make(o);
    if (this.kind === "video") return make(this, this.project, o);
    const p = this.project;
    const l = every(p.layers).find((x) => x.id === o.layer);
    const near = (id) => every(p.layers).find((g) => g.group?.layers.some((x) => x.id === id))?.group.layers ?? p.layers;
    const take = (id) => { const n = near(id); return n.splice(n.findIndex((x) => x.id === id), 1)[0]; };
    const add = (x, over) => {
      const n = over ? near(over) : p.layers;
      n.splice(over ? n.findIndex((y) => y.id === over) + 1 : n.length, 0, x);
      this.selected = x.id;
      return x;
    };
    const each = (f) => every(p.layers).filter((x) => o.layers.includes(x.id)).forEach(f);
    const layer = (name, more) => ({ id: randomUUID(), name, ...more });
    const picture = (w = p.width, h = p.height, place = STILL) => ({ pixels: pixels(w, h), place });
    const mask = () => ({ pixels: pixels(p.width, p.height), place: STILL, outside: 0 });
    const fresh = () => { l.picture.pixels = pixels(l.picture.pixels.width, l.picture.pixels.height); };
    const flat = () => layer("Uniti", { picture: picture() });
    switch (o.do) {
      case "select": if (l) this.selected = o.layer; return;
      case "show": return each((x) => { o.on ? delete x.hidden : (x.hidden = true); });
      case "rename": l.name = o.name; return;
      case "tag": return each((x) => { x.tag = o.tag; });
      case "lock": o.on ? (l.locked = true) : delete l.locked; return;
      case "opacity": l.opacity = o.value; return;
      case "blend": l.blend = o.blend; return;
      case "duplicate": return each((x) => add({ ...copy(x), id: randomUUID(), name: `${x.name} copia` }, x.id));
      case "remove": for (const id of o.layers) take(id); if (!every(p.layers).some((x) => x.id === this.selected)) this.selected = p.layers.at(-1)?.id; return;
      case "shift": { const n = near(o.layer); const i = n.indexOf(l); n.splice(i, 1); n.splice(Math.min(n.length, Math.max(0, i + o.by)), 0, l); return; }
      case "clip": o.on ? (l.clipped = true) : delete l.clipped; return;
      case "group": { const all = o.layers.map(take); p.layers.push(layer("Gruppo", { group: { through: true, layers: all } })); this.selected = p.layers.at(-1).id; return; }
      case "ungroup": { const n = near(o.layer); n.splice(n.indexOf(l), 1, ...l.group.layers); this.selected = l.group.layers[0].id; return; }
      case "into": { const x = take(o.layer); every(p.layers).find((g) => g.id === o.group).group.layers.push(x); return; }
      case "out": p.layers.push(take(o.layer)); return;
      case "merge": { o.layers.map(take); add(flat()); return; }
      case "merge-down": { const n = near(o.layer); const i = n.indexOf(l); n.splice(i - 1, 2, flat()); this.selected = n[i - 1].id; return; }
      case "merge-group": { const n = near(o.layer); const i = n.indexOf(l); n.splice(i, 1, flat()); this.selected = n[i].id; return; }
      case "merge-all": p.layers = [flat()]; this.selected = p.layers[0].id; return;
      case "add-empty": add(layer("Livello vuoto", { picture: picture() }), o.over); return;
      case "add-pictures": for (const f of o.files) add(layer(f.split("/").at(-1), { picture: picture(1000, 800, [1, 0, 1500, 0, 1, 1100]) }), o.over); return;
      case "add-art": {
        const a = o.art;
        const [w, h] = a.kind === "words" ? [a.size * 5, a.size * 1.2] : [Math.max(10, Math.abs(a.width)), Math.max(10, Math.abs(a.height))];
        const at = a.kind === "words" ? [1, 0, -w / 2, 0, 1, -h / 2] : [1, 0, Math.min(0, a.width), 0, 1, Math.min(0, a.height)];
        add(layer(o.name, { picture: { ...picture(Math.ceil(w), Math.ceil(h), then(at, o.way)), made: { place: at, art: a } } }), o.over);
        return;
      }
      case "art": l.picture.made.art = o.art; fresh(); return;
      case "backdrop-none": case "backdrop-color": case "backdrop-blur": case "backdrop-photo": {
        const n = near(o.layer);
        const old = n.findIndex((x) => x.id.startsWith(`${o.layer}-behind.`));
        if (old >= 0) n.splice(old, 1);
        const id = `${o.layer}-behind.`;
        const made = { "backdrop-color": () => ({ ...layer("Sfondo", { picture: picture() }), id: `${id}color-${o.color?.slice(1)}` }), "backdrop-photo": () => ({ ...layer("Sfondo", { picture: picture() }), id: `${id}photo` }),
          "backdrop-blur": () => ({ ...layer("Sfondo", { group: { through: false, layers: [{ ...layer("Foto", { picture: picture() }), id: `${id}blur.photo` }, { ...layer("Sfocatura", { adjust: { kind: "blur", radius: 0.6 } }), id: `${id}blur.soft` }] } }), id: `${id}blur` }) }[o.do];
        if (made) n.splice(n.indexOf(l), 0, made());
        return;
      }
      case "add-adjustment": add(layer(o.adjustment.kind, { adjust: o.adjustment, ...(p.selection && { mask: mask() }), ...(o.layer && { clipped: true }) }), o.layer); delete p.selection; return;
      case "adjust": case "swap-filter": l.adjust = o.adjustment; return;
      case "improve": add(layer("light", { adjust: { kind: "light", light: 0.1, contrast: 0.1, shadows: 0, highlights: 0, saturation: 0, warmth: 0 } }), o.layer); return;
      case "move": for (const x of every([l])) if (x.picture) x.picture.place = then(x.picture.place, o.way); return;
      case "crop": if (o.box) [p.width, p.height] = [Math.round(o.box[2] - o.box[0]), Math.round(o.box[3] - o.box[1])]; else p.width -= 200; return;
      case "turn": [p.width, p.height] = [p.height, p.width]; return;
      case "mirror": p.layers[0].picture.pixels = pixels(p.width, p.height); return;
      case "resize": case "canvas": Object.assign(p, { width: o.width, height: o.height }); return;
      case "select-none": delete p.selection; return;
      case "erase": case "mask-selection": l.mask = mask(); return;
      case "separate": add(layer("Ritaglio", { picture: picture() }), o.layer); return;
      case "mask-on": o.on ? delete l.mask.off : (l.mask.off = true); return;
      case "mask-remove": delete l.mask; return;
      case "mask-invert": l.mask = mask(); return;
      case "mask-brush": case "cutout": case "cutout-middle": l.mask = mask(); return;
      case "brush": case "patch": fresh(); return;
      case "draw": if (l) fresh(); else add(layer("Disegno", { picture: { ...picture(), made: { place: STILL, art: { kind: "ink" } } } }), o.over); return;
    }
    // quello che resta cambia la selezione
    if (!/^(select-|wand-again|grow|feather|mask-to-selection)/.test(o.do)) throw new Error(o.do);
    p.selection = mask();
  }
}
