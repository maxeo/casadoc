package net.maxeo.casadoc.lock

import net.maxeo.casadoc.ui.Viewer

/**
 * Il blocco come vale per una finestra. In quella mandata a un browser è sempre chiuso, come nel resto di «Dal computer»: chi sblocca il telefono non apre
 * anche a chi guarda da lontano, e da lì non si sblocca.
 */
class WindowLock(private val lock: AppLock, private val viewer: Viewer?) {
    val on get() = lock.on
    val scope get() = lock.scope
    val folders get() = lock.folders
    val engaged get() = if (viewer == null) lock.engaged else lock.on

    /** Qualcuno, da questa finestra, aspetta lo sblocco. */
    val asked get() = if (viewer == null) lock.asked else null

    /** Aspetta lo sblocco se serve; falso se chi usa l'app ci rinuncia, o se da questa finestra non si può. */
    suspend fun ask(): Boolean {
        if (viewer == null) return lock.ask()
        if (lock.on) viewer.refused()
        return !lock.on
    }

    fun giveUp() {
        if (viewer == null) lock.giveUp()
    }

    fun isLocked(id: String) = lock.isLocked(id)
}
