package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8

/**
 * Un record di PowerPoint o di un disegno di Office (Escher): tipo, istanza e contenuto, che nei contenitori sono altri record. Il
 * contenuto sta in [data] da [start]; leggere oltre la fine è un errore ([IndexOutOfBoundsException]).
 */
internal class PptRecord(val type: Int, val instance: Int, val container: Boolean, private val data: ByteArray, private val start: Int, val size: Int) {
    /** I record contenuti. Uno più lungo di chi lo contiene si taglia: succede nei file rovinati. */
    val children: List<PptRecord> by lazy(LazyThreadSafetyMode.NONE) { inside(0) }

    /** I record da [from] in poi; serve anche per quelli che non si dichiarano contenitori. */
    fun inside(from: Int): List<PptRecord> {
        val out = ArrayList<PptRecord>()
        var at = start + from
        while (at + HEADER <= start + size) {
            val r = read(data, at, start + size)
            out += r
            at = r.start + r.size
        }
        return out
    }

    fun child(type: Int, instance: Int = -1): PptRecord? = if (!container) null else children.firstOrNull { it.type == type && (instance < 0 || it.instance == instance) }

    fun children(type: Int): List<PptRecord> = if (!container) emptyList() else children.filter { it.type == type }

    fun u8(o: Int): Int = data.u8(check(o, 1))

    fun u16(o: Int): Int = data.u16(check(o, 2))

    fun i16(o: Int): Int = u16(o).toShort().toInt()

    fun i32(o: Int): Int = data.i32(check(o, 4))

    fun bytes(from: Int = 0, count: Int = size - from): ByteArray = check(from, count).let { data.copyOfRange(it, it + count) }

    /** Il contenuto come testo UTF-16. */
    fun text(): String = String(data, start, size and 1.inv(), Charsets.UTF_16LE).substringBefore('\u0000')

    private fun check(o: Int, count: Int): Int {
        if (o < 0 || count < 0 || o > size - count) throw IndexOutOfBoundsException()
        return start + o
    }

    companion object {
        const val HEADER = 8

        fun read(data: ByteArray, at: Int, end: Int): PptRecord {
            val version = data.u16(at)
            val length = data.i32(at + 4).let { if (it < 0) Int.MAX_VALUE else it }
            return PptRecord(data.u16(at + 2), version shr 4, version and 0xF == 0xF, data, at + HEADER, minOf(length, end - at - HEADER))
        }

        const val DOCUMENT = 1000
        const val DOCUMENT_ATOM = 1001
        const val SLIDE = 1006
        const val SLIDE_ATOM = 1007
        const val NOTES = 1008
        const val ENVIRONMENT = 1010
        const val SLIDE_PERSIST = 1011
        const val MAIN_MASTER = 1016
        const val EXTERNAL_LIST = 1033
        const val DRAWING_GROUP = 1035
        const val DRAWING = 1036
        const val HF_PLACEHOLDER = 1056
        const val DOC_INFO = 2000
        const val FONTS = 2005
        const val COLOR_SCHEME = 2032
        const val EXTERNAL_REF = 3009
        const val PLACEHOLDER = 3011
        const val OUTLINE_REF = 3998
        const val TEXT_HEADER = 3999
        const val TEXT_CHARS = 4000
        const val TEXT_STYLE = 4001
        const val MASTER_STYLE = 4003
        const val DEFAULT_CHARACTER = 4004
        const val DEFAULT_PARAGRAPH = 4005
        const val TEXT_RULER = 4006
        const val TEXT_BYTES = 4008
        const val TEXT_STYLE_9 = 4012
        const val OUTLINE_PROPS_9 = 4014
        const val OUTLINE_HEADER = 4015
        const val FONT = 4023
        const val STRING = 4026
        const val LINK_ATOM = 4051
        const val LINK = 4055
        const val HEADERS_FOOTERS = 4057
        const val HEADERS_FOOTERS_ATOM = 4058
        const val TEXT_RANGE = 4063
        const val SLIDE_NUMBER = 4056
        const val LIST_WITH_TEXT = 4080
        const val INTERACTIVE = 4082
        const val INTERACTIVE_ATOM = 4083
        const val USER_EDIT = 4085
        const val DATE_TIME = 4087
        const val GENERIC_DATE = 4088
        const val HEADER_CHAR = 4089
        const val FOOTER_CHAR = 4090
        const val MEDIA_ATOM = 4100
        const val RTF_DATE = 4117
        const val TAGS = 5000
        const val TAG = 5002
        const val TAG_DATA = 5003
        const val PERSIST_DIRECTORY = 6002

        const val DGG = 0xF000
        const val BLIP_STORE = 0xF001
        const val DG = 0xF002
        const val GROUP = 0xF003
        const val SHAPE = 0xF004
        const val BLIP_ENTRY = 0xF007
        const val GROUP_SPACE = 0xF009
        const val SHAPE_ATOM = 0xF00A
        const val PROPERTIES = 0xF00B
        const val TEXTBOX = 0xF00D
        const val CHILD_ANCHOR = 0xF00F
        const val CLIENT_ANCHOR = 0xF010
        const val CLIENT_DATA = 0xF011
        const val PROPERTIES_2 = 0xF121
        const val PROPERTIES_3 = 0xF122
    }
}
