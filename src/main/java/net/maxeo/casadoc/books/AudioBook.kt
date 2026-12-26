package net.maxeo.casadoc.books

import android.media.MediaMetadataRetriever
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.Mp4
import net.maxeo.casadoc.media.TextFiles
import java.io.File

/** Una parte dell'audiolibro: un capitolo del `.m4b` o un file intero, da [start] a [end] secondi del file [file]. */
class AudioSection(val file: Int, val start: Double, val end: Double, val title: String) {
    val length get() = (end - start).coerceAtLeast(0.0)
}

/** Un audiolibro pronto da sentire: i file, le parti e i tempi del testo di ogni file (vuoti se non ci sono). Si prepara con [load], fuori dal thread principale. */
class AudioBook(
    val files: List<File>, val durations: List<Double>, val sections: List<AudioSection>, val cues: List<List<Cue>>,
    /** Il capitolo di ogni parte, se lo dice il libro stesso; altrimenti si abbinano. */
    val chapters: List<Int>? = null,
) {
    /** Dove comincia ogni file, contando tutti quelli prima: un tempo unico per tutto l'audiolibro. */
    private val before = durations.runningFold(0.0) { sum, d -> sum + d }

    fun global(file: Int, seconds: Double) = before.getOrElse(file) { 0.0 } + seconds

    /** La parte che suona nel file [file] al secondo [seconds]. */
    fun sectionAt(file: Int, seconds: Double): Int {
        val mine = sections.indices.filter { sections[it].file == file }
        return mine.lastOrNull { sections[it].start <= seconds + 0.05 } ?: mine.firstOrNull() ?: 0
    }

    val timed get() = cues.any { it.isNotEmpty() }

    /** Le parti come le vuole l'abbinamento. */
    fun parts() = sections.map { AudioPart(it.title, it.length) }

    companion object {
        val EXTENSIONS = setOf("m4b")

        /** Un file audio, per chi sceglie l'audiolibro. */
        fun isAudio(name: String) = Category.of(name) == Category.AUDIO

        /** I file che mancano: spostati o cancellati. */
        fun missing(link: AudioLink) = link.files.filter { !File(it).isFile }

        /** In ordine naturale di nome: «2» prima di «10». */
        val NATURAL: Comparator<String> = Comparator { a, b ->
            val x = CHUNK.findAll(a.lowercase()).map { it.value }.toList()
            val y = CHUNK.findAll(b.lowercase()).map { it.value }.toList()
            for (i in 0 until minOf(x.size, y.size)) {
                val p = x[i].toBigIntegerOrNull()
                val q = y[i].toBigIntegerOrNull()
                val c = if (p != null && q != null) p.compareTo(q) else x[i].compareTo(y[i])
                if (c != 0) return@Comparator c
            }
            x.size - y.size
        }
        private val CHUNK = Regex("\\d+|\\D+")

        /** Quelli da collegare per i file scelti: uno solo, non `.m4b`, vale con gli altri audio della sua cartella. */
        fun chosen(files: List<File>): List<File> {
            val audio = files.filter { isAudio(it.name) }
            val one = audio.singleOrNull()
            val all = if (one != null && FileTypes.extensionOf(one.name) !in EXTENSIONS) one.parentFile?.listFiles().orEmpty().filter { it.isFile && isAudio(it.name) && !it.name.startsWith('.') } else audio
            return all.sortedWith { a, b -> NATURAL.compare(a.name, b.name) }.take(2000)
        }

        /** Il collegamento per [files], già in ordine: durate lette dai file. */
        fun link(files: List<File>): AudioLink = AudioLink(files.map { it.path }, files.map(::duration))

        fun load(link: AudioLink): AudioBook {
            val files = link.files.map(::File)
            val durations = files.mapIndexed { i, f -> link.durations.getOrNull(i)?.takeIf { it > 0 } ?: duration(f) }
            val sections = ArrayList<AudioSection>()
            for ((i, f) in files.withIndex()) {
                val chapters = if (FileTypes.extensionOf(f.name) in setOf("m4b", "m4a", "mp4")) runCatching { Mp4.chapters(f) }.getOrDefault(emptyList()) else emptyList()
                if (chapters.size > 1) chapters.forEachIndexed { k, c ->
                    sections += AudioSection(i, c.start, chapters.getOrNull(k + 1)?.start ?: durations[i], c.title)
                } else sections += AudioSection(i, 0.0, durations[i], if (files.size == 1) tr(R.string.books_whole_audio) else f.nameWithoutExtension)
            }
            return AudioBook(files, durations, sections, files.map(::timings))
        }

        /** I tempi del testo accanto all'audio: stesso nome, `.lrc`, `.srt` o `.vtt`. */
        fun timings(audio: File): List<Cue> {
            val base = audio.nameWithoutExtension
            val beside = audio.parentFile?.listFiles().orEmpty().filter { it.isFile && it.nameWithoutExtension.equals(base, true) && it.extension.lowercase() in Timings.EXTENSIONS }
            for (f in beside.sortedBy { Timings.EXTENSIONS.indexOf(it.extension.lowercase()) }) {
                if (f.length() > MAX_TIMINGS) continue
                val cues = TextFiles.read(f)?.let(Timings::parse).orEmpty()
                if (cues.isNotEmpty()) return cues
            }
            return emptyList()
        }

        fun duration(file: File): Double = try {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(file.path)
                (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
            }
        } catch (e: Exception) {
            0.0
        }

        private const val MAX_TIMINGS = 20L shl 20
    }
}
