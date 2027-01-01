package net.maxeo.casadoc.ui.settings

import net.maxeo.casadoc.l10n.TextFolders
import net.maxeo.casadoc.l10n.XmlTexts
import net.maxeo.casadoc.ui.developer.DeveloperItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class SettingsSearchTest {
    private fun entries(folder: String) = XmlTexts(folder, Locale.forLanguageTag(folder.removePrefix("values-").replace("-r", "-"))).let { t ->
        SettingsSearch.entries({ t.string(it, emptyArray()) })
    }

    private val italian = entries("values-it")

    private fun found(query: String, all: List<SettingsEntry> = italian) = SettingsSearch.find(all, query).map { it.entry.target }

    private fun setting(s: Setting) = SettingsTarget.Of(s)

    @Test fun senzaAccentiNeMaiuscole() {
        assertTrue(setting(Setting.HOLD_SPEED) in found("VELOCITA"))
        assertTrue(setting(Setting.THEME) in found("modalita"))
        assertEquals(found("velocità"), found("velocita"))
    }

    @Test fun trovaISinonimiEIValori() {
        assertTrue(setting(Setting.THEME) in found("dark"))
        assertTrue(setting(Setting.THEME) in found("scuro"))
        assertTrue(found("ocr").containsAll(listOf(setting(Setting.READ_SCANS), setting(Setting.SCRIPTS), setting(Setting.SEARCH_PHOTOS))))
        assertTrue(SettingsTarget.Home(HomeItem.COFFEE) in found("donazione"))
        assertTrue(SettingsTarget.Home(HomeItem.THANKS) in found("spunto"))
        assertTrue(setting(Setting.START) in found("applicazioni"))
    }

    @Test fun laCreazioneSiTrovaFraGliOrdini() {
        assertTrue(found("creazione").containsAll(listOf(setting(Setting.DOCUMENT_ORDER), setting(Setting.FILE_ORDER))))
        assertTrue(found("creation", entries("values")).containsAll(listOf(setting(Setting.DOCUMENT_ORDER), setting(Setting.FILE_ORDER))))
    }

    @Test fun tutteLeParoleDevonoEsserci() {
        val reverse = found("ordine inverso")
        assertTrue(reverse.containsAll(listOf(setting(Setting.DOCUMENT_REVERSE), setting(Setting.FILE_REVERSE), setting(Setting.APP_REVERSE))))
        assertFalse(setting(Setting.DOCUMENT_ORDER) in found("ordine inverso cestino"))
        assertEquals(listOf(setting(Setting.TRASH_DAYS)), found("cestino giorni").filterIsInstance<SettingsTarget.Of>())
        assertTrue(found("parola che non c'è").isEmpty())
        assertTrue(found("   ").isEmpty())
    }

    @Test fun asiatiche() {
        assertTrue(setting(Setting.THEME) in found("テーマ", entries("values-ja")))
        assertTrue(setting(Setting.THEME) in found("ダーク", entries("values-ja")))
        assertTrue(setting(Setting.THEME) in found("테마", entries("values-ko")))
        assertTrue(setting(Setting.THEME) in found("主题", entries("values-zh-rCN")))
        assertTrue(setting(Setting.TRASH_DAYS) in found("回收站", entries("values-zh-rCN")))
        // anche un pezzo di parola, che in queste lingue non ha spazi
        assertTrue(setting(Setting.LOCK_SCOPE) in found("指纹", entries("values-zh-rCN")))
        // i kana con i segni restano diversi da quelli senza
        assertFalse(SettingsSearch.fold("が").text == SettingsSearch.fold("か").text)
        assertEquals("테마", SettingsSearch.fold("테마").text)
    }

    @Test fun accendeIlTestoTrovato() {
        assertEquals(listOf(0..7), SettingsSearch.marks("Velocità tenendo premuto", SettingsSearch.words("velocita")))
        assertEquals(listOf(0..2, 9..12), SettingsSearch.marks("Mostra i file nascosti", SettingsSearch.words("MOS file")))
        val hit = SettingsSearch.find(italian, "cestino").first { it.entry.target == setting(Setting.TRASH_DAYS) }
        assertEquals("cestino", hit.entry.title.substring(hit.title.single()))
        // i pezzi che si sovrappongono diventano uno
        assertEquals(listOf(0..5), SettingsSearch.marks("ordine", listOf("ord", "dine")))
    }

    /** Ogni voce, in ogni lingua, ha le sue parole e si trova col suo titolo: quello che si vede si trova. */
    @Test fun copertura() {
        val pages = SETTINGS_HOME.flatMap { it.items }
        assertEquals("ogni voce della prima pagina una volta", HomeItem.entries.toSet(), pages.toSet())
        assertEquals(pages.size, pages.toSet().size)
        for (p in SettingsPage.entries) {
            assertTrue("$p senza voci", p.settings.isNotEmpty())
            assertEquals("$p si apre da una voce", 1, HomeItem.entries.count { it.page == p })
        }
        for (folder in listOf("values") + TextFolders.languages.map { it.name }) {
            val all = entries(folder)
            assertEquals(Setting.entries.size + HomeItem.entries.size + DeveloperItem.entries.size, all.size)
            for (e in all) {
                assertTrue("$folder ${e.target}: senza parole da cercare", e.hidden.isNotBlank())
                assertTrue("$folder ${e.target}: «${e.title}» non la trova", e.target in found(e.title, all))
                assertTrue("$folder ${e.target}: «${e.path} ${e.title}» non la trova", e.target in found("${e.path} ${e.title}", all))
            }
        }
    }

    @Test fun sviluppatoreSoloSbloccato() {
        fun titles(on: Boolean) = homeGroups(on).flatMap { it.items }
        assertFalse(HomeItem.DEVELOPER in titles(false))
        assertEquals(titles(false) + HomeItem.DEVELOPER, titles(true))
        val texts = XmlTexts("values-it", Locale.ITALIAN)
        fun target(words: String, on: Boolean) = found(words, SettingsSearch.entries({ texts.string(it, emptyArray()) }, groups = homeGroups(on)))
        assertTrue(target("sviluppatore", false).isEmpty())
        assertEquals(listOf(SettingsTarget.Home(HomeItem.DEVELOPER)) + DeveloperItem.entries.map { SettingsTarget.Developer(it) }, target("sviluppatore", true))
        assertEquals(listOf(SettingsTarget.Developer(DeveloperItem.CODECS)), target("codec del telefono", true))
        assertTrue(target("codec del telefono", false).isEmpty())
        // il registro e le segnalazioni invece li trova chiunque
        assertTrue(SettingsTarget.Home(HomeItem.PROBLEMS) in target("registro errori", false))
        assertTrue(SettingsTarget.Home(HomeItem.PROBLEMS) in target("segnala problema", false))
    }

    /** Le pagine disegnano le voci dalla descrizione: nessuna riga delle impostazioni fuori da lì. */
    @Test fun lePagineSeguonoLaDescrizione() {
        val views = File("src/main/java/net/maxeo/casadoc/ui/settings/SettingsViews.kt").readText()
        val row = views.substringAfter("private fun Reserved.SettingRow(").substringBefore("\n}\n")
        for (s in Setting.entries) assertTrue("$s non si disegna", "Setting.${s.name}" in row)
        val outside = views.replace(row, "")
        assertFalse("righe disegnate fuori dalla descrizione", Regex("""\b(Toggle|Choice)\(""").containsMatchIn(outside))
    }

    @Test fun informativa() {
        for (f in File("store/privacy").listFiles()!!.filter { it.extension == "md" }) {
            val text = PrivacyText.prepare(f.readText())
            assertFalse(f.name, text.startsWith("#"))
            assertFalse(f.name, text.lines().any { it.trimStart().startsWith("|") })
            assertTrue(f.name, text.lines().any { it.startsWith("- **") && " · " in it })
        }
        assertEquals("In vigore\n\n- **A** · B: b · C: c\n\nFine", PrivacyText.prepare("# Titolo\n\nIn vigore\n\n| A | B | C |\n|---|:-:|---|\n| A | b | c |\n\nFine"))
    }
}
