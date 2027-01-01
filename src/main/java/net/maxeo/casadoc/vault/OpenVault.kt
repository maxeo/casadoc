package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.web.screen.ScreenBar

/** La cassaforte aperta: i documenti sono in [store], qui sta come si riaprirà. */
class OpenVault internal constructor(val folder: VaultFolder, private var written: VaultKeys, val store: SealedStore) : AutoCloseable {
    init {
        try {
            ScreenBar.check()
        } catch (e: VaultException) {
            store.close()
            throw e
        }
    }

    val keys: VaultKeys get() = written

    /** Dopo un'apertura riuscita, e solo allora, si mette a posto quello che era rimasto a metà. */
    internal fun start() {
        try {
            store.load(tidy = true)
        } catch (e: Exception) {
            store.close()
            throw e
        }
        runCatching {
            // le due copie del file delle chiavi tornano uguali prima di riscrivere le schede: se no una potrebbe non aprirle più
            val copies = folder.copies()
            if (copies.size < 2 || copies[0].revision != copies[1].revision || copies[0].revision != written.revision) written = folder.save(written, null)
            if (store.rotating) finishRotation()
        }
    }

    /**
     * Porta qui i documenti di [other], una di quelle a parte ([VaultPlace.waiting]) aperta col suo codice o col telefono; se passano tutti,
     * [other] si chiude e se ne va. Si può rifare: riprende da dove era. Bloccante, e può essere lunga: rilegge i documenti che sembrano già
     * qui, senza fermare gli altri. [progress] dà i byte riletti.
     */
    fun join(other: OpenVault, progress: Progress = Progress(), now: Long = System.currentTimeMillis()): JoinReport = VaultUnion(this).join(other, progress, now)

    /** Come sopra, aprendo [waiting] col suo [code]: quello di quando la copia è stata fatta. */
    fun join(waiting: VaultFolder, code: RecoveryCode, progress: Progress = Progress(), now: Long = System.currentTimeMillis()): JoinReport = waiting.open(code).use { join(it, progress, now) }

    /**
     * Quello che una copia di sicurezza ha riportato di questa stessa cassaforte, e che aspettava la chiave: da chiamare dopo l'apertura, in
     * sottofondo. Come [join] può essere lunga; annullata, o se la cassaforte si chiude a metà, riprende la volta dopo. Se non aspetta niente
     * finisce subito.
     */
    fun joinSame(progress: Progress = Progress(), now: Long = System.currentTimeMillis()): JoinReport = VaultUnion(this).joinSame(progress, now)

    private fun finishRotation() {
        store.finishRotation()
        written = folder.save(written.with(previous = null), written)
    }

    /** Un altro livello, un'altra password o un'altra chiave del telefono: i file non cambiano. Poi la chiave del telefono di prima si può eliminare. */
    fun reseal(phone: PhoneSeal) = folder.working {
        written = store.withKey { folder.save(written.with(level = phone.level, phone = folder.seal(written.id, it, phone)), written) }
    }

    /** Il codice a una cassaforte che non l'aveva. Per cambiarlo c'è [renewCode]: chi avesse quello vecchio e una chiave vecchia non deve aprire più niente. */
    fun addCode(code: RecoveryCode) = folder.working {
        check(!written.hasCode)
        written = store.withKey { folder.save(written.with(code = folder.seal(written.id, it, code)), written) }
        if (!folder.check(code)) throw VaultException(VaultProblem.DAMAGED)
    }

    /**
     * Un codice nuovo al posto di quello di prima. Cambia anche la chiave della cassaforte e riscrive le schede, non i file; se ci si ferma si
     * finisce alla prossima apertura. Le copie di sicurezza già fatte si aprono ancora col codice di allora.
     */
    fun renewCode(code: RecoveryCode, phone: PhoneSeal) = folder.working {
        if (store.rotating) finishRotation()
        if (folder.moves.all().any { it.kind != Move.Kind.GONE }) throw VaultException(VaultProblem.CHANGING)
        val next = Seals.random()
        written = store.withKey { now ->
            folder.save(written.with(level = phone.level, phone = folder.seal(written.id, next, phone), code = folder.seal(written.id, next, code),
                previous = Seals.seal(next, Seals.about(written.id, "previous"), now)), written)
        }
        store.rotate(next)
        next.fill(0)
        // da qui il codice nuovo vale già: se le schede non si riscrivono tutte adesso, si riprende aprendo
        runCatching { finishRotation() }
        Unit
    }

    /** Se [password] è quella di adesso; null se non si può dire, perché si è entrati col codice. Lento apposta. */
    fun isPassword(password: String): Boolean? {
        val phone = written.phone ?: return null
        val inner = phone.inner ?: return null
        return Seals.open(phone.password!!.key(password), Seals.about(written.id, "password"), inner)?.also { it.fill(0) } != null
    }

    override fun close() {
        store.close()
        written.phone?.run {
            inner?.fill(0)
            inner = null
        }
    }
}
