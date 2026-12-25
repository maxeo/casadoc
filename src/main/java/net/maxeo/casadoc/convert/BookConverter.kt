package net.maxeo.casadoc.convert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.book.EpubWriter
import net.maxeo.casadoc.convert.book.PlainText
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.book.Book
import net.maxeo.casadoc.view.book.BookPage
import java.io.ByteArrayOutputStream
import java.io.File

/** Libri in PDF, testo ed EPUB. Quelli protetti li rifiuta già il lettore. */
object BookConverter : Converter {
    private val BOOKS = setOf("epub", "mobi", "prc", "azw", "azw3", "pdb", "fb2", "fbz")

    override fun targets(context: Context, extension: String): List<Target> =
        if (extension in BOOKS) listOf(Target.PDF, Target.TXT, Target.EPUB).filter { it.extension != extension } else emptyList()

    override fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress): List<UiText> {
        if (target == Target.PDF) return reading { PagePrinter.pdf(context, source, folder, progress) }
        return convert(source, target, folder, progress, ::toPng)
    }

    internal fun convert(source: File, target: Target, folder: File, progress: Progress, toPng: (ByteArray) -> ByteArray?): List<UiText> = reading {
        Readers.open(source, source.name).use { page ->
            // un .pdb o un .prc possono essere altro
            val book = (page as? BookPage)?.book ?: throw UnreadableException(tr(R.string.common_wrong_type))
            val file = File(folder, "${source.nameWithoutExtension}.${target.extension}")
            if (target == Target.EPUB) EpubWriter(book, progress, toPng).write(file) else text(book, file, progress)
            book.warnings.map(UiText::plain)
        }
    }

    private fun text(book: Book, file: File, progress: Progress) {
        var empty = true
        file.bufferedWriter().use { out ->
            out.write(listOf(book.title, book.author).filter { it.isNotBlank() }.joinToString("\n"))
            book.chapters.forEachIndexed { i, c ->
                progress.step(i.toLong(), book.chapters.size.toLong(), c.title)
                val text = PlainText.of(c.html())
                if (text.isEmpty()) return@forEachIndexed
                empty = false
                out.write("\n\n\n")
                out.write(text)
            }
            out.write("\n")
        }
        // un libro di sole immagini
        if (empty) throw UnreadableException(tr(R.string.convert_no_text))
    }

    private fun toPng(bytes: ByteArray): ByteArray? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
