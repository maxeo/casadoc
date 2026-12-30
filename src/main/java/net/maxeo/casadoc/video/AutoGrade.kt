package net.maxeo.casadoc.video

import net.maxeo.casadoc.photoedit.AutoLight
import net.maxeo.casadoc.photoedit.Light

/** «Migliora» su un pezzo del montaggio: la stessa luce per tutto il pezzo, dentro il colore che c'è già. */
object AutoGrade {
    /** Se nel pezzo la luce è già regolata, a mano o da prima. */
    fun toned(effects: List<Effect>) = effects.any { e ->
        e.kind == EffectKind.GRADE && e.grade.any { g -> g.strength > 0 && (g.adjustment as? Light)?.let(AutoLight::toned) == true }
    }

    /**
     * [effects] con [light] da [start] a [end], tempi del file. Il colore già scelto resta: la luce si aggiunge in fondo alle sue
     * regolazioni (o ne prende i soli quattro cursori, se c'erano solo saturazione e calore), e dove non c'era niente se ne mette una.
     */
    fun improved(effects: List<Effect>, start: Long, end: Long, light: Light): List<Effect> {
        fun Effect.lit(): Effect {
            val at = grade.indexOfFirst { it.adjustment is Light }
            if (at < 0) return copy(grade = grade + Graded(light))
            val old = grade[at].adjustment as Light
            return copy(grade = grade.toMutableList().also {
                it[at] = it[at].copy(adjustment = light.copy(saturation = old.saturation, warmth = old.warmth))
            })
        }

        val colored = effects.filter { it.kind == EffectKind.GRADE && it.start < end && it.end > start }.sortedBy { it.start }
        val gaps = ArrayList<Effect>()
        var from = start
        for (e in colored + Effect(EffectKind.GRADE, end, end)) {
            if (e.start > from) gaps += Effect(EffectKind.GRADE, from, minOf(e.start, end), grade = listOf(Graded(light)))
            from = maxOf(from, e.end)
        }
        return effects.map { if (colored.any { c -> c === it }) it.lit() else it } + gaps
    }
}
