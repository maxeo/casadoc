package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.maxeo.casadoc.edit.CsvTable
import net.maxeo.casadoc.edit.Draft
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.LineEndings
import net.maxeo.casadoc.edit.LiveText
import net.maxeo.casadoc.edit.TextEncoding
import net.maxeo.casadoc.edit.TextFiles

/** Un file aperto in modifica: il testo, o la tabella, e che cosa ne è cambiato. Vive col modello, non con la schermata. */
class FileEditSession(
    target: EditTarget, val name: String, private val type: String, encoding: TextEncoding, digest: String,
    /** Quello che c'è nel file; null se non si sa più. */
    private var original: String?,
    /** Il testo da cui si parte, con i suoi a capo. */
    private var base: String,
    table: CsvTable?, private val markdownCode: Boolean, private val scope: CoroutineScope, private val keep: () -> Unit,
) {
    /** Dove sta il file; salvando su un collegamento cambia la versione che si ha davanti. */
    var target = target
        private set
    var encoding = encoding
        private set
    var digest = digest
        private set

    /** Il testo che si scrive, o null se si modifica la tabella. */
    var live by mutableStateOf(if (table == null) liveOf(base) else null)
        private set

    /** La tabella, o null se il file non lo è. Mentre la si guarda come testo resta quella di prima. */
    var table by mutableStateOf(table)
        private set

    var dirty by mutableStateOf(base != original)
        private set
    var saving by mutableStateOf(false)

    /** Il file è cambiato mentre lo si modificava; [close] se si stava uscendo. */
    class Clash(val close: Boolean)

    var clash by mutableStateOf<Clash?>(null)

    private var pending: Job? = null

    private fun liveOf(raw: String): LiveText {
        val text = LineEndings.plain(raw)
        return LiveText(text, name, TextFiles.isMarkdown(name), LiveText.modeOf(name, text.length, markdownCode), onChange = ::touched)
    }

    private fun touched() {
        dirty = true
        pending?.cancel()
        pending = scope.launch {
            delay(500)
            settle()
            keep()
        }
    }

    private fun settle() {
        pending?.cancel()
        dirty = raw() != original
    }

    /** Raccoglie subito quello che si è scritto. */
    suspend fun collect() {
        live?.latest()
        settle()
    }

    /** Il contenuto del file com'è adesso, con i suoi a capo. */
    fun raw(): String = live?.let { LineEndings.restore(base, it.text) } ?: table!!.text()

    fun draft() = Draft(target, name, type, digest, encoding, table?.separator, dirty, raw())

    fun saved(text: String, encoding: TextEncoding, digest: String, target: EditTarget = this.target) {
        this.target = target
        original = text
        // gli a capo di riferimento sono quelli appena scritti
        if (live != null) base = text
        this.encoding = encoding
        this.digest = digest
        settle()
    }

    fun end() {
        pending?.cancel()
        live?.close()
    }

    // ---------------------------------------------------------------- tabella

    private val before = ArrayDeque<CsvTable>()
    private val after = ArrayDeque<CsvTable>()
    private var typing: Pair<Int, Int>? = null
    private var moves by mutableIntStateOf(0)
    val canUndo: Boolean get() = moves.let { live?.state?.undo ?: before.isNotEmpty() }
    val canRedo: Boolean get() = moves.let { live?.state?.redo ?: after.isNotEmpty() }

    /** Cresce quando la tabella cambia senza scrivere in una cella: il campo si rilegge. */
    var redrawn by mutableIntStateOf(0)
        private set

    /** Passa dalla griglia al testo del file, o torna alla griglia; falso se quello che c'è scritto non ci sta. */
    suspend fun flipTable(): Boolean {
        val old = table ?: return false
        if (live == null) {
            base = old.text()
            live = liveOf(base)
            return true
        }
        collect()
        val raw = raw()
        val new = if (raw == old.text()) old else CsvTable.parse(raw, old.separator) ?: return false
        live?.close()
        live = null
        // per Annulla tutto quello che si è scritto nel testo è un cambio solo
        if (new !== old) change { new }
        return true
    }

    fun change(block: (CsvTable) -> CsvTable) {
        typing = null
        put(block, remember = true)
        redrawn++
    }

    /** La riga o la colonna appena aggiunta in fondo, da mostrare; l'altra coordinata è null. */
    var added by mutableStateOf<Pair<Int?, Int?>?>(null)

    fun addRow() {
        change { it.insertRow(it.rowCount) }
        added = table!!.rowCount - 1 to null
    }

    fun addColumn() {
        change { it.insertColumn(it.columnCount) }
        added = null to table!!.columnCount - 1
    }

    /** Scrive in una cella; le lettere di fila sono un cambio solo. */
    fun type(row: Int, column: Int, text: String) {
        val same = typing == row to column
        if (put({ it.set(row, column, text) }, remember = !same)) typing = row to column
    }

    private fun put(block: (CsvTable) -> CsvTable, remember: Boolean): Boolean {
        val old = table ?: return false
        val new = block(old)
        if (new === old) return false
        if (remember) {
            before.addLast(old)
            if (before.size > MAX_STEPS) before.removeFirst()
        }
        after.clear()
        table = new
        moves++
        touched()
        return true
    }

    fun stepTable(back: Boolean) {
        val now = table ?: return
        val to = (if (back) before else after).removeLastOrNull() ?: return
        (if (back) after else before).addLast(now)
        typing = null
        table = to
        redrawn++
        moves++
        touched()
    }

    private companion object {
        const val MAX_STEPS = 200
    }
}
