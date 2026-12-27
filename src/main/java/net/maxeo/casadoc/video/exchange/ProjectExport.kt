package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/**
 * Un montaggio pronto da dare a un altro programma: prima di scriverlo si sanno il peso, [losses] che cosa non passa, e [missing] i file che non ci sono più.
 * [document] è il progetto, che cerca i file nella cartella `media/` accanto a sé.
 */
class ProjectExport private constructor(val format: ExchangeFormat, val documentName: String, val document: ByteArray, val media: List<ExportMedia>, val losses: List<Loss>, val missing: List<File>) {
    /** Il nome proposto per lo ZIP. */
    val zipName = documentName.removeSuffix("." + format.extension) + ".zip"

    /** Il peso previsto dello ZIP: i video non si comprimono, quindi è quasi esatto. */
    val bytes = document.size / 8L + 1000 + media.sumOf { it.bytes + it.bytes / 10_000 + 300 }

    /**
     * Scrive lo ZIP in [out], che resta aperto, un pezzo di file alla volta. [progress] riceve i byte dei file già scritti, e per annullare lancia un'eccezione.
     * Se un file non si legge più si ferma con una IOException: chi chiama butta quello che è stato scritto.
     */
    fun writeTo(out: OutputStream, progress: (Long) -> Unit = {}) {
        val zip = Zip(out)
        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
        zip.putNextEntry(ZipEntry(documentName))
        zip.write(document)
        zip.closeEntry()
        zip.setLevel(Deflater.NO_COMPRESSION)
        val buffer = ByteArray(1 shl 16)
        var done = 0L
        progress(0)
        for (m in media) {
            zip.putNextEntry(ZipEntry("media/" + m.name).apply { m.file.lastModified().takeIf { it > 0 }?.let { time = it } })
            m.file.inputStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    zip.write(buffer, 0, n)
                    done += n
                    progress(done)
                }
            }
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    /** Coi blocchi piccoli di serie un file non compresso peserebbe l'uno per cento in più. */
    private class Zip(out: OutputStream) : ZipOutputStream(out) {
        init {
            buf = ByteArray(1 shl 16)
        }
    }

    companion object {
        /**
         * Prepara [project] in [format]. [info] dice com'è fatto un file, null se non c'è o non si legge: può essere lento, quindi non sul thread principale.
         * [name] è il nome del progetto e del file. Il montaggio deve avere almeno un pezzo.
         */
        fun prepare(project: VideoProject, format: ExchangeFormat, name: String = project.name, info: (File) -> MediaInfo?): ProjectExport {
            val losses = Tally<LossKind>()
            val t = OutTimeline.of(project, info, losses, name)
            val text = when (format) {
                ExchangeFormat.XMEML -> XmemlWriter(t).write()
                ExchangeFormat.FCPXML -> FcpxmlWriter(t).write()
                ExchangeFormat.OTIO -> OtioWriter(t).write()
            }
            if (format == ExchangeFormat.OTIO) {
                losses.add(LossKind.POSITION, t.video.sumOf { row -> row.items.count { !it.place.plain } })
                losses.add(LossKind.VOLUME, (t.video + t.audio).sumOf { row -> row.items.count { it.sound == OutSound.ON && abs(it.gain) > .005f } })
                losses.add(LossKind.TITLES, t.titles.sumOf { it.size })
            }
            val (there, gone) = t.media.partition { it.info != null }
            return ProjectExport(format, MediaNames.clean("$name.${format.extension}"), text.toByteArray(), there.map { ExportMedia(it.file, it.name, it.info?.bytes?.takeIf { b -> b > 0 } ?: it.file.length()) },
                losses.list(::Loss), gone.map { it.file })
        }
    }
}
