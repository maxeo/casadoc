package net.maxeo.casadoc.camera

import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairCapture
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.during
import java.io.File
import kotlin.math.abs

/**
 * Nel secondo video cerchiamo t + offset: se è partito dopo, l'offset è negativo. [starts] dice dove cade il primo fotogramma in ognuno dei
 * due file: nel primo c'è anche l'audio, che comincia un po' prima delle immagini.
 */
internal fun secondOffset(firstNs: Long, secondNs: Long, starts: List<Long> = emptyList()): Long =
    (if (firstNs > 0 && secondNs > 0) (firstNs - secondNs) / 1_000 else 0) + starts.getOrElse(1) { 0L } - starts.getOrElse(0) { 0L }

/**
 * Un'accensione della seconda fotocamera, col primo e l'ultimo fotogramma sull'orologio del sensore. [start] è dove cade il primo nel suo
 * file e [length] quanto dura: se l'encoder era indietro, gli ultimi fotogrammi non ci sono. [fromStart] e [toEnd] dicono se era accesa quando la ripresa è cominciata e quando è finita.
 */
internal data class SecondShot(
    val file: File, val firstNs: Long, val lastNs: Long, val start: Long = 0, val fromStart: Boolean = false, val toEnd: Boolean = false,
    val length: Long = Long.MAX_VALUE, val pauses: Pauses = Pauses(),
)

internal const val SHORTEST_SHOT_NS = 500_000_000L

internal fun longEnough(firstNs: Long, lastNs: Long, pauses: Pauses = Pauses()) =
    firstNs > 0 && pauses.recorded(lastNs) - pauses.recorded(firstNs) >= SHORTEST_SHOT_NS

/** Quanto possono allontanarsi i due filmati, in microsecondi, prima di dover tagliare: meno di un fotogramma. */
private const val DRIFT = 15_000L

private class Span(val from: Long, var to: Long, val shot: SecondShot)

/**
 * La prima ripresa divisa in pezzi contigui dello stesso file: quelli con la seconda accesa e quelli senza. [end] e [start] sono la fine e il
 * primo fotogramma nel suo file, [firstNs] quel fotogramma sull'orologio del sensore, [pauses] le pause di quel file.
 */
internal fun recordedClips(
    file: File, end: Long, firstNs: Long, start: Long, effect: EffectKind?, look: PairLook, capture: PairCapture?, shots: List<SecondShot>,
    pauses: Pauses = Pauses(),
): List<Clip> {
    // Prima del suo primo fotogramma il video sarebbe nero.
    val begin = start.takeIf { it in 0 until end } ?: 0
    fun piece(from: Long, to: Long, second: SecondView? = null) = Clip(VideoProjects.newId(), file, from, to, second = second,
        effects = if (effect == null) emptyList() else listOf(Effect(effect, from, to)))

    val spans = ArrayList<Span>()
    if (firstNs > 0) for (shot in shots.filter { longEnough(it.firstNs, it.lastNs, it.pauses) }.sortedBy { it.firstNs }) {
        fun at(ns: Long) = begin + (pauses.recorded(ns) - firstNs) / 1_000
        // Le due fotocamere non partono e non si fermano mai insieme: ai bordi della ripresa il suo fotogramma resta fermo.
        val from = at(shot.firstNs).takeIf { it - begin >= if (shot.fromStart) SecondSpan.HOLD else Edits.SHORTEST } ?: begin
        val last = minOf(at(shot.lastNs), at(shot.firstNs) + (shot.length - shot.start).coerceAtMost(end))
        val to = last.takeIf { end - it >= if (shot.toEnd) SecondSpan.HOLD else Edits.SHORTEST } ?: end
        if (to - from < Edits.SHORTEST) continue
        spans.lastOrNull()?.let { if (from - it.to < Edits.SHORTEST) it.to = from }
        spans += Span(from, to, shot)
    }
    if (spans.isEmpty()) return listOf(piece(begin, end))

    val moves = SecondView(file, 0, capture?.initial ?: look, capture?.moves(begin, end).orEmpty())
    val clips = ArrayList<Clip>()
    var at = begin
    for (span in spans) {
        if (span.from > at) clips += piece(at, span.from)
        val shot = span.shot
        val starts = listOf(begin, shot.start)
        fun offset(ns: Long) = secondOffset(firstNs, shot.firstNs, starts) + (shot.pauses.recorded(ns) - pauses.recorded(ns)) / 1_000
        fun add(from: Long, to: Long, offset: Long) { clips += piece(from, to, moves.during(from, to).copy(file = shot.file, offset = offset)) }
        // a ogni pausa i due registratori si fermano e ripartono a qualche millisecondo di distanza
        var from = span.from
        var offset = offset(shot.firstNs)
        for (ns in shot.pauses.resumes) {
            val next = offset(ns)
            val cut = begin + (pauses.recorded(ns) - firstNs) / 1_000
            if (abs(next - offset) < DRIFT || cut - from < Edits.SHORTEST || span.to - cut < Edits.SHORTEST) continue
            add(from, cut, offset)
            from = cut
            offset = next
        }
        add(from, span.to, offset)
        at = span.to
    }
    if (at < end) clips += piece(at, end)
    return clips
}
