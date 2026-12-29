"""Le maschere su un fondo di colore forte, affiancate, per giudicarle guardandole (README.md). Serve Pillow.
Di ogni motore si vede il primo risultato e, se c'e' una pennellata in taps.json, anche quello corretto."""
import argparse
import json
import pathlib

from PIL import Image, ImageDraw, ImageFont

a = argparse.ArgumentParser(description=__doc__)
a.add_argument("engines", nargs="+")
a.add_argument("--photos", type=pathlib.Path, required=True)
a.add_argument("--results", type=pathlib.Path, required=True)
a.add_argument("--out", type=pathlib.Path, required=True)
a.add_argument("--only", help="solo le foto il cui nome contiene una di queste parole, separate da virgole")
a.add_argument("--side", type=int, default=420)
a.add_argument("--colour", default="#ff00ff")
a.add_argument("--marks", action="store_true", help="segna il tocco e la pennellata sulla foto")
a = a.parse_args()

taps = json.loads((a.photos / "taps.json").read_text(encoding="utf-8")) if (a.photos / "taps.json").exists() else {}
photos = [p for p in sorted(a.photos.iterdir()) if p.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp"}
          and (not a.only or any(w in p.name for w in a.only.split(",")))]
columns = [(e, s) for e in a.engines for s in ("", ".fix") if not s or any((a.results / e / f"{p.stem}{s}.png").exists() for p in photos)]
font = ImageFont.load_default(max(12, a.side // 22))
gap, head = 6, a.side // 12
rows = []
for p in photos:
    photo = Image.open(p).convert("RGB")
    small = photo.copy()
    small.thumbnail((a.side, a.side), Image.LANCZOS)
    cells = [small]
    if a.marks and p.name in taps:
        d, r = ImageDraw.Draw(small), a.side // 40
        x, y = taps[p.name]["tap"][0] * small.width, taps[p.name]["tap"][1] * small.height
        d.ellipse([x - r, y - r, x + r, y + r], fill="yellow", outline="black", width=2)
    for e, s in columns:
        f = a.results / e / f"{p.stem}{s}.png"
        if not f.exists():
            cells.append(None)
            continue
        mask = Image.open(f).convert("L").resize(photo.size, Image.BILINEAR)
        c = Image.composite(photo, Image.new("RGB", photo.size, a.colour), mask)
        c.thumbnail((a.side, a.side), Image.LANCZOS)
        cells.append(c)
    rows.append((p.stem, cells))
sheet = Image.new("RGB", ((len(columns) + 1) * (a.side + gap), head + sum(r[1][0].height + gap for r in rows)), "white")
d = ImageDraw.Draw(sheet)
for i, (e, s) in enumerate(columns):
    d.text(((i + 1) * (a.side + gap) + 4, 2), e + (" + pennellata" if s else ""), fill="black", font=font)
y = head
for name, cells in rows:
    for i, c in enumerate(cells):
        if c:
            sheet.paste(c, (i * (a.side + gap), y))
    d.text((4, y + 2), name, fill="white", font=font, stroke_width=2, stroke_fill="black")
    y += cells[0].height + gap
a.out.parent.mkdir(parents=True, exist_ok=True)
sheet.save(a.out)
