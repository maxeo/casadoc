package net.maxeo.casadoc.ui.intro

/** Perché si vede la presentazione: è il primo avvio, o la si è chiesta dalle impostazioni. */
enum class IntroMode { FIRST, AGAIN }

/**
 * La presentazione è ancora da vedere? [saved] è quello che si era deciso a un avvio di prima, null se non si è mai deciso; [used] se
 * l'app è già stata aperta con una versione che la presentazione non l'aveva.
 */
fun introPending(saved: Boolean?, used: Boolean): Boolean = saved ?: !used

enum class PermissionState { GIVEN, ASKABLE, BLOCKED }

/**
 * Android non dice se un permesso è stato negato per sempre: [explain] (`shouldShowRequestPermissionRationale`) è falso sia allora sia
 * quando non lo si è mai chiesto. Li distingue [refused]: si è già visto un rifiuto.
 */
fun permissionState(given: Boolean, explain: Boolean, refused: Boolean): PermissionState = when {
    given -> PermissionState.GIVEN
    explain || !refused -> PermissionState.ASKABLE
    else -> PermissionState.BLOCKED
}

/**
 * Un rifiuto arrivato dopo [millis] senza che Android abbia mostrato la richiesta: era già negato per sempre, da un'altra parte dell'app.
 * Chi chiude la richiesta senza rispondere ci mette di più.
 */
fun refusedUnseen(explainBefore: Boolean, explainAfter: Boolean, millis: Long): Boolean = !explainBefore && !explainAfter && millis < 500
