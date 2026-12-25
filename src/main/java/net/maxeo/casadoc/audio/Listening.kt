package net.maxeo.casadoc.audio

import android.media.session.MediaSession
import kotlinx.coroutines.flow.StateFlow

/** Quello che si ascolta, un audio o un testo letto dalla voce del telefono: i comandi sullo schermo e nella notifica sono gli stessi. */
interface Listening {
    val state: StateFlow<PlayerState>
    val session: MediaSession

    /** Il secondo a cui si è adesso. */
    fun position(): Double
    fun toggle()
    fun seek(seconds: Double)
    fun skip(seconds: Double)
    fun setSpeed(speed: Float)
    fun stop()
}
