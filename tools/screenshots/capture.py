"""Fotografa l'app vera su un emulatore usa e getta, in italiano e in inglese, col tema chiaro e scuro.

    emulator -avd <nome> -read-only -no-snapshot -no-window -no-audio -port 5606 -memory 2048
    python samples.py <file di prova>
    python capture.py emulator-5606 <casadoc.apk> <file di prova> <schermate> [--only pdf,model] [--lang it-IT]
    python export.py <schermate> <cartella del sito>

Attenzione: disinstalla CasaDoc e svuota le cartelle dei file dell'emulatore. Con -read-only spariscono solo da quella sessione; perciò
Phone accetta solo emulatori. Serve la rete la prima volta: le voci italiane si scaricano da sole."""
import argparse
import math
import time
from pathlib import Path

from phone import PACKAGE, Phone
from texts import TEXTS

# le scritte dell'app che si toccano, nelle due lingue; più d'una se cambiano da una versione all'altra
LABELS = {
    "it-IT": {"skip": "Salta", "start": "Inizia senza esempi", "phone": "Telefono", "documents": "Documenti", "storage": "Memoria interna", "more": "Altro", "all": "Seleziona tutto", "add": ("Copia in Documenti", "Aggiungi a Documenti"),
              "read": "Leggi ad alta voce", "listen": "Ascolta", "pause": "Pausa", "done": "Fatto", "cleanup": "Pulizia", "ready": "pronti nella libreria", "next": "Frase successiva", "chapter": "Capitolo precedente", "resume": "Riprendi"},
    "en-US": {"skip": "Skip", "start": "Start without samples", "phone": "Phone", "documents": "Documents", "storage": "Internal storage", "more": "More", "all": "Select all", "add": ("Copy to Documents", "Add to Documents"),
              "read": "Read aloud", "listen": "Play", "pause": "Pause", "done": "Done", "cleanup": "Clean up", "ready": "ready in your library", "next": "Next sentence", "chapter": "Previous chapter", "resume": "Resume"},
}
TIMES = {"photos": "12181805", "lighthouse": "12181742", "model": "12161120", "recipe": "12122015", "archive": "12181910", "form": "12171030", "book": "12092130", "lake": "12180715", "song": "12151545", "costs": "12182105", "vase": "12141015"}
# solo peso, per la pagina Pulizia: non si aprono mai
BALLAST = {"Movies/Boat trip.mp4": 640, "Movies/Sunset timelapse.mp4": 310, "DCIM/Camera/panorama.jpg": 180, "Music/Practice.flac": 220, "Download/old-setup.apk": 95}


class Session:
    def __init__(self, phone, lang, samples, out):
        self.phone, self.lang, self.say, self.names = phone, lang, LABELS[lang], TEXTS[lang]["names"]
        self.document, self.samples, self.out = TEXTS[lang]["documents"][0]["title"], samples / lang, out / lang

    def start(self):
        self.phone.shell(f"am force-stop {PACKAGE}; am start -W -n {PACKAGE}/.MainActivity >/dev/null")

    def prepare(self, apk):
        p, trip = self.phone, f"/sdcard/{self.names['trip']}"
        p.adb("uninstall", PACKAGE, check=False)
        p.adb("install", "-g", apk, timeout=240)
        p.shell("cd /sdcard && for d in *; do [ \"$d\" = Android ] || rm -rf \"$d\"/* ; done; rm -rf /sdcard/*/.thumbnails; "
                + " ".join(f"rm -rf '/sdcard/{t['names']['trip']}';" for t in TEXTS.values()))
        p.adb("push", self.samples / "Phone" / self.names["trip"], "/sdcard/", timeout=180)
        p.shell("mkdir -p /sdcard/Download/Import /sdcard/DCIM/Camera /sdcard/Movies /sdcard/Music; "
                + "; ".join(f"fallocate -l {size}M '/sdcard/{name}'" for name, size in BALLAST.items()))
        for f in sorted((self.samples / "Library").iterdir()):
            p.adb("push", f, "/sdcard/Download/Import/")
        p.adb("push", self.samples / "Phone" / self.names["trip"] / f"{self.names['form']}.pdf", "/sdcard/Download/Import/")
        p.shell("; ".join(f"touch -t 2026{when} '{trip}/{self.names[key]}'*" for key, when in TIMES.items()))
        p.shell(f"appops set {PACKAGE} MANAGE_EXTERNAL_STORAGE allow; appops set {PACKAGE} GET_USAGE_STATS allow; cmd locale set-app-locales {PACKAGE} --user 0 --locales {self.lang}")
        p.tidy()
        p.dark(False)
        self.start()
        # «Salta» porta ai permessi, il secondo agli esempi
        p.tap(self.say["skip"], wait=60)
        p.tap(self.say["skip"])
        p.tap(self.say["start"])
        # i documenti si portano nella libreria come farebbe chi usa l'app
        self.open("Download", "Import")
        p.tap(self.say["more"])
        p.tap(self.say["all"])
        p.tap(self.say["more"])
        p.tap(*self.say["add"])
        if not p.find(self.say["ready"], exact=False, wait=40):
            raise RuntimeError("i documenti non arrivano nella libreria")
        p.shell("rm -r /sdcard/Download/Import")

    def open(self, *path):
        """Da capo fino a una cartella o a un file di «Telefono»."""
        self.start()
        self.phone.tap(self.say["phone"], wait=40)
        self.phone.tap(self.say["storage"])
        for name in path:
            for _ in range(6):
                if self.phone.tap(name, wait=2, optional=True):
                    break
                self.phone.swipe(540, 1700, 540, 900)
            else:
                raise RuntimeError(f"non trovo {name}")

    def both(self, scene, settle=2.):
        """La stessa schermata nei due temi: l'app si ridisegna senza perdere il posto."""
        for theme in ("light", "dark"):
            self.phone.dark(theme == "dark")
            self.phone.tidy()
            time.sleep(settle)
            self.phone.screenshot(self.out / f"{scene}-{theme}.png")
        self.phone.dark(False)

    # ---------- le scene ----------

    def files(self):
        self.open(self.names["trip"])
        self.phone.find(f"{self.names['book']}.epub")
        self.both("files", 3)

    def pdf(self):
        p = self.phone
        self.start()
        p.tap(self.say["documents"], wait=40)
        p.tap(f"{self.names['form']}.pdf")
        # il modulo si cerca a pagina già aperta: finché non c'è, il tocco nasconde solo le barre
        for _ in range(6):
            time.sleep(5)
            p.touch(330, 1700)
            if pad := next((n for n in p.nodes() if n.box[2] - n.box[0] > 2000 and n.box[3] - n.box[1] > 600 and n.label), None):
                break
        else:
            raise RuntimeError("il riquadro della firma non si apre")
        a, b, c, d = pad.box
        for stroke in signature():
            p.draw([(a + (c - a) * x, b + (d - b) * y) for x, y in stroke])
        time.sleep(1)
        p.tap(self.say["done"])
        time.sleep(3)
        self.both("pdf")

    def photo(self):
        self.open(self.names["trip"], self.names["photos"], f"{self.names['lighthouse']}.jpg")
        time.sleep(2)
        self.both("photo")

    def reading(self):
        p = self.phone
        self.open(self.names["trip"], f"{self.names['book']}.epub")
        time.sleep(5)
        p.tap(self.say["more"])
        p.tap(self.say["read"])
        # ci si mette a metà del primo capitolo (riaprendolo il libro riparte da dove si era), e la voce parte solo per la fotografia:
        # così il punto è sempre quello, anche se l'emulatore è lento
        for _ in range(3):
            p.tap(self.say["chapter"], wait=40)
        for _ in range(7):
            p.tap(self.say["next"])
        for theme in ("light", "dark"):
            p.dark(theme == "dark")
            p.tidy()
            p.tap(self.say["listen"], self.say["resume"])
            if not p.find(self.say["pause"], wait=60):
                raise RuntimeError("la voce non parte: serve la rete per scaricarla")
            p.screenshot(self.out / f"reading-{theme}.png")
            p.tap(self.say["pause"])
        p.dark(False)

    def model(self):
        self.open(self.names["trip"], f"{self.names['model']}.3mf")
        self.phone.find(" × ", exact=False, wait=40)
        time.sleep(4)
        self.both("model", 4)

    def document_(self):
        self.start()
        self.phone.tap(self.say["documents"], wait=40)
        self.phone.swipe(540, 1700, 540, 900)
        self.phone.tap(self.document)
        self.both("document", 3)

    def cleanup(self):
        p = self.phone
        self.start()
        p.tap(self.say["phone"], wait=40)
        for _ in range(4):
            if p.tap(self.say["cleanup"], wait=1, optional=True):
                break
            p.swipe(540, 1700, 540, 700)
        time.sleep(6)
        self.both("cleanup", 3)


def signature():
    """Una firma di fantasia, in frazioni del riquadro: una lettera grande, occhielli sempre più piccoli e uno svolazzo."""
    first = [(.20 + .055 * math.cos(t) + .012 * t, .46 - .26 * math.sin(t) * (1 - .06 * t)) for t in (.5 + .33 * n for n in range(20))]
    loops = [(.30 + .0125 * t - .030 * math.sin(t), .60 - (.17 if t < 6 else .10) * (1 - math.cos(t)) / 1.4 + .003 * t) for t in (.42 * n for n in range(62))]
    under = [(.24 + .50 * t, .80 - .09 * math.sin(t * 2.6) + .03 * t) for t in (n / 16 for n in range(17))]
    return first, loops, under


SCENES = {"files": Session.files, "pdf": Session.pdf, "photo": Session.photo, "reading": Session.reading, "model": Session.model, "document": Session.document_, "cleanup": Session.cleanup}

if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    for name in ("serial", "apk", "samples", "out"):
        a.add_argument(name)
    a.add_argument("--only", help="solo queste scene, senza reinstallare")
    a.add_argument("--lang", choices=TEXTS)
    a = a.parse_args()
    for lang in [a.lang] if a.lang else TEXTS:
        session = Session(Phone(a.serial), lang, Path(a.samples), Path(a.out))
        if not a.only:
            session.prepare(a.apk)
        for scene in a.only.split(",") if a.only else SCENES:
            SCENES[scene](session)
