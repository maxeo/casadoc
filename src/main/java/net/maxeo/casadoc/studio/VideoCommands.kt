package net.maxeo.casadoc.studio

import net.maxeo.casadoc.R
import net.maxeo.casadoc.commands.Command
import net.maxeo.casadoc.commands.Commands
import net.maxeo.casadoc.commands.Field
import net.maxeo.casadoc.commands.Order
import net.maxeo.casadoc.commands.Values
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.video.Captions
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.KeepEdits
import net.maxeo.casadoc.video.KeepJson
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.PairTrack
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.ProjectNames
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.Speed
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.TitleStyle
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.video.VoiceTakes
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.ZoneJson
import net.maxeo.casadoc.video.pair
import net.maxeo.casadoc.video.posed
import net.maxeo.casadoc.video.with
import java.io.File

typealias VideoOrder = Order<MontageWork>

/**
 * Tutto quello che si può fare a un montaggio. I tempi sono in microsecondi: [AT], e [FROM] e [TO] dove si dice, sono del montaggio; gli altri del file del pezzo,
 * così lo seguono. Un pezzo è della striscia A o di un'altra traccia: basta il suo nome.
 */
object VideoCommands : Commands<MontageWork>() {
    private const val DAY = 86_400_000_000L

    val NAME = Field.text("name", 200)
    val SHAPE = Field.choice("shape", VideoShape.entries).maybe()
    val ON = Field.flag("on")
    val PIECE = Field.id("piece")
    val SOUND = Field.id("sound")
    val AT = Field.time("at")
    val FROM = Field.time("from")
    val TO = Field.time("to")
    val PLACE = AT.maybe()
    val TRACK = Field.whole("track", 0..1000)

    /** Un istante del file: un dito può andare anche prima dell'inizio. */
    val TIME = Field.time("time", -DAY..DAY)
    val END = Field.flag("end")
    val SPEED = Field.number("speed", Speed.MIN..Speed.MAX)
    val TRANSITION = Field.choice("kind", TransitionKind.entries).maybe()
    val LENGTH = Field.time("length", Edits.SHORTEST..DAY)
    val STAYS = LENGTH.maybe()
    val FADE_IN = Field.time("fadeIn", 0..Fades.MAX).maybe()
    val FADE_OUT = Field.time("fadeOut", 0..Fades.MAX).maybe()

    val GAIN = Field.number("gain", -20f..12f).maybe()
    val MUTED = Field.flag("muted").maybe()
    val CLEAN = Field.flag("clean").maybe()
    val VOICE = Field.flag("voice").maybe()
    val DUCK = Field.flag("duck").maybe()

    /** Senza, l'effetto è della striscia A. */
    val OVER = Field.id("over").maybe()
    val EFFECT = Field.data("effect", "effect", write = { e: Effect -> VideoProjects.effect(e) }) { VideoProjects.effect(it) }
    val KIND = Field.choice("effect", EffectKind.entries)

    /** Come stanno insieme due riprese, e com'erano nel punto che si guarda: il resto del tratto si sposta di altrettanto. */
    val LOOK = Field.data("look", "look", write = { l: PairLook -> VideoProjects.look(l) }) { VideoProjects.look(it) }
    val WAS = Field.data("was", "look", write = { l: PairLook -> VideoProjects.look(l) }) { VideoProjects.look(it) }
    val LAYOUT = Field.choice("layout", PairLayout.entries)
    val FRAME = Field.choice("frame", PairShape.entries)
    val BORDER = Field.choice("border", PairBorder.entries)

    /** Le zone sono dell'altra ripresa del pezzo. */
    val SECOND = Field.flag("second")
    val ZONES = Field("zones", "zones", JsonObject("most" to JsonNumber(HiddenZone.MOST.toLong())), write = { z: List<HiddenZone> -> ZoneJson.write(z, ProjectNames) ?: JsonArray(emptyList()) }) { v -> runCatching { ZoneJson.read(JsonObject("zones" to v)) }.getOrNull() }
    val KEEP = Field.data("keep", "keep", write = { k: Keep -> KeepJson.write(k, ProjectNames)!! }) { KeepJson.read(JsonObject(KeepJson.FIELD to it)) }.maybe()

    val PATCH = Field.id("patch")
    val BY = Field.time("by", -10_000_000L..10_000_000L)

    val TITLE = Field.id("title")
    val TEXT = Field.text("text", 500)
    val WORDS = TEXT.maybe()
    val STYLE = Field.data("style", "style", write = { s: TitleStyle -> VideoProjects.style(s) }) { VideoProjects.style(it) }.maybe()
    val X = Field.number("x", .1f..0.9f).maybe()
    val Y = Field.number("y", .1f..0.9f).maybe()

    /** I nomi dei file li sa chi ospita la sessione. */
    val FILES = Field.ids("files", 100, Field.PLACE)
    val FILE = Field.text("file", 4096)

    /** Un file del montaggio, com'è scritto in [tag]. */
    val MISSING = Field.id("missing")
    val INSTEAD = Field.id("instead").maybe()

    /** Come si chiama un file del montaggio in un comando: il percorso non esce dal telefono. */
    fun tag(file: File) = java.security.MessageDigest.getInstance("SHA-256").digest(file.path.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    private fun MontageWork.missing(tag: String) = project.files.find { tag(it) == tag } ?: throw FileProblem(UiText(R.string.common_file_gone))
    private fun VideoProject.index(id: String) = clips.indexOfFirst { it.id == id }
    private fun newId() = VideoProjects.newId()
    private fun no(text: Int, vararg args: Any): Nothing = throw FileProblem(UiText(text, *args))

    // ---------------------------------------------------------------- tutto il video

    val rename: Command<MontageWork> = command("rename", NAME) { v, _ -> change { it.copy(name = v[NAME]) } }

    /** La forma del video; senza, quella del primo pezzo. */
    val shape: Command<MontageWork> = command("shape", SHAPE) { v, _ -> change { it.copy(shape = v.maybe(SHAPE)) } }
    val fill: Command<MontageWork> = command("fill", ON) { v, _ -> change { it.copy(fill = v[ON]) } }

    /** Dal nero e nel nero; 0 non lo fa. */
    val ends: Command<MontageWork> = command("ends", FADE_IN, FADE_OUT) { v, _ -> change { it.copy(fadeIn = v.maybe(FADE_IN) ?: it.fadeIn, fadeOut = v.maybe(FADE_OUT) ?: it.fadeOut) } }

    /** Una traccia video si vede, si sente; 0 è la striscia A. */
    val showTrack: Command<MontageWork> = command("show-track", TRACK, ON) { v, _ -> change { if (v[TRACK] == 0) it.copy(hiddenFirst = !v[ON]) else Tracks.hide(it, v[TRACK], !v[ON]) } }
    val hearTrack: Command<MontageWork> = command("hear-track", TRACK, ON) { v, _ -> change { if (v[TRACK] == 0) it.copy(mutedFirst = !v[ON]) else Tracks.mute(it, v[TRACK], !v[ON]) } }
    val hearSounds: Command<MontageWork> = command("hear-sounds", TRACK, ON) { v, _ -> change { Tracks.muteSound(it, v[TRACK], !v[ON]) } }

    // ---------------------------------------------------------------- pezzi

    /** Con [PIECE] si divide quello, e se l'istante è di un altro si rifiuta; senza, quello di A che c'è lì. */
    val split: Command<MontageWork> = command("split", PIECE.maybe(), AT) { v, _ ->
        val id = v.maybe(PIECE)
        val next = if (OverlayEdits.find(project, id) != null) OverlayEdits.split(project, id!!, v[AT], ::newId) else Edits.split(project, v[AT], ::newId)
        if (next == null) no(R.string.studio_split_inside)
        val chosen = project.clips.find { it.id == id }
        // l'istante è su un altro pezzo: tagliare quello sarebbe una sorpresa
        if (chosen != null && chosen in next.clips) no(R.string.studio_split_chosen)
        step(next)
    }

    /** Il tratto di A da [FROM] a [TO] del montaggio. */
    val delete: Command<MontageWork> = command("delete", FROM, TO) { v, _ -> step(Edits.delete(project, v[FROM], v[TO]) ?: no(R.string.studio_delete_all)) }
    val remove: Command<MontageWork> = command("remove", PIECE) { v, _ ->
        val i = project.index(v[PIECE])
        if (i >= 0) step(Edits.removeClip(project, i) ?: no(R.string.studio_delete_all)) else step(OverlayEdits.remove(project, v[PIECE]))
    }

    /** Copiare non cambia il montaggio. */
    val copy: Command<MontageWork> = command("copy", FROM, TO) { v, _ -> host.copied = Copied.Span(Edits.copy(project, v[FROM], v[TO])) }
    val copyPiece: Command<MontageWork> = command("copy-piece", PIECE) { v, _ -> OverlayEdits.find(project, v[PIECE])?.let { host.copied = Copied.Piece(it) } }
    val paste: Command<MontageWork> = command("paste", AT) { v, _ ->
        when (val c = host.copied) {
            is Copied.Span -> step(Edits.paste(project, v[AT], c.clips, ::newId))
            is Copied.Piece -> step(OverlayEdits.paste(project, c.over, v[AT], ::newId) ?: no(R.string.over_no_room, Tracks.letter(c.over.track)))
            null -> return@command
        }
        host.copied = null
    }

    /** Un bordo di un pezzo va all'istante [TIME] del suo file. */
    val trim: Command<MontageWork> = command("trim", PIECE, END, TIME, live = true) { v, live ->
        change(live) { p ->
            val i = p.index(v[PIECE])
            val c = p.clips.getOrNull(i)
            val o = OverlayEdits.find(p, v[PIECE])
            // finché non si sa quanto dura il file si può solo accorciare
            if (c != null) Edits.trim(p, i, v[END], v[TIME], if (c.still) 0 else length(c.file, c.end)) { length(it) }
            else if (o != null) OverlayEdits.trim(p, o.id, v[END], v[TIME], if (o.still) 0 else length(o.file, o.end)) else p
        }
    }

    /** Un pezzo passa su un'altra traccia, 0 la striscia A, o a un altro istante. */
    val move: Command<MontageWork> = command("move", PIECE, TRACK, PLACE) { v, _ ->
        val p = project
        val i = p.index(v[PIECE])
        val track = v[TRACK]
        val at = v.maybe(PLACE)
        if (i >= 0) {
            if (track == 0) return@command step(OverlayEdits.reorder(p, i, at ?: return@command))
            movable(p, i)
            return@command step(OverlayEdits.toSecond(p, i, at, track) ?: no(R.string.over_no_room, Tracks.letter(track)))
        }
        val o = OverlayEdits.find(p, v[PIECE]) ?: return@command
        if (track == 0) return@command step(OverlayEdits.toFirst(p, o.id, at))
        if (OverlayEdits.room(p, o.length, at ?: o.at, o.id, track) == null) no(R.string.over_no_room, Tracks.letter(track))
        step(OverlayEdits.move(p, o.id, at ?: o.at, track))
    }

    /** Un pezzo di A di cui si tiene solo una parte passa intero sopra gli altri: così sotto c'è qualcosa. */
    val lift: Command<MontageWork> = command("lift", PIECE) { v, _ ->
        val i = project.index(v[PIECE])
        movable(project, i)
        step(KeepEdits.lift(project, i) ?: no(R.string.over_no_room, Tracks.letter(Tracks.SECOND)))
    }

    private fun movable(p: VideoProject, index: Int) {
        if (!OverlayEdits.movable(p, index)) no(if (p.clips.getOrNull(index)?.second != null) R.string.over_is_pair else R.string.over_last)
    }

    val turn: Command<MontageWork> = command("turn", PIECE) { v, _ -> change { it.posed(v[PIECE], Pose::turned) } }
    val mirror: Command<MontageWork> = command("mirror", PIECE) { v, _ -> change { it.posed(v[PIECE], Pose::mirrored) } }

    /** Un pezzo corto non può andare tanto veloce: allora va più veloce che può. */
    val speed: Command<MontageWork> = command("speed", PIECE, SPEED) { v, _ ->
        change { p ->
            val i = p.index(v[PIECE])
            if (i >= 0) Edits.speed(p, i, v[SPEED]) { length(it) } else OverlayEdits.speed(p, v[PIECE], v[SPEED])
        }
    }

    /** Il passaggio dal pezzo prima a questo; senza [TRANSITION] non c'è. */
    val transition: Command<MontageWork> = command("transition", PIECE, TRANSITION, STAYS) { v, _ -> change { Edits.transition(it, it.index(v[PIECE]), v.maybe(TRANSITION), v.maybe(STAYS) ?: Edits.TRANSITION) } }
    val freeze: Command<MontageWork> = command("freeze", AT) { v, _ -> freeze(v[AT]) }

    // ---------------------------------------------------------------- effetti

    private fun Values.span() = minOf(this[FROM], this[TO]) to maxOf(this[FROM], this[TO])

    /** L'effetto nel tratto, tempi del montaggio, al posto di quello dello stesso tipo. */
    val effect: Command<MontageWork> = command("effect", OVER, FROM, TO, EFFECT, live = true) { v, live ->
        val (a, b) = v.span()
        change(live) { p -> v.maybe(OVER)?.let { OverlayEdits.effect(p, it, a, b, v[EFFECT]) } ?: Edits.effect(p, a, b, v[EFFECT]) }
    }

    /** Lo stesso, ma un aspetto già pronto prende il posto dell'altro. */
    val addEffect: Command<MontageWork> = command("add-effect", OVER, FROM, TO, EFFECT) { v, _ ->
        val (a, b) = v.span()
        change { p -> v.maybe(OVER)?.let { OverlayEdits.choose(p, it, a, b, v[EFFECT]) } ?: Edits.choose(p, a, b, v[EFFECT]) }
    }
    val removeEffect: Command<MontageWork> = command("remove-effect", OVER, FROM, TO, KIND) { v, _ ->
        val (a, b) = v.span()
        change { p -> v.maybe(OVER)?.let { OverlayEdits.removeEffect(p, it, a, b, v[KIND]) } ?: Edits.removeEffect(p, a, b, v[KIND]) }
    }
    val improve: Command<MontageWork> = command("improve", PIECE) { v, _ -> improve(v[PIECE]) }

    // ---------------------------------------------------------------- audio

    private fun ClipSound.with(v: Values) = copy(v.maybe(GAIN) ?: gain, v.maybe(MUTED) ?: muted, v.maybe(CLEAN) ?: clean, v.maybe(VOICE) ?: voice)

    /** L'audio di un tratto di A: i pezzi si dividono ai bordi, se serve. */
    val sound: Command<MontageWork> = command("sound", FROM, TO, GAIN, MUTED, CLEAN, VOICE) { v, _ -> change { p -> Edits.sound(p, v[FROM], v[TO], ::newId) { it.with(v) } } }

    /** L'audio di un pezzo intero. */
    val pieceSound: Command<MontageWork> = command("piece-sound", PIECE, GAIN, MUTED, CLEAN, VOICE) { v, _ ->
        change { p -> OverlayEdits.change(p.copy(clips = p.clips.map { if (it.id == v[PIECE]) it.copy(sound = it.sound.with(v)) else it }), v[PIECE]) { it.copy(sound = it.sound.with(v)) } }
    }
    val addSound: Command<MontageWork> = command("add-sound", FILE, AT) { v, _ -> addSound(v[FILE], v[AT]) }

    /** Un audio sotto il video. */
    val music: Command<MontageWork> = command("music", SOUND, GAIN, DUCK, CLEAN, VOICE, FADE_IN, FADE_OUT) { v, _ ->
        change { p ->
            SoundEdits.change(p, v[SOUND]) {
                it.copy(gain = v.maybe(GAIN) ?: it.gain, duck = v.maybe(DUCK) ?: it.duck, clean = v.maybe(CLEAN) ?: it.clean, voice = v.maybe(VOICE) ?: it.voice,
                    fadeIn = v.maybe(FADE_IN) ?: it.fadeIn, fadeOut = v.maybe(FADE_OUT) ?: it.fadeOut)
            }
        }
    }

    /** L'audio, dal suo inizio, parte da [AT]. */
    val placeSound: Command<MontageWork> = command("place-sound", SOUND, AT) { v, _ -> change { p -> SoundEdits.find(p, v[SOUND])?.let { SoundEdits.place(p, it.id, v[AT], length(it.file)) } ?: p } }
    val moveSound: Command<MontageWork> = command("move-sound", SOUND, TRACK, PLACE) { v, _ ->
        val sound = SoundEdits.find(project, v[SOUND]) ?: return@command
        val at = v.maybe(PLACE) ?: sound.at
        if (v[TRACK] < 1 || SoundEdits.room(project, sound.id, v[TRACK], at) == null) no(R.string.over_no_room_sound, v[TRACK])
        step(SoundEdits.move(project, sound.id, v[TRACK], at))
    }
    val trimSound: Command<MontageWork> = command("trim-sound", SOUND, END, TIME, live = true) { v, live ->
        change(live) { p -> SoundEdits.find(p, v[SOUND])?.let { SoundEdits.trim(p, it.id, v[END], v[TIME], length(it.file, it.end)) } ?: p }
    }
    val splitSound: Command<MontageWork> = command("split-sound", SOUND, AT) { v, _ -> step(SoundEdits.split(project, v[SOUND], v[AT], ::newId) ?: no(R.string.studio_split_inside)) }
    val removeSound: Command<MontageWork> = command("remove-sound", SOUND) { v, _ -> change { SoundEdits.remove(it, v[SOUND]) } }

    /** La voce appena registrata col telefono, al posto di [INSTEAD] se la si è rifatta. [FROM] e [TO] sono del suo file. */
    val addVoice: Command<MontageWork> = command("add-voice", FILE, AT, FROM, TO, INSTEAD) { v, _ ->
        val old = v.maybe(INSTEAD)
        step(VoiceTakes.add(project, Sound(newId(), File(v[FILE]), v[AT], v[FROM], v[TO], duck = false, recorded = true), old), old)
    }

    // ---------------------------------------------------------------- due riprese

    /** Senza [AT] vale per tutto il pezzo; se no il pezzo si divide lì, e cambia la seconda parte. È sempre un passo solo. */
    private fun MontageWork.pair(v: Values, live: Boolean = false, make: (PairTrack) -> PairTrack) = change(live) { p ->
        val id = v[PIECE]
        val now = p.pair(id)
        val at = v.maybe(PLACE)
        if (now == null) p
        else if (at == null) p.with(id, make(now))
        else PairEdits.part(p, id, at, ::newId)?.let { (parted, second) -> parted.with(second, make(checkNotNull(parted.pair(second)))) } ?: no(R.string.studio_split_chosen)
    }

    val look: Command<MontageWork> = command("look", PIECE, PLACE, WAS, LOOK, live = true) { v, live -> pair(v, live) { PairEdits.shift(it, v[WAS], v[LOOK]) } }

    /** Che cosa si vede: una ripresa, l'altra o tutte e due. */
    val layout: Command<MontageWork> = command("layout", PIECE, PLACE, WAS, LAYOUT) { v, _ -> pair(v) { PairEdits.show(it, v[LAYOUT], v[WAS]) } }
    val frame: Command<MontageWork> = command("frame", PIECE, PLACE, FRAME) { v, _ -> pair(v) { now -> PairEdits.edit(now) { it.copy(shape = v[FRAME]) } } }
    val border: Command<MontageWork> = command("border", PIECE, PLACE, BORDER) { v, _ -> pair(v) { now -> PairEdits.edit(now) { it.copy(border = v[BORDER]) } } }
    val swap: Command<MontageWork> = command("swap", PIECE, PLACE) { v, _ -> pair(v) { PairEdits.swap(it) } }
    val resetLook: Command<MontageWork> = command("reset-look", PIECE, PLACE, LAYOUT) { v, _ -> pair(v) { PairEdits.reset(it, v[LAYOUT]) } }

    /** Un pezzo di prima, che dentro cambia aspetto, diventa un pezzo per ogni aspetto. */
    val splitLooks: Command<MontageWork> = command("split-looks", PIECE) { v, _ -> step(PairEdits.partAtChanges(project, v[PIECE], ::newId)) }
    val separate: Command<MontageWork> = command("separate", PIECE) { v, _ -> separate(v[PIECE]) }

    // ---------------------------------------------------------------- zone nascoste, parte da tenere, fotogrammi ritoccati

    /** Tutte le zone nascoste di una ripresa, coi tempi del file del pezzo. */
    val zones: Command<MontageWork> = command("zones", PIECE, SECOND, ZONES, live = true) { v, live ->
        change(live) { p -> ZoneEdits.change(p, v[PIECE], v[SECOND]) { v[ZONES] }.let { if (live) it else light(it) } }
    }

    /** L'unica parte che si vede di una ripresa; senza [KEEP] si vede tutta. */
    val keep: Command<MontageWork> = command("keep", PIECE, SECOND, KEEP, live = true) { v, live ->
        change(live) { p -> KeepEdits.change(p, v[PIECE], v[SECOND], v.maybe(KEEP)).let { if (live) it else light(it) } }
    }

    /** Un bordo del ritocco va all'istante [TIME] del file, o si sposta di [BY] nel montaggio. */
    val patchEdge: Command<MontageWork> = command("patch-edge", PIECE, PATCH, END, TIME) { v, _ ->
        change { p -> if (v[END]) PatchEdits.bounds(p, v[PIECE], v[PATCH], end = v[TIME]) else PatchEdits.bounds(p, v[PIECE], v[PATCH], start = v[TIME]) }
    }
    val patchNudge: Command<MontageWork> = command("patch-nudge", PIECE, PATCH, END, BY) { v, _ -> change { PatchEdits.nudge(it, v[PIECE], v[PATCH], v[END], v[BY]) } }
    val removePatch: Command<MontageWork> = command("remove-patch", PIECE, PATCH) { v, _ -> change { PatchEdits.remove(it, v[PIECE], v[PATCH]) } }
    val photoOriginal: Command<MontageWork> = command("photo-original", PIECE) { v, _ -> original(v[PIECE]) }

    // ---------------------------------------------------------------- testi

    /** Quanto può essere lungo un testo scritto a mano; i sottotitoli di un file possono esserlo di più. */
    const val TYPED = 200

    private fun written(text: String, old: Title?) = text.trim().take(maxOf(TYPED, old?.text?.length ?: 0))

    val addText: Command<MontageWork> = command("add-text", TEXT, AT, STAYS, STYLE) { v, _ ->
        change { p ->
            val id = newId()
            Edits.addTitle(p, id, written(v[TEXT], null), v[AT], v.maybe(STAYS) ?: 3_000_000L).let { q -> q.copy(titles = q.titles.map { if (it.id == id) it.copy(style = v.maybe(STYLE)?.orNull()) else it }) }
        }
    }

    /** Cambia quello che si dice; lo stile di un sottotitolo vale per tutti. */
    val text: Command<MontageWork> = command("text", TITLE, WORDS, STAYS, STYLE, X, Y, live = true) { v, live ->
        change(live) { p ->
            val old = p.titles.find { it.id == v[TITLE] } ?: return@change p
            val said = Edits.editTitle(p, old.id, v.maybe(WORDS)?.let { written(it, old) } ?: old.text, v.maybe(STAYS))
            val style = v.maybe(STYLE)
            val styled = if (style == null) said else if (old.caption) Captions.style(said, style.orNull()) else said.copy(titles = said.titles.map { if (it.id == old.id) it.copy(style = style.orNull()) else it })
            Edits.changeTitle(styled, old.id) { it.copy(x = v.maybe(X) ?: it.x, y = v.maybe(Y) ?: it.y) }
        }
    }
    val removeText: Command<MontageWork> = command("remove-text", TITLE) { v, _ -> change { Edits.removeTitle(it, v[TITLE]) } }
    val addCaptions: Command<MontageWork> = command("add-captions", FILE) { v, _ -> addCaptions(v[FILE]) }
    val removeCaptions: Command<MontageWork> = command("remove-captions") { _, _ -> change { Captions.remove(it) } }

    // ---------------------------------------------------------------- file

    /** Video e foto in fondo alla striscia A. */
    val add: Command<MontageWork> = command("add", FILES) { v, _ -> append(v[FILES]) }

    /** Riprende col telefono, e aggiunge in fondo. */
    val record: Command<MontageWork> = command("record") { _, _ -> host.record() }
    val relink: Command<MontageWork> = command("relink", MISSING, FILE) { v, _ -> relink(missing(v[MISSING]), v[FILE]) }

    /** Toglie il file che manca all'istante [AT]. */
    val removeMissing: Command<MontageWork> = command("remove-missing", MISSING, AT) { v, _ -> step(Edits.removeMissing(project, v[AT], missing(v[MISSING])) ?: return@command) }
}
