@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.media

import android.content.Context
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.l10n.tr

/**
 * Il lettore come lo vedono la notifica e i comandi di sistema: col blocco attivo, o se di quello che suona non deve restare traccia, non dicono
 * titolo né copertina. Il [name] di chi non ha un titolo suo si dà solo qui e mai nei `MediaItem`: quelli il sistema li legge anche dalla coda, e il
 * Bluetooth li scrive nel registro. Se [open] è falso si può solo fermare.
 */
class QuietPlayer(private val context: Context, player: Player, private val open: () -> Boolean = { true }, private val name: () -> String?) : ForwardingPlayer(player) {
    override fun getMediaMetadata(): MediaMetadata =
        if ((context.applicationContext as CasadocApp).lock.on || LocalPlayer.contentOf(currentMediaItem)?.leavesTraces == false) MediaMetadata.Builder().setTitle(tr(R.string.app_name)).build()
        else super.getMediaMetadata().let { if (it.title.isNullOrBlank()) it.buildUpon().setTitle(name()).build() else it }

    override fun play() = pass { super.play() }
    override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) pass { super.setPlayWhenReady(true) } else super.setPlayWhenReady(false)
    override fun seekTo(positionMs: Long) = pass { super.seekTo(positionMs) }
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = pass { super.seekTo(mediaItemIndex, positionMs) }
    override fun seekToDefaultPosition() = pass { super.seekToDefaultPosition() }
    override fun seekToDefaultPosition(mediaItemIndex: Int) = pass { super.seekToDefaultPosition(mediaItemIndex) }
    override fun seekBack() = pass { super.seekBack() }
    override fun seekForward() = pass { super.seekForward() }
    override fun seekToPrevious() = pass { super.seekToPrevious() }
    override fun seekToNext() = pass { super.seekToNext() }
    override fun seekToPreviousMediaItem() = pass { super.seekToPreviousMediaItem() }
    override fun seekToNextMediaItem() = pass { super.seekToNextMediaItem() }

    private inline fun pass(command: () -> Unit) {
        if (open()) command()
    }
}
