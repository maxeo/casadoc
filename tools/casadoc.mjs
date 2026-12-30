#!/usr/bin/env node
// casadoc: crea e controlla i documenti nel formato casadoc (docs/casadoc-format.md). Senza dipendenze: il
// TAR (ustar) si scrive e si legge qui, Brotli è quello di Node.
//
//   node casadoc.mjs crea <testo.md> --titolo "…" [--data aaaa-mm-gg] [--tipologia appunti] [--immagini <cartella>]
//                         [--allegati <cartella>] -o <file.casadoc>
//   node casadoc.mjs crea <visit.json> --tipologia visita --titolo "…" [--data aaaa-mm-gg] [--testo <testo.md>] -o <file.casadoc>
//   node casadoc.mjs verifica <file.casadoc>
//
// verifica applica le regole della specifica (firma, contenitore, voci ammesse, manifesto, versione) e in più avvisa delle
// cose che si vedranno come testo semplice (HTML, collegamenti non ammessi, immagini che mancano). Di una visita
// controlla anche visit.json, di un video video.json. crea fa i testi e, con --tipologia visita, una visita senza audio da un visit.json versione 2.
import { randomUUID } from "node:crypto";
import { readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { basename, extname, join } from "node:path";
import { pathToFileURL } from "node:url";
import { brotliCompressSync, brotliDecompressSync, constants } from "node:zlib";

export const VERSIONE = 1;
export const CONTAINER_VERSION = 1;
const MAGIC = Buffer.from("CASADOC\0", "latin1");
const VIDEO_WORDS = { layout: ["inset", "halves", "first", "second"], shape: ["tall", "square", "circle"], border: ["none", "white", "accent"],
  effect: ["gray", "sepia", "brighter", "vivid", "film", "blur", "color", "sharpen", "glow", "vignette", "mosaic", "grain", "split", "key", "grade", "style"],
  grade: ["light", "levels", "curves", "hue", "balance", "gray", "exposure", "mixer", "filter"], style: ["dots", "sketch", "poster", "mosaic"],
  mood: ["VIVID", "WARM", "COLD", "GOLDEN", "PASTEL", "FADED", "VINTAGE", "CINEMA", "DRAMA", "NIGHT", "SEPIA", "MONO", "NOIR", "SILVER"],
  transition: ["dissolve", "black", "wipe", "streak", "flash", "blur"], videoShape: ["vertical", "square", "portrait", "horizontal"],
  zoneKind: ["cover", "pixels", "blur"], zoneShape: ["oval", "rectangle", "free"],
  titleBack: ["none", "shadow", "box"], titleAlign: ["left", "center", "right"] };
const LONGEST = 10_000_000_000_000;   // microsecondi
const KNOWN_FEATURES = ["caselle", "audio", "allegati", "tracce", "montaggio-2"];
// le novità del montaggio che una versione vecchia, salvando, perderebbe: ognuna dice se video.json la usa, come ProjectNeeds nell'app
const EDITING_2 = [
  // le scritte con uno stile e i sottotitoli
  (v) => (v.titles ?? []).some((t) => t?.style != null || !!t?.caption),
  // le dissolvenze agli estremi, e il fermo immagine di due riprese
  (v) => (v.fadeIn ?? 0) > 0 || (v.fadeOut ?? 0) > 0 || (v.sounds ?? []).some((s) => s?.fadeIn > 0 || s?.fadeOut > 0) || (v.clips ?? []).some((c) => !!c?.still && c.second != null),
  // formato del video, pezzi girati e specchiati
  (v) => v.shape != null || !!v.fill || [...(v.clips ?? []), ...(v.overlays ?? [])].some((x) => !!x.turn || !!x.mirror),
  (v) => [...(v.clips ?? []), ...(v.overlays ?? [])].some((x) => x.speed != null && x.speed !== 1),   // pezzi rallentati e accelerati
  (v) => [...(v.clips ?? []).flatMap((c) => [c, c.second]), ...(v.overlays ?? [])].some((x) => (x?.zones ?? []).length > 0),   // zone nascoste
  (v) => [...(v.clips ?? []), ...(v.overlays ?? [])].some((x) => (x?.patches ?? []).length > 0),   // fotogrammi ritoccati
  (v) => [...(v.clips ?? []).flatMap((c) => [c, c.second]), ...(v.overlays ?? [])].some((x) => x?.keep != null),   // solo una parte da tenere
  (v) => [...v.clips, ...(v.overlays ?? [])].some((x) => x.made != null),   // foto cambiate nell'editor avanzato
  // il colore e gli stili
  (v) => [...(v.clips ?? []).flatMap((c) => [...(c.effects ?? []), ...(c.second?.effects ?? [])]), ...(v.overlays ?? []).flatMap((o) => o.effects ?? [])]
    .some((e) => e?.kind === "grade" || e?.kind === "style"),
];
// tetti solo per quello che si legge in memoria; audio, allegati e archivio non ne hanno
export const LIMITI = { totale: 20 * 1024 * 1024, testo: 1024 * 1024, json: 1024 * 1024, titolo: 200 };
const BEST_FROM = 5 * 1024 * 1024;
const NOME_IMMAGINE = /^[A-Za-z0-9][A-Za-z0-9._-]{0,119}\.(jpg|png|webp)$/i;
const AUDIO_NAME = /^[A-Za-z0-9][A-Za-z0-9._-]{0,119}\.(webm|ogg|m4a|mp3|wav)$/i;
const PLAIN_NAME = /^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/;
const EXTRA_JSON = /^[a-z0-9][a-z0-9-]{0,60}\.json$/;
const FEATURE = /^[a-z0-9][a-z0-9-]{0,39}$/;
const ITEM_ID = /^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/;
const DATA = /^(\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\d|3[01]))(T([01]\d|2[0-3]):[0-5]\d(:[0-5]\d(\.\d{1,7})?)?)?$/;
const WORK_KINDS = ["tagliando", "revisione", "riparazione", "gomme", "visita", "vaccino", "trattamento", "altro"];
const SECTION_TYPES = ["text", "list", "entries"], DETAIL_TYPES = ["text", "date", "number", "money"];
// un'emoji sola: una bandiera, un tasto, o segni (col tono della pelle o la variante) uniti da U+200D; intervalli della specifica
const SIGN = "[\\u00A9\\u00AE\\u203C\\u2049\\u2122\\u2139\\u2194-\\u21AA\\u231A-\\u23FF\\u24C2\\u25AA-\\u25FE\\u2600-\\u27BF\\u2934\\u2935"
  + "\\u2B05-\\u2B55\\u3030\\u303D\\u3297\\u3299\\u{1F000}-\\u{1F1E5}\\u{1F200}-\\u{1FAFF}]";
const PART = `${SIGN}(?:\\uFE0F|[\\u{1F3FB}-\\u{1F3FF}])?(?:[\\u{E0020}-\\u{E007E}]{1,10}\\u{E007F})?`;
const EMOJI = new RegExp(`^(?:[\\u{1F1E6}-\\u{1F1FF}]{2}|[0-9#*]\\uFE0F?\\u20E3|${PART}(?:\\u200D${PART}){0,7})$`, "u");
const MIME = { ".pdf": "application/pdf", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".webp": "image/webp", ".mp4": "video/mp4",
  ".webm": "video/webm", ".txt": "text/plain", ".csv": "text/csv", ".json": "application/json", ".zip": "application/zip" };

// un giorno che esiste, con o senza l'ora (ora di casa, senza fuso)
function validDate(x) {
  const day = typeof x === "string" ? DATA.exec(x)?.[1] : null;
  return !!day && !isNaN(Date.parse(day)) && new Date(day).toISOString().slice(0, 10) === day;
}

const corto = (s) => (s.length > 60 ? s.slice(0, 60) + "…" : s);

// ---------------------------------------------------------------- TAR scritto a mano

// un numero in ottale; oltre 8 GiB la forma binaria (il bit alto del primo byte), come GNU tar e .NET
function putNumber(h, value, at, length) {
  const octal = value.toString(8);
  if (octal.length < length) { h.write(octal.padStart(length - 1, "0"), at, "ascii"); return; }
  h.writeBigUInt64BE(BigInt(value), at + length - 8);
  h[at] |= 0x80;
}

function readNumber(h, at, length) {
  if (h[at] & 0x80) return Number(h.readBigUInt64BE(at + length - 8));
  const t = h.toString("latin1", at, at + length).replace(/[\0 ]+$/, "").trim();
  if (!/^[0-7]*$/.test(t)) throw new Error("contenitore rovinato (intestazione TAR)");
  return parseInt(t || "0", 8);
}

const checksum = (h) => h.reduce((n, x, i) => n + (i >= 148 && i < 156 ? 32 : x), 0);

// nomi oltre 100 caratteri: il campo prefix di ustar (fino a 155), spezzato su una barra
function splitName(name) {
  if (name.length <= 100) return [name, ""];
  for (let i = name.indexOf("/"); i >= 0; i = name.indexOf("/", i + 1))
    if (i <= 155 && name.length - i - 1 <= 100) return [name.slice(i + 1), name.slice(0, i)];
  throw new Error(`nome troppo lungo «${corto(name)}»`);
}

export function writeTar(entries, when = new Date()) {
  const out = [];
  for (const e of entries) {
    const h = Buffer.alloc(512), [name, prefix] = splitName(e.name);
    h.write(name, 0, "ascii");
    h.write("0000600\0" + "0000000\0" + "0000000\0", 100, "ascii");
    putNumber(h, e.data.length, 124, 12);
    putNumber(h, Math.floor(when.getTime() / 1000), 136, 12);
    h.write("0", 156, "ascii");
    h.write("ustar\0" + "00", 257, "ascii");
    h.write(prefix, 345, "ascii");
    h.write(checksum(h).toString(8).padStart(6, "0") + "\0 ", 148, "ascii");
    out.push(h, e.data, Buffer.alloc((512 - (e.data.length % 512)) % 512));
  }
  out.push(Buffer.alloc(1024));
  return Buffer.concat(out);
}

export function readTar(b) {
  const out = [];
  for (let at = 0; ;) {
    if (at + 512 > b.length) throw new Error("contenitore rovinato (TAR troncato)");
    const h = b.subarray(at, at + 512);
    if (h.every((x) => x === 0)) return out;
    if (readNumber(h, 148, 8) !== checksum(h)) throw new Error("contenitore rovinato (intestazione TAR)");
    const text = (i, n) => { const s = h.subarray(i, i + n), z = s.indexOf(0); return s.toString("latin1", 0, z < 0 ? n : z); };
    const size = readNumber(h, 124, 12), prefix = text(257, 5) === "ustar" ? text(345, 155) : "", type = text(156, 1) || "0";
    if (at + 512 + size > b.length) throw new Error("contenitore rovinato (TAR troncato)");
    out.push({ name: prefix ? `${prefix}/${text(0, 100)}` : text(0, 100), type, data: b.subarray(at + 512, at + 512 + size) });
    at += 512 + Math.ceil(size / 512) * 512;
  }
}

// ---------------------------------------------------------------- apertura e controlli

function tipoImmagine(d) {
  if (d.length >= 3 && d[0] === 0xff && d[1] === 0xd8 && d[2] === 0xff) return "jpg";
  if (d.length >= 8 && d.subarray(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]))) return "png";
  if (d.length >= 12 && d.toString("latin1", 0, 4) === "RIFF" && d.toString("latin1", 8, 12) === "WEBP") return "webp";
  return null;
}

function audioType(d) {
  if (d.subarray(0, 4).equals(Buffer.from([0x1a, 0x45, 0xdf, 0xa3]))) return "webm";
  if (d.toString("latin1", 0, 4) === "OggS") return "ogg";
  if (d.toString("latin1", 4, 8) === "ftyp") return "m4a";
  if (d.toString("latin1", 0, 4) === "RIFF" && d.toString("latin1", 8, 12) === "WAVE") return "wav";
  if (d.toString("latin1", 0, 3) === "ID3" || (d[0] === 0xff && (d[1] & 0xe0) === 0xe0)) return "mp3";
  return null;
}

const plain = (n) => PLAIN_NAME.test(n) && !n.includes("..");
function extensionPath(path) {
  const p = path.replace(/\/+$/, "").split("/");
  return p.length >= 2 && p.length <= 8 && p[0] === "extensions" && FEATURE.test(p[1]) && p.slice(2).every(plain);
}

function utf8(data, name) {
  try { return new TextDecoder("utf-8", { fatal: true }).decode(data); } catch { throw new Error(`${name} non è UTF-8`); }
}

// apre e controlla un casadoc (Buffer): { manifesto, testo (null se la tipologia non lo ha), immagini, audio, allegati: Map
// nome → Buffer, altri: Map nome → Buffer (JSON della tipologia ed extensions/), visita e video: visit.json e
// video.json letti, solo per la loro tipologia }; un errore col motivo
export function apri(b) {
  if (b.length < 9 || !b.subarray(0, 8).equals(MAGIC)) throw new Error("mancano i primi byte «CASADOC» (un casadoc comincia con la firma, non è un archivio ZIP)");
  if (b[8] !== CONTAINER_VERSION) throw new Error(`contenitore versione ${b[8]}: si legge solo la versione ${CONTAINER_VERSION}`);
  let tar;
  try { tar = brotliDecompressSync(b.subarray(9)); } catch { throw new Error("contenitore rovinato (Brotli non valido)"); }
  const visti = new Set(), immagini = new Map(), audio = new Map(), allegati = new Map(), altri = new Map();
  let manifesto = null, testo = null, piccoli = 0;
  for (const { name, type, data } of readTar(tar)) {
    if (name.includes("..") || name.includes("\\") || name.startsWith("/") || name.includes(":") || /[^\x20-\x7e]/.test(name))
      throw new Error(`percorso non ammesso «${corto(name)}»`);
    if (type === "5") {
      if (!["images", "audio", "attachments", "extensions"].includes(name.replace(/\/+$/, "")) && !extensionPath(name))
        throw new Error(`cartella non prevista «${corto(name)}» (solo images/, audio/, attachments/ ed extensions/)`);
      continue;
    }
    if (type !== "0") throw new Error(`«${corto(name)}»: solo file normali e cartelle (niente collegamenti né dispositivi)`);
    if (visti.has(name.toLowerCase())) throw new Error(`voce ripetuta «${corto(name)}»`);
    visti.add(name.toLowerCase());
    const i = name.indexOf("/"), cartella = i > 0 ? name.slice(0, i) : "", nome = name.slice(i + 1);
    const tetto = (massimo) => {
      if (data.length > massimo) throw new Error(`«${corto(name)}» oltre ${massimo / 1024 / 1024} MB`);
      piccoli += data.length;
      if (piccoli > LIMITI.totale) throw new Error("testo, JSON e immagini oltre 20 MB in tutto");
    };
    if (name === "casadoc.json") { tetto(LIMITI.json); manifesto = data; }
    else if (name === "testo.md") { tetto(LIMITI.testo); testo = data; }
    else if (cartella === "images" && NOME_IMMAGINE.test(nome)) {
      tetto(LIMITI.totale);
      if (tipoImmagine(data) !== extname(nome).slice(1).toLowerCase()) throw new Error(`«${corto(name)}» non è un'immagine ${extname(nome)}`);
      immagini.set(nome, data);
    } else if (cartella === "audio" && AUDIO_NAME.test(nome)) {
      if (audioType(data) !== extname(nome).slice(1).toLowerCase()) throw new Error(`«${corto(name)}» non è un audio ${extname(nome)}`);
      audio.set(nome, data);
    } else if (cartella === "attachments" && plain(nome)) allegati.set(nome, data);
    else if (cartella === "extensions" && extensionPath(name) && nome.includes("/")) altri.set(name, data);
    else if (EXTRA_JSON.test(name)) {
      tetto(LIMITI.json);
      try { JSON.parse(utf8(data, name)); } catch { throw new Error(`«${corto(name)}» non è JSON`); }
      altri.set(name, data);
    } else {
      throw new Error(`voce non prevista «${corto(name)}» (solo casadoc.json, testo.md, images/ .jpg .png .webp, audio/ .webm .ogg .m4a .mp3 .wav, `
        + "attachments/, extensions/<nome>/ e file .json della tipologia)");
    }
  }
  if (!manifesto) throw new Error("manca casadoc.json");
  const m = controllaManifesto(manifesto);
  if (!testo && (m.tipologia ?? "appunti") === "appunti") throw new Error("manca testo.md");
  const visita = m.tipologia === "visita" ? checkVisit(m, altri, immagini, allegati) : null;
  const video = m.tipologia === "video" ? checkVideo(m, altri) : null;
  concordi("audio", "audio", [...(m.audio ?? []), ...Object.values(visita?.listening ?? {}).map((file) => ({ file }))], audio);
  concordi("allegati", "attachments", m.allegati ?? [], allegati);
  return { manifesto: m, testo: testo && utf8(testo, "testo.md").replace(/^\uFEFF/, ""), immagini, audio, allegati, altri, visita, video };
}

// visit.json con le regole del §8
function checkVisit(m, others, images, attachments) {
  const fail = (text) => { throw new Error(`visit.json: ${text}`); };
  const foreign = [...[...images.keys()].map((n) => `images/${n}`), ...[...attachments.keys()].map((n) => `attachments/${n}`), ...others.keys()].find((n) => n !== "visit.json");
  if (foreign) throw new Error(`«${corto(foreign)}»: una visita ha solo casadoc.json, visit.json, testo.md e audio/`);
  if (!others.has("visit.json")) throw new Error("manca visit.json");
  const unknown = (m.richiede ?? []).filter((x) => !KNOWN_FEATURES.includes(x));
  if (unknown.length) throw new Error(`visita che richiede ${unknown.map((x) => `«${x}»`).join(", ")}: non si può aprire`);
  const v = JSON.parse(utf8(others.get("visit.json"), "visit.json"));
  const isObject = (x) => !!x && typeof x === "object" && !Array.isArray(x);
  if (!isObject(v)) fail("un oggetto JSON");
  if (v.version !== 1 && v.version !== 2) fail(`version ${JSON.stringify(v.version)}: si leggono le versioni 1 e 2`);
  const text = (x, where, max, required = false) => {
    if (x == null && !required) return;
    if (typeof x !== "string" || x.length > max || (required && !x.trim())) fail(`${where}: un testo${required ? " non vuoto" : ""} di al più ${max} caratteri`);
  };
  // breve, su una riga, senza spazi in testa e in coda
  const line = (x, where, max, required = false) => {
    if (x == null && !required) return;
    if (typeof x !== "string" || !x || x.length > max || x.trim() !== x || /[\x00-\x1f\x7f-\x9f]/.test(x)) fail(`${where}: da 1 a ${max} caratteri, su una riga`);
  };
  const number = (x, where, required = false) => { if ((x == null && !required) || (typeof x === "number" && x >= 0 && Number.isFinite(x))) return; fail(`${where}: un numero, da 0`); };
  const day = (x, where, from = null) => { if (!validDate(x) || x.length !== 10 || (from && x < from)) fail(`${where}: aaaa-mm-gg${from ? `, non prima del ${from}` : ""}`); };
  const sources = (x, where) => { if (x != null && !(Array.isArray(x) && x.every((id) => typeof id === "string"))) fail(`${where}: un elenco di id di turns`); };
  const atMost = (x, where, max) => { if (Array.isArray(x) && x.length > max) fail(`${where}: al più ${max} voci`); };
  const oneOf = (x, where, all) => { if (!all.includes(x)) fail(`${where}: uno fra ${all.join(", ")}`); };
  // la chiave facoltativa di una sezione o di un dettaglio
  const key = (x, where, seen) => {
    if (x == null) return;
    if (typeof x !== "string" || !ITEM_ID.test(x) || seen.has(x)) fail(`${where}: non valido o ripetuto`);
    seen.add(x);
  };
  const list = (field, check, ids = false, owner = v, at = field) => {
    if (owner[field] == null) return;
    if (!Array.isArray(owner[field])) fail(`${at}: un elenco`);
    const seen = new Set();
    owner[field].forEach((x, i) => {
      const where = `${at}.${i + 1}`;
      if (field !== "notes" && field !== "noteSources" && !isObject(x)) fail(`${where}: un oggetto`);
      if (ids && (typeof x.id !== "string" || !ITEM_ID.test(x.id) || seen.has(x.id))) fail(`${where}: id mancante, non valido o ripetuto`);
      if (ids) seen.add(x.id);
      check(x, where);
    });
  };
  text(v.meetingType, "meetingType", 300);
  text(v.summary, "summary", 20000);
  list("notes", (x, w) => text(x, w, 20000, true));
  list("noteSources", (x, w) => sources(x ?? fail(`${w}: un elenco, vuoto se l'appunto non è collegato`), w));
  list("todos", (x, w) => {
    text(x.text, `${w}.text`, 20000, true);
    if (x.when != null && !validDate(x.when)) fail(`${w}.when: come 2026-11-16 o 2026-11-16T09:08`);
    if (x.done !== undefined && typeof x.done !== "boolean") fail(`${w}.done: true o false`);
    sources(x.sources, `${w}.sources`);
  }, true);
  list("people", (x, w) => {
    text(x.name, `${w}.name`, 200, true);
    text(x.role, `${w}.role`, 200);
    if (x.color != null && !(typeof x.color === "string" && /^#[0-9a-f]{6}$/i.test(x.color))) fail(`${w}.color: #rrggbb`);
    if (x.voice == null) return;
    if (!isObject(x.voice)) fail(`${w}.voice: un oggetto`);
    text(x.voice.gender, `${w}.voice.gender`, 200);
    if (x.voice.pitch != null && !Number.isFinite(x.voice.pitch)) fail(`${w}.voice.pitch: un numero`);
    if (x.voice.preferences != null && !(Array.isArray(x.voice.preferences) && x.voice.preferences.every((n) => typeof n === "string" && n.length <= 200)))
      fail(`${w}.voice.preferences: un elenco di nomi`);
  }, true);
  const recordings = m.audio ?? [], people = new Set((v.people ?? []).map((x) => x.id)), audio = new Set(recordings.map((x) => x.id));
  list("turns", (x, w) => {
    if (!people.has(x.person)) fail(`${w}.person: non è fra le persone`);
    if (x.audio == null ? audio.size > 1 : !audio.has(x.audio)) fail(`${w}.audio: l'id di un audio del manifesto${audio.size > 1 ? ", obbligatorio con più d'uno" : ""}`);
    number(x.start, `${w}.start`);
    number(x.end, `${w}.end`);
    if ((x.end ?? 0) < (x.start ?? 0)) fail(`${w}: end non prima di start`);
    text(x.clean, `${w}.clean`, 20000);
    text(x.verbatim, `${w}.verbatim`, 20000);
  }, true);
  if (v.version === 1) {   // i tre elenchi fissi di prima delle sezioni
    for (const field of ["vaccinations", "works"]) atMost(v[field], field, 50);
    list("medicines", (x, w) => { text(x.name, `${w}.name`, 200, true); text(x.decision, `${w}.decision`, 20000); sources(x.sources, `${w}.sources`); });
    list("vaccinations", (x, w) => {
      day(x.date, `${w}.date`);
      line(x.vaccine, `${w}.vaccine`, 80, true);
      line(x.dose, `${w}.dose`, 40);
      line(x.batch, `${w}.batch`, 40);
      if (x.booster != null) day(x.booster, `${w}.booster`, x.date);
    });
    list("works", (x, w) => {
      day(x.date, `${w}.date`);
      oneOf(x.kind, `${w}.kind`, WORK_KINDS);
      line(x.description, `${w}.description`, 120, true);
      line(x.where, `${w}.where`, 60);
      if (x.km != null && !(Number.isInteger(x.km) && x.km >= 0 && x.km <= 10_000_000)) fail(`${w}.km: un numero intero, da 0`);
      number(x.cost, `${w}.cost`);
      if (x.next != null) day(x.next, `${w}.next`, x.date);
    });
  } else {
    atMost(v.sections, "sections", 30);
    const keys = new Set();
    list("sections", (x, w) => {
      line(x.title, `${w}.title`, 80, true);
      if (x.symbol != null && !(typeof x.symbol === "string" && EMOJI.test(x.symbol))) fail(`${w}.symbol: una sola emoji`);
      key(x.key, `${w}.key`, keys);
      oneOf(x.type, `${w}.type`, SECTION_TYPES);
      if (x.type === "text") return text(x.text, `${w}.text`, 20000, true);
      if (x.items == null) fail(`${w}.items: un elenco`);
      atMost(x.items, `${w}.items`, 200);
      list("items", (item, at) => {
        sources(item.sources, `${at}.sources`);
        if (x.type === "list") return text(item.text, `${at}.text`, 20000, true);
        text(item.title, `${at}.title`, 200, true);
        text(item.text, `${at}.text`, 20000);
        if (item.date != null) day(item.date, `${at}.date`);
        atMost(item.details, `${at}.details`, 12);
        const own = new Set();
        list("details", (d, one) => {
          key(d.key, `${one}.key`, own);
          line(d.label, `${one}.label`, 40);
          if (d.type != null) oneOf(d.type, `${one}.type`, DETAIL_TYPES);
          if (d.type === "date") day(d.value, `${one}.value`);
          else if (d.type === "number" || d.type === "money") { if (!Number.isFinite(d.value)) fail(`${one}.value: un numero`); }
          else line(d.value, `${one}.value`, 120, true);
        }, false, item, `${at}.details`);
      }, false, x, `${w}.items`);
    });
  }
  if (v.listening == null) return v;
  if (!isObject(v.listening)) fail("listening: un oggetto, id dell'audio → file");
  const files = new Set(recordings.map((x) => x.file.toLowerCase()));
  for (const [id, file] of Object.entries(v.listening)) {
    if (!audio.has(id) || typeof file !== "string" || !file.startsWith("audio/") || !AUDIO_NAME.test(file.slice(6)) || files.has(file.toLowerCase()))
      fail(`listening «${corto(id)}»: l'id di un audio del manifesto e un altro file di audio/`);
    files.add(file.toLowerCase());
  }
  return v;
}

// video.json con le regole del §8
function checkVideo(m, others) {
  const fail = (text) => { throw new Error(`video.json: ${text}`); };
  if (!others.has("video.json")) throw new Error("manca video.json");
  const v = JSON.parse(utf8(others.get("video.json"), "video.json"));
  const attachments = new Set((m.allegati ?? []).map((x) => x.id));
  const object = (x, where) => { if (!x || typeof x !== "object" || Array.isArray(x)) fail(`${where}: un oggetto`); };
  const time = (x, where, from = 0) => { if (!Number.isInteger(x) || x < from || x > LONGEST) fail(`${where}: microsecondi, un numero intero`); };
  const span = (x, where) => { time(x.start, `${where}.start`); time(x.end, `${where}.end`); if (x.end <= x.start) fail(`${where}: end dopo start`); };
  const number = (x, where, min, max, required = false) => {
    if (x == null && !required) return;
    if (typeof x !== "number" || !(x >= min && x <= max)) fail(`${where}: un numero da ${min} a ${max}`);
  };
  const word = (x, where, all, required = false) => { if ((x != null || required) && !all.includes(x)) fail(`${where}: uno fra ${all.join(", ")}`); };
  const flags = (x, where, ...names) => { for (const n of names) if (x[n] != null && typeof x[n] !== "boolean") fail(`${where}.${n}: true o false`); };
  const source = (x, where) => { if (!attachments.has(x)) fail(`${where}: l'id di un allegato del manifesto`); };
  const list = (x, where, check, ids = false) => {
    if (x == null) return;
    if (!Array.isArray(x)) fail(`${where}: un elenco`);
    const seen = new Set();
    x.forEach((item, i) => {
      const at = `${where}.${i + 1}`;
      object(item, at);
      if (ids && (typeof item.id !== "string" || !item.id || seen.has(item.id))) fail(`${at}: id mancante o ripetuto`);
      seen.add(item.id);
      check(item, at);
    });
  };
  const framing = (x, where) => {
    if (x == null) return;
    object(x, where);
    number(x.x, `${where}.x`, 0, 1); number(x.y, `${where}.y`, 0, 1); number(x.zoom, `${where}.zoom`, 1, 4);
  };
  const look = (x, where) => {
    object(x, where);
    word(x.layout, `${where}.layout`, VIDEO_WORDS.layout); word(x.shape, `${where}.shape`, VIDEO_WORDS.shape); word(x.border, `${where}.border`, VIDEO_WORDS.border);
    number(x.x, `${where}.x`, 0, 1); number(x.y, `${where}.y`, 0, 1); number(x.corner, `${where}.corner`, 0, 1); number(x.size, `${where}.size`, 0.18, 5);
    number(x.split, `${where}.split`, 0.15, 0.85); number(x.tilt, `${where}.tilt`, -1e9, 1e9);
    number(x.feather, `${where}.feather`, 0, 1); number(x.opacity, `${where}.opacity`, 0, 1);
    flags(x, where, "swapped");
    framing(x.first, `${where}.first`); framing(x.other, `${where}.other`);
  };
  const moves = (x, where) => list(x, where, (m, at) => { time(m.at, `${at}.at`, -LONGEST); look(m.look, `${at}.look`); });
  const effects = (x, where) => list(x, where, (e, at) => {
    word(e.kind, `${at}.kind`, VIDEO_WORDS.effect, true);
    span(e, at);
    number(e.amount, `${at}.amount`, 0, 1);
    if (e.tuning != null) {
      object(e.tuning, `${at}.tuning`);
      for (const n of ["brightness", "contrast", "saturation", "warmth"]) number(e.tuning[n], `${at}.tuning.${n}`, -1, 1);
    }
    if (e.grade != null) list(e.grade, `${at}.grade`, (g, w) => {
      word(g.kind, `${w}.kind`, VIDEO_WORDS.grade, true);
      number(g.strength, `${w}.strength`, 0, 1);
      if (g.kind === "filter") word(g.mood, `${w}.mood`, VIDEO_WORDS.mood, true);
    });
    word(e.style, `${at}.style`, VIDEO_WORDS.style, e.kind === "style");
    number(e.size, `${at}.size`, 0, 1);
    if (e.key != null) {
      object(e.key, `${at}.key`);
      if (e.key.color != null && !/^#[0-9a-f]{6}$/i.test(e.key.color)) fail(`${at}.key.color: un colore come #00b140`);
      for (const n of ["tolerance", "softness", "spill"]) number(e.key[n], `${at}.key.${n}`, 0, 1);
    }
  });
  const sound = (x, where) => {
    if (x == null) return;
    object(x, where);
    number(x.gain, `${where}.gain`, -60, 24, true);
    flags(x, where, "muted", "clean", "voice");
  };
  // una foto cambiata nell'editor avanzato: quella di partenza e il file coi livelli
  const made = (x, where) => {
    if (x.made == null) return;
    object(x.made, `${where}.made`);
    if (x.still !== true) fail(`${where}.made: solo per una foto`);
    source(x.made.original, `${where}.made.original`); source(x.made.layers, `${where}.made.layers`);
  };
  object(v, "il montaggio");
  if (v.version !== 1) fail(`version ${JSON.stringify(v.version)}: si legge la versione 1`);
  if (v.cover != null && !(typeof v.cover === "string" && v.cover.startsWith("images/") && NOME_IMMAGINE.test(v.cover.slice(7)))) fail("cover: un'immagine di images/");
  if (!Array.isArray(v.clips)) fail("clips: un elenco");
  // un quarto di giro in senso orario, e lo specchio: dei pezzi e di quelli sopra
  const posed = (x, where) => {
    if (x.turn != null && ![0, 90, 180, 270].includes(x.turn)) fail(`${where}.turn: 0, 90, 180 o 270`);
    flags(x, where, "mirror");
  };
  const paced = (x, where) => {
    number(x.speed, `${where}.speed`, 0.25, 4);
    if (x.still && x.speed != null && x.speed !== 1) fail(`${where}.speed: solo per una ripresa`);
  };
  // le zone nascoste: qui un errore non si perdona, perché saltandone una si vedrebbe quello che copre
  const outline = (all, where, shape) => {
    const size = shape === "free" ? 64 : 2;
    if (!Array.isArray(all) || all.length !== size || !all.every((n) => typeof n === "number" && Math.abs(n) <= 2)) fail(`${where}: ${size} numeri da -2 a 2`);
    if (shape !== "free") { if (all.some((n) => n * 2 < 0.002)) fail(`${where}: troppo stretta`); return; }
    const xs = all.filter((_, i) => i % 2 === 0), ys = all.filter((_, i) => i % 2 === 1);
    const area = Math.abs(xs.reduce((sum, x, i) => sum + x * ys[(i + 1) % 32] - xs[(i + 1) % 32] * ys[i], 0) / 2);
    if (Math.max(...xs) - Math.min(...xs) < 0.002 || Math.max(...ys) - Math.min(...ys) < 0.002 || area < 0.002 * 0.002) fail(`${where}: troppo stretta`);
  };
  const placed = (z, at) => {
    outline(z.points, `${at}.points`, z.shape);
    if (!Array.isArray(z.keys) || !z.keys.length) fail(`${at}.keys: almeno una`);
    list(z.keys, `${at}.keys`, (k, w) => {
      time(k.at, `${w}.at`, -LONGEST);
      number(k.x, `${w}.x`, -1, 2, true); number(k.y, `${w}.y`, -1, 2, true); number(k.scale, `${w}.scale`, 0.02, 50, true); number(k.turn, `${w}.turn`, -1e9, 1e9, true);
      if (k.points != null) outline(k.points, `${w}.points`, z.shape);
    });
    if (new Set(z.keys.map((k) => k.at)).size < z.keys.length) fail(`${at}.keys: due nello stesso istante`);
  };
  const zones = (x, where) => {
    if (x == null) return;
    list(x, where, (z, at) => {
      word(z.kind, `${at}.kind`, VIDEO_WORDS.zoneKind, true); word(z.shape, `${at}.shape`, VIDEO_WORDS.zoneShape, true);
      time(z.start, `${at}.start`, -LONGEST); time(z.end, `${at}.end`, -LONGEST);
      if (z.end <= z.start) fail(`${at}: end dopo start`);
      placed(z, at);
    }, true);
    if (x.length > 8) fail(`${where}: al più 8`);
  };
  // i fotogrammi ritoccati di una ripresa: ognuno è un'immagine trasparente, nei tempi del file
  const patches = (x, where) => {
    if (x.patches == null) return;
    if (x.still === true) fail(`${where}.patches: solo per una ripresa`);
    list(x.patches, `${where}.patches`, (p, at) => {
      source(p.source, `${at}.source`);
      time(p.at, `${at}.at`); span(p, at);
      if (p.seen != null) { if (!Array.isArray(p.seen)) fail(`${at}.seen: un elenco`); p.seen.forEach((t, i) => time(t, `${at}.seen[${i}]`)); }
    }, true);
    if (x.patches.length > 8) fail(`${where}.patches: al più 8`);
  };
  // «Tieni»: la stessa forma, una sola e per tutto il pezzo
  const keep = (x, where) => {
    if (x == null) return;
    object(x, where);
    word(x.shape, `${where}.shape`, VIDEO_WORDS.zoneShape, true);
    placed(x, where);
    number(x.soft, `${where}.soft`, 0, 1, true);
  };
  // quanto dura nel montaggio, coi millesimi della velocità e arrotondando per difetto; in BigInt, perché il prodotto può passare i 2^53
  const lasts = (x) => Number(BigInt(x.end - x.start) * 1000n / BigInt(Math.round((x.speed ?? 1) * 1000)));
  list(v.clips, "clips", (c, w) => {
    posed(c, w);
    paced(c, w);
    source(c.source, `${w}.source`);
    span(c, w);
    flags(c, w, "still");
    zones(c.zones, `${w}.zones`);
    patches(c, w);
    keep(c.keep, `${w}.keep`);
    if (c.second != null) {
      zones(c.second.zones, `${w}.second.zones`);
      keep(c.second.keep, `${w}.second.keep`);
      look(c.second, `${w}.second`);
      source(c.second.source, `${w}.second.source`);
      time(c.second.offset, `${w}.second.offset`, -LONGEST);
      moves(c.second.moves, `${w}.second.moves`);
      effects(c.second.effects, `${w}.second.effects`);
    }
    if (c.framing != null) {
      object(c.framing, `${w}.framing`);
      framing(c.framing.initial, `${w}.framing.initial`);
      list(c.framing.moves, `${w}.framing.moves`, (x, at) => { time(x.at, `${at}.at`, -LONGEST); framing(x.framing, `${at}.framing`); });
    }
    effects(c.effects, `${w}.effects`);
    if (c.transition != null) {
      object(c.transition, `${w}.transition`);
      word(c.transition.kind, `${w}.transition.kind`, VIDEO_WORDS.transition, true);
      time(c.transition.length, `${w}.transition.length`, 1);
    }
    sound(c.sound, `${w}.sound`);
    made(c, w);
  }, true);
  // i tratti già occupati in ogni traccia sopra la A, nei tempi del montaggio: nella prima, la B, anche le riprese a due camere
  const tracks = new Map([[1, []]]);
  const track = (x, where) => { if (x != null && !(Number.isInteger(x) && x >= 1)) fail(`${where}: un numero intero, da 1`); return x ?? 1; };
  const place = (all, n, from, until, where) => {
    if (!all.has(n)) all.set(n, []);
    if (all.get(n).some(([a, b]) => from < b && until > a)) fail(where);
    all.get(n).push([from, until]);
  };
  v.clips.reduce((at, c) => { if (c.second != null) tracks.get(1).push([at, at + lasts(c)]); return at + lasts(c); }, 0);
  list(v.overlays, "overlays", (o, w) => {
    posed(o, w);
    paced(o, w);
    source(o.source, `${w}.source`);
    time(o.at, `${w}.at`);
    span(o, w);
    zones(o.zones, `${w}.zones`);
    patches(o, w);
    keep(o.keep, `${w}.keep`);
    flags(o, w, "still");
    look(o, w);
    moves(o.moves, `${w}.moves`);
    effects(o.effects, `${w}.effects`);
    sound(o.sound, `${w}.sound`);
    made(o, w);
    place(tracks, track(o.track, `${w}.track`), o.at, o.at + lasts(o), `${w}: si sovrappone a un altro pezzo della sua traccia o a una ripresa a due camere`);
  }, true);
  flags(v, "il montaggio", "hiddenFirst", "hiddenSecond", "mutedFirst", "fill");
  // quanto ci mettono a comparire e a sparire il video, e ogni audio sotto
  const fades = (x, where) => {
    for (const n of ["fadeIn", "fadeOut"]) if (x[n] != null && !(Number.isInteger(x[n]) && x[n] >= 0 && x[n] <= 10_000_000)) fail(`${where}.${n}: microsecondi, da 0 a 10000000`);
  };
  fades(v, "il montaggio");
  word(v.shape, "shape", VIDEO_WORDS.videoShape);
  for (const n of ["hiddenTracks", "mutedTracks", "mutedSounds"])
    if (v[n] != null && !(Array.isArray(v[n]) && v[n].every((x) => Number.isInteger(x) && x >= 1))) fail(`${n}: un elenco di tracce, da 1`);
  list(v.titles, "titles", (x, w) => {
    if (typeof x.text !== "string" || x.text.length > 20000) fail(`${w}.text: un testo di al più 20000 caratteri`);
    span(x, w);
    number(x.x, `${w}.x`, 0, 1, true); number(x.y, `${w}.y`, 0, 1, true);
    flags(x, w, "caption");
    if (x.style != null) {
      const s = x.style;
      if (typeof s !== "object" || Array.isArray(s)) return fail(`${w}.style: un oggetto`);
      number(s.size, `${w}.style.size`, 0.5, 2.5);
      if (s.color != null && !(Number.isInteger(s.color) && s.color >= 0 && s.color <= 0xffffff)) fail(`${w}.style.color: un colore da 0 a 0xFFFFFF`);
      word(s.back, `${w}.style.back`, VIDEO_WORDS.titleBack);
      word(s.align, `${w}.style.align`, VIDEO_WORDS.titleAlign);
      flags(s, `${w}.style`, "bold");
    }
  }, true);
  list(v.sounds, "sounds", (x, w) => {
    source(x.source, `${w}.source`);
    time(x.at, `${w}.at`);
    span(x, w);
    number(x.gain, `${w}.gain`, -60, 24, true);
    flags(x, w, "duck", "recorded", "clean", "voice");
    fades(x, w);
    track(x.track, `${w}.track`);
  }, true);
  if ([...(v.overlays ?? []), ...(v.sounds ?? [])].some((x) => x.track > 1) && !(m.richiede ?? []).includes("tracce")) fail("con più di una traccia sopra la A, o di audio, il manifesto richiede «tracce»");
  if (EDITING_2.some((uses) => uses(v)) && !(m.richiede ?? []).includes("montaggio-2")) fail("con le novità del montaggio il manifesto richiede «montaggio-2»");
  if (v.unused != null && !(Array.isArray(v.unused) && v.unused.every((x) => typeof x === "string"))) fail("unused: un elenco di id di allegati");
  return v;
}

// allegati che il montaggio non usa e immagine che manca: si accettano, ma chi scrive non deve lasciarli
export function videoWarnings(video, attachments, images) {
  const used = new Set([...video.clips.flatMap((c) => [c.source, c.second?.source]), ...(video.overlays ?? []).map((x) => x.source),
    ...[...video.clips, ...(video.overlays ?? [])].flatMap((x) => [x.made?.original, x.made?.layers, ...(x.patches ?? []).map((p) => p.source)]), ...(video.sounds ?? []).map((x) => x.source)]);
  const out = attachments.filter((x) => !used.has(x.id)).map((x) => `«${corto(x.titolo)}» non è nel montaggio`);
  if (video.cover && !images.has(video.cover.slice("images/".length))) out.push(`${video.cover} non è nell'archivio`);
  return out;
}

// collegamenti all'audio che si accettano ma chi scrive non deve fare: chi legge li ignora, in tutto o in parte
export function sourceWarnings(visit, recordings) {
  const out = [], turns = new Map((visit.turns ?? []).map((t) => [t.id, t]));
  const check = (ids, where) => {
    const unknown = (ids ?? []).filter((id) => !turns.has(id));
    if (unknown.length) out.push(`${where}: ${unknown.map((x) => `«${corto(x)}»`).join(", ")} non è fra i turns, si ignora`);
    const heard = new Set((ids ?? []).filter((id) => turns.has(id)).map((id) => turns.get(id).audio));
    if (recordings > 1 && heard.size > 1) out.push(`${where}: più registrazioni, se ne ascolta una sola`);
  };
  if (visit.noteSources?.length && visit.noteSources.length !== (visit.notes?.length ?? 0))
    out.push(`noteSources: ${visit.noteSources.length} elenchi per ${visit.notes?.length ?? 0} appunti, si ignorano tutti`);
  else visit.noteSources?.forEach((ids, i) => check(ids, `noteSources.${i + 1}`));
  const items = (list, where) => list?.forEach((x, i) => check(x.sources, `${where}.${i + 1}.sources`));
  items(visit.todos, "todos");
  if (visit.version === 1) items(visit.medicines, "medicines");
  else visit.sections?.forEach((s, i) => { if (s.type !== "text") items(s.items, `sections.${i + 1}.items`); });
  return out;
}

// ogni file della cartella è nell'elenco del manifesto, e viceversa
function concordi(elenco, cartella, voci, file) {
  const nell = new Set(voci.map((x) => x.file.slice(cartella.length + 1).toLowerCase())), ci = new Set([...file.keys()].map((x) => x.toLowerCase()));
  for (const n of ci) if (!nell.has(n)) throw new Error(`${cartella}/${corto(n)} non è nell'elenco ${elenco} di casadoc.json`);
  for (const n of nell) if (!ci.has(n)) throw new Error(`casadoc.json: manca il file ${cartella}/${corto(n)}`);
}

function controllaManifesto(dati) {
  let m;
  try { m = JSON.parse(utf8(dati, "casadoc.json")); } catch { throw new Error("casadoc.json: JSON non valido"); }
  if (!m || typeof m !== "object" || Array.isArray(m)) throw new Error("casadoc.json: un oggetto JSON");
  for (const k of ["formato", "titolo", "data", "lingua", "creato", "modificato", "tipologia"])
    if (m[k] != null && typeof m[k] !== "string") throw new Error(`casadoc.json: ${k} dev'essere un testo`);
  if (m.formato !== "casadoc") throw new Error("casadoc.json: formato dev'essere «casadoc»");
  if (!Number.isInteger(m.versione) || m.versione < 1) throw new Error("casadoc.json: versione dev'essere un numero intero da 1");
  if (m.versione > VERSIONE) throw new Error(`versione ${m.versione}: qui si leggono i casadoc fino alla versione ${VERSIONE}, serve uno strumento più nuovo`);
  const titolo = (x, dove) => { const t = typeof x === "string" ? x.trim() : ""; if (!t || t.length > LIMITI.titolo) throw new Error(`casadoc.json${dove}: titolo da 1 a ${LIMITI.titolo} caratteri`); };
  titolo(m.titolo, "");
  if (m.data != null && !validDate(m.data)) throw new Error("casadoc.json: data come 2026-11-16 o 2026-11-16T09:08");
  if (m.tipologia != null && !/^[a-z][a-z0-9-]{0,39}$/.test(m.tipologia)) throw new Error("casadoc.json: tipologia in minuscolo, come «appunti»");
  for (const k of ["richiede", "usa"])
    if (m[k] != null && !(Array.isArray(m[k]) && m[k].every((x) => typeof x === "string" && FEATURE.test(x))))
      throw new Error(`casadoc.json: ${k} dev'essere un elenco di nomi di funzioni, come ["caselle"]`);
  const quando = (x) => typeof x === "string" && /^\d{4}-\d\d-\d\dT/.test(x) && !isNaN(Date.parse(x));
  const elenco = (nome, cartella, controlla) => {
    if (m[nome] == null) return;
    if (!Array.isArray(m[nome])) throw new Error(`casadoc.json: ${nome} dev'essere un elenco`);
    const id = new Set(), file = new Set();
    for (const x of m[nome]) {
      if (!x || typeof x !== "object" || Array.isArray(x)) throw new Error(`casadoc.json: ogni voce di ${nome} è un oggetto`);
      if (typeof x.id !== "string" || !/^[A-Za-z0-9][A-Za-z0-9-]{0,63}$/.test(x.id) || id.has(x.id)) throw new Error(`casadoc.json: ${nome}: id mancante, non valido o ripetuto`);
      id.add(x.id);
      if (typeof x.file !== "string" || !x.file.startsWith(`${cartella}/`) || file.has(x.file.toLowerCase())) throw new Error(`casadoc.json: ${nome} ${x.id}: file come «${cartella}/<nome>», uno per voce`);
      file.add(x.file.toLowerCase());
      titolo(x.titolo, `: ${nome} ${x.id}`);
      controlla(x);
    }
  };
  elenco("audio", "audio", (x) => {
    if (!quando(x.inizio)) throw new Error(`casadoc.json: audio ${x.id}: inizio come 2026-12-21T10:00:00+01:00`);
    if (!Number.isFinite(x.durata_s) || x.durata_s < 0) throw new Error(`casadoc.json: audio ${x.id}: durata_s in secondi, da 0`);
  });
  elenco("allegati", "attachments", (x) => {
    if (typeof x.tipo !== "string" || !/^[a-z]+\/[A-Za-z0-9][A-Za-z0-9.+_-]{0,100}$/.test(x.tipo)) throw new Error(`casadoc.json: allegati ${x.id}: tipo MIME come «application/pdf»`);
    if (!Number.isInteger(x.dimensione) || x.dimensione < 0) throw new Error(`casadoc.json: allegati ${x.id}: dimensione in byte`);
    if (!quando(x.aggiunto)) throw new Error(`casadoc.json: allegati ${x.id}: aggiunto come 2026-12-21T10:00:00+01:00`);
  });
  return m;
}

// cose che si vedranno come testo semplice: avvisi, non errori
export function avvisi(testo, immagini) {
  const fuori = [];
  testo.split(/\r?\n/).forEach((riga, i) => {
    if (/<\/?[a-zA-Z][^>]*>/.test(riga)) fuori.push(`riga ${i + 1}: HTML, si vedrà come testo`);
    for (const m of riga.matchAll(/(!?)\[[^\]\n]*\]\(([^)\s]+)\)/g)) {
      if (m[1] && (!/^images\//.test(m[2]) || !immagini.has(m[2].slice("images/".length))))
        fuori.push(`riga ${i + 1}: immagine «${m[2]}» non nell'archivio, si vedrà il testo alternativo`);
      if (!m[1] && !/^(https?:\/\/|mailto:)/i.test(m[2])) fuori.push(`riga ${i + 1}: collegamento «${corto(m[2])}» non ammesso, si vedrà solo il testo`);
    }
  });
  return fuori;
}

// ---------------------------------------------------------------- crea

export function crea({ testo = null, visita = null, titolo, data = null, tipologia = null, immagini = new Map(), allegati = new Map(), adesso = new Date() }) {
  if ((tipologia === "visita") !== (visita != null)) throw new Error("--tipologia visita: serve un visit.json, e solo lì");
  if (visita != null) {
    visita = visita.replace(/^\uFEFF/, "");
    let version;
    try { version = JSON.parse(visita)?.version; } catch { throw new Error("visit.json: JSON non valido"); }
    if (version !== 2) throw new Error("visit.json: version 2, le visite nuove si scrivono così");
  }
  if (data != null && !validDate(data)) throw new Error("--data: aaaa-mm-gg, come 2026-11-16");
  for (const nome of immagini.keys()) if (!NOME_IMMAGINE.test(nome) || nome.includes("..")) throw new Error(`immagine «${nome}»: nome non ammesso (lettere, cifre, . _ -; .jpg, .png, .webp)`);
  const iso = adesso.toISOString().replace(/\.\d{3}Z$/, "Z");
  // nell'archivio gli allegati si chiamano col loro id: il nome vero (con spazi e accenti) è il titolo
  const elenco = [...allegati].sort(([a], [b]) => a.localeCompare(b)).map(([nome, dati]) => {
    const id = randomUUID(), est = /^\.[A-Za-z0-9]{1,10}$/.test(extname(nome)) ? extname(nome).toLowerCase() : "";
    return { voce: { id, file: `attachments/${id}${est}`, titolo: basename(nome, extname(nome)), tipo: MIME[est] ?? "application/octet-stream", dimensione: dati.length, aggiunto: iso }, dati };
  });
  const manifesto = { formato: "casadoc", versione: VERSIONE, tipologia: tipologia ?? "appunti", titolo: titolo.trim(), ...(data ? { data } : {}), lingua: "it",
    creato: iso, modificato: iso, ...(elenco.length ? { allegati: elenco.map((x) => x.voce) } : {}) };
  const tar = writeTar([
    { name: "casadoc.json", data: Buffer.from(JSON.stringify(manifesto, null, 2) + "\n", "utf8") },
    ...(visita == null ? [] : [{ name: "visit.json", data: Buffer.from(visita, "utf8") }]),
    ...(testo == null ? [] : [{ name: "testo.md", data: Buffer.from(testo.replace(/^\uFEFF/, ""), "utf8") }]),
    ...[...immagini].sort(([a], [b]) => a.localeCompare(b)).map(([nome, dati]) => ({ name: `images/${nome}`, data: dati })),
    ...elenco.map((x) => ({ name: x.voce.file, data: x.dati })),
  ], adesso);
  const best = tar.length < BEST_FROM;
  const file = Buffer.concat([MAGIC, Buffer.from([CONTAINER_VERSION]), brotliCompressSync(tar, { params: {
    [constants.BROTLI_PARAM_QUALITY]: best ? 11 : 5, [constants.BROTLI_PARAM_LGWIN]: best ? 24 : 22, [constants.BROTLI_PARAM_SIZE_HINT]: tar.length } })]);
  apri(file);   // lo stesso controllo dell'apertura: un file che un lettore rifiuterebbe non esce
  return file;
}

// ---------------------------------------------------------------- riga di comando

function argomenti(lista) {
  const o = { posizionali: [] };
  for (let i = 0; i < lista.length; i++) {
    const a = lista[i];
    if (a === "-o" || a === "--uscita") o.uscita = lista[++i];
    else if (a.startsWith("--")) o[a.slice(2)] = lista[++i];
    else o.posizionali.push(a);
  }
  return o;
}

const USO = `Uso:
  node casadoc.mjs crea <testo.md> --titolo "…" [--data aaaa-mm-gg] [--tipologia appunti] [--immagini <cartella>] [--allegati <cartella>] -o <file.casadoc>
  node casadoc.mjs crea <visit.json> --tipologia visita --titolo "…" [--data aaaa-mm-gg] [--testo <testo.md>] -o <file.casadoc>
  node casadoc.mjs verifica <file.casadoc>`;

// i file di una cartella (senza sottocartelle), nome → contenuto
const fileDi = (cartella) => new Map(readdirSync(cartella).sort().filter((n) => statSync(join(cartella, n)).isFile()).map((n) => [n, readFileSync(join(cartella, n))]));

function principale(lista) {
  const [comando, ...resto] = lista;
  const o = argomenti(resto);
  if (comando === "crea") {
    const [sorgente] = o.posizionali;
    if (!sorgente || !o.titolo || !o.uscita) throw new Error(USO);
    const leggi = (nome) => { try { return utf8(readFileSync(nome), nome); } catch (e) { throw e.code === "ENOENT" ? new Error(`${nome}: non c'è`) : e; } };
    const visita = o.tipologia === "visita" ? leggi(sorgente) : null, testo = visita == null ? leggi(sorgente) : o.testo ? leggi(o.testo) : null;
    const immagini = o.immagini ? fileDi(o.immagini) : new Map(), allegati = o.allegati ? fileDi(o.allegati) : new Map();
    for (const nome of immagini.keys()) if (!/\.(jpg|png|webp)$/i.test(nome)) { console.warn(`salto ${nome}: solo .jpg, .png, .webp`); immagini.delete(nome); }
    const file = crea({ testo, visita, titolo: o.titolo, data: o.data ?? null, tipologia: o.tipologia ?? null, immagini, allegati });
    writeFileSync(o.uscita, file);
    for (const a of avvisi(testo ?? "", immagini)) console.warn(`avviso: ${a}`);
    console.log(`${o.uscita}: casadoc «${o.titolo.trim()}», ${immagini.size} immagini, ${allegati.size} allegati, ${(file.length / 1024).toFixed(1)} kB`);
    return 0;
  }
  if (comando === "verifica") {
    const [file] = o.posizionali;
    if (!file) throw new Error(USO);
    const c = apri(readFileSync(file)), m = c.manifesto;
    for (const a of avvisi(c.testo ?? "", c.immagini)) console.warn(`avviso: ${a}`);
    const ignote = (m.richiede ?? []).filter((x) => !KNOWN_FEATURES.includes(x));
    if (ignote.length) console.warn(`avviso: richiede funzioni sconosciute (${ignote.join(", ")}): si aprirà in sola lettura`);
    console.log(`${basename(file)}: casadoc valido, versione ${m.versione}, tipologia ${m.tipologia ?? "appunti"}, «${m.titolo}»${m.data ? ` del ${m.data}` : ""}, `
      + `${c.testo == null ? "senza testo" : `testo di ${c.testo.length} caratteri`}, ${c.immagini.size} immagini, ${m.audio?.length ?? 0} registrazioni, ${c.allegati.size} allegati`);
    if (c.visita) {
      for (const a of sourceWarnings(c.visita, m.audio?.length ?? 0)) console.warn(`avviso: visit.json: ${a}`);
      const n = (k) => c.visita[k]?.length ?? 0;
      const sections = c.visita.version === 1 ? ["medicines", "vaccinations", "works"].filter(n).length : n("sections");
      console.log(`visita, versione ${c.visita.version}: ${n("turns")} interventi di ${n("people")} persone, ${n("notes")} appunti, ${n("todos")} cose da fare, ${sections} sezioni, `
        + `${Object.keys(c.visita.listening ?? {}).length} copie per l'ascolto`);
    }
    if (c.video) {
      for (const a of videoWarnings(c.video, m.allegati ?? [], c.immagini)) console.warn(`avviso: video.json: ${a}`);
      const length = c.video.clips.reduce((n, x) => n + x.end - x.start, 0) / 1e6;
      console.log(`video, versione ${c.video.version}: ${c.video.clips.length} pezzi, ${length.toFixed(1)} secondi, ${c.video.titles?.length ?? 0} scritte, ${c.video.sounds?.length ?? 0} audio`);
    }
    return 0;
  }
  throw new Error(USO);
}

/** La riga di comando; restituisce solo l'esito, i messaggi li scrive. */
export function run(lista) {
  try {
    return principale(lista);
  } catch (e) {
    console.error(e.message.startsWith("Uso:") ? e.message : `casadoc: ${e.message}`);
    return 1;
  }
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) process.exitCode = run(process.argv.slice(2));
