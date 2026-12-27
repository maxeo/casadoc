package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content as Source
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.u32
import java.io.File

/** Email salvate: come viaggiano (eml, emlx), in archivio (mbox), di Outlook (msg, oft) e di Exchange (winmail.dat). */
object MailReader {
    private const val MAX_MAILS = 500
    private val SEPARATOR = Regex("From .*\\d{1,2}:\\d{2}.*")

    // il nome del file a volte mente: decidono i primi byte
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Source, name: String): PageSource {
        val start = Content(file.size) { file.stream() }.head(8)
        return when {
            CompoundFile.isCompound(start) -> MsgReader.open(file)
            start.size >= 4 && start.u32(0) == TnefReader.SIGNATURE -> TnefReader.open(file)
            String(start, Charsets.ISO_8859_1).startsWith("From ") -> mbox(file)
            else -> single(file)
        }
    }

    private fun single(file: Source): PageSource {
        var start = 0L
        var end = file.size
        // emlx, di Apple Mail: prima la lunghezza dell'email, poi l'email, poi altri dati
        LineScanner(file, 0, end).use { lines ->
            if (lines.read() && lines.textEnd in 1..20) String(lines.bytes, Charsets.ISO_8859_1).trim().toLongOrNull()?.let {
                start = lines.next
                if (it > 0) end = minOf(end, start + it)
            }
        }
        return MailPage(listOf(MimeMail.read(file, start, end) ?: throw notMail()))
    }

    private fun mbox(file: Source): PageSource {
        val starts = ArrayList<Long>()
        val ends = ArrayList<Long>()
        LineScanner(file, 0, file.size).use { lines ->
            var blank = true
            while (starts.size <= MAX_MAILS && lines.read()) {
                if (blank && lines.textEnd - lines.at < 1000 && lines.startsWith("From ") && (starts.isEmpty() || SEPARATOR.matches(String(lines.bytes, Charsets.ISO_8859_1)))) {
                    if (starts.isNotEmpty()) ends += lines.at
                    starts += lines.next
                }
                blank = lines.isBlank
            }
        }
        ends += file.size
        val mails = starts.indices.take(MAX_MAILS).mapNotNull { MimeMail.read(file, starts[it], ends[it], mbox = true) }
        if (mails.isEmpty()) throw notMail()
        return MailPage(mails, if (starts.size > MAX_MAILS) listOf(tr(R.string.mail_archive_large, MAX_MAILS)) else emptyList())
    }

    fun notMail() = UnreadableException(tr(R.string.mail_unreadable))

    /** Un nome per un allegato che non ne ha uno, con l'estensione del suo tipo. */
    fun nameFor(base: String, type: String) = FileTypes.of("", type)?.let { "$base.${it.extension}" } ?: base
}
