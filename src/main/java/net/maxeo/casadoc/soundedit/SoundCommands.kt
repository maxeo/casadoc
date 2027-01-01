package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.R
import net.maxeo.casadoc.commands.Command
import net.maxeo.casadoc.commands.Commands
import net.maxeo.casadoc.commands.Field
import net.maxeo.casadoc.commands.Order
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.video.Fades
import java.io.File

typealias SoundOrder = Order<SoundWork>

/**
 * Tutto quello che si può fare a un audio. I tempi sono in microsecondi: [AT], [FROM] e [TO] sono dell'audio che si sta facendo, [START] e [END] del file da cui viene
 * il pezzo.
 */
object SoundCommands : Commands<SoundWork>() {
    private const val DAY = 86_400_000_000L

    val AT = Field.time("at")
    val PLACE = AT.maybe()
    val FROM = Field.time("from")
    val TO = Field.time("to")
    val PIECE = Field.id("piece")
    val PIECES = Field.ids("pieces", SoundEdits.MOST)
    val INDEX = Field.whole("index", 0..SoundEdits.MOST)

    /** Un istante del file: un dito può andare anche prima dell'inizio. */
    val START = Field.time("start", -DAY..DAY).maybe()
    val END = Field.time("end", -DAY..DAY).maybe()
    val GAIN = Field.number("gain", SoundEdits.GAIN)
    val FADE_IN = Field.time("in", 0..Fades.MAX).maybe()
    val FADE_OUT = Field.time("out", 0..Fades.MAX).maybe()
    val CLEAN = Field.flag("clean").maybe()
    val VOICE = Field.flag("voice").maybe()

    /** I nomi dei file li sa chi ospita la sessione. */
    val FILES = Field.ids("files", 100, Field.PLACE)

    private fun no(text: Int): Nothing = throw FileProblem(UiText(text))
    private fun SoundWork.piece(id: String) = project.find(id) ?: no(R.string.sound_piece_gone)

    val split: Command<SoundWork> = command("split", AT) { v, _ ->
        if (SoundEdits.split(project, v[AT]) == project) no(R.string.studio_split_inside)
        change { SoundEdits.split(it, v[AT]) }
    }

    /** Resta solo il tratto. */
    val keep: Command<SoundWork> = command("keep", FROM, TO) { v, _ ->
        if (v[TO] - v[FROM] < SoundEdits.SHORTEST) no(R.string.sound_span_short)
        change { SoundEdits.keep(it, v[FROM], v[TO]) }
    }

    /** Il tratto se ne va. */
    val cut: Command<SoundWork> = command("cut", FROM, TO) { v, _ ->
        if (v[TO] - v[FROM] < SoundEdits.SHORTEST) no(R.string.sound_span_short)
        if (SoundEdits.cut(project, v[FROM], v[TO]) == project) no(R.string.sound_delete_all)
        change { SoundEdits.cut(it, v[FROM], v[TO]) }
    }

    /** Copiare non cambia l'audio. */
    val copy: Command<SoundWork> = command("copy", FROM, TO) { v, _ -> SoundEdits.span(project, v[FROM], v[TO]).let { if (it.isEmpty()) no(R.string.sound_span_short) else copy(it) } }
    val paste: Command<SoundWork> = command("paste", AT) { v, _ ->
        if (copied.isEmpty()) no(R.string.sound_nothing_copied)
        if (project.pieces.size + copied.size >= SoundEdits.MOST) no(R.string.sound_too_many)
        change { SoundEdits.insert(it, v[AT], copied) }
    }

    val remove: Command<SoundWork> = command("remove", PIECES) { v, _ ->
        if (project.pieces.all { it.id in v[PIECES] }) no(R.string.sound_delete_all)
        change { SoundEdits.remove(it, v[PIECES]) }
    }

    /** Cambia posto: [INDEX] è quale diventa, da zero. */
    val move: Command<SoundWork> = command("move", PIECE, INDEX, live = true) { v, live -> piece(v[PIECE]).let { change(live) { SoundEdits.move(it, v[PIECE], v[INDEX]) } } }
    val trim: Command<SoundWork> = command("trim", PIECE, START, END, live = true) { v, live -> piece(v[PIECE]).let { change(live) { SoundEdits.trim(it, v[PIECE], v.maybe(START), v.maybe(END)) } } }

    val volume: Command<SoundWork> = command("volume", PIECE, GAIN, live = true) { v, live -> edit(v[PIECE], live) { it.copy(gain = v[GAIN]) } }

    /** Le sfumature; quella che non c'è resta. */
    val fades: Command<SoundWork> = command("fades", PIECE, FADE_IN, FADE_OUT, live = true) { v, live -> edit(v[PIECE], live) { it.copy(fadeIn = v.maybe(FADE_IN) ?: it.fadeIn, fadeOut = v.maybe(FADE_OUT) ?: it.fadeOut) } }
    val filters: Command<SoundWork> = command("filters", PIECE, CLEAN, VOICE) { v, live -> edit(v[PIECE], live) { it.copy(clean = v.maybe(CLEAN) ?: it.clean, voice = v.maybe(VOICE) ?: it.voice) } }

    private fun SoundWork.edit(id: String, live: Boolean, make: (SoundPiece) -> SoundPiece) = piece(id).let { change(live) { p -> SoundEdits.change(p, id, make) } }

    /** Altri file, a [AT] o in fondo. */
    val add: Command<SoundWork> = command("add", FILES, PLACE) { v, _ -> add(v[FILES], v.maybe(PLACE)) }

    /** Come si chiama un file dell'audio verso il browser: il percorso non esce dal telefono. */
    fun tag(file: File) = net.maxeo.casadoc.studio.VideoCommands.tag(file)
}
