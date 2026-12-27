package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content as Source
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.i64
import net.maxeo.casadoc.view.cfb.u16
import java.io.File

/** Un messaggio salvato da Outlook (msg, oft): un contenitore CFB con un flusso per ogni proprietà lunga. */
class MsgReader private constructor(private val compound: CompoundFile) {
    /** Oggetti incollati nel testo (tabelle, disegni) che non sono file e non si possono aprire. */
    private var objects = 0

    /** Il messaggio nella cartella [path]; la radice ha un'intestazione più lunga di quella dei messaggi incorporati. */
    private fun mail(path: String, depth: Int): Mail {
        val props = props(path, if (path.isEmpty()) 32 else 24)
        val folders = compound.list(path).map { join(path, it) }
        val recipients = folders.filter { "/__recip_version1.0_" in "/$it".substring(path.length) }.take(MAX_ITEMS).map { props(it, 8).apply { charset = props.charset } }
        val files = folders.filter { "/__attach_version1.0_" in "/$it".substring(path.length) }.take(MAX_ITEMS).mapNotNull { attachment(it, props(it, 8).apply { charset = props.charset }, depth) }
        return MapiMail.build(props, recipients, files)
    }

    private fun attachment(path: String, props: MapiProps, depth: Int): MailFile? {
        props.binary(DATA)?.let { return MapiMail.file(props, it) }
        val inner = "$path/__substg1.0_3701000D"
        if (!compound.isFolder(inner)) return null
        if (!compound.exists("$inner/$PROPERTIES")) {
            objects++
            return null
        }
        // ogni messaggio dentro un altro si riscrive un terzo più lungo: oltre un certo punto non finirebbe più
        if (depth >= MAX_DEPTH) return null
        // un messaggio incorporato non è un file: se ne fa un eml
        val subject = props(inner, 24).text(0x0037).ifEmpty { props.text(0x3001) }.ifEmpty { tr(R.string.mail_file_email) }
        return MailFile(subject.take(80) + ".eml", "message/rfc822", "", Content(weight(inner, 0)) { MailWriter.stream(mail(inner, depth + 1)) })
    }

    private fun weight(path: String, depth: Int): Long = compound.list(path).sumOf { name ->
        join(path, name).let { if (!compound.isFolder(it)) compound.size(it) else if (depth < 10) weight(it, depth + 1) else 0 }
    }

    private fun props(path: String, header: Int): MapiProps {
        val fixed = HashMap<Int, Long>()
        val list = join(path, PROPERTIES)
        if (compound.exists(list)) {
            val bytes = compound.bytes(list, 1 shl 20)
            for (at in header..bytes.size - 16 step 16) fixed[bytes.u16(at + 2)] = bytes.i64(at + 8)
        }
        val values = HashMap<Int, MapiValue>()
        for (name in compound.list(path)) {
            if (!name.startsWith(VALUE, ignoreCase = true) || name.length != VALUE.length + 8) continue
            val id = name.substring(VALUE.length, VALUE.length + 4).toIntOrNull(16) ?: continue
            val type = name.substring(VALUE.length + 4).toIntOrNull(16) ?: continue
            val full = join(path, name)
            if (type != MapiValue.TEXT && type != MapiValue.OLD_TEXT && type != MapiValue.BINARY || compound.isFolder(full)) continue
            // se un testo c'è in due modi vale quello Unicode
            if (type != MapiValue.OLD_TEXT || id !in values) values[id] = MapiValue(type, Content(compound.size(full)) { compound.stream(full).buffered() })
        }
        return MapiProps(fixed, values)
    }

    private fun join(path: String, name: String) = if (path.isEmpty()) name else "$path/$name"

    companion object {
        private const val PROPERTIES = "__properties_version1.0"
        private const val VALUE = "__substg1.0_"
        private const val DATA = 0x3701
        private const val MAX_ITEMS = 2000
        private const val MAX_DEPTH = 12

        fun open(file: File): PageSource = open(file.content())

        fun open(file: Source): PageSource {
            val compound = CompoundFile.open(file)
            try {
                if (!compound.exists(PROPERTIES)) throw MailReader.notMail()
                val reader = MsgReader(compound)
                val mail = reader.mail("", 0)
                return MailPage(listOf(mail), if (reader.objects > 0) listOf(tr(R.string.mail_office_objects)) else emptyList(), compound)
            } catch (e: Throwable) {
                compound.close()
                throw e
            }
        }
    }
}
