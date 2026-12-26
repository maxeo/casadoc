@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.developer

import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/** I decodificatori del lettore: quelli di sempre, o solo quelli software se lo si è chiesto. Senza, il file non si apre: ripiegare in silenzio ingannerebbe. */
val playerDecoders = MediaCodecSelector { mime, secure, tunneling ->
    MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).let { all -> if (DeveloperTools.on(DeveloperTool.SOFTWARE_DECODERS)) all.filter { it.softwareOnly } else all }
}
