package net.maxeo.casadoc.l10n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** Ogni lingua ha tutti i testi di `values/`, e nient'altro, con gli stessi segnaposto. */
class TranslationsTest {
    private val base = TextFolders.read(File(TextFolders.res, "values")).filter { it.translatable }
    private val languages = TextFolders.languages.associate { it.name to TextFolders.read(it) }

    private fun assertNone(problems: List<String>) = assertTrue(problems.joinToString("\n", "${problems.size} problemi:\n"), problems.isEmpty())

    @Test fun everyLanguageHasEveryText() {
        assertTrue("mancano le traduzioni", languages.size >= 5 && base.size > 1000)
        assertNone(languages.flatMap { (language, texts) ->
            val own = texts.map { it.file to it.name }
            val expected = base.map { it.file to it.name }
            (expected - own.toSet()).map { "$language: manca $it" } + (own - expected.toSet()).map { "$language: di troppo $it" }
        })
    }

    @Test fun keysAreUnique() = assertNone((languages + ("values" to TextFolders.read(File(TextFolders.res, "values")))).flatMap { (language, texts) ->
        texts.groupBy { it.name }.filter { it.value.size > 1 }.map { "$language: ${it.key} due volte" }
    })

    @Test fun kindsAndQuantities() = assertNone(languages.flatMap { (language, texts) ->
        val own = texts.associateBy { it.name }
        val wanted = quantities(language)
        base.mapNotNull { e ->
            val t = own[e.name] ?: return@mapNotNull null
            when {
                t.plural != e.plural -> "$language: ${e.name} è di un altro tipo"
                t.plural && t.forms.keys != wanted -> "$language: ${e.name} ha ${t.forms.keys}, servono $wanted"
                t.forms.values.any { it.isBlank() } && e.forms.values.none { it.isBlank() } -> "$language: ${e.name} è vuoto"
                else -> null
            }
        }
    } + base.filter { it.plural && it.forms.keys != setOf("one", "other") }.map { "values: ${it.name} ha ${it.forms.keys}" })

    @Test fun placeholders() {
        // le forme di un plurale possono tacere il numero («un file»), ma non usarne uno che il codice non passa
        fun of(e: Entry) = e.forms.values.flatMap { PLACEHOLDER.findAll(it).map { m -> m.value } }.toSortedSet()
        val expected = base.associate { it.name to of(it) }
        assertNone(languages.flatMap { (language, texts) ->
            texts.filter { it.name in expected && of(it) != expected[it.name] }.map { "$language: ${it.name} ha ${of(it)}, servono ${expected[it.name]}" }
        } + (languages + ("values" to base)).flatMap { (language, texts) ->
            texts.filter { e -> e.forms.values.any { LOOSE.containsMatchIn(it) } }.map { "$language: ${it.name} ha un segnaposto senza numero" }
        })
    }

    /** «È pronta» manda a una voce del menu: deve chiamarsi proprio così. */
    @Test fun theVaultMenuIsQuotedAsItIs() = assertNone((languages + ("values" to base)).mapNotNull { (language, texts) ->
        val all = texts.associate { it.name to it.forms.getValue(it.forms.keys.last()) }
        if (all.getValue("vault_items_move_in") in all.getValue("vault_ready_move_detail")) null else "$language: la voce del menu ha un altro nome"
    })

    @Test fun eachFolderSaysItsLanguage() {
        for ((folder, texts) in languages) {
            val tag = texts.single { it.name == "language_tag" }.forms.getValue("")
            assertEquals(folder.removePrefix("values-").replace("-r", "-"), Locale.forLanguageTag(tag).toLanguageTag())
        }
    }

    // le quantità di ogni lingua secondo Unicode; per una lingua nuova con altre forme si aggiunge una riga
    private fun quantities(folder: String): Set<String> = when (val language = folder.removePrefix("values-").substringBefore('-')) {
        "es", "fr", "it", "pt" -> setOf("one", "many", "other")
        "ja", "ko", "zh", "th", "vi", "in", "id" -> setOf("other")
        "pl", "uk", "ru", "cs", "sk", "lt" -> setOf("one", "few", "many", "other")
        "ro", "hr", "sr", "bs" -> setOf("one", "few", "other")
        "sl" -> setOf("one", "two", "few", "other")
        "ar" -> setOf("zero", "one", "two", "few", "many", "other")
        else -> setOf("one", "other").also { check(language.length in 2..3) }
    }

    private companion object {
        val PLACEHOLDER = Regex("""%\d+\$[a-z]""")
        // «%s» o «%d» senza numero; «%%» è un per cento
        val LOOSE = Regex("""(?<!%)(?:%%)*%[sd]""")
    }
}
