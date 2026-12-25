# Developing Casadoc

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

To look at a viewer without a phone, open files in the real page with
`./gradlew testDebugUnitTest --tests '*PreviewTest' "-Ppreview=/path/a.docx;/path/b.docx"`: screenshots go to `build/preview/`. It needs Python
with Playwright (`PREVIEW_PYTHON`) and Edge.

## Architecture

One Gradle module, Kotlin and Jetpack Compose. In `src/main/java/net/maxeo/casadoc/`:

| Folder | Contents |
|---|---|
| `format/` | the casadoc format ([specification](casadoc-format.md)), JSON, Markdown, and `FileTypes.kt`, the single list of file types |
| `library/` | documents on disk: import, atomic changes, export, search |
| `files/`, `apps/`, `archive/` | the phone's files, installed apps, archives |
| `edit/` | editing files, without UI: encodings, CSV, safe saving, drafts, templates |
| `view/` | the readers: from a file to a page |
| `media/`, `audio/`, `photo/`, `pdf/`, `ocr/` | video, sound and read aloud, image decoders, PDF, text recognition |
| `scan/` | opens Google's document scanner ([measurements and limits](scanner.md), in Italian) |
| `l10n/` | the app's language, dates and numbers |
| `ui/` | the Compose screens |

Outside the app: `web/` is the source of the text editor (TypeScript, CodeMirror 6), `visit-view/` holds the functions shared by those who
show a recorded visit, `tools/casadoc.mjs` creates and checks `.casadoc` files.

Rules that hold everywhere:

- **No network.** The manifest removes the `INTERNET` permission that libraries bring in. After updating one, check the APK with
  `aapt2 dump permissions`; the build workflow does it too.
- **Files are not trusted.** Whatever comes from a file goes through `Html.text`, `Html.attribute` or `Html.link`; scripts in a file never run;
  rows, images and depth have limits. A broken file gives an `UnreadableException` with a clear message, never a crash.
- **Nothing is half written.** Files are written aside and take their name only when complete.
- **Tests use invented data**, built inside the test when possible. Never commit real files or people's data.

## Add a file format

1. A row in `format/FileTypes.kt`: extensions, MIME types, and the `FileKind` (which screen shows it).
2. If it is shown as a page: a value in `Reader`, a class that returns a `PageSource`, and a line in `view/Readers.kt`.
3. Styles and scripts, if any, in `src/main/assets/viewer/<style>.css` and `.js`.

Readers use no `android.*` classes, so they are tested on the computer. Related formats share the rendering: text documents produce the model
in `view/word/model/`, spreadsheets the one in `view/sheet/`, presentations the one in `view/powerpoint/model/`.

## Add a language

1. Copy the `strings_*.xml` files of `src/main/res/values/` (English, the fallback) to `values-xx/`, except `strings_app.xml`.
2. Translate, keeping the placeholders (`%1$s`) and the `<plurals>` quantities the language needs. `language_tag` is the language code; the
   `common_*_pattern` entries say how a day is written; `card_feminine_weekdays` lists the feminine weekdays (1 is Monday, 0 none).
3. Run `./gradlew testDebugUnitTest`: `TranslationsTest` says what is missing.

The language then appears in the app's settings and in Android's. Templates are optional: `src/main/assets/templates/xx/`.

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

The release workflow checks that tag and version match, runs the tests, signs and verifies the APK, and attaches it to a GitHub release with
its SHA-256. It needs four repository secrets:

```bash
base64 -w0 release.jks | gh secret set CASADOC_KEYSTORE_BASE64
gh secret set CASADOC_STORE_PASSWORD   # asks for the value
gh secret set CASADOC_KEY_ALIAS
gh secret set CASADOC_KEY_PASSWORD
```

Pull requests run only the build workflow, which uses no secrets. Android installs an update only if it is signed with the same key: losing
the key means that users have to uninstall the app, and lose their library.
