package net.maxeo.casadoc.vault

import net.maxeo.casadoc.library.Library
import java.io.File
import java.io.IOException
import java.time.OffsetDateTime
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** L'app che muore: non passa da nessun catch di Exception, e da lì in poi non fa più niente. */
class Killed : Error()

/** Che cosa succede al passo numero [at]: l'app muore, un passo solo non riesce, o il disco da lì in poi è pieno. */
enum class Trouble { KILLED, FAILED, FULL }

class Breaker(private val at: Int = Int.MAX_VALUE, private val trouble: Trouble = Trouble.KILLED) : () -> Unit {
    var steps = 0
        private set

    // si contano da quando comincia la parte da provare
    var armed = false
    val hit get() = steps > at

    override fun invoke() {
        if (!armed) return
        val n = steps++
        when (trouble) {
            Trouble.KILLED -> if (n >= at) throw Killed()
            Trouble.FAILED -> if (n == at) throw IOException("finto")
            Trouble.FULL -> if (n >= at) throw IOException("ENOSPC")
        }
    }
}

/** Le chiavi del telefono, finte: come il Keystore, si perdono tutte insieme e non dicono perché. */
class FakePhone {
    val keys = HashMap<String, SecretKey>()

    /** Con la chiave [alias] se c'è già, se no con una nuova. */
    fun seal(level: VaultLevel, password: String? = null, alias: String = "casadoc_vault_" + UUID.randomUUID()): PhoneSeal {
        val key = keys.getOrPut(alias) { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
        return PhoneSeal(alias, Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }, level, password)
    }

    fun cipher(e: PhoneEnvelope): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(Cipher.DECRYPT_MODE, keys[e.alias] ?: throw VaultException(VaultProblem.KEY_GONE), GCMParameterSpec(128, e.nonce))
    }
}

/** Un telefono di prova: libreria, cassaforte e chiavi. [again] riparte come dopo che l'app è morta. */
class VaultKit(val root: File, val phone: FakePhone = FakePhone(), val breaker: Breaker = Breaker()) {
    private var time = OffsetDateTime.parse("2026-12-27T10:00:00+01:00")
    val vaults = File(root, "vault").also { it.mkdirs() }
    val disk = VaultDisk({ vaults.usableSpace }, breaker)
    val library = Library(File(root, "library").also { it.mkdirs() }, { time.also { time = time.plusSeconds(1) } }, vaults = VaultPlace(vaults, disk))
    val place = VaultPlace(vaults, disk)
    val forgotten = ArrayList<File>()

    val folder get() = VaultFolder.all(vaults, disk).single()

    fun create(level: VaultLevel = VaultLevel.RECOMMENDED, password: String? = null, code: RecoveryCode? = null) = VaultFolder.create(vaults, disk, phone.seal(level, password), code)

    fun open(folder: VaultFolder = this.folder, password: String? = null): OpenVault = folder.keys().let { folder.open(folder.unwrap(it, phone.cipher(it.phone!!)), password) }

    fun moves(folder: VaultFolder) = VaultMoves(folder, library) { forgotten += it }

    fun again(breaker: Breaker = Breaker()) = VaultKit(root, phone, breaker)

    companion object {
        /** Tutto quello che c'è in [folder]: percorso e contenuto. */
        fun picture(folder: File): Map<String, String> = folder.walkTopDown().filter { it.isFile }.associate { it.relativeTo(folder).invariantSeparatorsPath to it.readBytes().contentHashCode().toString() + "/" + it.length() }

        /** Dove si trova [word] sotto [folder], nei nomi o nei contenuti, in UTF-8 o UTF-16. */
        fun find(folder: File, word: String): List<String> {
            val wanted = listOf(word.toByteArray(), word.toByteArray(Charsets.UTF_16LE), word.toByteArray(Charsets.UTF_16BE), word.toByteArray().base64().dropLast(4).toByteArray())
            return folder.walkTopDown().filter { f ->
                word in f.name || f.isFile && String(f.readBytes(), Charsets.ISO_8859_1).let { text -> wanted.any { String(it, Charsets.ISO_8859_1) in text } }
            }.map { it.relativeTo(folder).invariantSeparatorsPath }.toList()
        }
    }
}
