package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.Xml
import org.xml.sax.helpers.DefaultHandler
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/** Il paragrafo o la cella toccati: [text] è quello che si corregge, [problem] perché non si può. */
class Choice(
    val id: String,
    val text: String,
    val problem: UiText? = null,
    /** Il nome della cella; vuoto per un paragrafo. */
    val name: String = "",
    /** Nel testo ci sono pezzi che non si toccano ([RunText.FIXED]). */
    val hasFixed: Boolean = false,
    val canAdd: Boolean = false,
    val canDelete: Boolean = false,
    /** Come si capirebbe quello che si scrive in questa cella. */
    val meaning: ((String) -> UiText)? = null,
)

/**
 * Un docx o un xlsx che si corregge: il file di partenza, che non si tocca, i cambi fatti e le parti come sono adesso. Tutto bloccante, e
 * da un thread per volta.
 */
abstract class OfficeWork(val base: File) : Closeable {
    protected val pack = OfficePackage.open(base)
    protected var parts = HashMap<String, ByteArray>()
        private set
    val steps = ArrayList<Step>()

    /** Quanti di [steps] valgono: gli altri sono quelli annullati, che si possono ripetere. */
    var position = 0
        private set

    // si sta scrivendo qui: le lettere di fila sono un cambio solo, e questo è com'erano le parti prima
    private class Typing(val id: String, val before: HashMap<String, ByteArray>, val step: Step?)

    private var typing: Typing? = null

    /** Il cambio che è in cima; null se non ce ne sono. */
    val top get() = steps.getOrNull(position - 1)

    /** Una cosa da sapere appena si apre; null se non c'è. */
    open val note: UiText? get() = null

    abstract fun choose(id: String): Choice

    /** La cella accanto, a destra o sotto; null dove non c'è. */
    open fun beside(id: String, down: Boolean): String? = null

    /** I cambi perché in [id] ci sia [text]. */
    protected abstract fun splices(id: String, text: String): List<Splice>

    /** Le parti da scrivere nel file, partendo da [parts]. */
    protected open fun finished(changed: Map<String, ByteArray>): Map<String, ByteArray> = changed

    /** Il file [file] come pagina del visore, dove si tocca che cosa correggere. */
    abstract fun page(file: File): PageSource

    /** Il nome della voce [name] com'è scritto nello zip. */
    protected fun entry(name: String) = pack.names.firstOrNull { it == name } ?: pack.names.firstOrNull { it.equals(name, true) } ?: throw NotEditable(UiText(R.string.officeedit_unusual))

    protected fun part(name: String): ByteArray = parts.getOrPut(name) { read(name) }

    protected fun read(name: String): ByteArray {
        if (pack.size(name) > MAX_PART) throw NotEditable(UiText(R.string.officeedit_too_large))
        return pack.bytes(name) ?: throw NotEditable(UiText(R.string.officeedit_unusual))
    }

    /** Scrive [text] in [id]. */
    fun type(id: String, text: String) {
        val now = parts
        val last = typing?.takeIf { it.id == id }
        val before = last?.before ?: HashMap(parts)
        parts = HashMap(before)
        val splices = try {
            splices(id, text)
        } catch (e: Throwable) {
            parts = now
            throw e
        }
        if (last?.step != null) steps.removeAt(--position)
        if (splices.isNotEmpty()) push(Step(id, false, splices))
        typing = Typing(id, before, if (splices.isEmpty()) null else top)
    }

    /** Toglie quello che si è scritto da quando si è scelto questo posto. */
    fun untype() {
        val t = typing ?: return
        parts = t.before
        if (t.step != null) steps.removeAt(--position)
        typing = null
    }

    protected fun push(step: Step) {
        steps.subList(position, steps.size).clear()
        for (s in step.splices) part(s.part)
        step.apply(parts)
        steps += step
        position++
        typing = null
    }

    /** Quello che si scrive da qui in poi è un altro cambio. */
    fun settle() {
        typing = null
    }

    /** Annulla o ripete un cambio, e lo dà. */
    fun move(back: Boolean): Step? {
        val step = steps.getOrNull(if (back) position - 1 else position) ?: return null
        for (s in step.splices) part(s.part)
        step.apply(parts, back)
        position += if (back) -1 else 1
        typing = null
        return step
    }

    /** Rimette i cambi di una bozza, di cui valgono i primi [count]. */
    fun restore(all: List<Step>, count: Int) {
        for (s in all.take(count)) push(s)
        steps += all.drop(count)
    }

    /** Scrive in [target] il file con i cambi fatti; quello da tenere, non solo da guardare, si controlla con [checked]. */
    fun build(target: File, checked: Boolean) {
        val touched = steps.take(position).flatMap { s -> s.splices.map { it.part } }.toSet()
        val changed = finished(touched.associateWith(::part))
        FileOutputStream(target).buffered(256 * 1024).use { ZipPatch(base).write(changed, it) }
        if (!checked) return
        verify(target, changed)
        // e deve aprirsi come quello di prima
        page(target).use { if (it is SheetSource) it.select(0) else it.html(0) }
    }

    /** Controlla che [target] si legga e che, a parte [changed], sia identico a quello di partenza. */
    private fun verify(target: File, changed: Map<String, ByteArray>) {
        fun wrong(): Nothing = throw NotEditable(UiText(R.string.officeedit_check_failed))
        try {
            OfficePackage.open(target).use { new ->
                if (new.names != pack.names) wrong()
                val (a, b) = ByteArray(64 * 1024) to ByteArray(64 * 1024)
                for (name in pack.names) {
                    val wanted = changed[name]
                    if (wanted != null) {
                        if (!new.bytes(name)!!.contentEquals(wanted)) wrong()
                        Xml.read(wanted.inputStream(), DefaultHandler())
                    } else pack.open(name)!!.use { x -> new.open(name)!!.use { y ->
                        while (true) {
                            val n = fill(x, a)
                            if (n != fill(y, b)) wrong()
                            for (i in 0 until n) if (a[i] != b[i]) wrong()
                            if (n == 0) break
                        }
                    } }
                }
            }
        } catch (e: UnreadableException) {
            wrong()
        } catch (e: java.io.IOException) {
            wrong()
        }
    }

    private fun fill(input: InputStream, buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size) n += input.read(buffer, n, buffer.size - n).also { if (it < 0) return n }
        return n
    }

    override fun close() = pack.close()

    companion object {
        const val MAX_FILE = 40L shl 20
        private const val MAX_PART = 48L shl 20
        private val EDITABLE = setOf("docx", "xlsx")
        private val MACROS = setOf("docm", "xlsm")

        /** Se per [name] c'è «Modifica»: anche dove poi si dice perché non si può. */
        fun offers(name: String) = FileTypes.extensionOf(name).let { it in EDITABLE || it in MACROS }

        /** Apre [file], che si chiama [name], in modifica; [NotEditable] se non si può. */
        fun open(file: File, name: String): OfficeWork {
            if (FileTypes.extensionOf(name) in MACROS) throw NotEditable(UiText(R.string.officeedit_macros))
            if (file.length() > MAX_FILE) throw NotEditable(UiText(R.string.officeedit_too_large))
            val word = OfficePackage.open(file).use { pack ->
                val main = pack.related("", "officeDocument") ?: throw NotEditable(UiText(R.string.officeedit_unusual))
                if (pack.names.any { it.startsWith("_xmlsignatures/", true) }) throw NotEditable(UiText(R.string.officeedit_signed))
                if ("macroEnabled" in pack.contentType(main) || pack.names.any { it.endsWith("vbaProject.bin", true) }) throw NotEditable(UiText(R.string.officeedit_macros))
                pack.xml(main)?.name == "document"
            }
            ZipPatch(file)
            return if (word) WordWork(file) else ExcelWork(file)
        }
    }
}
