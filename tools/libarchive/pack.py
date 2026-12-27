"""The AAR of the original with other native libraries: pack.py original.aar output.aar abi=library.so…"""
import sys
import zipfile

original, output, *libraries = sys.argv[1:]
new = dict(x.split("=", 1) for x in libraries)
with zipfile.ZipFile(original) as source, zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as out:
    for item in source.infolist():
        if item.is_dir():
            continue
        data = source.read(item)
        if item.filename.startswith("jni/"):
            with open(new.pop(item.filename.split("/")[1]), "rb") as f:
                data = f.read()
        # always the same date, so the same input gives the same file
        entry = zipfile.ZipInfo(item.filename, (1980, 2, 1, 0, 0, 0))
        entry.compress_type = zipfile.ZIP_DEFLATED
        entry.create_system = 3
        entry.external_attr = 0o644 << 16
        out.writestr(entry, data)
if new:
    sys.exit(f"not in the original: {', '.join(new)}")
