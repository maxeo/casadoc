package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.CompoundBuilder
import net.maxeo.casadoc.view.word.PageText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Documenti di Word scritti un byte alla volta, con le tabelle interne che non tornano. */
class DocStructureTest {
    private fun little(size: Int, put: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(put).array()

    private val text = "Testo di prova. ".repeat(1_000) + "\r"

    /** Il testo sta dal byte 1024, in [pieces] pezzi che indicano tutti gli stessi byte. */
    private fun page(pieces: Int = 1, styles: ByteArray = ByteArray(0)): PageText {
        val list = little(5 + (pieces + 1) * 4 + pieces * 8) {
            put(2).putInt((pieces + 1) * 4 + pieces * 8)
            for (i in 0..pieces) putInt(i * text.length)
            repeat(pieces) { putShort(0).putInt(0x40000000 or (1024 * 2)).putShort(0) }
        }
        val main = little(1024 + text.length) {
            putShort(0, 0xA5EC.toShort()).putShort(2, 0xC1).putInt(0x4C, pieces * text.length)
            fun table(index: Int, at: Int, size: Int) = putInt(0x9A + index * 8, at).putInt(0x9E + index * 8, size)
            table(33, 0, list.size)
            table(1, list.size, styles.size)
            position(1024)
            put(text.toByteArray())
        }
        return PageText.of(DocReader.open(PageText.file(".doc", CompoundBuilder.build("WordDocument" to main, "0Table" to list + styles + ByteArray(4096))), "a.doc"))
    }

    @Test fun textIsNoLongerThanTheFile() {
        assertTrue(page().html.contains("Testo di prova."))
        val html = page(2_000).html
        assertTrue("${html.length}", html.contains("Testo di prova.") && html.length < 200_000)
    }

    /** Stili di carattere che ne richiamano altri, o sé stessi. */
    @Test(timeout = 10_000) fun stylesThatNameEachOther() {
        fun style(kind: Int, run: ByteArray): ByteArray {
            val parts = if (kind == 1) little(4) { putShort(2) } + little(2) { putShort(run.size.toShort()) } + run else little(2) { putShort(run.size.toShort()) } + run
            val body = little(14) { putShort(0); putShort((kind or (0xFFF shl 4)).toShort()); putShort(if (kind == 1) 2 else 1); position(10); putShort(0); putShort(0) } + parts
            return little(2) { putShort(body.size.toShort()) } + body
        }
        fun use(vararg ids: Int) = little(ids.size * 4 + 3) { for (i in ids) putShort(0x4A30).putShort(i.toShort()); putShort(0x0835).put(1) }
        for (last in listOf(40, 1)) {
            val sheet = little(20) { putShort(18); putShort(42); putShort(10) } + style(1, use(1)) + (1..40).fold(ByteArray(0)) { all, i -> all + style(2, use(minOf(i + 1, 40), if (last == 1) 1 else minOf(i + 1, 40))) }
            assertTrue("font-weight:700" in page(styles = sheet).html)
        }
    }
}
