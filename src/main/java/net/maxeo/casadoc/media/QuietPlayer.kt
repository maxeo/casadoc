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

/** Il lettore come lo vedono la notifica e i comandi di sistema: col blocco attivo, o se di quello che suona non deve restare traccia, non dicono titolo né copertina. */
class QuietPlayer(private val context: Context, player: Player) : ForwardingPlayer(player) {
    override fun getMediaMetadata(): MediaMetadata =
        if ((context.applicationContext as CasadocApp).lock.on || LocalPlayer.contentOf(currentMediaItem)?.leavesTraces == false) MediaMetadata.Builder().setTitle(tr(R.string.app_name)).build() else super.getMediaMetadata()
}
