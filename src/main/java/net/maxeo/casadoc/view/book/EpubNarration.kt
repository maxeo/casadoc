package net.maxeo.casadoc.view.book

import java.io.InputStream

/** Un pezzo di testo letto da una voce: [audio] è il nome del file dentro il libro, i tempi sono in secondi di quel file. [end] è null se arriva in fondo. */
class NarratedText(val chapter: Int, val audio: String, val start: Double, val end: Double?, val text: String)

/** L'audio che sta dentro il libro, coi tempi del testo (EPUB 3, «Media Overlays»). Tutto bloccante. */
interface BookNarration {
    /** I pezzi letti, nell'ordine del libro. */
    fun texts(): List<NarratedText>
    fun size(audio: String): Long
    fun open(audio: String): InputStream?
}

/** Un documento SMIL di un epub: coppie di un pezzo di testo e di un pezzo d'audio, una dopo l'altra. */
internal object Smil {
    class Pair(val text: String, val audio: String, val start: Double, val end: Double?)

    fun read(smil: String): List<Pair> {
        val out = ArrayList<Pair>()
        Markup.read(smil, object : Markup.Handler {
            var text: String? = null
            var audio: Tag? = null

            override fun open(tag: Tag) {
                when (tag.name) {
                    "par" -> {
                        text = null
                        audio = null
                    }
                    "text" -> text = tag["src"]
                    "audio" -> audio = tag
                }
            }

            override fun close(name: String, start: Int) {
                if (name != "par") return
                val t = text
                val a = audio
                val source = a?.get("src")
                if (t != null && source != null && out.size < MAX) {
                    val from = seconds(a["clipbegin"]) ?: 0.0
                    out += Pair(t, source, from, seconds(a["clipend"])?.takeIf { it > from })
                }
                text = null
                audio = null
            }
        })
        return out
    }

    /** Un tempo SMIL in secondi: «0:01:02.5», «01:02.5», «62.5s», «62500ms», «1.5min», «2h»; null se non è un tempo. */
    fun seconds(value: String?): Double? {
        val v = value?.trim()?.lowercase()?.removePrefix("npt=")?.ifEmpty { null } ?: return null
        if (':' in v) return v.split(':').takeIf { it.size <= 3 }?.map { number(it) ?: return null }?.fold(0.0) { sum, p -> sum * 60 + p }
        for ((unit, factor) in UNITS) if (v.endsWith(unit)) return number(v.dropLast(unit.length))?.times(factor)
        return number(v)
    }

    private fun number(s: String) = s.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

    // «ms» prima di «s»
    private val UNITS = listOf("ms" to 0.001, "min" to 60.0, "h" to 3600.0, "s" to 1.0)
    private const val MAX = 100_000
}

/** Il testo di ogni elemento con un `id` di una pagina, per ritrovare quello che dice un pezzo d'audio. */
internal object TextById {
    fun read(html: String, wanted: Set<String>): Map<String, String> {
        class Open(val name: String, val id: String?, val from: Int)
        val out = HashMap<String, String>()
        val stack = ArrayList<Open>()
        val all = StringBuilder()
        fun end(o: Open) {
            if (o.id != null) out.putIfAbsent(o.id, all.substring(o.from))
        }
        Markup.read(html, object : Markup.Handler {
            override fun open(tag: Tag) {
                if (tag.empty || tag.name in VOID) return
                stack += Open(tag.name, tag["id"]?.takeIf { it in wanted }, all.length)
            }

            override fun close(name: String, start: Int) {
                // si guarda poco indietro: con dei tag chiusi male non si perde tempo né il resto della pagina
                val at = (stack.lastIndex downTo maxOf(0, stack.size - DEPTH)).firstOrNull { stack[it].name == name } ?: return
                while (stack.size > at) end(stack.removeAt(stack.lastIndex))
            }

            override fun text(s: String) {
                all.append(s)
            }
        })
        while (stack.isNotEmpty()) end(stack.removeAt(stack.lastIndex))
        return out
    }

    private val VOID = setOf("img", "br", "hr", "meta", "link", "input", "col", "source", "wbr", "area", "base", "embed", "track", "param")
    private const val DEPTH = 64
}
