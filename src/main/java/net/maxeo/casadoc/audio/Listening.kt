package net.maxeo.casadoc.audio

import android.media.session.MediaSession
import kotlinx.coroutines.flow.StateFlow

/** Quello che si ascolta, un audio o un testo letto dalla voce del telefono: i comandi sullo schermo e nella notifica sono gli stessi. */
interface Listening {
    val state: StateFlow<PlayerState>
    val session: MediaSession

    /** Se i comandi da fuori dallo schermo possono farlo ripartire o spostare. */
    val outside: OutsideGate

    /** Il secondo a cui si è adesso. */
    fun position(): Double
    fun toggle()
    fun pause()
    fun seek(seconds: Double)
    fun skip(seconds: Double)
    fun setSpeed(speed: Float)
    fun stop()
}
