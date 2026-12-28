package net.maxeo.casadoc.pdf

import kotlin.math.abs

/** Una cosa da compilare: un campo coi suoi riquadri, che per una scelta sono tanti e di solito uno solo. */
class FormStep(val field: FormField, val boxes: List<FormBox>) {
    val box get() = boxes.first()

    /** Se si sceglie fra più caselle. */
    val isChoice = field.kind == FieldKind.RADIO || field.kind == FieldKind.CHECK && boxes.map { it.option }.distinct().size > 1

    /** Se ci si aspetta che qualcosa ci sia, e non c'è ancora; una casella può restare vuota, e la firma si vede da sé. */
    fun missing(value: String) = when (field.kind) {
        FieldKind.TEXT, FieldKind.CHOICE -> value.isBlank()
        FieldKind.RADIO -> value == PdfForm.OFF
        FieldKind.CHECK, FieldKind.SIGNATURE -> false
    }
}

/** In un modulo, il riquadro a cui portare chi compila: si va dall'alto in basso, da sinistra a destra, una pagina dopo l'altra. */
object FormSteps {
    /** Tutto quello che c'è da compilare, un campo una volta sola, nell'ordine in cui si legge. */
    fun all(boxes: List<FormBox>): List<FormStep> = sorted(boxes).groupBy { it.field.name }.values.map { FormStep(it[0].field, it) }

    /** Il primo del modulo, che di riquadri ne ha sempre almeno uno. */
    fun first(boxes: List<FormBox>): FormBox = sorted(boxes).first()

    /** Lo spazio per la firma ancora vuoto, o il primo se sono firmati tutti ([signed]); null se il modulo non ne ha. */
    fun toSign(boxes: List<FormBox>, signed: Set<String>): FormBox? {
        val spaces = sorted(boxes.filter { it.field.kind == FieldKind.SIGNATURE })
        return spaces.firstOrNull { it.field.name !in signed } ?: spaces.firstOrNull()
    }

    /** Il primo campo di testo ancora vuoto, coi valori nuovi [values]; null se non ce ne sono. */
    fun toWrite(boxes: List<FormBox>, values: Map<String, String>): FormBox? =
        sorted(boxes.filter { it.field.kind == FieldKind.TEXT && (values[it.field.name] ?: it.field.value).isEmpty() }).firstOrNull()

    private fun sorted(boxes: List<FormBox>): List<FormBox> {
        val rows = ArrayList<MutableList<FormBox>>()
        for (b in boxes.sortedWith(compareBy({ it.page }, { it.area.top }, { it.area.left }))) {
            val row = rows.lastOrNull()?.takeIf { it[0].page == b.page && level(it[0].area, b.area) }
            if (row != null) row += b else rows += mutableListOf(b)
        }
        return rows.flatMap { row -> row.sortedBy { it.area.left } }
    }

    // chi disegna i moduli non mette i riquadri di una riga proprio alla stessa altezza
    private fun level(a: Area, b: Area): Boolean {
        val near = minOf(a.bottom - a.top, b.bottom - b.top) / 2
        return abs(a.top - b.top) < near || abs(a.top + a.bottom - b.top - b.bottom) / 2 < near
    }
}
