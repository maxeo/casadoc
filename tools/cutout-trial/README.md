# Cutout and face trial

The entrance trial of “Scontorna con un tocco” (0.4.14, block 10). It is **not** the feature, and nothing here ends up in the published app:
`trial.gradle` is a Gradle init script, named by hand, that adds one screen and the libraries under trial to the real release build (R8, the
app's manifest, its own application id `net.maxeo.casadoc.cutout`).

```bash
./gradlew -I tools/cutout-trial/trial.gradle -Pparts=litert,faces,subject -Pemulator assembleRelease
adb -s <serial> install -r build/outputs/apk/release/casadoc-release.apk
python tools/cutout-trial/run.py --serial <serial> --photos <folder> --models <folder> --out <folder> magic u2netp yunet blaze mlfaces
python tools/cutout-trial/sheet.py --photos <folder> --results <folder> --out sheet.png magic u2netp
python tools/cutout-trial/faces.py --photos <folder> --results <folder> --truth faces.json --out faces.png yunet blaze mlfaces
```

Any folder of photos works. Next to them, `taps.json` (optional) says where to touch and the one brush stroke that corrects the result; its
format is in `run.py`. Photos, models and results stay out of the repository.

| Name | What it is | Files in the models folder |
|---|---|---|
| `magic` | MagicTouch v2, segments what is touched | `magic_enc.tflite`, `magic_dec.tflite` (from `interactive_segmentation.task`, a zip) |
| `sam` | SAM 2.1 Hiera Tiny, segments what is touched | `sam_enc.tflite`, `sam_dec.tflite`, `prompt_encode_const.bin` |
| `u2netp`, `u2net`, `isnet`, `birefnet` | one mask for everything that stands out | `<name>.tflite` |
| `mlsubject` | ML Kit subject segmentation, inside Google Play Services | |
| `yunet`, `blaze` | faces, LiteRT; `-tiles` also looks at the photo in pieces | `yunet.tflite`, `blaze_full.tflite` |
| `mlfaces` | faces, ML Kit with the bundled model | |
| `android` | faces, `android.media.FaceDetector` | |

`-gpu` after a LiteRT name uses the GPU. Weights: build with and without the parts, for arm64 only (no `-Pemulator`), with
`-Pmodels=<folder>` to put the models in the APK. Traffic: `python tools/cutout-trial/traffic.py --serial <emulator> --out <folder> control magic yunet-tiles`, on an emulator with root;
`control` makes one wanted request, and must show up or the other zeros mean nothing (airplane mode!).
