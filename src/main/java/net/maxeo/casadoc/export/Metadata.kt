package net.maxeo.casadoc.export

import net.maxeo.casadoc.retouch.ExifBlock
import java.nio.ByteBuffer

/** I dati della foto da mettere in un file nuovo, presi da quelli della foto di partenza. */
object Metadata {
    private const val ARTIST = 0x13b
    private const val COPYRIGHT = 0x8298

    fun hasPlace(exif: ByteArray?) = exif?.let(ExifBlock::of)?.hasPlace == true

    fun hasAuthor(exif: ByteArray?) = exif?.let(ExifBlock::of)?.let { it.text(ARTIST) != null || it.text(COPYRIGHT) != null } == true

    /** Null se non c'è niente da scrivere. */
    fun block(exif: ByteArray?, o: FormatOptions, width: Int, height: Int): ExifBlock? {
        val from = exif?.let(ExifBlock::of) ?: return null
        return when (o.details) {
            Details.NONE -> null
            Details.AUTHOR -> author(from)
            Details.ALL -> from.apply {
                orient(1)
                resize(width, height)
                dropThumbnail()
                o.dpi?.let(::resolution)
                if (!o.place) dropPlace()
            }
        }
    }

    /** Un blocco nuovo con solo chi l'ha fatta e di chi sono i diritti. */
    private fun author(from: ExifBlock): ExifBlock? {
        val entries = listOf(ARTIST, COPYRIGHT).mapNotNull { tag -> from.text(tag)?.let { tag to it } }
        if (entries.isEmpty()) return null
        val index = 2 + entries.size * 12 + 4
        val b = ByteBuffer.allocate(8 + index + entries.sumOf { it.second.size + 1 })
        b.put('M'.code.toByte()).put('M'.code.toByte()).putShort(42).putInt(8).putShort(entries.size.toShort())
        var at = 8 + index
        for ((tag, text) in entries) {
            b.putShort(tag.toShort()).putShort(2).putInt(text.size)
            if (text.size <= 4) b.put(text.copyOf(4)) else {
                b.putInt(at)
                text.copyInto(b.array(), at)
                at += text.size + text.size % 2
            }
        }
        return ExifBlock.of(b.array())
    }
}
