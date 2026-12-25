package net.maxeo.casadoc.format

private val UNSPACED = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA)

/** Cinese e giapponese, con la loro punteggiatura: fra due di questi segni non va uno spazio, nemmeno quando si uniscono due righe. */
val Char.isUnspaced get() = this in "ー、。！？「」『』（）【】《》・：；，" || Character.UnicodeScript.of(code) in UNSPACED

/** I segni larghi quanto alti, coreano compreso: ognuno vale due lettere latine. */
val Char.isWide get() = isUnspaced || Character.UnicodeScript.of(code) == Character.UnicodeScript.HANGUL

/** Unisce delle parole con lo spazio, dove la lingua lo vuole. */
fun joinWords(words: List<String>): String = buildString {
    for (w in words) {
        if (isNotEmpty() && w.isNotEmpty() && !(last().isUnspaced && w[0].isUnspaced)) append(' ')
        append(w)
    }
}
