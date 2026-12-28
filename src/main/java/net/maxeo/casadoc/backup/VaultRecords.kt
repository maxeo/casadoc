package net.maxeo.casadoc.backup

import net.maxeo.casadoc.files.entries
import net.maxeo.casadoc.vault.CARDS
import net.maxeo.casadoc.vault.Move
import net.maxeo.casadoc.vault.MoveLog
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultFolder
import net.maxeo.casadoc.vault.VaultKeys
import net.maxeo.casadoc.vault.VaultPlace
import net.maxeo.casadoc.vault.VaultProblem
import net.maxeo.casadoc.vault.holds
import net.maxeo.casadoc.vault.holdsWhole
import net.maxeo.casadoc.vault.itemNames
import net.maxeo.casadoc.vault.keysToCopy
import java.io.File
import java.io.FileInputStream
import java.io.IOException

// Le cassaforti dentro una copia (docs/backup-format.md): i file cifrati così come sono, senza aprire niente.

private const val KEYS = "keys"
private const val OLD_KEYS = "keys.copy"
private const val CATALOG = "catalog"
private const val MOVING = "moving"
internal const val MAX_VAULTS = 1000
private const val MAX_KEYS = 64 * 1024L
private const val MAX_MOVING = 1024 * 1024L
// una scheda si legge tutta in memoria
private const val MAX_CARD = 64 * 1024 * 1024L

/**
 * Una cassaforte che non si legge ferma la copia: farla senza, giorno dopo giorno, eliminerebbe anche le ultime in cui c'era. Vale anche per
 * un errore del disco: a mano si può scegliere di farla senza, e quella dopo ci riprova.
 */
internal fun <T> readable(block: () -> T): T = try {
    block()
} catch (e: IOException) {
    throw if (e is VaultException && e.problem != VaultProblem.DAMAGED && e.problem != VaultProblem.NEWER) e else BackupException(BackupProblem.VAULT)
}

/** Un errore leggendo un file della cassaforte è suo, e non del posto dove si scrive. */
private class VaultInput(file: File) : FileInputStream(file) {
    override fun read(b: ByteArray, off: Int, len: Int) = readable { super.read(b, off, len) }
}

/** La versione della copia che si sta per fare. Guarda anche che le cassaforti si leggano: prima di scrivere il primo byte. */
internal fun versionFor(place: VaultPlace?): Int {
    val all = readable { place?.all().orEmpty().onEach { it.keysToCopy() } }
    check(all.size <= MAX_VAULTS)
    return if (all.isEmpty()) BackupHeader.VERSION else BackupHeader.WITH_VAULT
}

/**
 * Scrive le cassaforti di [place] un documento alla volta, tenendo ferma la cassaforte solo mentre se ne aprono i file. Le chiavi e il
 * catalogo vengono per primi: una scheda più nuova del catalogo è normale, una più vecchia sembrerebbe riportata indietro.
 */
internal class VaultWriter(private val place: VaultPlace?, private val records: RecordWriter, private val step: (Int, String) -> Unit) {
    private class One(val number: Int, val id: String, val keys: List<ByteArray>, val listed: List<String>) {
        val done = HashSet<String>()
    }

    private val all = LinkedHashMap<VaultFolder, One>()
    private val known get() = all.entries.associate { it.key.root to it }

    private fun folders() = readable { place?.all().orEmpty() }

    private fun begin(f: VaultFolder): One? = f.working {
        if (!f.root.isDirectory) return@working null
        val keys = readable { f.keysToCopy() }
        val one = One(all.size, keys.first().id, keys.map { it.bytes() }, readable { f.itemNames() })
        val catalog = readable { f.catalog.takeIf { it.exists() }?.readBytes() }
        records.vault(one.number, one.id)
        fun put(path: String, bytes: ByteArray) = records.file(path, bytes.size.toLong(), bytes.inputStream()) { step(it, "") }
        put(KEYS, one.keys[0])
        one.keys.getOrNull(1)?.let { put(OLD_KEYS, it) }
        catalog?.let { put(CATALOG, it) }
        records.itemEnd()
        one
    }

    /** Copia i documenti che ancora mancano, e dice se ce n'erano. */
    fun pass(): Boolean {
        var some = false
        for (found in folders()) {
            val f = known[found.root]?.key ?: found
            val one = all[f] ?: (begin(f) ?: continue).also { all[f] = it }
            for (item in there(f)) if (item !in one.done) {
                val home = File(f.items, item)
                val copied = records.snapshot({ f.working(it) }, step = { n, _ -> step(n, "") }, read = ::VaultInput) {
                    if (!home.isDirectory) null else {
                        records.vault(one.number, one.id)
                        val files = readable { home.entries() }.filter { inItem(it.name) }
                        // un documento senza scheda là non si aprirebbe: meglio nessuna copia nuova, e restano quelle di prima
                        if (files.none { it.name in CARDS }) throw BackupException(BackupProblem.VAULT)
                        files.map { "items/$item/${it.name}" to it }
                    }
                }
                if (copied) {
                    one.done += item
                    some = true
                }
            }
        }
        return some
    }

    // può essersene andata intanto, unita a un'altra: i suoi documenti adesso sono di là
    private fun there(f: VaultFolder) = f.working { if (f.root.isDirectory) readable { f.itemNames() } else emptyList() }

    /** Tiene ferme tutte le cassaforti mentre [block] guarda se è stato copiato tutto. */
    fun <T> holding(block: () -> T): T {
        fun hold(left: List<VaultFolder>): T = if (left.isEmpty()) block() else left[0].working { hold(left.drop(1)) }
        return hold(folders())
    }

    /** Da chiamare dentro [holding]. */
    fun complete() = folders().all { f -> known[f.root]?.value?.let { one -> one.done.containsAll(there(f)) } ?: false }

    /** Cambiate le chiavi mentre si copiava, metà delle schede potrebbe non aprirsi con quelle scritte: la copia si rifà. */
    fun finish() {
        for ((f, one) in all) {
            val now = f.working { if (f.root.isDirectory) readable { f.keysToCopy() }.map { it.bytes() } else null }
            if (now != null && (now.size != one.keys.size || now.indices.any { !now[it].contentEquals(one.keys[it]) })) throw BackupException(BackupProblem.CHANGED)
            // il catalogo ricorda ancora quelli usciti mentre si copiava, o prima di un'interruzione: senza dirlo, là sembrerebbero mancare
            val old = if (now == null) emptyList() else f.working { f.moves.all() }.map { it.item }
            val gone = (one.listed + old).distinct().filter { it !in one.done }.take(5000)
            if (gone.isEmpty()) continue
            val bytes = MoveLog.bytes(gone.map { Move(Move.Kind.GONE, it) })
            records.vault(one.number, one.id)
            records.file(MOVING, bytes.size.toLong(), bytes.inputStream()) { step(it, "") }
            records.itemEnd()
        }
    }
}

private fun inItem(name: String) = name in CARDS || VaultKeys.validId(name)

/** Una cassaforte letta da una copia: com'è chiusa, e misura e impronta dei suoi file. */
internal class VaultFound(val number: Int, val id: String) {
    val keys = ArrayList<VaultKeys>()
    val files = LinkedHashMap<String, Pair<Long, String>>()
    val bytes get() = files.values.sumOf { it.first }
    val hasCode get() = keys.any { it.hasCode }
    val digest get() = digestOf(files.map { (path, about) -> "$path|${about.first}|${about.second}" }.sorted())

    /** Se in [place] c'è ancora: solo misure e schede, da poter fare coi blocchi in mano. */
    fun isIn(place: VaultPlace) = place.all().any { it.holds(keys, files) }

    /** Se in [place] c'è, e tutto sano: rilegge i file. */
    fun isWholeIn(place: VaultPlace, step: (Int) -> Unit) = place.all().any { it.holdsWhole(keys, files, step) }
}

/** Controlla le cassaforti di una copia mentre passano: quello che non può averle scritte l'app si rifiuta. */
internal class VaultReader {
    private val all = ArrayList<VaultFound>()
    private val gone = HashSet<Pair<Int, String>>()
    private lateinit var now: VaultFound

    fun begin(number: Int, id: String): VaultFound {
        if (number == all.size && number < MAX_VAULTS && VaultKeys.validId(id)) all += VaultFound(number, id)
        now = all.getOrNull(number)?.takeIf { it.id == id } ?: bad()
        return now
    }

    /** Se [file] ne vuole il contenuto. */
    fun reads(path: String, size: Long) = (path == KEYS || path == OLD_KEYS) && size <= MAX_KEYS || path == MOVING && size <= MAX_MOVING

    fun file(path: String, size: Long, content: ByteArray?) {
        val limit = when (path) {
            KEYS, OLD_KEYS -> MAX_KEYS
            MOVING -> MAX_MOVING
            CATALOG -> MAX_CARD
            else -> {
                val parts = path.split('/')
                if (parts.size != 3 || parts[0] != "items" || !VaultKeys.validId(parts[1]) || !inItem(parts[2])) bad()
                if (parts[2] in CARDS) MAX_CARD else Long.MAX_VALUE
            }
        }
        if (size > limit || path in now.files) bad()
        if (path == KEYS || path == OLD_KEYS) {
            val read = try {
                VaultKeys.parse(content!!)
            } catch (e: VaultException) {
                throw BackupException(BackupProblem.NEWER)
            }
            // senza nessuno dei due involucri non l'aprirebbe nessuno
            if (read == null || read.id != now.id || read.phone == null && !read.hasCode) bad()
            now.keys += read
        }
        // uno spostamento da finire toccherebbe la libreria di qui
        if (path == MOVING) (MoveLog.parse(content!!.decodeToString()) ?: bad()).forEach { if (it.kind != Move.Kind.GONE) bad() else gone += now.number to it.item }
    }

    fun end(files: List<BackupFile>) = files.forEach { now.files[it.path] = it.size to it.sha }

    /** Tutte, a copia finita. */
    fun done(): List<VaultFound> = all.onEach { v ->
        if (KEYS !in v.files) bad()
        // togliere un documento che c'è: al primo avvio sparirebbe
        val items = v.files.keys.mapNotNullTo(HashSet()) { p -> p.takeIf { it.startsWith("items/") }?.split('/')?.get(1) }
        if (gone.any { (n, item) -> n == v.number && item in items }) bad()
    }

    private fun bad(): Nothing = throw BackupException(BackupProblem.DAMAGED)
}
