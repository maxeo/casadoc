"""Prepara i file di esempio che l'app propone di scaricare: samples-it.zip e samples-en.zip, otto file ciascuno, tutti inventati e disegnati qui.

    python pack.py <cartella>      →  <cartella>/samples-it.zip e <cartella>/samples-en.zip, con misura e SHA-256 da scrivere nell'app

Riusa il generatore delle schermate (tools/screenshots/samples.py): servono pillow, numpy, pypdf, playwright con Chrome, ffmpeg e node.
Gli zip si pubblicano in una release di GitHub a parte (samples-N): file cambiati vogliono un tag nuovo, mai sostituire quelli pubblicati."""
import hashlib
import io
import json
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "screenshots"))

import samples  # noqa: E402
from texts import TEXTS  # noqa: E402

# la lingua del pacchetto e i testi da cui viene
PACKS = {"it": "it-IT", "en": "en-US"}
WHEN = (2026, 12, 18, 9, 30, 0)
LIMIT = 5 * 1024 * 1024


def files(browser, t, lang, work):
    """Gli otto file, nome → byte."""
    n, out = t["names"], {}
    pictures = samples.photos()
    small = io.BytesIO()
    samples.Image.open(io.BytesIO(pictures["lighthouse"])).crop((0, 430, 1200, 1180)).save(small, "JPEG", quality=88)
    cover = work / "cover.jpg"
    samples.paint.aurora(900, 900, 35).save(cover, quality=88)

    # la nota: testo con caselle, foto, registrazione e il modulo già compilato fra gli allegati
    filled = work / "filled.pdf"
    samples.form(browser, t, filled)
    samples.sound(samples.voice(47), work / "voice.ogg", "-c:a", "libopus", "-b:a", "32k")
    (work / "photo.jpg").write_bytes(small.getvalue())
    note = t["documents"][0]
    (work / "library.json").write_text(json.dumps({"documents": [note], "form": str(filled), "seconds": 47}, ensure_ascii=False), "utf-8")
    subprocess.run(["node", str(HERE.parent / "screenshots" / "documents.mjs"), str(work)], check=True)
    out[f"{note['title']}.casadoc"] = (work / "Library" / f"{note['title']}.casadoc").read_bytes()

    blank = work / "blank.pdf"
    samples.form(browser, t, blank, filled=False)
    out[f"{n['form']}.pdf"] = blank.read_bytes()
    out[f"{n['lighthouse']}.jpg"] = pictures["lighthouse"]
    out[f"{n['lake']}.jpg"] = pictures["lake"]
    out[f"{n['book']}.epub"] = samples.epub(t, lang)
    out[f"{n['model']}.3mf"] = samples.three_mf(samples.lighthouse_parts(t["parts"]))
    song = work / "song.m4a"
    samples.sound(samples.song(), song, "-i", cover, "-map", "0:a", "-map", "1:v", "-c:v", "copy", "-disposition:v", "attached_pic", "-c:a", "aac", "-b:a", "96k",
                  "-metadata", f"title={n['song']}", "-metadata", f"artist={t['artist']}", "-fflags", "+bitexact", "-flags:a", "+bitexact")
    out[f"{n['song']}.m4a"] = song.read_bytes()
    out[f"{n['costs']}.csv"] = t["costs"].encode("utf-8")
    return out


def pack(entries):
    """Uno zip piatto, senza cartelle: i nomi in UTF-8 e la stessa data per tutti."""
    b = io.BytesIO()
    with zipfile.ZipFile(b, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in sorted(entries.items()):
            info = zipfile.ZipInfo(name, WHEN)
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, data)
    return b.getvalue()


def main(out):
    from playwright.sync_api import sync_playwright
    out.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as p, tempfile.TemporaryDirectory() as temp:
        browser = p.chromium.launch(channel="chrome")
        for lang, key in PACKS.items():
            work = Path(temp) / lang
            work.mkdir()
            data = pack(files(browser, TEXTS[key], lang, work))
            if len(data) > LIMIT:
                raise SystemExit(f"samples-{lang}.zip pesa {len(data)} byte, più di {LIMIT}")
            (out / f"samples-{lang}.zip").write_bytes(data)
            print(f"samples-{lang}.zip  {len(data)}  {hashlib.sha256(data).hexdigest()}")
        browser.close()


if __name__ == "__main__":
    main(Path(sys.argv[1]))
