"""Il telefono simulato visto da qui: comandi adb, tocchi per testo e schermate con la barra di stato pulita.

Solo emulatori: uiautomator non va mai usato su un telefono vero (spegne i servizi di accessibilità)."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "net.maxeo.casadoc"


class Phone:
    def __init__(self, serial):
        if not re.fullmatch(r"emulator-\d+", serial):
            raise SystemExit(f"{serial}: solo emulatori")
        self.serial = serial

    def adb(self, *args, binary=False, check=True, timeout=90):
        run = subprocess.run(["adb", "-s", self.serial, *map(str, args)], capture_output=True, timeout=timeout)
        if check and run.returncode:
            raise RuntimeError(f"adb {args}: {run.stderr.decode(errors='replace')[:300]}")
        return run.stdout if binary else run.stdout.decode("utf-8", "replace")

    def shell(self, command, check=False):
        return self.adb("shell", command, check=check)

    # ---------- che cosa si vede ----------

    def nodes(self):
        for _ in range(8):
            out = self.adb("exec-out", "uiautomator dump --compressed /dev/tty 2>/dev/null", check=False)
            end = out.find("</hierarchy>")
            if end > 0:
                return [Node(x) for x in ET.fromstring(out[out.find("<?xml"):end + 12]).iter("node")]
            time.sleep(1)
        raise RuntimeError("la schermata non si ferma: uiautomator non risponde")

    def find(self, *texts, exact=True, wait=20):
        """Il primo elemento con uno di questi testi, anche solo descritto; None se in [wait] secondi non arriva."""
        end = time.time() + wait
        while True:
            for node in self.nodes():
                for text in texts:
                    if text in (node.text, node.label) if exact else text in node.text or text in node.label:
                        return node
            if time.time() > end:
                return None
            time.sleep(.5)

    def tap(self, *texts, exact=True, wait=20, optional=False):
        node = self.find(*texts, exact=exact, wait=wait)
        if node:
            self.touch(*node.center)
        elif not optional:
            raise RuntimeError(f"non trovo {texts}; si vede: {[n.text or n.label for n in self.nodes() if n.text or n.label][:40]}")
        return node

    def touch(self, x, y):
        self.shell(f"input tap {int(x)} {int(y)}")
        time.sleep(.6)

    def swipe(self, x1, y1, x2, y2, ms=400):
        self.shell(f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {ms}")
        time.sleep(.8)

    def draw(self, points):
        """Un tratto di dito: un comando solo, se no ogni punto costerebbe un collegamento."""
        steps = [f"input motionevent {'DOWN' if n == 0 else 'MOVE'} {int(x)} {int(y)}" for n, (x, y) in enumerate(points)]
        self.shell(";".join(steps + [f"input motionevent UP {int(points[-1][0])} {int(points[-1][1])}"]))

    def back(self):
        self.shell("input keyevent BACK")
        time.sleep(.6)

    # ---------- preparazione ----------

    def tidy(self):
        """Barra di stato uguale in tutte le schermate, senza notifiche né animazioni, e schermo in piedi: il riquadro della firma lo corica."""
        self.shell("settings put global sysui_demo_allowed 1; settings put system screen_off_timeout 1800000; settings put system accelerometer_rotation 0; settings put system user_rotation 0; svc power stayon true; input keyevent WAKEUP; wm dismiss-keyguard;"
                   "for x in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $x 0; done")
        demo = "am broadcast -a com.android.systemui.demo -e command "
        self.shell(";".join(demo + x for x in ("enter", "clock -e hhmm 0930", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4 -e fully true",
                                               "network -e mobile hide", "notifications -e visible false")) + " >/dev/null")

    def dark(self, on):
        self.shell(f"cmd uimode night {'yes' if on else 'no'}")
        time.sleep(2.5)

    def screenshot(self, target):
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(self.adb("exec-out", "screencap -p", binary=True))
        print(target.name, flush=True)


class Node:
    def __init__(self, x):
        self.text, self.label = x.get("text", ""), x.get("content-desc", "")
        self.box = tuple(map(int, re.findall(r"-?\d+", x.get("bounds", "[0,0][0,0]"))))
        self.checked, self.kind = x.get("checked") == "true", x.get("class", "")

    @property
    def center(self):
        a, b, c, d = self.box
        return (a + c) / 2, (b + d) / 2
