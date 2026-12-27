package net.maxeo.casadoc.ui.settings

import net.maxeo.casadoc.ui.developer.DeveloperItem
import java.text.Normalizer
import java.util.Locale

/** Che cosa apre un risultato: una voce della prima pagina o un'impostazione dentro la sua pagina. */
sealed interface SettingsTarget {
    data class Home(val item: HomeItem) : SettingsTarget
    data class Of(val setting: Setting) : SettingsTarget
    data class Developer(val item: DeveloperItem) : SettingsTarget
}

/** Una voce da cercare, coi testi già nella lingua dell'app: [path] e [title] si mostrano, [hidden] (scelte e sinonimi) solo si cerca. */
class SettingsEntry(val target: SettingsTarget, val path: String, val title: String, val detail: String?, val hidden: String)

/** Un risultato, con i pezzi da accendere in [path], [title] e [detail]. */
class SettingsHit(val entry: SettingsEntry, val path: List<IntRange>, val title: List<IntRange>, val detail: List<IntRange>)

object SettingsSearch {
    /**
     * Tutte le voci, nell'ordine della prima pagina: dopo ogni pagina le sue impostazioni. [text] dà un testo delle risorse, [extra] le scelte
     * che non ne hanno uno (numeri, nomi delle lingue), [shown] dice quali impostazioni si vedono adesso, [groups] quali riquadri.
     */
    fun entries(text: (Int) -> String, extra: (Setting) -> List<String> = { emptyList() }, shown: (Setting) -> Boolean = { true },
        groups: List<HomeGroup> = SETTINGS_HOME): List<SettingsEntry> =
        groups.flatMap { group ->
            group.items.flatMap { item ->
                val home = SettingsEntry(SettingsTarget.Home(item), text(group.title), text(item.title), item.detail?.let(text), text(item.keys))
                listOf(home) + item.page?.settings.orEmpty().filter(shown).map { s ->
                    SettingsEntry(SettingsTarget.Of(s), text(s.page.title), text(s.title), s.detail?.let(text),
                        (s.options.map(text) + extra(s) + text(s.keys)).joinToString(" "))
                } + (if (item == HomeItem.DEVELOPER) DeveloperItem.entries else emptyList()).map {
                    SettingsEntry(SettingsTarget.Developer(it), text(item.title), text(it.title), text(it.detail), text(it.group.title))
                }
            }
        }

    /** Le voci che contengono tutte le parole cercate, senza badare a maiuscole e accenti. */
    fun find(entries: List<SettingsEntry>, query: String): List<SettingsHit> {
        val words = words(query)
        if (words.isEmpty()) return emptyList()
        return entries.filter { e ->
            val all = fold(listOfNotNull(e.path, e.title, e.detail, e.hidden).joinToString("\n")).text
            words.all { it in all }
        }.map { SettingsHit(it, marks(it.path, words), marks(it.title, words), it.detail?.let { d -> marks(d, words) }.orEmpty()) }
    }

    fun words(query: String): List<String> = fold(query).text.split(' ', '\t', '\n', '\u3000').filter { it.isNotEmpty() }.distinct()

    /** Dove compaiono le parole in [text], negli indici del testo com'è scritto; i pezzi che si toccano diventano uno. */
    fun marks(text: String, words: List<String>): List<IntRange> {
        val f = fold(text)
        val found = ArrayList<IntRange>()
        for (w in words) {
            var at = f.text.indexOf(w)
            while (at >= 0) {
                found += f.origin[at] until f.origin[at + w.length]
                at = f.text.indexOf(w, at + w.length)
            }
        }
        val out = ArrayList<IntRange>()
        for (r in found.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && r.first <= last.last + 1) out[out.size - 1] = last.first..maxOf(last.last, r.last) else out += r
        }
        return out
    }

    /** Il testo da confrontare: [origin] dice per ogni carattere da dove viene in quello scritto (più uno in fondo, la lunghezza). */
    class Folded(val text: String, val origin: IntArray)

    /**
     * Minuscole, senza accenti né apostrofi curvi, lettere larghe come quelle normali. Solo i segni sopra le lettere latine, greche e
     * cirilliche si tolgono: coreano e kana restano interi, così «が» non diventa «か».
     */
    fun fold(s: String): Folded {
        val out = StringBuilder(s.length)
        val origin = ArrayList<Int>(s.length + 1)
        var i = 0
        while (i < s.length) {
            var cp = s.codePointAt(i)
            if (cp in 0xFF01..0xFF5E) cp -= 0xFEE0
            val piece = String(Character.toChars(cp)).lowercase(Locale.ROOT)
            val split = Normalizer.normalize(piece, Normalizer.Form.NFD)
            val bare = split.filterNot { it in '\u0300'..'\u036f' }
            val kept = (if (bare.length != split.length) bare else piece).replace('’', '\'').replace('‘', '\'')
            for (c in kept) {
                out.append(c)
                origin += i
            }
            i += Character.charCount(s.codePointAt(i))
        }
        origin += s.length
        return Folded(out.toString(), origin.toIntArray())
    }
}
