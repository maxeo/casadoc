package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.rtf.RtfLists
import net.maxeo.casadoc.view.word.model.NumberLevel
import net.maxeo.casadoc.view.word.model.Numbering

/** Un livello di un elenco: il numero, e le modifiche di formato che porta al paragrafo e al numero. */
internal class DocLevel(val number: NumberLevel, val paragraph: ByteArray, val run: ByteArray, val tabbed: Boolean)

/** Gli elenchi di un documento: le definizioni (LST) e i loro usi (LFO), che possono ripartire da un altro numero. */
internal class DocLists(file: DocFile, private val styles: DocStyles) {
    private class Use(val list: Int, val starts: Map<Int, Int>)

    private val lists = HashMap<Int, List<DocLevel?>>()
    private val uses = ArrayList<Use>()
    private val counters = HashMap<String, Numbering>()

    init {
        // una tabella rovinata toglie i numeri, non il documento
        try {
            file.place(DEFINITIONS)?.let { definitions(file.table, it.first) }
            file.part(USES)?.let(::uses)
        } catch (_: IndexOutOfBoundsException) {
        }
    }

    // i livelli vengono dopo tutte le definizioni, fuori dalla lunghezza scritta nel FIB
    private fun definitions(data: ByteArray, start: Int) {
        val count = data.u16(start).coerceAtMost(MAX_LISTS)
        var at = start + 2 + count * 28
        for (i in 0 until count) {
            val definition = start + 2 + i * 28
            val levels = arrayOfNulls<DocLevel>(Numbering.LEVELS)
            lists[data.i32(definition)] = levels.asList()
            for (l in 0 until if (data.u8(definition + 26) and 1 != 0) 1 else Numbering.LEVELS) at = level(data, at) { levels[l] = it }
        }
    }

    private inline fun level(data: ByteArray, start: Int, set: (DocLevel) -> Unit): Int {
        val run = data.u8(start + 24)
        val paragraph = data.u8(start + 25)
        val formats = start + 28
        val text = formats + paragraph + run
        val length = data.u16(text)
        val raw = String(CharArray(minOf(length, 255)) { data.u16(text + 2 + it * 2).toChar() })
        val runData = data.copyOfRange(formats + paragraph, text)
        val font = DocRun().also { styles.apply(it, runData, 0, runData.size, it.format) }.format.font
        val number = NumberLevel(data.i32(start).coerceIn(0, 100_000), RtfLists.format(data.u8(start + 4)), if (data.u8(start + 4) == 23) raw else RtfLists.template(raw), font)
        set(DocLevel(number, data.copyOfRange(formats, formats + paragraph), runData, data.u8(start + 15) == 0))
        return text + 2 + length * 2
    }

    private fun uses(data: ByteArray) {
        val count = data.i32(0).coerceIn(0, MAX_LISTS)
        var at = 4 + count * 16
        for (i in 0 until count) {
            val use = 4 + i * 16
            val starts = HashMap<Int, Int>()
            uses += Use(data.i32(use), starts)
            val changes = data.u8(use + 12)
            if (at + 4 > data.size) continue
            at += 4
            repeat(changes) {
                if (at + 8 > data.size) return
                val flags = data.i32(at + 4)
                if (flags and 0x10 != 0) starts[flags and 0xF] = data.i32(at)
                at += 8
                // un livello rifatto da capo: conta solo da dove parte
                if (flags and 0x20 != 0) at = level(data, at) { starts[flags and 0xF] = it.number.start }
            }
        }
    }

    fun level(list: Int, level: Int): DocLevel? = uses.getOrNull(list - 1)?.let { lists[it.list] }?.let { it.getOrNull(level) ?: it[0] }

    /** Avanza l'elenco e dà il testo da mettere davanti al paragrafo. */
    fun next(list: Int, level: Int): String {
        val use = uses.getOrNull(list - 1) ?: return ""
        val levels = lists[use.list] ?: return ""
        val key = if (use.starts.isEmpty()) "l${use.list}" else "u$list"
        return counters.getOrPut(key) { Numbering(levels.map { it?.number }) }.next(if (levels[level] == null) 0 else level, use.starts[level])
    }

    private companion object {
        const val DEFINITIONS = 73
        const val USES = 74
        const val MAX_LISTS = 5000
    }
}
