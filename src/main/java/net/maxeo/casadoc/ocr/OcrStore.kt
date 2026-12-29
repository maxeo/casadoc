package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.pdf.PageText
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Il testo riconosciuto, conservato su disco in [folder] (nella cache privata dell'app): una cartella per file, col nome preso dal
 *  suo contenuto, e dentro una voce per pagina. Oltre [limit] byte se ne vanno i file usati meno di recente. [scripts] sono le
 *  scritture che si riconoscono adesso: quello che si era letto con altre si rifà. Tutto bloccante. */
class OcrStore(private val folder: File, private val limit: Long = 40_000_000, private val scripts: () -> Collection<OcrScript> = { listOf(OcrScript.LATIN) }) {
    // col solo latino resta il numero di sempre: il testo già conservato vale ancora
    private val version get() = VERSION + 256 * (scripts().sumOf { 1 shl it.ordinal } - 1)

    /** Le pagine già riconosciute del file [key], o le sole fra queste che stanno in [only]. Una voce rovinata è come se non ci fosse. */
    fun read(key: String, only: IntRange? = null): Map<Int, PageText> {
        val own = File(folder, key)
        val files = own.listFiles() ?: return emptyMap()
        own.setLastModified(System.currentTimeMillis())
        return files.mapNotNull { f -> f.name.toIntOrNull()?.takeIf { only == null || it in only }?.let { i -> page(f)?.let { i to it } } }.toMap()
    }

    /** Se lo spazio è finito non si conserva, e basta. */
    fun write(key: String, index: Int, page: PageText) {
        val own = File(folder, key)
        val half = File(own, "$index.tmp")
        try {
            own.mkdirs()
            DataOutputStream(half.outputStream().buffered()).use { out ->
                out.writeInt(version)
                out.writeInt(page.text.length)
                out.writeChars(page.text)
                for (b in page.boxes) out.writeShort((b.coerceIn(0f, 1f) * 65535f + 0.5f).toInt())
            }
            if (!half.renameTo(File(own, "$index"))) half.delete()
            own.setLastModified(System.currentTimeMillis())
            trim(own)
        } catch (e: IOException) {
            half.delete()
        }
    }

    /** Dimentica il testo di un file che si sta per buttare, o di quelli che stanno in una cartella. */
    fun forget(gone: File) {
        if (folder.list().isNullOrEmpty()) return
        for (file in gone.walkTopDown()) try {
            if (file.isFile && canHaveText(file)) File(folder, key(file)).deleteRecursively()
        } catch (e: IOException) {
            // non si legge: gli altri sì
        }
    }

    // l'impronta costa: non si calcola di un video, che non ha mai testo riconosciuto
    private fun canHaveText(file: File): Boolean {
        val head = ByteArray(FileTypes.HEAD)
        val size = maxOf(0, file.inputStream().use { it.read(head) })
        return FileTypes.kindOf(head.copyOf(size), file.name, "").let { it == FileKind.PDF || it == FileKind.PHOTO || it == FileKind.OTHER }
    }

    private fun page(file: File): PageText? = try {
        DataInputStream(file.inputStream().buffered()).use { input ->
            val made = input.readInt()
            val length = input.readInt()
            if (made != version || length < 0 || file.length() != 8 + length * 10L) null
            else PageText(String(CharArray(length) { input.readChar() }), FloatArray(length * 4) { input.readUnsignedShort() / 65535f })
        }
    } catch (e: IOException) {
        null
    }

    private fun trim(keep: File) {
        val all = folder.listFiles().orEmpty().map { it to it.listFiles().orEmpty().sumOf(File::length) }.sortedBy { it.first.lastModified() }
        var total = all.sumOf { it.second }
        for ((old, size) in all) {
            if (total <= limit) break
            if (old == keep) continue
            old.deleteRecursively()
            total -= size
        }
    }

    companion object {
        /** Da aumentare se cambia il riconoscimento o il formato: le voci vecchie si rifanno. */
        private const val VERSION = 1

        /** Il nome di un file dal suo contenuto (SHA-256); [check] a ogni pezzo può interrompere. */
        fun key(file: File, check: () -> Unit = {}): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            file.inputStream().use { input ->
                while (true) {
                    check()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
