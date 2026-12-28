package net.maxeo.casadoc.pdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.smoke.Samples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/** I nomi dei campi letti da un PDF vero, su più pagine e in una pagina girata: sul PC i caratteri di pdfbox non ci sono. */
@RunWith(AndroidJUnit4::class)
class FieldNamesDeviceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun manyPagesAlsoTurned() {
        val file = Samples.form(File(temp.root, "modulo.pdf"))
        val work = temp.newFolder()
        val steps = FormSteps.all(PdfForm.read(file.content(), work)!!.boxes)
        // quello che si può solo leggere non si compila
        assertEquals(setOf("fld_name", "fld_start", "fld_notes", "fld_ok", "fld_x", "fld_sign"), steps.map { it.field.name }.toSet())
        assertEquals(listOf("fld_name", "fld_start", "fld_notes", "fld_ok"), steps.take(4).map { it.field.name })
        val sign = steps.last().box.area
        assertTrue("la pagina è girata, e la firma più larga che alta", sign.right - sign.left > sign.bottom - sign.top)
        assertEquals(mapOf("fld_name" to Samples.NAME, "fld_start" to Samples.START, "fld_notes" to Samples.NOTES, "fld_ok" to Samples.AGREE, "fld_sign" to Samples.SIGNER),
            FieldNames.of(steps, PdfText.pages(file.content(), work, setOf(0, 1))).fields)
    }
}
