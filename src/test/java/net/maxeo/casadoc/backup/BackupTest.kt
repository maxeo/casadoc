package net.maxeo.casadoc.backup

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.trashItem
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.util.Random

class BackupTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = OffsetDateTime.parse("2026-12-21T10:00:00+01:00")
    private var count = 0

    private fun root() = temp.newFolder("library${count++}")
    private fun library(root: File = root(), free: () -> Long = { 1L shl 40 }) = Library(root, { time.also { time = time.plusSeconds(1) } }, free)

    /** Una libreria inventata con un po' di tutto. */
    private fun Library.fill() = apply {
        val bills = createFolder("Bollette", null)
        val old = createFolder("Vecchie", bills)
        createFolder("Vuota", null)
        (import(Samples.full().inputStream()) as ImportResult.Added).id.let { moveTo(old, listOf(it)) }
        create("Appunti", bills).let { saveText(it, "Testo «scritto» qui\n") }
        createFile(ByteArray(700_000) { (it * 31).toByte() }.inputStream(), "Foto.jpg", bills)
        createFile("uguale".byteInputStream(), "a.txt", null)
        createFile("uguale".byteInputStream(), "a.txt", null)
        trash(createFile("buttato".byteInputStream(), "Buttato.txt", bills))
        val gone = createFolder("Eliminata", bills)
        createFile("dentro".byteInputStream(), "Dentro.txt", gone)
        deleteFolder(gone)
    }

    private fun Library.copy(password: String? = null, trash: Boolean = true, extras: JsonObject? = null) =
        ByteArrayOutputStream().also { writeBackup(it, password, BackupContents(trash, extras), "prova") { _, _ -> } }.toByteArray()

    private fun Library.bring(data: ByteArray, password: String? = null, trash: Boolean = true, step: () -> Unit = {}): RestorePlan =
        planRestore(data.inputStream(), password, trash).also { restoreBackup(data.inputStream(), password, it, step) }

    /** Tutto quello che si vede della libreria: percorso, nome e impronta di ogni documento, e il cestino. */
    private fun Library.view(): List<String> {
        val tree = folders()
        val sha = { f: File -> hex(MessageDigest.getInstance("SHA-256").digest(f.readBytes())) }
        return (list().map { d ->
            val content = d.file?.let(sha) ?: open(d.id).folder.let { home -> home.walkTopDown().filter { it.isFile }.map { it.relativeTo(home).path + sha(it) }.sorted().joinToString() }
            "${tree.path(d.folder)}/${d.title}|$content|${d.changed}|${d.touched}"
        } + trashed().map { "cestino ${it.from}/${it.title} ${it.size} ${it.documents}" } + tree.all.map { "cartella ${tree.path(it.id)}" }).sorted()
    }

    private fun files(root: File) = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }

    private fun problem(block: () -> Unit) = assertThrows(BackupException::class.java) { block() }.problem

    @Test fun argon2IsTheStandardOne() {
        // RFC 9106, 5.3
        val out = ByteArray(32)
        Argon2BytesGenerator().run {
            init(Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(0x13).withIterations(3).withMemoryAsKB(32).withParallelism(4)
                .withSalt(ByteArray(16) { 2 }).withSecret(ByteArray(8) { 3 }).withAdditional(ByteArray(12) { 4 }).build())
            generateBytes(ByteArray(32) { 1 }, out)
        }
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659", hex(out))
    }

    @Test fun everythingComesBack() {
        val from = library().fill()
        for (password in listOf(null, "perché no? 🙂")) {
            val to = library()
            val plan = to.bring(from.copy(password), password)
            assertEquals(from.view(), to.view())
            assertEquals(5, plan.added)
            assertEquals(2, plan.trashed)
            // gli stessi id: chi ne ricorda uno lo ritrova
            assertEquals(from.list().map { it.id }.toSet(), to.list().map { it.id }.toSet())
        }
    }

    @Test fun twiceAddsNothing() {
        val from = library().fill()
        val data = from.copy()
        val to = library()
        to.bring(data)
        val before = to.view()
        val again = to.bring(data)
        assertTrue(again.nothing)
        assertEquals(before, to.view())
        // e nemmeno da dov'è venuta
        assertTrue(from.planRestore(data.inputStream(), null, true).nothing)
    }

    @Test fun differentKeepsBoth() {
        val lib = library().fill()
        val data = lib.copy()
        val notes = lib.list().first { it.title == "Appunti" }.id
        lib.saveText(notes, "Cambiato dopo")
        val photo = lib.list().first { it.title == "Foto.jpg" }.id
        lib.replaceFile(photo, "nuova".toByteArray()) { true }
        val before = lib.list().size
        assertEquals(2, lib.bring(data).added)
        assertEquals(before + 2, lib.list().size)
        assertEquals("Cambiato dopo", lib.open(notes).text)
        assertEquals("nuova", lib.file(photo)!!.readText())
        assertEquals(listOf("Cambiato dopo", "Testo «scritto» qui\n"), lib.list().filter { it.title == "Appunti" }.map { lib.open(it.id).text }.sortedBy { it })
        assertTrue(lib.list().any { it.title == "Foto (2).jpg" && it.size == 700_000L })
        // il nome cambiato per far posto non li fa sembrare nuovi la volta dopo
        assertTrue(lib.planRestore(data.inputStream(), null, true).nothing)
    }

    @Test fun trashOnlyIfAsked() {
        val from = library().fill()
        assertEquals(0, library().apply { bring(from.copy(trash = false)) }.trashed().size)
        val to = library()
        assertEquals(0, to.bring(from.copy(), trash = false).trashed)
        assertEquals(0, to.trashed().size)
        // rimesso nel cestino, non si svuota subito anche se era lì da tanto
        val late = library()
        time = time.plusDays(200)
        late.bring(from.copy())
        late.tidyTrash(30)
        assertEquals(2, late.trashed().size)
        for (t in late.trashed()) late.restore(t.id)
        assertTrue(late.list().any { it.title == "Dentro.txt" && late.folders().path(it.folder) == "CasaDoc/Bollette/Eliminata" })
        // la stessa cartella nel cestino della copia, coi suoi documenti che qui sono già tornati al loro posto
        late.bring(from.copy())
        for (t in late.trashed()) late.restore(t.id)
        assertEquals(2, late.list().count { it.title.startsWith("Dentro") })
    }

    /** Una registrazione nel cestino passa per la copia e torna ancora nel suo casadoc. */
    @Test fun trashedItemsKeepTheirDocument() {
        val from = library().fill()
        val document = from.list().first { d -> d.file == null && d.audioCount > 0 }
        val item = from.open(document.id).manifest.audio.first()
        from.trashItem(document.id, Library.Collection.AUDIO, item.id)
        val to = library()
        to.bring(from.copy())
        assertEquals(from.view(), to.view())
        assertEquals(document.title, to.restore(to.trashed().single { it.document != null }.id))
        assertEquals(item.raw.toString(), to.open(document.id).manifest.audio.first().raw.toString())
    }

    @Test fun foldersMeetByName() {
        val from = library().apply { createFile("x".byteInputStream(), "x.txt", createFolder("Anno", createFolder("Casa", null))) }
        val to = library().apply { createFolder("casa", null) }
        to.bring(from.copy())
        assertEquals(listOf("CasaDoc/casa", "CasaDoc/casa/Anno"), to.folders().let { t -> t.all.map { t.path(it.id) }.sorted() })
        assertEquals("Anno", to.folders()[to.list().single().folder]!!.name)
    }

    @Test fun passwords() {
        val data = library().fill().copy("caffè")
        assertEquals(BackupProblem.WRONG_PASSWORD, problem { library().bring(data, "caffe") })
        assertEquals(BackupProblem.PASSWORD_NEEDED, problem { library().bring(data) })
        // «è» in due caratteri è la stessa password
        library().bring(data, "caffe\u0300")
        assertFalse(String(data, Charsets.ISO_8859_1).contains("Bollette"))
        assertEquals(BackupProblem.NOT_BACKUP, problem { library().bring("ciao".toByteArray()) })
        assertEquals(BackupProblem.NEWER, problem { library().bring(data.copyOf().also { it[8] = 2 }) })
    }

    @Test fun damageIsAlwaysSeen() {
        val random = Random(7)
        val plain = library().fill().copy()
        val sealed = library().fill().copy("x")
        for (data in listOf(plain, sealed)) {
            val turns = if (data === plain) 300 else 12   // ogni volta con la password costa un Argon2
            repeat(turns) {
                val root = root()
                val to = library(root)
                to.list()
                val broken = when (it % 3) {
                    0 -> data.copyOf(random.nextInt(data.size))
                    1 -> data.copyOf().also { b -> random.nextInt(b.size).let { i -> b[i] = (b[i].toInt() xor (1 shl random.nextInt(8))).toByte() } }
                    else -> data + ByteArray(1 + random.nextInt(50))
                }
                assertThrows(BackupException::class.java) { to.bring(broken, "x") }
                assertEquals(emptyMap<String, Any>(), files(root))
            }
        }
        // tagliata fra un blocco e l'altro: si sa dire che manca la fine
        val chunk = 64 + (1 shl 18) + 16
        assertEquals(BackupProblem.CUT, problem { library().bring(plain.copyOf(chunk)) })
        assertEquals(BackupProblem.CUT, problem { library().bring(sealed.copyOf(chunk), "x") })
        // due blocchi scambiati
        val swapped = plain.copyOf(64) + plain.copyOfRange(chunk, 2 * chunk - 64) + plain.copyOfRange(64, chunk) + plain.drop(2 * chunk - 64)
        assertEquals(BackupProblem.DAMAGED, problem { library().bring(swapped) })
    }

    @Test fun brokenBetweenTheTwoReadings() {
        val data = library().fill().copy()
        val root = root()
        val to = library(root).apply { createFile("mio".byteInputStream(), "mio.txt", null) }
        val before = files(root)
        val plan = to.planRestore(data.inputStream(), null, true)
        for (at in listOf(0, 63, 64, 100_000, 300_000, data.size - 1)) {
            assertThrows(Exception::class.java) { to.restoreBackup(data.copyOf(at).inputStream(), null, plan) }
            assertEquals(before, files(root))
        }
        // un'altra copia al posto di quella controllata
        assertEquals(BackupProblem.CHANGED, problem { to.restoreBackup(library().fill().apply { create("Altro") }.copy().inputStream(), null, plan) })
        assertEquals(before, files(root))
    }

    private class Crash : RuntimeException()

    @Test fun interruptedAtEveryStep() {
        val from = library().fill()
        val data = from.copy()
        fun mine(root: File) = library(root).apply {
            createFile("mio".byteInputStream(), "Foto.jpg", createFolder("Bollette", null))
        }
        val whole = mine(root()).apply { bring(data) }.view().map { it.replace(Regex("\\|\\d+\\|"), "|") }
        // letto a metà: come se l'app morisse mentre estrae
        val early = root()
        mine(early)
        val before = files(early)
        val plan = library(early).planRestore(data.inputStream(), null, true)
        for (at in 0..data.size step 60_000) {
            val dying = object : InputStream() {
                val input = ByteArrayInputStream(data)
                var left = at
                override fun read() = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (left <= 0) throw Crash()
                    return input.read(b, off, minOf(len, left)).also { left -= it }
                }
            }
            assertThrows(Crash::class.java) { library(early).restoreBackup(dying, null, plan) }
            library(early).list()
            assertEquals(before, files(early))
        }
        // negli spostamenti finali: al prossimo avvio si arriva in fondo, senza doppioni né mancanze
        var steps = 0
        mine(root()).bring(data) { steps++ }
        assertTrue(steps > 10)
        for (stop in 1..steps) {
            val root = root()
            var n = 0
            assertThrows(Crash::class.java) { mine(root).bring(data) { if (++n == stop) throw Crash() } }
            // e muore anche mentre rimedia
            val again = library(root)
            assertEquals("fermato al passo $stop", whole, again.view().map { it.replace(Regex("\\|\\d+\\|"), "|") })
            assertFalse(File(root, "restored").exists())
        }
    }

    @Test fun noSpaceNoChange() {
        val data = library().fill().copy()
        val root = root()
        var free = 1L shl 40
        val to = library(root) { free }
        val plan = to.planRestore(data.inputStream(), null, true)
        free = (64L * 1024 + 500) * 1024
        assertThrows(StorageException::class.java) { to.restoreBackup(data.inputStream(), null, plan) }
        assertEquals(emptyMap<String, Any>(), files(root))
    }

    /** Una copia scritta da qualcun altro, ben chiusa ma con dentro quello che dà [write]. */
    private fun hostile(write: RecordWriter.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val (header, key) = BackupHeader.create(null)
        val chunks = ChunkOutput(out, header, key)
        RecordWriter(chunks).run {
            json(Record.ABOUT, JsonObject())
            write()
            end()
        }
        chunks.finish()
        return out.toByteArray()
    }

    private fun RecordWriter.put(path: String, text: String = "x") = file(path, text.length.toLong(), text.byteInputStream()) { }

    @Test fun hostileContent() {
        val outside = File(temp.root, "fuori.txt")
        for (path in listOf("../../fuori.txt", "/fuori.txt", "content/../../../fuori.txt", "file/../../x", "file/a/b", "content//x", "content/./x", "..\\x", "altro", "file/", "content/a\u0000b",
            "documents/../x", "folder.json", "deleted", "content/" + "a/".repeat(60) + "x", "file/" + "é".repeat(200), "C:/x")) {
            val root = root()
            assertEquals(path, BackupProblem.DAMAGED, problem { library(root).bring(hostile { item("a", false); put(path); itemEnd() }) })
            assertEquals(emptyMap<String, Any>(), files(root))
            assertFalse(outside.exists())
        }
        fun bad(write: RecordWriter.() -> Unit) = assertEquals(BackupProblem.DAMAGED, problem { library().bring(hostile(write)) })
        bad { item("../x", false); itemEnd() }
        bad { item("", false); itemEnd() }
        bad { item("a", false); put("file/x"); put("file/x"); itemEnd() }
        bad { item("a", false); item("b", false); itemEnd() }
        bad { put("file/x") }
        bad { itemEnd() }
        bad { item("a", false) }
        bad { json(Record.ABOUT, JsonObject()) }
        bad { json(Record.FOLDERS, JsonObject("folders" to JsonText("no"))) }
        bad { item("a", true); put("documents/../../x/file/y"); itemEnd() }
        // cartelle che si contengono a vicenda, e un info.json che non si legge: si ripristina quello che si può
        val to = library()
        to.bring(hostile {
            item("a", false); put("file/nota.txt", "ciao"); put("info.json", "{"); itemEnd()
            item("a", false); put("file/nota.txt", "altra"); itemEnd()
            json(Record.FOLDERS, net.maxeo.casadoc.format.Json.parse("""{"folders":[{"id":"1","name":"","parent":"2"},{"id":"2","name":"a/b","parent":"1"}]}""") as JsonObject)
        })
        assertEquals(listOf("nota (2).txt", "nota.txt"), to.list().map { it.title }.sorted())
        assertEquals(2, to.folders().all.size)
    }

    /** Quello che la libreria legge a ogni avvio ha un tetto: se no una copia fatta apposta la terrebbe chiusa per sempre. */
    @Test fun nothingTooBigToOpen() {
        val big = " ".repeat(5_000_000)
        for (path in listOf("content/casadoc.json", "content/testo.md", "info.json")) {
            val root = root()
            assertEquals(path, BackupProblem.DAMAGED, problem { library(root).bring(hostile { item("a", false); put(path, big); itemEnd() }) })
            assertEquals(emptyMap<String, Any>(), files(root))
        }
        // un allegato può essere un json grande
        assertEquals(1, library().bring(hostile { item("a", false); put("content/attachments/dati.json", big); itemEnd(); json(Record.FOLDERS, chain(0)) }).added)
        // e chi ne ha già uno dentro lo vede come illeggibile
        val root = root()
        library(root).create("x", null).let { File(root, "documents/$it/content/casadoc.json").writeText(big) }
        assertEquals(listOf(""), library(root).list().map { it.kind })
    }

    private fun chain(n: Int) = JsonObject("folders" to net.maxeo.casadoc.format.JsonArray((0 until n).map { i ->
        JsonObject("id" to JsonText("f$i"), "name" to JsonText("c"), "parent" to if (i == 0) null else JsonText("f${i - 1}"))
    }))

    @Test(timeout = 30_000) fun foldersOneInsideTheOther() {
        assertEquals(BackupProblem.DAMAGED, problem { library().bring(hostile { json(Record.FOLDERS, chain(3000)) }) })
        val to = library()
        to.bring(hostile { json(Record.FOLDERS, chain(90)) })
        assertEquals(90, to.folders().way("f89").size)
        // una copia di prima, già accettata e rimasta a metà, adesso arriva in fondo
        val root = root()
        File(root, "restored").mkdirs()
        File(root, "restored/folders.json").writeText(net.maxeo.casadoc.format.Json.compact(chain(3000)))
        assertEquals(3000, library(root).folders().all.size)
        assertFalse(File(root, "restored").exists())
    }

    @Test fun headerThatAsksTooMuch() {
        val data = library().copy("x")
        fun with(change: (ByteArray) -> Unit) = data.copyOf().also { b ->
            change(b)
            val crc = java.util.zip.CRC32().apply { update(b, 0, 60) }.value.toInt()
            java.nio.ByteBuffer.wrap(b).putInt(60, crc)
        }
        for (b in listOf(with { it[12] = 127 }, with { it[16] = 127 }, with { it[11] = 0 }, with { it[10] = 40 }, with { it[9] = 7 })) assertEquals(BackupProblem.DAMAGED, problem { library().bring(b, "x") })
        // dire che non è cifrata non la apre
        assertEquals(BackupProblem.DAMAGED, problem { library().bring(with { it[9] = 0 }) })
    }

    @Test fun libraryKeepsMoving() {
        val lib = library().fill()
        val out = ByteArrayOutputStream()
        var turn = 0
        val moved = lib.list().first { it.title == "Foto.jpg" }.id
        lib.writeBackup(out, null, BackupContents(true), "prova") { _, _ ->
            // a ogni pezzo succede qualcosa; Windows, a differenza di Android, non sposta e non riscrive quello che si sta leggendo: si riprova al pezzo dopo
            try {
                when (turn) {
                    0 -> lib.trash(moved)
                    1 -> lib.create("Nato adesso")
                    2 -> lib.trashed().first { it.title == "Buttato.txt" }.let { lib.restore(it.id) }
                    3 -> lib.list().filter { it.title == "Appunti" }.forEach { lib.saveText(it.id, "Riscritto") }
                }
                turn++
            } catch (e: java.nio.file.AccessDeniedException) {
            } catch (e: net.maxeo.casadoc.format.StorageException) {
            }
        }
        assertTrue(turn > 3)
        val to = library()
        to.bring(out.toByteArray())
        val titles = to.list().map { it.title } + to.trashed().map { it.title }
        for (t in listOf("Foto.jpg", "Nato adesso", "Buttato.txt", "Appunti")) assertEquals(t, 1, titles.count { it == t })
        assertTrue(to.list().filter { it.kind.isNotEmpty() }.size >= 5)
    }

    @Test fun manySmallFilesInOne() {
        val lib = library()
        val folder = lib.createFolder("Tanti", null)
        for (i in 1..150) lib.createFile("$i".byteInputStream(), "Nota $i.txt", folder)
        lib.deleteFolder(folder)
        val to = library()
        to.bring(lib.copy())
        to.restore(to.trashed().single().id)
        assertEquals(150, to.list().size)
        assertEquals("Tanti", FolderTree(to.folders().all).all.single().name)
        assertArrayEquals(lib.trashed().map { it.documents }.toTypedArray(), arrayOf<Int?>(150))
    }

    /** Quello che in un documento non ci può stare non ci entra, e il resto si ripristina lo stesso. */
    @Test fun onlyDocumentFilesComeBack() {
        val root = root()
        library(root).bring(hostile {
            item("a", false)
            put("content/casadoc.json", """{"formato":"casadoc","versione":1,"tipologia":"appunti","titolo":"Prova","data":"2026-12-27","lingua":"it"}""")
            for (p in listOf("testo.md", "images/a.png", "images/pagina.html", "audio/a.m4a", "attachments/a.html", "extensions/prova/a/b.txt", "extensions/B/c", "video.json", "altro.bin", "images/x/a.png")) put("content/$p")
            itemEnd()
        })
        val content = File(root, "documents/a/content")
        assertEquals(listOf("attachments/a.html", "audio/a.m4a", "casadoc.json", "extensions/prova/a/b.txt", "images/a.png", "testo.md", "video.json"),
            content.walkTopDown().filter { it.isFile }.map { it.relativeTo(content).invariantSeparatorsPath }.sorted().toList())
    }

    @Test fun shortRecordsAreShort() = assertEquals(BackupProblem.DAMAGED, problem { library().bring(hostile { json(Record.ITEM, JsonObject("id" to JsonText("a"), "trash" to JsonBool(false), "x" to JsonText("x".repeat(1_000_000)))); itemEnd() }) })

    /** Finita la memoria si dice, invece di chiudere l'app. */
    @Test fun memoryRunsOut() = assertEquals(BackupProblem.MEMORY, problem {
        readBackup(hostile { }.inputStream(), null, object : BackupVisitor {
            override fun about(o: JsonObject) = throw OutOfMemoryError()
        })
    })
}
