package net.maxeo.casadoc.pages

/** L'ordine delle pagine che si preparano: spostarle insieme, duplicarle, tornare indietro. Elenchi nuovi, quelli dati non cambiano. */
object PageOrder {
    /** Le pagine di [chosen] una dopo l'altra, nell'ordine che hanno, davanti a quella che ora sta al posto [before]; la fine è `all.size`. */
    fun <T> gather(all: List<T>, before: Int, chosen: (T) -> Boolean): List<T> {
        val (moved, rest) = all.partition(chosen)
        val at = all.take(before.coerceIn(0, all.size)).count { !chosen(it) }
        return rest.take(at) + moved + rest.drop(at)
    }

    /** Lasciate su [target] trascinando quella al posto [held]: andando avanti si mettono dopo di lei, tornando indietro prima. */
    fun <T> drop(all: List<T>, held: Int, target: Int, chosen: (T) -> Boolean): List<T> = gather(all, if (target > held) target + 1 else target, chosen)

    /** Le copie di quelle di [chosen], tutte insieme dopo l'ultima. */
    fun <T> duplicate(all: List<T>, chosen: (T) -> Boolean, copy: (T) -> T): List<T> {
        val after = all.indexOfLast(chosen) + 1
        return all.take(after) + all.filter(chosen).map(copy) + all.drop(after)
    }

    /** L'elenco com'era [before], senza le pagine [made] da allora; quelle arrivate nel frattempo restano in fondo, e ognuna tiene le regolazioni che ha in [now]. */
    fun <T> back(before: List<T>, now: List<T>, made: Set<String>, id: (T) -> String): List<T> {
        val current = now.associateBy(id)
        val known = before.mapTo(HashSet(), id)
        return before.map { current[id(it)] ?: it } + now.filter { id(it) !in known && id(it) !in made }
    }
}
