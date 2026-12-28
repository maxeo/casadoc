"""Crea i file di prova che si vedono nelle schermate, in italiano e in inglese: tutto inventato e disegnato qui, niente dati veri.

    python samples.py <cartella>      →  <cartella>/it-IT/… e <cartella>/en-US/…: Phone/ va sul telefono, Library/ nella libreria

Le immagini di pictures/ (la scena della fotocamera e i filmati dell'editor) sono foto vere, ritagliate; il tramonto di cliff.jpg è fotoritocco:
autori e licenze stanno in src/main/assets/THIRD-PARTY-NOTICES.txt. Niente immagini fatte con l'IA: il Play Store le segnala.
Servono pillow, numpy, pypdf, playwright con Chrome, ffmpeg e node."""
import io
import json
import struct
import subprocess
import sys
import wave
import zipfile
from concurrent.futures import ThreadPoolExecutor
from html import escape
from pathlib import Path

import numpy as np
from PIL import Image, ImageFont

import paint
from classics import CLASSICS
from texts import TEXTS

HERE = Path(__file__).resolve().parent


def font(size, bold):
    return ImageFont.truetype("georgiab.ttf" if bold else "georgia.ttf", size)


def photos():
    """Le stesse foto per le due lingue: cambiano solo i nomi."""
    made = {"lighthouse": paint.lighthouse(1200, 1600), "mountains": paint.mountains(1600, 1200), "lake": paint.lake(1600, 1200),
            "aurora": paint.aurora(1200, 1600), "dunes": paint.dunes(1600, 1200), "meadow": paint.meadow(1600, 1200)}
    out = {}
    for name, image in made.items():
        b = io.BytesIO()
        image.save(b, "JPEG", quality=90)
        out[name] = b.getvalue()
    return out


# ---------- modelli 3D ----------

def lathe(profile, sides=72):
    """Una forma tornita: [profile] è l'elenco di (raggio, altezza)."""
    a = np.linspace(0, 2 * np.pi, sides, endpoint=False)
    rings = [np.stack([r * np.cos(a), r * np.sin(a), np.full(sides, z)], -1) for r, z in profile]
    return skin(rings)


def skin(rings):
    v, n = np.concatenate(rings), len(rings[0])
    faces = []
    for k in range(len(rings) - 1):
        for i in range(n):
            j = (i + 1) % n
            a, b, c, d = k * n + i, k * n + j, (k + 1) * n + j, (k + 1) * n + i
            faces += [(a, b, c), (a, c, d)]
    return v, np.array(faces)


def box(cx, cy, cz, sx, sy, sz):
    v = np.array([(x, y, z) for z in (-1, 1) for x, y in ((-1, -1), (1, -1), (1, 1), (-1, 1))], float) * (sx / 2, sy / 2, sz / 2) + (cx, cy, cz)
    return v, np.array([(0, 2, 1), (0, 3, 2), (4, 5, 6), (4, 6, 7), (0, 1, 5), (0, 5, 4), (1, 2, 6), (1, 6, 5), (2, 3, 7), (2, 7, 6), (3, 0, 4), (3, 4, 7)])


def lighthouse_parts(t):
    """Il faro in pezzi colorati, in millimetri, con l'asse z in alto."""
    rng = np.random.default_rng(5)
    a = np.linspace(0, 2 * np.pi, 40, endpoint=False)
    rock = []
    for r, z in ((0, 0), (46, 0), (44, 6), (37, 13), (28, 18), (0, 18)):
        k = r * (1 + .10 * np.sin(3 * a + 1) + .05 * np.sin(7 * a) + rng.uniform(-.035, .035, 40))
        rock.append(np.stack([k * np.cos(a), k * np.sin(a) * .9, np.full(40, float(z))], -1))
    parts = [(t["rock"], "6f6a78", [skin(rock)])]
    half = lambda k: 17 - 7 * k
    bands = [lathe([(0, 18 + 100 * n / 5), (half(n / 5), 18 + 100 * n / 5), (half((n + 1) / 5), 18 + 100 * (n + 1) / 5), (0, 18 + 100 * (n + 1) / 5)]) for n in range(5)]
    parts.append((t["tower"], "f1ebe2", bands[::2]))
    parts.append((t["bands"], "d1492f", bands[1::2] + [lathe([(0, 140), (11.5, 140), (10, 144), (6.5, 148), (2, 151), (1, 158), (0, 158)])]))
    rail = [lathe([(0, 118), (15, 118), (15, 121), (0, 121)]), lathe([(14, 127), (14.8, 127), (14.8, 128), (14, 128), (14, 127)])]
    rail += [post(14.4 * np.cos(x), 14.4 * np.sin(x), 121, 127, .5) for x in np.linspace(0, 2 * np.pi, 16, endpoint=False)]
    parts.append((t["gallery"], "33404d", rail))
    windows = []
    for k, x in ((.12, -1.2), (.42, -1.2), (.72, -1.2), (.3, 1.4), (.6, 1.4)):
        v, f = box(half(k), 0, 0, 1.6, 4.4, 8)
        c, s = np.cos(x), np.sin(x)
        windows.append((np.stack([v[:, 0] * c - v[:, 1] * s, v[:, 0] * s + v[:, 1] * c, v[:, 2] + 18 + 100 * k], -1), f))
    parts.append((t["windows"], "33404d", windows))
    parts.append((t["lantern"], "ffc94a", [lathe([(0, 121), (8.2, 121), (8.2, 140), (0, 140)], 8)]))
    return parts


def post(x, y, low, high, r):
    v, f = lathe([(0, low), (r, low), (r, high), (0, high)], 6)
    return v + (x, y, 0), f


def three_mf(parts):
    """Un 3MF coi colori: in millimetri, com'è per la stampa 3D."""
    colors = "".join(f'<base name="{escape(name)}" displaycolor="#{color.upper()}"/>' for name, color, _ in parts)
    objects, items = [], []
    for n, (name, _, meshes) in enumerate(parts):
        points, faces, base = [], [], 0
        for v, f in meshes:
            points.append(v)
            faces.append(f + base)
            base += len(v)
        v, f = np.concatenate(points), np.concatenate(faces)
        # i vertici ripetuti (il centro dei tappi) si uniscono, e i triangoli diventati nulli si tolgono
        v, back = np.unique(np.round(v, 4), axis=0, return_inverse=True)
        f = back.reshape(-1)[f]
        f = f[(f[:, 0] != f[:, 1]) & (f[:, 1] != f[:, 2]) & (f[:, 0] != f[:, 2])]
        objects.append(f'<object id="{n + 2}" type="model" name="{escape(name)}" pid="1" pindex="{n}"><mesh><vertices>' + "".join(f'<vertex x="{x:.4f}" y="{y:.4f}" z="{z:.4f}"/>' for x, y, z in v)
                       + "</vertices><triangles>" + "".join(f'<triangle v1="{a}" v2="{b}" v3="{c}"/>' for a, b, c in f) + "</triangles></mesh></object>")
        items.append(f'<item objectid="{n + 2}"/>')
    model = ('<?xml version="1.0" encoding="UTF-8"?><model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources><basematerials id="1">' + colors
             + "</basematerials>" + "".join(objects) + "</resources><build>" + "".join(items) + "</build></model>")
    return zipped({
        "[Content_Types].xml": '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>',
        "_rels/.rels": '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="r0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>',
        "3D/3dmodel.model": model})


def vase():
    """Un vaso a spirale, in STL."""
    a = np.linspace(0, 2 * np.pi, 160, endpoint=False)
    ring = lambda r, z, k: np.stack([(r + 2.6 * np.cos(9 * a + k)) * np.cos(a), (r + 2.6 * np.cos(9 * a + k)) * np.sin(a), np.full(160, z)], -1)
    shape = lambda t: 30 + 13 * np.sin(t * 3.0 + .25) - 6 * t
    rings = [ring(shape(0), 0, 0) * (0, 0, 1)] + [ring(shape(t), 110 * t, 2.2 * t) for t in np.linspace(0, 1, 70)]
    rings += [ring(shape(t) - 2.4, 110 * t, 2.2 * t) for t in np.linspace(1, .03, 60)] + [ring(0, 3.3, 0) * (0, 0, 1)]
    v, f = skin(rings)
    p = v[f].astype("<f4")
    normal = np.cross(p[:, 1] - p[:, 0], p[:, 2] - p[:, 0])
    size = np.linalg.norm(normal, axis=1)
    p, normal, size = p[size > 1e-6], normal[size > 1e-6], size[size > 1e-6]
    out = np.zeros(len(p), dtype=[("n", "<f4", 3), ("p", "<f4", (3, 3)), ("x", "<u2")])
    out["n"], out["p"] = normal / size[:, None], p
    return b"\0" * 80 + struct.pack("<I", len(p)) + out.tobytes()


# ---------- archivi, libri, suoni ----------

def zipped(entries, stored=()):
    b = io.BytesIO()
    with zipfile.ZipFile(b, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in entries.items():
            z.writestr(zipfile.ZipInfo(name, (2026, 12, 18, 9, 30, 0)), data, zipfile.ZIP_STORED if name in stored else zipfile.ZIP_DEFLATED)
    return b.getvalue()


def epub(t, lang, **cover):
    b = io.BytesIO()
    paint.cover(900, 1350, t["book_cover"], t["book_author"], font, **cover).save(b, "JPEG", quality=90)
    page = lambda title, body: f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="{lang}"><head><title>{escape(title)}</title></head><body>{body}</body></html>'
    chapters = t["chapters"]
    items = "".join(f'<item id="c{n}" href="c{n}.xhtml" media-type="application/xhtml+xml"/>' for n in range(len(chapters)))
    spine = "".join(f'<itemref idref="c{n}"/>' for n in range(len(chapters)))
    links = "".join(f'<li><a href="c{n}.xhtml">{escape(title.splitlines()[0])}</a></li>' for n, (title, _) in enumerate(chapters))
    return zipped({
        "mimetype": "application/epub+zip",
        "META-INF/container.xml": '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="b/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',
        "b/book.opf": f'<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">{t.get("book_id", "sample-lighthouse")}-{lang}</dc:identifier><dc:title>{escape(t["book_title"])}</dc:title><dc:creator>{escape(t["book_author"])}</dc:creator><dc:language>{lang}</dc:language><meta property="dcterms:modified">2026-12-18T09:00:00Z</meta><meta name="cover" content="cover"/></metadata><manifest><item id="cover" href="cover.jpg" media-type="image/jpeg" properties="cover-image"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>{items}</manifest><spine>{spine}</spine></package>',
        "b/nav.xhtml": page(t["book_title"], f'<nav epub:type="toc" xmlns:epub="http://www.idpf.org/2007/ops"><ol>{links}</ol></nav>'),
        "b/cover.jpg": b.getvalue(),
        **{f"b/c{n}.xhtml": page(title.splitlines()[0], "<h2>" + "<br/>".join(map(escape, title.splitlines())) + "</h2>" + "".join(f"<p>{escape(p)}</p>" for p in text)) for n, (title, text) in enumerate(chapters)},
    }, stored=("mimetype",))


def song(seconds=96, rate=22050):
    """Un arpeggio lento con un tappeto sotto: la forma d'onda respira, e non è di nessuno."""
    n = int(seconds * rate)
    out, t = np.zeros(n + rate * 4), np.arange(rate * 4) / rate
    chords = ((57, 60, 64, 69), (53, 57, 60, 65), (48, 55, 60, 64), (55, 59, 62, 67))
    for beat in range(int(seconds / .4)):
        chord = chords[beat // 8 % 4]
        f = 440 * 2 ** ((chord[(0, 2, 1, 3, 2, 1, 3, 2)[beat % 8]] - 69) / 12)
        tone = sum(np.sin(2 * np.pi * f * k * t) / k ** 2 for k in (1, 2, 3)) * np.exp(-t * 2.4)
        at = int(beat * .4 * rate)
        out[at:at + len(t)] += tone * (.35 + .3 * np.sin(beat / 19) ** 2)
    return out[:n] * np.clip(np.minimum(np.arange(n), n - np.arange(n)) / rate / 2, 0, 1)


def voice(seconds, rate=22050):
    """Un brusio a parole, per la forma d'onda della registrazione: nessuna voce vera."""
    rng, n = np.random.default_rng(7), int(seconds * rate)
    t, gate = np.arange(n) / rate, np.zeros(n)
    at = .3
    while at < seconds - .4:
        long = rng.uniform(.12, .5)
        a, b = int(at * rate), min(int((at + long) * rate), n)
        gate[a:b] = np.hanning(b - a) * rng.uniform(.35, 1)
        at += long + (rng.uniform(.4, .9) if rng.random() < .18 else rng.uniform(.02, .1))
    return sum(np.sin(2 * np.pi * 135 * k * t + 2 * np.sin(2 * np.pi * 3 * t)) / k for k in range(1, 9)) * gate


def sound(samples, target, *more, rate=22050):
    b = io.BytesIO()
    with wave.open(b, "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(rate)
        w.writeframes((samples / np.abs(samples).max() * 26000).astype("<i2").tobytes())
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", "pipe:0", *map(str, more), str(target)], input=b.getvalue(), check=True)


# ---------- filmati ----------

# ripresa → durata in secondi e movimento: da dove a dove va l'inquadratura (x, y da 0 a 1) e quanto è larga
TAKES = {"cliff": (9, (.1, .5), (.9, .5), .86), "bike": (7, (.5, .6), (.5, .4), .9), "waves": (8, (.9, .5), (.2, .6), .88), "harbor": (9, (.2, .5), (.8, .5), .86), "gull": (8, (.4, .5), (.6, .5), .94)}


def take(name, target, rate=30, size=(1280, 720)):
    """Un filmato da un'immagine di pictures/: l'inquadratura si sposta piano, col rumore del mare."""
    seconds, a, b, part = TAKES[name]
    image = Image.open(HERE / "pictures" / f"{name}.jpg").convert("RGB")
    w, h = image.width * part, image.height * part
    n = seconds * rate
    rng = np.random.default_rng(len(name))
    noise = np.convolve(rng.normal(size=seconds * 22050 + 63), np.ones(64) / 64, "valid") * (.6 + .4 * np.sin(np.arange(seconds * 22050) / 22050 * 1.3))
    wav = target.with_suffix(".wav")
    sound(noise, wav)
    run = subprocess.Popen(["ffmpeg", "-loglevel", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{size[0]}x{size[1]}", "-r", str(rate), "-i", "pipe:0", "-i", str(wav),
                            "-c:v", "libx264", "-preset", "fast", "-crf", "21", "-g", "15", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-shortest", "-movflags", "+faststart", str(target)], stdin=subprocess.PIPE)
    for k in range(n):
        t = k / (n - 1)
        t = t * t * (3 - 2 * t)
        x, y = ((image.width - w) * (a[0] + (b[0] - a[0]) * t), (image.height - h) * (a[1] + (b[1] - a[1]) * t))
        run.stdin.write(image.resize(size, Image.BICUBIC, (x, y, x + w, y + h)).tobytes())
    run.stdin.close()
    if run.wait():
        raise RuntimeError(f"ffmpeg: {name}")
    wav.unlink()


def viewfinder():
    """La scena per la fotocamera simulata: «-camera-back imagefile» inquadra solo una parte del file, a sinistra e in mezzo, misurata con una griglia."""
    scene, part = Image.open(HERE / "pictures" / "camera.jpg").convert("RGB"), .5625
    w, h = round(scene.width / part), round(scene.height / part)
    page = scene.resize((w, h))
    page.paste(scene, (0, round(h * .22)))
    return page


def montage(t):
    """Il montaggio che si vede nell'editor: quattro riprese in fila, il gabbiano nella traccia B, la voce registrata e la musica sotto. Tempi in microsecondi."""
    s = 1_000_000
    clips, at = [], 0
    for n, (name, start, end) in enumerate((("cliff", 1, 7), ("bike", 1, 5), ("harbor", 1, 8), ("waves", 1, 6))):
        clips.append({"id": f"c{n}", "source": name, "start": start * s, "end": end * s, "sound": {"gain": -8}, **({"transition": {"kind": "dissolve", "length": s // 2}} if n else {})})
        at += (end - start) * s
    return {
        "version": 1, "cover": "images/cover.jpg", "clips": clips,
        "overlays": [{"id": "o1", "source": "gull", "at": 2 * s, "start": s, "end": 6 * s, "layout": "inset", "x": .2, "y": .3, "size": .34, "shape": "square", "corner": .2, "border": "white", "other": {"x": .3, "y": .5, "zoom": 1}, "sound": {"gain": -20}}],
        "titles": [{"id": "t1", "text": t["video"]["caption"], "start": s // 2, "end": 6 * s, "x": .5, "y": .86}],
        "sounds": [{"id": "s1", "source": "voice", "at": s, "start": 0, "end": 14 * s, "gain": 0, "duck": True, "recorded": True},
                   {"id": "s2", "source": "music", "at": 0, "start": 0, "end": at, "gain": -12, "duck": True, "track": 2}],
    }


# ---------- PDF ----------

FIELD = 'position:absolute;left:{x}px;top:{y}px;width:{w}px;height:{h}px'


def form_html(t):
    """Il modulo: i campi si disegnano qui, e [form] ci mette sopra quelli veri alle stesse misure."""
    f, boxes = t["form"], []
    foot = f'<footer>{escape(f["footer"])}</footer>' if f.get("footer") else ""
    label = lambda x, y, text: f'<p class="l" style="left:{x}px;top:{y}px">{escape(text)}</p>'
    for name, text, _, x, y, w, h in FORM:
        boxes.append(label(x, y - 21, f[text]) + f'<i style="{FIELD.format(x=x, y=y, w=w, h=h)}"></i>')
    for n, text in enumerate(f["choices"]):
        boxes.append(f'<i style="{FIELD.format(x=64, y=CHECKS + n * 38, w=22, h=22)}"></i><p class="c" style="left:98px;top:{CHECKS + n * 38}px">{escape(text)}</p>')
    return f'''<meta charset="utf-8"><style>@page{{size:794px 1123px;margin:0}}*{{margin:0;box-sizing:border-box}}
body{{width:794px;height:1123px;position:relative;font:16px "Segoe UI";color:#22303a}}
header{{height:176px;background:linear-gradient(100deg,#17394a,#2c6f86);color:#fff;padding:44px 64px}}
h1{{font:700 38px Georgia}}header p{{font-size:18px;margin-top:8px;color:#d5e8ee}}h2{{position:absolute;left:64px;font:700 22px Georgia;color:#17394a}}
.intro{{position:absolute;left:64px;top:206px;width:666px;line-height:1.55;color:#46545e}}
i{{border:1.4px solid #a9bcc6;border-radius:6px;background:#f7fafb}}.l{{position:absolute;font-size:14px;font-weight:600;color:#4d6470}}.c{{position:absolute;line-height:22px}}
footer{{position:absolute;left:64px;right:64px;bottom:46px;border-top:1px solid #cfdce2;padding-top:12px;font-size:13px;color:#7a8a93}}</style>
<header><h1>{escape(f["title"])}</h1><p>{escape(f["subtitle"])}</p></header><p class="intro">{escape(f["intro"])}</p>
<h2 style="top:290px">{escape(f["who"])}</h2><h2 style="top:{CHECKS - 46}px">{escape(f["what"])}</h2>{"".join(boxes)}{foot}'''


CHECKS = 632
# nome, etichetta, valore già scritto, x, y, larghezza, altezza: in px di una pagina da 794 × 1123
FORM = (("name", "name", "name_value", 64, 354, 666, 44), ("email", "email", "email_value", 64, 434, 408, 44), ("phone", "phone", "phone_value", 494, 434, 236, 44),
        ("date", "date", "date_value", 64, 514, 236, 44), ("people", "people", "people_value", 322, 514, 150, 44), ("signature", "signature", None, 64, 846, 420, 150))


def printed(browser, html, target):
    page = browser.new_page()
    page.set_content(html)
    page.pdf(path=target, prefer_css_page_size=True, print_background=True)
    page.close()


def form(browser, t, target, filled=True):
    """Con [filled] i campi sono già scritti e due caselle spuntate, come nelle schermate; senza, è da compilare."""
    from pypdf import PdfReader, PdfWriter
    from pypdf.generic import ArrayObject, BooleanObject, DictionaryObject, FloatObject, NameObject, NumberObject, TextStringObject, StreamObject
    raw = target.with_suffix(".raw.pdf")
    printed(browser, form_html(t), raw)
    writer = PdfWriter(clone_from=PdfReader(io.BytesIO(raw.read_bytes())))
    raw.unlink()
    page, fields = writer.pages[0], ArrayObject()
    N, S, k = NameObject, TextStringObject, float(page.mediabox.width) / 794
    fonts = DictionaryObject({N("/Helv"): writer._add_object(DictionaryObject({N("/Type"): N("/Font"), N("/Subtype"): N("/Type1"), N("/BaseFont"): N("/Helvetica"), N("/Encoding"): N("/WinAnsiEncoding")}))})

    def look(w, h, content):
        s = StreamObject()
        s.set_data(content.encode("cp1252"))
        s.update({N("/Type"): N("/XObject"), N("/Subtype"): N("/Form"), N("/BBox"): ArrayObject(map(FloatObject, (0, 0, w, h))), N("/Resources"): DictionaryObject({N("/Font"): fonts})})
        return writer._add_object(s)

    def add(name, kind, x, y, w, h, more):
        height = float(page.mediabox.height)
        rect = ArrayObject(FloatObject(round(v, 2)) for v in (x * k, height - (y + h) * k, (x + w) * k, height - y * k))
        ref = writer._add_object(DictionaryObject({N("/Type"): N("/Annot"), N("/Subtype"): N("/Widget"), N("/FT"): N(kind), N("/T"): S(name), N("/F"): NumberObject(4), N("/Rect"): rect, N("/P"): page.indirect_reference, **more}))
        fields.append(ref)

    for name, _, value, x, y, w, h in FORM:
        if name == "signature":
            add(name, "/Sig", x, y, w, h, {})
            continue
        text = t["form"][value] if value and filled else ""
        safe = text.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        draw = f"/Tx BMC q BT /Helv 13 Tf 0.09 0.22 0.29 rg 6 {h * k / 2 - 4.5:.2f} Td ({safe}) Tj ET Q EMC"
        add(name, "/Tx", x, y, w, h, {N("/V"): S(text), N("/DA"): S("/Helv 13 Tf 0.09 0.22 0.29 rg"), N("/AP"): DictionaryObject({N("/N"): look(w * k, h * k, draw)})})
    for n in range(len(t["form"]["choices"])):
        s, on = 22 * k, filled and n in (0, 2)
        tick = look(s, s, f"q 0.09 0.42 0.52 RG 2.2 w 1 J 1 j {s * .22:.2f} {s * .52:.2f} m {s * .42:.2f} {s * .28:.2f} l {s * .8:.2f} {s * .78:.2f} l S Q")
        add(f"choice{n + 1}", "/Btn", 64, CHECKS + n * 38, 22, 22, {N("/V"): N("/Yes" if on else "/Off"), N("/AS"): N("/Yes" if on else "/Off"), N("/AP"): DictionaryObject({N("/N"): DictionaryObject({N("/Yes"): tick, N("/Off"): look(s, s, "")})})})
    page[N("/Annots")] = fields
    writer._root_object[N("/AcroForm")] = writer._add_object(DictionaryObject({N("/Fields"): fields, N("/DR"): DictionaryObject({N("/Font"): fonts}), N("/DA"): S("/Helv 13 Tf 0 g"), N("/NeedAppearances"): BooleanObject(False)}))
    writer.add_metadata({"/Title": t["form"]["title"]})
    writer.write(target)


def main(out):
    from playwright.sync_api import sync_playwright
    pictures = photos()
    small = io.BytesIO()
    Image.open(io.BytesIO(pictures["lighthouse"])).crop((0, 450, 1200, 1125)).save(small, "JPEG", quality=88)
    square = out / "cover.jpg"
    out.mkdir(parents=True, exist_ok=True)
    paint.aurora(900, 900, 35).save(square, quality=88)
    tune, talk = song(), voice(47)
    viewfinder().save(out / "camera.jpg", quality=92)
    takes = out / "takes"
    takes.mkdir(exist_ok=True)
    with ThreadPoolExecutor(3) as pool:
        list(pool.map(lambda name: take(name, takes / f"{name}.mp4"), TAKES))
    Image.open(HERE / "pictures" / "cliff.jpg").resize((1280, 720), Image.LANCZOS).save(takes / "cover.jpg", quality=86)
    sound(talk[:16 * 22050], takes / "voice.m4a", "-c:a", "aac", "-b:a", "96k")
    sound(tune[:40 * 22050], takes / "music.m4a", "-c:a", "aac", "-b:a", "96k")
    # il libro vero della schermata di lettura; negli esempi da scaricare resta il racconto di prova
    covers = {"it-IT": {"picture": paint.lake, "seed": 21, "ink": ("#3b3560", "#5a4f7d")}, "en-US": {"picture": paint.aurora, "seed": 33}}
    with sync_playwright() as p:
        browser = p.chromium.launch(channel="chrome")
        for lang, t in TEXTS.items():
            n, root = t["names"], out / lang
            trip = root / "Phone" / n["trip"]
            (trip / n["photos"]).mkdir(parents=True, exist_ok=True)
            (root / "Library").mkdir(exist_ok=True)
            for key, data in pictures.items():
                (trip / n["photos"] / f"{n[key]}.jpg").write_bytes(data)
            (trip / f"{n['lighthouse']}.jpg").write_bytes(pictures["lighthouse"])
            (trip / f"{n['lake']}.jpg").write_bytes(pictures["lake"])
            # la riga «documento di prova» serve negli esempi da scaricare, non in una schermata dello Store
            form(browser, {**t, "form": {**t["form"], "footer": None}}, trip / f"{n['form']}.pdf")
            (trip / f"{CLASSICS[lang]['file']}.epub").write_bytes(epub({**CLASSICS[lang], "book_id": "classic"}, lang[:2], **covers[lang]))
            (trip / f"{n['model']}.3mf").write_bytes(three_mf(lighthouse_parts(t["parts"])))
            (trip / f"{n['vase']}.stl").write_bytes(vase())
            (trip / f"{n['costs']}.csv").write_text(t["costs"], "utf-8")
            (trip / f"{n['recipe']}.md").write_text(t["recipe"], "utf-8")
            (trip / f"{n['archive']}.zip").write_bytes(zipped({f"{n[k]}.jpg": pictures[k] for k in ("dunes", "meadow", "mountains")}))
            sound(tune, trip / f"{n['song']}.m4a", "-i", square, "-map", "0:a", "-map", "1:v", "-c:v", "copy", "-disposition:v", "attached_pic", "-c:a", "aac", "-b:a", "96k",
                  "-metadata", f"title={n['song']}", "-metadata", f"artist={t['artist']}")
            sound(talk, root / "voice.ogg", "-c:a", "libopus", "-b:a", "32k")
            (root / "photo.jpg").write_bytes(small.getvalue())
            (root / "library.json").write_text(json.dumps({"documents": t["documents"], "form": str(trip / f"{n['form']}.pdf"), "seconds": 47,
                "video": {"title": t["video"]["title"], "language": lang[:2], "date": "2026-12-19", "folder": str(takes), "montage": montage(t),
                          "files": {**{k: [f"{k}.mp4", f"{t['video']['takes'][k]}.mp4", "video/mp4"] for k in TAKES}, "voice": ["voice.m4a", f"{t['video']['voice']}.m4a", "audio/mp4"], "music": ["music.m4a", f"{n['song']}.m4a", "audio/mp4"]}}},
                ensure_ascii=False), "utf-8")
            subprocess.run(["node", str(HERE / "documents.mjs"), str(root)], check=True)
        browser.close()


if __name__ == "__main__":
    main(Path(sys.argv[1]))
