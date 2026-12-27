package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream

/** I libri Kindle dicono «vai al byte N»: qui quei punti si trovano e diventano segnaposti dell'HTML. */
internal object MobiPositions {
    /** L'indice dei capitoli; null se manca o è rovinato, che non impedisce di leggere il libro. */
    fun contents(db: PalmDatabase, header: MobiHeader): MobiIndex? = if (header.contents < 1) null else try {
        MobiIndex(db, header.base + header.contents, header.charset)
    } catch (e: UnreadableException) {
        null
    }

    fun find(b: ByteArray, what: String): List<Int> {
        val out = ArrayList<Int>()
        val first = what[0].code.toByte()
        for (i in 0..b.size - what.length) if (b[i] == first && b.startsWith(what, i)) out += i
        return out
    }

    /** I numeri scritti dopo ogni [what], anche fra virgolette. */
    fun numbers(b: ByteArray, what: String, base: Int): List<Int> = find(b, what).mapNotNull { at ->
        var i = at + what.length
        while (b.u8(i) == '"'.code || b.u8(i) == ' '.code) i++
        var n = 0L
        val from = i
        while (i - from < 12) n = n * base + (Character.digit(b.u8(i).toChar(), base).takeIf { it >= 0 } ?: break).also { i++ }
        if (i == from || n > Int.MAX_VALUE) null else n.toInt()
    }

    /** [at], o l'inizio dell'elemento o del carattere in mezzo a cui cade. */
    fun outsideTag(b: ByteArray, at: Int): Int {
        for (i in at - 1 downTo maxOf(0, at - 2000)) {
            if (b[i] == '>'.code.toByte()) break
            if (b[i] == '<'.code.toByte()) return i
        }
        var i = at
        while (i > 0 && i < b.size && b.u8(i) and 0xC0 == 0x80) i--
        return i
    }

    /** I byte da [from] a [to] con un `<a id="pN">` in ognuna delle [positions] (in ordine) che ci cadono dentro. */
    fun marked(b: ByteArray, from: Int, to: Int, positions: IntArray): ByteArray {
        val out = ByteArrayOutputStream(to - from + 256)
        var at = from
        var i = positions.binarySearch(from).let { if (it >= 0) it else -it - 1 }
        while (i < positions.size && positions[i] < to) {
            val p = outsideTag(b, positions[i])
            if (p > at) {
                out.write(b, at, p - at)
                at = p
            }
            out.write("<a id=\"p${positions[i]}\"></a>".toByteArray())
            i++
        }
        out.write(b, at, to - at)
        return out.toByteArray()
    }

    /** Se in [b] c'è qualcosa da vedere da un certo punto in poi; allungando non rilegge quello che ha già guardato. */
    class Content(private val b: ByteArray, private var at: Int) {
        private var inTag = false
        private var found = false

        fun until(to: Int): Boolean {
            while (!found && at < to) {
                when (val c = b.u8(at)) {
                    '<'.code -> if (b.startsWith("<img", at)) found = true else inTag = true
                    '>'.code -> inTag = false
                    else -> if (!inTag && c > 0x20) found = true
                }
                at++
            }
            return found
        }
    }
}
