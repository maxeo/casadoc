package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html

/** Gli interruttori in cima a una pagina: li muove text.js, l'aspetto sta in page.css (`.switch`). */
internal object Switches {
    fun bar(vararg parts: String) = "<nav class=\"switch\">${parts.joinToString("")}</nav>"

    /** Una scelta fra più viste, `nome to titolo`: la prima è quella che si vede. */
    fun views(vararg views: Pair<String, String>) = "<span>" + views.withIndex().joinToString("") { (i, v) ->
        "<button data-view=\"${v.first}\" aria-pressed=\"${i == 0}\">${Html.text(v.second)}</button>"
    } + "</span>"

    /** L'a capo automatico delle righe lunghe. */
    val WRAP get() = "<button class=\"wrap\" data-toggle=\"nowrap\" aria-pressed=\"true\">${tr(R.string.text_wrap)}</button>"
}
