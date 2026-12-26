package net.maxeo.casadoc.pdf

/** In un modulo, il riquadro a cui portare chi compila: si va dall'alto in basso, una pagina dopo l'altra. */
object FormSteps {
    private val ORDER = compareBy<FormBox>({ it.page }, { it.area.top }, { it.area.left })

    /** Il primo del modulo, che di riquadri ne ha sempre almeno uno. */
    fun first(boxes: List<FormBox>): FormBox = boxes.minWith(ORDER)

    /** Lo spazio per la firma ancora vuoto, o il primo se sono firmati tutti ([signed]); null se il modulo non ne ha. */
    fun toSign(boxes: List<FormBox>, signed: Set<String>): FormBox? {
        val spaces = boxes.filter { it.field.kind == FieldKind.SIGNATURE }.sortedWith(ORDER)
        return spaces.firstOrNull { it.field.name !in signed } ?: spaces.firstOrNull()
    }

    /** Il primo campo di testo ancora vuoto, coi valori nuovi [values]; null se non ce ne sono. */
    fun toWrite(boxes: List<FormBox>, values: Map<String, String>): FormBox? =
        boxes.filter { it.field.kind == FieldKind.TEXT && (values[it.field.name] ?: it.field.value).isEmpty() }.minWithOrNull(ORDER)
}
