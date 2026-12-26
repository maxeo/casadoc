package net.maxeo.casadoc.samplefiles

import java.util.Locale

/** Un pacchetto di file di esempio: dove sta, quanto pesa e la sua impronta. Se non tornano, quello che arriva si butta. */
class SamplePack(val language: String, val url: String, val size: Long, val sha256: String)

/**
 * I pacchetti pubblicati, fatti da tools/samples/pack.py, in una release di GitHub a parte. Quelli pubblicati non si sostituiscono mai:
 * file nuovi vanno sotto un tag nuovo, e qui cambiano indirizzo, misura e impronta.
 */
object SamplePacks {
    private const val RELEASE = "https://github.com/maxeo/casadoc/releases/download/samples-1/"

    val ITALIAN = SamplePack("it", RELEASE + "samples-it.zip", 1_939_074, "63bf56e3277b7f6e0b5638b928ca500f97e5f8c9dafabdbb7fe67a9d640dc4dc")
    val ENGLISH = SamplePack("en", RELEASE + "samples-en.zip", 1_941_325, "30e5465021962ede87cc79213f911fc817af49742dfb0a5c89d756e7dbe123d2")

    /** Le altre lingue dell'app hanno gli esempi in inglese. */
    fun forLanguage(locale: Locale): SamplePack = if (locale.language == "it") ITALIAN else ENGLISH
}

/** Che cosa fa la riga delle impostazioni: aprire la cartella che c'è, aspettare lo scaricamento in corso o scaricare. */
enum class SampleAction { OPEN, WAIT, DOWNLOAD }

fun sampleAction(present: Boolean, running: Boolean): SampleAction = when {
    present -> SampleAction.OPEN
    running -> SampleAction.WAIT
    else -> SampleAction.DOWNLOAD
}
