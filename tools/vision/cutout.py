"""Packs the model that cuts out a subject, which the app downloads the first time it is asked to (GitHub release `cutout-N`).

  python tools/vision/cutout.py interactive_segmentation.task LICENSE out-folder

The model is MagicTouch v2, published by Google under the Apache License 2.0:
https://huggingface.co/litert-community/MediaPipe-InteractiveSegmenter-MagicTouch
Its two parts are not modified. LICENSE is the text of that license. The same input always gives the same bytes; put the address, size and
SHA-256 it prints in `vision/CutoutModel.kt`. Published files are never replaced: a new model goes under a new tag."""
import hashlib
import io
import pathlib
import sys
import zipfile

PUBLISHED = "38431bc66b883404e8397f74c3579404315b9b52b04a46c6346fe906a7309b03"
PARTS = {"encoder.tflite": "interactive_segmentation_encoder.int8.tflite", "decoder.tflite": "interactive_segmentation_decoder.int8.tflite"}
SOURCE = """MagicTouch v2 (MediaPipe Interactive Segmenter), by Google LLC.
Licensed under the Apache License, Version 2.0: see LICENSE.txt.
Source: https://huggingface.co/litert-community/MediaPipe-InteractiveSegmenter-MagicTouch
File: interactive_segmentation.task, SHA-256 """ + PUBLISHED + """
The two models were taken out of that file and renamed, not modified:
"""

source, license_file, out = map(pathlib.Path, sys.argv[1:])
data = source.read_bytes()
if hashlib.sha256(data).hexdigest() != PUBLISHED:
    sys.exit("not the published model")
bundle = zipfile.ZipFile(io.BytesIO(data))
files = {name: bundle.read(part) for name, part in PARTS.items()}
notes = SOURCE + "".join(f"  {name}: {part}, SHA-256 {hashlib.sha256(files[name]).hexdigest()}\n" for name, part in PARTS.items())
files["LICENSE.txt"] = license_file.read_bytes().replace(b"\r\n", b"\n")
files["SOURCE.txt"] = notes.encode()
target = out / "magictouch-2.zip"
with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for name, content in files.items():
        info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
        info.compress_type, info.create_system, info.external_attr = zipfile.ZIP_DEFLATED, 3, 0o644 << 16
        z.writestr(info, content, compresslevel=9)
packed = target.read_bytes()
print(target.name, len(packed), hashlib.sha256(packed).hexdigest())
for name, content in files.items():
    print(" ", name, len(content), hashlib.sha256(content).hexdigest())
