@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.Brightness
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.google.common.collect.ImmutableList
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Effect as ClipEffect
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.FileSpan
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.KeepEdits
import net.maxeo.casadoc.video.KeepNow
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairTrack
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.lookAt
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.FramePatch
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.PatchNow
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.ZoneNow
import net.maxeo.casadoc.video.ZoneTimes
import net.maxeo.casadoc.video.at
import net.maxeo.casadoc.video.flattened
import net.maxeo.casadoc.video.textured
import net.maxeo.casadoc.video.visible
import java.io.File
import kotlin.math.abs

/**
 * Dal progetto alla [Composition] di Media3: la stessa per l'anteprima e per l'esportazione, così si vede quello che si avrà.
 * [width]×[height] è la misura del risultato; [stills] dà il fotogramma fermo di un bordo, per dissolvenza e tendina.
 */
internal class Montage(
    whole: VideoProject,
    private val width: Int,
    private val height: Int,
    private val stills: (File, Long, Pose) -> Bitmap?,
    private val clipAudio: (Clip) -> List<AudioProcessor>,
    private val musicAudio: (Sound) -> List<AudioProcessor>,
    private val hdrToSdr: Boolean,
    /** Quanto dura tutto un file: l'anteprima lo vuole sapere prima. */
    private val lengthOf: (File) -> Long,
    /** La forma di un file come si vede, larghezza su altezza; null se non si sa. Quella di un pezzo la dà [Pose.aspect]. */
    private val aspectOf: (File) -> Float?,
    /** Se un file ha l'audio. */
    private val hasAudio: (File) -> Boolean,
    /** L'istante del fotogramma che si vede a un certo istante di un file. */
    private val frameAt: (File, Long) -> Long,
    /** Come si passa da HDR a SDR, se serve: con OpenGL, oppure col decodificatore dove lo shader non c'è. */
    private val toneMap: Int = Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL,
    /** Per l'anteprima, che non può farsi aspettare; esportando invece non si salta niente. */
    private val live: Boolean = false,
    /** I fermi dei bordi non si preparano tutti prima, ma a mano a mano con [tend]: con tante dissolvenze l'attesa e la memoria non finirebbero più. */
    private val edgesLater: Boolean = false,
    /** La disposizione che si sta provando su un pezzo di A o di B, dal suo id: finché c'è si vede al posto della sua. */
    private val trial: (String) -> PairLook? = { null },
    /** Come [trial], per gli effetti. */
    private val effectsTrial: (String) -> List<ClipEffect>? = { null },
    /** Come [trial], per le zone nascoste, dal nome che dà [ZoneEdits.key]. */
    private val zonesTrial: (String) -> List<HiddenZone>? = { null },
    /** Il pezzo di cui si stanno disegnando le zone, che per adesso può non averne: anche lui col nome di [ZoneEdits.key]. */
    private val zoning: String? = null,
    /** Come [trial], per la parte da tenere, coi nomi delle zone. */
    private val keepTrial: (String) -> Keep? = { null },
    /** Del pezzo [zoning] si sta scegliendo la parte da tenere: il resto si vede scurito. */
    private val keeping: Boolean = false,
    /** Mentre si guarda: che cosa può restare fermo. */
    private val watching: LayersEffect.Watching? = null,
    /** Quanti decodificatori del telefono al massimo per quello che sta sopra A. */
    hardware: Int = Int.MAX_VALUE,
) {
    // un progetto salvato da una versione precedente può avere la musica più lunga del video
    private val project = Edits.fit(whole).visible().onFrame()
    private val starts = project.starts
    private val pairStill = PairStill(width, height, stills, aspectOf, lengthOf, project.hiddenFirst, project.fill, strict = !live)

    /**
     * Se il primo pezzo comincia fra due fotogrammi, esportando Media3 (1.9.5) porta a zero il fotogramma ma non l'audio: a velocità normale è un niente, ma a 0,25×
     * l'immagine andrebbe avanti fino a un decimo di secondo, e una zona nascosta resterebbe indietro di un fotogramma rispetto a chi copre, e un ritocco comincerebbe tardi. Il pezzo comincia allora dal fotogramma che si vede lì, e finisce altrettanto prima: dura uguale.
     */
    private fun VideoProject.onFrame(): VideoProject {
        val c = clips.firstOrNull()?.takeIf { !it.still && (it.speed != 1f || it.zones.isNotEmpty() || it.second?.zones?.isNotEmpty() == true || it.patches.isNotEmpty() || zoning != null) && it.start > 0 } ?: return this
        // un filo prima, perché arrotondando il tempo il fotogramma non resti fuori
        val start = (frameAt(c.file, c.start) - EARLY).coerceIn(0, c.start)
        return copy(clips = listOf(c.copy(start = start, end = c.end - (c.start - start))) + clips.drop(1))
    }

    private val decoders = Decoders(hardware)

    private fun aspect(file: File, pose: Pose) = pose.aspect(aspectOf(file))

    private fun aspect(c: Clip) = aspect(c.file, c.pose)

    /** Con «Riempi», se la forma non è già quella del video. */
    private fun filled(c: Clip) = project.fill && aspect(c).let { it != null && abs(it - width.toFloat() / height) > .002f }

    /** I pezzi di A, tagliati dove comincia e finisce quello che hanno sopra. */
    private val pieces = project.flattened()

    /** Le seconde riprese, per id del pezzo: cambiando solo disposizioni e movimenti la composizione resta questa (vedi [relook]). */
    @Volatile private var seconds = tracks(project)

    private fun tracks(p: VideoProject): Map<String, PairTrack> = (p.clips.mapNotNull { c -> c.second?.let { c.id to it } } + p.overlays.map { it.id to it }).toMap()

    /** Anche gli effetti si cambiano senza rifare la composizione. */
    @Volatile private var effects = effects(project)

    private fun effects(p: VideoProject): Map<String, List<ClipEffect>> = (p.clips.map { it.id to it.effects } + p.overlays.map { it.id to it.effects }).toMap()

    private fun effectsOf(c: Clip) = effectsTrial(c.id) ?: effects[c.id] ?: c.effects

    private fun effectsOf(o: Overlay) = effectsTrial(o.id) ?: effects[o.id] ?: o.effects

    /** Anche le zone nascoste, col nome di [ZoneEdits.key]. */
    @Volatile private var zones = zones(whole, first = true)

    /** Le zone di [p]. Un tratto comincia dal fotogramma che si vede al suo inizio, che nel file può stare un bel po' prima; [first]: si legge dai file. */
    private fun zones(p: VideoProject, first: Boolean): Map<String, List<HiddenZone>> {
        fun begun(all: List<HiddenZone>, file: File, still: Boolean, offset: Long) = if (!first || still) all else all.map { z ->
            if (z.start + offset <= 0) z else z.copy(start = minOf(z.start, frameAt(file, z.start + offset) - offset))
        }
        return (p.clips.flatMap { c -> listOfNotNull(c.id to begun(c.zones, c.file, c.still, 0), c.second?.let { ZoneEdits.key(c.id, true) to begun(it.zones, it.file, c.still, it.offset) }) } +
            p.overlays.map { it.id to begun(it.zones, it.file, it.still, 0) }).filter { it.second.isNotEmpty() }.toMap()
    }

    /** Anche la parte da tenere di ogni ripresa, con gli stessi nomi. */
    @Volatile private var keeps = KeepEdits.all(whole)

    private fun keepOf(key: String) = keepTrial(key) ?: keeps[key]

    /** Se della ripresa [key] si tiene solo una parte, o la si sta scegliendo. */
    private fun kept(key: String) = keeps[key] != null || keeping && zoning == key

    private fun keepNow(key: String, time: Long): KeepNow? = keepOf(key)?.at(time)

    private val leading = whole.clips.firstOrNull()

    /** Le zone che valgono adesso. Il primo pezzo può cominciare un filo prima ([onFrame]), e loro con lui. */
    private fun zonesOf(key: String): List<HiddenZone> {
        val all = zonesTrial(key) ?: zones[key].orEmpty()
        val now = project.clips.firstOrNull()
        return if (all.isEmpty() || leading == null || now == null || key != leading.id && key != ZoneEdits.key(leading.id, true)) all
        else ZoneEdits.stretched(all, leading.start, leading.end, now.start, now.end)
    }

    /** Se nel pezzo [key] vanno disegnate: anche quando non ce ne sono ancora, se se ne sta facendo una. */
    private fun zoned(key: String) = zones[key] != null || zoning == key

    /** Le zone sui fotogrammi che nel file stanno a [times], di un pezzo che ne fa vedere il tratto da [from] a [until]. */
    private fun covering(key: String, times: List<Long>, from: Long, until: Long) = zonesOf(key).let { all -> times.flatMap { ZoneTimes.on(all, it, from, until) }.distinct() }

    /** I ritocchi di un pezzo a [time] del suo file, già bucati dalle zone che valgono adesso. */
    private fun patched(key: String, patches: List<FramePatch>, time: Long, from: Long, until: Long): List<PatchNow> = PatchEdits.shown(patches, zonesOf(key), time, from, until)

    /** [c] con le zone e la parte da tenere che valgono adesso. */
    private fun covered(c: Clip) = c.copy(zones = zonesOf(c.id), keep = keepOf(c.id), second = c.second?.let { s -> ZoneEdits.key(c.id, true).let { s.copy(zones = zonesOf(it), keep = keepOf(it)) } })

    /**
     * I fermi dei bordi, per l'anteprima: si rifanno se cambiano la disposizione o gli effetti del loro pezzo. Si vede entro [half] dal taglio [cut],
     * coi tempi del montaggio.
     */
    private inner class Edge(val clip: Clip, val at: Long, val cut: Long, val half: Long, val on: () -> List<ClipEffect>) {
        private var drawn = on()
        private var hidden = covered(clip)

        /** Letto, anche se dal file non è venuto niente. */
        @Volatile var ready = false
            private set
        @Volatile var image: Bitmap? = null
            private set

        /** Cresce a ogni immagine nuova: chi disegna rilegge solo questa. */
        @Volatile var version = 0
            private set

        init {
            if (live && !edgesLater) renew()
        }

        val stale get() = ready && (uncovered || clip.second != null || covered(clip).keep != hidden.keep || (drawn.textured || on().textured) && drawn != on())

        /** Le zone nascoste sono cambiate: quello che era coperto può non esserlo più. */
        private val uncovered get() = covered(clip).let { it.zones != hidden.zones || it.second?.zones != hidden.second?.zones }

        private fun draw(): Bitmap? {
            drawn = on()
            hidden = covered(clip)
            return pairStill.of(hidden.copy(second = (seconds[clip.id] as SecondView?)?.copy(zones = hidden.second?.zones.orEmpty(), keep = hidden.second?.keep)), at, drawn)
        }

        /** Finché non è rifatto si resta senza: mai con le zone di prima. */
        fun hide() {
            if (!uncovered) return
            image = null
            version++
        }

        fun renew() {
            image = draw()
            ready = true
            version++
        }

        /** Lascia andare la memoria; quello che è già sullo schermo resta. */
        fun drop() {
            image = null
            ready = false
        }
    }

    private val edges = ArrayList<Edge>()

    /** Ci sono bordi da tenere pronti con [tend]. */
    val tended get() = edgesLater && edges.isNotEmpty()

    /** Che cosa ha fatto [tend]. */
    enum class Tended { NOTHING, READY, SHOWN }

    /**
     * Legge il fermo che manca più vicino ad [at], fra quelli dei [NEAR] tagli intorno, e lascia andare i più lontani; uno per volta, così chi chiama può
     * intanto essersi spostato. [Tended.SHOWN] se serve proprio ad [at]. Legge dai file: non sul thread principale.
     */
    fun tend(at: Long, only: Boolean = false): Tended {
        if (left) return Tended.NOTHING
        val near = edges.map { it.cut }.distinct().sortedBy { abs(it - at) }.take(NEAR).toSet()
        for (e in edges) if (e.ready && e.cut !in near) e.drop()
        val next = edges.filter { !it.ready && it.cut in near && (!only || abs(it.cut - at) <= it.half) }.minByOrNull { abs(it.cut - at) } ?: return Tended.NOTHING
        next.renew()
        return if (abs(next.cut - at) <= next.half) Tended.SHOWN else Tended.READY
    }

    @Volatile private var left = false

    /**
     * Non si guarda più: lascia andare i fermi. Un lettore chiuso resta in memoria con la sua composizione, perché Media3 (1.9.5) non toglie l'ascoltatore
     * che ha messo nello Spatializer di Android; almeno così non si porta dietro le immagini.
     */
    fun leave() {
        left = true
        for (e in edges) e.drop()
    }

    /** Prende da [next], uguale a questo in tutto il resto, le disposizioni, i movimenti e gli effetti. I fermi restano quelli di prima fino a [renewEdges]. */
    fun relook(next: VideoProject) {
        val changed = tracks(next.visible())
        seconds = seconds.mapValues { (id, track) -> changed[id]?.let { track.with(it.look, it.moves) } ?: track }
        effects = effects(next)
        zones = zones(next, first = false)
        keeps = KeepEdits.all(next)
        for (e in edges) e.hide()
    }

    /** Rifà i fermi che possono essere cambiati; false se non ce ne sono. Legge dai file: non sul thread principale. */
    fun renewEdges(): Boolean {
        val stale = edges.filter { it.stale }
        for (e in stale) e.renew()
        return stale.isNotEmpty()
    }

    fun build(): Composition {
        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences += EditedMediaItemSequence.Builder(pieces.map { main(it.index, it.clip, it.overs) }).experimentalSetForceAudioTrack(true).build()
        project.clips.forEachIndexed { i, c -> if (apart(i)) sequences += audio(listOf(Heard(c.file, starts[i], c, clipAudio(c)))) }
        sequences += others()
        return Composition.Builder(sequences).apply {
            // il suono finito, mescolato: dopo tutto il resto, e nel tempo del montaggio
            if (project.fadeIn > 0 || project.fadeOut > 0) setEffects(Effects(listOf(fadedSound()), emptyList()))
            if (hdrToSdr) setHdrMode(toneMap)
        }.build()
    }

    /** Quello che si sente sopra A. Una sequenza per traccia: ognuna ha il suo lettore, e in una traccia i pezzi non si sovrappongono mai. */
    private fun others(): List<EditedMediaItemSequence> =
        project.overlays.filter { !it.still && !it.sound.muted && it.at < project.length && hasAudio(it.file) }.groupBy { it.track }.toSortedMap().values.map { all -> audio(all.map { o ->
            // quello che avanza oltre la fine di A non si sente
            Heard(o.file, o.at, o.copy(end = minOf(o.end, o.fileAt(project.length - o.at))), clipAudio(Clip(o.id, o.file, o.start, o.end, sound = o.sound)))
        }) } + project.sounds.groupBy { it.track }.toSortedMap().values.map { all -> audio(all.map { Heard(it.file, it.at, it, musicAudio(it)) }) }

    /** Solo quello che si sente, senza disegnare niente; [last] riceve il suono finito. Può finire prima del montaggio, se in fondo c'è silenzio. */
    fun sound(last: AudioProcessor): Composition {
        val own = project.clips.mapIndexedNotNull { i, c -> if (c.still || c.sound.muted || !hasAudio(c.file)) null else Heard(c.file, starts[i], c, clipAudio(c)) }
        val finished = listOfNotNull(fadedSound().takeIf { project.fadeIn > 0 || project.fadeOut > 0 }, last)
        return Composition.Builder((if (own.isEmpty()) emptyList() else listOf(audio(own))) + others()).setEffects(Effects(finished, emptyList())).build()
    }

    private fun fadedSound() = FadeProcessor(project.length, project.fadeIn, project.fadeOut)

    /**
     * L'immagine che compare dal nero e ci ritorna, nel pezzo da [from] per [length]: l'ultimo passaggio di tutti, sopra le tracce e le scritte.
     * Null se il pezzo sta tutto in mezzo.
     */
    private fun faded(from: Long, length: Long): Effect? {
        val total = project.length
        val (head, tail) = Fades.fit(total, project.fadeIn, project.fadeOut)
        if (!(head > 0 && from < head) && !(tail > 0 && from + length > total - tail)) return null
        return RgbMatrix { time, _ ->
            val level = Fades.level(time, total, head, tail, PairStill.FRAME)
            floatArrayOf(level, 0f, 0f, 0f, 0f, level, 0f, 0f, 0f, 0f, level, 0f, 0f, 0f, 0f, 1f)
        }
    }

    /**
     * L'audio del pezzo [i] sta in una traccia sua: il pezzo è tagliato per quello che ha sopra, ma il suono si lavora di seguito, se no al taglio
     * la riduzione del rumore ripartirebbe da capo, e così chi stira il suono.
     */
    private fun apart(i: Int) = project.clips[i].let { (it.sound != ClipSound() || it.speed != 1f) && !it.sound.muted && !it.still && pieces.count { p -> p.index == i } > 1 && hasAudio(it.file) }

    /** Esportando il suono di ogni pezzo dura quanto deve; l'anteprima ha i suoi tempi. */
    private fun exact(length: Long): List<AudioProcessor> = if (live) emptyList() else listOf(ExactSound.Span(length))

    /** Un audio da solo, da [at] nel montaggio. */
    private class Heard(val file: File, val at: Long, val span: FileSpan, val processors: List<AudioProcessor>)

    /** Gli audio di una traccia, coi vuoti fra l'uno e l'altro. */
    private fun audio(all: List<Heard>): EditedMediaItemSequence {
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var done = 0L
        for (h in all.sortedBy { it.at }) {
            if (h.at > done) b.addGap(h.at - done)
            val item = MediaItem.Builder().setUri(Uri.fromFile(h.file))
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(h.span.start).setEndPositionUs(h.span.end).build()).build()
            b.addItem(EditedMediaItem.Builder(item).setDurationUs(lengthOf(h.file).coerceAtLeast(h.span.end)).setRemoveVideo(true).apply { if (h.span.speed != 1f) setSpeed(Paced.constant(h.span.speed)) }
                .setEffects(Effects(Paced.tone(h.span.speed) + h.processors + exact(h.span.length), emptyList())).build())
            done = h.at + h.span.length
        }
        // partendo da oltre la fine di una traccia il lettore resta in caricamento per sempre: nell'anteprima arrivano tutte in fondo
        if (live && done < project.length) b.addGap(project.length - done)
        return b.build()
    }

    private fun item(c: Clip, file: File, start: Long, end: Long): EditedMediaItem.Builder {
        val m = MediaItem.Builder().setUri(Uri.fromFile(file))
        return if (c.still) {
            m.setImageDurationMs((end - start) / 1000)
            EditedMediaItem.Builder(m.build()).setDurationUs(end - start).setFrameRate(30)
        } else {
            m.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(start).setEndPositionUs(end).build())
            EditedMediaItem.Builder(m.build()).setDurationUs(lengthOf(file).coerceAtLeast(end))
        }
    }

    /** Il pezzo [i], o la sua parte [piece] se sopra ci sono [overs]: quello che si vede di A non cambia, e loro si disegnano alla fine. */
    private fun main(i: Int, piece: Clip, overs: List<Overlay>): EditedMediaItem {
        val c = project.clips[i]
        val looks = ClipLooks(project, i, ::effectsOf)
        val video = ArrayList<Effect>()
        val at = starts[i] + c.elapsedAt(piece.start)
        // da qui in poi il tempo è quello del montaggio
        if (c.speed != 1f) video += Paced.video(at, c.speed, thin = !live)
        // prima di tutto: da qui in poi l'immagine è dritta
        video += posed(c.pose)
        video += fit()
        val elapsed = local(i)
        // il ritocco fa parte della ripresa: sotto le zone, che se no scoprirebbe
        if (c.patches.isNotEmpty()) video += PatchEffect(aspect(c), c.pose, strict = !live) { time -> patched(c.id, c.patches, c.fileAt(elapsed(time)), c.start, c.end) }
        // appena si sa dov'è l'immagine: niente di quello che segue deve vedere che cosa c'è sotto
        if (zoned(c.id)) video += ZoneEffect(aspect(c), { !live || watching?.playing?.invoke() == true }) { times -> covering(c.id, StaleFrames.passed(times.map { c.fileAt(elapsed(it)) }, c.speed), c.start, c.end) }
        val track = c.framing
        val pair = pairLook(i, c)
        val place = pair?.let { PlaceEffect(aspect(c), 0, it, seeThrough = keyed(i, c, it), fill = project.fill) } ?: track?.let { PlaceEffect(aspect(c), framingAt = { t -> it.at(c.fileAt(elapsed(t))) }) }
            ?: if (filled(c)) PlaceEffect(aspect(c), fill = true) else null
        val hidden = project.hiddenFirst
        val kept = kept(c.id)
        if (place == null && !hidden && !kept) video += cross(i, looks, LookEffect.Part.ALL)
        else {
            video += LookEffect(looks, null, null, LookEffect.Part.COLORS, c.still, aspect = aspect(c), onTop = { t -> pair?.invoke(t)?.front == 0 }, local = elapsed)
            // sopra la seconda ripresa resta trasparente; da sola, su A, sotto non c'è niente
            if (kept) video += KeepEffect(aspect(c), if (keeping) KeepEffect.Outside.DIM else if (c.second != null) KeepEffect.Outside.CLEAR else KeepEffect.Outside.BLACK, strict = !live) { t -> keepNow(c.id, c.fileAt(elapsed(t))) }
            if (hidden) video += Brightness(-1f)
            if (place != null) video += place
            if (c.second != null) video += under(i, c, looks)
            if (looks.crosses) video += cross(i, looks, LookEffect.Part.CROSS)
        }
        // l'immagine già inquadrata, o già composta, riempie il fotogramma, bande comprese
        if (overs.isNotEmpty()) video += LayersEffect(overs.map { o -> layer(o, if (place == null && Tracks.restsOnFirst(project, o)) aspect(c) else null) }, watching)
        titles(i, at, piece.length)?.let { video += it }
        // la dissolvenza agli estremi copre tutto: resta l'ultima
        faded(at, piece.length)?.let { video += it }
        val sound = if (apart(i)) piece.copy(sound = ClipSound(muted = true)) else piece
        return item(piece, piece.file, piece.start, piece.end).setEffects(Effects(Paced.audio(c.speed) + clipAudio(sound) + exact(piece.length), video)).build()
    }

    private val ClipLooks.crosses get() = opening?.usesStill == true || closing?.usesStill == true

    /** Dissolvenza e tendina: coi fotogrammi fermi dei bordi vicini, come si vedono nel montaggio. */
    private fun cross(i: Int, looks: ClipLooks, part: LookEffect.Part): LookEffect {
        val before = if (looks.opening?.usesStill == true) project.clips[i - 1].let { edge(i, it, it.end - PairStill.FRAME, looks::effectsBefore) } else null
        val after = if (looks.closing?.usesStill == true) project.clips[i + 1].let { edge(i + 1, it, it.start, looks::effectsAfter) } else null
        return LookEffect(looks, before?.let(::still), after?.let(::still), part, part == LookEffect.Part.ALL && project.clips[i].still, { (before?.version ?: 0) + (after?.version ?: 0) },
            aspect(project.clips[i]), local = local(i))
    }

    /** L'anteprima prepara i fermi prima, per non fermarsi a leggerli; esportando si leggono al momento, e non restano in memoria. */
    private fun still(e: Edge): () -> Bitmap? = if (live) ({ e.image }) else ({ pairStill.of(covered(e.clip), e.at, e.on()) })

    /** Il fermo di [c] per il taglio prima del pezzo [index]. */
    private fun edge(index: Int, c: Clip, at: Long, on: () -> List<ClipEffect>) =
        Edge(c, at, starts[index], ClipLooks.half(project, index, checkNotNull(project.clips[index].transition)), on).also { if (live) edges += it }

    /** La disposizione del pezzo a ogni istante del montaggio; dove la seconda ripresa manca si vede solo la prima. Null se è una ripresa sola. */
    private fun pairLook(i: Int, c: Clip): ((Long) -> PairLook)? {
        val s = c.second ?: return null
        val span = checkNotNull(SecondSpan.of(c, otherLength(c, s)))
        val elapsed = local(i)
        return { time ->
            val at = c.fileAt(elapsed(time))
            val look = trial(c.id) ?: (seconds[c.id] ?: s).lookAt(at)
            if (span.missing(at - c.start)) look.copy(layout = PairLayout.FIRST) else look
        }
    }

    /** Quando alla ripresa davanti si toglie un colore, o se ne tiene solo una parte, e da lì si vede l'altra. */
    private fun keyed(i: Int, c: Clip, look: (Long) -> PairLook): (Long) -> Boolean {
        val elapsed = local(i)
        return { time ->
            val front = look(time).front
            front != null && (kept(ZoneEdits.key(c.id, front == 1)) || (c.second?.effects.takeIf { front == 1 } ?: effectsOf(c)).keyed(c.fileAt(elapsed(time))))
        }
    }

    private fun keyed(o: Overlay, look: (Long) -> PairLook): (Long) -> Boolean = { time -> look(time).front == 1 && (kept(o.id) || effectsOf(o).keyed(o.fileAt(time - o.at))) }

    private fun List<ClipEffect>.keyed(time: Long) = at(time).any { it.kind == EffectKind.KEY }

    /** Il pezzo [o] sopra quello che c'è già, che ha la forma [below] (null: tutto il video), coi suoi effetti: le transizioni di A non lo toccano. */
    private fun layer(o: Overlay, below: Float?): LayersEffect.Layer {
        val look: (Long) -> PairLook = { time -> trial(o.id) ?: (seconds[o.id] ?: o).lookAt(o.fileAt(time - o.at)) }
        val keyed = keyed(o, look)
        val own = ClipLooks(VideoProject("", "", listOf(Clip(o.id, o.file, o.start, o.end, speed = o.speed))), 0) { effectsOf(o) }
        val shot = second(o.file, o.pose, own, { it - o.at }, look, o.still, keyed, watching, if (zoned(o.id)) ({ times -> covering(o.id, times, o.start, o.end) }) else null,
            if (o.patches.isEmpty()) null else ({ time -> patched(o.id, o.patches, time, o.start, o.end) }), if (kept(o.id)) ({ at -> keepNow(o.id, at) }) else null) { time -> o.fileAt(time - o.at).coerceIn(o.start, maxOf(o.start, o.end - PairStill.FRAME)) }
        val geometry = PairGeometry(width.toFloat() / height)
        return LayersEffect.Layer(o.at, o.until, PlaceEffect(below, 0, look, seeThrough = keyed, fill = project.fill), shot, covers = { look(it).layout == PairLayout.SECOND && !keyed(it) }) { time ->
            geometry.slot(look(time), 1)?.let { (it.right - it.left) * (it.bottom - it.top) } ?: 0f
        }
    }

    /** Prima gli effetti, poi la parte da tenere ([keep], dall'istante del suo file) e il posto con la forma, la sfumatura e l'opacità. */
    private fun second(file: File, pose: Pose, looks: ClipLooks, elapsed: (Long) -> Long, look: (Long) -> PairLook, still: Boolean, keyed: (Long) -> Boolean, watching: LayersEffect.Watching?,
        zones: ((List<Long>) -> List<ZoneNow>)?, patches: ((Long) -> List<PatchNow>)?, keep: ((Long) -> KeepNow?)?, timeAt: (Long) -> Long): SecondEffect {
        val geometry = PairGeometry(width.toFloat() / height)
        val shape = aspect(file, pose)
        // la forma va dove dice il fotogramma che si vede: fra lui e l'istante del montaggio può mancarne quasi uno intero
        var shown: Long? = null
        return SecondEffect(file, shape, listOfNotNull(
            LookEffect(looks, null, null, LookEffect.Part.COLORS, aspect = shape, onTop = { t -> look(t).front == 1 }, local = elapsed),
            keep?.let { KeepEffect(shape, KeepEffect.Outside.CLEAR, strict = !live) { time -> it(shown ?: timeAt(time)) } },
            PlaceEffect(shape, 1, look, seeThrough = keyed, fill = project.fill),
        ), live, decoders, still, watching, over = { time -> look(time).front == 1 && keyed(time) }, pose = pose, zones = zones, patches = patches, showing = { shown = it }) { time ->
            if (geometry.slot(look(time), 1) == null) null else timeAt(time)
        }
    }

    /** Quanto dura il file dell'altra ripresa; quella di una foto non ha una durata. */
    private fun otherLength(c: Clip, s: SecondView) = if (c.still) 0 else lengthOf(s.file)

    /** La seconda ripresa disegnata sotto la prima; dove il suo file non arriva resta il fotogramma più vicino. */
    private fun under(i: Int, c: Clip, looks: ClipLooks): SecondEffect {
        val s = checkNotNull(c.second)
        val span = checkNotNull(SecondSpan.of(c, otherLength(c, s)))
        val elapsed = local(i)
        val look = checkNotNull(pairLook(i, c))
        val own = s.effects?.let { effects -> ClipLooks(project, i) { if (it.id == c.id) effects else it.effects } } ?: looks
        return second(s.file, s.pose ?: c.pose, own, elapsed, look, still = c.still, keyed(i, c, look), null,
            ZoneEdits.key(c.id, true).takeIf(::zoned)?.let { key -> { times -> covering(key, times.map { it - s.offset }, c.start, c.end) } }, null,
            ZoneEdits.key(c.id, true).takeIf(::kept)?.let { key -> { at -> keepNow(key, at - s.offset) } }) { time -> (c.fileAt(elapsed(time)) + s.offset).coerceIn(span.from, maxOf(span.from, span.to - PairStill.FRAME)) }
    }

    /**
     * Il tempo che arriva agli effetti del pezzo [i], portato all'istante dall'inizio del pezzo. Media3 dà agli effetti il tempo del montaggio,
     * sia esportando sia nell'anteprima (provato su Media3 1.9.5).
     */
    private fun local(i: Int): (Long) -> Long {
        val from = starts[i]
        return { it - from }
    }

    /** Il giro in senso orario (Media3 gira al contrario) e poi lo specchio: due passaggi, che Media3 unisce in uno. */
    private fun posed(pose: Pose): List<Effect> = listOfNotNull(
        if (pose.turn == 0) null else ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - pose.turn).build(),
        if (!pose.mirror) null else ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build(),
    )

    private fun fit(): Presentation = Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)

    /** I testi che si vedono da [from], per [length], nel pezzo [i]. */
    private fun titles(i: Int, from: Long, length: Long): Effect? {
        val to = from + length
        val shown = project.titles.filter { it.end > from && it.start < to }
        if (shown.isEmpty()) return null
        return OverlayEffect(ImmutableList.of<androidx.media3.effect.TextureOverlay>(TitleOverlay(shown, starts[i], width, height, local(i))))
    }

    companion object {
        /** Intorno a quanti tagli si tengono pronti i fermi: ognuno occupa quanto un fotogramma intero dell'anteprima. */
        const val NEAR = 6

        private const val EARLY = 10L
    }
}
