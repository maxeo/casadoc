"""Lancia le prove strumentali sulla matrice di matrix.py, su uno o due emulatori già accesi, e ne fa un riassunto.

    ./gradlew assembleDebug assembleDebugAndroidTest
    python tools/device-tests/run.py 5554 [5556] [--only small-320,tablet] [--tests Smoke] [--alone]
    python tools/device-tests/run.py --list

Una prova caduta si rifà una volta da sola: se passa è «ballerina» e si dice, se ricade è caduta. Una prova che non è partita, o che ha
fatto morire o bloccare il processo, è caduta. Esce con 0 solo se tutto quello che poteva girare è passato. Come si legge e come si
aggiunge una configurazione è in docs/development.md. Solo emulatori: CasaDoc si installa, si svuota e si toglie."""
import argparse
import json
import queue
import random
import re
import signal
import subprocess
import sys
import threading
import time
from collections import Counter
from dataclasses import asdict, dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "tools" / "screenshots"))
from matrix import MATRIX, chosen, short  # noqa: E402
from phone import PACKAGE, Phone  # noqa: E402

APKS = [ROOT / "build/outputs/apk/debug/casadoc-debug.apk", ROOT / "build/outputs/apk/androidTest/debug/casadoc-debug-androidTest.apk"]
RUNNER = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"
OUT = ROOT / "build/device-tests"
CHROME = "/data/local/tmp/chrome-command-line"
STUCK = 480     # secondi senza che la prova in corso finisca: è bloccata. La più lunga, con le scansioni, ne chiede 340 su un emulatore carico
ANDROID = {29: "10", 31: "12", 34: "14", 35: "15", 36: "16"}
PASSED, SKIPPED, FAILED, CRASHED, STUCK_TEST, NEVER = "passata", "saltata", "caduta", "processo morto", "bloccata", "mai partita"
KILLED = "device-tests.ProcessDeath#processoUccisoERipreso"
stop = threading.Event()


class Interrupted(Exception):
    pass


@dataclass
class Result:
    status: str
    seconds: float = 0
    message: str = ""
    retry: str = None       # com'è andata da sola, se la prima volta era caduta

    @property
    def flaky(self): return self.retry == PASSED

    @property
    def bad(self): return self.status not in (PASSED, SKIPPED) and not self.flaky


@dataclass
class Report:
    config: object
    port: int = None
    seconds: float = 0
    skipped: str = None     # perché la configurazione non è partita: manca l'immagine
    problem: str = None     # perché non vale: condizioni non applicate, emulatore sparito
    results: dict = field(default_factory=dict)

    def count(self, test): return sum(1 for r in self.results.values() if test(r))

    @property
    def bad(self): return self.skipped is None and (self.problem is not None or not self.results or any(r.bad for r in self.results.values()))


class Device(Phone):
    """Un emulatore con le sue condizioni: com'era, come lo vuole una configurazione, e di nuovo com'era."""
    SETTINGS = ["system accelerometer_rotation", "system user_rotation", "system font_scale", "global window_animation_scale", "global transition_animation_scale",
                "global animator_duration_scale", "global hide_error_dialogs", "global stay_on_while_plugged_in"]

    def __init__(self, port):
        super().__init__(f"emulator-{port}")
        self.port, self.memo, self.before = port, OUT / f"before-{port}.json", None

    def ask(self, command): return self.adb("shell", command).strip()

    def look(self):
        """Lo stato di adesso di tutto quello che le configurazioni cambiano."""
        override = lambda text: next((x.split(": ")[1] for x in text.splitlines() if x.startswith("Override")), "reset")
        return {"boot": self.ask("cat /proc/sys/kernel/random/boot_id"), "size": override(self.ask("wm size")), "density": override(self.ask("wm density")),
                "night": self.ask("cmd uimode night").split(": ")[-1], **{k: self.ask(f"settings get {k}") for k in self.SETTINGS}}

    def prepare(self, replace):
        if self.adb("shell", "getprop ro.boot.qemu; getprop ro.kernel.qemu", check=False).split()[:1] != ["1"]:
            raise SystemExit("non risponde, o non è un emulatore")
        self.api = int(self.ask("getprop ro.build.version.sdk"))
        now = self.look()
        # un giro finito male ha lasciato scritto com'era prima: vale quello, se l'emulatore non è ripartito da allora
        left = json.loads(self.memo.read_text()) if self.memo.exists() else None
        if left and left["boot"] == now["boot"]: self.before = left
        elif not replace and PACKAGE in self.ask("pm list packages net.maxeo.casadoc"):
            raise SystemExit("CasaDoc c'è già, e le prove la svuotano. Toglila, o ripeti con --replace")
        self.before = self.before or now
        self.memo.write_text(json.dumps(self.before))
        self.remove()
        for apk in APKS: self.adb("install", "-r", "-g", "-t", apk, timeout=600)
        # Chrome mai aperto mostra il suo benvenuto al posto della pagina dell'accesso ai servizi
        self.shell(f"echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > {CHROME}; am set-debug-app --persistent com.android.chrome; am force-stop com.android.chrome")
        self.tests = self.listing()

    def remove(self):
        for name in (PACKAGE + ".test", PACKAGE): self.adb("uninstall", name, check=False, timeout=300)

    def restore(self):
        if self.before is None: return
        self.shell(f"am force-stop {PACKAGE}; rm -f {CHROME}; am clear-debug-app; am force-stop com.android.chrome")
        self.put(self.before)
        self.remove()
        now = self.look()
        wrong = [k for k in now if k != "boot" and now[k] != self.before[k]]
        if wrong: print(f"ATTENZIONE, {self.serial} non è tornato com'era: {wrong}. Lo stato di prima è in {self.memo}", flush=True)
        else: self.memo.unlink(missing_ok=True)

    def put(self, state):
        commands = [f"wm size {state['size']}", f"wm density {state['density']}", f"cmd uimode night {state['night']}"]
        commands += [f"settings delete {k}" if state[k] == "null" else f"settings put {k} {state[k]}" for k in self.SETTINGS]
        self.shell("; ".join(commands) + "; input keyevent WAKEUP; wm dismiss-keyguard")

    def apply(self, c):
        """Mette le condizioni di [c] e controlla che Android le abbia prese: se no la prova varrebbe per un altro telefono."""
        self.shell(f"am force-stop {PACKAGE}; pm clear {PACKAGE}; appops set {PACKAGE} MANAGE_EXTERNAL_STORAGE allow; logcat -c")
        wanted = {"size": c.size or "reset", "density": str(c.density or "reset"), "night": "yes" if c.dark else "no",
                  **dict(zip(self.SETTINGS, ["0", str(c.rotation), str(c.font), "0", "0", "0", "1", "7"]))}
        self.put(wanted)
        now = self.look()
        wrong = {k: now[k] for k in wanted if now[k] != wanted[k]}
        if c.locale:
            self.shell(f"cmd locale set-app-locales {PACKAGE} --user 0 --locales {c.locale}")
            got = self.shell(f"cmd locale get-app-locales {PACKAGE} --user 0")
            if c.locale not in got: wrong["locale"] = got.strip()
        if wrong: raise RuntimeError(f"condizioni non applicate: {wrong}")

    # ---------- le prove ----------

    def listing(self):
        """Tutte le prove che ci sono, senza farle: serve a sapere quali non sono partite."""
        found = list(self.instrument(["-e log true"], None)[0])
        if not found: raise SystemExit("nessuna prova nell'apk")
        return found

    def instrument(self, options, log):
        """Un «am instrument»: i risultati nell'ordine, e perché è finito prima, se è finito prima."""
        command = f"am instrument -w -r {' '.join(options)} {RUNNER}"
        process = subprocess.Popen(["adb", "-s", self.serial, "shell", command], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL)
        lines = queue.Queue()

        def read():
            for line in process.stdout: lines.put(line.decode("utf-8", "replace").rstrip("\r\n"))
            lines.put(None)
        threading.Thread(target=read, daemon=True).start()
        results, fields, key, running, since, end, finished = {}, {}, None, None, time.time(), "", False
        # si scrive mentre arriva: un giro lungo si può guardare
        kept = log.open("a", encoding="utf-8", buffering=1) if log else None
        if kept: kept.write(command + "\n")
        try:
            while True:
                if stop.is_set(): raise Interrupted
                try: line = lines.get(timeout=1)
                except queue.Empty:
                    if time.time() - since < STUCK: continue
                    end = f"bloccata: niente da {STUCK} secondi"
                    if running: results[running] = Result(STUCK_TEST, time.time() - since, end)
                    running = None
                    break
                if line is None: break
                if kept: kept.write(line + "\n")
                if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
                    code, test = int(line.split(": ")[1]), f"{fields.get('class')}#{fields.get('test')}"
                    if code == 1: running, since = test, time.time()
                    elif "test" in fields:
                        status = {0: PASSED, -3: SKIPPED, -4: SKIPPED}.get(code, FAILED)
                        results[test] = Result(status, time.time() - since, "" if status == PASSED else fields.get("stack", "").strip())
                        running, since = None, time.time()
                    fields, key = {}, None
                elif line.startswith(("INSTRUMENTATION_STATUS: ", "INSTRUMENTATION_RESULT: ")):
                    key, _, value = line.split(": ", 1)[1].partition("=")
                    fields[key] = value
                    if key in ("shortMsg", "longMsg"): end = f"{end} {value}".strip()
                elif line.startswith("INSTRUMENTATION_CODE: "): finished = line.endswith("-1")
                elif line.startswith(("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED")) or line.startswith(("adb: ", "error: ")): end = f"{end} {line}".strip()
                elif key: fields[key] += "\n" + line
        finally:
            process.kill()
            if not finished: self.adb("shell", f"am force-stop {PACKAGE}", check=False)
            if kept: kept.close()
        # partita e mai finita: il processo è morto sotto di lei
        if running: results[running] = Result(CRASHED, time.time() - since, end or "am instrument è finito senza dirne l'esito")
        return results, end or ("" if finished else "am instrument è finito a metà")

    def run(self, tests, extra, log):
        """Fa [tests] e non ne perde nessuna: se il processo muore, quelle dopo ripartono in un altro."""
        results, left = {}, list(tests)
        while left:
            got, end = self.instrument([*extra, f"-e class '{','.join(left)}'"], log)
            results |= {t: r for t, r in got.items() if t in left}
            before, left = len(left), [t for t in left if t not in results]
            if len(left) == before:
                return results | {t: Result(NEVER, 0, end or "am instrument non l'ha lanciata") for t in left}
        return results

    def process_death(self):
        """Il processo ucciso da Android mentre l'app è dietro: riaprendola c'è la stessa nota. Da dentro una prova non si può fare, morirebbe anche lei."""
        since, name, words = time.time(), "Nota da ritrovare", "castagne e mirtilli"
        pid = lambda: self.shell(f"pidof {PACKAGE}").strip()

        def until(what, done, seconds=60):
            end = time.time() + seconds
            while not done():
                if stop.is_set(): raise Interrupted
                if time.time() > end: raise RuntimeError(f"non arriva: {what}")
                time.sleep(.3)
        try:
            self.shell(f"am force-stop {PACKAGE}; am start -W -n {PACKAGE}/.MainActivity -a android.intent.action.SEND -t text/plain "
                       f"--es android.intent.extra.SUBJECT '{name}' --es android.intent.extra.TEXT '{words}'")
            if not self.find(words, exact=False, wait=60): raise RuntimeError("la nota non si apre")
            first = pid()
            self.shell("input keyevent HOME")
            # «am kill» lascia stare chi è ancora davanti: si ripete finché l'app non è dietro davvero
            until("il processo morto", lambda: self.shell(f"am send-trim-memory {PACKAGE} COMPLETE; am kill {PACKAGE}") is not None and not pid())
            self.shell(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {PACKAGE}/.MainActivity")
            if not self.find(words, exact=False, wait=60): raise RuntimeError("riaperta l'app, la nota di prima non c'è")
            if pid() in ("", first): raise RuntimeError("il processo non è cambiato: la prova non vale")
            return Result(PASSED, time.time() - since)
        except (RuntimeError, subprocess.TimeoutExpired) as e:
            return Result(FAILED, time.time() - since, str(e))

    def play(self, c, folder, pattern, alone):
        """Una configurazione intera, con la seconda possibilità per le cadute."""
        report, since = Report(c, self.port), time.time()
        folder.mkdir(parents=True)
        log = folder / "instrument.txt"
        try:
            self.apply(c)
            tests = [t for t in chosen(c, self.tests) if re.search(pattern, short(t))]
            extra = (["-e lowMemory true"] if c.low_memory else []) + ([f"-e folded {c.folded}"] if c.folded else [])
            if alone:
                random.shuffle(tests)
                for t in tests: report.results |= self.run([t], extra, log)
            else: report.results = self.run(tests, extra, log)
            again = lambda t: self.run([t], extra, log)[t]
            if c.low_memory and re.search(pattern, KILLED):
                report.results[KILLED] = self.process_death()
            down = [t for t, r in report.results.items() if r.bad]
            if down:
                (folder / "logcat.txt").write_bytes(self.adb("exec-out", "logcat -d -t 6000", binary=True, check=False))
                self.adb("pull", f"/sdcard/Android/data/{PACKAGE}/files/shots", folder / "shots", check=False)
            for t in down:
                second = self.process_death() if t == KILLED else again(t)
                report.results[t].retry = second.status
                if second.status != PASSED: report.results[t].message += "\n\nDa sola: " + second.message
            if not report.results: report.problem = "nessuna prova scelta"
        except Interrupted:
            report.problem = "interrotta"
        except Exception as e:  # l'emulatore sparito, adb che non risponde: la configurazione non vale
            report.problem = f"{type(e).__name__}: {e}"[:400]
        report.seconds = time.time() - since
        return report


# ---------- il riassunto ----------

def clock(seconds): return f"{int(seconds) // 60}:{int(seconds) % 60:02d}"


def reason(message):
    first = next((x for x in message.splitlines() if x.strip()), "senza un perché")
    return re.sub(r"^[\w.$]*(Exception|Error|Failure): ?", "", first)[:400] or first


def summary(reports, seconds, notes, trouble=()):
    rows = [["Configurazione", "Che cos'è", "Porta", "Passate", "Saltate", "Ballerine", "Cadute", "Durata", "Esito"]]
    for r in reports:
        if r.skipped: rows.append([r.config.name, r.config.about, "", "", "", "", "", "", "NON PROVATA"])
        else: rows.append([r.config.name, r.config.about, str(r.port or ""), str(r.count(lambda x: x.status == PASSED)), str(r.count(lambda x: x.status == SKIPPED)),
                           str(r.count(lambda x: x.flaky)), str(r.count(lambda x: x.bad)), clock(r.seconds), "CADUTA" if r.bad else "ballerina" if r.count(lambda x: x.flaky) else "passata"])
    wide = [max(len(x[i]) for x in rows) for i in range(len(rows[0]))]
    table = ["| " + " | ".join(x.ljust(w) for x, w in zip(row, wide)) + " |" for row in rows]
    table.insert(1, "|" + "|".join("-" * (w + 2) for w in wide) + "|")
    bad, ran = [r for r in reports if r.bad], [r for r in reports if not r.skipped]
    verdict = "CADUTO" if bad or not ran else "NON FINITO BENE" if trouble else "PASSATO, ma con prove ballerine" if any(r.count(lambda x: x.flaky) for r in ran) else "PASSATO"
    out = [f"# Prove sui dispositivi: {verdict}", "", f"{len(ran)} configurazioni provate su {len(reports)}, in {clock(seconds)}.", *(f"- {n}" for n in [*notes, *(f"**{x}**" for x in trouble)]), "", *table]

    def section(title, lines): out.extend(["", f"## {title}", "", *lines] if lines else [])
    section("Cadute", [f"- {r.config.name}: **{r.problem}**" for r in bad if r.problem] +
            [f"- {r.config.name}, `{short(t)}`: {x.status}, e da sola {x.retry or 'non rifatta'}. {reason(x.message)}" for r in bad for t, x in r.results.items() if x.bad])
    section("Ballerine: cadute la prima volta, passate da sole", [f"- {r.config.name}, `{short(t)}`: {x.status}. {reason(x.message)}" for r in ran for t, x in r.results.items() if x.flaky])
    section("Non provate", [f"- {r.config.name}: {r.skipped}" for r in reports if r.skipped])
    skips = Counter((r.config.name, reason(x.message)) for r in ran for x in r.results.values() if x.status == SKIPPED)
    section("Perché alcune prove si sono saltate", [f"- {name}, {n}: {why}" for (name, why), n in skips.items()])
    slow = sorted(((x.seconds, r.config.name, short(t)) for r in ran for t, x in r.results.items()), reverse=True)[:8]
    section("Le più lente", [f"- {s:.0f} s, {name}, `{t}`" for s, name, t in slow])
    return "\n".join(out) + "\n", not bad and bool(ran)


def main():
    for stream in (sys.stdout, sys.stderr): stream.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("ports", nargs="*", type=int, help="le porte degli emulatori, al massimo due")
    p.add_argument("--only", default="", help="solo queste configurazioni, separate da virgole")
    p.add_argument("--tests", default="", help="solo le prove che hanno questo nel nome (espressione regolare)")
    p.add_argument("--alone", action="store_true", help="ogni prova in un processo suo e in ordine casuale: dice se valgono da sole")
    p.add_argument("--replace", action="store_true", help="se CasaDoc è già installata, toglila coi suoi dati")
    p.add_argument("--list", action="store_true", help="mostra la matrice")
    a = p.parse_args()
    if a.list: return print("\n".join(f"{c.name:12} Android {ANDROID[c.api]}  {c.about}" for c in MATRIX))
    names = [x for x in a.only.split(",") if x]
    wrong = set(names) - {c.name for c in MATRIX}
    if wrong or not 1 <= len(a.ports) <= 2 or len(set(a.ports)) != len(a.ports): p.error(f"non conosco {', '.join(wrong)}" if wrong else "servono una o due porte diverse")
    for apk in APKS:
        if not apk.exists(): p.error(f"manca {apk.name}: ./gradlew assembleDebug assembleDebugAndroidTest")
    # Ctrl+C e la chiusura da fuori fanno la stessa cosa: si ferma, e gli emulatori tornano com'erano
    for s in (signal.SIGINT, signal.SIGTERM, getattr(signal, "SIGBREAK", signal.SIGTERM)): signal.signal(s, lambda *_: stop.set())

    since, out = time.time(), OUT / time.strftime("%Y%m%d-%H%M%S")
    OUT.mkdir(parents=True, exist_ok=True)
    source = max(f.stat().st_mtime for f in (ROOT / "src").rglob("*") if f.is_file())
    notes = ["**L'apk è più vecchio dei sorgenti: queste prove valgono per il codice di prima.**"] if min(x.stat().st_mtime for x in APKS) < source else []
    if a.tests: notes.append(f"Solo le prove con «{a.tests}» nel nome.")
    todo = sorted((c for c in MATRIX if not names or c.name in names), key=lambda c: -c.cost)
    devices, reports, lock = [Device(x) for x in a.ports], {}, threading.Lock()

    def work(d):
        while not stop.is_set():
            with lock:
                c = next((c for c in todo if c.api == d.api), None)
                if c is None: return
                todo.remove(c)
            print(f"[{d.port}] {c.name}: {c.about}", flush=True)
            r = reports[c.name] = d.play(c, out / c.name, a.tests, a.alone)
            print(f"[{d.port}] {c.name}: {'CADUTA' if r.bad else 'passata'}, {r.count(lambda x: x.status == PASSED)} passate, {r.count(lambda x: x.flaky)} ballerine, {r.count(lambda x: x.bad)} cadute, {clock(r.seconds)}"
                  + (f" ({r.problem})" if r.problem else ""), flush=True)
            # senza emulatore le altre cadrebbero tutte: restano all'altra porta, o fra le mai partite
            if r.problem and d.adb("get-state", check=False).strip() != "device": return

    def together(job):
        """Una cosa su tutti gli emulatori insieme. Si aspetta a scatti, se no Ctrl+C non arriverebbe."""
        failed = []

        def safe(d):
            try: job(d)
            except (Exception, SystemExit) as e: failed.append(f"{d.serial}: {str(e).strip()}")
        threads = [threading.Thread(target=safe, args=(d,)) for d in devices]
        for t in threads: t.start()
        while any(t.is_alive() for t in threads): time.sleep(.2)
        return failed
    failed = []
    try:
        failed = together(lambda d: d.prepare(a.replace))
        if not failed and not stop.is_set(): failed = together(work)
    finally:
        failed += together(lambda d: d.restore())
    if not any(hasattr(d, "tests") for d in devices): sys.exit("\n".join(failed) or "interrotto")
    out.mkdir(exist_ok=True)
    apis = {d.api for d in devices if hasattr(d, "api")}
    for c in todo:
        reports[c.name] = Report(c, problem="mai partita: " + ("interrotto" if stop.is_set() else "l'emulatore non c'era più")) if c.api in apis else \
            Report(c, skipped=f"serve un emulatore con Android {ANDROID[c.api]} (API {c.api}), e fra le porte date non c'è. Come aggiungerlo: docs/development.md")
    ordered = [reports[c.name] for c in MATRIX if c.name in reports]
    text, good = summary(ordered, time.time() - since, notes, failed)
    (out / "summary.md").write_text(text, encoding="utf-8")
    (out / "results.json").write_text(json.dumps([{**asdict(r), "config": asdict(r.config)} for r in ordered], ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"\n{text}\nTutto in {out}")
    sys.exit(130 if stop.is_set() else 0 if good and not failed else 1)


if __name__ == "__main__":
    main()
