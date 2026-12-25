package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.format.isWide
import java.util.Locale

/** Le scritture che si sanno riconoscere, ognuna col suo modello. Quelli asiatici leggono anche le lettere latine. */
enum class OcrScript {
    LATIN, CHINESE, JAPANESE, KOREAN;

    companion object {
        fun of(locale: Locale) = when (locale.language) {
            "zh" -> CHINESE
            "ja" -> JAPANESE
            "ko" -> KOREAN
            else -> LATIN
        }

        /** Quelle delle lingue in uso, dalla più importante, e poi quelle accese a mano. */
        fun wanted(locales: List<Locale>, extra: Set<OcrScript>): List<OcrScript> = (locales.map(::of) + extra.sorted()).distinct().ifEmpty { listOf(LATIN) }

        /** Fra le letture della stessa pagina, quella che ha capito di più; a pari merito la prima. */
        fun best(readings: List<List<OcrLine>>): List<OcrLine> = readings.maxByOrNull(::sure).orEmpty()

        // chi non conosce una scrittura ne salta le righe o tira a indovinare con poca sicurezza: conta quanto si è letto, e quello incerto toglie
        private fun sure(lines: List<OcrLine>) = lines.sumOf { l -> l.words.sumOf { w -> w.text.length + w.text.count(Char::isWide) } * (l.confidence - 0.5) }
    }
}
