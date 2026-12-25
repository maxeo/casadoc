package net.maxeo.casadoc.view

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr

/** I testi dei moduli di assets/viewer, che li importano da `texts.js`: si scrive a ogni richiesta, nella lingua del momento. */
internal object PageTexts {
    /** `language` è la lingua della pagina e dei numeri; i segnaposto (`%1$s`) li riempie il modulo che usa il testo. */
    fun script(): String {
        val texts = JsonObject(mapOf("language" to JsonText(Formats.locale.toLanguageTag())) + TEXTS.mapValues { JsonText(tr(it.value)) })
        return "export default ${Json.compact(texts)};\n"
    }

    private val TEXTS = mapOf(
        // page.js
        "slideFailed" to R.string.page_slide_failed,
        "partFailed" to R.string.page_part_failed,
        "fileFailed" to R.string.page_file_failed,
        "longFile" to R.string.page_long_file,
        // text.js e word.js
        "loading" to R.string.common_searching,
        "imageUnreadable" to R.string.document_image_unreadable,
        // book.js
        "face" to R.string.book_look_font,
        "faceSerif" to R.string.book_look_serif,
        "faceSans" to R.string.book_look_sans,
        "leading" to R.string.page_book_leading,
        "leadingNarrow" to R.string.page_book_leading_narrow,
        "leadingMedium" to R.string.page_book_leading_medium,
        "leadingWide" to R.string.page_book_leading_wide,
        "margins" to R.string.page_book_margins,
        "marginsNarrow" to R.string.page_book_margins_narrow,
        "marginsMedium" to R.string.page_book_margins_medium,
        "marginsWide" to R.string.page_book_margins_wide,
        "theme" to R.string.book_look_theme,
        "themeLight" to R.string.settings_theme_light,
        "themeSepia" to R.string.page_book_sepia,
        "themeDark" to R.string.settings_theme_dark,
        "size" to R.string.page_book_size,
        "smaller" to R.string.page_book_smaller,
        "larger" to R.string.page_book_larger,
        "look" to R.string.page_book_look,
        "contents" to R.string.audio_index,
        "closeContents" to R.string.page_book_close_contents,
        "back" to R.string.page_book_back,
        "backLabel" to R.string.page_book_back_label,
        // model.js
        "firstPoint" to R.string.page_model_first_point,
        "secondPoint" to R.string.page_model_second_point,
        "noPoint" to R.string.page_model_no_point,
        "no3d" to R.string.page_model_no_3d,
        "modelTooLarge" to R.string.page_model_too_large,
        "layer" to R.string.page_model_layer,
        "modelDistance" to R.string.page_model_distance,
        "drawingDistance" to R.string.page_drawing_distance,
    )
}
