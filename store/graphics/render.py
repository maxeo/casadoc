"""Rifà icon.png e feature.png dai sorgenti, e controlla i limiti di Google Play. Servono playwright, pillow e Chrome."""
from pathlib import Path
from PIL import Image
from playwright.sync_api import sync_playwright

here = Path(__file__).resolve().parent
with sync_playwright() as p:
    browser = p.chromium.launch(channel="chrome")
    for source, target, w, h in (("icon.svg", "icon.png", 512, 512), ("feature.html", "feature.png", 1024, 500)):
        page = browser.new_page(viewport={"width": w, "height": h})
        page.goto((here / source).as_uri())
        page.screenshot(path=here / target)
        # l'icona vuole il canale alfa, l'immagine in evidenza no
        Image.open(here / target).convert("RGBA" if w == h else "RGB").save(here / target, optimize=True)
        image = Image.open(here / target)
        assert image.size == (w, h) and (here / target).stat().st_size < 1024 * 1024
        print(target, image.size, image.mode, (here / target).stat().st_size)
    browser.close()

for f in sorted((here.parent / "listing").rglob("*.txt")):
    size, limit = len(f.read_text("utf-8").strip()), {"title": 30, "short-description": 80, "full-description": 4000}[f.stem]
    print(f.parent.name, f.stem, f"{size}/{limit}")
    assert size <= limit
