package net.maxeo.casadoc.backup

import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.vault.Breaker
import net.maxeo.casadoc.vault.Killed
import net.maxeo.casadoc.vault.Move
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.SealedSource
import net.maxeo.casadoc.vault.Trouble
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultFolder
import net.maxeo.casadoc.vault.VaultKit
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultPlace
import net.maxeo.casadoc.vault.VaultProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** La cassaforte nelle copie e nei ripristini: sempre chiusa e mai persa. */
class VaultBackupTest : VaultBackupKit() {
    @Test fun comesBackClosedAndOpensWithTheCode() {
        for (password in listOf(null, "una password")) {
            val from = kit()
            val expected = from.fill().let { f -> from.open(f).use { it.view() } }
            val data = from.copy(password)
            assertEquals(2, data[8].toInt())
            val to = kit()
            val plan = to.bring(data, password)
            assertEquals(listOf(VaultBack.CODE), plan.vaults.map { it.back })
            assertEquals(1, plan.added)
            val f = to.folder
            assertEquals(emptyList<VaultFolder>(), to.place.waiting())
            assertNull("l'involucro del telefono altrove non serve", f.keys().phone)
            assertEquals(VaultProblem.WRONG_CODE, assertThrows(VaultException::class.java) { f.open(RecoveryCode.create()) }.problem)
            f.open(code).use { v ->
                assertEquals(expected, v.view())
                assertFine(v)
                v.reseal(to.phone.seal(VaultLevel.EASY))
                v.put("nuovo.txt")
            }
            to.open().use { assertEquals(4, it.store.items().size) }
        }
    }

    @Test fun nothingReadableInside() {
        val from = kit()
        from.fill()
        val open = from.open()
        for (data in listOf(from.copy(), from.also { open.close() }.copy())) {
            val file = File(temp.newFolder(), "copia").apply { writeBytes(data) }
            assertEquals(emptyList<String>(), VaultKit.find(file.parentFile!!, WORD))
            assertTrue("la ricerca trova quello che è in chiaro", VaultKit.find(file.parentFile!!, "Chiaro.txt").isNotEmpty())
        }
    }

    @Test fun withoutACodeOnlyThisPhoneOpensIt() {
        val from = kit()
        val expected = from.fill(code = null).let { from.open(it).use { v -> v.view() } }
        val data = from.copy()
        from.withoutVault()
        assertEquals(VaultBack.PHONE, from.bring(data).vaults.single().back)
        from.open().use { assertEquals(expected, it.view()) }
        // altrove i file ci sono, ma la chiave no
        val other = kit()
        other.bring(data)
        assertEquals(VaultProblem.KEY_GONE, assertThrows(VaultException::class.java) { other.open() }.problem)
        // e la password della Massima serve ancora
        val maximum = kit()
        maximum.create(VaultLevel.MAXIMUM, "lunga").use { it.put("m.txt") }
        val copy = maximum.copy()
        maximum.withoutVault().bring(copy)
        maximum.open(password = "lunga").use { assertEquals(listOf("m.txt"), it.names()) }
    }

    @Test fun aRotationHalfDone() {
        var at = 0
        while (true) {
            val b = Breaker(at)
            val x = kit(breaker = b)
            val f = x.fill()
            val fresh = RecoveryCode.create()
            val expected: List<String>
            x.open(f).use { v ->
                expected = v.view()
                b.armed = true
                runCatching { v.renewCode(fresh, x.phone.seal(VaultLevel.RECOMMENDED)) }
                b.armed = false
            }
            val to = kit()
            to.bring(x.again().copy())
            // l'uno o l'altro codice, secondo dove ci si è fermati
            val open = listOf(code, fresh).firstNotNullOf { c -> runCatching { to.folder.open(c) }.getOrNull() }
            open.use {
                assertEquals("passo $at", expected, it.view())
                assertFine(it, "passo $at")
            }
            if (!b.hit) break
            at++
        }
        assertTrue("$at passi", at >= 8)
    }

    /** Copiando in ogni punto di uno spostamento interrotto il documento c'è almeno una volta. */
    @Test fun aMoveHalfDone() {
        for (out in listOf(false, true)) {
            var at = 0
            while (true) {
                val b = Breaker(at)
                val x = kit(breaker = b)
                val v = x.create(code = code)
                val document = x.library.createFile(big.inputStream(), "grande.bin", null)
                val moves = x.moves(v.folder)
                val item = if (out) moves.moveIn(v.store, document, null) else ""
                b.armed = true
                runCatching { if (out) moves.moveOut(v.store, item, null) else moves.moveIn(v.store, document, null) }
                b.armed = false
                val data = x.copy()
                v.close()
                val to = kit()
                to.bring(data)
                val case = "${if (out) "fuori" else "dentro"} $at"
                assertTrue(case, to.folder.moves.all().all { it.kind == Move.Kind.GONE })
                to.moves(to.folder).settle()
                to.folder.open(code).use { w ->
                    val copies = to.library.list().map { to.library.file(it.id)!!.readBytes() } + w.store.items().map { i -> w.store.stream(i.id, "file/grande.bin").use { it.readBytes() } }
                    assertTrue(case, copies.isNotEmpty() && copies.all { it.contentEquals(big) })
                    assertFine(w, case)
                }
                if (!b.hit) break
                at++
            }
            assertTrue("$at passi", at >= 8)
        }
    }

    /** Mentre si copia i documenti entrano, escono e cambiano. */
    @Test fun theVaultKeepsMoving() {
        val x = kit()
        val v = x.create(code = code)
        val moves = x.moves(v.folder)
        for (i in 1..4) x.library.createFile("chiaro $i ".repeat(40_000).byteInputStream(), "c$i.txt", null)
        for (i in 1..4) v.put("s$i.txt", "chiuso $i ".repeat(40_000).toByteArray())
        val gone = v.put("via.txt")
        var turn = 0
        fun item(name: String) = v.store.items().first { it["file/$name"] != null }
        val data = x.copy { _, _ ->
            // Windows non sposta quello che si sta leggendo: si riprova al pezzo dopo
            try {
                when (turn) {
                    0 -> moves.moveIn(v.store, x.library.list().first { it.title == "c4.txt" }.id, null)
                    1 -> moves.moveOut(v.store, item("s4.txt").id, null)
                    2 -> moves.moveIn(v.store, x.library.list().first { it.title == "c1.txt" }.id, null)
                    3 -> v.store.delete(gone.id)
                    4 -> item("s3.txt").let { v.store.edit(it.id, it.revision, listOf(SealedSource("file/altro.txt", "altro".toByteArray(), 1))) }
                    5 -> v.put("nato.txt")
                }
                turn++
            } catch (e: java.nio.file.FileSystemException) {
            } catch (e: StorageException) {
            }
        }
        assertTrue("fatti $turn", turn > 5)
        v.close()
        val to = kit()
        to.bring(data)
        to.folder.open(code).use { w ->
            val all = to.library.list().map { it.title } + w.store.items().flatMap { i -> i.entries.map { it.path.substringAfter('/') } }
            for (i in 1..4) for (n in listOf("c$i.txt", "s$i.txt")) assertTrue("$n in $all", n in all)
            assertFine(w)
        }
    }

    @Test fun aCopyThatWouldNotOpenIsNotMade() {
        val x = kit()
        val f = x.fill()
        val v = x.open(f)
        var once = true
        assertEquals(BackupProblem.CHANGED, problem {
            x.copy { _, name ->
                if (once && name.isEmpty()) {
                    once = false
                    v.renewCode(RecoveryCode.create(), x.phone.seal(VaultLevel.RECOMMENDED))
                }
            }
        })
        v.close()
        // nata mentre si copiava
        val y = kit()
        y.library.createFile("x".byteInputStream(), "x.txt", null)
        once = true
        assertEquals(BackupProblem.CHANGED, problem { y.copy { _, _ -> if (once) y.create().close().also { once = false } } })
        // le chiavi non si leggono: nemmeno un byte, così le copie di prima restano
        for (k in listOf("keys", "keys.copy")) File(f.root, k).writeText("rovinato")
        val out = ByteArrayOutputStream()
        assertEquals(BackupProblem.VAULT, problem { x.library.writeBackup(out, null, BackupContents(true), "prova") { _, _ -> } })
        assertEquals(0, out.size())
        assertEquals(BackupProblem.VAULT, problem { LibraryBackup(x.library, BackupContents(true), "prova").print() })
        assertEquals(1, x.library.backupSize(true).vaults)
        assertTrue(x.library.backupSize(true).unreadable)
    }

    /** Scelta a mano quando la cassaforte non si legge: dentro c'è tutto il resto, e la cassaforte sul disco non si tocca. */
    @Test fun withoutTheVaultEverythingElseIsSaved() {
        val x = kit()
        val f = x.fill()
        x.library.createFile("seconda".byteInputStream(), "Seconda.txt", null)
        assertFalse(x.library.backupSize(true).unreadable)
        for (k in listOf("keys", "keys.copy")) File(f.root, k).writeText("rovinato")
        val before = VaultKit.picture(x.vaults)
        val source = LibraryBackup(x.library, BackupContents(true, vaults = false), "prova")
        source.print()
        val data = ByteArrayOutputStream().also { source.write(it, null) { _, _ -> } }.toByteArray()
        assertTrue(data.size <= source.size())
        source.check(data.inputStream(), null)
        assertEquals(1, BackupHeader.read(data.inputStream()).version)
        assertEquals(before, VaultKit.picture(x.vaults))
        assertTrue("la pagina lo dice ancora", x.library.backupSize(true).unreadable)
        val to = kit()
        assertTrue(to.bring(data).vaults.isEmpty())
        assertEquals(listOf("in chiaro", "seconda"), to.library.list().map { to.library.file(it.id)!!.readText() }.sorted())
        assertEquals(0, to.place.all().size)
    }

    @Test fun printAndSize() {
        val x = kit()
        val source = LibraryBackup(x.library, BackupContents(false), "prova")
        x.library.createFile("x".byteInputStream(), "x.txt", null)
        val empty = source.print()
        val small = source.size()
        val f = x.fill()
        val prints = arrayListOf(empty, source.print())
        assertTrue(source.size() - small > big.size)
        assertTrue(ByteArrayOutputStream().also { source.write(it, null) { _, _ -> } }.size() <= source.size())
        x.open(f).use { v ->
            assertEquals("aprire non cambia niente", prints.last(), source.print())
            fun changed(what: String, block: () -> Unit) {
                block()
                val now = source.print()
                assertFalse(what, now in prints)
                prints += now
            }
            changed("nuovo") { v.put("n.txt") }
            changed("cartelle") { v.store.writeFolders(FolderTree(listOf(LibraryFolder("z", "Z", null)))) }
            changed("cestino") { v.store.trash(v.store.items().first { it.trashed == null }.id, 5) }
            changed("eliminato") { v.store.delete(v.store.items().first().id) }
            changed("codice") { v.renewCode(RecoveryCode.create(), x.phone.seal(VaultLevel.RECOMMENDED)) }
        }
        assertEquals("da chiusa", prints.last(), source.print())
        assertFalse(x.library.backupSize(false).codeless)
        x.withoutVault().create().close()
        assertTrue(x.library.backupSize(false).codeless)
        val data = x.copy()
        source.check(data.inputStream(), null)
        assertThrows(BackupException::class.java) { source.check(data.copyOf().also { it[data.size - 100]++ }.inputStream(), null) }
    }

    @Test fun everyByteAndEveryCut() {
        val x = kit()
        x.create(code = code).use { it.put("a.txt") }
        val data = x.copy()
        val to = kit()
        to.library.list()
        val before = VaultKit.picture(to.root)
        for (i in data.indices) {
            for (bad in listOf(data.copyOf(i), data.copyOf().also { it[i] = (it[i].toInt() xor (1 shl i % 8)).toByte() })) assertThrows("byte $i", BackupException::class.java) { to.library.planRestore(bad.inputStream(), null, true) }
        }
        val plan = to.library.planRestore(data.inputStream(), null, true)
        for (i in data.indices step 97) assertThrows(IOException::class.java) { to.library.restoreBackup(data.copyOf(i).inputStream(), null, plan) }
        // un'altra copia buona al posto di quella controllata
        val other = kit().also { k -> k.create(code = code).use { it.put("a.txt") } }.copy()
        assertEquals(BackupProblem.CHANGED, problem { to.library.restoreBackup(other.inputStream(), null, plan) })
        assertEquals(before, VaultKit.picture(to.root))
    }

    /** L'app muore, un passo non riesce o il disco è pieno, prima di ogni passo del ripristino. */
    @Test fun restoreBrokenAtEveryStep() {
        val from = kit()
        from.fill()
        val data = from.copy()
        val expected = from.open().use { it.view() }
        for (mine in listOf(false, true)) for (trouble in Trouble.entries) {
            var at = 0
            while (true) {
                val b = Breaker(at, trouble)
                val x = kit(breaker = b)
                if (mine) x.create(code = code).use { it.put("mio.txt") }
                b.armed = true
                val result = runCatching { x.bring(data, step = b) }
                b.armed = false
                val case = "$mine $trouble $at"
                if (trouble == Trouble.KILLED && b.hit) assertTrue(case, result.exceptionOrNull() is Killed)
                val again = x.again()
                val home = again.place.ready(again.library)
                if (home == null || again.place.all().size < if (mine) 2 else 1) {
                    // non era ancora successo niente: si rifà
                    assertTrue(case, result.isFailure && again.library.list().isEmpty())
                    again.bring(data)
                }
                assertFalse(case, File(again.root, "library/restored").exists())
                assertEquals(case, 1, again.library.list().size)
                val back = if (mine) again.place.waiting().single() else again.folder
                back.open(code).use { assertEquals(case, expected, it.view()) }
                if (mine) again.open(again.place.home()!!).use { assertEquals(case, listOf("mio.txt"), it.names()) }
                if (!b.hit) break
                at++
            }
            assertTrue("$trouble: $at passi", at >= 5)
        }
    }

    @Test fun noSpaceNoChange() {
        val data = kit().also { it.fill() }.copy()
        val root = temp.newFolder()
        var free = 1L shl 40
        val lib = Library(File(root, "library").also { it.mkdirs() }, freeSpace = { free }, vaults = VaultPlace(File(root, "vault"), kit().disk))
        val plan = lib.planRestore(data.inputStream(), null, true)
        free = (64L * 1024 + 500) * 1024
        assertThrows(StorageException::class.java) { lib.restoreBackup(data.inputStream(), null, plan) }
        assertEquals(emptyMap<String, String>(), VaultKit.picture(root))
    }

    // ---------------------------------------------------------------- dati ostili

    private fun hostile(version: Int = 2, write: RecordWriter.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val chunks = ChunkOutput(out, BackupHeader.create(null, version), null)
        RecordWriter(chunks).run {
            json(Record.ABOUT, net.maxeo.casadoc.format.JsonObject())
            write()
            end()
        }
        chunks.finish()
        return out.toByteArray()
    }

    private fun RecordWriter.put(path: String, data: ByteArray) = file(path, data.size.toLong(), data.inputStream()) { }

    /** Le chiavi con [change] dentro, e l'impronta in fondo di nuovo giusta. */
    private fun ByteArray.forged(change: (String) -> String): ByteArray = change(String(this).trimEnd().dropLast(64)).let { body ->
        (body + hex(java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray()))).toByteArray()
    }

    @Test fun hostileVaults() {
        val source = kit()
        val f = source.create(VaultLevel.MAXIMUM, "x").use { it.put("a.txt"); it.folder }
        val keys = File(f.root, "keys").readBytes()
        val id = f.root.name
        val item = f.items.list()!!.single()
        val card = File(f.items, "$item/meta").readBytes()
        val to = kit()
        to.library.list()
        val before = VaultKit.picture(temp.root)
        fun refused(what: String, problem: BackupProblem = BackupProblem.DAMAGED, version: Int = 2, write: RecordWriter.() -> Unit) {
            val data = hostile(version, write)
            assertEquals(what, problem, problem { to.bring(data) })
            assertEquals(what, before, VaultKit.picture(temp.root))
            // chi la rilegge appena fatta è severo uguale
            assertThrows(what, BackupException::class.java) { checkBackup(data.inputStream(), null) }
        }
        fun RecordWriter.good(vararg more: Pair<String, ByteArray>, number: Int = 0, name: String = id) {
            vault(number, name)
            put("keys", keys)
            more.forEach { (p, b) -> put(p, b) }
            itemEnd()
        }
        for (path in listOf("../x", "/x", "items/../../x", "items/$item", "items/$item/a/b", "items/$item/../meta", "items/corto/meta", "items/$item/meta.old", "incoming/$item", "altro", "keys.old", "items\\$item\\meta", "catalog/x", ".restored-x/keys"))
            refused(path) { good(path to card) }
        refused("versione 1", version = 1) { good() }
        refused("senza chiavi") { vault(0, id); put("items/$item/meta", card); itemEnd() }
        refused("due volte nello stesso pezzo") { good("items/$item/meta" to card, "items/$item/meta" to card) }
        refused("due volte in due pezzi") { good("items/$item/meta" to card); vault(0, id); put("items/$item/meta", card); itemEnd() }
        refused("chiavi due volte") { good(); good() }
        refused("numero saltato") { good(number = 1) }
        refused("numero negativo") { good(number = -1) }
        refused("un altro id") { good(name = "00000000-altro") }
        refused("id che esce") { good(name = "../../x") }
        refused("id cambiato a metà") { good(); vault(0, "00000000-altro"); itemEnd() }
        refused("chiusa male") { vault(0, id); item("a", false); itemEnd() }
        refused("chiavi rovinate") { vault(0, id); put("keys", keys.copyOf().also { it[50]++ }); itemEnd() }
        refused("chiavi troppo grandi") { vault(0, id); put("keys", ByteArray(70_000)); itemEnd() }
        for ((what, from, now) in listOf(Triple("memoria", "\"memory\": 65536", "\"memory\": 99999999"), Triple("giri", "\"passes\": 3", "\"passes\": 1000000"), Triple("corsie", "\"lanes\": 4", "\"lanes\": 0"))) {
            val forged = keys.forged { it.replace(from, now) }
            assertFalse(what, forged.contentEquals(keys.forged { it }))
            refused(what) { vault(0, id); put("keys", forged); itemEnd() }
        }
        refused("più nuova", BackupProblem.NEWER) { vault(0, id); put("keys", keys.forged { it.replace("\"version\": 1", "\"version\": 2") }); itemEnd() }
        val gone = { kind: String, x: String -> """{"moves":[{"kind":"$kind","item":"$x","document":"$item","stamp":""}]}""".toByteArray() }
        refused("uno spostamento da finire") { good("moving" to gone("IN", item)) }
        refused("toglie quello che c'è") { good("items/$item/meta" to card, "moving" to gone("GONE", item)) }
        refused("spostamenti illeggibili") { good("moving" to "{".toByteArray()) }

        // questi passano, e al peggio dentro c'è un documento che non si legge
        to.bring(hostile { good("items/$item/meta" to ByteArray(5), "catalog" to ByteArray(3), "items/$item/00000000-x" to ByteArray(9)) })
        val back = VaultFolder(File(to.vaults, id), to.disk)
        source.phone.keys.forEach { (k, v) -> to.phone.keys[k] = v }
        to.open(back, "x").use {
            assertEquals(setOf(item), it.store.report.damaged)
            assertTrue(it.store.report.foldersLost)
        }
        assertNotEquals(before, VaultKit.picture(temp.root))
    }
}
