package net.maxeo.casadoc.convert

import android.content.Context
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.archive.DamagedException
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.File

/** Archivi in ZIP, 7z e TAR: si estraggono, coi nomi resi innocui da chi estrae, e si ricomprimono. */
object ArchiveConverter : Converter {
    private val FORMATS = mapOf(Target.ZIP to ArchiveFormat.ZIP, Target.SEVEN_ZIP to ArchiveFormat.SEVEN_ZIP, Target.TAR to ArchiveFormat.TAR)

    override fun targets(context: Context, extension: String): List<Target> =
        if (FileTypes.of("a.$extension")?.kind == FileKind.ARCHIVE) FORMATS.keys.filter { it.extension != extension } else emptyList()

    override fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress): List<UiText> = reading {
        val content = File(folder, "content").apply { mkdir() }
        try {
            var damaged: UiText? = null
            val cut = Archives.open(source, options.password).use { archive ->
                var whole = !archive.truncated
                try {
                    whole = archive.extractAll("", content, progress)
                } catch (e: DamagedException) {
                    if (e.all) throw e
                    damaged = e.text
                }
                !whole || archive.cut
            }
            val files = content.listFiles().orEmpty().sortedBy { it.name }
            if (files.isEmpty()) throw UnreadableException(tr(R.string.convert_archive_empty))
            Archives.create(files, File(folder, "${FileNames.split(source.name, false).first}.${target.extension}"), FORMATS.getValue(target), null, progress)
            listOfNotNull(damaged, if (cut) UiText(R.string.convert_note_archive_cut) else null)
        } finally {
            content.deleteRecursively()
        }
    }
}
