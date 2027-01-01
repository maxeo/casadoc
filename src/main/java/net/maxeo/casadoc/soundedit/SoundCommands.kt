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

    /** Senza, vale per tutto l'audio. */
    val WHERE = PIECE.maybe()
    val PIECES = Field.ids("pieces", SoundEdits.MOST)
    val INDEX = Field.whole("index", 0..SoundEdits.MOST)

    /** Un istante del file: un dito può andare anche prima dell'inizio. */
    val START = Field.time("start", -DAY..DAY).maybe()
    val END = Field.time("end", -DAY..DAY).maybe()
    val GAIN = Field.number("gain", SoundEdits.GAIN)
    val FADE_IN = Field.time("in", 0..Fades.MAX).maybe()
    val FADE_OUT = Field.time("out", 0..Fades.MAX).maybe()
    val SPEED = Field.number("speed", SoundEdits.SPEED)
    val BASS = Field.number("bass", SoundEdits.TONE).maybe()
    val MID = Field.number("mid", SoundEdits.TONE).maybe()
    val TREBLE = Field.number("treble", SoundEdits.TONE).maybe()
    val CLEAN = Field.flag("clean").maybe()
    val VOICE = Field.flag("voice").maybe()
    val LEVEL = Field.flag("level").maybe()
    val LENGTH = Field.time("length", SoundEdits.BRIEFEST..SoundEdits.LONGEST)

    /** Sotto quanti decibel è una pausa, e quanto deve durare. */
    val FLOOR = Field.number("floor", SoundPauses.FLOOR)
    val LEAST = Field.time("least", SoundPauses.LEAST)

    val SKIP = Field.time("skip").maybe()
    val LOUD = GAIN.maybe()
    val REPEAT = Field.flag("repeat").maybe()
    val DUCK = Field.flag("duck").maybe()

    /** I nomi dei file li sa chi ospita la sessione. */
    val FILES = Field.ids("files", 100, Field.PLACE)
    val MUSIC = Field.ids("files", 1, Field.PLACE)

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
        if (project.pieces.all { it.quiet || it.id in v[PIECES] }) no(R.string.sound_delete_all)
        change { SoundEdits.remove(it, v[PIECES]) }
    }

    /** Cambia posto: [INDEX] è quale diventa, da zero. */
    val move: Command<SoundWork> = command("move", PIECE, INDEX, live = true) { v, live -> piece(v[PIECE]).let { change(live) { SoundEdits.move(it, v[PIECE], v[INDEX]) } } }
    val trim: Command<SoundWork> = command("trim", PIECE, START, END, live = true) { v, live -> piece(v[PIECE]).let { change(live) { SoundEdits.trim(it, v[PIECE], v.maybe(START), v.maybe(END)) } } }

    val volume: Command<SoundWork> = command("volume", WHERE, GAIN, live = true) { v, live -> edit(v.maybe(WHERE), live) { it.copy(gain = v[GAIN]) } }

    /** Più svelto o più lento, con la stessa voce; un silenzio resta lungo com'è. */
    val speed: Command<SoundWork> = command("speed", WHERE, SPEED, live = true) { v, live -> edit(v.maybe(WHERE), live) { if (it.quiet) it else it.copy(speed = Math.round(v[SPEED] * 100) / 100f) } }
    val tone: Command<SoundWork> = command("tone", WHERE, BASS, MID, TREBLE, live = true) { v, live ->
        edit(v.maybe(WHERE), live) { it.copy(bass = v.maybe(BASS) ?: it.bass, mid = v.maybe(MID) ?: it.mid, treble = v.maybe(TREBLE) ?: it.treble) }
    }

    /** Le sfumature; quella che non c'è resta. Di tutto l'audio sono quelle agli estremi. */
    val fades: Command<SoundWork> = command("fades", WHERE, FADE_IN, FADE_OUT, live = true) { v, live ->
        v.maybe(WHERE)?.let { piece(it) }
        change(live) { SoundEdits.fades(it, v.maybe(WHERE), v.maybe(FADE_IN), v.maybe(FADE_OUT)) }
    }
    val filters: Command<SoundWork> = command("filters", WHERE, CLEAN, VOICE, LEVEL) { v, live ->
        edit(v.maybe(WHERE), live) { it.copy(clean = v.maybe(CLEAN) ?: it.clean, voice = v.maybe(VOICE) ?: it.voice, level = v.maybe(LEVEL) ?: it.level) }
    }

    private fun SoundWork.edit(id: String?, live: Boolean, make: (SoundPiece) -> SoundPiece) {
        id?.let { piece(it) }
        change(live) { p -> SoundEdits.change(p, id, make) }
    }

    /** Un silenzio a [AT]. */
    val silence: Command<SoundWork> = command("silence", AT, LENGTH) { v, _ ->
        if (project.pieces.size + 2 > SoundEdits.MOST) no(R.string.sound_too_many)
        change { SoundEdits.insert(it, v[AT], listOf(SoundEdits.quiet(v[LENGTH]))) }
    }

    /** Toglie tutte le pause lunghe. */
    val pauses: Command<SoundWork> = command("pauses", WHERE, FLOOR, LEAST) { v, _ ->
        v.maybe(WHERE)?.let { piece(it) }
        if (!SoundPauses.ready(project, host.media::map)) no(R.string.sound_pauses_wait)
        val next = SoundEdits.cutAll(project, SoundPauses.find(project, host.media::map, v[FLOOR], v[LEAST], v.maybe(WHERE)))
        if (next == project) no(R.string.sound_pauses_none)
        if (next.pieces.size > SoundEdits.MOST) no(R.string.sound_too_many)
        change { next }
    }

    /** Altri file, a [AT] o in fondo. */
    val add: Command<SoundWork> = command("add", FILES, PLACE) { v, _ -> add(v[FILES], v.maybe(PLACE)) }

    /** Il sottofondo: un file solo, che prende il posto di quello che c'era. */
    val bed: Command<SoundWork> = command("bed", MUSIC) { v, _ -> lay(v[MUSIC].singleOrNull() ?: no(R.string.common_file_gone)) }
    val bedSet: Command<SoundWork> = command("bed-set", PLACE, SKIP, LOUD, FADE_IN, FADE_OUT, REPEAT, DUCK, live = true) { v, live ->
        if (project.bed == null) no(R.string.sound_bed_gone)
        change(live) { p ->
            p.copy(bed = p.bed?.let {
                it.copy(at = (v.maybe(PLACE) ?: it.at).coerceIn(0, p.length), skip = (v.maybe(SKIP) ?: it.skip).coerceIn(0, it.total - SoundEdits.SHORTEST), gain = v.maybe(LOUD) ?: it.gain, fadeIn = v.maybe(FADE_IN) ?: it.fadeIn,
                    fadeOut = v.maybe(FADE_OUT) ?: it.fadeOut, repeat = v.maybe(REPEAT) ?: it.repeat, duck = v.maybe(DUCK) ?: it.duck)
            })
        }
    }
    val bedRemove: Command<SoundWork> = command("bed-remove") { _, _ -> change { it.copy(bed = null) } }

    /** Come si chiama un file dell'audio verso il browser: il percorso non esce dal telefono. */
    fun tag(file: File) = net.maxeo.casadoc.studio.VideoCommands.tag(file)
}
