"""Misura l'editor video su un dispositivo e confronta due versioni dell'app, a turno (A B A B…).

  python speed.py samples <cartella>                      video e audio inventati, con ffmpeg
  python speed.py push <seriale> <cartella>               li mette nell'app (di prova: serve run-as)
  python speed.py run <seriale> --app A=a.apk --app B=b.apk --test prove.apk \
      --what opening:dissolves,strip_:cuts [--turns 3] [--rounds 2] [--arg clips=20] [--out righe.tsv]
  python speed.py table righe.tsv [altre.tsv]             mediana e scarto (MAD) di ogni misura

Le misure sono i metodi di EditorSpeedTest, i progetti quelli che lui sa fare.
"""
import argparse, collections, os, re, statistics, subprocess, sys

APP = "net.maxeo.casadoc"
TEST = f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"
ENV = dict(os.environ, MSYS_NO_PATHCONV="1")


def adb(serial, *args, timeout=600):
    r = subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout, env=ENV)
    if r.returncode:
        sys.exit(f"adb {' '.join(args)}: {r.stdout}{r.stderr}")
    return r.stdout


def samples(folder):
    os.makedirs(folder, exist_ok=True)

    def video(name, picture, tone, seconds, rate, key):
        return ["-f", "lavfi", "-i", picture, "-f", "lavfi", "-i", f"sine=frequency={tone}:sample_rate=48000:duration={seconds}", "-t", str(seconds), "-c:v", "libx264", "-preset", "veryfast",
                "-pix_fmt", "yuv420p", "-b:v", rate, "-g", str(key), "-keyint_min", str(key), "-sc_threshold", "0", "-c:a", "aac", "-shortest", name]
    hd = "size=1920x1080:rate=30"
    jobs = [video("V1.mp4", f"testsrc2={hd}", 300, 12, "12M", 30), video("V2.mp4", f"testsrc={hd}", 400, 12, "12M", 30), video("V3.mp4", f"mandelbrot={hd}", 500, 12, "12M", 30),
            video("V4.mp4", f"smptehdbars={hd},noise=alls=12:allf=t", 600, 12, "12M", 30), video("V5.mp4", f"gradients={hd}:speed=0.05", 700, 12, "12M", 30),
            video("K4.mp4", "testsrc2=size=3840x2160:rate=30", 350, 12, "40M", 30), video("LONG.mp4", f"testsrc2={hd}", 320, 60, "12M", 60)]
    jobs += [["-f", "lavfi", "-i", f"sine=frequency={i * 220}:duration=60", "-c:a", "aac", f"S{i}.m4a"] for i in (1, 2, 3)]
    for job in jobs:
        subprocess.run(["ffmpeg", "-v", "error", "-y", *job], cwd=folder, check=True)


def push(serial, folder):
    adb(serial, "shell", f"run-as {APP} mkdir -p files/studio-samples")
    for name in sorted(os.listdir(folder)):
        if re.fullmatch(r"\w+\.(mp4|m4a)", name):
            adb(serial, "push", os.path.join(folder, name), f"/data/local/tmp/{name}")
            adb(serial, "shell", f"chmod 644 /data/local/tmp/{name}; run-as {APP} cp /data/local/tmp/{name} files/studio-samples/{name}; rm /data/local/tmp/{name}")


def install(serial, name):
    adb(serial, "shell", f"pm install -r -t /data/local/tmp/speed-{name}.apk")
    # compilata per intero: se no si misurerebbe anche quanto il telefono ha già imparato dell'app appena messa
    adb(serial, "shell", f"cmd package compile -m speed -f {APP}")


def run(a):
    apps = dict(x.split("=", 1) for x in a.app)
    adb(a.serial, "install", "-r", "-t", a.test)
    # le versioni stanno già sul dispositivo: a ogni turno si rimettono da lì
    for name, apk in apps.items():
        adb(a.serial, "push", apk, f"/data/local/tmp/speed-{name}.apk")
    # i codec scrivono molto: col registro di sempre le prime misure andrebbero perse
    adb(a.serial, "logcat", "-G", "32M")
    rows = []
    for turn in range(a.turns):
        for name in apps:
            install(a.serial, name)
            for what in a.what.split(","):
                method, kind = what.split(":")
                adb(a.serial, "logcat", "-c")
                extra = [y for x in a.arg for y in ("-e", *x.split("=", 1))]
                said = adb(a.serial, "shell", "am", "instrument", "-w", "-e", "speed", "1", "-e", "project", kind, "-e", "rounds", str(a.rounds), *extra,
                           "-e", "class", f"{APP}.studio.EditorSpeedTest#{method}", TEST, timeout=1200)
                if "OK (1 test)" not in said:
                    print(f"KO {name} {what}: {said[-1500:]}", flush=True)
                for line in adb(a.serial, "logcat", "-d", "-v", "raw", "-s", "SpeedTest:I").splitlines():
                    p = line.split()
                    if len(p) == 4 and re.fullmatch(r"-?[\d.]+", p[3]):
                        rows.append((name, *p))
                        if a.out:  # subito: se il giro si interrompe, quello che c'è vale
                            with open(a.out, "a", encoding="utf-8") as f:
                                f.write("\t".join(rows[-1]) + "\n")
            print(f"giro {turn + 1} {name}: {len(rows)} righe", flush=True)
    table(rows)


def table(rows):
    all_ = collections.defaultdict(lambda: collections.defaultdict(list))
    for name, kind, what, measure, value in rows:
        all_[kind, what, measure][name].append(float(value))
    names = sorted({r[0] for r in rows})
    print("| progetto | misura | " + " | ".join(names) + " |" + (" B/A |" if len(names) == 2 else ""))
    print("|---|---|" + "---|" * (len(names) + (len(names) == 2)))
    for (kind, what, measure), by in all_.items():
        cells, middles = [], []
        for n in names:
            v = by.get(n, [])
            if v:
                m = statistics.median(v)
                middles.append(m)
                cells.append(f"{m:.4g} ±{statistics.median(abs(x - m) for x in v):.3g} (n={len(v)})")
            else:
                cells.append("–")
        ratio = f" {middles[1] / middles[0]:.2f} |" if len(names) == 2 and len(middles) == 2 and middles[0] else " – |" if len(names) == 2 else ""
        print(f"| {kind} | {what} {measure} | " + " | ".join(cells) + " |" + ratio)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    c = p.add_subparsers(dest="command", required=True)
    c.add_parser("samples").add_argument("folder")
    x = c.add_parser("push")
    x.add_argument("serial")
    x.add_argument("folder")
    x = c.add_parser("run")
    x.add_argument("serial")
    x.add_argument("--app", action="append", required=True)
    x.add_argument("--test", required=True)
    x.add_argument("--what", required=True)
    x.add_argument("--turns", type=int, default=3)
    x.add_argument("--rounds", type=int, default=2)
    x.add_argument("--arg", action="append", default=[])
    x.add_argument("--out")
    c.add_parser("table").add_argument("files", nargs="+")
    a = p.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")
    if a.command == "samples":
        samples(a.folder)
    elif a.command == "push":
        push(a.serial, a.folder)
    elif a.command == "run":
        run(a)
    else:
        table([tuple(l.rstrip("\n").split("\t")) for f in a.files for l in open(f, encoding="utf-8")])
