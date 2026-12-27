package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Segnaposto della metà A: come si crea, si apre e si imposta la Cassaforte. */
class VaultFlow(private val model: AppViewModel) {
    var shown by mutableStateOf(false)

    /** Apre se è chiusa, poi fa [then]. */
    fun ensureOpen(then: () -> Unit) {
        if (model.app.vault.open != null) then() else shown = true
    }
}
