package net.maxeo.casadoc.ocr

/** Il titolo di una pagina scansionata, da proporre come nome: solo se non ci sono dubbi, perché un nome sbagliato è peggio della data. */
object ScanTitle {
    /** [height] è l'altezza dell'immagine in cui stanno [lines]. */
    fun of(lines: List<OcrLine>, height: Int): String? {
        val level = lines.filter { l -> l.words.all { w -> tall(w) > 0 } }
        if (level.size < 4) return null
        val usual = level.map(::tall).sorted()[level.size / 2]
        val top = level.filter { l -> l.words[0].corners[0].y < height * 0.4f }.sortedByDescending(::tall)
        val best = top.firstOrNull() ?: return null
        // due righe grandi uguali: un titolo su due righe, o un'intestazione. Quale delle due sia non si sa
        if (tall(best) < usual * 1.4f || top.size > 1 && tall(top[1]) > tall(best) * 0.85f || best.confidence < 0.85f) return null
        val text = best.words.joinToString(" ") { it.text }.trim(' ', '.', ',', ':', ';', '-', '_', '|')
        return text.takeIf { t -> t.length in 5..60 && best.words.size <= 8 && t.count { it.isLetter() || it == ' ' } >= t.length * 0.7f }
    }

    private fun tall(w: OcrWord) = (w.corners[3].y + w.corners[2].y - w.corners[0].y - w.corners[1].y) / 2
    private fun tall(l: OcrLine) = l.words.map(::tall).sorted()[l.words.size / 2]
}
