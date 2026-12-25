package net.maxeo.casadoc.convert

import android.content.Context
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import java.io.File

/** Documenti, fogli di calcolo e presentazioni in PDF e HTML, disegnati come nel visore. */
object DocumentConverter : Converter {
    internal val TEXTS = "docx dotx docm dotm odt ott fodt rtf doc dot".split(' ').toSet()
    internal val SHEETS = "xlsx xltx xlsm xltm ods ots fods xls xlt".split(' ').toSet()
    internal val SLIDES = "pptx potx potm pptm ppsx ppsm odp otp fodp ppt pps pot".split(' ').toSet()

    override fun targets(context: Context, extension: String): List<Target> = if (extension in TEXTS || extension in SHEETS || extension in SLIDES) listOf(Target.PDF, Target.HTML) else emptyList()

    override fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress): List<UiText> = reading {
        if (target == Target.PDF) PagePrinter.pdf(context, source, folder, progress) else PagePrinter.html(context, source, folder, progress)
    }
}
