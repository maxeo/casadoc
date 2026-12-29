# Large test files

`gen.py` writes invented files of many sizes and types, always the same, to measure CasaDoc with very big documents. It needs Python 3;
photos, scans and TIFF also need Pillow, the video needs ffmpeg. All together they take several GB: ask only for the ones you need, keep them
in an ignored folder such as `build/`, and delete them afterwards.

```bash
python tools/large-files/gen.py list
python tools/large-files/gen.py build/large-files testo-50.txt pagine-1000.pdf
adb push build/large-files/testo-50.txt /sdcard/Download/   # then open it from the app
```
