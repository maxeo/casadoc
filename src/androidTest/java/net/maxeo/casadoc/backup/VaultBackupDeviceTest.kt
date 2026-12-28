package net.maxeo.casadoc.backup

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.vault.PhoneKeys
import net.maxeo.casadoc.vault.PhoneSeal
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.SealedSource
import net.maxeo.casadoc.vault.VaultAuth
import net.maxeo.casadoc.vault.VaultDisk
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultFolder
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultPlace
import net.maxeo.casadoc.vault.VaultProblem
import net.maxeo.casadoc.vault.clearPhoneKeys
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Una cassaforte che va in una copia e torna, con le chiavi vere del Keystore. Mette e toglie il blocco schermo: solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class VaultBackupDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.filesDir, "vault-backup-test")
    private val file = File(root, "copia.casadocbackup")
    private val place = VaultPlace(File(root, "vault"), VaultDisk({ root.usableSpace }))
    private val library by lazy { Library(File(root, "library").also { it.mkdirs() }, vaults = place) }
    private val big = ByteArray(5_000_000).also { Random(3).nextBytes(it) }
    private var activity: Activity? = null

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    @Before fun setPin() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        root.deleteRecursively()
        place.parent.mkdirs()
        shell("locksettings set-pin $PIN")
        assertTrue(context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
    }

    @After fun clearPin() {
        if (Build.HARDWARE !in listOf("ranchu", "goldfish")) return
        activity?.finish()
        shell("locksettings clear --old $PIN")
        root.deleteRecursively()
        clearPhoneKeys()
    }

    /** La richiesta vera di Android, a cui risponde il PIN scritto da qui. */
    private fun ask(cipher: () -> Cipher): Cipher {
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
            shell("input text $PIN")
            shell("input keyevent 66")
        }
        assertTrue("nessuna risposta", done.await(1, TimeUnit.SECONDS))
        return result!!.getOrThrow()
    }

    private fun create(code: RecoveryCode?): OpenVault {
        val alias = PhoneKeys.create()
        return VaultFolder.create(place.parent, place.disk, PhoneSeal(alias, ask { PhoneKeys.sealing(alias) }, VaultLevel.RECOMMENDED), code)
    }

    private fun open(f: VaultFolder): OpenVault = f.keys().let { keys -> f.open(f.unwrap(keys, ask { PhoneKeys.opening(keys.phone!!) })) }

    private fun copy() = file.outputStream().use { library.writeBackup(it, null, BackupContents(true), "prova") { _, _ -> } }

    private fun bring(): RestorePlan = file.inputStream().use { library.planRestore(it, null, true) }.also { plan -> file.inputStream().use { library.restoreBackup(it, null, plan) } }

    private fun assertBig(v: OpenVault) = assertTrue(v.store.stream(v.store.items().single().id, "file/grande.bin").use { it.readBytes() }.contentEquals(big))

    /** Senza codice: tolta la cassaforte ma non la chiave, la copia si riapre qui come prima. Tolto il blocco schermo, più. */
    @Test fun withoutACodeTheSamePhoneOpensIt() {
        create(null).use { it.store.add(listOf(SealedSource("file/grande.bin", big, 1))) }
        copy()
        place.home()!!.root.deleteRecursively()
        assertNull(place.home())
        assertEquals(VaultBack.PHONE, bring().vaults.single().back)
        open(place.home()!!).use(::assertBig)
        shell("locksettings clear --old $PIN")
        val phone = place.home()!!.keys().phone!!
        assertEquals(VaultProblem.KEY_GONE, assertThrows(VaultException::class.java) { PhoneKeys.opening(phone) }.problem)
    }

    /** Col codice: si apre con quello, poi si richiude con una chiave nuova del telefono. */
    @Test fun theCodeOpensItAndThePhoneTakesOver() {
        val code = RecoveryCode.create()
        create(code).use { it.store.add(listOf(SealedSource("file/grande.bin", big, 1))) }
        copy()
        val old = place.home()!!.aliases()
        place.home()!!.root.deleteRecursively()
        PhoneKeys.tidy(old, place.all())
        assertFalse(PhoneKeys.exists(old.single()))
        assertEquals(VaultBack.CODE, bring().vaults.single().back)
        val f = place.home()!!
        assertNull(f.keys().phone)
        f.open(code).use { v ->
            assertBig(v)
            val alias = PhoneKeys.create()
            v.reseal(PhoneSeal(alias, ask { PhoneKeys.sealing(alias) }, VaultLevel.RECOMMENDED))
            PhoneKeys.tidy(listOf(alias), place.all())
        }
        open(f).use(::assertBig)
    }

    /** Una a parte senza codice tiene viva la sua chiave finché non è unita a quella di casa. */
    @Test fun theWaitingOneIsJoined() {
        create(null).use { it.store.add(listOf(SealedSource("file/grande.bin", big, 1))) }
        copy()
        val old = place.home()!!.aliases()
        place.home()!!.root.deleteRecursively()
        create(null).close()
        assertEquals(VaultBack.OTHER_PHONE, bring().vaults.single().back)
        PhoneKeys.tidy(old, listOf(place.home()!!))
        open(place.home()!!).use { v ->
            open(place.waiting().single()).use { assertEquals(1, v.join(it).added) }
            assertBig(v)
        }
        assertTrue(place.waiting().isEmpty())
    }

    private companion object {
        const val PIN = "1234"
    }
}
