package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Test

/** Quali pagine di un PDF sono foto, quali testo e quali tutte e due. */
class SheetContentsTest {
    private fun read(rotation: Int = 0, draw: SamplePdf.() -> Unit): SheetContents = SamplePdf("t", 0).run {
        pdf.addPage(PDPage(PDRectangle(600f, 800f)).apply { cosObject.setItem("Resources", SamplePdf.dict() as COSBase); this.rotation = rotation })
        draw()
        SheetContents.of(pdf.getPage(0)).also { pdf.close() }
    }

    private fun SamplePdf.picture(id: String, width: Int = 1200, height: Int = 1600) = objects(0).setItem(id, stream(ByteArray(9), null,
        "Subtype" to COSName.IMAGE, "Width" to COSInteger.get(width.toLong()), "Height" to COSInteger.get(height.toLong())) as COSBase)

    private fun SheetContents.box() = listOf(left, top, right, bottom).map { Math.round(it * 100) }

    @Test fun textStaysText() {
        assertEquals(SheetKind.TEXT, read { write(0, "BT /F1 12 Tf (ciao) Tj ET") }.kind)
        // un logo non fa di una lettera una foto
        assertEquals(SheetKind.TEXT, read { picture("I"); write(0, "q 60 0 0 60 20 700 cm /I Do Q BT (ciao) Tj ET") }.kind)
        assertEquals(SheetKind.TEXT, read { }.kind)
    }

    @Test fun aPhotoIsFoundWithItsPlaceAndSize() {
        val whole = read { picture("I"); write(0, "q 600 0 0 800 0 0 cm /I Do Q") }
        assertEquals(SheetKind.PHOTO, whole.kind)
        assertEquals(listOf(0, 0, 100, 100), whole.box())
        assertEquals(1600, whole.side)
        // al centro del foglio, coi margini: in basso ce n'è di più
        val placed = "q 300 0 0 400 60 160 cm /I Do Q"
        assertEquals(listOf(10, 30, 60, 80), read { picture("I"); write(0, placed) }.box())
        assertEquals(3200, read { picture("I"); write(0, placed) }.side)
        assertEquals(listOf(20, 10, 70, 60), read(90) { picture("I"); write(0, placed) }.box())
        assertEquals(listOf(40, 20, 90, 70), read(180) { picture("I"); write(0, placed) }.box())
        assertEquals(listOf(30, 40, 80, 90), read(270) { picture("I"); write(0, placed) }.box())
    }

    @Test fun scansWithHiddenTextAndStripsArePhotos() {
        assertEquals(SheetKind.PHOTO, read { picture("I"); write(0, "q 600 0 0 800 0 0 cm /I Do Q BT 3 Tr (letto) Tj ET") }.kind)
        val strips = read { picture("I", 1200, 100); write(0, (0 until 16).joinToString("\n") { "q 600 0 0 50 0 ${it * 50} cm /I Do Q" }) }
        assertEquals(SheetKind.PHOTO, strips.kind)
        assertEquals(listOf(0, 0, 100, 100), strips.box())
        // il fondo bianco sotto
        assertEquals(SheetKind.PHOTO, read { picture("I"); write(0, "1 g 0 0 600 800 re f q 600 0 0 800 0 0 cm /I Do Q") }.kind)
    }

    @Test fun picturesWithSomethingElseAreMixed() {
        val photo = "q 600 0 0 400 0 0 cm /I Do Q "
        assertEquals(SheetKind.MIXED, read { picture("I"); write(0, photo + "BT (didascalia) Tj ET") }.kind)
        assertEquals(SheetKind.MIXED, read { picture("I"); write(0, photo + "10 10 50 50 re S") }.kind)
        assertEquals(SheetKind.MIXED, read { picture("I"); write(0, photo); link(0, "x") }.kind)
        // «Tr» vale solo finché dura q
        assertEquals(SheetKind.MIXED, read { picture("I"); write(0, photo + "q 3 Tr Q BT (visto) Tj ET") }.kind)
    }
}
