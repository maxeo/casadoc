package net.maxeo.casadoc.soundedit

import android.content.Context
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Le [SoundMap] degli audio aperti, e sul disco quelle degli ultimi: rileggere due ore di audio ogni volta sarebbe troppo. Di un file chiuso per
 * [shut], adesso, non se ne tiene nessuna. Bloccante, salvo [known].
 */
class SoundMaps internal constructor(private val folder: File, private val shut: (File) -> Boolean, private val scan: (File, (Float) -> Unit) -> SoundMap) {
    constructor(context: Context, shut: (File) -> Boolean) : this(File(context.cacheDir, "sound-maps"), shut, { file, step -> SoundMap.scan(context, file, step) })

    /** Una lettura in corso; [dropped] se intanto il file se n'è andato: quello che ne esce non si tiene. */
    private class Reading(val file: File) {
        var dropped = false
    }

    private val all = ConcurrentHashMap<File, Pair<String, SoundMap>>()

    // con questo fermo non si chiama nient'altro: chi dimentica tiene già ferma la libreria
    private val lock = Any()
    private val readings = HashSet<Reading>()

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    // il nome comincia col suo documento, o col percorso: si ritrova anche quando il file non c'è più
    private fun place(file: File) = File(folder, "${hash(Library.ownerIn(file.path))}_${hash("${file.path}|${stamp(file)}")}")
    private fun stamp(file: File) = "${file.length()}|${file.lastModified()}"

    /** Quella già letta di [file]; null se ancora non c'è, o se il file è cambiato. */
    fun known(file: File): SoundMap? = all[file]?.takeIf { it.first == stamp(file) }?.second

    /** Quella di [file], letta adesso se non c'è già. */
    fun of(file: File, step: (Float) -> Unit): SoundMap {
        known(file)?.let { return it }
        val reading = Reading(file)
        synchronized(lock) { readings += reading }
        try {
            val stamp = stamp(file)
            val kept = place(file)
            val old = runCatching { kept.inputStream().buffered(1 shl 16).use { it.source(); SoundMap.read(it) }.also { kept.setLastModified(System.currentTimeMillis()) } }.getOrNull()
            val map = old ?: scan(file, step)
            val stays = file.isFile && !shut(file)
            synchronized(lock) {
                if (stays && !reading.dropped) {
                    if (old == null) store(file, kept, map)
                    all[file] = stamp to map
                }
            }
            return map
        } finally {
            synchronized(lock) { readings -= reading }
        }
    }

    // prima della mappa c'è di che file è
    private fun InputStream.source() = File(DataInputStream(this).readUTF())

    private fun store(file: File, kept: File, map: SoundMap) = try {
        folder.mkdirs()
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEPT - 1).forEach { it.delete() }
        val temp = File(folder, "${kept.name}$PART")
        temp.outputStream().buffered(1 shl 16).use {
            DataOutputStream(it).writeUTF(file.path)
            map.write(it)
        }
        Files.move(temp.toPath(), kept.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (e: IOException) {
        // la prossima volta si rilegge
        AppLog.warning("CasadocSound", LogEvent.FILE_IO, e)
    }

    /** [file] entra in cassaforte: dell'onda e dei segni non resta niente, neanche di quelli che si stanno leggendo. */
    fun forget(file: File) {
        val owner = Library.ownerIn(file.path)
        val own = hash(owner) + "_"
        drop({ it == file || it.startsWith(file) || Library.ownerIn(it.path) == owner }) { it.name.startsWith(own) }
    }

    /** Toglie quelle dei file che non ci sono più, o che sono cambiati, e quelle dei file chiusi. */
    fun tidy() {
        fun gone(file: File) = !file.isFile || shut(file)
        val files = all.keys + synchronized(lock) { readings.map { it.file } }
        val lost = files.filterTo(HashSet(), ::gone)
        // quelle di prima non dicono di che file sono
        val old = folder.listFiles().orEmpty().filterTo(HashSet()) { f ->
            val source = runCatching { f.inputStream().buffered().use { it.source() } }.getOrNull()
            !f.name.endsWith(PART) && (source == null || gone(source) || place(source).name != f.name)
        }
        drop({ it in lost }) { it in old || it.name.endsWith(PART) }
    }

    private fun drop(file: (File) -> Boolean, kept: (File) -> Boolean) = synchronized(lock) {
        for (r in readings) if (file(r.file)) r.dropped = true
        all.keys.removeAll(file)
        folder.listFiles { f -> kept(f) }?.forEach { it.delete() }
    }

    private companion object {
        const val KEPT = 20
        const val PART = ".part"
    }
}
