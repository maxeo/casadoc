# The CasaDoc vault

Version 1. A vault is a folder of encrypted documents, `files/vault/<id>/`. The code is in `vault/`, the screens in `ui/vault/`.

Everything is AES-256-GCM. Keys and nonces come from `SecureRandom`. Binary values inside JSON are Base64; JSON is UTF-8.

## Keys

- Every file has its own random 256-bit key, kept in the card of its document.
- Cards and catalog are sealed with the vault key **K**, random, 256 bits.
- K is sealed in up to two envelopes: one for the phone, one for the recovery code. The code is optional. Without it, K is lost together with
  the key in the phone, and Android removes that key when the screen lock is turned off.

Sealing something small means: 12-byte random nonce, ciphertext, 16-byte tag. The associated data is always `casadoc-vault/1/` followed by:

| what | associated data | sealed with |
| --- | --- | --- |
| phone envelope | `<vault>/phone/<level>` | the Keystore key `alias`; the nonce is stored beside it |
| password, inside the phone envelope | `<vault>/password` | Argon2id of the password (NFC, UTF-8) with the numbers in `password` |
| code envelope | `<vault>/code` | HKDF-SHA256 of the 16 bytes of the code, with `salt` and the same text as info |
| previous K | `<vault>/previous` | the new K |
| card | `<vault>/item/<document>` | K |
| catalog | `<vault>/catalog` | K |

**Phone key.** User authentication is always required, strong biometrics or screen lock. From Android 11 each use needs its own; on Android 10 the
key works for 5 seconds after any unlock. A key is never deleted or made again because of an error: only when another one has taken its place, and
the new envelope has been written and read back. Only the replaced key goes, by name: one that no vault here uses may still open a backup without
a code, so it stays. If the `keys` of any vault can't be read, nothing is deleted.

| change | phone key | backups made before, without a recovery code |
| --- | --- | --- |
| Convenient ↔ Recommended, or down from Maximum | the same one, with a new nonce | still open on this phone, the way they did then |
| up to Maximum, a new password | a new one; the old one is deleted | never open again. The app says so before the change |
| linking again after the recovery code | a new one | there is a code: they open with it |
| removing the vault | deleted, unless a waiting vault uses it | never open again. The app says so before removing |

Going up to Maximum can't keep the key: an old envelope, left in the phone's memory or in a backup, would still open without the password.
With a recovery code none of this matters: every backup opens with the code it had.

**Recovery code.** 128 random bits as 26 Crockford base 32 characters, then 2 check characters: the first 10 bits of the SHA-256 of the 16
bytes. Written as seven groups of four.

## Files

| path | content |
| --- | --- |
| `keys`, `keys.copy` | the same JSON twice, followed by the SHA-256 of that JSON in hex. Fields: `format`, `version`, `id`, `revision`, `level` (`easy`, `recommended`, `maximum`), `phone`, `code`, `previous`. The readable copy with the highest revision counts |
| `moving` | plain JSON, the moves to finish: `kind`, `item`, `document`, `stamp` |
| `catalog` | sealed: `folders`, `revision`, `items`, the last known revision of every document, and `extra` (for the app), only if there is something in it |
| `items/<document>/meta` | sealed: the card |
| `items/<document>/<random>` | one encrypted file |
| `items/<document>/meta.new` | only while joining: the card for this vault, beside the one of the vault it came from. Used if `meta` doesn't open |
| `returned` | empty. A vault that came back from a backup took the place of the one in use: the first time the trash is tidied, its days start again instead |
| `incoming/` | what is not finished. Anything here that `moving` does not mention can go |

`meta` and `catalog` start with a version byte, 1. All dates on disk are the same. What can be seen without a key: how many documents and files,
their sizes, the level, and whether there is a code.

**Card.** `revision`, `trashed` (milliseconds, only in the trash), `extra` (for the app), and `entries`: `path` inside the document, `size`,
`modified`, `sha256`, `derived` (made by the app, not exported), then either `data` for small files or `place` and `key`. `bound` is the
associated data of the encrypted file: it stays the one the file was born with, so a card can move to another vault without rewriting files.

`extra.places` keeps reading positions: file path, then `seconds` (audio and video) or `page` (the viewers' place). `derived/picture` is the
thumbnail in WebP; at the `maximum` level it is never written, and it is removed when the level is raised.

**Hidden in screenshots.** `extra.covered`, `true`, in the card of a document; in the catalog `extra.covered` is an object with `maximum` and `other`,
the choice for the whole vault at that level and at the other two. When missing, a document isn't covered and the vault is only in Maximum. An older
CasaDoc ignores the fields: it keeps the one in the card and drops the one in the catalog at its next write. Joining two vaults keeps the catalog's
choice of the open one.

**Encrypted file.** Tink's AES256-GCM-HKDF streaming format, 256 KiB segments: one byte with the header size (40), 32 bytes of salt, 7 of nonce
prefix, then the segments, each with its 16-byte tag. The first one is shorter by the header. The segment key is HKDF-SHA256 of the file key with
that salt and `bound` as info; the nonce is prefix, segment number in 4 bytes, and 1 in the last byte for the last segment, 0 for the others.
Tink alone does not notice a truncated file when only its middle is read: the reader compares the size on disk with the one in the card and
opens the last segment first.

Beside `<id>/` there can be `.restored-…/`: vaults that came back from a backup and couldn't take that place. They have the same content, and their
name isn't an id, so they are never taken for the vault in use. Their phone keys must not be deleted: `VaultFolder.aliases()` counts them.
`VaultPlace.ready` runs at startup and after a vault is removed: with no vault in use, a waiting one takes the place. If there are two `<id>/`, the
one with more documents stays and the other waits.

## Joining two vaults

`OpenVault.join` moves the documents of a waiting vault, opened with its own code or key, into the open one. If the waiting one is the same vault
and K hasn't changed, no code is needed: whoever opens the vault then calls `OpenVault.joinSame` in the background. Files aren't rewritten,
because `bound` ties them to where they were born.

1. Folders with the same id, or the same name in the same place, become one; the others are added.
2. A document with the same files as one already there is skipped, but only if the one there can be read to the end and matches its card: a
   damaged one stays as it is, and the arriving one is added beside it. This reading comes before everything else and holds no lock; under the
   locks only the revisions are compared, and what changed meanwhile is read again. Closing the vault or cancelling here changes nothing.
   Any other document keeps its id, or takes a new one if that is in use.
3. For each document: the new card is written as `meta.new` in the old folder; the folder is renamed into `items/`; `meta.new` becomes `meta`.
   Before the rename the document is in the old vault, after it in the new one, where the card is found under either name.
4. The catalog is written. When nothing is left the old vault is renamed into `incoming/` and removed. A document that can't be read stays there,
   and so does its vault; `JoinReport.stuck` names it, because its code wouldn't help.

Every step can be interrupted: doing it again goes on from there.

## Rules

- A vault with an unknown version, or whose `keys` cannot be read, is not touched, not even to tidy up.
- A document or catalog that cannot be read is reported and left where it is. A document older than its revision in the catalog is reported too.
- Moving in: encrypted copy in `incoming/`, read back and compared; under the library lock, if the original has not changed, a line in `moving`;
  rename to `items/`; remove the original; remove the line. Before the line, a crash leaves the original. After it, the next start finishes without
  any key, unless the original has changed meanwhile: then both stay. The original leaves with one rename, or the move fails and it is not touched.
  Moving out is the same in reverse.
- A folder that can't be listed is an error, never an empty folder: nothing is copied, moved, restored or removed on the strength of it.
- Folders are synced before anything is removed; if that fails, so does the operation.
- A backup counts as already here only if cards, files and catalog are the same.
- Changing a file writes a new one with a new key, then the card, then removes the old one.
- A new recovery code also makes a new K. `keys` is written first, with the old K inside `previous`; then cards and catalog are rewritten; then
  `previous` goes. If it stops, the next opening finishes it.
