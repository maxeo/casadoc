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
import java.security.MessageDigest
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * L'app uccisa davvero, o il telefono spento, mentre sposta documenti avanti e indietro. In due volte, da fuori: `-e vault fill` non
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

    private companion object {
        const val TAG = "VaultKillTest"
    }
}
