# The app lock

`lock/AppLock` holds the state, `ui/lock/LockGate` enforces it on screen. It asks for a fingerprint, a face or the phone's PIN through
Android's `BiometricPrompt`. It covers the whole app, Documents, or some folders with everything inside them.

**What it protects from:** someone who picks up the unlocked phone. **What it doesn't:** root, an unlocked bootloader, a flaw in Android, or
someone who knows the phone's PIN. The files stay in the app's private folder, encrypted by Android with the rest of the phone, not by
CasaDoc. Files of the phone outside Documents are visible to other apps anyway, so only the "whole app" choice hides them here.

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
| notifications, media controls, lock screen, headset | no titles or covers as long as a lock is set. While it is closed what is protected can only be paused: play, skip and seek do nothing (`OutsideGate`), and the play button of the notification opens the app, which asks. What was already playing goes on, also after a call that interrupted it |
| picture in picture | the video goes on; going back to the app asks to unlock |
| search inside the files of the phone | only files of the phone: the library is in the app's private folder, and `.casadoc` files and backups are never read. Whole app: `LockGate` hides results and excerpts, also coming back from the recent apps; the index is still kept up to date |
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

## Encrypting the library

Not done. It would need a key in the Android Keystore bound to the screen lock, a reader that decrypts by blocks for every viewer, player and
search, and a migration that never leaves a document half done. And removing the screen lock, or a Keystore fault, would lose everything not
in a backup.
