package net.maxeo.casadoc.convert

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes

/** Che cosa si perde passando da un formato all'altro: chi converte lo legge prima di cominciare. */
object Losses {
    private val TREES = setOf("json", "json5", "jsonc", "jsonl", "ndjson", "geojson", "xml")
    private val MOVING = setOf("gif", "apng", "webp")

    fun of(extension: String, target: Target): List<Int> = when {
        target == Target.CSV || target == Target.XLSX || target == Target.JSON -> listOfNotNull(when (extension) {
            in DocumentConverter.SHEETS -> R.string.convert_loss_values
            in TREES -> R.string.convert_loss_nested.takeIf { target != Target.JSON }
            else -> null
        })
        extension in DocumentConverter.SHEETS -> listOf(R.string.convert_loss_formulas)
        extension in DocumentConverter.SLIDES -> listOf(R.string.convert_loss_animations)
        extension in DocumentConverter.TEXTS -> listOf(R.string.convert_loss_comments)
        extension == "pdf" -> listOf(when (target) {
            Target.PNG -> R.string.convert_loss_selectable
            Target.MARKDOWN -> R.string.convert_loss_guessed
            else -> R.string.convert_loss_layout
        })
        target == Target.TXT -> listOf(R.string.convert_loss_layout)
        target == Target.EPUB -> listOf(R.string.convert_loss_book)
        else -> when (FileTypes.of("a.$extension")?.kind) {
            FileKind.PHOTO -> listOfNotNull(
                if (extension in MOVING) R.string.convert_loss_moving else null,
                when (target) {
                    Target.JPEG, Target.AVIF, Target.PDF -> R.string.convert_loss_transparent
                    Target.WEBP -> R.string.convert_loss_detail
                    else -> null
                },
            )
            FileKind.VIDEO -> listOf(when (target) {
                Target.MP4 -> R.string.convert_loss_tracks
                Target.GIF -> R.string.convert_loss_gif
                else -> R.string.convert_loss_picture
            })
            FileKind.AUDIO -> listOfNotNull(R.string.convert_loss_tags, if (target == Target.FLAC || target == Target.WAV) null else R.string.convert_loss_detail)
            FileKind.ARCHIVE -> listOf(R.string.convert_loss_password)
            // un libro in PDF
            else -> listOf(R.string.convert_loss_flow)
        }
    }
}
