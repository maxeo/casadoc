package net.maxeo.casadoc.convert

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.data.Notes
import net.maxeo.casadoc.convert.pdf.Markdown
import net.maxeo.casadoc.convert.pdf.PdfLines
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.IOException

/** PDF in testo, Markdown e immagini. Delle pagine scansionate il testo si riconosce, come nel visore. */
object PdfConverter : Converter {
    override fun targets(context: Context, extension: String): List<Target> = if (extension == "pdf") listOf(Target.TXT, Target.MARKDOWN, Target.PNG) else emptyList()

    override fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress): List<UiText> = reading {
        val notes = Notes()
        PDFBoxResourceLoader.init(context.applicationContext)
        try {
            if (target == Target.PNG) images(source, options, folder, progress, notes) else text(context, source, target, folder, progress, notes)
        } catch (e: InvalidPasswordException) {
            throw UnreadableException(tr(R.string.common_password_protected), e)
        } catch (e: SecurityException) {
            throw UnreadableException(tr(R.string.common_password_protected), e)
        }
        notes.all
    }

    private fun images(source: File, options: ConvertOptions, folder: File, progress: Progress, notes: Notes) = open(source).use { pages ->
        val digits = pages.count.toString().length
        var missing = 0
        for (i in 0 until pages.count) {
            progress.step(i.toLong(), pages.count.toLong(), source.name)
            val page = pages.render(i, if (options.longest > 0) options.longest else SIDE)
            if (page == null) {
                missing++
                continue
            }
            val name = source.nameWithoutExtension + if (pages.count == 1) "" else "-" + "${i + 1}".padStart(digits, '0')
            File(folder, "$name.png").outputStream().buffered().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
            page.recycle()
        }
        if (missing == pages.count) throw UnreadableException(tr(R.string.common_damaged_or_unreadable))
        if (missing > 0) notes.add(UiText(R.string.convert_note_pages_missing))
    }

    private fun open(source: File) = try {
        PdfPages(source)
    } catch (e: IOException) {
        throw UnreadableException(tr(R.string.common_file_damaged), e)
    }

    private fun text(context: Context, source: File, target: Target, folder: File, progress: Progress, notes: Notes) {
        val temporaries = File(folder, "temporaries").apply { mkdir() }
        val lines = try {
            PdfLines.read(source, temporaries) { page, count -> progress.step(page.toLong(), count * 2L, source.name) }.toMutableList()
        } catch (e: InvalidPasswordException) {
            throw e
        } catch (e: IOException) {
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        } finally {
            temporaries.deleteRecursively()
        }
        val blank = lines.indices.filter { lines[it].isEmpty() }
        if (blank.isNotEmpty()) open(source).use { pages ->
            OcrEngine(context).use { engine ->
                blank.forEachIndexed { n, i ->
                    progress.step(blank.size.toLong() + n, blank.size * 2L, source.name)
                    engine.page(pages, i)?.let { lines[i] = PdfLines.of(it) }
                }
            }
            if (blank.any { lines[it].isNotEmpty() }) notes.add(UiText(R.string.convert_note_recognized))
        }
        if (lines.all { it.isEmpty() }) throw UnreadableException(tr(R.string.convert_no_text))
        File(folder, "${source.nameWithoutExtension}.${target.extension}").writeText(if (target == Target.MARKDOWN) Markdown.of(lines) else Markdown.plain(lines))
    }

    /** Il lato lungo se non lo si sceglie: su un A4 sono 170 punti per pollice. */
    const val SIDE = 2000
}
