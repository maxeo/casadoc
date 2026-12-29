# The CasaDoc backup file

Versions 1 to 4, file name `*.casadocbackup`. One file with the whole library: documents, folders, optionally the trash, reading positions,
settings, the vault, still encrypted, and the projects of the video editor. Version 4 is written only when a project uses something 0.4.13 doesn't know, version 3 when there is any other project,
version 2 when there is only a vault: without any of them the file is a version 1, as before. CasaDoc up to 0.4.12 reads versions 1 and 2, 0.4.13 up to 3; a newer version is refused
from its header, before anything is restored, and the app asks for an update. A backup never contains cloud accounts, tokens or passwords. The code is in `backup/`; this page is enough to read a backup without it.

All integers are big endian and unsigned. JSON is UTF-8.

## Header, 64 bytes

| offset | bytes | content |
| --- | --- | --- |
| 0 | 8 | magic `89 43 44 42 0D 0A 1A 0A` |
| 8 | 1 | version: 1, 2 if there is a vault, 3 if there is a project of the video editor, 4 if a project has `needs` or uses a file in `shots/made`. A reader refuses any other, and says it needs an update |
| 9 | 1 | protection: 0 none, 1 password |
| 10 | 1 | chunk size, as a power of two: 18 (256 KiB). Accepted: 12 to 22 |
| 11 | 1 | Argon2 lanes: 4. Accepted: 1 to 16 |
| 12 | 4 | Argon2 memory in KiB: 65536. Accepted: up to 262144 |
| 16 | 4 | Argon2 passes: 3. Accepted: 1 to 16 |
| 20 | 16 | salt, random |
| 36 | 7 | nonce prefix, random in every backup |
| 43 | 1 | zero |
| 44 | 16 | password check |
| 60 | 4 | CRC-32 of the first 60 bytes |

Without a password, bytes 11 to 35 and 44 to 59 are zero. The accepted ranges keep a hostile file from asking for hours or for all the memory.

## Key

Argon2id, version 1.3, over the password in Unicode NFC and UTF-8, with the salt and numbers of the header: 48 bytes. The first 32 are the
key; the last 16 are the password check, so a wrong password is recognised at once and is not mistaken for a damaged file. There is no
other key and no recovery: **without the password the content is lost**.

Automatic backups keep these 48 bytes on the phone, with the salt and numbers they came from, so they share one salt until the password is
changed. The nonce prefix is new in every file: with the same key no nonce is ever used twice. A reader sees no difference, and the password
alone opens them on any phone.

## Chunks

After the header the content is split in chunks of the size above; the last one can be shorter, or empty. Each is followed by 16 bytes.

- nonce, 12 bytes: prefix (7), index of the chunk from 0 (4), 1 for the last chunk and 0 for the others (1);
- with a password: AES-256-GCM, the whole header as associated data, 16-byte tag;
- without: the plain bytes, then the first 16 bytes of SHA-256(header, nonce, plain bytes). This finds damage, not deliberate changes.

Chunks can't be reordered, dropped or taken from another backup, and a file cut at any point is recognised because its last chunk isn't
marked as the last. No byte is used before its chunk is checked.

## Records

The content is a sequence of records, each starting with one byte:

| type | content |
| --- | --- |
| 0 about | JSON: `app` version, `created` (ISO 8601 with offset), `trash` (whether it's included). Always first |
| 1 item | JSON: `id`, `trash`. Starts a document, or a trash entry |
| 2 file | path length (2), path, size (8), the bytes, SHA-256 of the bytes (32) |
| 3 end of item | nothing |
| 4 folders | JSON, like `folders.json` of the library |
| 5 extras | JSON: positions, bookmarks, books (reading place, bookmarks and linked audiobook of each book) and settings |
| 6 end | JSON: `items` and `files`, how many there were, and `vaults` and `projects` if there are any. Nothing can follow |
| 7 vault | from version 2. JSON: `number`, `id`. Starts a piece of a vault, made of files and closed by an end of item |
| 8 project | from version 3. JSON: `id`, `files`. Starts a project of the video editor, made of files and closed by an end of item |

JSON is preceded by its length in 4 bytes, at most 64 MiB. Files are only inside an item, a piece of a vault or a project, and, except for a project, their paths start from its folder: `content/…`
for a casadoc, `file/<name>` for any other file, plus the app's own small files. A path can't be absolute, contain `..`, backslashes or
control characters, or appear twice in the same item. Nothing is compressed, so a file can't expand while it's read.

## The vault

Its files go in as they are on disk ([format](vault-format.md)), encrypted, also when the vault is closed: nothing is opened, and who opens the
backup doesn't open the vault. A backup without a password shows how many documents the vault has and their sizes, never names or contents.

- The trash of the vault always goes in, also when the one of the library doesn't: from outside they look the same.
- Vaults are numbered from 0: first the one in use, then those waiting to be joined. A vault comes in many pieces with the same `number` and
  `id`: the first has `keys` (and `keys.copy` only if the two differ) and `catalog`, then there is one for every document, and at the end `moving`
  if needed. Paths start from the folder of the vault, and none appears twice.
- Accepted paths: `keys`, `keys.copy`, `catalog`, `moving`, `items/<document>/meta`, `items/<document>/meta.new`, `items/<document>/<file>`.
  Never `incoming/`: it holds what isn't finished, and its original is still in the library or in the vault.
- `keys` loses the phone envelope **if there is a recovery code**: elsewhere it's useless. Without a code it stays, because it's the only thing that
  can open the vault, on the same phone and as long as the Keystore still has that key.
- `moving` can only say which documents are gone (`GONE`) while the catalog still remembers them. A move that was interrupted isn't copied:
  finishing it on another phone could remove a document there. The document is in the backup at least once, maybe twice.
- Each document is copied as it was at one instant. At the end, with vault and library both held still, everything there must already have been
  copied, so one that moved in or out meanwhile is never missed. If the keys changed while copying, or a vault was created, the backup fails and
  is made again: half of its cards might not open.
- If the keys of a vault can't be read the backup fails before the first byte; if another of its files can't, as soon as it gets there. Going on
  without it would let automatic backups remove, one after the other, the last ones that have it. Only by hand, after a clear warning, can one
  be made without the vault: it's an ordinary version 1 backup, and it doesn't count as a backup made. The Backup page keeps saying that the
  vault isn't saved until a backup with it succeeds, and automatic backups go on failing and removing nothing.

## The projects of the video editor

A project says which pieces of which files to show, and how; it doesn't have the files. What is inside the app goes in, what is on the phone stays there.

- `project.json` is the project as it is on disk: `id`, `name`, `changed`, `clips`, `titles`, `sounds`, `overlays`, with the absolute path of every file it uses.
  `needs`, only when it isn't empty, lists the features without which editing the project would lose something, with the names of `richiede` in the [casadoc format](casadoc-format.md):
  the only one is `montaggio-2`. Who finds a name it doesn't know leaves the project alone, and refuses the whole backup asking for an update.
- `files` of the record is the app's own folder on the phone the backup comes from. A path that starts with it is the app's, and only these lead somewhere:
  `shots/voice/<name>`, a voice recorded in the editor that couldn't be saved among the phone's files, which goes in as another file of the project with
  that same path; `shots/made/<name>`, from version 4, a picture the editor made for that project (a still, an edited photo), which goes in the same way; `library/documents/<id>/…`, already in the backup with its document; `video-projects/missing/…`, a file that was missing from the start.
- Every other path is the phone's: camera, music, imported media. **Those files aren't in the backup**, because they can be many gigabytes that are usually
  copied in other ways. The Backup page says how many they are and their size. A project saved as a CasaDoc video has them inside, and is a document like any other.
- A path of the app that leads nowhere, like that of a document now in the vault, is replaced with `video-projects/missing/<number>`: its name must not be readable here.
- A file that isn't a project, or has a `needs` this version doesn't know, is skipped, as the editor does. One the disk can't read makes the backup fail.
- Projects come after documents and vaults. If the first project is created while a backup is being written, it goes into the next one.

## Restoring

1. The whole backup is read and checked, and compared with the library, without writing anything.
2. After the confirmation it is read again. New items are extracted to a temporary folder; the library hasn't changed yet.
3. The temporary folder becomes `restored/` with one rename. From here on the restore always completes: every step can be repeated, and the
   next start of the app picks it up if the process dies.

Nothing in the library is ever replaced or deleted. An item with the same content as one already there is skipped; one that differs is
added next to it, with another id and name if those are taken. Trash entries start their 30 days again.
A recording or an attachment deleted from a casadoc is a `file/<name>` entry whose `info.json` says which document it comes from.

**The projects** go through the same temporary folder and the same rename, voices and made files before the projects that use them. One already here with the same
content, whatever its id and date, is skipped; one that differs is added beside it with another id. Paths are moved to the folders of this app, following
documents, voices and made files that took another name; without changes `project.json` is written back byte for byte. Those of the phone stay as they are: if the file is there the
project finds it, if it isn't the page says how many are missing before the confirmation, and the editor shows the gap and lets you look for the file. A path into any other
part of the app's space leads nowhere: a hostile backup can't make a project read the app's files.

**The vault** comes back closed, prepared in the same temporary folder and put in place by the same rename. Paths, sizes, ids and Argon2 numbers
are checked first, both when a backup is read back and when it is restored; `keys` must be readable, anything else damaged is reported on opening.

| on the phone | the vault of the backup |
| --- | --- |
| no vault | takes its place. It opens with the code of that time, or without a code with the key of this phone |
| the same documents and the same ways to open it | nothing to add. The files here are read again and compared with the fingerprints in the backup, so a damaged one doesn't count as the same |
| the same vault, but different | waits in `files/vault/.restored-…/`, and is joined in the background after the next opening if the key is still the same. If the code was renewed since, it needs the old one |
| another vault | waits in the same way until its code is typed |

Joining is described in the [vault format](vault-format.md). Until then waiting vaults go into new backups too.

## Automatic backups

`backup/auto/` says when and where; what goes in is a `BackupSource`, which knows nothing of either.

- **Key.** The password is never saved. `KeptKey` keeps the derived key, sealed with AES-GCM by a key of the Android Keystore that isn't bound to
  unlocking, because backups run with the phone locked. If the Keystore no longer gives it back, automatic backups stop and ask for the password:
  they never fall back to an unprotected file. Turning them off deletes the sealed key.
- **When.** `AutoBackupJob`, a normal job with the phone charging and the battery not low, and on an unmetered network for a connection unless
  the user allows others. Android gives it at least ten minutes. It can't start a foreground service from the background (Android 12), and
  user-initiated jobs only start with the app in front; a library too big for a job is told to use "Back up now", which has the service.
- **Nothing changed.** If names, sizes and dates of the library's files, the fingerprints of the vault's keys, catalog and cards, projects with their voices and made files, folders, settings and key are those of the last backup, and that
  backup is still in its place, only the date of the check changes.
- **Writing.** The file has a temporary name that only this installation uses, is read back in full from where it arrived, and only then takes its
  name. An interrupted backup leaves nothing, or a temporary file that the next one removes.
- **Old ones.** Removed only after the new one has been checked, and only if this installation made them: the list in `backup/auto.json` holds
  where each one is, its size and its 64-byte header, whose random bytes no other file has. One that was renamed, moved or replaced is
  forgotten, never deleted. The list isn't in the backups, so another phone doesn't inherit it.

## Writing elsewhere

`Library.writeBackup` writes to any `OutputStream` and `Library.planRestore` / `restoreBackup` read from any `InputStream`, front to back and
without seeking. Whoever sends a backup to a server that wants the exact size first has to make the file, and send that.
