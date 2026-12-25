package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16

/** Le proprietà di una forma: un numero ciascuna e, per alcune, dei dati in coda al record. */
internal class PptProperties(records: List<PptRecord>) {
    private val values = HashMap<Int, Int>()
    private val data = HashMap<Int, ByteArray>()

    init {
        for (r in records) {
            var tail = r.instance * 6
            for (i in 0 until r.instance) {
                if (i * 6 + 6 > r.size) break
                val key = r.u16(i * 6)
                val id = key and 0x3FFF
                val value = r.i32(i * 6 + 2)
                // le proprietà sì/no sono sedici per numero, con sopra quali valgono: quelle aggiunte da un altro record si sommano
                if (id and 0x3F == 0x3F) values[id] = merge(value, values[id] ?: 0) else values[id] = value
                if (key and 0x8000 != 0) {
                    if (value < 0 || value > r.size - tail) break
                    data[id] = r.bytes(tail, value)
                    tail += value
                }
            }
        }
    }

    operator fun get(id: Int): Int? = values[id]

    fun data(id: Int): ByteArray? = data[id]

    private fun merge(over: Int, under: Int): Int {
        val used = over ushr 16
        return over or (under and 0xFFFF and used.inv()) or (under and (0xFFFF shl 16))
    }

    companion object {
        fun of(r: PptRecord) = PptProperties(r.children.filter { it.type == PptRecord.PROPERTIES || it.type == PptRecord.PROPERTIES_2 || it.type == PptRecord.PROPERTIES_3 })
    }
}

/** Una forma del disegno (o la prima di un gruppo, che è il gruppo stesso) con le proprietà che eredita. */
internal class PptShape(val record: PptRecord, sheet: PptSheet?) {
    private val atom = record.child(PptRecord.SHAPE_ATOM)
    private val flags = atom?.i32(4) ?: 0
    private val own = PptProperties.of(record)
    val type = atom?.instance ?: 0
    val id = atom?.i32(0) ?: 0
    val flipH = flags and 0x40 != 0
    val flipV = flags and 0x80 != 0
    val background = flags and 0x400 != 0
    val connector = flags and 0x100 != 0

    /** Falso per il foglio, le forme cancellate e quelle nascoste. */
    val visible get() = flags and 0xC == 0 && !flag(0x3BF, 2, false)

    val client = record.child(PptRecord.CLIENT_DATA)
    val textbox = record.child(PptRecord.TEXTBOX)
    val placeholder = client?.child(PptRecord.PLACEHOLDER)?.u8(4) ?: 0

    /** Data, numero o piè di pagina, che PowerPoint 2007 e successivi scrivono anche nelle slide. */
    val headerFooter = client?.child(PptRecord.HF_PLACEHOLDER) != null

    // le proprietà predefinite del documento servono solo alle forme nuove: PowerPoint tralascia quelle uguali ai valori della specifica
    private val chain: List<PptProperties> = listOfNotNull(own, own[0x301]?.let { sheet?.shape(it) }?.own)

    fun own(id: Int): Int? = own[id]

    operator fun get(id: Int): Int? = chain.firstNotNullOfOrNull { it[id] }

    fun data(id: Int): ByteArray? = chain.firstNotNullOfOrNull { it.data(id) }

    /** La proprietà sì/no nel bit [bit] del gruppo [id]; di un'immagine contano solo le sue. */
    fun flag(id: Int, bit: Int, normal: Boolean, inherited: Boolean = true): Boolean {
        for (p in if (inherited) chain else chain.take(1)) {
            val v = p[id] ?: continue
            if (v and (bit shl 16) != 0) return v and bit != 0
        }
        return normal
    }

    /** Una proprietà fatta di tanti valori uguali: quanti, di che misura e da dove cominciano. */
    fun array(id: Int, count: Int): List<IntArray>? {
        val b = data(id)?.takeIf { it.size >= 6 } ?: return null
        val declared = b.u16(4)
        // una misura «negativa» vuol dire coordinate a 16 bit invece che a 32
        val size = if (declared == 0xFFF0) 4 else declared
        val part = size / count
        if (part != 2 && part != 4) return null
        val n = minOf(b.u16(0), (b.size - 6) / size)
        return List(n) { i -> IntArray(count) { k -> (6 + i * size + k * part).let { at -> if (part == 4) b.i32(at) else b.u16(at).toShort().toInt() } } }
    }
}

/** Una pagina del file (slide, mastro o note) con quello che le altre possono prendere da lei. */
internal class PptSheet(val record: PptRecord, val parent: PptSheet?) {
    private val atom = record.child(PptRecord.SLIDE_ATOM)
    private val drawing = record.child(PptRecord.DRAWING)?.child(PptRecord.DG)

    /** Il contenuto della pagina: la prima voce è il foglio. */
    val shapes: List<PptRecord> get() = drawing?.child(PptRecord.GROUP)?.children.orEmpty().drop(1)

    /** Che cosa prende dal mastro: oggetti, colori, sfondo. Un mastro non ha niente da cui prendere. */
    private val follows = if (parent == null) 0 else atom?.let { if (it.size >= 22) it.u16(20) else null } ?: 7
    val showsMaster get() = follows and 1 != 0
    val notesId = atom?.let { if (it.size >= 20) it.i32(16) else null } ?: 0

    val colors: PptColors = (if (follows and 2 != 0) parent?.colors else null) ?: record.child(PptRecord.COLOR_SCHEME, 1)?.let(PptColors::of) ?: parent?.colors ?: PptColors.STANDARD

    val background: PptShape? by lazy(LazyThreadSafetyMode.NONE) {
        (if (follows and 4 != 0) parent?.background else null) ?: drawing?.children(PptRecord.SHAPE)?.map { PptShape(it, null) }?.firstOrNull { it.background }
    }

    private val byId by lazy(LazyThreadSafetyMode.NONE) {
        val out = HashMap<Int, PptShape>()
        for (r in shapes) if (r.type == PptRecord.SHAPE) PptShape(r, null).let { out[it.id] = it }
        out
    }

    /** La forma numero [id] di uno dei mastri di questa pagina. */
    fun shape(id: Int): PptShape? = parent?.let { it.byId[id] ?: it.shape(id) }

    private val styles by lazy(LazyThreadSafetyMode.NONE) { record.children(PptRecord.MASTER_STYLE).associate { it.instance to PptStyle.levels(it) } }

    /** Gli stili di un tipo di testo, da questa pagina o dal suo mastro. */
    fun style(type: Int): List<PptStyle>? = styles[type] ?: parent?.style(type)
}
