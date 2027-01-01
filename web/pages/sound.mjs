// La parte dell'audio del telefono finto: i comandi letti dai sorgenti, un audio di prova che si può ascoltare davvero, e il minimo di quello che ogni comando gli fa.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { randomUUID } from "node:crypto";
import { Phone, words } from "./phone.mjs";

const root = fileURLToPath(new URL("../../src/main/java/net/maxeo/casadoc/", import.meta.url));
const code = (path) => readFileSync(root + path, "utf8");
const S = 1_000_000;
const DAY = 86_400_000_000;
const SHORTEST = 20_000;
const RATE = 8000;
const NUMBERS = { DAY, "-DAY": -DAY, "SoundEdits.MOST": 2000, "Fades.MAX": 10 * S, "SoundEdits.GAIN": [-20, 12], "SoundEdits.SPEED": [0.5, 2], "SoundEdits.TONE": [-12, 12], "SoundEdits.BRIEFEST": 100_000, "SoundEdits.LONGEST": 600 * S,
  "SoundPauses.FLOOR": [-60, -20], "SoundPauses.LEAST": [300_000, 10 * S] };
const copy = (x) => structuredClone(x);

/** I moduli che servono solo alla pagina dell'audio. */
export const SOUND = ["audio.js", "tape.js", "wave.js"];

/** I comandi dell'audio come li dà `commands`. */
export function soundCommands() {
  const text = code("soundedit/SoundCommands.kt");
  const number = (x) => NUMBERS[x] ?? +x.replace(/_/g, "");
  const fields = {};
  for (const [, id, kind, name, rest] of text.matchAll(/val ([A-Z_]+) = Field\.(\w+)\("(\w+)"(.*)/g)) {
    const f = { name, kind, optional: rest.endsWith(".maybe()") };
    if (kind === "time") Object.assign(f, { from: 0, to: DAY });
    const range = /, (-?[\w.]+?)\.\.(-?[\w.]+)\)/.exec(rest);
    if (range) Object.assign(f, { from: number(range[1]), to: number(range[2]) });
    else if (kind === "number" || kind === "time" && /, Sound\w+\.\w+\)/.test(rest)) [f.from, f.to] = number(/, ([\w.]+)\)/.exec(rest)[1]);
    if (kind === "ids") f.most = number(/, ([\w.]+)/.exec(rest)[1]);
    fields[id] = f;
  }
  for (const [, id, from] of text.matchAll(/val ([A-Z_]+) = ([A-Z_]+)\.maybe\(\)/g)) fields[id] = { ...fields[from], optional: true };
  const out = [...text.matchAll(/= command\("([\w-]+)"([^{]*)\) \{/g)].map(([, name, rest]) => ({
    do: name, live: rest.includes("live = true"), fields: rest.split(", ").filter((x) => /^[A-Z]/.test(x)).map((x) => fields[x] ?? (() => { throw new Error(`campo non letto: ${x}`); })()),
  }));
  const allowed = [.../val audio = setOf\(([^)]*)\)/.exec(code("webedit/BrowserCommands.kt"))[1].matchAll(/"([\w-]+)"/g)].map((x) => x[1]);
  if (!out.length || out.map((c) => c.do).sort().join() !== [...allowed].sort().join()) throw new Error(`comandi non letti: ${out.map((c) => c.do)} invece di ${allowed}`);
  return out;
}

/** Quanto dura qui un pezzo. */
const long = (p) => Math.round((p.end - p.start) / Math.fround(p.speed));
const piece = (id, file, start, end, more) => ({ id, file, start, end, total: FILES[file]?.length, gain: 0, clean: false, voice: false, in: 0, out: 0, speed: 1, bass: 0, mid: 0, treble: 0, level: false, quiet: false, ...more });
/** Ogni file è una nota sua: dal suono che arriva si capisce che pezzo è. */
const FILES = { f1: { name: "Intervista al faro.m4a", length: 90 * S }, f2: { name: "onde.mp3", length: 12 * S } };

const PART = 64_000;
/** Il suono da [first] a [last], in campioni. */
function notes(p, first, last) {
  const body = Buffer.alloc((last - first) * 2);
  let at = 0;
  for (const x of p.pieces) {
    const to = at + Math.round(long(x) * RATE / S);
    const tone = x.quiet ? 0 : 220 * (x.file === "f1" ? 1 : 2);
    for (let n = Math.max(first, at); n < Math.min(last, to); n++) body.writeInt16LE(Math.round(6000 * Math.sin(2 * Math.PI * tone * n / RATE)), (n - first) * 2);
    at = to;
  }
  return body;
}

/** Un telefono che ha aperto un audio. */
export class SoundPhone extends Phone {
  /** Le richieste di ascolto: il numero dell'audio e da che byte. */
  heard = [];
  cover = null;
  /** I lavori a metà, e quello che si è chiesto di aprire. */
  works = [];
  opened = [];

  constructor() {
    super();
    this.commands = soundCommands();
    // le frasi di ogni editor e quelle dell'audio: quelle delle foto qui non ci sono
    const frame = new Set([.../val FRAME = listOf\(([\s\S]*?)\n\)/.exec(code("webedit/EditTexts.kt"))[1].matchAll(/"(\w+)" to/g)].map((x) => x[1]));
    this.edit = { ...Object.fromEntries(Object.entries(this.edit).filter(([k]) => frame.has(k))), ...words("webedit/SoundTexts.kt") };
    this.fresh();
  }

  fresh(change) {
    super.fresh();
    this.files = copy(FILES);
    this.project = { pieces: [piece("uno", "f1", 0, 90 * S)], bed: null };
    this.chapters = [{ at: 0, title: "Arrivo" }, { at: 30 * S, title: "Il guardiano" }, { at: 62 * S, title: "La lanterna" }];
    this.copied = [];
    this.sounds = new Map([[1, this.project]]);
    change?.(this);
  }

  get length() { return this.project.pieces.reduce((a, p) => a + long(p), 0); }
  /** Il numero dell'audio di adesso: cambia quando cambia l'audio, e di vecchi se ne tiene uno. */
  get sound() {
    const [number, last] = [...this.sounds].at(-1);
    if (JSON.stringify(last) === JSON.stringify(this.project)) return number;
    this.sounds = new Map([[number, last], [number + 1, copy(this.project)]]);
    return number + 1;
  }
  get #chapters() {
    let at = 0;
    return this.project.pieces.flatMap((p) => {
      const mine = p.file === "f1" ? this.chapters.filter((c) => c.at >= p.start && c.at < p.end).map((c) => ({ at: at + Math.round((c.at - p.start) / p.speed), title: c.title })) : [];
      at += long(p);
      return mine;
    });
  }

  state() {
    const changed = this.past.length > 0;
    return { id: this.id, kind: "audio", draft: changed ? "bozza" : null, title: "Intervista al faro", revision: this.revision, undo: changed, redo: this.future.length > 0, busy: 0, changed, length: this.length, sound: this.sound, copied: this.copied.reduce((a, p) => a + p.end - p.start, 0),
      reading: this.reading ?? null, at: "phone:prova/Intervista al faro.m4a", project: this.project, chapters: this.#chapters, files: Object.fromEntries(Object.entries(this.files).map(([k, f]) => [k, { name: f.name, missing: false, wave: !f.unread }])), ...this.more };
  }

  async also(own, { v, b, q, r, json }) {
    switch (own) {
      case "/api/list": {
        if (v.at === "phone") return false;
        const songs = ["Intervista al faro.m4a", "onde.mp3", "suoneria.mid", "vento.wav", "nota.txt"];
        json({ items: songs.map((name, i) => ({ at: `${v.at}/${name}`, name, folder: false, kind: i < 4 ? "audio" : "documents", size: 1e6 * (i + 1), modified: 1, picture: false })), trail: [{ at: "phone:prova", name: "Prova" }] });
        return true;
      }
      case "/api/spots": return json({ docs: [], phone: [{ at: "phone:prova", name: "Prova", total: 0 }] }), true;
      case "/api/events": return r.writeHead(200, { "Content-Type": "text/event-stream" }).write(": ci sono\n\n"), true;
      case "unfinished": return json({ photos: [], sounds: this.works, projects: [] }), true;
      case "drop": this.works = this.works.filter((x) => x.draft !== b.draft); return json({}), true;
      case "open": this.opened.push(b); return false;
      case "picture":
        if (!this.cover) return json({}, 404), true;
        r.writeHead(200, { "Content-Type": "image/jpeg" }).end(this.cover);
        return true;
      case "wave": {
        const f = this.files[v.file];
        if (!f) return json({}, 404), true;
        r.writeHead(200, { "Content-Type": "application/octet-stream" }).end(Uint8Array.from({ length: Math.ceil(f.length / 10_000) }, (_, i) => 60 + 130 * Math.abs(Math.sin(i / 37) * Math.cos(i / 211)) + (i * 7919) % 60));
        return true;
      }
      case "pauses": return json({ reading: !!Object.values(this.files).some((f) => f.unread), spans: this.#pauses({ floor: +v.floor, least: +v.least, piece: v.piece }) }), true;
      case "formats":
        json({ missing: !!this.missing, like: "M4A", formats: ["M4A", "MP3", "OPUS", "FLAC", "WAV"].map((name, i) => ({ name, extension: name.toLowerCase(), bytes: Math.round(this.length / S * 16_000 * (i + 1)), title: "Intervista al faro tagliato" })) });
        return true;
      case "hear": return this.#hear(v, q, r);
    }
    return false;
  }

  /** Nell'audio di prova c'è una pausa ogni dieci secondi, e sono lunghe un secondo, due, tre, e da capo. */
  #pauses({ floor, least, piece }) {
    const [a, b] = piece ? this.#span(piece) : [0, this.length];
    const out = [];
    for (let n = 1; n * 10 * S < b; n++) if (floor >= -50 && n * 10 * S >= a && (n % 3 + 1) * S >= least) out.push([n * 10 * S, (n * 10 + n % 3 + 1) * S]);
    return out;
  }
  #span(id) {
    let at = 0;
    for (const p of this.project.pieces) {
      if (p.id === id) return [at, at + long(p)];
      at += long(p);
    }
    return [0, 0];
  }

  /** Un WAV che non c'è: si fa il pezzo che viene chiesto. */
  #part(r, data, skip, left, sent) {
    const out = data.subarray(skip, skip + left);
    sent(out.length);
    r.write(out);
    return 0;
  }
  async #hear(v, q, r) {
    const p = this.sounds.get(+v.v);
    if (!p) return r.writeHead(404).end(), true;
    const count = Math.round(p.pieces.reduce((a, x) => a + long(x), 0) * RATE / S);
    const size = 44 + count * 2;
    const [, a, b] = /^bytes=(\d+)-(\d*)$/.exec(q.headers.range ?? "") ?? [];
    const from = a ? +a : 0;
    const end = b ? Math.min(+b, size - 1) : size - 1;
    this.heard.push({ sound: +v.v, from });
    r.writeHead(a ? 206 : 200, { "Content-Type": "audio/wav", "Accept-Ranges": "bytes", "Content-Length": end - from + 1, ...(a && { "Content-Range": `bytes ${from}-${end}/${size}` }) });
    const head = Buffer.alloc(44);
    head.write("RIFF", 0); head.writeUInt32LE(size - 8, 4); head.write("WAVEfmt ", 8); head.writeUInt32LE(16, 16); head.writeUInt16LE(1, 20); head.writeUInt16LE(1, 22);
    head.writeUInt32LE(RATE, 24); head.writeUInt32LE(RATE * 2, 28); head.writeUInt16LE(2, 32); head.writeUInt16LE(16, 34); head.write("data", 36); head.writeUInt32LE(count * 2, 40);
    // un po' per volta, finché chi ascolta lo vuole: due ore intere sono cento mega
    const first = Math.max(0, Math.floor((from - 44) / 2));
    const last = Math.max(first, Math.ceil((end + 1 - 44) / 2));
    let left = end - from + 1;
    let skip = from < 44 ? from : from - 44 - first * 2;
    if (from < 44) skip = this.#part(r, head, skip, left, (n) => { left -= n; });
    for (let n = first; n < last && left > 0 && !r.destroyed; n += PART) {
      skip = this.#part(r, notes(p, n, Math.min(last, n + PART)), skip, left, (n) => { left -= n; });
      if (r.writableNeedDrain) await new Promise((ok) => {
        const go = () => { r.off("drain", go).off("close", go); ok(); };
        r.on("drain", go).on("close", go);
      });
    }
    r.end();
    return true;
  }

  // ---------------------------------------------------------------- i comandi, come SoundEdits

  make(o) {
    const p = this.project;
    const starts = () => p.pieces.reduce((all, x) => [...all, all.at(-1) + long(x)], [0]);
    const inside = (from, to) => {
      const s = starts();
      return p.pieces.flatMap((x, i) => {
        const [a, b] = [Math.max(from, s[i]), Math.min(to, s[i + 1])];
        return b - a < SHORTEST ? [] : [{ ...copy(x), start: x.start + Math.round((a - s[i]) * x.speed), end: b === s[i + 1] ? x.end : x.start + Math.round((b - s[i]) * x.speed) }];
      });
    };
    const fresh = (all) => all.map((x) => ({ ...copy(x), id: randomUUID() }));
    const split = (at) => {
      const s = starts();
      const i = p.pieces.findIndex((_, n) => at < s[n + 1]);
      const x = p.pieces[i];
      if (!x || at - s[i] < SHORTEST || s[i + 1] - at < SHORTEST) return;
      const time = x.start + Math.round((at - s[i]) * x.speed);
      p.pieces.splice(i, 1, { ...x, end: time }, { ...x, id: randomUUID(), start: time });
    };
    const insert = (at, all) => {
      split(at);
      const s = starts();
      p.pieces.splice(s.indexOf(s.reduce((a, b) => (Math.abs(b - at) < Math.abs(a - at) ? b : a))), 0, ...fresh(all));
    };
    const x = p.pieces.find((y) => y.id === o.piece);
    switch (o.do) {
      case "split": return split(o.at);
      case "keep": p.pieces = inside(o.from, o.to); return;
      case "cut": p.pieces = [...inside(0, o.from), ...fresh(inside(o.to, this.length))]; return;
      case "copy": this.copied = inside(o.from, o.to); return;
      case "paste": return insert(o.at, this.copied);
      case "remove": p.pieces = p.pieces.filter((y) => !o.pieces.includes(y.id)); return;
      case "move": p.pieces.splice(p.pieces.indexOf(x), 1); p.pieces.splice(o.index, 0, x); return;
      case "trim": if ("start" in o) x.start = Math.min(x.end - SHORTEST, Math.max(0, o.start)); if ("end" in o) x.end = Math.min(x.total, Math.max(x.start + SHORTEST, o.end)); return;
      case "volume": case "speed": case "tone": case "filters": {
        const { do: _, piece: id, ...set } = o;
        if (o.do === "volume") set.gain ??= 0;
        for (const y of id ? [x] : p.pieces.filter((z) => !z.quiet)) Object.assign(y, set);
        return;
      }
      case "fades":
        if (o.in != null) (x ?? p.pieces[0]).in = o.in;
        if (o.out != null) (x ?? p.pieces.at(-1)).out = o.out;
        return;
      case "bed": {
        const id = `f${Object.keys(this.files).length + 1}`;
        this.files[id] = { name: o.files[0].split("/").at(-1), length: 12 * S };
        p.bed = { at: 0, skip: 0, gain: -10, in: 0, out: 0, repeat: false, duck: true, ...p.bed, file: id, total: 12 * S };
        return;
      }
      case "bed-set": {
        const { do: _, ...set } = o;
        Object.assign(p.bed, set);
        return;
      }
      case "bed-remove": p.bed = null; return;
      case "silence": return insert(o.at, [piece("", "silence", 0, o.length, { total: 600 * S, quiet: true })]);
      case "pauses": for (const [a, b] of this.#pauses(o).reverse()) p.pieces = [...inside(0, a), ...fresh(inside(b, this.length))]; return;
      case "add": {
        const all = o.files.map((at) => {
          const id = `f${Object.keys(this.files).length + 1}`;
          this.files[id] = { name: at.split("/").at(-1), length: 12 * S };
          return { ...piece("", "f2", 0, 12 * S), file: id };
        });
        return insert(o.at ?? this.length, all);
      }
    }
    throw new Error(o.do);
  }
}
