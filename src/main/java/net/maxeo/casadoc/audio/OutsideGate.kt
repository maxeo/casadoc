package net.maxeo.casadoc.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Se notifica, cuffie e widget possono far ripartire o spostare quello che un lettore ha in mano: col blocco chiuso ([engaged]) no, se è
 * protetto. La pausa va sempre. Finché [locked] non ha risposto vale come protetto. Si usa dal thread principale.
 */
class OutsideGate(private val engaged: () -> Boolean, private val locked: suspend (key: String) -> Boolean) {
    private var current: String? = null
    private var free: String? = null

    /** [open] com'era all'ultima risposta: avvisa chi mostra i comandi. */
    val opened = MutableStateFlow(true)

    val open get() = !engaged() || current != null && current == free

    /** Richiede a ogni [revision] (cambia anche quando il blocco si apre o si chiude), e avvisa con [changed]. */
    fun follow(scope: CoroutineScope, keys: Flow<String?>, revision: Flow<Int>, changed: () -> Unit) = scope.launch {
        combine(keys.distinctUntilChanged(), revision) { key, _ -> key }.collectLatest { key ->
            current = key
            free = null
            if (key != null && engaged() && !locked(key)) free = key
            opened.value = open
            changed()
        }
    }

    /** Esegue un comando arrivato da fuori, se si può. */
    inline fun pass(command: () -> Unit) {
        if (open) command()
    }
}
