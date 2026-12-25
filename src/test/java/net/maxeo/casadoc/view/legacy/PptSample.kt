package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.CompoundBuilder
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Una presentazione ppt inventata, larga 960 × 720 pixel e scritta un record alla volta. Le pagine sono `slide(…)`, le misure in 576esimi di pollice. */
internal class PptSample(private vararg val slides: ByteArray) {
    var master = container(PptRecord.MAIN_MASTER, slideAtom(), SCHEME, drawing())
    var environment = ByteArray(0)
    var documentExtra = ByteArray(0)
    var drawingGroup = ByteArray(0)
    var notes: ByteArray? = null
    var pictures = ByteArray(0)
    private val out = ByteArrayOutputStream()
    private var lastEdit = 0

    /** Scrive in fondo dei pezzi (numero → contenuto) e l'indice che li rende validi. */
    private fun save(parts: Map<Int, ByteArray>, previous: Int) {
        val places = parts.map { (id, data) -> (id to out.size()).also { out.write(data) } }
        val directory = out.size()
        out.write(record(PptRecord.PERSIST_DIRECTORY, *places.flatMap { (id, at) -> listOf(1 shl 20 or id, at) }.toTypedArray()))
        lastEdit = out.size()
        out.write(record(PptRecord.USER_EDIT, 0, 0, previous, directory, 1, 100, 0))
    }

    private fun document(): ByteArray {
        fun entry(part: Int, id: Int) = record(PptRecord.SLIDE_PERSIST, part, 0, 0, id, 0)
        return container(
            PptRecord.DOCUMENT, record(PptRecord.DOCUMENT_ATOM, 5760, 4320, 0, 0, 0, 0, 0, 0, 1.toShort(), 0.toShort(), 0), documentExtra, container(PptRecord.ENVIRONMENT, environment),
            container(PptRecord.DRAWING_GROUP, container(PptRecord.DGG, drawingGroup)),
            container(PptRecord.LIST_WITH_TEXT, entry(2, MASTER), instance = 1),
            container(PptRecord.LIST_WITH_TEXT, *Array(slides.size) { entry(10 + it, 256 + it) }),
            container(PptRecord.LIST_WITH_TEXT, entry(3, NOTES), instance = 2),
        )
    }

    /** I byte del file; [later] sono le slide cambiate da un salvataggio successivo, [previous] il salvataggio che l'ultimo dice di avere prima. */
    fun bytes(later: Map<Int, ByteArray> = emptyMap(), previous: Int? = null, token: Int = 0xE391C05F.toInt(), user: Boolean = true): ByteArray {
        out.reset()
        save(mapOf(1 to document(), 2 to master) + slides.withIndex().associate { 10 + it.index to it.value } + (notes?.let { mapOf(3 to it) } ?: emptyMap()), previous ?: 0)
        if (later.isNotEmpty()) save(later.mapKeys { 10 + it.key }, lastEdit)
        // lungo almeno quanto un flusso vero, che non finisce nei pezzetti
        val streams = arrayListOf("PowerPoint Document" to out.toByteArray(), "Pictures" to pictures)
        if (user) streams += "Current User" to record(4086, 20, token, lastEdit, 0, 0)
        return CompoundBuilder.build(*streams.toTypedArray())
    }

    fun <T> use(bytes: ByteArray = bytes(), action: (PptPresentation) -> T): T = PptPresentation(PptFile.open(CompoundFile.open(file(bytes)))).use(action)

    inline fun <reified T : SlideElement> only(): T = use { it.slide(0).elements.single() as T }

    companion object {
        const val MASTER = 0x80000000.toInt()
        const val NOTES = 700

        /** Sfondo bianco, testo nero, ombra grigia, titolo blu, riempimento verde, risalto rosso, collegamenti #0102ff, ultimo giallo. */
        val SCHEME = record(PptRecord.COLOR_SCHEME, 0xFFFFFF, 0, 0x808080, 0xFF0000, 0x00FF00, 0x0000FF, 0xFF0201, 0x00FFFF, instance = 1)

        fun file(bytes: ByteArray) = File.createTempFile("vecchia", ".ppt").apply { deleteOnExit(); writeBytes(bytes) }

        fun record(type: Int, vararg values: Any, instance: Int = 0, version: Int = 0): ByteArray {
            val body = ByteArrayOutputStream()
            for (v in values) body.write(
                when (v) {
                    is Int -> little(4).putInt(v).array()
                    is Short -> little(2).putShort(v).array()
                    is Byte -> byteArrayOf(v)
                    is String -> v.toByteArray(Charsets.UTF_16LE)
                    else -> v as ByteArray
                }
            )
            return little(8).putShort((instance shl 4 or version).toShort()).putShort(type.toShort()).putInt(body.size()).array() + body.toByteArray()
        }

        private fun little(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

        fun container(type: Int, vararg inside: ByteArray, instance: Int = 0) = record(type, *inside, instance = instance, version = 0xF)

        /** [follows]: oggetti (1), colori (2) e sfondo (4) del mastro. */
        fun slideAtom(notes: Int = 0, follows: Int = 7) = record(PptRecord.SLIDE_ATOM, 0, 0, 0, MASTER, notes, follows.toShort(), 0.toShort())

        fun slide(vararg shapes: ByteArray, atom: ByteArray = slideAtom(), extra: ByteArray = ByteArray(0)) = container(PptRecord.SLIDE, atom, extra, SCHEME, drawing(*shapes))

        fun drawing(vararg shapes: ByteArray, background: ByteArray = ByteArray(0)) =
            container(PptRecord.DRAWING, container(PptRecord.DG, container(PptRecord.GROUP, container(PptRecord.SHAPE, record(PptRecord.SHAPE_ATOM, 0, 5)), *shapes), background))

        /** Le proprietà di una forma: un numero, o dei dati che finiscono in coda. */
        fun properties(vararg values: Pair<Int, Any>): ByteArray {
            val body = values.flatMap { (id, v) -> if (v is ByteArray) listOf((id or 0x8000).toShort(), v.size) else listOf(id.toShort(), v as Int) }
            return record(PptRecord.PROPERTIES, *body.toTypedArray(), *values.mapNotNull { it.second as? ByteArray }.toTypedArray(), instance = values.size, version = 3)
        }

        fun anchor(left: Int, top: Int, right: Int, bottom: Int) = record(PptRecord.CLIENT_ANCHOR, top.toShort(), left.toShort(), right.toShort(), bottom.toShort())

        fun childAnchor(left: Int, top: Int, right: Int, bottom: Int) = record(PptRecord.CHILD_ANCHOR, left, top, right, bottom)

        fun shape(type: Int, place: ByteArray, vararg inside: ByteArray, flags: Int = 0, id: Int = 1) = container(PptRecord.SHAPE, record(PptRecord.SHAPE_ATOM, id, flags or 0xA00, instance = type), *inside, place)

        fun group(place: ByteArray, left: Int, top: Int, right: Int, bottom: Int, vararg children: ByteArray) =
            container(PptRecord.GROUP, container(PptRecord.SHAPE, record(PptRecord.GROUP_SPACE, left, top, right, bottom), record(PptRecord.SHAPE_ATOM, 9, 0x201), place), *children)

        fun placeholder(kind: Int) = container(PptRecord.CLIENT_DATA, record(PptRecord.PLACEHOLDER, 0, kind.toByte(), 0.toByte(), 0.toShort()))

        /** Una casella col suo testo di tipo [type] (0 titolo, 1 corpo, 2 note, 4 altro). */
        fun text(type: Int, text: String, vararg more: ByteArray) = container(PptRecord.TEXTBOX, record(PptRecord.TEXT_HEADER, type), record(PptRecord.TEXT_CHARS, text), *more)

        /** Senza riempimento né bordo. */
        val PLAIN = properties(0x1BF to 0x100000, 0x1FF to 0x80000)
        val BOX = anchor(600, 1200, 1200, 1800)
    }
}
