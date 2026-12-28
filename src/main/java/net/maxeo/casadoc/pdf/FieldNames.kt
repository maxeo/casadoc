package net.maxeo.casadoc.pdf

import net.maxeo.casadoc.format.isWide

/** Il testo di una pagina di un modulo; [aspect] è quanto è larga rispetto all'altezza. */
class FormPage(val text: PageText, val aspect: Float)

/** I nomi da mostrare: dei campi, per nome interno, e delle singole caselle di quelli che ne hanno più di una. Manca quello che non è sicuro. */
class FormNames(val fields: Map<String, String>, val options: Map<FormBox, String>)

/**
 * Come si chiama un campo per chi legge il foglio: la scritta accanto. I moduli la mettono a sinistra o sopra, qualcuno sotto; di una casella
 * sta quasi sempre a destra. Se potrebbe essere di un altro campo non si indovina: un nome sbagliato è peggio di nessuno.
 */
object FieldNames {
    /** Una scritta tutta di seguito, su una riga sola. */
    private class Run(val text: String, val area: Area) {
        val height get() = area.bottom - area.top
        val middle get() = (area.top + area.bottom) / 2
    }

    private const val LONGEST = 60
    private const val LONGEST_OPTION = 120

    fun of(steps: List<FormStep>, pages: Map<Int, FormPage>): FormNames {
        val boxes = steps.flatMap { it.boxes }.groupBy { it.page }
        val runs = pages.mapValues { (page, p) -> runsOf(p, boxes[page].orEmpty()) }
        fun near(box: FormBox): String? {
            val p = pages[box.page] ?: return null
            return Around(box, boxes.getValue(box.page), runs.getValue(box.page), p.aspect).name()
        }
        val fields = HashMap<String, String>()
        val options = HashMap<FormBox, String>()
        for (s in steps) {
            // accanto a una di tante caselle c'è scritta la scelta, non la domanda
            if (s.isChoice) for (b in s.boxes) near(b)?.let { options[b] = it }
            (if (s.isChoice) s.field.hint else near(s.box) ?: s.field.hint)?.let { fields[s.field.name] = it }
        }
        return FormNames(fields, options)
    }

    /** Il nome che il modulo dà a un campo per chi lo compila ([tip]), se non è quello interno ripetuto. */
    fun hint(tip: String?, internal: Collection<String>): String? {
        val t = tidy(tip.orEmpty()) ?: return null
        // «Text1», «nome_cognome», «firstName», «topmostSubform[0]»: parole di chi ha fatto il modulo
        val raw = t.none { it.isWhitespace() } && (t.any { it == '_' || it == '[' || it == '.' || it.isDigit() } || t.zipWithNext().any { (a, b) -> a.isLowerCase() && b.isUpperCase() })
        return t.takeIf { !raw && internal.none { i -> i.equals(t, ignoreCase = true) } && t.length <= LONGEST_OPTION }
    }

    private val DATES = setOf("data", "date", "datum", "fecha")
    private val BIRTHS = listOf("nascita", "nato", "nata", "birth", "born", "dob", "geburt", "nacimiento", "naissance", "nascimento", "生年", "出生", "생년")

    /** Se in un campo che si chiama così ci va una data, e può essere quella di oggi: non quella di nascita. */
    fun isDate(name: String): Boolean {
        if (isBirth(name)) return false
        if (listOf("日付", "日期", "年月日", "날짜", "일자").any { it in name }) return true
        return name.replace(Regex("(\\p{Ll})(\\p{Lu})"), "$1 $2").lowercase().split(Regex("[^\\p{L}]+")).any { it in DATES || it.endsWith("datum") }
    }

    fun isBirth(name: String) = name.lowercase().let { n -> BIRTHS.any { it in n } }

    // ---------------------------------------------------------------- le scritte della pagina

    private fun runsOf(page: FormPage, boxes: List<FormBox>): List<Run> {
        val b = page.text.boxes
        val text = page.text.text
        val out = ArrayList<Run>()
        val letters = StringBuilder()
        var area: Area? = null
        fun close() {
            val a = area
            if (a != null) tidy(letters.toString())?.let { out += Run(it, a) }
            letters.clear()
            area = null
        }
        for ((i, c) in text.withIndex()) {
            if (c == '\n') close()
            val here = Area(b[i * 4], b[i * 4 + 1], b[i * 4 + 2], b[i * 4 + 3])
            if (here.right <= here.left || here.bottom <= here.top) {
                if (area != null && c.isWhitespace()) letters.append(' ')
                continue
            }
            // le righe da riempire a penna: «Nome ________»
            if (c == '_' || c == '…' || c == '.' && (text.getOrNull(i + 1) == '.' || text.getOrNull(i - 1) == '.')) {
                close()
                continue
            }
            val last = area
            if (last != null) {
                val tall = last.bottom - last.top
                val gap = (here.left - last.right) * page.aspect
                val apart = gap > tall || gap < -tall || minOf(here.bottom, last.bottom) - maxOf(here.top, last.top) < tall * 0.3f
                if (apart || boxes.any { it.area.left >= last.right - 0.002f && it.area.right <= here.left + 0.002f && it.area.top < last.bottom && it.area.bottom > last.top }) close()
            }
            letters.append(c)
            area = area?.let { Area(minOf(it.left, here.left), minOf(it.top, here.top), maxOf(it.right, here.right), maxOf(it.bottom, here.bottom)) } ?: here
        }
        close()
        return out
    }

    private fun tidy(text: String): String? {
        val t = text.replace(Regex("\\s+"), " ").replace(Regex("\\(\\s*\\*+\\s*\\)"), "").trim { it.isWhitespace() || it in ":：*_.…" }
        return t.takeIf { it.count(Char::isLetter) >= if (it.any(Char::isWide)) 1 else 2 }
    }

    // ---------------------------------------------------------------- quella giusta

    /** Le distanze sono in altezze di pagina, anche quelle di lato. */
    private class Around(private val box: FormBox, all: List<FormBox>, private val runs: List<Run>, private val aspect: Float) {
        private val a = box.area
        private val others = all.filter { it !== box }.map { it.area }

        private fun beside(area: Area, r: Run) = minOf(area.bottom, r.area.bottom) - maxOf(area.top, r.area.top) > r.height * 0.5f
        private fun over(area: Area, r: Run) = minOf(area.right, r.area.right) > maxOf(area.left, r.area.left)

        // se fra [from] e [to], sulla riga di [r], c'è un altro campo o un'altra scritta
        private fun blocked(from: Float, to: Float, r: Run) = others.any { it.left < to && it.right > from && beside(it, r) } ||
            runs.any { it !== r && it.area.left < to - 0.001f && it.area.right > from + 0.001f && beside(it.area, r) }

        // fin dove si arriva con lo sguardo: la scritta può essere piccola accanto a un riquadro alto
        private fun left(most: Float): Pair<Run, Float>? = runs.filter { beside(a, it) && it.area.right <= a.left + 0.004f && !blocked(it.area.right, a.left, it) }
            .map { it to (a.left - it.area.right).coerceAtLeast(0f) * aspect }.filter { (r, gap) -> gap <= r.height * most }.minByOrNull { it.second }
            // «Peso [  ] kg [  ]»: l'unità è del campo che la precede
            ?.takeIf { (r, gap) -> others.none { beside(it, r) && it.right <= r.area.left + 0.004f && (r.area.left - it.right) * aspect < gap * 1.3f } }

        private fun right(most: Float): Pair<Run, Float>? = runs.filter { beside(a, it) && it.area.left >= a.right - 0.004f && !blocked(a.right, it.area.left, it) }
            .map { it to (it.area.left - a.right).coerceAtLeast(0f) * aspect }.filter { (r, gap) -> gap <= r.height * most }.minByOrNull { it.second }

        private fun above(): Pair<Run, Float>? {
            val (r, gap) = runs.filter { over(a, it) && it.area.bottom <= a.top + it.height * 0.4f && it.area.left >= a.left - it.height * 2 / aspect }
                .map { it to (a.top - it.area.bottom).coerceAtLeast(0f) }.filter { (r, gap) -> gap <= r.height * 1.2f }.minByOrNull { it.second } ?: return null
            if (others.any { over(it, r) && it.top < a.top && it.bottom > r.area.bottom }) return null
            // sotto un altro campo, e vicina a lui altrettanto: chissà di chi è
            if (others.any { over(it, r) && it.bottom <= r.area.top + r.height * 0.4f && (r.area.top - it.bottom).coerceAtLeast(0f) < gap * 1.3f }) return null
            return r to gap
        }

        private fun below(): Run? {
            val (r, gap) = runs.filter { over(a, it) && it.area.top >= a.bottom - it.height * 0.4f && it.area.left >= a.left - it.height * 2 / aspect }
                .map { it to (it.area.top - a.bottom).coerceAtLeast(0f) }.filter { (r, gap) -> gap <= r.height * 0.8f }.minByOrNull { it.second } ?: return null
            return r.takeIf { others.none { over(it, r) && it.top >= r.area.bottom - r.height * 0.4f && (it.top - r.area.bottom).coerceAtLeast(0f) < maxOf(gap * 1.5f, r.height * 1.2f) } }
        }

        // la riga attaccata sopra (o sotto) a [r], della stessa scritta
        private fun next(r: Run, up: Boolean) = runs.firstOrNull { o ->
            val gap = if (up) r.area.top - o.area.bottom else o.area.top - r.area.bottom
            o !== r && gap > -r.height * 0.6f && gap < r.height * 0.5f && kotlin.math.abs(o.height - r.height) < r.height * 0.15f && kotlin.math.abs(o.area.left - r.area.left) * aspect < r.height * 0.5f &&
                (if (up) o.middle < r.middle else o.middle > r.middle)
        }

        private fun short(text: String, longest: Int) = text.takeIf { it.length <= longest }

        fun name(): String? {
            if (box.field.kind == FieldKind.CHECK || box.field.kind == FieldKind.RADIO) {
                val right = right(3f)
                val left = left(3f)
                val r = when {
                    left == null -> right
                    right == null -> left
                    right.second * 1.3f < left.second -> right
                    left.second * 1.3f < right.second -> left
                    else -> null
                }?.first ?: return null
                // una scelta lunga continua sotto, se non è già la riga di un'altra casella
                val more = if (r === right?.first) generateSequence(r) { next(it, false) }.drop(1).takeWhile { o -> others.none { beside(it, o) } }.take(3).toList() else emptyList()
                return short((listOf(r) + more).joinToString(" ") { it.text }, LONGEST_OPTION)
            }
            val left = left(5f)
            val above = above()
            if (left != null && (above == null || left.second <= left.first.height * 1.5f || above.second > above.first.height * 0.6f)) {
                val r = left.first
                // «Data e luogo | di nascita», andata a capo
                val start = if (r.text[0].isLowerCase()) next(r, true)?.takeIf { o -> others.none { beside(it, o) } } else null
                return short(listOfNotNull(start, r).joinToString(" ") { it.text }, LONGEST)
            }
            if (above != null) {
                val lines = generateSequence(above.first) { next(it, true) }.takeWhile { o -> others.none { beside(it, o) } }.take(3).toList()
                // tre righe attaccate sono un testo da leggere, non un nome
                return if (lines.size > 2) null else short(lines.reversed().joinToString(" ") { it.text }, LONGEST)
            }
            return below()?.let { short(it.text, LONGEST) }
        }
    }
}
