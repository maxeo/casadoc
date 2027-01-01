package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.R
import net.maxeo.casadoc.retouch.Mood

internal val Mood.label get() = when (this) {
    Mood.VIVID -> R.string.photoedit_mood_vivid
    Mood.WARM -> R.string.photoedit_mood_warm
    Mood.COLD -> R.string.photoedit_mood_cold
    Mood.GOLDEN -> R.string.photoedit_mood_golden
    Mood.PASTEL -> R.string.photoedit_mood_pastel
    Mood.FADED -> R.string.photoedit_mood_faded
    Mood.VINTAGE -> R.string.photoedit_mood_vintage
    Mood.CINEMA -> R.string.photoedit_mood_cinema
    Mood.DRAMA -> R.string.photoedit_mood_drama
    Mood.NIGHT -> R.string.photoedit_mood_night
    Mood.SEPIA -> R.string.photoedit_tint_sepia
    Mood.MONO -> R.string.photoedit_mood_mono
    Mood.NOIR -> R.string.photoedit_mood_noir
    Mood.SILVER -> R.string.photoedit_mood_silver
}

internal val Trick.label get() = when (this) {
    Trick.GLOW -> R.string.photoedit_trick_glow
    Trick.PIXELS -> R.string.photoedit_trick_pixels
    Trick.MOSAIC -> R.string.photoedit_trick_mosaic
    Trick.SPLIT -> R.string.photoedit_trick_split
    Trick.DOTS -> R.string.photoedit_trick_dots
    Trick.SKETCH -> R.string.photoedit_trick_sketch
    Trick.POSTER -> R.string.photoedit_trick_poster
}

/** Come si chiama una regolazione: è anche il nome del suo livello. */
internal val Adjustment.label: Int get() = when (this) {
    is Light -> R.string.photoedit_light
    is Levels -> R.string.photoedit_levels
    is Curves -> R.string.photoedit_curves
    is HueSaturation -> R.string.photoedit_hue
    is Balance -> R.string.photoedit_balance
    is BlackWhite -> R.string.photoedit_gray
    is Exposure -> R.string.photoedit_exposure
    is Sharpen -> R.string.photoedit_sharpen
    is Blur -> R.string.photoedit_blur
    is Grain -> R.string.photoedit_grain
    is Vignette -> R.string.photoedit_vignette
    is Mixer -> R.string.photoedit_mixer
    Invert -> R.string.photoedit_invert
    is Filter -> mood.label
    is Style -> kind.label
}
