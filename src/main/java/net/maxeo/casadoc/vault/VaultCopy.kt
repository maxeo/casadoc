package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.entries
import java.io.File
import java.io.IOException
import java.security.DigestOutputStream
import java.security.MessageDigest

// Quello che serve a una copia di sicurezza, tutto senza chiave: la cassaforte esce com'è, ancora cifrata.

/** Le schede di un documento: quella vera, e quella che un'unione interrotta non ha ancora messo al suo posto. */
internal val CARDS = listOf("meta", "meta.new")

internal fun VaultFolder.itemNames(): List<String> =
    items.entries().filter { VaultKeys.validId(it.name) }.onEach { if (!it.isDirectory) throw IOException("documento non letto") }.map { it.name }.sorted()

// il catalogo conta come le schede: è l'unico a sapere le cartelle, e se non è lo stesso quella della copia può servire
private const val CATALOG = "catalog"
private fun judged(path: String) = path == CATALOG || path.startsWith("items/")
private fun small(f: File) = f.name in CARDS || f.name == CATALOG

/**
 * Il file delle chiavi come va nella copia, dal più nuovo; di solito uno solo. L'involucro del telefono si toglie se c'è quello del codice,
 * perché altrove non serve; se il codice non c'è resta, o la copia non si aprirebbe più nemmeno su questo telefono.
 */
internal fun VaultFolder.keysToCopy(): List<VaultKeys> = copies().distinctBy { it.revision }.map { if (it.hasCode) it.with(phone = null) else it }

private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

/** Cambia quando cambia qualcosa da copiare. Le schede hanno un nonce nuovo ogni volta che si riscrivono: basta la loro impronta, e i file li dicono loro. */
internal fun VaultFolder.stamps(): List<String> = working {
    keysToCopy().map { "keys|" + sha(it.bytes()) } + listOf("catalog|" + if (catalog.exists()) sha(catalog.readBytes()) else "") +
        itemNames().map { item -> item + CARDS.map { File(File(items, item), it) }.filter { it.exists() }.joinToString("") { "|" + sha(it.readBytes()) } }
}

/**
 * Se qui c'è già tutto quello che dice una copia: gli stessi modi di aprirla e le stesse schede, coi loro file, e lo stesso catalogo. [files] dà misura e impronta
 * di ogni percorso. Dei file guarda solo la misura: basta a sapere se intanto è cambiato qualcosa, ma che siano sani lo dice [holdsWhole].
 */
internal fun VaultFolder.holds(keys: List<VaultKeys>, files: Map<String, Pair<Long, String>>): Boolean = try {
    val own = copies()
    keys.all { k ->
        own.any { it.id == k.id && (k.code == null || it.code?.sealed.contentEquals(k.code.sealed)) && (k.phone == null || it.phone?.sealed.contentEquals(k.phone.sealed)) }
    } && files.all { (path, about) ->
        !judged(path) || File(root, path).let { f ->
            f.isFile && f.length() == about.first && (!small(f) || sha(f.readBytes()) == about.second)
        }
    }
} catch (e: IOException) {
    // nel dubbio si tiene anche quella della copia
    false
}

/** Come [holds], rileggendo i file fino in fondo: uno rovinato qui non deve far scartare quello buono della copia. Può essere lunga. */
internal fun VaultFolder.holdsWhole(keys: List<VaultKeys>, files: Map<String, Pair<Long, String>>, step: (Int) -> Unit): Boolean = holds(keys, files) && try {
    files.all { (path, about) ->
        !judged(path) || File(root, path).let { f ->
            // schede e catalogo li ha già riletti
            small(f) || MessageDigest.getInstance("SHA-256").let { sha ->
                f.inputStream().use { it.pour(DigestOutputStream(Nowhere, sha), step) }
                sha.digest().hex() == about.second
            }
        }
    }
} catch (e: IOException) {
    false
}
