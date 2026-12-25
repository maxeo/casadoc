package net.maxeo.casadoc.media

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText

/** Le parole con cui si dice che un audio o un video non si può riprodurre, tutto o in parte. */
object MediaProblem {
    /** Il codec che manca, per il video o per l'audio. */
    fun unsupported(title: String, video: Boolean, format: String) =
        UiText(if (video) R.string.media_unsupported_video else R.string.media_unsupported_audio, title.take(80), format)

    fun damaged(title: String, video: Boolean) = UiText(if (video) R.string.media_damaged_video else R.string.media_damaged_audio, title.take(80))

    fun onlySound(format: String?) = if (format == null) UiText(R.string.media_only_sound) else UiText(R.string.media_only_sound_format, format)

    fun onlyPictures(format: String) = UiText(R.string.media_only_pictures, format)

    /** Perché un file non si apre: un formato sconosciuto se i suoi byte lo dicono, altrimenti è rovinato. */
    fun of(title: String, video: Boolean, probe: Probe, mime: String?): UiText {
        val name = if (mime != null) Probe.mimeName(mime) else if (probe.foreign) (if (video) probe.video ?: probe.audio else probe.audio ?: probe.video) ?: probe.container else null
        return if (name != null) unsupported(title, video, name) else damaged(title, video)
    }
}
