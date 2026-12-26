"""Immagini e nomi dei file di prova per le guide animate, dagli stessi disegni e testi delle schermate dello Store (tools/screenshots).

Uso, dalla radice: python tools/guides/media.py. Scrive src/main/assets/guides/img/*.webp e data/demo/<it|en>.json; le altre lingue usano
i nomi inglesi. Le immagini sono piccole: tutte le guide insieme devono stare sotto 1 MB.
"""
import io
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "screenshots"))
import paint  # noqa: E402
import texts  # noqa: E402

OUT = ROOT / "src" / "main" / "assets" / "guides"

# nome dell'immagine → disegno e seme (gli stessi delle schermate dello Store)
PICTURES = {"lighthouse": (paint.lighthouse, 3), "lake": (paint.lake, 21), "aurora": (paint.aurora, 33), "dunes": (paint.dunes, 42),
            "mountains": (paint.mountains, 11), "meadow": (paint.meadow, 57)}


def main():
    (OUT / "img").mkdir(parents=True, exist_ok=True)
    for name, (draw, seed) in PICTURES.items():
        b = io.BytesIO()
        draw(1200, 1600, seed).resize((360, 480)).save(b, "WEBP", quality=70)
        (OUT / "img" / f"{name}.webp").write_bytes(b.getvalue())
        print(name, len(b.getvalue()))
    (OUT / "data" / "demo").mkdir(parents=True, exist_ok=True)
    for tag, t in (("it", texts.IT), ("en", texts.EN)):
        demo = {key: t[key] for key in ("names", "artist", "parts", "form", "book_title", "book_author", "costs", "recipe")}
        demo["chapters"] = [{"title": title, "text": text} for title, text in t["chapters"]]
        demo["documents"] = [{k: d[k] for k in ("title", "date", "text", "recording", "attachment") if k in d} for d in t["documents"]]
        (OUT / "data" / "demo" / f"{tag}.json").write_text(json.dumps(demo, ensure_ascii=False) + "\n", "utf8")


if __name__ == "__main__":
    main()
