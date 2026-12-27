package net.maxeo.casadoc.samplefiles

import java.util.Locale

/** Un pacchetto di file di esempio: dove sta, quanto pesa e la sua impronta. Se non tornano, quello che arriva si butta. */
class SamplePack(val language: String, val url: String, val size: Long, val sha256: String)

/**
 * I pacchetti pubblicati, fatti da tools/samples/pack.py, in una release di GitHub a parte. Quelli pubblicati non si sostituiscono mai:
 * file nuovi vanno sotto un tag nuovo, e qui cambiano indirizzo, misura e impronta.
 */
object SamplePacks {
    private const val RELEASE = "https://github.com/maxeo/casadoc/releases/download/samples-3/"

    val ITALIAN = SamplePack("it", RELEASE + "samples-it.zip", 1_940_570, "4c31469ea772d9765123c47f6bfecc0cb7f52ca0ef5410bdd6e126711914f52d")
    val ENGLISH = SamplePack("en", RELEASE + "samples-en.zip", 1_942_815, "c869d7b2f1215c34ddaa04598f9a3866f8322af100944a518d1bbaeef7def967")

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
