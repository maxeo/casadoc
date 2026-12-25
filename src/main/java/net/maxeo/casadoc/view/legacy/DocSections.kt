package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.rtf.RtfLists
import net.maxeo.casadoc.view.word.flow.SectionFormat

/** Una sezione: l'ultimo carattere del testo che le appartiene, e la pagina. */
internal class DocSection(val end: Int, val format: SectionFormat)

/** Le sezioni di un documento, in ordine. Quelle che non si riescono a leggere hanno la pagina predefinita. */
internal object DocSections {
    private const val SECTIONS = 6

    fun read(file: DocFile): List<DocSection> {
        val table = file.positions(SECTIONS, 12) ?: return emptyList()
        return List(table.count) { i -> DocSection(table.position(i + 1) - 1, format(file.main, table.data.i32(table.at(i) + 2))) }
    }

    private fun format(main: ByteArray, offset: Int): SectionFormat {
        val f = SectionFormat()
        if (offset < 0 || offset + 2 > main.size) return f
        var restart = false
        DocSprm.each(main, offset + 2, offset + 2 + main.u16(offset)) { s ->
            val size = s.short / DocStyles.TWIPS
            when (s.code) {
                0x3009 -> f.continuous = s.byte == 0
                0xB01F -> f.width = s.word / DocStyles.TWIPS
                0xB020 -> f.height = s.word / DocStyles.TWIPS
                0xB021 -> f.left = size
                0xB022 -> f.right = size
                0x9023 -> f.top = size
                0x9024 -> f.bottom = size
                0xB017 -> f.header = size
                0xB018 -> f.footer = size
                0x500B -> f.columns = s.word + 1
                0x900C -> f.gap = size
                0x3019 -> f.line = s.on
                0x300A -> f.titlePage = s.on
                0x3011 -> restart = s.on
                0x501C -> f.start = s.word
                0x7044 -> f.start = s.int
                0x300E -> f.numbers = RtfLists.format(s.byte)
            }
        }
        if (!restart) f.start = null else if (f.start == null) f.start = 1
        return f
    }
}
