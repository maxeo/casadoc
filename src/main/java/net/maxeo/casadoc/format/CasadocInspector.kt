package net.maxeo.casadoc.format

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Una parte trovata in un casadoc. [known]: l'app sa che cos'è; [listed]: il manifesto la nomina, o non ce n'è bisogno. */
class CasadocPart(val name: String, val size: Long, val sha: String, val known: Boolean, val listed: Boolean)

/** Com'è fatto un casadoc, anche rovinato o di una versione che non si conosce: quello che non si è potuto leggere è null o vuoto. */
class CasadocReport(
    val packed: Long, val container: Int?, val version: String?,
    /** Il manifesto rimesso in ordine, o com'è scritto se non è JSON. */
    val manifest: String?,
    val parts: List<CasadocPart>, val missing: List<String>,
    /** L'impronta del contenuto; [verified] se è la stessa che trova il lettore dell'app. */
    val digest: String?, val verified: Boolean,
    /** Perché l'app non lo aprirebbe. */
    val problem: UiText?,
) {
    val unpacked get() = parts.sumOf { it.size }
}

/**
 * Guarda dentro un casadoc senza estrarne niente e senza fermarsi al primo sbaglio, come fa invece [CasadocReader]: che lo si possa aprire lo
 * dice comunque lui, in una seconda lettura. [goOn] dà falso per smettere. Bloccante.
 */
class CasadocInspector(private val goOn: () -> Boolean = { true }) {
    private class Found(val name: String, val size: Long, val sha: ByteArray)

    fun inspect(open: () -> InputStream): CasadocReport {
        val found = ArrayList<Found>()
        var container: Int? = null
        var manifest: ByteArray? = null
        var visit: ByteArray? = null
        var whole = false
        val packed = open().use { source ->
            val counted = Counted(source)
            try {
                val head = ByteArray(CasadocFormat.MAGIC.size + 1)
                if (counted.readFully(head) && CasadocFormat.isCasadoc(head)) {
                    container = head.last().toInt() and 0xff
                    if (container == CasadocFormat.CONTAINER_VERSION) {
                        val tar = TarReader(BrotliInputStream(counted))
                        while (found.size < CasadocReader.MAX_ENTRIES) {
                            val e = tar.next() ?: break
                            if (e.type != '0') continue
                            val keep = if ((e.name == CasadocFormat.MANIFEST || e.name == CasadocFormat.VISIT) && e.size <= CasadocFormat.MAX_JSON_BYTES) ByteArrayOutputStream() else null
                            found += Found(e.name, e.size, hash(tar, keep))
                            if (keep != null) if (e.name == CasadocFormat.MANIFEST) manifest = keep.toByteArray() else visit = keep.toByteArray()
                        }
                        whole = true
                    }
                }
            } catch (e: IOException) {
                // rovinato da qui in poi: resta quello che si è letto
            } catch (e: RuntimeException) {
                // il decompressore, su dati costruiti apposta
            }
            counted.drain()
        }
        val json = parsed(manifest)
        // l'audio da ascoltare di una visita lo nomina il suo file, non il manifesto
        val listening = (parsed(visit)?.get("listening") as? JsonObject)?.fields?.values.orEmpty().mapNotNull { it.text }
        val named = listening + listOf("audio", "allegati").flatMap { (json?.get(it) as? JsonArray)?.items.orEmpty() }.mapNotNull { (it as? JsonObject)?.get("file").text }
        val kind = json?.get("tipologia").text ?: CasadocFormat.KIND_NOTES
        val needed = listOfNotNull(CasadocFormat.MANIFEST, CasadocFormat.TEXT.takeIf { json != null && kind == CasadocFormat.KIND_NOTES }, CasadocFormat.VISIT.takeIf { kind == CasadocFormat.KIND_VISIT }) + named
        val names = found.mapTo(HashSet()) { it.name.lowercase() }
        val listed = named.mapTo(HashSet()) { it.lowercase() }
        val digest = if (whole) CasadocReader.digestOf(found.map { CasadocReader.entryHash(it.name, it.size, it.sha) }) else null
        var problem: UiText? = null
        val read = try {
            open().use { CasadocReader(progress = { goOn() }).read(it).digest }
        } catch (e: CasadocException) {
            problem = e.text
            null
        }
        return CasadocReport(packed, container, (json?.get("versione") as? JsonNumber)?.raw, json?.let(Json::write) ?: manifest?.toString(Charsets.UTF_8),
            found.map { f -> CasadocPart(f.name, f.size, f.sha.joinToString("") { "%02x".format(it) }, known(f.name), !Regex("(audio|attachments)/.*").matches(f.name) || f.name.lowercase() in listed) },
            // di un archivio letto a metà non si sa che cosa manchi
            if (whole) needed.distinct().filter { it.lowercase() !in names } else emptyList(), digest, digest != null && digest == read, problem)
    }

    private fun parsed(json: ByteArray?) = json?.let { runCatching { Json.parse(it.toString(Charsets.UTF_8)) }.getOrNull() } as? JsonObject

    /** Quello che l'app sa usare; un'estensione o un altro JSON il formato li permette, ma sono di qualcun altro. */
    private fun known(name: String): Boolean {
        val rest = name.substringAfter('/', "")
        return name in setOf(CasadocFormat.MANIFEST, CasadocFormat.TEXT, CasadocFormat.VISIT, CasadocFormat.VIDEO) || name.startsWith("images/") && CasadocFormat.validImageName(rest) ||
            name.startsWith("audio/") && CasadocFormat.validAudioName(rest) || name.startsWith("attachments/") && CasadocFormat.validAttachmentName(rest)
    }

    private val buffer = ByteArray(64 * 1024)

    private fun hash(tar: TarReader, keep: ByteArrayOutputStream?): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        while (true) {
            if (!goOn()) throw CasadocCancelled()
            val n = tar.read(buffer)
            if (n < 0) return sha.digest()
            sha.update(buffer, 0, n)
            keep?.write(buffer, 0, n)
        }
    }

    private inner class Counted(private val input: InputStream) : InputStream() {
        private var total = 0L
        override fun read(): Int = input.read().also { if (it >= 0) total++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = input.read(b, off, len).also { if (it > 0) total += it }

        fun readFully(b: ByteArray): Boolean {
            var at = 0
            while (at < b.size) at += read(b, at, b.size - at).also { if (it < 0) return false }
            return true
        }

        /** Fino in fondo, per sapere quanto è lungo. */
        fun drain(): Long {
            try {
                while (goOn() && read(buffer, 0, buffer.size) >= 0) Unit
            } catch (e: IOException) {
                // si conta quello che si legge
            }
            return total
        }
    }
}
