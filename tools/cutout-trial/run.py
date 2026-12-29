"""Passa una cartella di foto ai motori della prova (README.md), su un emulatore o un telefono.

  python run.py --serial emulator-5694 --photos CARTELLA --models CARTELLA --out CARTELLA magic u2netp yunet ...

Ogni motore parte in un processo nuovo. Dalla cartella delle foto si prende anche taps.json, se c'è:
  {"foto.jpg": {"tap": [x, y], "fix": {"magic": [{"keep": false, "width": 0.05, "dots": [[x, y], ...]}]}}}
coi punti in frazioni della foto; senza, si tocca il centro. In uscita: una maschera PNG per foto e motore, e report.json."""
import argparse
import json
import pathlib
import statistics
import subprocess
import sys
import time

PACKAGE = "net.maxeo.casadoc.cutout"
HOME = f"/sdcard/Android/data/{PACKAGE}/files/trial"
PHOTOS = {".jpg", ".jpeg", ".png", ".webp", ".heic"}
MODELS = {"magic": ["magic_enc.tflite", "magic_dec.tflite"], "sam": ["sam_enc.tflite", "sam_dec.tflite", "prompt_encode_const.bin"],
          "blaze": ["blaze_full.tflite"], "mlfaces": [], "mlsubject": [], "android": [], "control": []}


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("engines", nargs="+")
    a.add_argument("--serial", required=True)
    a.add_argument("--photos", type=pathlib.Path)
    a.add_argument("--models", type=pathlib.Path)
    a.add_argument("--out", type=pathlib.Path, required=True)
    a.add_argument("--only", help="solo queste foto, separate da virgole")
    a.add_argument("--timeout", type=int, default=900, help="secondi per motore")
    a = a.parse_args()

    def adb(*args, check=True):
        r = subprocess.run(["adb", "-s", a.serial, *map(str, args)], capture_output=True, text=True, encoding="utf-8", errors="replace")
        if check and r.returncode:
            sys.exit(f"adb {' '.join(map(str, args))}: {r.stderr or r.stdout}")
        return r.stdout

    def push(file, folder):
        there = adb("shell", f"stat -c %s '{HOME}/{folder}/{file.name}' 2>/dev/null", check=False).strip()
        if file.suffix == ".json" or there != str(file.stat().st_size):
            adb("push", file, f"{HOME}/{folder}/{file.name}")

    adb("shell", f"mkdir -p {HOME}/photos {HOME}/models {HOME}/results")
    if a.photos:
        for f in sorted(a.photos.iterdir()):
            if f.suffix.lower() in PHOTOS or f.name == "taps.json":
                push(f, "photos")
    for engine in a.engines:
        kind = engine.split("-")[0]
        for m in MODELS.get(kind, [f"{kind}.tflite"]) if a.models else []:
            push(a.models / m, "models")

    # con adb da root (emulatori) i file sono suoi e l'app non li legge; altrove non serve e non riesce
    media = HOME.replace("/sdcard", "/data/media/0")
    adb("shell", f"chown -R $(stat -c %u /data/data/{PACKAGE}) {media} 2>/dev/null", check=False)

    failed = 0
    for engine in a.engines:
        adb("shell", "am", "force-stop", PACKAGE)
        adb("logcat", "-c", check=False)
        extra = ["--es", "only", a.only] if a.only else []
        adb("shell", "am", "start", "-n", f"{PACKAGE}/net.maxeo.casadoc.trial.TrialActivity", "--es", "engine", engine, *extra)
        end, line, started = time.time() + a.timeout, None, time.time()
        while time.time() < end and not line:
            time.sleep(1)
            log = adb("logcat", "-d", "-s", "CutoutTrial:*", check=False)
            line = next((x for x in log.splitlines() if "FATTO " in x or "ERRORE " in x), None)
            if not line and time.time() - started > 5 and not adb("shell", "pidof", PACKAGE, check=False).strip():
                line = "ERRORE processo morto"
        a.out.mkdir(parents=True, exist_ok=True)
        (a.out / f"{engine}.log").write_text(adb("logcat", "-d", "-v", "time", check=False), encoding="utf-8")
        adb("shell", "am", "force-stop", PACKAGE)
        if not line or "FATTO" not in line:
            failed += 1
            print(f"{engine}: {line or 'ERRORE tempo scaduto'}")
            continue
        if engine == "control":
            print("control: richiesta partita")
            continue
        adb("pull", f"{HOME}/results/{engine}", a.out)
        r = json.loads((a.out / engine / "report.json").read_text(encoding="utf-8"))
        times = [p.get("photoMs", 0) + p["cutMs"] for p in r["photos"]]
        print(f"{engine}: {len(times)} foto; apertura {r['openMs']} ms, prima foto {times[0]} ms, poi {statistics.median(times[1:] or times):.0f} ms; "
              f"memoria {r['memoryBefore']} -> massimo {r['memoryPeak']} MB")
    sys.exit(1 if failed else 0)


main()
