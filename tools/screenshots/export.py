"""Dalle schermate intere prepara le immagini del sito (WebP) e quelle di Google Play (PNG con una riga di titolo).

    python export.py <schermate> <cartella del sito>      →  <sito>/src/assets/casadoc/screens e store/screenshots/<lingua>"""
import io
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

STORE = Path(__file__).resolve().parents[2] / "store" / "screenshots"
# tema e titoli per lo Store, nell'ordine in cui si vedono: chiaro, tranne le due scene che nello scuro rendono di più
TITLES = {
    "files": ("light", "Tutti i tuoi file, a portata di mano", "All your files, close at hand"),
    "pdf": ("light", "Compila e firma i PDF", "Fill in and sign PDFs"),
    "photo": ("dark", "Guarda le foto a tutto schermo", "See your photos full screen"),
    "reading": ("light", "Fatti leggere un libro", "Have a book read to you"),
    "model": ("dark", "Gira i modelli 3D con un dito", "Turn 3D models with a finger"),
    "document": ("light", "Appunti, foto e voce insieme", "Notes, photos and voice together"),
    "cleanup": ("light", "Scopri che cosa occupa spazio", "Find out what takes up space"),
}
W, H = 1080, 2160   # il rapporto più alto che lo Store accetta: 2:1


def web(shot, target):
    small = shot.resize((640, round(640 * shot.height / shot.width)), Image.LANCZOS)
    for quality in range(84, 30, -6):
        b = io.BytesIO()
        small.save(b, "WEBP", quality=quality, method=6)
        if b.tell() < 58_000:
            break
    target.write_bytes(b.getvalue())


def store(shot, title, dark, target):
    page = Image.new("RGB", (W, H), "#0d222d" if dark else "#e6f1f4")
    d = ImageDraw.Draw(page)
    size = 62
    while (font := ImageFont.truetype("seguisb.ttf", size)).getlength(title) > W - 120:
        size -= 2
    d.text((W / 2, 128), title, "#eaf4f7" if dark else "#12303d", font, anchor="mm")
    width, edge, top = 822, 14, 238
    height = round(width * shot.height / shot.width)
    x, k = (W - width) // 2, 3
    # la cornice: angoli disegnati più grandi e rimpiccioliti, perché siano lisci
    mask = lambda w, h, r: (m := Image.new("L", (w * k, h * k)), ImageDraw.Draw(m).rounded_rectangle((0, 0, w * k - 1, h * k - 1), r * k, 255))[0].resize((w, h), Image.LANCZOS)
    page.paste(Image.new("RGB", (width + 2 * edge, height + 2 * edge), "#16191c" if not dark else "#2a3f4a"), (x - edge, top - edge), mask(width + 2 * edge, height + 2 * edge, 74))
    page.paste(shot.resize((width, height), Image.LANCZOS), (x, top), mask(width, height, 60))
    page.save(target)


def main(shots, site):
    screens = site / "src" / "assets" / "casadoc" / "screens"
    screens.mkdir(parents=True, exist_ok=True)

    def one(number, scene, lang, theme, chosen, title):
        shot = Image.open(shots / lang / f"{scene}-{theme}.png").convert("RGB")
        web(shot, screens / f"{scene}-{lang[:2]}-{theme}.webp")
        if theme == chosen:
            (STORE / lang).mkdir(parents=True, exist_ok=True)
            store(shot, title, theme == "dark", STORE / lang / f"{number}-{scene}.png")

    with ThreadPoolExecutor(4) as pool:
        jobs = [pool.submit(one, n, scene, lang, theme, chosen, title) for n, (scene, (chosen, *titles)) in enumerate(TITLES.items(), 1)
                for lang, title in zip(("it-IT", "en-US"), titles) for theme in ("light", "dark")]
        for job in jobs:
            job.result()
    print("la più pesante:", max(f.stat().st_size for f in screens.iterdir()), "byte")


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(sys.argv[2]))
