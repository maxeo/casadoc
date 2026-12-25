package net.maxeo.casadoc.view.legacy

/** Lo stile di un paragrafo e dei suoi caratteri: quello che manca si prende da dove si eredita, con [over]. I colori sono come nel file. */
internal class PptStyle(
    val hasBullet: Boolean? = null,
    val ownBulletFont: Boolean? = null,
    val ownBulletColor: Boolean? = null,
    val bullet: Char? = null,
    val bulletFont: Int? = null,
    val bulletColor: Int? = null,
    val align: Int? = null,
    val line: Int? = null,
    val before: Int? = null,
    val after: Int? = null,
    val left: Int? = null,
    val indent: Int? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val font: Int? = null,
    val size: Int? = null,
    val color: Int? = null,
    val position: Int? = null,
    /** Lega un pezzo di testo alle sue proprietà aggiunte dopo, come i numeri degli elenchi. */
    val extension: Int = 0,
) {
    /** Questo stile sopra [base]. */
    fun over(base: PptStyle?): PptStyle = if (base == null) this else PptStyle(
        hasBullet ?: base.hasBullet, ownBulletFont ?: base.ownBulletFont, ownBulletColor ?: base.ownBulletColor, bullet ?: base.bullet, bulletFont ?: base.bulletFont,
        bulletColor ?: base.bulletColor, align ?: base.align, line ?: base.line, before ?: base.before, after ?: base.after, left ?: base.left, indent ?: base.indent,
        bold ?: base.bold, italic ?: base.italic, underline ?: base.underline, font ?: base.font, size ?: base.size, color ?: base.color, position ?: base.position, extension,
    )

    companion object {
        /** I livelli di uno stile di testo del mastro; quello che un livello non dice è come in quello prima. */
        fun levels(r: PptRecord): List<PptStyle> {
            val input = PptInput(r)
            val out = ArrayList<PptStyle>()
            repeat(input.u16().coerceAtMost(5)) {
                if (r.instance >= 5) input.u16()
                val paragraph = input.paragraph()
                out += input.character().over(paragraph).over(out.lastOrNull())
            }
            return out
        }
    }
}

/** Legge in fila gli stili di un record. */
internal class PptInput(private val r: PptRecord, private var at: Int = 0) {
    val left get() = r.size - at

    fun u16(): Int = r.u16(at).also { at += 2 }

    private fun i16(): Int = r.i16(at).also { at += 2 }

    fun i32(): Int = r.i32(at).also { at += 4 }

    fun skip(count: Int) {
        at += count
    }

    /** Una maschera dice quali campi ci sono; l'ordine dei campi non è quello dei suoi bit. */
    fun paragraph(): PptStyle {
        val mask = i32()
        fun has(bit: Int) = mask ushr bit and 1 == 1
        val flags = if (mask and 0xF != 0) u16() else 0
        fun flag(bit: Int) = if (has(bit)) flags ushr bit and 1 == 1 else null
        val bullet = if (has(7)) u16().toChar() else null
        val bulletFont = if (has(4)) u16() else null
        if (has(6)) u16()
        val bulletColor = if (has(5)) i32() else null
        val align = if (has(11)) u16() else null
        val line = if (has(12)) i16() else null
        val before = if (has(13)) i16() else null
        val after = if (has(14)) i16() else null
        val left = if (has(8)) i16() else null
        val indent = if (has(10)) i16() else null
        if (has(15)) u16()
        if (has(20)) skip(u16() * 4)
        if (has(16)) u16()
        if (mask and 0xE0000 != 0) u16()
        if (has(21)) u16()
        return PptStyle(flag(0), flag(1), flag(2), bullet, bulletFont, bulletColor, align, line, before, after, left, indent)
    }

    fun character(): PptStyle {
        val mask = i32()
        fun has(bit: Int) = mask ushr bit and 1 == 1
        val flags = if (mask and 0x3EB7 != 0) u16() else 0
        fun flag(bit: Int) = if (has(bit)) flags ushr bit and 1 == 1 else null
        val font = if (has(16)) u16() else null
        if (has(21)) u16()
        if (has(22)) u16()
        if (has(23)) u16()
        val size = if (has(17)) u16() else null
        val color = if (has(18)) i32() else null
        val position = if (has(19)) i16() else null
        return PptStyle(bold = flag(0), italic = flag(1), underline = flag(2), font = font, size = size, color = color, position = position, extension = flags ushr 10 and 0xF)
    }

    /** Una voce delle proprietà aggiunte da PowerPoint 2000: del numero di un elenco dà tipo e partenza, se c'è. */
    fun numbering(): Pair<Int, Int>? {
        val mask = i32()
        if (mask ushr 23 and 1 == 1) u16()
        val numbered = if (mask ushr 25 and 1 == 1) u16() != 0 else false
        val scheme = if (mask ushr 24 and 1 == 1) u16() to u16() else null
        if (i32() ushr 20 and 1 == 1) i32()
        val more = i32()
        for (bit in intArrayOf(0, 1, 2, 6)) if (more ushr bit and 1 == 1) u16()
        if (more ushr 5 and 1 == 1) i32()
        if (more ushr 9 and 1 == 1) skip(i32().coerceIn(0, 1 shl 16) * 4)
        return if (numbered) scheme ?: (3 to 1) else null
    }
}
