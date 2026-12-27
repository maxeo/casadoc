"""La matrice: su quali telefoni girano le prove, e quali prove girano su ognuno.

Le prove dei motori (archivi, PDF, scansione, video, pagine sigillate…) non guardano lo schermo: la forma del telefono non le cambia, la
versione di Android sì. Perciò girano una volta sola sul telefono normale e poi su ogni versione di Android. Le prove di fumo aprono l'app
e la toccano: girano su ogni forma. Le condizioni sono combinate, perché ogni configurazione costa un paio di minuti."""
import re
from dataclasses import dataclass

SMOKE = r"^smoke\."
PAGES = r"^(pdf|scan)\."
ENGINES = r"^(?!smoke\.|pdf\.|scan\.)"
# dove conta la versione di Android: file, WebView, PDF, immagini. Gli altri motori sono codice nostro
PLATFORM = r"^(smoke|archive|backup|cases|cloud|content|files|library|pdf|photo|photoedit|retouch|scan|ui|vault)\."


@dataclass(frozen=True)
class Config:
    name: str
    about: str
    tests: str = SMOKE          # espressione regolare su «cartella.Classe» delle prove da lanciare
    api: int = 35
    size: str = None            # pixel; senza, lo schermo com'è
    density: int = None
    rotation: int = 0           # quarti di giro
    font: float = 1.0
    dark: bool = False
    locale: str = None
    folded: str = None          # la misura da chiuso, per SmokeFoldTest
    low_memory: bool = False    # l'avviso di poca memoria ripetuto, e in più il processo ucciso e ripreso
    cost: int = 2               # minuti, più o meno: con due porte le lunghe partono prima


MATRIX = [
    Config("engines-pages", "telefono normale, motori di PDF e scansioni", tests=PAGES, cost=23),
    Config("engines", "telefono normale, gli altri motori", tests=ENGINES, cost=6),
    Config("phone", "telefono normale 411 dp, inglese, chiaro"),
    Config("small-320", "320×568 dp, caratteri 2, tedesco", size="640x1136", density=320, font=2.0, locale="de-DE"),
    Config("small-360", "360×640 dp, caratteri 1,5, giapponese, scuro", size="720x1280", density=320, font=1.5, locale="ja-JP", dark=True),
    Config("large", "telefono grande 480×1040 dp, scuro", size="1080x2340", density=360, dark=True),
    Config("foldable", "pieghevole aperto 841×701 dp, chiuso e riaperto", size="2208x1840", folded="1080x2092"),
    Config("tablet", "tablet 800×1280 dp, tedesco", size="1600x2560", density=320, locale="de-DE"),
    Config("landscape", "telefono di traverso, caratteri 1,5", rotation=1, font=1.5),
    Config("low-memory", "poca memoria, processo ucciso e ripreso", low_memory=True),
    Config("android-10", "Android 10", api=29, tests=PLATFORM, cost=6),
    Config("android-12", "Android 12", api=31, tests=PLATFORM, cost=6),
    Config("android-14", "Android 14", api=34, tests=PLATFORM, cost=6),
    Config("android-16", "Android 16", api=36, tests=PLATFORM, cost=6),
]


def short(test):
    """«net.maxeo.casadoc.pdf.LetteringTest#nome» diventa «pdf.LetteringTest#nome»."""
    return test.removeprefix("net.maxeo.casadoc.")


def chosen(config, tests):
    return [t for t in tests if re.search(config.tests, short(t))]
