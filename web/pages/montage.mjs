// La parte dei video del telefono finto: i comandi letti dai sorgenti, un montaggio di prova e il minimo di quello che ogni comando gli fa.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { randomUUID } from "node:crypto";

const root = fileURLToPath(new URL("../../src/main/java/net/maxeo/casadoc/", import.meta.url));
const code = (path) => readFileSync(root + path, "utf8");
const DAY = 86_400_000_000;
const NUMBERS = { DAY, "-DAY": -DAY, "Speed.MIN": 0.25, "Speed.MAX": 4, "Edits.SHORTEST": 100_000, "Fades.MAX": 10_000_000 };

/** I comandi del montaggio come li dà `commands`, compresi quelli che si danno solo dal telefono. */
export function videoCommands(entries) {
  const choices = { SHAPE: entries("video/Pose.kt", "VideoShape"), TRANSITION: entries("video/VideoProject.kt", "TransitionKind"), KIND: entries("video/VideoProject.kt", "EffectKind"), LAYOUT: entries("video/PairLook.kt", "PairLayout"), FRAME: entries("video/PairLook.kt", "PairShape"), BORDER: entries("video/PairLook.kt", "PairBorder") };
  const text = code("studio/VideoCommands.kt");
  const number = (x) => NUMBERS[x] ?? +x.replace(/_|[fL]$/g, "");
  const fields = {};
  for (const [, id, kind, name, rest] of text.matchAll(/val ([A-Z_]+) = Field\.?(\w*)\("(\w+)"(.*)/g)) {
    const f = { name, kind: kind || name, optional: /\.maybe\(\)$/.test(rest) };
    const range = /, (-?[\w.]+?)\.\.(-?[\w.]+)\)/.exec(rest);
    if (kind === "time") Object.assign(f, { from: 0, to: DAY });
    if (range && ["time", "number", "whole"].includes(kind)) Object.assign(f, { from: number(range[1]), to: number(range[2]) });
    if (kind === "text" || kind === "ids") f.most = +/, (\d+)/.exec(rest)[1];
    if (kind === "choice") f.of = choices[id];
    if (kind === "data") f.kind = /, "(\w+)"/.exec(rest)[1];
    fields[id] = f;
  }
  for (const [, id, from] of text.matchAll(/val ([A-Z_]+) = ([A-Z_]+)\.maybe\(\)/g)) fields[id] = { ...fields[from], optional: true };
  const out = [...text.matchAll(/= command\("([\w-]+)"([^{]*)\) \{/g)].map(([, name, rest]) => ({
    do: name, live: rest.includes("live = true"),
    fields: rest.split(", ").filter((x) => /^[A-Z]/.test(x)).map((x) => {
      const f = fields[x.replace(".maybe()", "")];
      if (!f) throw new Error(`campo non letto: ${x}`);
      return { ...f, ...(x.includes(".maybe()") && { optional: true }) };
    }),
  }));
  const rules = code("webedit/BrowserCommands.kt");
  const allowed = [.../val video = setOf\(([\s\S]*?)\)/.exec(rules)[1].matchAll(/"([\w-]+)"/g)].map((x) => x[1]);
  const phone = Object.fromEntries([.../val videoNot = mapOf\((.*)\)/.exec(rules)[1].matchAll(/"([\w-]+)" to PhoneOnly\.(\w+)/g)].map((x) => [x[1], x[2].toLowerCase()]));
  const lost = [...allowed, ...Object.keys(phone)].filter((x) => out.every((c) => c.do !== x));
  if (lost.length || out.some((c) => !allowed.includes(c.do) && !phone[c.do])) throw new Error(`comandi non letti: ${lost}`);
  return out.map((c) => ({ ...c, ...(phone[c.do] && { phone: phone[c.do] }) }));
}

const KINDS = code("video/Zones.kt").match(/enum class ZoneShape \{([^}]*)/)[1].split(",").map((x) => x.trim());
const key = (k) => Number.isInteger(k.at) && [k.x, k.y, k.scale, k.turn].every(Number.isFinite);
const shaped = (z) => KINDS.includes(z.shape) && z.points.length % 2 === 0 && z.points.length >= 2 && z.points.every(Number.isFinite) && z.keys.length > 0 && z.keys.every(key) && new Set(z.keys.map((k) => k.at)).size === z.keys.length;
/** Come si controllano i valori che hanno solo i video. */
export const VIDEO_FITS = {
  time: (v, f) => Number.isInteger(v) && v >= f.from && v <= f.to,
  effect: (v) => typeof v?.kind === "string" && (v.amount == null || Number.isFinite(v.amount)) && (v.kind !== "GRADE" || v.grade.length > 0) && !("start" in v && !Number.isInteger(v.start)),
  look: (v) => ["INSET", "HALVES", "FIRST", "SECOND"].includes(v?.layout) && [v.x, v.y, v.size, v.split, v.tilt, v.first.x, v.first.zoom, v.other.y].every(Number.isFinite),
  zones: (v) => Array.isArray(v) && v.length <= 8 && v.every((z) => z.id && Number.isInteger(z.start) && Number.isInteger(z.end) && z.end > z.start && ["COVER", "PIXELS", "BLUR"].includes(z.kind) && shaped(z)),
  keep: (v) => shaped(v) && Number.isFinite(v.soft),
  style: (v) => Number.isFinite(v?.size) && Number.isInteger(v.color) && ["NONE", "SHADOW", "BOX"].includes(v.back) && typeof v.bold === "boolean" && ["LEFT", "CENTER", "RIGHT"].includes(v.align),
};

const S = 1_000_000;
const framing = () => ({ x: 0.5, y: 0.5, zoom: 1 });
export const LOOK = () => ({ layout: "INSET", x: 0.78, y: 0.28, swapped: false, shape: "TALL", size: 0.32, corner: 0, border: "WHITE", first: framing(), other: framing(), split: 0.5, tilt: 0 });
const sound = () => ({ gain: 0, muted: false, clean: false, voice: false });
const clip = (id, file, start, end, more) => ({ id, file, start, end, still: false, effects: [], sound: sound(), ...more });
const FILE = (name, length, more) => ({ name, length, photo: false, audio: true, width: 1920, height: 1080, ...more });

/** Il montaggio di prova. */
export const montage = () => ({
  version: 1, id: "91ab", name: "Gita al faro", changed: 1,
  clips: [clip("uno", "f1", 0, 5 * S), clip("due", "f2", S, 7 * S, { second: { file: "f3", offset: 0, ...LOOK(), moves: [] } }), clip("foto", "f4", 0, 3 * S, { still: true }), clip("tre", "f1", 6 * S, 10 * S)],
  overlays: [clip("sopra", "f3", 0, 3 * S, { at: S, ...LOOK(), moves: [] })],
  titles: [{ id: "scritta", text: "Il faro", start: S / 2, end: 3.5 * S, x: 0.5, y: 0.8 }],
  sounds: [{ id: "musica", file: "f5", at: 0, start: 0, end: 12 * S, gain: -6, duck: true }],
  hiddenFirst: false, hiddenSecond: false, mutedFirst: false,
});
export const FILES = { f1: FILE("faro.mp4", 20 * S), f2: FILE("mare.mp4", 12 * S), f3: FILE("frontale.mp4", 15 * S, { width: 1080, height: 1920 }), f4: { name: "barca.jpg", photo: true, audio: false, width: 4000, height: 3000 }, f5: { name: "onde.mp3", photo: false, audio: true, length: 60 * S } };

export const lengthOf = (c) => Math.floor(((c.end - c.start) * 1000) / Math.round((c.speed ?? 1) * 1000));
export const total = (p) => p.clips.reduce((a, c) => a + lengthOf(c), 0);
const copy = (x) => structuredClone(x);

/** Fa [o] al montaggio [p]; [phone] tiene quello che si è copiato e i file. */
export function make(phone, p, o) {
  const start = (c) => p.clips.slice(0, p.clips.indexOf(c)).reduce((a, x) => a + lengthOf(x), 0);
  const x = [...p.clips, ...p.overlays].find((y) => y.id === o.piece);
  const s = p.sounds.find((y) => y.id === o.sound);
  const title = p.titles.find((y) => y.id === o.title);
  const under = () => p.clips.find((c) => o.at >= start(c) && o.at < start(c) + lengthOf(c));
  const set = (to, names) => { for (const n of names) if (n in o) to[n] = o[n]; };
  const cut = (c, at) => {
    const i = p.clips.indexOf(c);
    const time = c.start + Math.round((at - start(c)) * (c.speed ?? 1));
    if (time <= c.start || time >= c.end) return;
    p.clips.splice(i, 1, { ...copy(c), end: time }, { ...copy(c), id: randomUUID(), start: time, transition: undefined });
    return p.clips[i + 1];
  };
  /** Divide il pezzo [y] all'istante [at], e dà la seconda parte. */
  const halve = (y, at) => {
    if (y.at == null) return cut(y, at);
    const time = y.start + Math.round((at - y.at) * (y.speed ?? 1));
    p.overlays.push({ ...copy(y), id: randomUUID(), at, start: time });
    y.end = time;
    return p.overlays.at(-1);
  };
  /** Cambia l'aspetto di tutto il pezzo, o della parte da `at` in poi. */
  const looks = (change) => {
    const y = o.at == null ? x : halve(x, o.at);
    const to = y.second ?? y;
    for (const l of [to, ...(to.moves ?? []).map((m) => m.look)]) change(l);
  };
  const between = () => p.clips.filter((c) => start(c) < o.to && start(c) + lengthOf(c) > o.from);
  const file = (at) => {
    const id = `f${Object.keys(phone.files).length + 1}`;
    const name = at.split("/").at(-1);
    phone.files[id] = /\.(jpg|png)$/.test(name) ? { ...FILES.f4, name } : FILE(name, 30 * S);
    return id;
  };
  const own = () => (o.second ? x.second : x);
  const other = (k) => { p[k] = o.on ? (p[k] ?? []).filter((n) => n !== o.track) : [...new Set([...(p[k] ?? []), o.track])]; };
  switch (o.do) {
    case "rename": p.name = o.name; return;
    case "shape": o.shape ? (p.shape = o.shape) : delete p.shape; return;
    case "fill": p.fill = o.on; return;
    case "ends": return set(p, ["fadeIn", "fadeOut"]);
    case "show-track": return o.track ? other("hiddenTracks") : void (p.hiddenFirst = !o.on);
    case "hear-track": return o.track ? other("mutedTracks") : void (p.mutedFirst = !o.on);
    case "hear-sounds": return other("mutedSounds");
    case "split": {
      if (x?.at == null) return cut(x ?? under(), o.at);
      halve(x, o.at);
      return;
    }
    case "delete": for (const at of [o.to, o.from]) { const c = p.clips.find((y) => at > start(y) && at < start(y) + lengthOf(y)); if (c) cut(c, at); } p.clips = p.clips.filter((c) => !between().includes(c)); return;
    case "remove": p.clips = p.clips.filter((y) => y !== x); p.overlays = p.overlays.filter((y) => y !== x); return;
    case "copy": phone.copied = copy(between()); return;
    case "copy-piece": phone.copied = copy(x); return;
    case "paste": Array.isArray(phone.copied) ? p.clips.push(...phone.copied.map((c) => ({ ...c, id: randomUUID() }))) : p.overlays.push({ ...phone.copied, id: randomUUID(), at: o.at, track: 2 }); phone.copied = null; return;
    case "trim": case "trim-sound": {
      const y = x ?? s;
      const most = phone.files[y.file].length ?? DAY;
      const was = y.start;
      if (o.end) y.end = Math.min(most, Math.max(y.start + 100_000, o.time));
      else y.start = Math.max(0, Math.min(y.end - 100_000, o.time));
      if (y.at != null) y.at = Math.max(0, y.at + y.start - was);
      return;
    }
    case "move": {
      if (x.at == null && o.track === 0) {
        const at = o.at;
        const before = p.clips.filter((c) => c !== x && start(c) + lengthOf(c) / 2 < at);
        p.clips = [...before, x, ...p.clips.filter((c) => c !== x && !before.includes(c))];
        return;
      }
      if (x.at == null) {
        const at = start(x);
        p.clips.splice(p.clips.indexOf(x), 1);
        p.overlays.push({ ...x, at, ...LOOK(), moves: [], ...(o.track > 1 && { track: o.track }) });
      } else if (o.track === 0) {
        p.overlays.splice(p.overlays.indexOf(x), 1);
        const { at, layout, moves, track, ...c } = x;
        p.clips.push(c);
      } else Object.assign(x, { at: o.at ?? x.at, track: o.track });
      return;
    }
    case "lift": { const at = start(x); p.clips.splice(p.clips.indexOf(x), 1); p.overlays.push({ ...x, at, ...LOOK(), layout: "SECOND", moves: [], track: 2 }); return; }
    case "turn": x.turn = ((x.turn ?? 0) + 90) % 360; return;
    case "mirror": x.mirror = !x.mirror; return;
    case "speed": x.speed = o.speed; return;
    case "transition": o.kind ? (x.transition = { kind: o.kind, length: o.length ?? S }) : delete x.transition; return;
    case "freeze": { const c = under(); cut(c, o.at); p.clips.splice(p.clips.indexOf(c) + 2, 0, clip(randomUUID(), file("fermo.jpg"), 0, 3 * S, { still: true })); return; }
    case "effect": case "add-effect": case "remove-effect": {
      const kind = o.effect.kind ?? o.effect;
      const over = p.overlays.find((y) => y.id === o.over);
      for (const c of over ? [over] : between()) {
        const at = c.at ?? start(c);
        const [a, b] = [Math.max(at, o.from), Math.min(at + lengthOf(c), o.to)].map((v) => c.start + Math.round((v - at) * (c.speed ?? 1)));
        c.effects = c.effects.filter((e) => e.kind !== kind);
        if (o.do !== "remove-effect") c.effects.push({ ...o.effect, start: a, end: b });
      }
      return;
    }
    case "improve": x.effects.push({ kind: "GRADE", start: x.start, end: x.end, grade: [{ kind: "light", light: 0.1, contrast: 0.1, shadows: 0, highlights: 0, saturation: 0, warmth: 0 }] }); return;
    case "sound": for (const c of between()) set(c.sound, ["gain", "muted", "clean", "voice"]); return;
    case "piece-sound": return set(x.sound, ["gain", "muted", "clean", "voice"]);
    case "add-sound": p.sounds.push({ id: randomUUID(), file: file(o.file), at: o.at, start: 0, end: 5 * S, gain: 0, duck: true, track: 2 }); return;
    case "music": return set(s, ["gain", "duck", "clean", "voice", "fadeIn", "fadeOut"]);
    case "place-sound": s.at = o.at; return;
    case "move-sound": Object.assign(s, { track: o.track, at: o.at ?? s.at }); return;
    case "split-sound": { const time = s.start + o.at - s.at; p.sounds.push({ ...copy(s), id: randomUUID(), at: o.at, start: time }); s.end = time; return; }
    case "remove-sound": p.sounds = p.sounds.filter((y) => y !== s); return;
    case "look": {
      const plain = (v) => JSON.stringify(v);
      return looks((l) => { for (const k of Object.keys(o.look)) if (plain(o.look[k]) !== plain(o.was[k])) l[k] = copy(o.look[k]); });
    }
    case "layout": return looks((l) => { l.layout = o.layout; });
    case "frame": return looks((l) => { l.shape = o.frame; });
    case "border": return looks((l) => { l.border = o.border; });
    case "swap": return looks((l) => { l.swapped = !l.swapped; });
    case "reset-look": return looks((l) => Object.assign(l, LOOK(), { layout: o.layout }));
    case "split-looks": for (const [i, m] of [...(x.second ?? x).moves].entries().toArray().reverse()) if (m.at > x.start && m.at < x.end && (x.second ?? x).moves[i - 1]?.at >= m.at - 1) halve(x, (x.at ?? start(x)) + m.at - x.start); return;
    case "separate": { const two = x.second; delete x.second; p.clips.splice(p.clips.indexOf(x) + 1, 0, clip(randomUUID(), two.file, x.start, x.end)); return; }
    case "zones": o.zones.length ? (own().zones = o.zones) : delete own().zones; return;
    case "keep": o.keep ? (own().keep = o.keep) : delete own().keep; return;
    case "patch-edge": x.patches.find((y) => y.id === o.patch)[o.end ? "end" : "start"] = o.time; return;
    case "patch-nudge": x.patches.find((y) => y.id === o.patch)[o.end ? "end" : "start"] += o.by; return;
    case "remove-patch": x.patches = x.patches.filter((y) => y.id !== o.patch); return;
    case "photo-original": delete x.made; return;
    case "add-text": p.titles.push({ id: randomUUID(), text: o.text, start: o.at, end: o.at + (o.length ?? 3 * S), x: 0.5, y: 0.5 }); return;
    case "text": {
      set(title, ["text", "x", "y"]);
      if (o.length) title.end = title.start + o.length;
      if (o.style) for (const y of title.caption ? p.titles.filter((z) => z.caption) : [title]) y.style = o.style;
      return;
    }
    case "remove-text": p.titles = p.titles.filter((y) => y !== title); return;
    case "add-captions": for (let i = 0; i < 4; i++) p.titles.push({ id: randomUUID(), text: `Riga ${i + 1}`, start: i * 2 * S, end: (i * 2 + 1.5) * S, x: 0.5, y: 0.88, caption: true }); return;
    case "remove-captions": p.titles = p.titles.filter((y) => !y.caption); return;
    case "add": for (const f of o.files) { const id = file(f); p.clips.push(clip(randomUUID(), id, 0, 3 * S, phone.files[id].photo ? { still: true } : {})); } return;
    case "relink": { const name = o.file.split("/").at(-1); phone.files[o.missing] = { ...FILE(name, 20 * S) }; return; }
    case "remove-missing": p.clips = p.clips.filter((c) => c.file !== o.missing); return;
  }
  throw new Error(o.do);
}

const format = (name, group, extension, more) => ({ name, group, extension, possible: true, bytes: 12_000_000, ...more });
export const formats = (p, light) => ({
  missing: false,
  formats: [["MP4", "mp4"], ["MP4_SMALL", "mp4"], ["MKV", "mkv"], ["WEBM", "webm"]].map(([n, e]) => format(n, "VIDEO", e, { width: 1920, height: 1080, plain: false, sdr: false, bytes: light ? 6_000_000 : 12_000_000 }))
    .concat(total(p) <= 30 * S ? format("GIF", "VIDEO", "gif", { width: 480, height: 270 }) : [], ["M4A", "MP3", "OPUS", "FLAC", "WAV"].map((n) => format(n, "SOUND", n.toLowerCase())),
      ["XMEML", "FCPXML", "OTIO"].map((n) => format(n, "PROJECT", "zip", { losses: [{ name: "Effetti sull’immagine", count: 2 }] }))),
});
