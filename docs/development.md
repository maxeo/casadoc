# Developing CasaDoc

Comments, test names and commit messages are in Italian; identifiers and new files are in English. Text shown by the app always lives in
the resources, in every language.

## Build

You need JDK 17 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

```bash
./gradlew testDebugUnitTest   # unit tests, on the computer; those that talk to tools/casadoc.mjs need Node 22, or are skipped
./gradlew assembleDebug       # build/outputs/apk/debug/
./gradlew assembleRelease     # build/outputs/apk/release/, unsigned without a key
```

The text editor is a web page that is already built and tracked in `src/main/assets/editor`. Rebuild it only after changing `web/`:

```bash
cd web
npm ci
npm run check && npm run build && npm test   # the tests use the installed Chrome
```

The pages that edit photos, videos and sounds in a browser are plain modules in `src/main/assets/web-access/edit`, with nothing to build. Their tests use the
installed Chrome and a made-up phone (`web/pages/phone.mjs`) that reads commands, limits and texts from the Kotlin sources, and fail if a command
has no place in the page:

```bash
cd web && npm run pages
```

To look at a viewer without a phone, open files in the real page with
`./gradlew testDebugUnitTest --tests '*PreviewTest' "-Ppreview=/path/a.docx;/path/b.docx"`: screenshots go to `build/preview/`. It needs Python
with Playwright (`PREVIEW_PYTHON`) and Edge.

To measure the code reader on a folder of pictures (JPEG and PNG, subfolders included; table in `build/codes-folder.md`):

```bash
./gradlew testDebugUnitTest --tests '*CodeFolderTest' -Pcodes=/path/pictures
```

Documents that are hard to open (very long, broken, full of unusual features) are written on the spot by `src/cases/`, shared by the tests on
the computer and on a device; nothing big is tracked. The usual unit tests open the broken ones. To measure them all, each in its own JVM with
256 MB, together with any other file found in the folder (table in `build/measure.md`):

```bash
powershell -File tools/hard-cases/office.ps1 /path/cases   # optional: more files, written by the installed Word, Excel and PowerPoint
./gradlew testDebugUnitTest --tests '*HardCasesTest' -Pmeasure=/path/cases            # -Ponly=xlsx,ods for some of them
```

Very big files (20,000 pages, 60 MB of text, a million rows…) are in `HardCases.large`: the computer skips them, a device opens them only
with `-e large 1` added to the command below. They are written and deleted one at a time in the app's cache, and take a few minutes more.
Of the very long PDFs only a group of pages is read as text, as in the viewer, and a case marked `outOfMemory` may run out of memory without failing the test.
`python tools/large-files/gen.py <folder> [names]` writes more sizes and types to measure by hand ([how](../tools/large-files/README.md));
generated files are never tracked.

On a device, `HardCasesDeviceTest` opens the same documents, PDFs included, and writes time and memory to the log (`HardCases`) and to
`results.md` in the app's `files/hard-cases` folder on the shared storage; files put in `hard-cases/more` are opened too:

```bash
./gradlew assembleDebug assembleDebugAndroidTest   # then install both APKs
adb shell am instrument -w -e class net.maxeo.casadoc.cases.HardCasesDeviceTest \
  net.maxeo.casadoc.test/androidx.test.runner.AndroidJUnitRunner   # -e only xlsx,pdf for some of them
```

The remote folders (`cloud/`) are tested against real servers in Docker containers; without them those tests are skipped:

```bash
bash tools/cloud-servers/servers.sh up     # MinIO, Garage, Nextcloud, Apache, OpenSSH, Samba, on 127.0.0.1 only
./gradlew testDebugUnitTest --tests 'net.maxeo.casadoc.cloud.*'
```

R8 and Android differ from the computer, so after updating those libraries also run the probe: a release build with one more screen, on an
emulator (which sees the computer as 10.0.2.2). It writes `OK` or `KO` for each service to the log.

```bash
./gradlew -I tools/cloud-servers/probe/probe.gradle assembleRelease
adb install -r build/outputs/apk/release/casadoc-release.apk
adb shell am start -n net.maxeo.casadoc.probe/net.maxeo.casadoc.cloud.CloudProbe \
  --es ed25519 "$(base64 -w0 build/cloud-servers/ed25519-phrase)" --es rsa "$(base64 -w0 build/cloud-servers/rsa-phrase)"
adb logcat -s CloudProbe
bash tools/cloud-servers/servers.sh down
```

libarchive, which reads most archives, is an AAR in `libs/`: libarchive-android with a newer libarchive inside. Versions and checksums are in
`tools/libarchive/versions.txt`; after changing them, rebuild it (it needs the NDK, CMake and Ninja) and run `NativeArchiveTest` on an emulator:

```bash
ANDROID_NDK=/path/android-ndk-r30 bash tools/libarchive/build.sh /path/work
```

## Tests on different devices

The instrumented tests (`src/androidTest`) run on emulators, on your computer: GitHub only builds the app and runs the unit tests.
`tools/device-tests/run.py` runs them on a matrix of devices and conditions. It needs Python 3.9 or later, `adb` and one or two emulators
already running, given by port:

```bash
./gradlew assembleDebug assembleDebugAndroidTest
emulator -avd <name> -read-only -no-snapshot -no-window -no-audio -port 5554 -memory 3072
python tools/device-tests/run.py 5554               # everything
python tools/device-tests/run.py 5554 5556          # the same, shared between two emulators
python tools/device-tests/run.py 5554 --only small-320,tablet --tests Smoke
python tools/device-tests/run.py --list             # the matrix
```

It installs CasaDoc, clears it before each configuration and uninstalls it at the end, so it refuses anything that is not an emulator, and an
emulator that already has CasaDoc unless you add `--replace`. Size, density, rotation, font, theme and animations go back to what they were,
also after Ctrl+C; if the script is killed, the next run on that emulator restores them from `build/device-tests/before-<port>.json`.

**Reading the result.** The summary is printed and saved, with the raw output, in `build/device-tests/<date>/` (`summary.md`,
`results.json`, and per configuration `instrument.txt`; after a failure also `logcat.txt` and `shots/`). It is in Italian:

| Word | Meaning |
|---|---|
| passata, saltata | passed; skipped, with the reason below the table (a missing sample, no second camera) |
| ballerina | flaky: it failed, then passed on its own. The run still succeeds, but the test needs a look |
| caduta | failed twice |
| processo morto, bloccata, mai partita | the process crashed during the test; no answer for 480 seconds; it never started. All count as failures, and the tests after it run in a new process |
| NON PROVATA | the configuration needs an Android version that none of the given emulators has |

The exit code is 0 only if everything that could run passed. `--alone` runs each test in its own process and in random order: use it after
writing a test, to check that it does not depend on the others.

**What runs where.** The tests of the engines (`engines`, `engines-pages`) do not depend on the shape of the device: they run once, and again on each Android
version. The smoke tests (`smoke/`) open the app and touch it, on every configuration. They find things by the text in the resources, so they
work in every language, and wait for conditions, never for a fixed time. A smoke test extends `SmokeBase`, creates its own files and deletes only
those. `low-memory` also kills the process in the background and checks that the open note comes back, which a test cannot do from inside.

`LeftoversTest` also has a part in two runs, by hand: `-e leftovers die` kills the app while it is drawing layers and printing (the run ends with
“Process crashed”), then `-e leftovers check` looks for copies left in the cache:

```bash
for step in die check; do adb shell am instrument -w -e class net.maxeo.casadoc.files.LeftoversTest#$step -e leftovers $step \
  net.maxeo.casadoc.test/androidx.test.runner.AndroidJUnitRunner; done
```

**Adding a configuration** is a line in `tools/device-tests/matrix.py`: size in pixels, density (dp = pixels × 160 / density), rotation, font,
theme, language, and which tests. Combine conditions instead of adding lines: each one costs a few minutes.

**Adding an Android version.** Android 10, 12, 14 and 16 are already in the matrix, and are reported as not run until an emulator has them.
Install the image, create the device, start it and pass its port; the script picks the configurations that match its version:

```bash
sdkmanager "system-images;android-29;google_apis;x86_64"     # 31, 34, 36 for the others; 1.3 to 1.9 GB each to download
avdmanager create avd -n Pixel_API_29 -k "system-images;android-29;google_apis;x86_64" -d pixel_7
```

For a version not listed, add it to `ANDROID` in `run.py` and a line to the matrix.

## Architecture

One Gradle module, Kotlin and Jetpack Compose. In `src/main/java/net/maxeo/casadoc/`:

| Folder | Contents |
|---|---|
| `format/` | the casadoc format ([specification](casadoc-format.md)), JSON, Markdown, and `FileTypes.kt`, the single list of file types |
| `library/` | documents on disk: import, atomic changes, export, search |
| `backup/` | one-file backup and restore ([format](backup-format.md)); `backup/auto/` the automatic ones |
| `lock/` | fingerprint lock ([ways in](app-lock.md)) |
| `vault/` | encrypted documents: storage, keys, moving in and out ([format](vault-format.md), [ways in](app-lock.md#the-vault)), the list and editing (`VaultDocuments`), files given to other apps (`VaultProvider`). What is on screen: `VaultItems`, `VaultTransfers`, `VaultEditor` and `ui/vault/`. `VaultTraces` removes what the app remembers of a file that moves in: add there any new cache, position or index |
| `files/`, `apps/`, `archive/` | the phone's files, installed apps, archives |
| `edit/` | editing files, without UI: encodings, CSV, safe saving, drafts, templates |
| `edit/office/` | correcting docx and xlsx in place: only the bytes of the touched XML change |
| `content/` | what a reader opens (`Content`): a file, or bytes that are not on disk in clear; how Android and the libraries read it |
| `view/` | the readers: from a file to a page |
| `code/` | QR codes and barcodes without Android: from an image to the codes in it (`CodeReader`; how the image is prepared is in `CodePrep`, where a code may be in `CodeSpots`), what they say and how to write them |
| `cloud/` | remote folders: the `RemoteStore` contract and one folder per service (WebDAV, S3, SFTP, SMB) |
| `web/`, `ui/web/` | “From your computer”: a small HTTP server without Android (`HttpServer`), who gets in (`Access`), the addresses (`WebSite`), what is reached (`Shelf`: documents and phone; `InnerShelf`: what was taken out of an archive), files that arrive in pieces (`Uploads`), files opened in the page (`Openings`), saving texts and tables (`Edits`), the switch and its service (`WebAccess`, `WebService`). The page is in `assets/web-access/`: plain modules, `page.js` starts them. `web/screen/` is the whole app on another phone's screen: a private virtual display with a `Presentation`, sent as JPEG strips (`ScreenFrames`), with touches and keys coming back (`ScreenInput`) |
| `soundedit/`, `ui/soundedit/` | cutting a sound: pieces of files one after the other (`SoundProject`, `SoundEdits`), the samples they make (`SoundMix`, with 5 ms joins), heard as a WAV that is never written (`SoundStream`, for the app and the browser) and saved as a new file (`SoundExport`, `SoundTags`). `SoundMap` is the waveform of a file, with marks to find a sample again in an MP3 or AAC. `SoundDesk` opens, keeps drafts and saves |
| `commands/`, `webedit/` | what can be done in the photo, video and sound editors, as named commands with limits (`PhotoCommands`, `VideoCommands`, `SoundCommands`), and the same editors from the browser: sessions (`PhotoSeat`, `VideoSeat`, `SoundSeat`), who holds a file (`Editors`), addresses (`EditSite`), pictures (`PhotoLens`, `Channel`). A new command must also be declared in `BrowserCommands` and given a place in the page (`assets/web-access/edit`: `shell.js` is shared, `photo.js` is the photo editor, `audio.js` the sound editor; files and texts are listed in `EditAssets` and `EditTexts`) |
| `media/`, `audio/`, `photo/`, `pdf/`, `ocr/` | video, sound and read aloud, image decoders, PDF, text recognition |
| `vision/` | what a picture shows, without UI, found on the phone: `FaceFinder` gives the faces. LiteRT runs the models of `assets/vision/`, on the processor only; `tools/vision/yunet.py` makes the one for faces. `CutoutEngine` finds the thing tapped in a photo, with a model that is not in the app: `CutoutModel` holds its address, size and SHA-256, `tools/vision/cutout.py` packs it |
| `camera/` | Camera2 sessions, recording with MediaRecorder, microphone levels and publishing videos to MediaStore |
| `ui/camera/` | viewfinder, camera controls and lifecycle. A filter is seen live through a shader on the view (`LiveShader`, Android 13 or later) or its nearest color matrix; the file always gets the real one (`develop` in `camera/CaptureFiles.kt`). `FilterSpeedTest` measures it on a phone |
| `hide/` | hiding phone numbers, emails, card numbers, tax codes and faces in a photo, without UI: `PersonalData` finds them in the words read, `CoverStrength` is the only place that says how much “Pixelate” and “Blur” destroy (they never use the points underneath), `HidePhoto` writes the clean copy |
| `retouch/` | cropping and adjusting photos, trimming videos, without UI: geometry, colors, EXIF, JPEG and PNG written in strips |
| `photoedit/` | the advanced photo editor, without UI: the project and its undo, pixels in tiles, drafts, adjustments, OpenGL drawing for screen and files, PSD files read and written |
| `video/` | video editing projects, without Android: the project and its file, the edits (`Edits`), undo, what is seen at each instant (`Looks`), the formats of “Save as” (`SaveFormat`) and the export plan; `video/sound/` the audio filters (noise reduction, clearer voice, limiter, music ducking) |
| `video/exchange/` | projects of other video editors, read and written without Android: Final Cut Pro 7 XML, FCPXML, OpenTimelineIO, alone or in a ZIP; `studio/ExchangeMedia.kt` measures the real files |
| `studio/` | the video editor on Media3: from a project to a `Composition` (`Montage`) shared by preview and export, the GL effects, the audio processors, the export |
| `convert/` | conversions between formats: `Converters.kt` is the list, `mp3/` a Kotlin MP3 encoder, `media/MatroskaWriter.kt` the MKV and WebM writer |
| `scan/` | opens Google's document scanner ([measurements and limits](scanner.md), in Italian) |
| `l10n/` | the app's language, dates and numbers |
| `ui/` | the Compose screens |
| `widget/` | the home screen widgets (`RemoteViews`, no library): `Widgets` says when to redraw, `WidgetReader` what to show, `WidgetDrawing` how |

The sample files offered in the introduction are made by `tools/samples/pack.py` and published in a GitHub release of their own
(`samples-N`); `samplefiles/SamplePack.kt` holds their address, size and SHA-256. The model for cutting out photos works the same way (`cutout-N`,
`vision/CutoutModel.kt`). Changed files go under a new tag, never over published ones.

Outside the app: `web/` is the source of the text editor (TypeScript, CodeMirror 6), `visit-view/` holds the functions shared by those who
show a recorded visit, `tools/casadoc.mjs` creates and checks `.casadoc` files.

Rules that hold everywhere:

- **Network only for the user's connections.** Only the code in `cloud/` opens connections, and only to servers the user has added; the
  exceptions are `updates/`, which once a day, unless turned off, asks the Play Store or GitHub whether there is a new version, and `samplefiles/`, which downloads from GitHub the sample files and the model for cutting out photos, each only when the user asks
  for it. Nothing of the photo is sent. Only `web/` accepts connections: from the local network, while the user keeps “From your computer” on.
  The APK's
  permissions must be exactly those in `.github/permissions.txt`: the workflows check it, so a library cannot slip one in.
- **Pages have no network.** Every WebView goes through `ui/SealedWeb.kt`, and its client answers every request. After touching one, run
  `SealedWebTest` on a device: hostile files try every way out, and a local server must hear nothing.
- **The local page trusts nobody.** The addresses it answers are the closed list in `web/WebSite.kt`. What it can reach comes only from a
  `Shelf`, which checks every path again after resolving links; the vault, the app's own folders and settings are in none. Backups never
  come out: a renamed one shows in the phone's list, but its first bytes give it away. Names are compared only through `folded`, because the
  phone's storage ignores case and may ignore invisible characters. Whatever reads a document for a while holds a `Passage`, which stops it
  when the document enters the vault. Every change needs the session's sign and our own `Origin`. The readers and the text editor run in a
  sandboxed frame of no origin: it has no cookie and no sign, only a ticket that reads the one file it shows (`Openings`), and the page treats its
  messages as untrusted. An upload stays in the work folder until it is whole, and never takes a name that is already there unless the user chose to replace it. After touching `web/`, run its unit tests and `WebAccessTest` on an emulator.
- **The app in a browser has no pass.** With “Use the app” the same screens also run for someone far away, who must never reach the vault, the
  settings, the backups, “From your computer”, the camera or the microphone. Those pieces are `Reserved.Something()`: they can be drawn only with a
  `Reserved`, and only a window of the phone makes one. Camera and microphone ask for it too. While the screen is open no `OpenVault` can be
  born (`ScreenBar`). A model knows who is looking from its `viewer`, null on the phone: ask `model.lock`, never `app.lock`, whether something is
  locked, and copy with `copyText`. Dialogs and sheets come from `ui/window`, never from Material or Android, because that screen has no activity to
  hang them on. `ScreenSourcesTest` holds the closed lists; after touching any of this run `ScreenTest` on an emulator, before and after Android 12.
- **Files are not trusted.** Whatever comes from a file goes through `Html.text`, `Html.attribute` or `Html.link`; scripts in a file never run;
  rows, images and depth have limits. A broken file gives an `UnreadableException` with a clear message, never a crash.
- **Nothing is half written.** Files are written aside and take their name only when complete.
- **Working copies come from `files/WorkFiles.kt`**, never from `cacheDir` or `File.createTempFile`. Each process has a folder of its own, so
  what a killed app left behind is deleted at the next start, and when a document enters the vault, without touching copies in use. Delete yours
  as soon as you are done. `WorkFilesTest` holds the closed list of who uses the cache for something else.
- **A new field of a video project says so.** It is written only when used, and adds its condition to `video/ProjectNeeds.kt` and to `EDITING_2` in `tools/casadoc.mjs`:
  otherwise an older version opens the project and loses the field when it saves. Pictures the editor makes for a project come from `library/MadeFiles.kt`, which
  also deletes them when no project, undo step, copied clip or draft of the photo editor uses them any more: never delete one by hand.
- **A hidden area never fails open.** Every picture of a take enters the montage through `Montage`, `SecondEffect` or `PairStill`, which cover `Clip.zones` right after turning it and
  before anything else. A new place that shows or writes a frame of a take must go through them, or through `ZonePictures`. If an area can't be read or drawn, stop: never skip it.
  Retouched frames (`Clip.patches`) stand still while an area moves: draw them before the areas, and always the ones `PatchEdits.shown` gives, never the list as it is.
  “Keep only this part” (`Clip.keep`, drawn by `KeepEffect`) comes after the areas and can only remove: it never replaces one.
  A decoder can hand over a frame that still shows the one before (`StaleFrames`): while frames run one after the other, cover both places.
- **Tests use invented data**, built inside the test when possible. Never commit real files or people's data.

## Add a file format

1. A row in `format/FileTypes.kt`: extensions, MIME types, and the `FileKind` (which screen shows it).
2. If it is shown as a page: a value in `Reader`, a class that returns a `PageSource`, and a line in `view/Readers.kt`.
3. Styles and scripts, if any, in `src/main/assets/viewer/<style>.css` and `.js`.

Readers use no `android.*` classes, so they are tested on the computer. They take a `Content`, never a path: read it with `stream()`, `input()`
(like `RandomAccessFile`) or `ZipSource`, and add the reader's tests to `ReadersFromContentTest`, which repeats them without a file. Related formats share the rendering: text documents produce the model
in `view/word/model/`, spreadsheets the one in `view/sheet/`, presentations the one in `view/powerpoint/model/`.

## Add a server or cloud service

1. Fields and names: a value in `cloud/RemoteKind.kt`, its texts in `cloud/RemoteTexts.kt`.
2. A class that implements `RemoteStore`, whose comments say what is expected; building it must not open connections, `check()` does.
3. A line in `cloud/RemoteStores.kt`, plus a `SignIn` if you sign in from the browser.

In the debug app, a connection whose address ends in `.trial.test` opens a folder in the app's `files/trial/` instead of a server, and a text
file next to it causes delays and errors: see `src/debug/java/net/maxeo/casadoc/cloud/`.

## Write a guide

The animated guides (Tools → Guides) are fake CasaDoc screens with a finger that shows the way. The engine is plain JavaScript in
`src/main/assets/guides/`, shown by the app in a sealed WebView and reused by the website (`node tools/guides/export.mjs`).

1. A screen is `screens/<topic>.js`: `CasaGuides.screen(name, { start, draw, act })`. `start(k)` returns the state, `draw(s, k)` returns
   HTML, each action changes the state. Draw what the real screen shows, with the app's names: `k.w('files_move')` and `k.n(key, count)` take
   them from the resources, `k.top`, `k.row`, `k.nav`… are the parts every screen has, `k.d` the sample data of `tools/screenshots/texts.py`.
   Elements that can be touched carry `data-a` (action), `data-v` (value), `data-h` (action on long press) and `data-t` (name for the steps).
2. A guide is data, in `guides/<topic>.js`: `guide(id, { topic, screen, icon, steps })`, with 3 to 8 steps made with `tap`, `click` (a tap
   with the mouse, for the pages seen from a computer), `hold`, `type`, `drag` and `scroll`: the target (`T(name)` or `A(action)`), the action and its value. `names` fills the placeholders of the sentence with
   the names of buttons: a key, or `k => k.w(key, value)` for a name with a placeholder of its own; `endNames` does the same for the last one.
3. The texts go in `strings_guides*.xml` in every language: `guide_<id>`, `guide_<id>_detail`, `guide_<id>_1`… one per step, `guide_<id>_end`.
4. A line in `ui/guides/Guides.kt`, with where «Try it now» leads.
5. `node tools/guides/build.mjs` updates icons, colors and texts in `data/`; `node tools/guides/check.mjs` runs every guide in every language
   and checks that each target is there. `GuidesAssetsTest` runs both. Pictures and sample names come from `python tools/guides/media.py`.

To watch a guide in the browser, serve `src/main/assets/guides/` and open `index.html?guide=move&lang=en` (`&dark=1`, `&still=1` without
animations).

## Add a language

1. Copy the `strings_*.xml` files of `src/main/res/values/` (English, the fallback) to `values-xx/`, except `strings_app.xml`.
2. Translate, keeping the placeholders (`%1$s`) and the `<plurals>` quantities the language needs. `language_tag` is the language code; the
   `common_*_pattern` entries say how a day is written; `card_feminine_weekdays` lists the feminine weekdays (1 is Monday, 0 none).
3. Run `./gradlew testDebugUnitTest`: `TranslationsTest` says what is missing.

The language then appears in the app's settings and in Android's. Templates are optional: `src/main/assets/templates/xx/`.

## Cloud services

Google Drive, Dropbox and OneDrive need an app registered by whoever publishes it. Put the identifiers in `local.properties` or in environment
variables of the same name; a service without its own is left out of the app. They are public identifiers, not secrets: sign-in uses PKCE.

```properties
CLOUD_GOOGLE_CLIENT_ID=….apps.googleusercontent.com
# optional: only the files the user picks, instead of the whole Drive
CLOUD_GOOGLE_SCOPE=drive.file
CLOUD_DROPBOX_APP_KEY=…
CLOUD_ONEDRIVE_CLIENT_ID=…
```

Redirect addresses: `net.maxeo.casadoc:/oauth2redirect` (Google, with the custom URI scheme enabled in the Android client),
`net.maxeo.casadoc://oauth/dropbox` and `net.maxeo.casadoc://oauth/onedrive`. A fork with another application id uses that instead.
The release workflow reads them from the repository variables.

## Signing and releases

Without a key the release APK is unsigned, and Android will not install it. To sign, create `signing.properties` next to `build.gradle.kts`
(it is ignored by git):

```properties
STORE_FILE=release.jks
STORE_PASSWORD=…
KEY_ALIAS=…
KEY_PASSWORD=…
```

`STORE_FILE` is relative to that file. To keep it elsewhere, write `signing.file=<path>` in `local.properties`. The environment variables
`CASADOC_STORE_FILE`, `CASADOC_STORE_PASSWORD`, `CASADOC_KEY_ALIAS` and `CASADOC_KEY_PASSWORD` work too.

To publish a version:

1. Raise `versionCode` and `versionName` in `build.gradle.kts` and add a `## <version>` section to `CHANGELOG.md`.
2. Push to `main`, wait for the build, then `git tag v<version> && git push origin v<version>`.

A beta is a version named `<version>-beta.<n>`, such as `0.4.15-beta.1`, published in the same way. It becomes a GitHub pre-release: only
those who turned on “Beta versions too”, which is there when CasaDoc was not installed from the Play Store, are told about it. It never goes
to the Play Store. Each beta, and then the final version, needs a higher `versionCode`.

The release workflow checks that tag and version match, runs the tests, signs and verifies the APK, and attaches it to a GitHub release with
its SHA-256. It needs four repository secrets:

```bash
base64 -w0 release.jks | gh secret set CASADOC_KEYSTORE_BASE64
gh secret set CASADOC_STORE_PASSWORD   # asks for the value
gh secret set CASADOC_KEY_ALIAS
gh secret set CASADOC_KEY_PASSWORD
```

Pull requests run only the build workflow, which uses no secrets. Android installs an update only if it is signed with the same key: losing
the key means that users have to uninstall the app, and lose the library if they have no backup.
