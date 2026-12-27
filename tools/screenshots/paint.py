"""Paesaggi e copertine disegnati con i numeri: nessuna foto di altri, e a parità di seme escono sempre uguali."""
import numpy as np
from PIL import Image, ImageDraw, ImageFilter


def _rgb(text):
    return np.array([int(text[i:i + 2], 16) for i in (0, 2, 4)], float)


def _noise(rng, width, octaves, rough=.55):
    """Un profilo morbido fra -1 e 1: somma di rumori sempre più fitti."""
    x, out, amp, total = np.linspace(0, 1, width), np.zeros(width), 1., 0.
    for o in range(octaves):
        knots = rng.uniform(-1, 1, 3 * 2 ** o + 2)
        t = x * (len(knots) - 1)
        i = np.minimum(t.astype(int), len(knots) - 2)
        f = t - i
        f = f * f * (3 - 2 * f)
        out += amp * (knots[i] * (1 - f) + knots[i + 1] * f)
        total += amp
        amp *= rough
    return out / total


def _sky(w, h, stops):
    y = np.linspace(0, 1, h)
    at = [p for p, _ in stops]
    column = np.stack([np.interp(y, at, [_rgb(c)[k] for _, c in stops]) for k in range(3)], -1)
    return np.repeat(column[:, None, :], w, 1)


def _glow(a, cx, cy, radius, color, strength):
    h, w = a.shape[:2]
    y, x = np.mgrid[0:h, 0:w]
    d = np.hypot(x - cx * w, y - cy * h) / (radius * w)
    k = (np.exp(-d * d * 2.2) * strength)[..., None]
    a[:] = a * (1 - k) + _rgb(color) * k


def _ridge(a, rng, base, height, color, haze, octaves=7, rough=.5):
    """Una catena di monti: il colore schiarisce verso il basso, come con la foschia."""
    h, w = a.shape[:2]
    top = (base - height * (.5 + .5 * _noise(rng, w, octaves, rough))) * h
    y = np.arange(h)[:, None]
    mask = np.clip(y - top[None, :] + .5, 0, 1)[..., None]
    depth = np.clip((y - top[None, :]) / (height * h * 1.6 + 1), 0, 1)[..., None]
    a[:] = a * (1 - mask) + (_rgb(color) * (1 - depth) + _rgb(haze) * depth) * mask


def _stars(a, rng, count, until):
    h, w = a.shape[:2]
    for _ in range(count):
        y, x, s = int(rng.uniform(0, until) * h), int(rng.integers(1, w - 1)), rng.uniform(.25, 1)
        a[y, x] = a[y, x] * (1 - s) + 255 * s


def _sea(a, rng, horizon, deep, shine, at):
    """Il mare: riflette il cielo e si scurisce venendo avanti; [at] è dove cade la luce."""
    h, w = a.shape[:2]
    top = int(horizon * h)
    rows = h - top
    mirror = a[np.clip(top - (np.arange(rows) * .8).astype(int), 0, top - 1)].copy()
    t = np.linspace(0, 1, rows)[:, None, None]
    sea = mirror * (.55 - .35 * t) + _rgb(deep) * (.45 + .35 * t)
    x = np.arange(w)
    for r in range(rows):
        k = r / rows
        spread = (.015 + .10 * k) * w
        ripple = np.sin(x / (6 + 60 * k) + rng.uniform(0, 7)) * .5 + _noise(rng, w, 6, .8)
        light = np.exp(-((x - at * w) / spread) ** 2) * np.clip(ripple + .35, 0, 1) * (1 - .55 * k)
        sea[r] = sea[r] * (1 - light[:, None] * .85) + _rgb(shine) * light[:, None] * .85
        sea[r] *= 1 + .07 * ripple[:, None]
    a[top:] = sea


def _finish(a, blur=0.):
    rng = np.random.default_rng(1)
    image = Image.fromarray(np.clip(a + rng.normal(0, 1.6, a.shape[:2])[..., None], 0, 255).astype("uint8"))
    return image.filter(ImageFilter.GaussianBlur(blur)) if blur else image


def _tower(image, x, ground, height, light, dark="2a2030", body="f3e6d6", band="b8452f"):
    """Un faro: torre a fasce, ballatoio, lanterna accesa. Disegnato quattro volte più grande, per i bordi puliti."""
    w, h = image.size
    k, big = 4, Image.new("RGBA", (w * 4, h * 4) if w * h < 5e5 else (w * 2, h * 2))
    k = big.width // w
    d, X, G, H = ImageDraw.Draw(big), x * w * k, ground * h * k, height * h * k
    low, high = H * .105, H * .062
    c = lambda s: (*(int(v) for v in _rgb(s)), 255)
    for n in range(5):
        a, b = n / 5, (n + 1) / 5
        half = lambda t: low + (high - low) * t
        tone = _rgb(band if n % 2 else body)
        # l'ombra verso un fianco dà il tondo
        for left, shade in ((-1, 1), (.1, .88), (.5, .74)):
            d.polygon([(X + half(a) * left, G - H * .78 * a), (X + half(a), G - H * .78 * a), (X + half(b), G - H * .78 * b), (X + half(b) * left, G - H * .78 * b)], (*(int(v * shade) for v in tone), 255))
    d.rectangle([X - high * 1.45, G - H * .80, X + high * 1.45, G - H * .775], c(dark))
    d.rectangle([X - high * .8, G - H * .91, X + high * .8, G - H * .80], c(light))
    for t in (-.8, 0, .8):
        d.line([X + high * t, G - H * .91, X + high * t, G - H * .80], c(dark), max(2, int(H * .006)))
    d.pieslice([X - high * 1.05, G - H * .985, X + high * 1.05, G - H * .845], 180, 360, c(band))
    d.line([X, G - H * .985, X, G - H * 1.02], c(dark), max(2, int(H * .008)))
    for t in (.16, .47):
        d.rounded_rectangle([X - low * .16, G - H * (t + .055), X + low * .16, G - H * t], low * .16, c(dark))
    image.paste(small := big.resize(image.size, Image.LANCZOS), (0, 0), small)


def _beam(image, x, y, color="ffe9b0", tilt=.10):
    """Il fascio di luce, da tutt'e due le parti."""
    w, h = image.size
    layer = Image.new("L", image.size)
    d = ImageDraw.Draw(layer)
    for side in (-1, 1):
        d.polygon([(x * w, y * h), (x * w + side * w, (y - tilt - .07) * h), (x * w + side * w, (y - tilt + .09) * h)], 95)
    fade = np.asarray(layer.filter(ImageFilter.GaussianBlur(w / 130)), float)
    dist = np.abs(np.arange(w) / w - x)
    fade = fade * np.clip(1 - dist * 1.15, 0, 1)[None, :]
    image.paste(Image.new("RGB", image.size, tuple(int(v) for v in _rgb(color))), (0, 0), Image.fromarray(fade.astype("uint8")))


def _pines(image, rng, base, size, color, count):
    w, h = image.size
    layer = Image.new("RGBA", (w * 2, h * 2))
    d, c = ImageDraw.Draw(layer), (*(int(v) for v in _rgb(color)), 255)
    for x in np.sort(rng.uniform(-.02, 1.02, count)):
        s, foot = size * rng.uniform(.55, 1.15) * h * 2, (base + rng.uniform(-.012, .03)) * h * 2
        for n in range(6):
            t = n / 6
            half = s * .20 * (1 - t) + s * .02
            d.polygon([(x * w * 2 - half, foot - s * t * .9), (x * w * 2 + half, foot - s * t * .9), (x * w * 2, foot - s * (t * .9 + .30))], c)
    d.rectangle([0, (base + .01) * h * 2, w * 2, h * 2], c)
    image.paste(small := layer.resize(image.size, Image.LANCZOS), (0, 0), small)


def lighthouse(w, h, seed=3):
    rng = np.random.default_rng(seed)
    a = _sky(w, h, [(0, "2b2350"), (.28, "7a3f78"), (.46, "e2705a"), (.60, "ffc46b"), (1, "ffd894")])
    _glow(a, .30, .60, .42, "fff0b8", .85)
    _glow(a, .30, .60, .07, "fffbe6", 1)
    _ridge(a, rng, .625, .10, "8a4a72", "c9707a")
    _sea(a, rng, .62, "2a2750", "ffe2a0", .30)
    x = np.linspace(0, 1, w)
    # lo scoglio entra da destra
    edge = (.675 + .36 * np.exp(-np.clip(x - .33, 0, 1) / .085) + .022 * _noise(rng, w, 8, .6)) * h
    mask = np.clip(np.arange(h)[:, None] - np.where(x > .33, edge, h + 9)[None, :], 0, 1)[..., None]
    a[:] = a * (1 - mask) + _rgb("251b33") * mask
    image = _finish(a)
    _tower(image, .73, .69, .40 if h > w else .52, "ffe08a")
    _beam(image, .73, .69 - (.40 if h > w else .52) * .855)
    return image


def mountains(w, h, seed=11):
    rng = np.random.default_rng(seed)
    a = _sky(w, h, [(0, "5fa4d6"), (.45, "bfe0ee"), (.7, "fdeccb"), (1, "fdeccb")])
    _glow(a, .72, .34, .30, "fffaf0", .9)
    for base, height, color, haze in ((.60, .30, "8fb2cf", "d5e4ea"), (.70, .26, "5f8bb0", "b4d0dc"), (.80, .22, "3b6687", "86aebb"), (.92, .2, "234a5e", "4d7f86")):
        _ridge(a, rng, base, height, color, haze)
    image = _finish(a)
    _pines(image, rng, .95, .16, "12303a", 46)
    return image


def lake(w, h, seed=21):
    rng = np.random.default_rng(seed)
    a = _sky(w, h, [(0, "f7b7a3"), (.35, "fbd9c0"), (.55, "fdf0dc"), (1, "fdf0dc")])
    _glow(a, .5, .42, .22, "fffdf4", .95)
    _ridge(a, rng, .56, .26, "a88bb5", "e6c3c8")
    _ridge(a, rng, .57, .13, "6d6a9c", "b79bb8")
    _sea(a, rng, .56, "6b6a9a", "fff4dd", .5)
    image = _finish(a)
    _pines(image, rng, .99, .30, "2c2947", 12)
    return image


def aurora(w, h, seed=33):
    rng = np.random.default_rng(seed)
    a = _sky(w, h, [(0, "070b24"), (.5, "10264a"), (.8, "1d4a5e"), (1, "1d4a5e")])
    _stars(a, rng, int(w * h / 2600), .7)
    y = np.linspace(0, 1, h)[:, None]
    for color, at, s in (("4df0a8", .50, .75), ("38c6d9", .42, .5), ("9a6cf0", .33, .4)):
        foot = at + .12 * _noise(rng, w, 4, .5)
        rays = .55 + .45 * _noise(rng, w, 8, .85)
        k = np.where(y < foot, np.exp(-(foot - y) * 7), np.exp(-(y - foot) * 46)) * rays * s
        a[:] = a * (1 - k[..., None]) + _rgb(color) * k[..., None]
    _ridge(a, rng, .84, .24, "0b1a33", "163a52")
    image = _finish(a, .6)
    _pines(image, rng, .95, .2, "050a18", 34)
    return image


def dunes(w, h, seed=42):
    rng = np.random.default_rng(seed)
    a = _sky(w, h, [(0, "3f7fb5"), (.4, "a9d3df"), (.55, "f8e6c6"), (1, "f8e6c6")])
    _glow(a, .2, .3, .16, "ffffff", .9)
    for base, height, color, haze in ((.62, .12, "e0b083", "f0d0a4"), (.76, .2, "d18f5c", "eebc85"), (.92, .24, "b86d40", "e3a468"), (1.06, .22, "8f4c2e", "c47f4c")):
        _ridge(a, rng, base, height, color, haze, 3, .3)
    return _finish(a)


def meadow(w, h, seed=57):
    rng = np.random.default_rng(seed)
    a = _sky(w, h, [(0, "6db6e3"), (.5, "d3eef2"), (1, "d3eef2")])
    for _ in range(5):
        cx, cy = rng.uniform(.05, .95), rng.uniform(.08, .3)
        for _ in range(7):
            _glow(a, cx + rng.uniform(-.09, .09), cy + rng.uniform(-.012, .012), rng.uniform(.03, .07), "ffffff", .7)
    for base, height, color, haze in ((.62, .2, "8fb9a8", "c4dcc4"), (.76, .16, "6aa66a", "a8cf86"), (.95, .2, "3f8a50", "86bd62")):
        _ridge(a, rng, base, height, color, haze, 4, .35)
    image = _finish(a)
    d = ImageDraw.Draw(image)
    for _ in range(int(w * .5)):
        y = rng.uniform(.82, 1)
        r = 1 + (y - .82) * w / 60
        x = rng.uniform(0, 1) * w
        d.ellipse([x - r, y * h - r, x + r, y * h + r], ["#fff6d6", "#ffcf4a", "#f2795c", "#ffffff"][rng.integers(4)])
    return image


def cover(w, h, title, author, font, picture=lighthouse, seed=8, ink=("#fff4dc", "#ffe2b4")):
    """La copertina del libro: il paesaggio sotto, il titolo nel cielo."""
    image = picture(w, h, seed)
    d = ImageDraw.Draw(image)
    y = h * .09
    for line in title.split("\n"):
        d.text((w / 2, y), line, ink[0], font(int(w * .125), True), anchor="mt")
        y += w * .15
    d.text((w / 2, y + w * .03), author, ink[1], font(int(w * .05), False), anchor="mt")
    return image


if __name__ == "__main__":
    import sys
    sheet = Image.new("RGB", (1220, 1240))
    for n, f in enumerate((lighthouse, mountains, lake, aurora, dunes, meadow)):
        sheet.paste(f(600, 400), (n % 2 * 610, n // 2 * 410))
    sheet.save(sys.argv[1])
