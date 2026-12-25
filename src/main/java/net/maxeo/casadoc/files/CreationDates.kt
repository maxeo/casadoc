package net.maxeo.casadoc.files

import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.io.File
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** L'ordine per una data che può mancare: chi non ce l'ha va in fondo in tutti e due i versi, e fra loro decide [then]. */
fun <T> byDate(descending: Boolean, date: (T) -> Long?, then: Comparator<T>): Comparator<T> {
    val known = compareBy<T> { date(it) ?: 0L }
    return compareBy<T> { date(it) == null }.then(if (descending) known.reversed() else known).then(then)
}

/**
 * Quando sono nati i file del telefono. Di foto e video è lo scatto: quello che sa l'indice di Android, se no quello scritto nel file, letto
 * con [read]. Degli altri non si sa: Android non tiene la data di creazione, e chiesta al file system ridà quella di modifica (provato su
 * Android 15). Le date lette restano finché il file non cambia, così riaprire una cartella grande non le rilegge.
 */
class CreationDates(private val read: (File) -> Long?) {
    // percorso → (modifica e dimensione, data)
    private val known = object : LinkedHashMap<String, Pair<Long, Long>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, Long>>?) = size > MAX
    }

    /**
     * [entries] con la data di creazione; [indexed] quelle che sa già l'indice di Android, per percorso. I file si aprono a gruppi in
     * parallelo: aprirne migliaia uno dopo l'altro è la parte lenta.
     */
    suspend fun fill(entries: List<FileEntry>, indexed: Map<String, Long> = emptyMap()): List<FileEntry> = coroutineScope {
        entries.chunked(CHUNK).map { part ->
            async(READING) {
                part.map { e ->
                    ensureActive()
                    if (e.created != 0L) e else e.copy(created = of(e, indexed[e.path]))
                }
            }
        }.awaitAll().flatten()
    }

    /** La data di creazione di [e], o [FileEntry.UNKNOWN]. */
    fun of(e: FileEntry, indexed: Long? = null): Long {
        if (e.folder || !hasTaken(e.name)) return FileEntry.UNKNOWN
        if (indexed != null && indexed > 0) return indexed
        val stamp = e.modified * 31 + e.size
        synchronized(known) { known[e.path]?.takeIf { it.first == stamp }?.let { return it.second } }
        val found = runCatching { read(e.file) }.getOrNull()?.takeIf { it > 0 } ?: FileEntry.UNKNOWN
        synchronized(known) { known[e.path] = stamp to found }
        return found
    }

    companion object {
        private const val MAX = 50_000
        private const val CHUNK = 200
        private val READING = Dispatchers.IO.limitedParallelism(4)

        /** Quella dell'app: la cache è una sola per tutte le schermate. */
        val shared by lazy { CreationDates(::readTaken) }

        /** Solo foto e video hanno uno scatto. */
        fun hasTaken(name: String) = Category.of(name).let { it == Category.PHOTOS || it == Category.VIDEOS }

        private val EXIF = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
        private val VIDEO = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss[.SSS]")

        /** Lo scatto scritto in una foto, «2019:05:06 07:08:09», con il suo fuso «+02:00» se c'è, se no in [zone]. */
        fun exifMoment(text: String?, offset: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
            val local = text?.trim()?.let { runCatching { LocalDateTime.parse(it, EXIF) }.getOrNull() } ?: return null
            val at = offset?.trim()?.let { runCatching { ZoneOffset.of(it) }.getOrNull() }
            return (if (at != null) local.atOffset(at).toInstant() else local.atZone(zone).toInstant()).toEpochMilli().takeIf { local.year > 1970 }
        }

        /** La data di un video come la dà Android, «20190506T070809.000Z»; quella dei file che non l'hanno è il 1904 o il 1970. */
        fun videoMoment(text: String?): Long? {
            val t = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val at = runCatching { LocalDateTime.parse(t.removeSuffix("Z"), VIDEO).atOffset(ZoneOffset.UTC) }.recoverCatching { OffsetDateTime.parse(t) }.getOrNull() ?: return null
            return at.toInstant().toEpochMilli().takeIf { at.year > 1970 }
        }

        /** Lo scatto scritto nel file di una foto o di un video; null se non c'è. */
        fun readTaken(file: File): Long? = when (Category.of(file.name)) {
            Category.PHOTOS -> ExifInterface(file).let {
                exifMoment(it.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: it.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED),
                    // le costanti dei fusi ci sono solo da Android 11
                    it.getAttribute("OffsetTimeOriginal") ?: it.getAttribute("OffsetTimeDigitized"))
            }
            Category.VIDEOS -> MediaMetadataRetriever().let { r ->
                try {
                    r.setDataSource(file.path)
                    videoMoment(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
                } finally {
                    r.release()
                }
            }
            else -> null
        }
    }
}
