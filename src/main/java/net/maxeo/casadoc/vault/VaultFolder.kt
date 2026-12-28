package net.maxeo.casadoc.vault

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.library.FolderTree
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher

/** Come si chiude la chiave col telefono: [cipher] è quello della chiave [alias], già autorizzato da chi ha il telefono. La [password] solo in Massima. */
class PhoneSeal(val alias: String, val cipher: Cipher, val level: VaultLevel, val password: String? = null) {
    init {
        require((level == VaultLevel.MAXIMUM) == (password != null))
    }
}

/**
 * La cassaforte sul disco (docs/vault-format.md): qui sta quello che si può fare anche da chiusa, cioè leggere come si apre e aprirla. Ne
 * serve una sola per cartella: [working] mette in fila le operazioni che scrivono.
 */
class VaultFolder internal constructor(val root: File, internal val disk: VaultDisk) {
    internal val items = File(root, "items")
    internal val incoming = File(root, "incoming")
    internal val catalog = File(root, "catalog")
    /** C'è finché una tornata da una copia, diventata quella di casa, non ha fatto ripartire i giorni del cestino. */
    internal val returned = File(root, "returned")
    internal val moves = MoveLog(this)
    private val keyFiles = listOf(File(root, "keys"), File(root, "keys.copy"))
    // chi mostra la cassaforte e chi ne fa una copia hanno ognuno la sua: il turno, e se è stata tolta, dev'essere lo stesso per tutti
    private val turn = turns.computeIfAbsent(place(root)) { Turn() }

    /** Una scrittura alla volta, anche lunga. Chi la fa può prendere il blocco della libreria e poi quello dell'archivio, mai al contrario. */
    internal fun <T> working(block: () -> T): T = synchronized(turn) {
        // tolta: chi aspettava il suo turno rifarebbe la cartella, senza chiavi
        if (turn.gone) throw VaultException(VaultProblem.CLOSED)
        block()
    }

    internal fun temp() = File(incoming, UUID.randomUUID().toString())

    /** Toglie i file di un documento in un colpo solo, e poi li cancella: se ci si ferma in mezzo, quel che resta è in `incoming/`. */
    internal fun remove(item: String) {
        val home = File(items, item)
        if (!home.exists()) return
        val gone = temp()
        disk.move(home, gone)
        runCatching { disk.delete(gone) }
    }

    /**
     * Via tutta, se riletta dal disco è vuota davvero; se no non tocca niente. Sparisce in un colpo solo, con un nome che [all] finisce di
     * togliere; la chiave del telefono è di chi chiama.
     */
    internal fun vanish(store: SealedStore) = working {
        store.load(tidy = false)
        if (items.list()?.isEmpty() != true || moves.all().any { it.kind != Move.Kind.GONE }) throw VaultException(VaultProblem.DAMAGED)
        val left = File(root.parentFile, UNFINISHED + root.name)
        try {
            disk.move(root, left)
        } catch (e: IOException) {
            // andata, anche se non si sa se per sempre: dentro non c'è niente, e se torna è vuota
            if (root.exists()) throw e
        }
        turn.gone = true
        // una con lo stesso id può tornare da una copia: è un'altra, e ha un turno suo
        turns.remove(place(root), turn)
        runCatching { disk.delete(left) }
        Unit
    }

    // ---------------------------------------------------------------- chiavi

    /** Le copie leggibili del file delle chiavi, dalla più nuova. Lancia se nessuna si legge: mai rifarle, potrebbero tornare leggibili. */
    fun copies(): List<VaultKeys> {
        // un file che c'è ma non si lascia leggere è un errore del disco, non una copia rovinata
        val read = keyFiles.mapNotNull { f -> if (f.exists()) VaultKeys.parse(f.readBytes()) else null }.sortedByDescending { it.revision }
        return read.ifEmpty { throw VaultException(VaultProblem.DAMAGED) }
    }

    fun keys(): VaultKeys = copies().first()

    /** I nomi delle chiavi del telefono che servono ancora, in tutte e due le copie; anche a quelle tornate da una copia di sicurezza, che nessuno ha ancora aperto. */
    fun aliases(): Set<String> = (listOf(this) + VaultPlace(root.absoluteFile.parentFile!!, disk).waiting()).flatMap { it.everyCopy() }.mapNotNullTo(HashSet()) { it.phone?.alias }

    // chi elimina deve saperle tutte: di una copia rovinata non si sa che chiave voleva
    private fun everyCopy() = copies().also { if (it.size < keyFiles.count(File::exists)) throw VaultException(VaultProblem.DAMAGED) }

    /** Scrive [keys] nelle due copie e le rilegge; se non riesce rimette [before]. Dà quelle scritte, con la loro revisione. */
    internal fun save(keys: VaultKeys, before: VaultKeys?): VaultKeys {
        fun put(k: VaultKeys): VaultKeys {
            // se adesso non si rileggono vale il numero che si sa: ripartendo da uno, una copia di prima sembrerebbe la più nuova
            val next = k.with(revision = maxOf(runCatching { copies() }.getOrNull()?.first()?.revision ?: 0, k.revision, before?.revision ?: 0) + 1)
            val bytes = next.bytes()
            for (f in keyFiles) {
                disk.write(f, temp(), bytes)
                if (!f.readBytes().contentEquals(bytes)) throw IOException("chiavi non rilette")
            }
            return next
        }
        return try {
            put(keys)
        } catch (e: Exception) {
            if (before != null) runCatching { put(before) }
            throw e
        }
    }

    internal fun seal(id: String, key: ByteArray, phone: PhoneSeal): PhoneEnvelope {
        val numbers = phone.password?.let { PasswordNumbers() }
        val inner = if (numbers == null) key else Seals.seal(numbers.key(phone.password), Seals.about(id, "password"), key)
        return PhoneKeys.guarded {
            phone.cipher.updateAAD(Seals.about(id, "phone", phone.level.word))
            PhoneEnvelope(phone.alias, phone.cipher.iv, phone.cipher.doFinal(inner), numbers).also { if (numbers != null) it.inner = inner }
        }
    }

    internal fun seal(id: String, key: ByteArray, code: RecoveryCode): CodeEnvelope = Seals.random(16).let { salt ->
        CodeEnvelope(salt, Seals.seal(Seals.derive(code.secret, salt, Seals.about(id, "code")), Seals.about(id, "code"), key))
    }

    private fun VaultKeys.unseal(code: RecoveryCode): ByteArray? =
        this.code?.let { Seals.open(Seals.derive(code.secret, it.salt, Seals.about(id, "code")), Seals.about(id, "code"), it.sealed) }

    /** Se [code] la apre. */
    fun check(code: RecoveryCode): Boolean {
        val keys = keys()
        if (!keys.hasCode) throw VaultException(VaultProblem.NO_CODE)
        return keys.unseal(code)?.also { it.fill(0) } != null
    }

    // ---------------------------------------------------------------- apertura

    /**
     * Il primo passo col telefono: [cipher] è quello autorizzato per la busta [keys]. In Massima quello che esce è ancora chiuso dalla
     * password: si tiene per i tentativi, senza chiedere ogni volta l'impronta.
     */
    fun unwrap(keys: VaultKeys, cipher: Cipher): PhoneOpening {
        val phone = keys.phone ?: throw VaultException(VaultProblem.KEY_GONE)
        return PhoneKeys.guarded {
            cipher.updateAAD(Seals.about(keys.id, "phone", keys.level.word))
            PhoneOpening(keys, cipher.doFinal(phone.sealed))
        }
    }

    fun open(opening: PhoneOpening, password: String? = null): OpenVault {
        val keys = opening.keys
        // una copia nostra: se intanto si esce dall'app, quella di là si azzera
        val inner = opening.take()
        val numbers = keys.phone!!.password ?: return started(keys, inner)
        val key = password?.let { Seals.open(numbers.key(it), Seals.about(keys.id, "password"), inner) }
        if (key == null) inner.fill(0)
        return started(keys, key ?: throw VaultException(VaultProblem.WRONG_PASSWORD)).also { keys.phone.inner = inner }
    }

    fun open(code: RecoveryCode): OpenVault {
        val copies = copies()
        if (copies.none { it.hasCode }) throw VaultException(VaultProblem.NO_CODE)
        // se un cambio di codice si è fermato fra una copia e l'altra valgono tutti e due
        return copies.firstNotNullOfOrNull { k -> k.unseal(code)?.let { started(k, it) } } ?: throw VaultException(VaultProblem.WRONG_CODE)
    }

    private fun started(keys: VaultKeys, key: ByteArray): OpenVault = working {
        if (key.size != Seals.KEY) throw VaultException(VaultProblem.DAMAGED)
        val previous = keys.previous?.let { Seals.open(key, Seals.about(keys.id, "previous"), it) ?: throw VaultException(VaultProblem.DAMAGED) }
        OpenVault(this, keys, SealedStore(this, keys.id, key, previous)).also { it.start() }
    }

    private class Turn {
        @Volatile var gone = false
    }

    companion object {
        private const val UNFINISHED = ".new-"
        private val turns = ConcurrentHashMap<File, Turn>()
        private fun place(root: File) = root.absoluteFile.normalize()

        /** Le cassaforti che ci sono in [parent]: di solito una, o nessuna. Via quelle rimaste a metà mentre nascevano o mentre si toglievano, che non hanno niente dentro. */
        fun all(parent: File, disk: VaultDisk): List<VaultFolder> = (parent.listFiles() ?: if (parent.exists()) throw IOException("cartella non letta") else emptyArray()).filter { it.isDirectory }.mapNotNull { f ->
            if (f.name.startsWith(UNFINISHED)) {
                runCatching { disk.delete(f) }
                null
            } else if (VaultKeys.validId(f.name)) VaultFolder(f, disk) else null
        }

        /** Una cassaforte nuova e vuota dentro [parent]; compare solo quando è intera. */
        fun create(parent: File, disk: VaultDisk, phone: PhoneSeal, code: RecoveryCode?): OpenVault {
            val id = UUID.randomUUID().toString()
            val making = VaultFolder(File(parent, UNFINISHED + id), disk)
            val key = Seals.random()
            for (f in listOf(making.items, making.incoming)) disk.folder(f)
            making.save(VaultKeys(id, 0, phone.level, making.seal(id, key, phone), code?.let { making.seal(id, key, it) }), null)
            if (code != null && !making.check(code)) throw VaultException(VaultProblem.DAMAGED)
            // anche il catalogo prima di comparire: da lì in poi non c'è più niente che possa non riuscire
            making.started(making.keys(), key.copyOf()).use { it.store.writeFolders(FolderTree()) }
            making.started(making.keys(), key.copyOf()).use { if (it.store.report.foldersLost || !making.catalog.isFile) throw VaultException(VaultProblem.DAMAGED) }
            turns.remove(place(making.root))
            disk.move(making.root, File(parent, id))
            val made = VaultFolder(File(parent, id), disk)
            return made.started(made.keys(), key)
        }
    }
}

/** Quello che è uscito dalla chiave del telefono; [needsPassword] se manca ancora la password. */
class PhoneOpening internal constructor(internal val keys: VaultKeys, private val inner: ByteArray) {
    private var gone = false

    val needsPassword get() = keys.phone?.password != null

    // mai a metà: chi apre mentre un altro azzera non deve ritrovarsi una chiave di zeri, e scriverci
    @Synchronized internal fun take(): ByteArray = if (gone) throw VaultException(VaultProblem.CLOSED) else inner.copyOf()

    /** Quando non serve più. */
    @Synchronized fun forget() {
        gone = true
        inner.fill(0)
    }
}

/** Uno spostamento da finire. Non dice nomi: solo due id a caso, e [stamp] per sapere se l'originale è ancora quello copiato. */
internal data class Move(val kind: Kind, val item: String, val document: String = "", val stamp: String = "") {
    /** [IN]: la copia cifrata è verificata, manca togliere l'originale. [OUT]: quella in chiaro è pronta, manca togliere quella cifrata. [GONE]: tolta, manca il catalogo. */
    enum class Kind { IN, OUT, GONE }
}

/** Il file `moving`: in chiaro, perché uno spostamento si finisce anche da chiusa. */
internal class MoveLog(private val folder: VaultFolder) {
    private val file = File(folder.root, "moving")

    fun all(): List<Move> {
        if (!file.exists()) return emptyList()
        // si toglie sempre dopo aver messo: senza questo elenco, al peggio un documento c'è due volte
        return parse(file.readText()) ?: emptyList()
    }

    fun change(remove: Move? = null, add: Move? = null) {
        folder.disk.write(file, folder.temp(), bytes(all() - listOfNotNull(remove).toSet() + listOfNotNull(add)))
    }

    companion object {
        fun bytes(moves: List<Move>) = Json.write(JsonObject("moves" to JsonArray(moves.map {
            JsonObject("kind" to JsonText(it.kind.name), "item" to JsonText(it.item), "document" to JsonText(it.document), "stamp" to JsonText(it.stamp))
        }))).toByteArray()

        /** Null se non si capisce. */
        fun parse(text: String): List<Move>? = try {
            ((Json.parse(text) as JsonObject)["moves"] as JsonArray).items.map { x ->
                x as JsonObject
                Move(Move.Kind.valueOf(x["kind"].text!!), x["item"].text!!, x["document"].text!!, x["stamp"].text!!).also { require(VaultKeys.validId(it.item) && (it.kind == Move.Kind.GONE || VaultKeys.validId(it.document))) }
            }
        } catch (e: Exception) {
            null
        }
    }
}
