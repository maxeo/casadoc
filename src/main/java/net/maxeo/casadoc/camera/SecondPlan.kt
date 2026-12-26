package net.maxeo.casadoc.camera

/** La seconda fotocamera: spenta ma pronta, accesa, i due passaggi, oppure non disponibile. */
internal enum class Second { GONE, OFF, STARTING, ON, STOPPING }

internal class SecondState {
    var now = Second.GONE
        private set

    fun reset(next: Second) { now = next }

    fun move(next: Second): Boolean {
        val allowed = when (next) {
            Second.STARTING -> now == Second.OFF
            // in anteprima non c'è un file da preparare: si accende e si spegne in un passo solo
            Second.ON -> now == Second.STARTING || now == Second.OFF
            Second.STOPPING -> now == Second.ON || now == Second.STARTING
            Second.OFF -> now != Second.GONE && now != Second.OFF
            Second.GONE -> now != Second.GONE
        }
        if (allowed) now = next
        return allowed
    }
}

/** Le fotocamere di [duo] con [main] per prima; null se [main] non può stare in quella coppia. */
internal fun CameraPlan.together(main: Lens, duo: Duo): List<Lens>? {
    val lenses = pairs[duo] ?: return null
    return when {
        main in lenses -> listOf(main) + (lenses - main)
        // la fotocamera di dietro intera, con accanto il suo teleobiettivo: accenderlo non cambia l'inquadratura
        duo == Duo.WIDE_TELE && main.physical == null && main.id == lenses[1].id -> listOf(main, lenses[1])
        else -> null
    }
}

internal fun CameraPlan.standby(main: Lens, preferred: Duo?, excluded: Set<Duo>): Pair<Duo, List<Lens>>? =
    (listOfNotNull(preferred) + pairs.keys).distinct().filter { it !in excluded }
        .firstNotNullOfOrNull { duo -> together(main, duo)?.let { duo to it } }

/** Una qualità della prima fotocamera, con quella che avrebbe la seconda; [second] è null se a questa qualità se ne usa una sola. */
internal data class QualityChoice(val quality: Quality, val second: Quality?)

/** [accepted] sono le qualità su cui il telefono non ha detto di no. Da sole non bastano: ogni fotocamera deve saper registrare la sua. */
internal fun qualityChoices(main: Lens, lenses: List<Lens>, accepted: Set<Quality>?): List<QualityChoice> {
    val both = if (lenses.size < 2) emptyList() else qualitiesFor(lenses).filter { accepted == null || it in accepted }
    return main.qualities.map { QualityChoice(it, if (it in both) tracksFor(lenses, it)[1] else null) }
}

/** La qualità da proporre a chi vuole due fotocamere e ne ha scelta una che ne permette una sola. */
internal fun bestForTwo(choices: List<QualityChoice>, quality: Quality): Quality? =
    choices.filter { it.second != null }.map { it.quality }.maxWithOrNull(compareBy({ it.fps == quality.fps }, Quality::height, Quality::fps))

internal fun Quality.size() = when (height) {
    2160 -> "4K"
    720 -> "HD"
    else -> "Full HD"
}

/** Come chiamare due qualità messe a confronto: i fotogrammi al secondo si dicono solo se la misura è la stessa. */
internal fun qualityNames(a: Quality, b: Quality): Pair<String, String> =
    if (a.height != b.height) a.size() to b.size() else "${a.size()} · ${a.fps}" to "${b.size()} · ${b.fps}"
