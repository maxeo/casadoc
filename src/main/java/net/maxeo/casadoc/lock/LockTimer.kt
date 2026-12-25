package net.maxeo.casadoc.lock

/** Che cosa è bloccato: niente, l'app intera, «Documenti», o alcune sue cartelle con quello che contengono. */
enum class LockScope { OFF, APP, DOCUMENTS, FOLDERS }

/**
 * Se una voce è fra quelle protette. [place] sono le cartelle in cui sta (`Library.placeOf`): null se non si riesce a dire, e allora la si
 * protegge.
 */
fun covers(scope: LockScope, folders: Set<String>, place: List<String>?): Boolean = when (scope) {
    LockScope.OFF -> false
    LockScope.APP, LockScope.DOCUMENTS -> true
    LockScope.FOLDERS -> place == null || place.any { it in folders }
}

/**
 * Quando il blocco si richiude. I tempi sono di `elapsedRealtime`, che va avanti anche col telefono addormentato e non si sposta cambiando
 * l'ora. Nasce chiuso: un'app appena avviata chiede sempre.
 */
class LockTimer(private val now: () -> Long) {
    var open = false
        private set
    private var left: Long? = null
    private var allowed = 0L

    /** L'app non si vede più; dà fra quanto si chiude, null se lo è già. */
    fun leave(delay: Long): Long? {
        if (!open) return null
        // chi esce dal video in miniatura era già fuori
        if (left == null) {
            left = now()
            allowed = delay
        }
        return check()
    }

    /** L'app si rivede. */
    fun enter() {
        check()
        left = null
    }

    /** Chiude se è ora; altrimenti dà quanto manca. */
    fun check(): Long? {
        val since = left ?: return null
        val remaining = since + allowed - now()
        if (remaining > 0) return remaining
        close()
        return null
    }

    /**
     * Sbloccato. Se l'app è ancora dietro la richiesta di Android ([behind]) ha [GRACE] per tornare davanti: se no, col blocco immediato, si
     * richiuderebbe all'istante e la richiesta non finirebbe mai.
     */
    fun unlock(behind: Boolean, delay: Long) {
        open = true
        left = if (behind) now() else null
        allowed = maxOf(delay, GRACE)
    }

    fun close() {
        open = false
        left = null
    }

    companion object {
        const val GRACE = 10_000L
    }
}
