package net.maxeo.casadoc.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Il nome di un campo è la scritta che ha accanto; se potrebbe essere di un altro, nessuno. */
class FieldNamesTest {
    /** Una pagina con le scritte [words] (da sinistra, dall'alto), in lettere larghe 0,01 e alte 0,015. */
    private fun page(vararg words: Triple<Float, Float, String>): FormPage {
        val text = StringBuilder()
        val boxes = ArrayList<Float>()
        for ((x, y, w) in words) {
            for ((i, c) in w.withIndex()) {
                text.append(c)
                boxes += if (c == ' ') listOf(0f, 0f, 0f, 0f) else listOf(x + i * 0.01f, y, x + (i + 1) * 0.01f, y + 0.015f)
            }
            text.append('\n')
            boxes += listOf(0f, 0f, 0f, 0f)
        }
        return FormPage(PageText(text.toString(), boxes.toFloatArray()), 0.707f)
    }

    private fun box(name: String, left: Float, top: Float, right: Float, bottom: Float, kind: FieldKind = FieldKind.TEXT, option: String = "", hint: String? = null) =
        FormBox(FormField(name, hint, kind, ""), 0, Area(left, top, right, bottom), option)

    private fun names(page: FormPage, vararg boxes: FormBox) = FieldNames.of(FormSteps.all(boxes.toList()), mapOf(0 to page))

    @Test fun theWritingAboveOrOnTheLeft() {
        val n = names(page(Triple(0.1f, 0.08f, "Chi partecipa"), Triple(0.1f, 0.2f, "Nome e cognome *"), Triple(0.1f, 0.3f, "Email:"), Triple(0.6f, 0.3f, "Telefono"), Triple(0.1f, 0.5f, "Codice fiscale:"), Triple(0.1f, 0.6f, "Via ........")),
            box("t1", 0.1f, 0.22f, 0.9f, 0.25f), box("t2", 0.1f, 0.32f, 0.55f, 0.35f), box("t3", 0.6f, 0.32f, 0.9f, 0.35f), box("t4", 0.27f, 0.495f, 0.8f, 0.52f), box("t5", 0.14f, 0.595f, 0.8f, 0.62f)).fields
        assertEquals(mapOf("t1" to "Nome e cognome", "t2" to "Email", "t3" to "Telefono", "t4" to "Codice fiscale", "t5" to "Via"), n)
    }

    /** Qualche modulo ha la riga e, sotto, che cosa ci va: allora la scritta che si ha sopra è del campo precedente. */
    @Test fun theWritingBelow() {
        val n = names(page(Triple(0.1f, 0.232f, "Cognome"), Triple(0.1f, 0.332f, "Luogo")), box("a", 0.1f, 0.2f, 0.5f, 0.23f), box("b", 0.1f, 0.3f, 0.5f, 0.33f)).fields
        assertEquals(mapOf("a" to "Cognome", "b" to "Luogo"), n)
    }

    @Test fun whatIsNotSureHasNoName() {
        // a metà strada fra due campi
        assertTrue(names(page(Triple(0.1f, 0.235f, "Nome")), box("a", 0.1f, 0.2f, 0.5f, 0.23f), box("b", 0.1f, 0.255f, 0.5f, 0.285f)).fields.isEmpty())
        // l'unità di misura è del campo che la precede
        assertEquals(mapOf("peso" to "Peso"), names(page(Triple(0.1f, 0.2f, "Peso"), Triple(0.305f, 0.2f, "kg")), box("peso", 0.15f, 0.195f, 0.3f, 0.22f), box("x", 0.36f, 0.195f, 0.5f, 0.22f)).fields)
        // un testo da leggere, non un nome
        assertTrue(names(page(Triple(0.1f, 0.2f, "Il laboratorio non risponde"), Triple(0.1f, 0.22f, "degli oggetti lasciati nei"), Triple(0.1f, 0.24f, "locali dopo la chiusura")), box("a", 0.1f, 0.262f, 0.5f, 0.29f)).fields.isEmpty())
        assertTrue(names(page(), box("a", 0.1f, 0.2f, 0.5f, 0.23f)).fields.isEmpty())
    }

    @Test fun boxesAreNamedOnTheRight() {
        val n = names(page(Triple(0.13f, 0.2f, "Ho letto le regole e accetto"), Triple(0.13f, 0.218f, "di rispettarle"), Triple(0.13f, 0.3f, "Mattina"), Triple(0.33f, 0.3f, "Sera")),
            box("ok", 0.1f, 0.198f, 0.12f, 0.215f, FieldKind.CHECK, "Yes"), box("turno", 0.1f, 0.298f, 0.12f, 0.315f, FieldKind.RADIO, "m", "Turno preferito"), box("turno", 0.3f, 0.298f, 0.32f, 0.315f, FieldKind.RADIO, "s"))
        assertEquals("Ho letto le regole e accetto di rispettarle", n.fields["ok"])
        assertEquals(mapOf("m" to "Mattina", "s" to "Sera"), n.options.mapKeys { it.key.option })
        assertEquals("Turno preferito", n.fields["turno"])
    }

    @Test fun internalNamesAreNeverShown() {
        for (raw in listOf("name", "Text1", "nome_cognome", "firstName", "topmostSubform[0]", "a.b", "")) assertNull(raw, FieldNames.hint(raw, listOf("name")))
        assertNull(FieldNames.hint(null, listOf("x")))
        assertEquals("Nome e cognome", FieldNames.hint(" Nome e cognome: ", listOf("name")))
    }

    @Test fun datesButNotBirthdays() {
        for (d in listOf("Data di inizio", "startDate", "Eintrittsdatum", "Fecha", "日付", "개시 날짜", "date_2")) assertTrue(d, FieldNames.isDate(d))
        for (d in listOf("Data di nascita", "Geburtsdatum", "生年月日", "Candidata", "update", "Email")) assertFalse(d, FieldNames.isDate(d))
    }
}
