package net.maxeo.casadoc.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import net.maxeo.casadoc.l10n.Formats
import java.util.Locale

/** Con quale voce si può leggere un testo. */
object Voices {
    /** Le voci [installed] sul telefono per [language]; [usual] è quella che il telefono userebbe da sé. */
    data class Choice(val language: Locale, val usual: Voice?, val installed: List<Voice>)

    fun of(speech: TextToSpeech, language: Locale): Choice {
        val usual = runCatching { speech.setLanguage(language); speech.voice }.getOrNull()
        // quelle in rete manderebbero fuori il testo dei documenti
        val installed = runCatching { speech.voices }.getOrNull().orEmpty()
            .filter { it.locale.language == language.language && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .sortedWith(compareBy({ it.locale.country != usual?.locale?.country }, { it.locale.country }, { it.name }))
        return Choice(language, usual, installed)
    }

    /** Le lingue in cui leggere, dalla preferita: quella che il testo dichiara o, se non la dice, quella riconosciuta; se manca la voce, quella dell'app. */
    fun languages(context: Context, declared: String?, paragraphs: List<Paragraph>): List<Locale> {
        val own = declared?.let { Locale.forLanguageTag(it.replace('_', '-')) }?.takeIf { it.language.isNotEmpty() && it.language != "und" }
        return listOf(own ?: recognized(context, paragraphs), Formats.locale).distinctBy { it.language }
    }

    // la riconosce Android, sul telefono; se non è sicuro si legge nella lingua dell'app
    private fun recognized(context: Context, paragraphs: List<Paragraph>): Locale = runCatching {
        val sample = paragraphs.asSequence().filter { !it.silent }.take(60).joinToString(" ") { it.text }.take(2000)
        val found = context.getSystemService(TextClassificationManager::class.java).textClassifier.detectLanguage(TextLanguage.Request.Builder(sample).build())
        if (found.localeHypothesisCount == 0) return@runCatching null
        val first = found.getLocale(0)
        if (found.getConfidenceScore(first) >= 0.6f) first.toLocale() else null
    }.getOrNull() ?: Formats.locale
}
