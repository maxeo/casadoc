package net.maxeo.casadoc.vault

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
import java.io.File

/** Come si apre: telefono, password e codice. Un errore non cancella e non rifà niente. */
class VaultFolderTest {
    @get:Rule val temp = TemporaryFolder()
    private var count = 0
    private fun kit(breaker: Breaker = Breaker(), root: File = temp.newFolder("p${count++}"), phone: FakePhone = FakePhone()) = VaultKit(root, phone, breaker)
    private fun note(text: String) = listOf(SealedSource("content/testo.md", text.toByteArray(), 1_000))
    private fun OpenVault.text(id: String) = store.stream(id, "content/testo.md").use { String(it.readBytes()) }
    private fun problem(block: () -> Unit) = assertThrows(VaultException::class.java) { block() }.problem

    @Test fun phoneAndCode() {
        val k = kit()
        val code = RecoveryCode.create()
        val id = k.create(code = code).use { it.store.add(note("ciao")).id }
        k.open().use { assertEquals("ciao", it.text(id)) }
        val f = k.folder
        f.open(code).use { assertEquals("ciao", it.text(id)) }
        assertTrue(f.check(code))
        assertFalse(f.check(RecoveryCode.create()))
        val before = VaultKit.picture(f.root)
        assertEquals(VaultProblem.WRONG_CODE, problem { f.open(RecoveryCode.create()) })
        // il telefono ha perso la chiave: resta il codice, e niente è cambiato
        k.phone.keys.clear()
        assertEquals(VaultProblem.KEY_GONE, problem { k.open() })
        assertEquals(before, VaultKit.picture(f.root))
        f.open(code).use { it.reseal(k.phone.seal(VaultLevel.EASY)) }
        k.open().use {
            assertEquals("ciao", it.text(id))
            assertEquals(VaultLevel.EASY, it.keys.level)
        }
    }

    @Test fun password() {
        val k = kit()
        val id = k.create(VaultLevel.MAXIMUM, "perché no").use { it.store.add(note("ciao")).id }
        val f = k.folder
        val keys = f.keys()
        val opening = f.unwrap(keys, k.phone.cipher(keys.phone!!))
        assertTrue(opening.needsPassword)
        assertEquals(VaultProblem.WRONG_PASSWORD, problem { f.open(opening, "sbagliata") })
        assertEquals(VaultProblem.WRONG_PASSWORD, problem { f.open(opening) })
        // la stessa parola con l'accento scritto nell'altro modo, e senza chiedere un'altra volta l'impronta
        f.open(opening, "perche\u0301 no").use { assertEquals("ciao", it.text(id)) }
        opening.forget()
        assertFalse(keys.hasCode)
        assertEquals(VaultProblem.NO_CODE, problem { f.open(RecoveryCode.create()) })
        assertEquals(VaultProblem.NO_CODE, problem { f.check(RecoveryCode.create()) })
    }

    /** Il livello sta in chiaro, ma è legato alla busta: chi lo cambia nel file non ottiene una cassaforte più comoda. */
    @Test fun levelCannotBeForged() {
        val k = kit()
        k.create(VaultLevel.RECOMMENDED).close()
        val f = k.folder
        val forged = f.keys().with(level = VaultLevel.EASY, revision = 99).bytes()
        for (name in listOf("keys", "keys.copy")) File(f.root, name).writeBytes(forged)
        assertEquals(VaultProblem.DAMAGED, problem { k.open() })
    }

    @Test fun keysFile() {
        val k = kit()
        val code = RecoveryCode.create()
        k.create(VaultLevel.RECOMMENDED, code = code).close()
        val f = k.folder
        val good = File(f.root, "keys").readBytes()
        assertArrayEquals(good, File(f.root, "keys.copy").readBytes())
        assertArrayEquals(good, VaultKeys.parse(good)!!.bytes())
        for (i in good.indices) if (i < good.size - 1) assertNull("byte $i", VaultKeys.parse(good.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }))
        for (n in 0 until good.size - 1) assertNull("tagliato a $n", VaultKeys.parse(good.copyOf(n)))
        // una copia rovinata si rifà dall'altra, ma solo aprendo
        for (name in listOf("keys", "keys.copy")) {
            File(f.root, name).writeBytes(ByteArray(10))
            k.open().close()
            assertArrayEquals(File(f.root, "keys").readBytes(), File(f.root, "keys.copy").readBytes())
        }
        // tutte e due: non si apre, e restano come sono
        for (name in listOf("keys", "keys.copy")) File(f.root, name).writeBytes(ByteArray(10))
        val before = VaultKit.picture(f.root)
        assertEquals(VaultProblem.DAMAGED, problem { f.keys() })
        assertEquals(VaultProblem.DAMAGED, problem { f.open(code) })
        assertEquals(VaultProblem.DAMAGED, problem { k.moves(f).settle() })
        assertEquals(before, VaultKit.picture(f.root))
    }

    @Test fun newerVersion() {
        val k = kit()
        k.create().close()
        val f = k.folder
        val body = String(File(f.root, "keys").readBytes()).trimEnd().dropLast(64).replace("\"version\": 1", "\"version\": 2").replace("\"level\": \"recommended\"", "\"level\": \"mai visto\"")
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).hex()
        File(f.root, "keys").writeText("$body$sum\n")
        File(f.incoming, "abcdefgh").writeText("di un altro CasaDoc")
        val before = VaultKit.picture(f.root)
        assertEquals(VaultProblem.NEWER, problem { f.keys() })
        assertEquals(VaultProblem.NEWER, problem { k.moves(f).settle() })
        assertEquals(before, VaultKit.picture(f.root))
    }

    @Test fun newCode() {
        val k = kit()
        val old = RecoveryCode.create()
        val new = RecoveryCode.create()
        val ids = k.create(code = old).use { v -> List(3) { v.store.add(note("nota $it")).id } }
        val f = k.folder
        val copy = temp.newFolder("copia").also { f.root.copyRecursively(it, true) }
        val files = VaultKit.picture(f.items).filterKeys { !it.endsWith("/meta") }
        k.open().use { v ->
            v.renewCode(new, k.phone.seal(VaultLevel.RECOMMENDED))
            assertEquals("nota 1", v.text(ids[1]))
            v.store.add(note("dopo"))
        }
        assertNull(f.keys().previous)
        assertEquals(VaultProblem.WRONG_CODE, problem { f.open(old) })
        f.open(new).use { v -> assertEquals(listOf("nota 0", "nota 1", "nota 2"), ids.map { v.text(it) }) }
        k.open().use { v -> assertEquals("nota 2", v.text(ids[2])) }
        // i file non si sono riscritti, e la copia di prima si apre ancora col codice di prima
        assertTrue(VaultKit.picture(f.items).entries.containsAll(files.entries))
        VaultFolder(copy, k.disk).open(old).use { v -> assertEquals("nota 0", v.text(ids[0])) }
    }

    @Test fun firstCodeLater() {
        val k = kit()
        val code = RecoveryCode.create()
        val id = k.create().use { v ->
            v.addCode(code)
            v.store.add(note("ciao")).id
        }
        k.folder.open(code).use { assertEquals("ciao", it.text(id)) }
    }

    /** Qualunque cosa succeda a metà di un cambio, si riapre con quello che c'era prima o con quello nuovo, e i documenti ci sono tutti. */
    @Test fun brokenAtEveryStep() {
        val changes = listOf<Pair<String, (OpenVault, VaultKit, RecoveryCode) -> Unit>>(
            "codice" to { v, k, c -> v.renewCode(c, k.phone.seal(VaultLevel.RECOMMENDED)) },
            "livello" to { v, k, _ -> v.reseal(k.phone.seal(VaultLevel.EASY)) },
            "livello, stessa chiave" to { v, k, _ -> v.reseal(k.phone.seal(VaultLevel.EASY, alias = v.keys.phone!!.alias)) })
        for ((name, change) in changes) for (trouble in Trouble.entries) {
            var at = 0
            while (true) {
                val b = Breaker(at, trouble)
                val k = kit(b)
                val old = RecoveryCode.create()
                val new = RecoveryCode.create()
                val v = k.create(code = old)
                val ids = List(3) { v.store.add(note("nota $it")).id }
                b.armed = true
                val failure = runCatching { change(v, k, new) }.exceptionOrNull()
                val case = "$name $trouble $at"
                if (trouble != Trouble.KILLED) assertEquals(case, listOf("nota 0", "nota 1", "nota 2"), ids.map { v.text(it) })
                v.close()

                val again = k.again()
                val f = again.folder
                // le chiavi si tolgono solo rileggendo le buste dal disco: senza quelle che non servono si apre ancora
                k.phone.keys.keys.retainAll(f.aliases())
                again.open().use { w ->
                    assertEquals(case, listOf("nota 0", "nota 1", "nota 2"), ids.map { w.text(it) })
                    assertTrue(case, w.store.report.damaged.isEmpty() && w.store.report.missing.isEmpty() && w.store.report.older.isEmpty())
                }
                assertNull(case, f.keys().previous)
                val opened = listOf(old, new).filter { c -> runCatching { f.open(c).use { w -> ids.forEach { w.text(it) } } }.isSuccess }
                assertEquals(case, 1, opened.size)
                // se si è detto che è riuscito, vale il codice nuovo; se si è detto di no, senza morire, quello di prima
                if (name == "codice" && failure == null) assertEquals(case, new, opened.single())
                if (name == "codice" && trouble == Trouble.FAILED && failure != null) assertEquals(case, old, opened.single())
                assertTrue(case, f.aliases().all { it in k.phone.keys })
                if (!b.hit) break
                at++
            }
            assertTrue("$name $trouble: $at passi", at >= 4)
        }
    }

    /** Quando la chiave del telefono può restare: verso Massima, e per una nuova password, no. */
    @Test fun whichChangesKeepTheKey() {
        val k = kit()
        k.create(VaultLevel.MAXIMUM, "una frase lunga").use { v ->
            assertEquals(listOf(true, true, false), listOf(VaultLevel.EASY, VaultLevel.RECOMMENDED, VaultLevel.MAXIMUM).map(v.keys::keeps))
            val alias = v.keys.phone!!.alias
            val nonce = v.keys.phone!!.nonce
            v.reseal(k.phone.seal(VaultLevel.RECOMMENDED, alias = alias))
            assertEquals(alias, v.keys.phone!!.alias)
            assertFalse("mai lo stesso numero con la stessa chiave", nonce.contentEquals(v.keys.phone!!.nonce))
            assertFalse(v.keys.with(phone = null).keeps(VaultLevel.EASY))
        }
        assertEquals(1, k.phone.keys.size)
        k.open().close()
    }

    @Test fun bornWholeOrNotAtAll() {
        for (trouble in listOf(Trouble.KILLED, Trouble.FULL)) for (at in generateSequence(0) { it + 1 }) {
            val b = Breaker(at, trouble)
            val k = kit(b)
            b.armed = true
            runCatching { k.create().close() }
            val again = k.again()
            for (f in VaultFolder.all(again.vaults, again.disk)) again.open(f).use { assertTrue(it.store.items().isEmpty()) }
            assertTrue(again.vaults.listFiles()!!.none { it.name.startsWith(".new-") })
            if (!b.hit) break
        }
    }

    /** Si eliminano solo le chiavi appena sostituite; una che non si riconosce resta, e se una cassaforte non si legge restano tutte. */
    @Test fun onlyReplacedKeysGoAway() {
        val k = kit()
        k.create().close()
        val f = k.folder
        val used = f.keys().phone!!.alias
        assertEquals(setOf("vecchia"), PhoneKeys.unused(listOf("vecchia", used), listOf(f)))
        assertEquals("cartella non trovata, o tolta apposta: solo quelle dette", setOf("vecchia"), PhoneKeys.unused(listOf("vecchia"), emptyList()))
        File(f.root, "keys.copy").writeText("rovinato")
        assertEquals(VaultProblem.DAMAGED, problem { PhoneKeys.unused(listOf("vecchia"), listOf(f)) })
    }

    @Test fun otherFoldersAreLeftAlone() {
        val k = kit()
        File(k.vaults, "x").mkdirs()
        File(k.vaults, "file").writeText("mio")
        assertTrue(VaultFolder.all(k.vaults, k.disk).isEmpty())
        assertTrue(File(k.vaults, "x").exists() && File(k.vaults, "file").exists())
        assertNotEquals(k.create().keys.id, "")
    }
}
