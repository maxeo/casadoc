package net.maxeo.casadoc.developer

import android.os.Handler
import android.os.Looper
import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel

/** La chiusura provocata dalle opzioni sviluppatore: nel registro si riconosce dal nome, che R8 altrimenti fonde con quello di un'altra eccezione. */
@Keep
class DeliberateCrash : RuntimeException()

/** Le prove che fermano l'app, dopo aver messo al sicuro quello che si stava salvando. */
object Trials {
    /** Aspetta i salvataggi in corso; falso se c'è un lavoro lungo da non interrompere. */
    suspend fun settle(model: AppViewModel): Boolean {
        val app = model.app
        fun busy() = model.work != null || model.studio.copying != null || app.files.state.value != null || app.recordings.state.value != null || app.speechExport.state.value != null
        if (busy()) return false
        model.session?.settle()
        model.editing.flush()
        model.office.flush()
        model.videoEditor.flush()
        // quello che si è appena chiuso può essere ancora in viaggio verso il disco
        delay(800)
        withContext(Dispatchers.IO) { app.library.atomically { } }
        return !busy()
    }

    // fuori dalla coroutine: deve arrivare al sistema come una chiusura qualsiasi
    fun crash() = later { throw DeliberateCrash() }

    fun freeze() = later { Thread.sleep(8000) }

    private fun later(block: () -> Unit) {
        Handler(Looper.getMainLooper()).postDelayed(block, 300)
    }
}
