"""Genera file di prova inventati, di più dimensioni, per misurare CasaDoc coi file molto grandi.

Uso: python gen.py <cartella> [nome ...]     senza nomi li fa tutti; con `list` li elenca.
Solo dati inventati. I file grandi si cancellano a fine prove: questo script li rifà uguali (niente caso, tutto dipende dall'indice).
"""
import io
import os
import struct
import sys
import tarfile
import zipfile
import zlib

WORDS = "casa documento bolletta ricevuta contratto garanzia scadenza pagamento fattura numero importo totale cliente indirizzo telefono nota allegato pagina archivio lettera".split()


def sentence(i, n=12):
    return " ".join(WORDS[(i * 7 + k * 3) % len(WORDS)] for k in range(n))


# ---------------------------------------------------------------- testo
def text(path, megabytes, ending="\n"):
    """Righe di circa 80 caratteri; la parola «zafferano» compare solo nell'ultima riga."""
    target = megabytes << 20
    with open(path, "w", encoding="utf-8", newline="") as f:
        i = written = 0
        while written < target:
            line = f"{i:09d} {sentence(i)} è già così{ending}"
            f.write(line)
            written += len(line.encode())
            i += 1
        f.write("ultima riga con zafferano" + ending)


def one_line(path, megabytes):
    """Un solo rigo lunghissimo, senza a capo."""
    with open(path, "w", encoding="utf-8") as f:
        chunk = (sentence(3, 2000) + " ") * 8
        for _ in range((megabytes << 20) // len(chunk)):
            f.write(chunk)
        f.write("zafferano")


def markdown(path, megabytes):
    target = megabytes << 20
    with open(path, "w", encoding="utf-8") as f:
        i = written = 0
        while written < target:
            block = f"## Capitolo {i}\n\n{sentence(i, 60)}.\n\n- {sentence(i + 1, 6)}\n- **{sentence(i + 2, 4)}**\n\n| a | b |\n|---|---|\n| {i} | {i * 2} |\n\n"
            f.write(block)
            written += len(block.encode())
            i += 1
        f.write("Fine con zafferano.\n")


def log(path, megabytes):
    target = megabytes << 20
    levels = ["INFO", "DEBUG", "WARN", "ERROR"]
    with open(path, "w", encoding="utf-8") as f:
        i = written = 0
        while written < target:
            line = f"2026-12-{1 + i % 28:02d} 10:{i // 60 % 60:02d}:{i % 60:02d}.000 {levels[i % 4 if i % 50 == 0 else 0]} servizio.{WORDS[i % 20]} - {sentence(i, 8)}\n"
            f.write(line)
            written += len(line)
            i += 1


# ---------------------------------------------------------------- tabelle
def csv(path, rows, columns=8):
    with open(path, "w", encoding="utf-8", newline="") as f:
        f.write(";".join(["Numero", "Voce", "Importo", "Data"] + [f"Colonna {c}" for c in range(5, columns + 1)]) + "\n")
        for r in range(1, rows + 1):
            f.write(f"{r};{WORDS[r % 20]} {r};{r * 0.25:.2f};2026-{1 + r % 12:02d}-{1 + r % 28:02d}" + "".join(f";{WORDS[(r + c) % 20]}" for c in range(5, columns + 1)) + "\n")
        f.write("0;zafferano;0;2026-01-01\n")


def col(c):
    s = ""
    while c:
        c, r = divmod(c - 1, 26)
        s = chr(65 + r) + s
    return s


def xlsx(path, rows, columns=10, unique_strings=True):
    """Un foglio solo. Due colonne di testi condivisi (tutti diversi se [unique_strings]), le altre numeri."""
    types = ('<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
             '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>'
             '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
             '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
             '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>'
             '<Override PartName="/xl/sharedStrings.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/></Types>')
    rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as z:
        z.writestr("[Content_Types].xml", types)
        z.writestr("_rels/.rels", f'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="{rel}/officeDocument" Target="xl/workbook.xml"/></Relationships>')
        z.writestr("xl/workbook.xml", f'<workbook xmlns="{main}" xmlns:r="{rel}"><sheets><sheet name="Dati" sheetId="1" r:id="r1"/></sheets></workbook>')
        z.writestr("xl/_rels/workbook.xml.rels", f'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="{rel}/worksheet" Target="worksheets/sheet1.xml"/>'
                   f'<Relationship Id="r2" Type="{rel}/styles" Target="styles.xml"/><Relationship Id="r3" Type="{rel}/sharedStrings" Target="sharedStrings.xml"/></Relationships>')
        z.writestr("xl/styles.xml", f'<styleSheet xmlns="{main}"><fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts><fills count="1"><fill><patternFill patternType="none"/></fill></fills>'
                   '<borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="1"><xf/></cellXfs></styleSheet>')
        strings = rows * 2 if unique_strings else 20
        with z.open("xl/sharedStrings.xml", "w", force_zip64=True) as f:
            f.write(f'<sst xmlns="{main}" count="{rows * 2}" uniqueCount="{strings}">'.encode())
            for i in range(strings):
                f.write(f"<si><t>{WORDS[i % 20]} {i}</t></si>".encode() if unique_strings else f"<si><t>{WORDS[i]}</t></si>".encode())
            f.write(b"</sst>")
        with z.open("xl/worksheets/sheet1.xml", "w", force_zip64=True) as f:
            f.write(f'<worksheet xmlns="{main}"><dimension ref="A1:{col(columns)}{rows}"/><sheetData>'.encode())
            for r in range(1, rows + 1):
                cells = [f'<c r="A{r}" t="s"><v>{(r * 2 - 2) % strings}</v></c>', f'<c r="B{r}" t="s"><v>{(r * 2 - 1) % strings}</v></c>']
                cells += [f'<c r="{col(c)}{r}"><v>{r * c * 0.5}</v></c>' for c in range(3, columns + 1)]
                f.write(f'<row r="{r}">{"".join(cells)}</row>'.encode())
            f.write(b"</sheetData></worksheet>")


def docx(path, paragraphs):
    w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as z:
        z.writestr("[Content_Types].xml", '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                   '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>'
                   '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
        z.writestr("_rels/.rels", '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" '
                   'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
        with z.open("word/document.xml", "w", force_zip64=True) as f:
            f.write(f'<w:document xmlns:w="{w}"><w:body>'.encode())
            for i in range(paragraphs):
                f.write(f"<w:p><w:r><w:t>{i} {sentence(i, 40)}.</w:t></w:r></w:p>".encode())
            f.write(b"<w:p><w:r><w:t>zafferano</w:t></w:r></w:p></w:body></w:document>")


# ---------------------------------------------------------------- dati
def json_file(path, megabytes, pretty=True):
    target = megabytes << 20
    with open(path, "w", encoding="utf-8") as f:
        f.write("[\n" if pretty else "[")
        i = written = 0
        while written < target:
            if pretty:
                item = f'  {{\n    "id": {i},\n    "nome": "{WORDS[i % 20]} {i}",\n    "attivo": {"true" if i % 2 else "false"},\n    "voci": [{i}, {i + 1}, {i + 2}],\n    "nota": "{sentence(i, 10)}"\n  }},\n'
            else:
                item = f'{{"id":{i},"nome":"{WORDS[i % 20]} {i}","attivo":{"true" if i % 2 else "false"},"voci":[{i},{i + 1},{i + 2}],"nota":"{sentence(i, 10)}"}},'
            f.write(item)
            written += len(item)
            i += 1
        f.write('{"id": -1, "nome": "zafferano"}]' if not pretty else '  {"id": -1, "nome": "zafferano"}\n]\n')


def xml_file(path, megabytes):
    target = megabytes << 20
    with open(path, "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="UTF-8"?>\n<elenco>\n')
        i = written = 0
        while written < target:
            item = f'  <voce id="{i}" tipo="{WORDS[i % 20]}">\n    <nome>{WORDS[(i + 3) % 20]} {i}</nome>\n    <nota>{sentence(i, 10)}</nota>\n  </voce>\n'
            f.write(item)
            written += len(item)
            i += 1
        f.write("  <voce id=\"-1\"><nome>zafferano</nome></voce>\n</elenco>\n")


# ---------------------------------------------------------------- pdf
def pdf(path, pages, lines=45, image=None):
    """Pagine A4 di testo vero (Helvetica), albero delle pagine a gruppi di 50 come fanno i programmi. «zafferano» solo nell'ultima.
    Con [image] (byte di un JPEG, larghezza, altezza) ogni pagina è una scansione: la stessa immagine ripetuta come oggetto a sé."""
    offsets = {}
    with open(path, "wb") as f:
        def obj(n, body, stream=None):
            offsets[n] = f.tell()
            f.write(b"%d 0 obj\n" % n)
            if stream is None:
                f.write(body + b"\nendobj\n")
            else:
                f.write(body[:-2] + b" /Length %d >>\nstream\n" % len(stream) + stream + b"\nendstream\nendobj\n")

        f.write(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
        groups = (pages + 49) // 50
        per = 3 if image else 2
        first_page = 4 + groups          # 1 catalogo, 2 radice, 3 font, 4.. gruppi, poi le pagine
        obj(1, b"<< /Type /Catalog /Pages 2 0 R >>")
        obj(2, b"<< /Type /Pages /Count %d /Kids [%s] >>" % (pages, b" ".join(b"%d 0 R" % (4 + g) for g in range(groups))))
        obj(3, b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        for g in range(groups):
            kids = range(g * 50, min(pages, g * 50 + 50))
            obj(4 + g, b"<< /Type /Pages /Parent 2 0 R /Count %d /Kids [%s] >>" % (len(kids), b" ".join(b"%d 0 R" % (first_page + p * per) for p in kids)))
        for p in range(pages):
            n = first_page + p * per
            rows = [f"BT /F1 11 Tf 50 800 Td 15 TL (Pagina {p + 1} di {pages}) Tj T*"]
            if image:
                rows = ["q 595 0 0 842 0 0 cm /Im Do Q", "BT 3 Tr /F1 11 Tf 50 800 Td 15 TL"]
            for l in range(lines):
                rows.append(f"({p + 1}.{l + 1} {sentence(p * 131 + l, 11)}) Tj T*")
            if p == pages - 1:
                rows.append("(qui si parla di zafferano) Tj T*")
            rows.append("ET")
            content = zlib.compress("\n".join(rows).encode("latin-1"), 1)
            extra = b" /XObject << /Im %d 0 R >>" % (n + 2) if image else b""
            obj(n, b"<< /Type /Page /Parent %d 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >>%s >> /Contents %d 0 R >>" % (4 + p // 50, extra, n + 1))
            obj(n + 1, b"<< /Filter /FlateDecode >>", content)
            if image:
                data, width, height = image
                obj(n + 2, b"<< /Type /XObject /Subtype /Image /Width %d /Height %d /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode >>" % (width, height), data)
        count = first_page + pages * per
        start = f.tell()
        f.write(b"xref\n0 %d\n0000000000 65535 f \n" % count)
        for n in range(1, count):
            f.write(b"%010d 00000 n \n" % offsets[n])
        f.write(b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (count, start))


def scan_pdf(path, pages):
    from PIL import Image, ImageDraw
    img = Image.new("RGB", (2480, 3508), (250, 248, 240))
    d = ImageDraw.Draw(img)
    for y in range(200, 3300, 60):                       # righe grigie al posto del testo: pesa come una scansione
        for x in range(200, 2280, 37):
            d.rectangle([x, y, x + 20 + (x * y) % 13, y + 22], fill=(40 + (x + y) % 60,) * 3)
    out = io.BytesIO()
    img.save(out, "JPEG", quality=80)
    pdf(path, pages, lines=20, image=(out.getvalue(), 2480, 3508))


# ---------------------------------------------------------------- archivi
def zip_many(path, entries):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:
        for i in range(entries):
            z.writestr(f"cartella{i // 1000:04d}/sotto{i % 1000 // 100}/file{i:07d}.txt", f"file {i}\n")
        z.writestr("zafferano.txt", "ultimo\n")


def zip_big_entries(path, megabytes):
    """Poche voci grosse: un testo di [megabytes] MB compresso e uno non compresso."""
    chunk = (sentence(5, 3000) + "\n").encode()
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as z:
        for name, kind in (("grande-compresso.txt", zipfile.ZIP_DEFLATED), ("grande-intero.txt", zipfile.ZIP_STORED)):
            with z.open(zipfile.ZipInfo(name), "w", force_zip64=True) as f:
                f._compress_type = kind
                for _ in range((megabytes << 20) // len(chunk)):
                    f.write(chunk)


def tar_many(path, entries):
    with tarfile.open(path, "w:gz", compresslevel=1) as t:
        for i in range(entries):
            data = f"file {i}\n".encode()
            info = tarfile.TarInfo(f"cartella{i // 1000:04d}/file{i:07d}.txt")
            info.size = len(data)
            t.addfile(info, io.BytesIO(data))


# ---------------------------------------------------------------- immagini
def png(path, width, height):
    """Bande di colore: file piccolo, immagine enorme. Scritto a righe, senza tenerla in memoria."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff)
    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)))
        c = zlib.compressobj(1)
        buf = bytearray()
        for y in range(height):
            band = (y // 256) % 3
            px = bytes([200 if band == 0 else 40, 200 if band == 1 else 40, 200 if band == 2 else 40])
            buf += c.compress(b"\x00" + px * width)
            if len(buf) > 1 << 20:
                f.write(chunk(b"IDAT", bytes(buf)))
                buf.clear()
        buf += c.flush()
        f.write(chunk(b"IDAT", bytes(buf)) + chunk(b"IEND", b""))


def jpeg(path, width, height):
    """Una foto finta con dettagli: una tessera ripetuta, così il file pesa come una foto vera."""
    from PIL import Image, ImageDraw
    Image.MAX_IMAGE_PIXELS = None
    tile = Image.new("RGB", (1000, 1000))
    d = ImageDraw.Draw(tile)
    for i in range(0, 1000, 20):
        for j in range(0, 1000, 20):
            d.rectangle([i, j, i + 19, j + 19], fill=((i * 7 + j) % 256, (i + j * 5) % 256, (i * j) % 256))
    for k in range(0, 1000, 50):
        d.line([0, k, 999, 999 - k], fill=(255, 255, 255), width=2)
    img = Image.new("RGB", (width, height))
    for x in range(0, width, 1000):
        for y in range(0, height, 1000):
            img.paste(tile, (x, y))
    img.save(path, "JPEG", quality=88)


def wav(path, minutes):
    """Silenzio a 44,1 kHz stereo: serve solo per il peso (circa 10 MB al minuto)."""
    frames = 44100 * 60 * minutes
    with open(path, "wb") as f:
        size = frames * 4
        f.write(b"RIFF" + struct.pack("<I", 36 + size) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 2, 44100, 176400, 4, 16) + b"data" + struct.pack("<I", size))
        zero = bytes(1 << 20)
        for _ in range(size >> 20):
            f.write(zero)
        f.write(bytes(size & ((1 << 20) - 1)))


def tiff(path, width, height):
    """Per i decodificatori propri dell'app (TIFF, PSD…): compresso LZW, con la stessa tessera delle foto."""
    from PIL import Image, ImageDraw
    Image.MAX_IMAGE_PIXELS = None
    tile = Image.new("RGB", (1000, 1000))
    d = ImageDraw.Draw(tile)
    for i in range(0, 1000, 20):
        for j in range(0, 1000, 20):
            d.rectangle([i, j, i + 19, j + 19], fill=((i * 7 + j) % 256, (i + j * 5) % 256, (i * j) % 256))
    img = Image.new("RGB", (width, height))
    for x in range(0, width, 1000):
        for y in range(0, height, 1000):
            img.paste(tile, (x, y))
    img.save(path, compression="tiff_lzw")


def video(path, minutes):
    """Un video di prova muto a 720p, circa 22 MB al minuto: serve ffmpeg."""
    import subprocess
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=30", "-t", str(minutes * 60), "-c:v", "libx264", "-preset", "ultrafast",
                    "-threads", "4", "-b:v", "3M", "-maxrate", "3M", "-bufsize", "6M", "-pix_fmt", "yuv420p", "-an", path], check=True)


FILES = {
    "testo-5.txt": lambda p: text(p, 5), "testo-50.txt": lambda p: text(p, 50), "testo-500.txt": lambda p: text(p, 500),
    "riga-unica-50.txt": lambda p: one_line(p, 50),
    "codice-50.py": lambda p: text(p, 50),
    "appunti-5.md": lambda p: markdown(p, 5), "appunti-50.md": lambda p: markdown(p, 50),
    "registro-50.log": lambda p: log(p, 50), "registro-500.log": lambda p: log(p, 500),
    "tabella-100k.csv": lambda p: csv(p, 100_000), "tabella-500k.csv": lambda p: csv(p, 500_000), "tabella-3M.csv": lambda p: csv(p, 3_000_000),
    "tabella-larga.csv": lambda p: csv(p, 20_000, 300),
    "foglio-100k.xlsx": lambda p: xlsx(p, 100_000), "foglio-250k.xlsx": lambda p: xlsx(p, 250_000), "foglio-1M.xlsx": lambda p: xlsx(p, 1_000_000),
    "foglio-250k-pochi-testi.xlsx": lambda p: xlsx(p, 250_000, unique_strings=False),
    "documento-100k.docx": lambda p: docx(p, 100_000), "documento-400k.docx": lambda p: docx(p, 400_000),
    "dati-5.json": lambda p: json_file(p, 5), "dati-50.json": lambda p: json_file(p, 50), "dati-200.json": lambda p: json_file(p, 200),
    "dati-compatti-50.json": lambda p: json_file(p, 50, False),
    "dati-5.xml": lambda p: xml_file(p, 5), "dati-50.xml": lambda p: xml_file(p, 50),
    "pagine-1000.pdf": lambda p: pdf(p, 1000), "pagine-5000.pdf": lambda p: pdf(p, 5000), "pagine-20000.pdf": lambda p: pdf(p, 20000),
    "scansione-300.pdf": lambda p: scan_pdf(p, 300),
    "voci-10k.zip": lambda p: zip_many(p, 10_000), "voci-60k.zip": lambda p: zip_many(p, 60_000), "voci-300k.zip": lambda p: zip_many(p, 300_000),
    "voci-grosse.zip": lambda p: zip_big_entries(p, 300),
    "voci-100k.tar.gz": lambda p: tar_many(p, 100_000),
    "foto-48mp.jpg": lambda p: jpeg(p, 8000, 6000), "foto-108mp.jpg": lambda p: jpeg(p, 12000, 9000), "foto-200mp.jpg": lambda p: jpeg(p, 16320, 12240),
    "bande-100mp.png": lambda p: png(p, 10000, 10000), "bande-400mp.png": lambda p: png(p, 20000, 20000),
    "silenzio-60min.wav": lambda p: wav(p, 60),
    "disegno-60mp.tif": lambda p: tiff(p, 9000, 6700),
    "video-25min.mp4": lambda p: video(p, 25),
}

if __name__ == "__main__":
    if len(sys.argv) < 2 or sys.argv[1] == "list":
        print("\n".join(FILES))
        sys.exit(0)
    folder = sys.argv[1]
    os.makedirs(folder, exist_ok=True)
    for name in sys.argv[2:] or FILES:
        target = os.path.join(folder, name)
        if not os.path.exists(target):
            FILES[name](target)
        print(f"{name}\t{os.path.getsize(target) / 1e6:.1f} MB", flush=True)
