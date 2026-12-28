package net.maxeo.casadoc.vault

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.library.Library
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import kotlin.system.measureTimeMillis

/**
 * Le chiavi vere del telefono, col PIN scritto da qui: mette e toglie il blocco schermo, quindi solo sull'emulatore. Le prove del motore
 * stanno sul PC; qui si guarda che su Android dia gli stessi risultati.
 */
@RunWith(AndroidJUnit4::class)
class VaultDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.filesDir, "vault-test")
    private val vaults = File(root, "vault")
    private val disk = VaultDisk({ root.usableSpace })
    private var activity: Activity? = null

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    @Before fun setPin() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        root.deleteRecursively()
        vaults.mkdirs()
        shell("locksettings set-pin $PIN")
        assertTrue(context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
    }

    @After fun clearPin() {
        if (Build.HARDWARE !in listOf("ranchu", "goldfish")) return
        activity?.finish()
        shell("locksettings clear --old $PIN")
        shell("locksettings clear --old $OTHER")
        root.deleteRecursively()
        clearPhoneKeys()
    }

    /** La richiesta vera di Android, a cui risponde il PIN scritto da qui; con [pin] null si rinuncia. */
    private fun ask(pin: String? = PIN, cipher: () -> Cipher): Cipher? {
        val on = activity ?: instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).also { activity = it }
        val done = CountDownLatch(1)
        var result: Result<Cipher>? = null
        instrumentation.runOnMainSync {
            VaultAuth.ask(on, "Prova", cipher) {
                result = it
                done.countDown()
            }
        }
        // la richiesta sale con un'animazione: si scrive quando è ferma
        for (i in 0 until 12) {
            if (done.await(2, TimeUnit.SECONDS)) break
            if (pin == null) shell("input keyevent 4") else {
                shell("input text $pin")
                shell("input keyevent 66")
            }
        }
        assertTrue("nessuna risposta", done.await(1, TimeUnit.SECONDS))
        return result?.getOrThrow()
    }

    private fun create(level: VaultLevel = VaultLevel.RECOMMENDED, password: String? = null, code: RecoveryCode? = null): OpenVault {
        val alias = PhoneKeys.create()
        return VaultFolder.create(vaults, disk, PhoneSeal(alias, ask { PhoneKeys.sealing(alias) }!!, level, password), code)
    }

    private fun folder() = VaultFolder.all(vaults, disk).single()

    private fun open(password: String? = null, pin: String = PIN): OpenVault = folder().let { f ->
        val keys = f.keys()
        f.open(f.unwrap(keys, ask(pin) { PhoneKeys.opening(keys.phone!!) }!!), password)
    }

    private fun problem(block: () -> Unit) = assertThrows(VaultException::class.java) { block() }.problem

    @Test fun createOpenChangeAndMove() {
        val library = Library(File(root, "library").also { it.mkdirs() })
        val bytes = ByteArray(20_000_000).also { Random(1).nextBytes(it) }
        val document = library.createFile(bytes.inputStream(), "grande.bin", null)
        val made = create()
        Log.i(TAG, "chip separato: ${PhoneKeys.inStrongBox(made.keys.phone!!.alias)}")
        val moves = VaultMoves(folder(), library) {}
        val item: String
        val time = measureTimeMillis { item = moves.moveIn(made.store, document, null) }
        Log.i(TAG, "20 MB dentro in $time ms")
        made.close()

        // chi non passa dalla richiesta non usa la chiave
        val keys = folder().keys()
        assertEquals(VaultProblem.KEY_BUSY, problem { folder().unwrap(keys, PhoneKeys.opening(keys.phone!!)) })
        assertNull(ask(null) { PhoneKeys.opening(keys.phone!!) })

        // un altro livello: chiave nuova, e la vecchia se ne va dopo
        val old = keys.phone!!.alias
        val opened = open()
        val alias = PhoneKeys.create()
        opened.reseal(PhoneSeal(alias, ask { PhoneKeys.sealing(alias) }!!, VaultLevel.MAXIMUM, "lunga e difficile"))
        PhoneKeys.tidy(listOf(old, alias), listOf(folder()))
        assertEquals(VaultProblem.KEY_GONE, problem { PhoneKeys.opening(keys.phone!!) })
        assertFalse(old == folder().keys().phone!!.alias)
        opened.close()
        assertEquals(VaultProblem.WRONG_PASSWORD, problem { open("sbagliata") })
        open("lunga e difficile").use { v ->
            val back = VaultMoves(folder(), library) {}.moveOut(v.store, item, null)
            assertTrue(bytes.contentEquals(library.file(back)!!.readBytes()))
        }
    }

    /** Cambiare il PIN non toglie la chiave; togliere il blocco schermo sì, per sempre, e allora apre solo il codice. */
    @Test fun screenLock() {
        val code = RecoveryCode.create()
        val id = create(code = code).use { it.store.add(listOf(SealedSource("a.txt", "ciao".toByteArray(), 0))).id }
        shell("locksettings set-pin --old $PIN $OTHER")
        open(pin = OTHER).use { assertNotNull(it.store.item(id)) }
        shell("locksettings clear --old $OTHER")
        val phone = folder().keys().phone!!
        assertEquals(VaultProblem.KEY_GONE, problem { PhoneKeys.opening(phone) })
        assertEquals("senza blocco schermo la chiave non nasce", VaultProblem.KEY_BUSY, problem { PhoneKeys.create() })
        shell("locksettings set-pin $PIN")
        assertEquals(VaultProblem.KEY_GONE, problem { PhoneKeys.opening(phone) })
        folder().open(code).use {
            assertEquals("ciao", it.store.stream(id, "a.txt").use { s -> String(s.readBytes()) })
            val alias = PhoneKeys.create()
            it.reseal(PhoneSeal(alias, ask { PhoneKeys.sealing(alias) }!!, VaultLevel.RECOMMENDED))
        }
        open().use { assertNotNull(it.store.item(id)) }
    }

    private companion object {
        const val TAG = "VaultDeviceTest"
        const val PIN = "1234"
        const val OTHER = "5678"
    }
}
