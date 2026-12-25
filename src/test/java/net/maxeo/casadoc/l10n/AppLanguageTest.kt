package net.maxeo.casadoc.l10n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** La scelta della lingua, per la parte che non è di Android. */
class AppLanguageTest {
    private fun tag(l: Locale?) = l?.toLanguageTag()
    private fun locale(tag: String) = Locale.forLanguageTag(tag)

    /** L'elenco viene dalle cartelle, coi codici che le risorse dichiarano. */
    @Test fun everyTranslationCanBeChosen() {
        val declared = (TextFolders.languages + TextFolders.res.resolve("values")).map { f -> TextFolders.read(f).first { it.name == "language_tag" }.forms[""] }
        assertEquals(declared.toSet(), AppLanguage.all.map(::tag).toSet())
        assertEquals(declared.size, AppLanguage.all.size)
        assertEquals(listOf("Deutsch", "English", "Español", "Français", "Italiano", "Português (Brasil)", "日本語", "简体中文", "한국어"), AppLanguage.all.map(AppLanguage::name))
    }

    @Test fun aChoiceIsOneOfTheTranslations() {
        assertEquals("de", tag(AppLanguage.among(locale("de"))))
        assertEquals("de", tag(AppLanguage.among(locale("de-AT"))))
        assertEquals("pt-BR", tag(AppLanguage.among(locale("pt-BR"))))
        assertEquals("zh-CN", tag(AppLanguage.among(locale("zh-Hans-CN"))))
        assertNull(AppLanguage.among(locale("th")))
    }

    /** Dopo la scelta restano le lingue del telefono, che servono dove la scelta non basta. */
    @Test fun theChoiceComesBeforeThePhone() {
        val phone = listOf("it-IT", "de").map(::locale)
        assertEquals(listOf("de", "it-IT"), AppLanguage.order(locale("de"), phone).map(::tag))
        assertEquals(listOf("fr", "it-IT", "de"), AppLanguage.order(locale("fr"), phone).map(::tag))
    }

    /** La lingua di sistema è la prima del telefono in cui c'è l'app; se non ce n'è nessuna, l'inglese. */
    @Test fun thePhoneLanguageIsOneOfTheTranslations() {
        assertEquals("de", tag(AppLanguage.followed(listOf("th-TH", "de-AT", "it-IT").map(::locale))))
        assertEquals("en", tag(AppLanguage.followed(listOf(locale("th-TH")))))
        // il cinese tradizionale non è quello semplificato
        for (l in listOf("zh-TW", "zh-Hant-HK")) assertEquals(l, "ja", tag(AppLanguage.followed(listOf(l, "ja-JP").map(::locale))))
        assertEquals("zh-CN", tag(AppLanguage.followed(listOf(locale("zh-Hans-SG")))))
    }

    /** Aggiornando il telefono la scelta passa ad Android, ma non sopra una già fatta lì; una lingua tolta non passa. */
    @Test fun theChoiceMovesToAndroid() {
        assertEquals("fr", tag(AppLanguage.passed("fr", free = true)))
        assertNull(AppLanguage.passed("fr", free = false))
        assertNull(AppLanguage.passed("th", free = true))
    }
}
