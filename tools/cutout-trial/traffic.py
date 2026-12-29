"""Che cosa parte dalla rete mentre un motore lavora, diviso fra l'app e i servizi di Google (README.md). Solo emulatore con adb root.

  python traffic.py --serial emulator-5694 --out CARTELLA control mlfaces magic ...

Per ogni motore: contatori del firewall azzerati, app chiusa, motore lanciato, poi --wait secondi di attesa (i registri partono in ritardo).
Le destinazioni sono i nomi scritti nell'apertura delle connessioni cifrate; il contenuto resta cifrato, e non si legge."""
import argparse
import collections
import json
import pathlib
import re
import struct
import subprocess
import time

PACKAGE = "net.maxeo.casadoc.cutout"
a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
a.add_argument("engines", nargs="+", help="un motore, control (una richiesta voluta) o niente (solo l'attesa)")
a.add_argument("--serial", required=True)
a.add_argument("--out", type=pathlib.Path, required=True)
a.add_argument("--wait", type=int, default=45)
a.add_argument("--limit", type=int, default=120, help="secondi al massimo per motore")
a.add_argument("--offline", action="store_true", help="rete staccata: si contano i tentativi")
a.add_argument("--only")
a = a.parse_args()
assert a.serial.startswith("emulator-"), "solo su un emulatore"


def sh(command):
    return subprocess.run(["adb", "-s", a.serial, "shell", command], capture_output=True, text=True, encoding="utf-8", errors="replace").stdout


def packets(path):
    """Le (destinazione, porta, dati) dei pacchetti di una cattura NFLOG: attributi in fila, il 9 e' il pacchetto IP."""
    b = path.read_bytes() if path.exists() else b""
    at = 24
    while at + 16 <= len(b):
        size = struct.unpack_from("<I", b, at + 8)[0]
        record, at = b[at + 16:at + 16 + size], at + 16 + size
        i, p = 4, b""
        while i + 4 <= len(record):
            n, kind = struct.unpack_from("<HH", record, i)
            if kind & 0x7fff == 9:
                p = record[i + 4:i + n]
            i += max(4, n + 3 & ~3)
        if len(p) < 28:
            continue
        if p[0] >> 4 == 4:
            head, proto, dst = (p[0] & 15) * 4, p[9], ".".join(map(str, p[16:20]))
        else:
            head, proto, dst = 40, p[6], p[24:40].hex(":", 2)
        if proto not in (6, 17) or len(p) < head + 8:
            continue
        port = struct.unpack_from(">H", p, head + 2)[0]
        yield dst, port, p[head + ((p[head + 12] >> 4) * 4 if proto == 6 and len(p) > head + 12 else 8):]


def server(data):
    """Il nome del server in un ClientHello, se c'e'."""
    if data[:1] != b"\x16":
        return None
    m = re.search(rb"\x00\x00(..)(..)\x00(..)([a-zA-Z0-9.-]{4,253})", data, re.S)
    if not m:
        return None
    n = int.from_bytes(m[3], "big")
    return m[4][:n].decode() if len(m[4]) >= n else None


users = {"app": sh(f"stat -c %u /data/data/{PACKAGE}").strip(), "servizi Google": sh("stat -c %u /data/data/com.google.android.gms").strip()}
for tool in ("iptables", "ip6tables"):
    sh(f"{tool} -N TRIAL; {tool} -F TRIAL; {tool} -D OUTPUT -j TRIAL; {tool} -I OUTPUT 1 -j TRIAL")
    for n, u in enumerate(users.values()):
        sh(f"{tool} -A TRIAL -m owner --uid-owner {u} -j NFLOG --nflog-group {40 + n}; {tool} -A TRIAL -m owner --uid-owner {u} -j RETURN")
rows = []
if a.offline:
    sh("cmd connectivity airplane-mode enable")
    time.sleep(4)
try:
    for engine in a.engines:
        sh(f"am force-stop {PACKAGE}; logcat -c; iptables -Z TRIAL; ip6tables -Z TRIAL")
        for n in range(len(users)):
            sh(f"rm -f /data/local/tmp/trial{n}.pcap; nohup tcpdump -i nflog:{40 + n} -U -w /data/local/tmp/trial{n}.pcap >/dev/null 2>&1 &")
        began = time.time()
        if engine != "niente":
            sh(f"am start -n {PACKAGE}/net.maxeo.casadoc.trial.TrialActivity --es engine {engine}" + (f" --es only {a.only}" if a.only else ""))
        outcome = "niente" if engine == "niente" else None
        while not outcome and time.time() - began < a.limit:
            time.sleep(1)
            m = re.search(r"(FATTO|ERRORE) .*", sh("logcat -d -s CutoutTrial:*"))
            outcome = m and m[0]
        time.sleep(a.wait)
        row = {"engine": engine, "outcome": outcome or "tempo scaduto", "offline": a.offline, "seconds": round(time.time() - began)}
        sh("pkill -INT tcpdump; sleep 1")
        a.out.mkdir(parents=True, exist_ok=True)
        for n, (who, uid) in enumerate(users.items()):
            sent = 0
            for tool in ("iptables", "ip6tables"):
                for line in sh(f"{tool} -L TRIAL -v -n -x").splitlines():
                    if "RETURN" in line and re.search(rf"owner UID match {uid}\b", line):
                        sent += int(line.split()[1])
            mine = a.out / f"{engine}{'-senza-rete' if a.offline else ''}-{n}.pcap"
            subprocess.run(["adb", "-s", a.serial, "pull", f"/data/local/tmp/trial{n}.pcap", str(mine)], capture_output=True)
            names, sizes = {}, collections.Counter()
            for dst, port, data in packets(mine):
                if found := server(data):
                    names[dst] = found
                sizes[dst, port] += len(data)
            to = collections.Counter()
            for (dst, port), size in sizes.items():
                to[f"{names.get(dst, dst)}:{port}"] += size
            row[who] = {"byte usciti": sent, "verso": dict(to.most_common())}
        rows.append(row)
        print(json.dumps(row, ensure_ascii=False), flush=True)
finally:
    if a.offline:
        sh("cmd connectivity airplane-mode disable")
    for tool in ("iptables", "ip6tables"):
        sh(f"{tool} -D OUTPUT -j TRIAL; {tool} -F TRIAL; {tool} -X TRIAL")
with open(a.out / "traffico.jsonl", "a", encoding="utf-8") as f:
    f.writelines(json.dumps(r, ensure_ascii=False) + "\n" for r in rows)
