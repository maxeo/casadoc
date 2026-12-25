package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource

/** Una pagina già divisa in parti, con lo stile dei testi. */
internal class HtmlSource(parts: Int, warnings: List<String> = emptyList(), private val resources: (String) -> PageResource? = { null }, private val part: (Int) -> String) : PageSource() {
    override val info = PageInfo(Layout.FLOW, "text", List(parts) { "" }, warnings = warnings, script = true)

    override fun html(part: Int) = part(part)

    override fun resource(name: String) = resources(name)

    companion object {
        /** Una tabella di `nome, valore` (testo): le voci vuote si saltano. */
        fun facts(vararg rows: Pair<String, String?>) = rows.filter { !it.second.isNullOrEmpty() }.joinToString("", "<table class=\"facts\">", "</table>") { (k, v) ->
            "<tr><th>${Html.text(k)}</th><td>${Html.text(v!!)}</td></tr>"
        }

        fun size(bytes: Long): String = when {
            bytes < 1000 -> Formats.bytes(bytes)
            bytes < 1_000_000 -> "${tr(R.string.common_size_kb, Formats.number(bytes / 1e3, 1))} (${Formats.bytes(bytes)})"
            else -> "${tr(R.string.common_size_mb, Formats.number(bytes / 1e6, 1))} (${Formats.bytes(bytes)})"
        }
    }
}
