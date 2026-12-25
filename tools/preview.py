# Lo lancia PreviewTest: apre ogni file nella pagina del visore, grande come un telefono, e ne salva le immagini.
# Serve Python con playwright (variabile PREVIEW_PYTHON) ed Edge. Con PREVIEW_DARK=1 lascia anche screen-dark.png e full-dark.png, col tema scuro.
import json
import os
import sys
import time

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(encoding="utf-8")
port, out, names = sys.argv[1], sys.argv[2], sys.argv[3:]
HOST = "window.got={};window.host={opened(x){got.opened=x},hits(a,b){got.hits=[a,b]},tap(){},attachment(i){got.attachment=i},drawn(){got.drawn=1}}"

# Sul PC una risposta grande ogni tanto arriva tagliata (ERR_CONTENT_LENGTH_MISMATCH): si richiede, e resta scritto fra i messaggi.
# Nell'app non succede: lì la WebView riceve i dati senza passare dalla rete.
RETRY = """const plain = fetch; window.fetch = async (...a) => {
  for (let left = 3; ; left--) try {
    const r = await plain(...a);
    return new Response(await r.arrayBuffer(), {status: r.status, headers: r.headers});
  } catch (e) { if (!left) throw e; }
}"""

def wait(page, what, seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        if page.evaluate(what):
            return True
        time.sleep(0.05)
    return False


def whole(page, path):
    # una pagina lunghissima (un log) farebbe cadere il browser: se ne prende l'inizio
    height = min(page.evaluate("document.documentElement.scrollHeight"), 12000)
    page.screenshot(path=path, full_page=True, clip={"x": 0, "y": 0, "width": page.evaluate("innerWidth"), "height": height})


with sync_playwright() as p:
    browser = p.chromium.launch(channel="msedge")
    for i, name in enumerate(names):
        folder = os.path.join(out, name)
        os.makedirs(folder, exist_ok=True)
        context = browser.new_context(viewport={"width": 412, "height": 800}, device_scale_factor=2, is_mobile=True, has_touch=True)
        page = context.new_page()
        problems, times = [], []
        page.on("console", lambda m: times.append(m.text) if m.text.startswith("lettura") else problems.append(m.text[:300]) if m.type in ("error", "warning") else None)
        page.on("pageerror", lambda e: problems.append(str(e)[:300]))
        page.on("requestfailed", lambda r: print("richiesta fallita:", r.url, r.failure, flush=True))
        page.add_init_script(HOST)
        page.add_init_script(RETRY)
        page.goto(f"http://127.0.0.1:{port}/{i}/index.html")
        if not wait(page, "!!got.opened"):
            print(name, "TEMPO SCADUTO", problems)
            continue
        info = json.loads(page.evaluate("got.opened"))
        with open(os.path.join(folder, "info.json"), "w", encoding="utf-8") as f:
            json.dump(info, f, ensure_ascii=False, indent=1)
        page.screenshot(path=os.path.join(folder, "screen.png"))
        layout = info.get("layout")
        if layout == "sheet":
            for n in range(len(info["parts"])):
                page.evaluate(f"viewer.sheet({n})")
                time.sleep(0.2)
                page.screenshot(path=os.path.join(folder, f"sheet-{n}.png"))
        elif layout and layout != "canvas":
            page.evaluate("viewer.drawAll()")
            wait(page, "!!got.drawn")
            time.sleep(0.3)
            whole(page, os.path.join(folder, "full.png"))
            if os.environ.get("PREVIEW_DARK"):
                page.emulate_media(color_scheme="dark")
                whole(page, os.path.join(folder, "full-dark.png"))
                page.evaluate("scrollTo(0, 0)")
                page.screenshot(path=os.path.join(folder, "screen-dark.png"))
                page.emulate_media(color_scheme="light")
            if layout == "paper":
                page.evaluate("viewer.fluid(true)")
                time.sleep(0.3)
                whole(page, os.path.join(folder, "fluid.png"))
        with open(os.path.join(folder, "page.html"), "w", encoding="utf-8") as f:
            f.write(page.evaluate("document.getElementById('root').innerHTML"))
        print(name, info.get("error") or layout, f"{len(info.get('parts', []))} parti", *times, *info.get("warnings", []), *problems, sep=" | ")
        context.close()
    browser.close()
