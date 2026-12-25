package net.maxeo.casadoc.convert

import android.content.Context
import net.maxeo.casadoc.files.Progress
import java.io.File

/** In che cosa si può convertire; [extension] è anche quella del file che esce. */
enum class Target(val extension: String) {
    PDF("pdf"), HTML("html"), TXT("txt"), MARKDOWN("md"), EPUB("epub"),
    CSV("csv"), JSON("json"), XLSX("xlsx"),
    JPEG("jpg"), PNG("png"), WEBP("webp"), AVIF("avif"), GIF("gif"),
    MP4("mp4"), M4A("m4a"), MP3("mp3"), OPUS("opus"), FLAC("flac"), WAV("wav"),
    ZIP("zip"), SEVEN_ZIP("7z"), TAR("tar"),
}

/** Le scelte di chi converte; un convertitore guarda solo quelle che lo riguardano. [quality] va da 1 a 100, [longest] è il lato più lungo in pixel, 0 per non cambiarlo. */
class ConvertOptions(val quality: Int = 85, val longest: Int = 0, val from: Long = 0, val to: Long = 0, val password: String? = null)

/**
 * Sa fare alcune conversioni, tutte sul telefono. [convert] blocca il thread, chiama [Progress.step] spesso perché si possa annullare, e scrive
 * solo in [folder], che è vuota e provvisoria: quello che ci lascia è il risultato, di solito un file, di più per «PDF → PNG». Sposta e dà il nome
 * definitivo chi lo chiama; l'originale non si tocca mai. Un file rovinato o protetto lancia `UnreadableException`.
 */
interface Converter {
    /** Le conversioni possibili per un file con questa [extension] minuscola, su questo telefono: solo quelle che funzionano davvero. */
    fun targets(context: Context, extension: String): List<Target>

    fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress)
}
