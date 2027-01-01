# CasaDoc

*[Leggi in italiano](README.it.md)*

CasaDoc is an Android file manager with the viewers built in, and a private library for notes, recordings and documents. Tap a file and it
opens right there. No account, no ads and no analytics.

## What it does

- **Files**: internal storage and SD cards, copy, move, rename, search, trash, cleanup, duplicates. Opens zip, 7z, rar, tar, iso and more;
  creates zip, 7z and tar.
- **PDF**: read, search, fill in forms, sign with a finger, add text and highlights, reorder pages. Edits are saved as a copy.
- **Office, books and mail**: docx, xlsx, pptx, OpenDocument, rtf, the old doc, xls and ppt (read-only), epub, mobi, cbz, eml, msg.
- **Text and data**: an editor for text, code, Markdown and CSV; JSON, XML, SQLite, logs, contacts, calendars, GPS tracks.
- **Media**: photos (raw, psd, tiff, heic, svg…), video, audio, 3D models (stl, 3mf, step, gcode…).
- **Camera**: photos and videos with grid, level, timer, bursts and time-lapse. Where the phone allows it, also manual controls, night, HDR,
  portrait, slow motion and two cameras at once. CasaDoc uses the camera only while its screen is open. Videos recorded from Tools are saved
  in `Movies/CasaDoc` on your phone; nothing is sent to anyone.
- **Video editor**: several video and audio tracks, cuts, effects, transitions, text, two-camera layouts, music, noise reduction and your voice
  recorded while you watch, all on the phone. Hides faces and number plates while they move, and turns photos and videos into a finished film.
- **Photo editor**: layers, masks, selections, adjustments, healing and clone, text and shapes. Opens and saves PSD, OpenRaster, GIMP and Krita
  files with their layers. Cuts out what you tap, hides private data, and makes collages.
- **Codes**: reads and creates QR codes and barcodes.
- **Convert**: documents, photos, books, tables, video, audio and archives to other formats.
- **Document scanner**: paper to PDF with searchable text, or to images; more pages can be added to an existing PDF. It needs Google Play
  services; without them, photos can be used.
- **Text recognition and read aloud**. The word being read is highlighted on the page, and the reading can be saved as an audio file.
- **Library**: files, notes with checkboxes, photos and recordings, in folders. Notes can be packed in a single `.casadoc` file, an
  [open format](docs/casadoc-format.md) (specification in Italian).
- **Vault**: a folder of the library where documents are encrypted, opened with the fingerprint, face or PIN ([how](docs/vault-format.md)).
- **Backups**: the whole library in one file, also automatic, on the phone or on a server, with a password if you want one.
- **Servers and cloud**: add your own connections, then browse, open, edit and copy their files like the ones on the phone.
- **Audio editor**: cuts, speed without changing the voice, even volume, bass and treble, pause removal, background music and recording. The original is never changed.
- **From your computer**: the files on the phone in a browser on the same network, without a cable. Open them without downloading them, edit texts,
  tables, photos, videos and audio, upload whole folders. From another phone or a tablet you use the whole app. Off until you turn it on; the
  connection is not encrypted, and the vault, the settings and the backups are never reachable.
- **Installed apps**: size, permissions and last use; extract an APK or uninstall.

The app speaks English, Chinese (Simplified), French, German, Italian, Japanese, Korean, Portuguese (Brazil) and Spanish. Text recognition reads
the Latin alphabet, Chinese, Japanese and Korean, with the models inside the app. Text added to a PDF can use every character the phone can draw,
except emoji and scripts whose letters join, such as Arabic.

## Privacy

CasaDoc does not collect your data, and uses the network only for the connections you add and, if you ask, to download from GitHub the sample files or the file needed to cut out photos. Once a day it asks the Play Store or GitHub whether there is a new version; you can turn this off. Permissions for files, camera, microphone, usage data and
notifications are all optional: the app explains them at the first start and asks only when you tap. See the
[privacy policy](store/privacy/en.md).

## Install

Android 10 or later, 64-bit. Download the APK from the releases page of this repository, compare its SHA-256 with the `.sha256` file next to
it, then open it on the phone. Updates install over the previous version. Uninstalling the app deletes its library, unless you tell
Android to keep its data: make a backup first.

## Build

JDK 17 and the Android SDK (platform 36). No key and no other setup:

```bash
./gradlew testDebugUnitTest assembleDebug
```

[docs/development.md](docs/development.md) covers the architecture, signing and releases, and how to add a file format or a language.

## Support me

CasaDoc is free and complete. If you like it you can [buy me a coffee on Ko-fi](https://ko-fi.com/maxeo): it is optional and unlocks nothing.

## License

[MIT](LICENSE). Third-party libraries keep their own licenses and notices: see
[THIRD-PARTY-NOTICES.txt](src/main/assets/THIRD-PARTY-NOTICES.txt). One of them, Google ML Kit (text recognition and document scanner), is not open source: the
source code of CasaDoc is MIT, but an APK that includes ML Kit is also subject to
[Google's terms](https://developers.google.com/ml-kit/terms).
