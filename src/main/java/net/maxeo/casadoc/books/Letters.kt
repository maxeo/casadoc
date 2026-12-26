package net.maxeo.casadoc.books

import net.maxeo.casadoc.view.book.Markup
import net.maxeo.casadoc.view.book.Tag

/**
 * Il testo di un capitolo come lo conta la pagina (letters.js): uno dopo l'altro i caratteri che non sono spazi. Un punto del capitolo è
 * l'indice di uno di questi; così lettura, voce del telefono e audiolibro parlano dello stesso punto. Gli spazi sono gli stessi di
 * `SPACES` in letters.js: se ne cambia uno, va cambiato anche là.
 */
class Letters private constructor(
    /** I caratteri, in minuscolo: servono solo a confrontare. */
    val text: String,
) {
    val count get() = text.length

    companion object {
        private const val SPACES = " \t\n\r\u000c\u00a0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u200b\u2028\u2029\u202f\u205f\u3000\ufeff"

        fun isSpace(c: Char) = SPACES.indexOf(c) >= 0

        /** Quelli dell'HTML di un capitolo, esattamente quello che riceve la pagina. */
        fun of(html: String): Letters {
            val out = StringBuilder(html.length / 2)
            Markup.read(html, object : Markup.Handler {
                override fun open(tag: Tag) {}
                override fun text(s: String) {
                    for (c in s) if (!isSpace(c)) out.append(c.lowercaseChar())
                }
            })
            return Letters(out.toString())
        }

        /** Quelli di un testo qualunque: la pagina di un PDF, o una parte di pagina come la dà read.js. */
        fun plain(text: String) = Letters(buildString { for (c in text) if (!isSpace(c)) append(c.lowercaseChar()) })
    }
}

/** Un pezzo di testo cercato nel capitolo: per ogni suo carattere l'indice fra le [Letters], o -1 se non si è trovato. */
class Aligned(private val at: IntArray) {
    /** Quanti caratteri (non spazi) si sono ritrovati. */
    val found = at.count { it >= 0 }
    val first get() = at.firstOrNull { it >= 0 } ?: -1
    val last get() = at.lastOrNull { it >= 0 } ?: -1

    /** L'indice del carattere [offset]; -1 se non si è trovato. */
    operator fun get(offset: Int) = at.getOrElse(offset) { -1 }

    /** Le lettere dei caratteri da [from] a [to] escluso; null se nessuno si è trovato. */
    fun range(from: Int, to: Int): IntRange? {
        var a = -1
        var b = -1
        for (i in from.coerceAtLeast(0) until to.coerceAtMost(at.size)) if (at[i] >= 0) {
            if (a < 0) a = at[i]
            b = at[i]
        }
        return if (a < 0) null else a..b
    }

    /** Il primo carattere che sta in [letter] o dopo; null se il pezzo finisce prima. */
    fun offsetOf(letter: Int): Int? {
        for (i in at.indices) if (at[i] >= letter) return i
        return null
    }
}

/**
 * Ritrova dei pezzi di testo (i paragrafi detti dalla voce, le righe dei tempi di un audiolibro) fra le lettere di un capitolo, in
 * ordine. Non pretende che coincidano: salta i richiami delle note, i numeri degli elenchi e le parole che cambiano; quello che non si
 * riconosce resta senza posto.
 */
class Aligner(private val letters: Letters) {
    private val stream = letters.text

    /** Fin dove si è arrivati: il pezzo dopo si cerca da qui. */
    var cursor = 0
        private set

    // quante lettere avevano i pezzi non trovati da [cursor]: quello dopo sta più avanti di altrettanto
    private var lost = 0

    /** Cerca i pezzi uno dopo l'altro: quello che non si trova si salta, e non fa perdere quelli che seguono. */
    fun findAll(texts: List<String>): List<Aligned> {
        val plain = texts.map { Letters.plain(it).text }
        return texts.mapIndexed { i, text ->
            // un pezzo corto («12», «sì») si trova dappertutto: deve stare prima del pezzo lungo che lo segue
            val before = if (plain[i].length >= ANCHOR) null else (i + 1..minOf(i + NEXT, plain.lastIndex)).firstOrNull { plain[it].length >= ANCHOR }
                ?.let { next -> anchor(plain[next], stream.length, plain.subList(i, next).sumOf { it.length })?.second }
            find(text, before ?: stream.length)
        }
    }

    /** Cerca [text] da [cursor] in avanti, prima di [before]; se lo trova si sposta dopo. */
    fun find(text: String, before: Int = stream.length): Aligned {
        val own = IntArray(text.length) { -1 }
        val wanted = StringBuilder()
        val offsets = ArrayList<Int>()
        for ((i, c) in text.withIndex()) if (!Letters.isSpace(c)) {
            wanted.append(c.lowercaseChar())
            offsets += i
        }
        if (wanted.isEmpty()) return Aligned(own)
        val (skip, start) = anchor(wanted, before) ?: return Aligned(own).also { lost += wanted.length }
        // l'inizio saltato si ritrova a ritroso, se c'è
        var back = start
        for (k in skip - 1 downTo 0) {
            val at = (back - 1 downTo maxOf(cursor, back - 1 - LOOK / 2)).firstOrNull { stream[it] == wanted[k] } ?: break
            own[offsets[k]] = at
            back = at
        }
        var i = skip
        var j = start
        var end = start
        while (i < wanted.length && j < stream.length) {
            if (wanted[i] == stream[j]) {
                own[offsets[i]] = j
                end = j + 1
                i++
                j++
                continue
            }
            // il punto e virgola fra le celle di una tabella lo mette la voce
            if (wanted[i] == ';') {
                i++
                continue
            }
            // nel capitolo c'è qualcosa in più (il numero di una nota), o nel pezzo (il numero di una voce d'elenco)
            val extra = (1..LOOK).firstOrNull { k -> j + k < stream.length && same(wanted, i, j + k) }
            val missing = (1..LOOK).firstOrNull { k -> i + k < wanted.length && same(wanted, i + k, j) }
            when {
                extra != null && (missing == null || extra <= missing) -> j += extra
                missing != null -> i += missing
                else -> {
                    i++
                    j++
                }
            }
        }
        val aligned = Aligned(own)
        // un pezzo riconosciuto per poco non è quello
        if (aligned.found * 10 < wanted.length * 6) return Aligned(IntArray(text.length) { -1 }).also { lost += wanted.length }
        cursor = end
        lost = 0
        return aligned
    }

    private fun same(wanted: CharSequence, i: Int, j: Int): Boolean {
        val n = minOf(3, wanted.length - i, stream.length - j)
        if (n <= 0) return false
        for (k in 0 until n) if (wanted[i + k] != stream[j + k]) return false
        return true
    }

    // da dove comincia: un pezzo all'inizio, poco più avanti nel pezzo se l'inizio non c'è (un «1.» davanti). [between] lettere vengono prima
    private fun anchor(wanted: CharSequence, before: Int, between: Int = 0): Pair<Int, Int>? {
        // un pezzo corto si trova dappertutto: lo si cerca solo lì vicino
        val limit = minOf(before.toLong(), cursor + wanted.length * 3L + minOf(WINDOW, 100 + wanted.length * 20) + (lost + between) * 2L).toInt()
        for (skip in SKIPS) {
            val size = minOf(ANCHOR, wanted.length - skip)
            if (size < minOf(4, wanted.length)) break
            for (at in cursor until minOf(limit, stream.length - size + 1)) if (same(wanted, skip, at, size)) return skip to at
        }
        return null
    }

    private fun same(wanted: CharSequence, from: Int, at: Int, size: Int): Boolean {
        for (k in 0 until size) if (wanted[from + k] != stream[at + k]) return false
        return true
    }

    private companion object {
        const val ANCHOR = 12
        const val LOOK = 6
        const val WINDOW = 1500

        /** Quanti pezzi più avanti si guarda per trovarne uno lungo. */
        const val NEXT = 12
        val SKIPS = intArrayOf(0, 1, 2, 3, 4, 6, 8)
    }
}
