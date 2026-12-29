"""Conta i volti trovati, persi e inventati e disegna i riquadri (README.md). Serve Pillow.
In --truth, per ogni foto (senza estensione), i centri dei volti in frazioni e una nota: {"foto": [[0.36, 0.2, ""], [0.9, 0.5, "profilo"]]}.
"--ignore foto:sinistra,sopra,destra,sotto" segna una zona di volti lontani che non si contano ne' trovati ne' inventati."""
import argparse
import collections
import json
import pathlib

from PIL import Image, ImageDraw

a = argparse.ArgumentParser(description=__doc__)
a.add_argument("engines", nargs="+")
a.add_argument("--photos", type=pathlib.Path, required=True)
a.add_argument("--results", type=pathlib.Path, required=True)
a.add_argument("--truth", type=pathlib.Path, required=True)
a.add_argument("--ignore", action="append", default=[])
a.add_argument("--out", type=pathlib.Path)
a.add_argument("--side", type=int, default=500)
a = a.parse_args()

truth = json.loads(a.truth.read_text(encoding="utf-8"))
ignore = collections.defaultdict(list)
for z in a.ignore:
    ignore[z.split(":")[0]].append([float(v) for v in z.split(":")[1].split(",")])
pictures = collections.defaultdict(list)
for e in a.engines:
    total, found, invented, far, lost = collections.Counter(), collections.Counter(), [], 0, []
    for row in json.loads((a.results / e / "report.json").read_text(encoding="utf-8"))["photos"]:
        name = row["photo"].rsplit(".", 1)[0]
        left = [tuple(t) for t in truth.get(name, [])]
        photo = Image.open(a.photos / row["photo"]).convert("RGB")
        photo.thumbnail((a.side, a.side))
        d = ImageDraw.Draw(photo)
        for x, y, note in left:
            total[note or "di fronte"] += 1
        for f in sorted(row["faces"], key=lambda f: -f[4]):
            inside = [t for t in left if f[0] <= t[0] <= f[2] and f[1] <= t[1] <= f[3]]
            # un riquadro enorme che contiene per caso un volto non vale
            w, h = f[2] - f[0], f[3] - f[1]
            cx, cy = (f[0] + f[2]) / 2, (f[1] + f[3]) / 2
            near = min(inside, key=lambda t: abs(t[0] - cx) + abs(t[1] - cy), default=None)
            box = [f[0] * photo.width, f[1] * photo.height, f[2] * photo.width, f[3] * photo.height]
            if near and abs(near[0] - cx) < w * .45 and abs(near[1] - cy) < h * .45:
                left.remove(near)
                found[near[2] or "di fronte"] += 1
                colour = "lime"
            elif any(z[0] <= cx <= z[2] and z[1] <= cy <= z[3] for z in ignore[name]):
                far += 1
                colour = "cyan"
            else:
                invented.append(name)
                colour = "red"
            d.rectangle(box, outline=colour, width=3)
        for x, y, note in left:
            lost.append(f"{name}{' ' + note if note else ''}")
            r = 9
            d.ellipse([x * photo.width - r, y * photo.height - r, x * photo.width + r, y * photo.height + r], outline="yellow", width=3)
        pictures[name].append(photo)
    print(f"{e}: trovati {sum(found.values())} su {sum(total.values())} ("
          + ", ".join(f"{k} {found[k]}/{total[k]}" for k in total) + f"); inventati {len(invented)} {dict(collections.Counter(invented))}; lontani {far}")
    print("   persi:", dict(collections.Counter(lost)))
if a.out:
    names = [n for n in sorted(pictures)]
    g = 6
    sheet = Image.new("RGB", (len(a.engines) * (a.side + g), 20 + sum(pictures[n][0].height + g for n in names)), "white")
    d, y = ImageDraw.Draw(sheet), 20
    for i, e in enumerate(a.engines):
        d.text((i * (a.side + g) + 4, 4), e, fill="black")
    for n in names:
        for i, c in enumerate(pictures[n]):
            sheet.paste(c, (i * (a.side + g), y))
        y += pictures[n][0].height + g
    sheet.save(a.out)
