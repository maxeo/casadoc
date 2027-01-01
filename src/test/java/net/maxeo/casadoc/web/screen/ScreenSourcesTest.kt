package net.maxeo.casadoc.web.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Le porte chiuse a chi guarda l'app da un browser, controllate sui sorgenti: chi aggiunge un pezzo che non passa da lì cade qui, e deve pensarci.
 * Gli elenchi di nomi sono chiusi apposta.
 */
class ScreenSourcesTest {
    private val root = File("src/main/java/net/maxeo/casadoc")
    private val sources = root.walk().filter { it.extension == "kt" }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }
    private fun using(what: String) = Regex(what).let { r -> sources.filterValues(r::containsMatchIn).keys.sorted() }

    /** Cassaforte, impostazioni, copie di sicurezza, «Dal computer», collegamenti di rete: ogni pezzo di schermata vuole il lasciapassare, che nasce solo da una finestra del telefono. */
    @Test fun reservedScreensAskForThePass() {
        val places = listOf("ui/vault/", "ui/backup/", "ui/web/", "ui/settings/", "ui/developer/", "ui/cloud/", "ui/SettingsScreen.kt", "ui/lock/LockSettings.kt")
        // pezzi senza contenuto, usati anche altrove
        val free = setOf(
            // in ui/cloud, i pezzi del modulo e delle finestre che stanno dentro a quelle schermate
            "Fields", "Field", "KeyFile", "Fingerprint", "FingerprintDialog", "RemoteCard", "Trouble", "RenameDialog", "DeleteDialog",
            // il percorso, che c'è anche nel selettore del telefono
            "PathBar",
            "SettingsButton", "SettingsDivider", "Version", "Toggle", "Choice",
            // chi modifica che cosa: la domanda la deve vedere anche chi guarda
            "HandDialogs")
        val composable = Regex("""@Composable\s+(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:private|internal|public|inline|override)\s+)*fun\s+(?:<[^>]+>\s+)?(?:(\w+)\.)?(\w+)\(""")
        for (place in places) {
            val found = sources.filterKeys { it.startsWith(place) }.flatMap { (file, text) -> composable.findAll(text).map { Triple(file, it.groupValues[1], it.groupValues[2]) } }
            assertTrue(place, found.any { it.second == "Reserved" })
            assertEquals(place, emptyList<Any>(), found.filter { (_, on, name) -> on != "Reserved" && name !in free && name.first().isUpperCase() })
        }
    }

    @Test fun thePassIsMadeOnlyByTheWindowsOfThePhone() {
        assertEquals(listOf("MainActivity.kt", "widget/WidgetActivity.kt", "widget/WidgetReceiver.kt"), using("""(?<![\w.])Reserved\("""))
        assertEquals(listOf("MainActivity.kt"), using("""LocalReserved provides"""))
        // né un'attività finta, da cui farlo nascere
        assertEquals(emptyList<String>(), sources.filterKeys { it.startsWith("web/") }.filterValues { "LocalActivity provides" in it || Regex(""":\s*(Component)?Activity\(""").containsMatchIn(it) }.keys.toList())
    }

    @Test fun cameraAndMicrophoneAskForThePass() {
        // chi le accende davvero: sta dietro a un costruttore o a un metodo che chiede il lasciapassare
        assertEquals(listOf("audio/VoiceRecorder.kt", "camera/Microphones.kt"), using("""(?<!\.)\bAudioRecord(\.Builder)?\("""))
        assertEquals(listOf("audio/RecordingService.kt", "camera/Recording.kt"), using("""(?<![.\w])MediaRecorder\("""))
        assertEquals(listOf("camera/CameraSession.kt", "camera/FrameCamera.kt"), using("""\bmanager\.openCamera\("""))
        for (file in listOf("audio/VoiceRecorder.kt", "camera/Microphones.kt", "camera/CameraSession.kt", "camera/FrameCamera.kt", "camera/CameraEngine.kt", "camera/Recording.kt"))
            assertTrue(file, Regex("""class ${file.substringAfterLast('/').removeSuffix(".kt")}\([^{]*\breserved: Reserved\b""").containsMatchIn(sources.getValue(file)))
        // il servizio lo accende solo Recordings
        assertEquals(listOf("audio/RecordingService.kt", "audio/Recordings.kt"), using("""RecordingService::class"""))
        // e ogni comando lo chiede, non solo il primo: riprendere una registrazione in pausa riaccende il microfono
        val recordings = sources.getValue("audio/Recordings.kt").substringAfter("\nclass Recordings(").substringBefore("// ---------------------------------------------------------------- dal servizio")
        val commands = Regex("""\n    (?:suspend )?fun (\w+)\(([^{=]*)""").findAll(recordings).associate { it.groupValues[1] to it.groupValues[2] }
        assertEquals(setOf("start", "togglePause", "stop", "named"), commands.keys)
        for ((name, asked) in commands) assertTrue(name, "reserved: Reserved" in asked)
    }

    /** Ogni chiave della cassaforte nasce in OpenVault, che prima chiede se lo schermo è acceso. */
    @Test fun noVaultOpensMeanwhile() {
        assertTrue(Regex("""init \{\s*try \{\s*ScreenBar\.check\(\)""").containsMatchIn(sources.getValue("vault/OpenVault.kt")))
        // e una nata un attimo prima non arriva a essere quella aperta
        val vault = sources.getValue("vault/Vault.kt")
        assertTrue(Regex("""private fun opened\(x: OpenVault\) \{[^}]*ScreenBar\.check\(\)[\s\S]*?open = held\.put\(x\)""").containsMatchIn(vault))
        assertEquals(1, Regex("""held\.put\(""").findAll(vault).count())
    }

    /** Una Dialog di Android sullo schermo del browser fa cadere l'app: le finestre si prendono da ui/window, che sul telefono dà quelle di sempre. */
    @Test fun windowsComeFromOnePlace() {
        assertEquals(listOf("ui/window/FlatWindows.kt"), using("""androidx\.compose\.(material3\.(AlertDialog|BasicAlertDialog|ModalBottomSheet|DatePickerDialog|TimePickerDialog)|ui\.window\.Dialog)\b"""))
        val own = Regex("""(?<![\w.])(AlertDialog|BasicAlertDialog|ModalBottomSheet|Dialog)\(""")
        for ((file, text) in sources) if (file != "ui/window/FlatWindows.kt") for (name in own.findAll(text).map { it.groupValues[1] }.toSet())
            assertTrue("$file: $name", "import net.maxeo.casadoc.ui.window.$name\n" in text || "import net.maxeo.casadoc.ui.window.*\n" in text)
        assertEquals(listOf("web/screen/ScreenWindow.kt"), using("""android\.app\.(AlertDialog|Dialog|Presentation|DatePickerDialog|TimePickerDialog)\b"""))
    }

    /** Che cosa si vede dei file del telefono lo dice un posto solo, per la pagina e per l'app mandata a un browser. */
    @Test fun filesAreSeenThroughOnePlace() {
        assertEquals(listOf("AppViewModel.kt", "backup/BackupHeader.kt", "web/DocumentShelf.kt", "web/Visible.kt"), using("""\bisBackup\((head|b|b\.copyOf.*)\)"""))
        assertEquals(listOf("CasadocApp.kt", "web/PhoneShelf.kt"), using("""(?<!class )\bVisible\("""))
        // ogni elenco che arriva alla schermata File passa dal filtro
        val files = sources.getValue("ui/files/FilesViewModel.kt")
        for (source in listOf("storage\\.of", "storage\\.old", "storage\\.first", "FileSearch\\.largest")) for (m in Regex(source + "\\(").findAll(files))
            assertTrue("$source non filtrato", "fitting(" in files.substring(files.lastIndexOf('\n', m.range.first), m.range.first))
        // e ogni lavoro controlla prima quello che tocca
        for (name in listOf("transfer(c: Clipboard, folder", "newFolder(", "rename(", "trash(files", "deleteForever(", "compress(files: List<File>, name", "extract(")) {
            val at = files.indexOf("fun $name").also { assertTrue(name, it > 0) }
            assertTrue(name, "visible?." in files.substring(at, files.indexOf("\n    }\n", at)))
        }
    }

    /** I collegamenti di rete da un browser non ci sono: nasce senza chi li apre, e nessun altro li usa per conto suo. */
    @Test fun networkPlacesAreOnlyOnThePhone() {
        assertEquals(listOf("ui/files/FilesViewModel.kt"), using("""(?<!class )\bRemoteFiles\("""))
        assertTrue("val remote = if (viewer == null) RemoteFiles(" in sources.getValue("ui/files/FilesViewModel.kt"))
        assertEquals(listOf("ui/cloud/RemoteFiles.kt"), using("""(?<!class )\bRemoteForm\("""))
        assertEquals(listOf("backup/auto/AutoBackups.kt", "edit/EditStore.kt", "media/LocalPlayer.kt", "ui/backup/AutoBackupPanel.kt", "ui/cloud/RemoteFiles.kt", "ui/cloud/RemoteForm.kt", "ui/files/Choosing.kt", "ui/files/Delivery.kt"),
            using("""\.remotes\b(?!\()"""))
    }

    /** Quello che il telefono ha avviato non si comanda da un browser: le operazioni e l'ascolto si chiedono alla propria finestra, non all'app. */
    @Test fun whatRunsBelongsToItsWindow() {
        // gli avvisi e i comandi delle operazioni: pezzi che ci sono solo sul telefono, o il sito
        assertEquals(listOf("backup/Backups.kt", "backup/auto/AutoBackups.kt", "ui/cloud/RemoteForm.kt", "webedit/SoundSeat.kt", "webedit/VideoSeat.kt"),
            using("""\bapp\.files(\.|::)(say|start|alongside|cancel|ask|question|messages|away)\b"""))
        // chi le prende tutte insieme: le facciate, il telefono e la sua notifica
        assertEquals(listOf("AppViewModel.kt", "ui/apps/AppsViewModel.kt", "ui/cloud/RemoteFiles.kt", "ui/files/FilesViewModel.kt"), using("""\bapp\.files\b(?!\.|::)"""))
        for (file in listOf("AppViewModel.kt", "ui/apps/AppsViewModel.kt", "ui/files/FilesViewModel.kt")) assertTrue(file, "WindowJobs(app.files, viewer, viewModelScope)" in sources.getValue(file))
        assertEquals(listOf("ui/files/FileService.kt"), using("""as CasadocApp\)\.files\b"""))
        // l'ascolto: il telefono, i suoi widget, il blocco, la Cassaforte, e chi pulisce la cache, che guarda solo che cosa si ascolta
        assertEquals(listOf("CacheTraces.kt", "MainActivity.kt", "VaultItems.kt", "VaultTransfers.kt", "audio/Recordings.kt", "audio/WindowSound.kt", "backup/BackupSettings.kt", "lock/AppLock.kt", "widget/WidgetActivity.kt", "widget/Widgets.kt"),
            using("""\bapp\.(player|fileAudio|speech|books)\b"""))
        assertEquals(listOf("audio/FilePlaybackService.kt", "audio/PlaybackService.kt", "audio/SpeechSession.kt"), using("""as (net\.maxeo\.casadoc\.)?CasadocApp\)\.(player|fileAudio|speech|books)\b"""))
        assertEquals(listOf("CasadocApp.kt", "audio/WindowSound.kt"), using("""(?<!class )\b(AudioPlayer|FileAudioPlayer|SpeechReader)\("""))
        // l'audio che si sta salvando: dove si vede, da un browser non c'è
        assertTrue(Regex("""fun AudioExportProgress\([^{]*\{\s*(//.*\s*)?if \(LocalContext\.current\.viewer\(\) != null\) return""").containsMatchIn(sources.getValue("ui/SaveAsAudio.kt")))
        // gli aggiornamenti li chiede e li mostra solo il telefono
        for ((file, text) in sources) if ("model.app.updates" in text) assertTrue(file, "reserved" in text || "Reserved" in text)
    }

    /** Quello che è a metà sul telefono da un browser non si riprende e non si butta: ogni finestra chiede il suo posto a WindowDrafts. */
    @Test fun draftsBelongToTheirWindow() {
        assertEquals(emptyList<String>(), using("""File\(app\.filesDir, "(draft|collage|shots/pages)"""))
        for (file in listOf("FileEditing.kt", "OfficeEditing.kt", "PhotoPdfMaking.kt", "CollageMaking.kt")) assertTrue(file, "drafts.file(" in sources.getValue(file))
        assertTrue("if (model.viewer == null) recover()" in sources.getValue("CameraMaking.kt"))
        for (file in listOf("PhotoEditor.kt", "VideoEditor.kt")) assertTrue(file, Regex("""if \(model\.viewer == null\) "[\w-]+" else "[\w-]+-screen"""").containsMatchIn(sources.getValue(file)))
    }

    /** Gli appunti del telefono: li scrive copyText, che per chi guarda non ci passa, e li sorveglia la cassaforte. */
    @Test fun theClipboardHasOneDoor() {
        assertEquals(listOf("ui/Viewer.kt", "ui/vault/VaultItemsScreen.kt", "ui/window/FlatWindows.kt", "web/screen/ScreenWindow.kt"), using("""\bClipboardManager\b|CLIPBOARD_SERVICE|\bLocalClipboard\b"""))
    }

    /** Un'altra app si apre dal contesto della schermata, che nel browser rifiuta; quello dell'app non rifiuta. */
    @Test fun otherAppsOpenFromTheScreen() {
        assertEquals(listOf("ui/AppPackage.kt", "ui/apps/AppsViewModel.kt"), using("""\bapp\.startActivity\("""))
        for (file in using("""\bapp\.startActivity\(""")) assertTrue(file, "viewer" in sources.getValue(file))
    }

    /** Il telefono sbloccato non apre a chi guarda: le schermate che vede anche lui chiedono al blocco della loro finestra. */
    @Test fun screensAskTheLockOfTheirWindow() {
        assertEquals(listOf("VaultFlow.kt", "audio/AudioPlayer.kt", "audio/FileAudioPlayer.kt", "audio/SpeechReader.kt", "backup/Backups.kt", "ui/files/FileJobs.kt", "ui/lock/LockGate.kt", "ui/web/WebAccessScreen.kt", "widget/WidgetDrawing.kt"),
            using("""\bapp\.lock\.(engaged|ask|asked)\b"""))
    }
}
