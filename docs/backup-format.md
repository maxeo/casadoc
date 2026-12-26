# The CasaDoc backup file

Version 1, file name `*.casadocbackup`. One file with the whole library: documents, folders, optionally the trash, reading positions and
settings. It never contains cloud accounts, tokens or passwords. The code is in `backup/`; this page is enough to read a backup without it.

All integers are big endian and unsigned. JSON is UTF-8.

## Header, 64 bytes

| offset | bytes | content |
| --- | --- | --- |
| 0 | 8 | magic `89 43 44 42 0D 0A 1A 0A` |
| 8 | 1 | version: 1. A reader refuses any other |
| 9 | 1 | protection: 0 none, 1 password |
| 10 | 1 | chunk size, as a power of two: 18 (256 KiB). Accepted: 12 to 22 |
| 11 | 1 | Argon2 lanes: 4. Accepted: 1 to 16 |
| 12 | 4 | Argon2 memory in KiB: 65536. Accepted: up to 262144 |
| 16 | 4 | Argon2 passes: 3. Accepted: 1 to 16 |
| 20 | 16 | salt, random |
| 36 | 7 | nonce prefix, random |
| 43 | 1 | zero |
| 44 | 16 | password check |
| 60 | 4 | CRC-32 of the first 60 bytes |

Without a password, bytes 11 to 35 and 44 to 59 are zero. The accepted ranges keep a hostile file from asking for hours or for all the memory.

## Key

Argon2id, version 1.3, over the password in Unicode NFC and UTF-8, with the salt and numbers of the header: 48 bytes. The first 32 are the
key; the last 16 are the password check, so a wrong password is recognised at once and is not mistaken for a damaged file. There is no
other key and no recovery: **without the password the content is lost**.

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
| 6 end | JSON: `items` and `files`, how many there were. Nothing can follow |

JSON is preceded by its length in 4 bytes, at most 64 MiB. Files are only inside an item, and their paths start from its folder: `content/…`
for a casadoc, `file/<name>` for any other file, plus the app's own small files. A path can't be absolute, contain `..`, backslashes or
control characters, or appear twice in the same item. Nothing is compressed, so a file can't expand while it's read.

## Restoring

1. The whole backup is read and checked, and compared with the library, without writing anything.
2. After the confirmation it is read again. New items are extracted to a temporary folder; the library hasn't changed yet.
3. The temporary folder becomes `restored/` with one rename. From here on the restore always completes: every step can be repeated, and the
   next start of the app picks it up if the process dies.

Nothing in the library is ever replaced or deleted. An item with the same content as one already there is skipped; one that differs is
added next to it, with another id and name if those are taken. Trash entries start their 30 days again.
A recording or an attachment deleted from a casadoc is a `file/<name>` entry whose `info.json` says which document it comes from.

## Writing elsewhere

`Library.writeBackup` writes to any `OutputStream` and `Library.planRestore` / `restoreBackup` read from any `InputStream`, front to back and
without seeking. Whoever sends a backup to a server that wants the exact size first has to make the file, and send that.
