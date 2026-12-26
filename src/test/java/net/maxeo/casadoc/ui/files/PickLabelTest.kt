package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.R
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import org.junit.Assert.assertEquals
import org.junit.Test

/** Il tasto in fondo al selettore: dice che cosa succede, o quanti file mancano. */
class PickLabelTest {
    private fun request(tool: Tool? = null, verb: PickVerb = PickVerb.ADD) = PickRequest(PickKind.FILES, true, tool = tool, verb = verb)

    @Test fun saysWhatHappensNext() {
        assertEquals(UiText.plural(R.plurals.files_pick_merge, 3, 3), pickLabel(request(Tool.MERGE), 3))
        assertEquals(UiText.plural(R.plurals.files_pick_photo_pdf, 5, 5), pickLabel(request(Tool.PHOTO_PDF), 5))
        assertEquals(UiText.plural(R.plurals.files_pick_convert, 1, 1), pickLabel(request(verb = PickVerb.CONVERT), 1))
        assertEquals(UiText.plural(R.plurals.files_pick_convert, 3, 3), pickLabel(request(Tool.CONVERT), 3))
        assertEquals(UiText.plural(R.plurals.files_pick_upload, 2, 2), pickLabel(request(verb = PickVerb.UPLOAD), 2))
        assertEquals(UiText(R.string.library_add_count, 4), pickLabel(request(), 4))
    }

    @Test fun onePdfIsNotEnoughToMerge() {
        assertEquals(2, pickMinimum(request(Tool.MERGE)))
        assertEquals(UiText(R.string.files_pick_two), pickLabel(request(Tool.MERGE), 1))
        assertEquals(1, pickMinimum(request(Tool.PHOTO_PDF)))
    }
}
