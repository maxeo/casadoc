package net.maxeo.casadoc.ui.guides

import net.maxeo.casadoc.l10n.TextFolders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Le guide animate: l'elenco dell'app e quello di assets/guides dicono le stesse cose, ogni testo nominato esiste, e (con Node) i dati
 * sono aggiornati e tutte le guide arrivano in fondo in tutte le lingue (tools/guides/check.mjs).
 */
class GuidesAssetsTest {
    private val assets = File("src/main/assets/guides")
    private val scripts = listOf("screens", "guides").flatMap { File(assets, it).listFiles().orEmpty().filter { f -> f.extension == "js" } } + File(assets, "engine.js")
    private val english = TextFolders.read(File(TextFolders.res, "values")).map { it.name }.toSet()

    private fun assertNone(problems: List<String>) = assertTrue(problems.joinToString("\n", "${problems.size} problemi:\n"), problems.isEmpty())

    @Test fun sameGuidesInAppAndPages() {
        val pages = scripts.flatMap { f -> GUIDE.findAll(f.readText()).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) } }
        assertEquals(pages.map { it.first }, pages.map { it.first }.distinct())
        val app = Guides.all.map { Triple(it.id, it.topic.key, it.icon.name) }
        assertEquals("l'elenco di ui/guides/Guides.kt e le guide di assets/guides", pages.sortedBy { it.first }, app.sortedBy { it.first })
        // nell'elenco dell'app un argomento dopo l'altro, come nelle pagine
        assertEquals(GuideTopic.entries.map { it.key }, listOf("files", "documents", "scan", "pdf", "media", "listen", "data"))
    }

    @Test fun everyNamedTextExists() = assertNone(scripts.flatMap { f ->
        val code = f.readText()
        val named = NAMES.findAll(code).flatMap { QUOTED.findAll(it.groupValues[1]).map { q -> q.groupValues[1] } } + WORD.findAll(code).map { it.groupValues[1] }
        named.filter { it !in english }.map { "${f.name}: manca il testo $it" }.toList()
    } + Guides.all.flatMap { g -> listOf("guide_${g.id}", "guide_${g.id}_detail", "guide_${g.id}_1", "guide_${g.id}_end").filter { it !in english }.map { "manca $it" } })

    @Test fun dataIsUpToDate() {
        assumeTrue(hasNode)
        val (code, out) = node("tools/guides/build.mjs", "--check")
        assertEquals(out, 0, code)
    }

    @Test fun everyGuideRunsToTheEnd() {
        assumeTrue(hasNode)
        val (code, out) = node("tools/guides/check.mjs")
        assertEquals(out, 0, code)
    }

    private fun node(vararg args: String): Pair<Int, String> {
        val p = ProcessBuilder("node", *args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(2, TimeUnit.MINUTES)
        return p.exitValue() to out
    }

    private val hasNode by lazy { runCatching { node("--version").first == 0 }.getOrDefault(false) }

    private companion object {
        val GUIDE = Regex("""guide\('(\w+)', \{ topic: '(\w+)', screen: '[\w-]+', icon: '(\w+)'""")
        val NAMES = Regex("""names: \[([^\]]*)\]""")
        val QUOTED = Regex("""'(\w+)'""")
        // k.w('…') e k.n('…'): i testi scritti per esteso
        val WORD = Regex("""\bk\.[wn]\('(\w+)'""")
    }
}
