"""Dalle schermate intere prepara le immagini di Google Play: PNG con la cornice del telefono e una riga di titolo.

    python export.py <schermate>      →  store/screenshots/<lingua>"""
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

STORE = Path(__file__).resolve().parents[2] / "store" / "screenshots"
# tema e titoli per lo Store, nell'ordine in cui si vedono: al massimo otto. Chiaro, tranne le scene che nello scuro rendono di più
TITLES = {
    "files": ("light", "Tutti i tuoi file, a portata di mano", "All your files, close at hand"),
    "camera": ("dark", "Comandi chiari per foto e video", "Clear controls for photos and videos"),
    "video": ("dark", "Monta i video e registra la tua voce", "Edit videos and record your voice"),
    "pdf": ("light", "Compila e firma i PDF", "Fill in and sign PDFs"),
    "reading": ("light", "Fatti leggere un libro", "Have a book read to you"),
    "model": ("dark", "Gira i modelli 3D con un dito", "Turn 3D models with a finger"),
    "document": ("light", "Appunti, foto e voce insieme", "Notes, photos and voice together"),
    "cleanup": ("light", "Scopri che cosa occupa spazio", "Find out what takes up space"),
}
W, H = 1080, 2160   # il rapporto più alto che lo Store accetta: 2:1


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


def main(shots):
    for lang in ("it-IT", "en-US"):
        (STORE / lang).mkdir(parents=True, exist_ok=True)

    def one(number, scene, lang, theme, title):
        store(Image.open(shots / lang / f"{scene}.png").convert("RGB"), title, theme == "dark", STORE / lang / f"{number}-{scene}.png")

    with ThreadPoolExecutor(4) as pool:
        jobs = [pool.submit(one, n, scene, lang, theme, title) for n, (scene, (theme, *titles)) in enumerate(TITLES.items(), 1) for lang, title in zip(("it-IT", "en-US"), titles)]
        for job in jobs:
            job.result()


if __name__ == "__main__":
    main(Path(sys.argv[1]))
