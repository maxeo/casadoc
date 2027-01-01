package net.maxeo.casadoc.soundedit

import android.content.Context
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Le [SoundMap] degli audio aperti, e sul disco quelle degli ultimi: rileggere due ore di audio ogni volta sarebbe troppo. Bloccante, salvo [known]. */
class SoundMaps(private val context: Context) {
    private val folder = File(context.cacheDir, "sound-maps")
    private val all = ConcurrentHashMap<File, Pair<String, SoundMap>>()

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    // il nome comincia col suo documento, o col percorso: si ritrova anche quando il file non c'è più
    private fun place(file: File) = File(folder, "${hash(Library.ownerIn(file.path))}_${hash("${file.path}|${stamp(file)}")}")
    private fun stamp(file: File) = "${file.length()}|${file.lastModified()}"

    /** Quella già letta di [file]; null se ancora non c'è, o se il file è cambiato. */
    fun known(file: File): SoundMap? = all[file]?.takeIf { it.first == stamp(file) }?.second

    /** Quella di [file], letta adesso se non c'è già. */
    fun of(file: File, step: (Float) -> Unit): SoundMap {
        known(file)?.let { return it }
        val stamp = stamp(file)
        val kept = place(file)
        val map = runCatching { kept.inputStream().buffered(1 shl 16).use(SoundMap::read).also { kept.setLastModified(System.currentTimeMillis()) } }.getOrNull() ?: SoundMap.scan(context, file, step).also { store(kept, it) }
        // se è entrato in cassaforte mentre si leggeva non ne resta niente
        if (!file.isFile) forget(file) else all[file] = stamp to map
        return map
    }

    private fun store(kept: File, map: SoundMap) = try {
        folder.mkdirs()
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEPT - 1).forEach { it.delete() }
        val temp = File(folder, "${kept.name}.part")
        temp.outputStream().buffered(1 shl 16).use(map::write)
        Files.move(temp.toPath(), kept.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (e: IOException) {
        // la prossima volta si rilegge
        AppLog.warning("CasadocSound", LogEvent.FILE_IO, e)
    }

    /** [file] entra in cassaforte: dell'onda e dei segni non resta niente. */
    fun forget(file: File) {
        all.keys.removeAll { it == file || it.startsWith(file) }
        val own = hash(Library.ownerIn(file.path)) + "_"
        folder.listFiles { f -> f.name.startsWith(own) }?.forEach { it.delete() }
    }

    private companion object {
        const val KEPT = 20
    }
}
