package net.maxeo.casadoc.backup

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.MadeFiles
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.VaultKit
import net.maxeo.casadoc.vault.VaultPlace
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.MadePhoto
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Random

/** I progetti dell'editor video in una copia: vanno, tornano uguali, e quello che resta fuori si sa. */
class ProjectBackupTest {
    @get:Rule val temp = TemporaryFolder()
    private var count = 0

    /** Un telefono inventato: [files] è la cartella dell'app, e in [gallery] ci sono i filmati. */
    private inner class Phone(val files: File = temp.newFolder("phone${count++}"), free: () -> Long = { 1L shl 40 }) {
        val library = Library(File(files, "library").also { it.mkdirs() }, freeSpace = free, projects = ProjectPlace(files))
        val projects = VideoProjects(File(files, "video-projects"))
        val source get() = LibraryBackup(library, BackupContents(true), "prova")

        fun voice(name: String, content: String) = File(files, "shots/voice/$name").apply { parentFile!!.mkdirs(); writeText(content) }
        fun made(name: String, content: String) = File(files, "shots/made/$name").apply { parentFile!!.mkdirs(); writeText(content) }
        fun document(name: String, content: String) = library.file(library.createFile(content.byteInputStream(), name, null))!!
        fun copy(password: String? = null) = ByteArrayOutputStream().also { source.write(it, password?.let(BackupKey::of)) { _, _ -> } }.toByteArray()
        fun plan(data: ByteArray, password: String? = null) = library.planRestore(data.inputStream(), password, true)
        fun bring(data: ByteArray, password: String? = null, step: () -> Unit = {}) = plan(data, password).also { library.restoreBackup(data.inputStream(), password, it, step) }
        fun json(id: String) = File(files, "video-projects/$id.json")
        fun tree() = files.walkTopDown().filter { it.isFile && ".temp" !in it.path }.associate { it.relativeTo(files).invariantSeparatorsPath to shaOf(it) }

        /** I montaggi, coi file detti per nome e contenuto. */
        fun view() = projects.list().map { p -> p.copy(id = "", changed = 0).withFiles { File(if (it.isFile) it.readText() else "manca") } }.sortedBy { it.name }
    }

    private val gallery by lazy { temp.newFolder("gallery") }
    private fun film(name: String) = File(gallery, name).apply { if (!exists()) writeText("filmato $name") }
    private fun clip(file: File, id: String = VideoProjects.newId()) = Clip(id, file, 0, 3_000_000)
    private fun Phone.make(name: String, vararg files: File, voice: File? = null) = projects.create(name, files.map { clip(it) }).let { p ->
        if (voice == null) p else projects.save(p.copy(sounds = listOf(Sound("s", voice, 0, 0, 1_000_000, recorded = true))))
    }

    /** Un progetto con un fermo immagine fatto dall'editor, e una voce che si chiama allo stesso modo. */
    private fun Phone.fillMade() = make("Fermo", film("a.mp4"), made("uno.jpg", "un fermo"), voice = voice("uno.jpg", "una voce"))
    /** Una foto del telefono cambiata nell'editor avanzato: il risultato e i livelli sono del progetto, quella di partenza resta dov'è. */
    @Test fun editedPhotosGoAndComeBack() {
        val from = Phone()
        val clip = clip(from.made("fatta.jpg", "risultato")).copy(still = true, made = MadePhoto(film("mare.jpg"), from.made("fatta.ora", "livelli")))
        val p = from.projects.create("Foto", listOf(clip))
        val data = from.copy()
        val to = Phone()
        to.bring(data)
        val back = to.projects.load(p.id)!!.clips.single()
        assertEquals(film("mare.jpg"), back.made!!.original)
        assertEquals("risultato" to "livelli", back.file.readText() to back.made!!.layers.readText())
        assertTrue(back.made!!.layers.startsWith(to.files))
        assertTrue(to.bring(data).nothing)
        assertTrue(from.plan(to.copy()).nothing)
    }

    private fun problem(block: () -> Unit) = assertThrows(BackupException::class.java) { block() }.problem

    /** Un filmato del telefono, un documento e una voce rimasta nell'app. */
    private fun Phone.fill() = make("Vacanze «2026»", film("a.mp4"), document("mare.mp4", "documento"), voice = voice("Voce.m4a", "la mia voce")).also { make("Altro", film("b.mp4")) }

    @Test fun backTheSameTwice() {
        for (password in listOf(null, "gabbiano")) {
            val from = Phone()
            val p = from.fill()
            val data = from.copy(password)
            assertEquals(3, data[8].toInt())
            val to = Phone()
            val plan = to.bring(data, password)
            assertEquals(listOf(2, 0, 0), plan.projects.run { listOf(added, present, missing) })
            assertEquals(from.view(), to.view())
            assertFalse("manca" in to.view().toString())
            // il filmato resta dov'è, la voce e il documento sono di qui
            val back = to.projects.load(p.id)!!
            assertEquals(p.changed, back.changed)
            assertEquals(film("a.mp4"), back.clips[0].file)
            assertTrue(back.clips[1].file.startsWith(to.files) && back.sounds[0].file.startsWith(to.files))
            val before = to.tree()
            val again = to.bring(data, password)
            assertTrue(again.nothing)
            assertEquals(2, again.projects.present)
            assertEquals(before, to.tree())
            // e la copia di quello che è tornato non aggiunge niente a chi l'aveva fatta
            assertTrue(from.plan(to.copy()).nothing)
        }
    }

    /** Con la stessa cartella dell'app, com'è su due telefoni, il file del progetto torna byte per byte. */
    @Test fun byteForByte() {
        val phone = Phone()
        phone.fill()
        val before = phone.tree().filterKeys { !it.endsWith(".json") || it.startsWith("video-projects") }
        val data = phone.copy()
        phone.files.listFiles()!!.forEach { it.deleteRecursively() }
        val new = Phone(phone.files)
        new.bring(data)
        assertEquals(before, new.tree().filterKeys { it in before })
        assertEquals(before.size, new.tree().keys.count { !it.endsWith(".json") || it.startsWith("video-projects") })
    }

    /** Un file fatto dall'editor è solo del progetto: va e torna con lui, come una voce. */
    @Test fun madeFilesGoAndComeBack() {
        for (password in listOf(null, "gabbiano")) {
            val from = Phone()
            val p = from.fillMade()
            val data = from.copy(password)
            assertEquals("la 0.4.13 deve fermarsi all'intestazione", 4, data[8].toInt())
            val to = Phone()
            val plan = to.bring(data, password)
            assertEquals(listOf(1, 0, 0), plan.projects.run { listOf(added, present, missing) })
            assertEquals(from.view(), to.view())
            val back = to.projects.load(p.id)!!
            assertEquals(File(to.files, "shots/made/uno.jpg"), back.clips[1].file)
            assertEquals("un fermo", back.clips[1].file.readText())
            assertEquals("una voce", back.sounds[0].file.readText())
            assertTrue(to.bring(data, password).nothing)
            assertTrue(from.plan(to.copy()).nothing)
        }
        // con la stessa cartella dell'app torna byte per byte
        val phone = Phone()
        phone.fillMade()
        val before = phone.tree().filterKeys { !it.startsWith("library") }
        val data = phone.copy()
        phone.files.listFiles()!!.forEach { it.deleteRecursively() }
        val new = Phone(phone.files)
        new.bring(data)
        assertEquals(before, new.tree().filterKeys { !it.startsWith("library") })
    }

    /** Un nome già preso da un'altra immagine ne prende un altro, e il montaggio lo segue; quella di qui non cambia. */
    @Test fun aMadeFileNeverReplacesAnother() {
        val phone = Phone()
        val p = phone.fillMade()
        val data = phone.copy()
        phone.made("uno.jpg", "un altro fermo")
        assertEquals(1, phone.bring(data).projects.added)
        assertEquals("un altro fermo", File(phone.files, "shots/made/uno.jpg").readText())
        val back = phone.projects.list().single { it.id != p.id }
        assertEquals("un fermo", back.clips[1].file.readText())
        assertEquals("jpg", back.clips[1].file.extension)
        assertEquals("shots/made", back.clips[1].file.parentFile!!.relativeTo(phone.files).invariantSeparatorsPath)
        assertTrue(phone.bring(data).nothing)
    }

    /** Conta nella misura e nell'impronta della copia: cambiarla vuol dire rifarla. */
    @Test fun madeFilesAreMeasured() {
        val phone = Phone()
        phone.fillMade()
        val before = phone.library.backupSize(true).projects
        assertEquals(listOf(3, 1), listOf(before.files, before.outside))
        val print = phone.source.print()
        phone.made("uno.jpg", "un fermo più lungo")
        assertEquals(before.bytes + "un fermo più lungo".toByteArray().size - "un fermo".length, phone.library.backupSize(true).projects.bytes)
        assertNotEquals(print, phone.source.print())
        // persa: la copia si fa lo stesso, e chi ripristina lo sa
        File(phone.files, "shots/made/uno.jpg").delete()
        assertEquals(1, Phone().bring(phone.copy()).projects.missing)
    }

    /** L'app muore a ogni passo del ripristino: riaprendola si finisce, e la pulizia in mezzo non toglie i file dei progetti che devono ancora arrivare. */
    @Test fun tidyingNeverRunsBetweenFilesAndProjects() {
        val from = Phone()
        from.fillMade()
        val data = from.copy()
        var stop = 0
        while (true) {
            val to = Phone()
            var n = 0
            val done = runCatching { to.bring(data) { if (n++ >= stop) throw IllegalStateException("morta") } }.isSuccess
            MadeFiles(to.library).tidy()
            val again = Phone(to.files)
            MadeFiles(again.library).tidy()
            assertEquals("passo $stop", from.view(), again.view())
            if (done) break
            stop++
        }
        assertTrue(stop > 2)
    }

    /** Una copia di una versione dopo di questa si rifiuta tutta, dicendo di aggiornare: niente torna a metà. */
    @Test fun aNewerProjectAsksForAnUpdate() {
        val p = bytes(VideoProject("abc", "x", listOf(clip(film("a.mp4"), "c")))).decodeToString()
        fun data(needs: String) = hostile(4) { project("abc", "/x"); put(PROJECT, p.replaceFirst("{", "{\"needs\": $needs,").toByteArray()); itemEnd() }
        val to = Phone()
        assertEquals(BackupProblem.NEWER, problem { to.bring(data("""["montaggio-2", "montaggio-3"]""")) })
        assertEquals(BackupProblem.DAMAGED, problem { to.bring(data("3")) })
        assertEquals(emptyMap<String, String>(), to.tree())
        assertEquals(1, to.bring(data("""["montaggio-2"]""")).projects.added)
        assertEquals(BackupProblem.NEWER, problem { to.plan(from5()) })
    }

    private fun from5() = Phone().also { it.fillMade() }.copy().also { it[8] = 5 }

    @Test fun differentOnesStayBeside() {
        val phone = Phone()
        val p = phone.fill()
        val data = phone.copy()
        phone.projects.save(p.copy(name = "Vacanze", clips = p.clips.take(1)))
        phone.voice("Voce.m4a", "un'altra voce")
        val mine = phone.json(p.id).readBytes()
        assertEquals(1, phone.bring(data).projects.added)
        assertArrayEquals(mine, phone.json(p.id).readBytes())
        assertEquals("un'altra voce", File(phone.files, "shots/voice/Voce.m4a").readText())
        val back = phone.projects.list().single { it.name == "Vacanze «2026»" }
        assertNotEquals(p.id, back.id)
        assertEquals("la mia voce", back.sounds[0].file.readText())
        assertTrue(phone.bring(data).nothing)
        assertEquals(3, phone.projects.list().size)
    }

    @Test fun twoEqualOnesAreTwo() {
        val from = Phone()
        val voice = from.voice("Voce.m4a", "voce")
        val p = from.make("Uguali", film("a.mp4"), voice = voice)
        from.projects.save(p.copy(id = VideoProjects.newId()))
        val to = Phone()
        val data = from.copy()
        assertEquals(2, to.bring(data).projects.added)
        assertEquals(from.view(), to.view())
        assertEquals("la voce in comune torna una volta sola", listOf("Voce.m4a"), File(to.files, "shots/voice").list()!!.toList())
        assertTrue(to.bring(data).nothing)
        // un altro id, lo stesso montaggio: c'è già
        to.json(p.id).delete()
        to.projects.save(p.copy(id = "abc", sounds = p.sounds.map { it.copy(file = File(to.files, "shots/voice/Voce.m4a")) }))
        assertTrue(to.bring(data).nothing)
    }

    @Test fun missingFilesAreCountedAndTheProjectStays() {
        val from = Phone()
        val lost = film("perso.mp4")
        val p = from.make("Uno", film("a.mp4"), lost, voice = from.voice("Voce.m4a", "voce"))
        from.make("Due", lost)
        val data = from.copy()
        assertTrue(lost.delete())
        val to = Phone()
        assertEquals(1, to.bring(data).projects.missing)
        assertEquals(lost, to.projects.load(p.id)!!.clips[1].file)
        assertTrue(to.bring(data).nothing)
        // già persa quando si copia: resta un posto vuoto, anche se qui c'è un file con quel nome
        File(from.files, "shots/voice/Voce.m4a").delete()
        val other = Phone()
        other.voice("Voce.m4a", "di un altro")
        val again = from.copy()
        assertEquals(2, other.bring(again).projects.missing)
        assertFalse(other.projects.load(p.id)!!.sounds[0].file.exists())
        assertTrue(other.bring(again).nothing)
    }

    @Test fun whatIsOutsideIsMeasured() {
        val phone = Phone()
        assertEquals(0, phone.library.backupSize(true).projects.count)
        phone.fill()
        phone.make("Terzo", film("a.mp4"), File(gallery, "mai esistito.mp4"))
        val size = phone.library.backupSize(true)
        assertEquals(3, size.projects.count)
        assertEquals(2, size.projects.outside)
        assertEquals(film("a.mp4").length() + film("b.mp4").length(), size.projects.outsideBytes)
        assertEquals(phone.json("x").parentFile!!.listFiles()!!.sumOf { it.length() } + "la mia voce".length, size.projects.bytes)
        assertTrue(phone.copy().size <= size.whole)
    }

    /** Un documento uscito dalla libreria può essere in cassaforte: il suo nome non deve finire nella copia, e nemmeno quello di un file di passaggio. */
    @Test fun noNamesOfWhatIsGone() {
        val phone = Phone()
        val secret = phone.document("zafferano.mp4", "x")
        val p = phone.make("Montaggio", secret, File("/data/user/0/net.maxeo.casadoc/cache/share/zafferano.mp4"), film("a.mp4"), File(phone.files, "video-projects/missing/abc/cercami.mp4"))
        assertTrue("zafferano" in phone.copy().decodeToString())
        // nel cestino può tornare, e allora il progetto lo ritrova
        val id = phone.library.idOf(secret)!!
        phone.library.delete(id)
        assertFalse(phone.library.has(id))
        phone.library.trash.deleteRecursively()
        val data = phone.copy()
        assertFalse("zafferano" in data.decodeToString())
        assertTrue("cercami.mp4" in data.decodeToString())
        val to = Phone()
        assertEquals(3, to.bring(data).projects.missing)
        assertEquals(film("a.mp4"), to.projects.load(p.id)!!.clips[2].file)
        assertEquals("cercami.mp4", to.projects.load(p.id)!!.clips[3].file.name)
        assertTrue(to.bring(data).nothing)
        assertTrue("è lo stesso di chi l'ha fatta", phone.bring(data).nothing)
    }

    /** Con una cassaforte vera: quello che c'è dentro resta cifrato, anche se un progetto lo usava, e tornano tutti e due. */
    @Test fun togetherWithTheVault() {
        val kit = VaultKit(temp.newFolder("kit"))
        fun library(k: VaultKit) = Library(File(k.root, "library"), vaults = VaultPlace(k.vaults, k.disk), projects = ProjectPlace(k.root))
        val lib = library(kit)
        val projects = VideoProjects(File(kit.root, "video-projects"))
        val id = lib.createFile("contenuto zafferano".byteInputStream(), "zafferano.mp4", null)
        projects.create("Montaggio", listOf(clip(film("a.mp4")), clip(lib.file(id)!!)))
        kit.create(code = RecoveryCode.create()).use { v -> kit.moves(v.folder).moveIn(v.store, id, null, Progress()) }
        assertFalse(lib.has(id))
        val data = ByteArrayOutputStream().also { lib.writeBackup(it, null, BackupContents(true), "prova") { _, _ -> } }.toByteArray()
        assertEquals(3, data[8].toInt())
        assertFalse("zafferano" in data.toString(Charsets.ISO_8859_1))
        val to = VaultKit(temp.newFolder("altro"))
        val plan = library(to).planRestore(data.inputStream(), null, true)
        library(to).restoreBackup(data.inputStream(), null, plan)
        assertEquals(1, plan.projects.missing)
        assertEquals(VaultKit.picture(kit.folder.items), VaultKit.picture(to.folder.items))
        assertEquals("Montaggio", VideoProjects(File(to.root, "video-projects")).list().single().name)
        assertTrue(library(to).planRestore(data.inputStream(), null, true).nothing)
    }

    @Test fun withoutProjectsNothingChanges() {
        val phone = Phone()
        phone.document("a.txt", "a")
        val print = phone.source.print()
        assertEquals(1, phone.copy()[8].toInt())
        assertEquals(LibraryBackup(Library(File(phone.files, "library")), BackupContents(true), "prova").print(), print)
        // un file che non è un progetto non conta
        File(phone.files, "video-projects").mkdirs()
        phone.json("rotto").writeText("{")
        assertEquals(1, phone.copy()[8].toInt())
        assertEquals(print, phone.source.print())
    }

    @Test fun thePrintFollowsProjectsAndVoices() {
        val phone = Phone()
        val p = phone.fill()
        val prints = ArrayList<String>()
        fun changed(what: String, yes: Boolean = true) = phone.source.print().let { now ->
            assertEquals(now, phone.source.print())
            if (prints.isNotEmpty()) assertEquals(what, yes, now != prints.last())
            prints += now
        }
        changed("prima")
        film("a.mp4").writeText("il filmato del telefono non c'entra")
        phone.voice("in corso.m4a", "non è di nessun progetto")
        changed("cose d'altri", false)
        phone.projects.save(p.copy(name = "Vacanze lunghe"))
        changed("rinominato")
        phone.voice("Voce.m4a", "rifatta, più lunga")
        changed("voce")
        phone.projects.delete(p.id)
        changed("eliminato")
    }

    private class Crash : RuntimeException()

    @Test fun interruptedAnywhere() {
        val from = Phone()
        from.fill()
        val data = from.copy()
        val to = Phone().apply { make("Mio", film("c.mp4")) }
        val before = to.tree()
        val plan = to.plan(data)
        for (at in 0..data.size step 97) {
            val dying = object : InputStream() {
                val input = data.inputStream()
                override fun read() = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int = (at - (data.size - input.available())).let { if (it <= 0) throw Crash() else input.read(b, off, minOf(len, it)) }
            }
            if (at < data.size) assertThrows(Crash::class.java) { to.library.restoreBackup(dying, null, plan) }
            assertEquals(before, to.tree())
        }
        for (at in 0 until data.size step 61) assertThrows(BackupException::class.java) { to.plan(data.copyOf(at)) }
        // negli spostamenti finali si arriva in fondo al prossimo avvio
        var steps = 0
        Phone().bring(data) { steps++ }
        for (stop in 1..steps) {
            val files = temp.newFolder()
            var n = 0
            assertThrows(Crash::class.java) { Phone(files).bring(data) { if (++n == stop) throw Crash() } }
            val again = Phone(files)
            again.library.list()
            assertEquals("fermato al passo $stop", from.view(), again.view())
            assertFalse(File(files, "library/restored").exists())
            assertTrue(again.plan(data).nothing)
        }
    }

    @Test fun noSpaceNoChange() {
        val from = Phone()
        from.make("Uno", film("a.mp4"), voice = from.voice("Voce.m4a", "").apply { writeBytes(ByteArray(900_000).also { Random(1).nextBytes(it) }) })
        val data = from.copy()
        var free = 1L shl 40
        val to = Phone(free = { free })
        val plan = to.plan(data)
        free = (64L * 1024 + 500) * 1024
        assertThrows(StorageException::class.java) { to.library.restoreBackup(data.inputStream(), null, plan) }
        assertEquals(emptyMap<String, String>(), to.tree())
        free = 1L shl 40
        to.library.restoreBackup(data.inputStream(), null, plan)
        assertEquals(from.view(), to.view())
    }

    @Test fun changedBetweenTheTwoReadings() {
        val from = Phone()
        val p = from.fill()
        val data = from.copy()
        val plan = from.plan(from.also { it.make("Terzo", film("a.mp4")) }.copy())
        assertTrue(plan.nothing)
        val to = Phone()
        to.bring(data)
        to.json(p.id).delete()
        val half = to.plan(data)
        to.projects.list().single().let { to.projects.save(it.copy(name = "Rinominato")) }
        assertEquals(BackupProblem.CHANGED, problem { to.library.restoreBackup(data.inputStream(), null, half) })
        assertEquals(1, to.projects.list().size)
    }

    // ---------------------------------------------------------------- copie scritte da altri

    private fun hostile(version: Int = 3, write: RecordWriter.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val chunks = ChunkOutput(out, BackupHeader.create(null, version), null)
        RecordWriter(chunks).run {
            json(Record.ABOUT, JsonObject())
            write()
            end()
        }
        chunks.finish()
        return out.toByteArray()
    }

    private fun RecordWriter.put(path: String, data: ByteArray = byteArrayOf(1)) = file(path, data.size.toLong(), data.inputStream()) { }
    private fun bytes(p: VideoProject) = net.maxeo.casadoc.format.Json.write(VideoProjects.write(p)).toByteArray()

    @Test fun hostileContent() {
        val good = bytes(VideoProject("abc", "x", listOf(clip(film("a.mp4"), "c"))))
        fun bad(what: String, version: Int = 3, write: RecordWriter.() -> Unit) {
            val to = Phone()
            assertEquals(what, BackupProblem.DAMAGED, problem { to.bring(hostile(version, write)) })
            assertEquals(what, emptyMap<String, String>(), to.tree())
        }
        assertEquals(1, Phone().bring(hostile { project("abc", "/data/x"); put(PROJECT, good); itemEnd() }).projects.added)
        bad("in una versione che non li conosce", 2) { project("abc", "/x"); put(PROJECT, good); itemEnd() }
        bad("due volte") { repeat(2) { project("abc", "/x"); put(PROJECT, good); itemEnd() } }
        bad("senza montaggio") { project("abc", "/x"); put("shots/voice/a.m4a"); itemEnd() }
        bad("un altro id") { project("abd", "/x"); put(PROJECT, good); itemEnd() }
        bad("non è un progetto") { project("abc", "/x"); put(PROJECT); itemEnd() }
        bad("un file fatto dall'editor, in una versione che non li conosce") { project("abc", "/x"); put(PROJECT, good); put("shots/made/a.jpg"); itemEnd() }
        for (path in listOf("shots/made/a/b", "shots/made/", "shots/made/../x")) bad(path, 4) { project("abc", "/x"); put(PROJECT, good); put(path); itemEnd() }
        for (id in listOf("../a", "", "A", "a".repeat(41))) bad("id $id") { project(id, "/x"); put(PROJECT, good); itemEnd() }
        for (path in listOf("shots/voice/a/b", "shots/voice/", "shots/voice/../../../x", "shots/x", "info.json", "library/documents/a/file/x", "cloud/accounts.json")) bad(path) { project("abc", "/x"); put(PROJECT, good); put(path); itemEnd() }
    }

    /** Un montaggio non può far leggere all'editor le cose dell'app: solo le sue voci e i documenti. */
    @Test fun hostilePathsLeadNowhere() {
        val to = Phone()
        File(to.files, "cloud").mkdirs()
        val secret = File(to.files, "cloud/accounts.json").apply { writeText("segreto") }
        val base = "/data/user/0/net.maxeo.casadoc/files"
        val paths = listOf("$base/cloud/accounts.json", "$base/shots/voice/../../cloud/accounts.json", "$base/library/documents/../../cloud/accounts.json", "/data/data/net.maxeo.casadoc/files/cloud/accounts.json",
            "/storage/../data/data/net.maxeo.casadoc/files/cloud/accounts.json", "$base/shots/voice/nessuna.m4a", "$base/shots/made/../../cloud/accounts.json", "$base/shots/made/nessuna.jpg")
        val p = VideoProject("abc", "x", paths.mapIndexed { i, x -> clip(File(x), "c$i") })
        val plan = to.bring(hostile { project("abc", base); put(PROJECT, bytes(p)); itemEnd() })
        assertEquals(paths.size, plan.projects.missing)
        val back = to.projects.load("abc")!!
        for (c in back.clips) assertTrue(c.file.path, !c.file.exists() && c.file != secret && c.file.startsWith(File(to.files, "video-projects/missing")))
        assertEquals(paths.size, back.files.size)
    }

    /** L'id di un documento farebbe aprire lui al posto del progetto. */
    @Test fun neverTheIdOfADocument() {
        val to = Phone()
        val id = to.library.create("Documento", null)
        to.bring(hostile { project(id, "/x"); put(PROJECT, bytes(VideoProject(id, "x", listOf(clip(film("a.mp4"), "c"))))); itemEnd() })
        assertNull(to.projects.load(id))
        assertEquals("x", to.projects.list().single().name)
    }
}
