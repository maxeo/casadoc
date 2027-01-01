# The app lock

`lock/AppLock` holds the state, `ui/lock/LockGate` enforces it on screen. It asks for a fingerprint, a face or the phone's PIN through
Android's `BiometricPrompt`. It covers the whole app, Documents, or some folders with everything inside them.

**What it protects from:** someone who picks up the unlocked phone. **What it doesn't:** root, an unlocked bootloader, a flaw in Android, or
someone who knows the phone's PIN. The files stay in the app's private folder, encrypted by Android with the rest of the phone; CasaDoc
itself encrypts only what is in the [vault](#the-vault). Files of the phone outside Documents are visible to other apps anyway, so only the "whole app" choice hides them here.

It closes when the app is left (at once, or after 1 or 5 minutes), when the screen turns off, and when the process ends. If the phone's
screen lock is removed the app stays closed and says so; nothing is deleted. Setting a new screen lock opens it again: whoever can do that on
an unprotected phone can also open the app.

## Ways in

Every way to reach a document, and what stops it while the lock is closed. A new one goes through the same gate and into this list.

| way in | what happens |
| --- | --- |
| launcher, recent apps, restored after process death | `LockGate` doesn't compose what is locked; a new process starts closed |
| recent apps preview, screenshots, screen recording | `FLAG_SECURE` as long as a lock is set, open or not |
| "Open with" and "Share" to CasaDoc | whole app: the gate. Otherwise a file from outside opens; saving it in Documents asks to unlock |
| an address of CasaDoc's own `FileProvider` sent back to it | refused |
| CasaDoc's own file picker (`FilePickerActivity`, not exported) | shows only files of the phone; `WindowGate` with the whole app locked |
| choosing a document or a folder inside the app | lists come from `AppViewModel.documents` and `folders`, already without what is locked |
| Documents, search, recents, sorting, counts | same lists; a locked folder shows only its name |
| "Convert" open on a locked document | `AppViewModel.shown` includes its files, so the gate covers it; a conversion already running goes on |
| trash | locked entries are left out, with a line to unlock |
| actions on a folder that contains a locked one | wait for the unlock |
| backup and restore | wait for the unlock |
| automatic backups | run while locked, and include what is locked. Turning them on, changing them and "Back up now" wait for the unlock. The file is protected by its password, whose derived key is in the Keystore, not bound to unlocking; without a password a warning says that locked documents can be read too. The notice of a failure names no document |
| lock settings | every change asks to be recognised, even with the app open |
| notifications, media controls, lock screen, headset | no titles or covers as long as a lock is set. Names never go into the `MediaItem`s: the system also reads those from the session's queue. While it is closed what is protected can only be paused: play, skip and seek do nothing (`OutsideGate`), and the play button of the notification opens the app, which asks. What was already playing goes on, also after a call that interrupted it |
| picture in picture | the video goes on; going back to the app asks to unlock |
| search inside the files of the phone | only files of the phone: the library is in the app's private folder, and `.casadoc` files and backups are never read. Whole app: `LockGate` hides results and excerpts, also coming back from the recent apps; the index is still kept up to date |
| the page on the local network ([`web/`](../src/main/java/net/maxeo/casadoc/web)) | its screen, turning it on and letting a device in wait for the unlock. Once on it stays on when the lock closes, and whoever was let in also sees what is locked: the screen says so. Setting a lock turns it off |
| the whole app on another phone's screen ([`web/screen/`](../src/main/java/net/maxeo/casadoc/web/screen)) | always shut, even while the phone is unlocked, and it can't be unlocked from there (`WindowLock`). Opening it closes the vault, which stays shut on the phone too until that screen closes |
| documents opened or shared in another app before closing | out of reach: Android's grant ends with that app |

Code outside the screens, such as widgets, asks `AppLock.isLocked(id)` off the main thread and never shows a document for which it is true,
not even while the app is open. The answer can change with `CasadocApp.revision`. An unknown position counts as locked.

### Home screen widgets

Anyone can see the home screen, so a widget never shows what the lock covers, not even while the app is open.

- `WidgetReader` leaves out locked documents and folders. If the chosen one is itself locked it answers `WidgetProblem.PROTECTED`. The setup
  screen offers only what can be shown.
- `WidgetRequests.take` asks to unlock before opening something locked, and, when all of Documents is locked, before creating or searching.
- `Widgets.tick` ignores a box of a locked document drawn before the lock was set.
- The listening widget has no titles as long as a lock is set. While the lock is closed, resuming something protected opens the app, which asks, and there are
  no skip buttons; pause always works.
- Recording can start without unlocking: it only adds.

## The vault

The lock hides documents on screen; the vault keeps some of them encrypted on disk ([format](vault-format.md)), with a key that Android gives
only after a fingerprint, a strong face or the PIN. They are separate: `vault/Vault` holds the vault's state and keys, `ui/vault/VaultScreen`
draws it. Opening the vault opens the lock too, because its request is the stricter one; opening the lock never opens the vault. Opening it
with the recovery code doesn't open the lock: nobody was recognized.

`VaultTimer` says when it closes. It is separate from the lock's own delay.

| level | closes | asks for |
| --- | --- | --- |
| Convenient | 5 minutes after leaving; not while something inside is playing | fingerprint or PIN |
| Recommended | 30 seconds after leaving, or when the screen turns off | fingerprint or PIN |
| Maximum | on leaving, or when the screen turns off | password, then fingerprint or PIN |

Turning the phone or a second CasaDoc window in split screen is not leaving. Picture in picture is. Android's own request may cover the app
(Android 10): that is not leaving either, for a minute at most. Closing hides everything at once; the keys are wiped when the jobs already
running have finished, and new ones can't start. A job that can resume another time, such as joining what a backup brought back, is stopped
instead, so the keys don't wait for it.

| way in | what happens |
| --- | --- |
| launcher, recent apps, restored after process death | a new process starts closed; which page was open is not kept |
| the vault's screen while it is closed | only the request to open it is composed: no names, no counts |
| the card in Documents | says only open or closed. With Documents locked it isn't there |
| recent apps preview | left out at every level while the vault is on screen. Before Android 13 that takes `FLAG_SECURE`, set only while CasaDoc is not the app in use |
| screenshots, screen recording, casting | `FLAG_SECURE` on pages with the code or a password, always; on the whole vault if its switch is on (off at first, on in Maximum: `VaultCover`); while a file covered from its menu is open. Leaving the vault puts back what the lock wants: with the lock set, the whole app is black anyway |
| going between covered and not | the flag comes first and goes last. `Secret` in `LockGate` waits a few frames: nothing covered is drawn until Android knows, and the flag stays until what was covered is gone. Dialogs, menus and sheets take it from the window below |
| a covered file in the list | its name shows, its preview and picture don't. Swiping from a file never crosses between covered and not |
| not covered | the sound in a recording, and what another app does with a file given to it |
| keyboard | code and password fields ask it not to learn; the code is never put on the clipboard by CasaDoc |
| a file opened or shared from another app | leaves the vault's screen first |
| split screen, two windows | open as long as one is visible, closed for both |
| a file given to another app | the vault closes when it should. What stays is a copy of the key of that one file (`LentContent`), wiped when sharing ends: when the other app has finished reading, after 60 seconds if it never started, after 10 minutes at most. A plain copy, such as a whole casadoc, stays just as long. At the end whoever is still reading is cut off. The minutes count from the closing: while the vault is open there is no limit |
| the page on the local network | never, open or closed: it reads only the library and the phone's files. When a document moves in, whatever the page is doing with it stops: a download, a ZIP, even one only prepared, and a copy, whose unfinished file is removed. What had already arrived stays: on the other device, and as a finished copy in Documents |
| names, searches and texts inside the vault | in memory only. `Discreet` replaces Compose's saved state, which Android writes to disk, for the vault's screens and for the shared viewers, dialogs and editor used there |
| hiding data in a photo of the vault | text and faces are looked for in memory, and the copy is built in memory and encrypted straight into the vault, next to the photo; closing the vault closes the screen (`Hiding`) |
| documents brought back by a backup | join the vault in the background after it is opened (`VaultReturns`), with a bar and “Cancel”. Closing stops it, and the next opening goes on. The message at the end has a count, never names |
| another vault brought back by a backup | waits, closed. A notice in the vault and a line in its settings open it with its own code, or with the phone's key of that time and, in Maximum, that password. It is never deleted, nor offered for deletion |
| the recovery code | opens without the phone. Then the vault is linked again to the phone's key; if that is refused it stays open, and next time the code is still needed |
| the phone's screen lock removed, a new phone, app data kept after uninstalling | the key is gone, the files are not: only the code opens it |
| removing the vault | only while open. Documents go back one at a time and are checked before the encrypted copy goes; the vault is deleted only when, read again from disk, it is empty. It can be stopped and resumed. Without a recovery code the question says that backups made before won't open any more |
| printing a file inside | there is no “Print”, for PDFs, pages and photos alike: Android's print service would keep a plain copy on disk |
| printing the code | the page is made in memory, but Android's print service keeps its own copy until the print is done |

A passing error (`KEY_BUSY`, an unreadable folder) never deletes or remakes a key or a file: it says so and offers to try again.

The recovery code and the password are only in memory, never in saved state, preferences or the log. The preferences keep the dates on which
the code was made and checked.
