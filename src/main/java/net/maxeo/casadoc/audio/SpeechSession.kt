package net.maxeo.casadoc.audio

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** I comandi di sistema della lettura ad alta voce: notifica, cuffie, schermata di blocco. */
class SpeechSession(private val context: Context, private val reader: SpeechReader, private val shown: Boolean) {
    private var used = false

    val session: MediaSession by lazy {
        MediaSession(context, tr(R.string.audio_session)).apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = reader.outside.pass(reader::play)
                override fun onPause() = reader.pause()
                override fun onStop() = reader.pause()
                override fun onSeekTo(pos: Long) = reader.outside.pass { reader.seek(pos / 1000.0) }
                override fun onRewind() = reader.outside.pass { reader.skip(-AudioPlayer.SKIP) }
                override fun onFastForward() = reader.outside.pass { reader.skip(AudioPlayer.SKIP) }
                override fun onSkipToPrevious() = reader.outside.pass { reader.sentence(-1) }
                override fun onSkipToNext() = reader.outside.pass { reader.sentence(1) }
            })
        }
    }

    /** Dice lo stato a chi mostra i comandi; prima del primo ascolto non c'è niente da dire. */
    fun publish() {
        val s = reader.state.value
        if (!shown || !used && !s.playing) return
        used = true
        val quiet = (context.applicationContext as CasadocApp).lock.on
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, if (quiet) tr(R.string.app_name) else s.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, if (quiet) "" else s.subtitle)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, (s.duration * 1000).toLong()).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(if (!reader.outside.open) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT)
            .setState(if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (reader.position() * 1000).toLong(), s.speed)
            .build())
        session.isActive = s.key != null
    }

    fun end() {
        if (used) session.isActive = false
    }
}

/** Come [PlaybackService], per la lettura ad alta voce. */
class SpeechService : PlaybackService() {
    override val player: Listening get() = (application as net.maxeo.casadoc.CasadocApp).speech
    override val number = 4
}
