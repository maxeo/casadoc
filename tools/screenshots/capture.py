"""Fotografa l'app vera su un emulatore usa e getta, in italiano e in inglese, col tema scelto in export.py.

    python samples.py <file di prova>
    emulator -avd <nome> -read-only -no-snapshot -no-window -no-audio -port 5606 -memory 2048 \\
        -camera-back imagefile:<file di prova>/camera.jpg -camera-front emulated
    python capture.py emulator-5606 <casadoc.apk> <file di prova> <schermate> [--only pdf,model] [--lang it-IT]
    python export.py <schermate>

Attenzione: disinstalla CasaDoc e svuota le cartelle dei file dell'emulatore. Con -read-only spariscono solo da quella sessione; perciò
Phone accetta solo emulatori. La scena della fotocamera è un'immagine: «-camera-back imagefile» c'è almeno dall'emulatore 37. Serve la
rete la prima volta: le voci italiane si scaricano da sole. Con --only la fotocamera va fotografata una volta: ripetendola la griglia si spegne."""
import argparse
import math
import time
from pathlib import Path

from classics import CLASSICS
from export import TITLES
from phone import PACKAGE, Phone
from texts import TEXTS

# le scritte dell'app che si toccano, nelle due lingue; più d'una se cambiano da una versione all'altra
LABELS = {
    "it-IT": {"skip": "Salta", "start": "Inizia senza esempi", "phone": "Telefono", "documents": "Documenti", "storage": "Memoria interna", "more": "Altro", "all": "Seleziona tutto", "add": ("Copia in Documenti", "Aggiungi a Documenti"),
              "here": "Ascolta da qui", "listen": "Ascolta", "pause": "Pausa", "done": "Fatto", "cleanup": "Pulizia", "new": "Nuovo documento", "photo": "Foto", "grid": "Griglia", "edit": "Modifica", "timeline": "Striscia del montaggio", "close": "Chiudi"},
    "en-US": {"skip": "Skip", "start": "Start without samples", "phone": "Phone", "documents": "Documents", "storage": "Internal storage", "more": "More", "all": "Select all", "add": ("Copy to Documents", "Add to Documents"),
              "here": "Listen from here", "listen": "Play", "pause": "Pause", "done": "Done", "cleanup": "Clean up", "new": "New document", "photo": "Photo", "grid": "Grid", "edit": "Edit", "timeline": "Editing strip", "close": "Close"},
}
TIMES = {"photos": "12181805", "lighthouse": "12181742", "model": "12161120", "recipe": "12122015", "archive": "12181910", "form": "12171030", "classic": "12092130", "lake": "12180715", "song": "12151545", "costs": "12182105", "vase": "12141015"}
# solo peso, per la pagina Pulizia: non si aprono mai
BALLAST = {"Movies/Boat trip.mp4": 640, "Movies/Sunset timelapse.mp4": 310, "DCIM/Camera/panorama.jpg": 180, "Music/Practice.flac": 220, "Download/old-setup.apk": 95}


class Session:
    def __init__(self, phone, lang, samples, out):
        self.phone, self.lang, self.say, self.names, self.book = phone, lang, LABELS[lang], TEXTS[lang]["names"], CLASSICS[lang]["file"]
        self.document, self.montage, self.samples, self.out = TEXTS[lang]["documents"][0]["title"], TEXTS[lang]["video"]["title"], samples / lang, out / lang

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
        p.shell("; ".join(f"touch -t 2026{when} '{trip}/{self.book if key == 'classic' else self.names[key]}'*" for key, when in TIMES.items()))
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
        # l'elenco può essere più lungo dello schermo: si guarda il montaggio, il più pesante, che arriva in cima
        p.tap(self.say["documents"])
        if not p.find(self.montage, wait=60):
            raise RuntimeError("i documenti non arrivano nella libreria")
        p.shell("rm -r /sdcard/Download/Import")

    def open(self, *path):
        """Da capo fino a una cartella o a un file di «Telefono»."""
        self.start()
        self.phone.tap(self.say["phone"], wait=40)
        self.phone.tap(self.say["storage"])
        for name in path:
            self.pick(name)

    def pick(self, name):
        """Tocca una riga di un elenco, scorrendo finché non si vede."""
        for _ in range(6):
            if self.phone.tap(name, wait=2, optional=True):
                break
            self.phone.swipe(540, 1700, 540, 900)
        else:
            raise RuntimeError(f"non trovo {name}")

    def shot(self, scene, settle=2.):
        """La schermata, nel tema con cui va nello Store: l'app si ridisegna senza perdere il posto."""
        self.phone.tidy()
        time.sleep(settle)
        self.phone.screenshot(self.out / f"{scene}.png")

    # ---------- le scene ----------

    def files(self):
        self.open(self.names["trip"])
        self.phone.find(f"{self.book}.epub")
        self.shot("files", 3)

    def camera(self):
        """Il mirino coi suoi comandi; la griglia si accende da «Altro»."""
        p = self.phone
        self.start()
        p.tap(self.say["documents"], wait=40)
        p.tap(self.say["new"])
        p.tap(self.say["photo"])
        p.tap(self.say["more"], wait=40)
        if not p.find(self.say["grid"], exact=False).label.startswith(self.say["grid"]):
            raise RuntimeError("«Altro» non si apre")
        p.tap(self.say["grid"], exact=False)
        p.back()
        self.shot("camera", 4)
        p.back()

    def video(self):
        """L'editor sul montaggio di prova, fermo dove si vedono insieme la scritta e il riquadro, con la voce registrata scelta."""
        p = self.phone
        self.start()
        p.tap(self.say["documents"], wait=40)
        self.pick(self.montage)
        p.tap(self.say["edit"], wait=40)
        strip = p.find(self.say["timeline"], wait=40)
        # le miniature e l'onda dell'audio si disegnano da sole
        time.sleep(5)
        left, top, right, bottom = strip.box
        middle = (left + right) / 2
        # il cursore a cinque secondi circa, oltre il nome della voce, poi un tocco sulla voce registrata, l'ultima riga che si vede
        p.draw([(middle + 440 - 445 * n / 15, top + 160) for n in range(16)])
        p.touch(middle + 200, bottom - 26)
        # il riquadro arriva per ultimo: l'emulatore decodifica piano
        self.shot("video", 12)
        # se no, alla scena dopo, l'app riaprirebbe l'editor
        p.tap(self.say["close"])

    def pdf(self):
        p = self.phone
        self.start()
        p.tap(self.say["documents"], wait=40)
        self.pick(f"{self.names['form']}.pdf")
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
        self.shot("pdf")

    def reading(self):
        p = self.phone
        self.open(self.names["trip"], f"{self.book}.epub")
        if not p.tap(self.say["here"], wait=30, optional=True):
            # il libro si riapre già in ascolto, se l'ultima volta si ascoltava
            p.find(self.say["listen"])
        # dalla cima, col titolo in vista: riaprendolo il libro riparte da dove si era
        for _ in range(3):
            p.swipe(540, 700, 540, 1700)
        # la prima volta il telefono scarica la voce, e intanto l'app non parte: si ritocca la prima frase finché non si sente
        opening = CLASSICS[self.lang]["chapters"][0][1][0][:40]
        for _ in range(12):
            time.sleep(3)
            first = p.find(opening, exact=False)
            p.touch(first.box[0] + 300, first.box[1] + 30)
            if p.find(self.say["pause"], wait=8):
                break
        else:
            raise RuntimeError("la voce non parte: serve la rete per scaricarla")
        # cinque secondi dopo l'ultimo tocco l'app porta in vista la parola letta; poi si scende finché il titolo si vede intero,
        # e per altri cinque secondi la pagina resta lì
        time.sleep(5)
        top = p.find(opening, exact=False).box[1]
        p.swipe(540, 1000, 540, 1000 + max(0, 800 - top) + 21, 1200)
        p.screenshot(self.out / "reading.png")
        p.tap(self.say["pause"], optional=True, wait=5)

    def model(self):
        self.open(self.names["trip"], f"{self.names['model']}.3mf")
        self.phone.find(" × ", exact=False, wait=40)
        time.sleep(4)
        self.shot("model", 4)

    def document_(self):
        self.start()
        self.phone.tap(self.say["documents"], wait=40)
        self.pick(self.document)
        self.shot("document", 3)

    def cleanup(self):
        p = self.phone
        self.start()
        p.tap(self.say["phone"], wait=40)
        for _ in range(4):
            if p.tap(self.say["cleanup"], wait=1, optional=True):
                break
            p.swipe(540, 1700, 540, 700)
        time.sleep(6)
        self.shot("cleanup", 3)


def signature():
    """Una firma di fantasia, in frazioni del riquadro: una lettera grande, occhielli sempre più piccoli e uno svolazzo."""
    first = [(.20 + .055 * math.cos(t) + .012 * t, .46 - .26 * math.sin(t) * (1 - .06 * t)) for t in (.5 + .33 * n for n in range(20))]
    loops = [(.30 + .0125 * t - .030 * math.sin(t), .60 - (.17 if t < 6 else .10) * (1 - math.cos(t)) / 1.4 + .003 * t) for t in (.42 * n for n in range(62))]
    under = [(.24 + .50 * t, .80 - .09 * math.sin(t * 2.6) + .03 * t) for t in (n / 16 for n in range(17))]
    return first, loops, under


SCENES = {"files": Session.files, "camera": Session.camera, "video": Session.video, "pdf": Session.pdf, "reading": Session.reading, "model": Session.model, "document": Session.document_, "cleanup": Session.cleanup}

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
            session.phone.dark(TITLES[scene][0] == "dark")
            session.phone.tidy()
            SCENES[scene](session)
