// Crea i casadoc di prova della libreria da <cartella>/library.json (lo scrive samples.py): testo, foto, registrazione, allegati, e il video da montare.
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { brotliCompressSync, constants } from "node:zlib";
import { apri, writeTar } from "../casadoc.mjs";

const root = process.argv[2];
const { documents, form, seconds, video } = JSON.parse(readFileSync(join(root, "library.json"), "utf8"));
mkdirSync(join(root, "Library"), { recursive: true });
documents.forEach((d, n) => {
  const id = (k) => `sample-${n}-${k}`, entries = [], at = `${d.date}T09:30:00+01:00`;
  const manifest = { formato: "casadoc", versione: 1, tipologia: "appunti", titolo: d.title, data: d.date, lingua: d.language, creato: at, modificato: at };
  if (d.photo) entries.push({ name: "images/photo.jpg", data: readFileSync(join(root, "photo.jpg")) });
  if (d.recording) {
    entries.push({ name: "audio/voice.ogg", data: readFileSync(join(root, "voice.ogg")) });
    manifest.audio = [{ id: id("voice"), file: "audio/voice.ogg", titolo: d.recording, inizio: at, durata_s: seconds }];
  }
  if (d.attachment) {
    const data = readFileSync(form);
    entries.push({ name: "attachments/form.pdf", data });
    manifest.allegati = [{ id: id("form"), file: "attachments/form.pdf", titolo: d.attachment, tipo: "application/pdf", dimensione: data.length, aggiunto: at }];
  }
  write(d.title, manifest, [{ name: "testo.md", data: Buffer.from(d.text) }, ...entries], at);
});

if (video) {
  const at = `${video.date}T09:30:00+01:00`, entries = [], attachments = [];
  for (const [id, [source, title, type]] of Object.entries(video.files)) {
    const data = readFileSync(join(video.folder, source)), file = `attachments/${source}`;
    entries.push({ name: file, data });
    attachments.push({ id, file, titolo: title, tipo: type, dimensione: data.length, aggiunto: at });
  }
  const manifest = { formato: "casadoc", versione: 1, tipologia: "video", usa: ["video"], richiede: ["tracce"], titolo: video.title, data: video.date, lingua: video.language,
    creato: at, modificato: at, allegati: attachments };
  write(video.title, manifest, [{ name: "testo.md", data: Buffer.from(`# ${video.title}\n`) }, { name: "video.json", data: Buffer.from(JSON.stringify(video.montage)) },
    { name: "images/cover.jpg", data: readFileSync(join(video.folder, "cover.jpg")) }, ...entries], at);
}

function write(title, manifest, entries, at) {
  const tar = writeTar([{ name: "casadoc.json", data: Buffer.from(JSON.stringify(manifest)) }, ...entries], new Date(at));
  const file = Buffer.concat([Buffer.from("CASADOC\0\x01", "latin1"), brotliCompressSync(tar, { params: { [constants.BROTLI_PARAM_QUALITY]: 5 } })]);
  apri(file);   // lo stesso controllo dell'app
  writeFileSync(join(root, "Library", `${title}.casadoc`), file);
}
