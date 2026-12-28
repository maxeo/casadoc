package net.maxeo.casadoc.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FormStepsTest {
    private fun box(name: String, kind: FieldKind, page: Int, top: Float, left: Float = 0.1f, value: String = "") =
        FormBox(FormField(name, name, kind, value), page, Area(left, top, left + 0.2f, top + 0.05f), "")

    @Test fun startsFromTheTopOfTheFirstPage() {
        val right = box("cognome", FieldKind.TEXT, 0, 0.2f, 0.6f)
        val left = box("nome", FieldKind.TEXT, 0, 0.2f)
        assertSame(left, FormSteps.first(listOf(box("firma", FieldKind.SIGNATURE, 1, 0.1f), box("data", FieldKind.TEXT, 0, 0.5f), right, left)))
    }

    /** Una riga non è mai proprio diritta, e un campo con più caselle si compila una volta sola. */
    @Test fun goesAcrossARowAndThenDown() {
        val steps = FormSteps.all(listOf(box("firma", FieldKind.SIGNATURE, 1, 0.1f), box("turno", FieldKind.RADIO, 0, 0.4f, 0.5f), box("turno", FieldKind.RADIO, 0, 0.4f), box("telefono", FieldKind.TEXT, 0, 0.2f, 0.6f), box("email", FieldKind.TEXT, 0, 0.205f), box("note", FieldKind.TEXT, 0, 0.3f)))
        assertEquals(listOf("email", "telefono", "note", "turno", "firma"), steps.map { it.field.name })
        assertEquals(2, steps[3].boxes.size)
    }

    @Test fun whatIsStillMissing() {
        fun missing(kind: FieldKind, value: String) = FormStep(FormField("x", null, kind, ""), emptyList()).missing(value)
        assertEquals(listOf(true, true, true, false, false), listOf(missing(FieldKind.TEXT, " "), missing(FieldKind.CHOICE, ""), missing(FieldKind.RADIO, PdfForm.OFF), missing(FieldKind.CHECK, PdfForm.OFF), missing(FieldKind.TEXT, "x")))
    }

    @Test fun signsTheFirstEmptySpace() {
        val one = box("prima", FieldKind.SIGNATURE, 0, 0.8f)
        val two = box("seconda", FieldKind.SIGNATURE, 2, 0.1f)
        val all = listOf(two, box("nome", FieldKind.TEXT, 0, 0.1f), one)
        assertSame(one, FormSteps.toSign(all, emptySet()))
        assertSame(two, FormSteps.toSign(all, setOf("prima")))
        // firmati tutti, si rifà il primo
        assertSame(one, FormSteps.toSign(all, setOf("prima", "seconda")))
        assertNull(FormSteps.toSign(listOf(box("nome", FieldKind.TEXT, 0, 0.1f)), emptySet()))
    }

    @Test fun writesInTheFirstEmptyField() {
        val all = listOf(box("nome", FieldKind.TEXT, 0, 0.1f, value = "Ada"), box("scelta", FieldKind.CHOICE, 0, 0.2f), box("via", FieldKind.TEXT, 0, 0.3f), box("note", FieldKind.TEXT, 1, 0.1f))
        assertEquals("via", FormSteps.toWrite(all, emptyMap())?.field?.name)
        assertEquals("note", FormSteps.toWrite(all, mapOf("via" to "Roma"))?.field?.name)
        // svuotato, torna da scrivere
        assertEquals("nome", FormSteps.toWrite(all, mapOf("nome" to ""))?.field?.name)
        assertNull(FormSteps.toWrite(all, mapOf("via" to "Roma", "note" to "x")))
    }
}
