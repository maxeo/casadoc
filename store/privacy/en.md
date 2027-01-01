# CasaDoc Privacy Policy

Effective from 1 January 2027

This policy covers the Android app **CasaDoc**, published by **Maxeo**.

## In short

CasaDoc does not send us any data. What you open, write or record stays on your phone unless you decide to move it elsewhere. The app connects only to the servers and cloud services you add, and it does so directly, without going through us; and to GitHub, if you ask to download the sample files or the file needed to cut out photos. Once a day it asks the Play Store or GitHub whether there is a new version: you can turn this off. If you turn on “From your computer”, the people you let in from your own network can see and change your files in their browser, or use the app from another phone. There are no CasaDoc accounts, ads, usage statistics or tracking tools.

## What the app accesses, and why

The app uses this data on your phone, for the features you choose to use.

| What | Purpose | When |
|---|---|---|
| Files and folders on your phone | Browsing, opening, editing, copying, moving, deleting and compressing them, and showing how much space they take | After you grant all files access |
| Files you open or share from other apps | Showing them or adding them to your documents | When you open them with CasaDoc |
| List of installed apps, with permissions and sizes | The Apps screen: viewing, uninstalling, extracting the APK | When you open Apps, Cleanup or an APK |
| App usage data | Showing last use and space taken | Only if you grant access in Android settings |
| Camera | Taking photos, recording videos and reading codes. With two cameras it can follow a face to keep it centered: your phone finds it, without recognizing who it is | Only while the camera screen is open |
| Microphone | Recording audio, videos and your voice over a video, and showing the audio level before filming | During recordings that you start and while the CasaDoc camera is open, if you allow it |
| Location and nearby Wi-Fi networks | Showing the list of networks to choose from in “Create a code”. Android gives that list only with the location permission: CasaDoc does not read where you are, and of those networks it keeps only the name you choose, while the code is open | Only if you tap “Choose the network” and allow it |
| Network | Connections to servers and cloud services, and knowing whether the connection is metered so that whole files are not downloaded just for previews; the sample files; the file for cutting out photos; the “From your computer” page on the local network; knowing whether there is a new version | Only for the connections you add, for the samples and the cut-out file when you ask for them, once a day for new versions unless you turn it off, and for “From your computer” while it is on |

Photos and videos are taken with the CasaDoc camera; if it cannot start, photos go through your phone's camera app. If you turn on the app lock, Android checks your fingerprint or face: CasaDoc only learns whether unlocking succeeded. The same goes for the vault.

Your documents may contain sensitive information, including about health, if you put it there. The app shows it like any other text: it does not analyze it, derive anything from it or send it to us.

## Servers and cloud services

If you wish, you can add connections to your own servers (WebDAV, SFTP, shared network folders, S3-compatible storage) and to Google Drive, Dropbox and OneDrive.

- **What is transferred.** Sign-in details, lists of files and folders, and the files you open, upload, edit, move or delete. They travel between your phone and the server or service you chose.
- **Sign-in details.** Passwords, keys and authorizations are stored only on your phone, encrypted with a key kept by Android. You sign in to Google Drive, Dropbox and OneDrive in your browser, on their own page: CasaDoc never sees your password and only receives an authorization.
- **Protection.** Connections to Google Drive, Dropbox and OneDrive are always encrypted. With your own server, encryption depends on how it is set up: if the address starts with `http://`, the app warns you that data travels unprotected.
- **Copies.** To open a remote file, the app may keep a temporary copy on your phone, and it keeps previews of the files it shows in its cache.
- **Removing a connection.** Removing a connection erases its sign-in details from your phone. The files on the server stay there. You can also revoke the authorization in your Google, Dropbox or Microsoft account settings.

The server or service you chose handles data under its own privacy policy.

**Google Drive.** CasaDoc uses data received from Google Drive only to show and manage your files, when you ask it to. It does not transfer that data to others except at your request, does not use it for advertising or to train artificial intelligence models, and no person reads it. CasaDoc's use of information received from Google APIs will adhere to the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the Limited Use requirements.

## From your computer

With “From your computer” your phone opens a page that can be seen in the browser of another device on the same local network. It is off until you turn it on; a notification reminds you that it is on, and you can stop it whenever you like. It stops by itself if you change network or if nobody uses it.

- **Who gets in.** Only a browser whose code you scan, a device you approve, or someone who knows the password you chose. You see who is connected, with the type of browser and its address on the network, and you can disconnect them. This information stays in the phone's memory while the page is on and is not saved.
- **What they can do from the page.** Open, download, upload, rename, move and delete the files on your phone and your documents, including those protected by the app lock, and edit texts, tables, photos, videos and audio. The phone does the work, and drafts stay there. Connections to servers can't be reached from the page. Backups can't be opened, downloaded or moved; if you renamed one, it shows in the list of the phone's files like any other file, but its contents don't come out.
- **The whole app.** The browser can also show the app as it is, to use it from another phone or a tablet: it receives the images of the screen, and touches and typed text go back to the phone. The connections to servers you added can be used from there too. What the app lock protects stays closed, and your phone's clipboard can't be read. One device at a time can use it.
- **What stays only on the phone.** The vault, the settings, the camera and the microphone can never be reached, and backups can't be made or restored from there. While the app is open on another device, the vault stays closed on the phone too.
- **What stays in the browser.** A cookie that keeps you signed in, removed when you leave, and one that lasts three minutes while waiting to be let in. The page's preferences, such as grid or list, stay until you clear the site's data. The name and location of the file you are editing and of unfinished uploads stay in the tab, and are erased when you leave or close it. The phone asks the browser not to keep the files it shows; those you download stay on that device. No cookie is used to track you.
- **Where data travels.** Directly from your phone to the other device, without going through the internet or through us.
- **Protection.** The connection is **not encrypted**: anyone on the same network can read what passes through, including the password. Use it only on a network you trust, never on public ones.
- **The password** is stored only on your phone, encrypted with a key kept by Android.

## Sample files

In the introduction and in the settings, the app offers a few sample files to try it with. They are downloaded only if you tap “Download the samples” in the introduction or “Sample files” in the settings: otherwise the app never asks for them.

The files come from GitHub, where they are published together with the app's source code. Like any website, GitHub sees your phone's IP address and handles data under its own privacy policy. The app sends nothing else: no data about you, your phone or your files, only the request for the sample files. They go into the “Samples” folder in Documents, and deleting that folder removes them.

## Cutting out photos

“Cut out” recognizes, on your phone, the subject you tap in a photo. To do that it needs a file, Google's MagicTouch model, which is not in the app: the first time, the app tells you how large it is and asks whether to download it. If you say no, nothing is downloaded.

The file comes from GitHub, which here too sees your phone's IP address and handles data under its own privacy policy. The app asks only for that file: your photos, what you tap and the result never leave your phone, neither then nor later. Once downloaded, the file stays in the app's private storage, outside backups, and cutting out also works without a connection. You can remove it in the settings, with “File for cutting out”.

## New versions of the app

Once a day CasaDoc checks whether a new version of itself is out, and tells you if there is one. It does not download or install it. You can turn this off in the settings, under “Updates”; the first check comes at least a day after installation.

- **If you installed it from Google Play,** it asks the Play Store on your phone, through a Google component that handles data under Google's privacy policy.
- **Otherwise** it asks GitHub, which like any website sees your phone's IP address and handles data under its own privacy policy. The app sends nothing else, not even the version you have.

## Document scanner

The scanner is a Google component that belongs to Google Play services, not to CasaDoc: it uses the camera itself and hands the finished pages to CasaDoc. Pages are processed on the phone. Google Play services downloads it on first use and may collect technical data about how it works, under Google's own policy. If you prefer not to use it, you can make a PDF from photos.

## Text recognition and read aloud

Text in scans and images is recognized on your phone, with a model included in the app (Google ML Kit). The parts of that library that send data have been removed.

If you choose “Hide data” on a photo, your phone looks for phone numbers, emails, IBANs, card numbers, Italian tax codes and faces, without recognizing whose they are. What it finds is only used to suggest what to cover: it isn't saved and doesn't leave your phone.

If you turn on search inside files, the app reads the text of the files on your phone and keeps an index of it in its private storage, to find them quickly. The index never leaves your phone and is deleted when you turn the search off.

Read aloud passes the text to the speech engine installed on your phone. CasaDoc only offers voices that work without a network. The speech engine is a separate app with its own privacy policy.

## Who data is shared with

Nobody, on our part. A file leaves the app only when you decide so: when you share it, open it with another app, print it, save it to a folder other apps can access, or put it on a server or cloud service. If you tap a link or an address, it opens in the browser or app you have chosen, which follows its own rules.

If you report a problem from the app, it opens GitHub in your browser with the text already written, which you can read first: nothing is sent until you send it yourself, and reports on GitHub are public. Without a GitHub account you can share the same text however you like.

## Where data is kept, and for how long

- Videos you make with “Record a video” stay on your phone in `Movies/CasaDoc`. They appear in your gallery and remain there even if you delete the project or uninstall the app. CasaDoc does not send them to anyone.
- Documents, notes and recordings from your library are kept in the app's private storage, protected by Android. They are not included in Android backups.
- What you put in the vault is encrypted on your phone. The key is kept by Android; we have neither the password nor the recovery code, and we cannot open it. If you lose access and have no recovery code, its contents are lost. To open some files the app makes a temporary unencrypted copy and deletes it when the vault closes; traces may remain in the phone's storage.
- If you make a backup from the app, the file goes where you choose. You can protect it with a password, which we do not know and cannot recover.
- If you turn on automatic backups, the app makes one by itself in the folder or connection you chose. The password is not saved: the phone keeps a key derived from it, encrypted with a key held by Android, and deletes it when you turn them off.
- Widgets show titles and text on your home screen, only if you add them.
- The app keeps its settings, your place in files, drafts of the photos, videos and audio you are editing, and temporary copies, such as thumbnails, on your phone.
- What you delete from your phone goes to the trash and is erased after the time set in the settings (30 days unless you change it). You can empty it whenever you like. What you delete from a server follows that server's rules, and the app tells you beforehand whether it can be recovered.
- The error log stays on your phone, is excluded from CasaDoc and Android backups and is shared only if you choose to share it.
- Uninstalling the app erases everything in its private storage, including sign-in details. The files on your phone stay where they are, including those in the file trash. Android may ask whether to keep the app's data: if you do, the vault's encrypted files stay too, but only the recovery code opens them.

We hold no copies of your data, so we cannot view, recover or delete it.

## Google Play

If you install the app from Google Play, Google may collect its own data about installs and crashes, according to your settings and its privacy policy. We receive it only in aggregate form or as technical error reports, without the content of your files.

## Children

The app is not directed at children and does not collect anyone's data, including theirs.

## Changes

If this policy changes, the new version will be published at this address with an updated date.

## Contact

For privacy questions: https://github.com/maxeo/casadoc/issues
Reports there are public: please do not include personal data.
