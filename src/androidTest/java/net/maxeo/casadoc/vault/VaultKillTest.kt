package net.maxeo.casadoc.vault

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.library.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * L'app uccisa davvero, o il telefono spento, mentre sposta documenti avanti e indietro ([fill], [check]) o unisce due cassaforti con chiavi
 * diverse ([fillJoin], [checkJoin]). In due volte, da fuori: `-e vault fill` non
 * finisce mai e va fermato (`kill -9`, o spegnendo); poi `-e vault check` guarda che ci sia ancora tutto, una volta sola. Senza `-e vault`
 * non fa niente.
 */
@RunWith(AndroidJUnit4::class)
class VaultKillTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val asked = InstrumentationRegistry.getArguments().getString("vault")
    private val root = File(context.filesDir, "vault-kill")
    private val vaults = File(root, "vault")
    private val disk = VaultDisk({ root.usableSpace })
    private fun library() = Library(File(root, "library").also { it.mkdirs() })
    private fun digest(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).hex()

    @Test fun fill() {
        assumeTrue(asked == "fill")
        root.deleteRecursively()
        vaults.mkdirs()
        val library = library()
        val random = Random(1)
        val all = List(12) { ByteArray(20_000 + random.nextInt(1_500_000)).also(random::nextBytes) }
        for ((i, b) in all.withIndex()) library.createFile(b.inputStream(), "$i.bin", null)
        val code = RecoveryCode.create()
        // qui la chiave del telefono non conta: ne basta una qualunque
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(ByteArray(32), "AES")) }
        val vault = VaultFolder.create(vaults, disk, PhoneSeal("prova", cipher, VaultLevel.EASY), code)
        File(root, "expected").writeText((listOf(code.text) + all.map(::digest).sorted()).joinToString("\n"))
        val moves = VaultMoves(vault.folder, library) {}
        Log.i(TAG, "pronto")
        while (true) {
            for (d in library.list().shuffled(random).take(6)) moves.moveIn(vault.store, d.id, null)
            for (d in vault.store.items().shuffled(random).take(6)) moves.moveOut(vault.store, d.id, null)
        }
    }

    @Test fun check() {
        assumeTrue(asked == "check")
        val expected = File(root, "expected").readLines()
        val folder = VaultFolder.all(vaults, disk).single()
        val library = library()
        val left = folder.moves.all()
        VaultMoves(folder, library) {}.settle()
        folder.open(RecoveryCode.parse(expected[0])!!).use { v ->
            val inside = v.store.items().map { i -> digest(v.store.stream(i.id, i.entries.first { it.path.startsWith("file/") }.path).use { it.readBytes() }) }
            val outside = library.list().map { digest(it.file!!.readBytes()) }
            Log.i(TAG, "dentro ${inside.size}, fuori ${outside.size}, da finire $left")
            assertEquals(expected.drop(1), (inside + outside).sorted())
            val r = v.store.report
            assertTrue(r.damaged.isEmpty() && r.older.isEmpty() && r.missing.isEmpty() && !r.foldersLost)
        }
    }

    // ---------------------------------------------------------------- unire

    private val joinRoot = File(context.filesDir, "vault-kill-join")
    private val place = VaultPlace(File(joinRoot, "vault"), VaultDisk({ joinRoot.usableSpace }))
    private val codes = File(joinRoot, "codes")

    /** Una cassaforte vuota, con chiave e codice nuovi. Il codice è sul disco prima di lei: chi controlla deve poterla aprire sempre. */
    private fun another(): OpenVault {
        val code = RecoveryCode.create()
        FileOutputStream(codes, true).use {
            it.write("${code.text}\n".toByteArray())
            it.fd.sync()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(ByteArray(32), "AES")) }
        return VaultFolder.create(place.parent, place.disk, PhoneSeal("prova", cipher, VaultLevel.EASY), code)
    }

    /**
     * I documenti di due cassaforti passano di continuo in una nuova: quella di casa si mette da parte, come una tornata da una copia, e si
     * unisce a un'altra con una chiave sua. Ogni giro ne riscrive tutte le schede.
     */
    @Test fun fillJoin() {
        assumeTrue(asked == "fill")
        joinRoot.deleteRecursively()
        place.parent.mkdirs()
        val random = Random(2)
        val all = List(80) { ByteArray(if (it < 70) 6_000 + random.nextInt(30_000) else 500_000 + random.nextInt(1_000_000)).also(random::nextBytes) }
        var now = another()
        for ((i, b) in all.withIndex()) {
            if (i == all.size / 2) {
                // metà nascono in una, metà nell'altra
                now = joined(now)
            }
            now.store.add(listOf(SealedSource("file/$i.bin", b, 1_000)))
        }
        File(joinRoot, "expected").writeText(all.map(::digest).sorted().joinToString("\n"))
        Log.i(TAG, "pronto")
        while (true) now = joined(now)
    }

    private fun joined(old: OpenVault): OpenVault {
        val code = RecoveryCode.parse(codes.readLines().last())!!
        old.close()
        place.disk.move(old.folder.root, File(place.parent, "${VaultPlace.WAITING}000-${old.folder.root.name}"))
        val new = another()
        new.join(place.waiting().single(), code)
        return new
    }

    @Test fun checkJoin() {
        assumeTrue(asked == "check")
        val expected = File(joinRoot, "expected").readLines()
        // i codici di tutte quelle fatte: una riga tagliata a metà è di una che non c'è ancora
        val all = codes.readLines().mapNotNull(RecoveryCode::parse).takeLast(3)
        fun opened(f: VaultFolder): Pair<OpenVault, RecoveryCode> = all.firstNotNullOf { c -> runCatching { f.open(c) to c }.getOrNull() }
        fun inside(v: OpenVault) = v.store.items().map { i -> digest(v.store.stream(i.id, i.entries.single().path).use { it.readBytes() }) }
        fun OpenVault.fine() = store.report.run { damaged.isEmpty() && older.isEmpty() && missing.isEmpty() && !foldersLost }
        // com'è all'avvio
        VaultFolder.all(place.parent, place.disk)
        val library = Library(File(joinRoot, "library").also { it.mkdirs() }, vaults = place)
        val home = place.ready(library)!!
        VaultMoves(home, library) {}.settle()
        val there = place.all().map { f -> opened(f).first.use { v -> inside(v).also { assertTrue(v.store.report.damaged.isEmpty()) } } }
        Log.i(TAG, "dentro ${there.map { it.size }}")
        assertEquals("ognuno c'è, una volta sola", expected, there.flatten().sorted())
        opened(home).first.use { v ->
            place.waiting().forEach { v.join(it, opened(it).run { first.close(); second }) }
            assertEquals("e unendole un'altra volta", expected, inside(v).sorted())
            assertTrue(v.fine())
        }
        assertEquals(0, place.waiting().size)
        opened(home).first.use { assertTrue(it.fine()) }
    }

    private companion object {
        const val TAG = "VaultKillTest"
    }
}
