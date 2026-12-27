package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Attachment
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import java.io.File
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate
import java.util.Base64

/** Fatture elettroniche italiane (FatturaPA), ordinarie e semplificate. */
object InvoiceReader {
    internal const val MAX_FILE = 30L shl 20

    /** Quanti byte iniziali servono per riconoscerla: prima della radice possono starci commenti e fogli di stile. */
    internal const val HEAD = 4096
    private val ROOT = Regex("""<(?:[\w.-]+:)?FatturaElettronica(?:Semplificata)?[\s>]""")

    /** Vero se [head], l'inizio di un file XML, è quello di una fattura. */
    fun matches(head: String): Boolean = ROOT.containsMatchIn(head)

    fun matches(file: File): Boolean = matches(file.content())

    fun matches(file: Content): Boolean = matches(Cards.decode(file.head(HEAD)))

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        if (file.size > MAX_FILE) throw UnreadableException(tr(R.string.common_file_too_large_here))
        val root = file.stream().buffered().use(Xml::parse)
        if (!root.name.startsWith("FatturaElettronica")) throw UnreadableException(tr(R.string.invoice_not_an_invoice))
        return InvoicePage(root, name)
    }
}

private class InvoicePage(root: XmlNode, name: String) : PageSource() {
    private val files = ArrayList<XmlNode>()
    private var cut = false
    private val page: CardPage

    init {
        val header = root.child("FatturaElettronicaHeader")
        // un file può portare più fatture dello stesso fornitore
        val bodies = root.children("FatturaElettronicaBody")
        if (bodies.isEmpty()) throw UnreadableException(tr(R.string.invoice_incomplete))
        if (bodies.size > MAX_BODIES) cut = true
        val html = bodies.take(MAX_BODIES).joinToString("") { b -> document(b) + (if (b === bodies[0]) parties(header) else "") + lines(b) + summary(b) + payment(b) + attachments(b) }
        page = CardPage(Cards.title(name), html, if (cut) listOf(tr(R.string.invoice_cut)) else emptyList(),
            files.map { Attachment(fileName(it), (it.child("Attachment")?.text?.length ?: 0) * 3L / 4) })
    }

    override val info get() = page.info

    override fun html(part: Int) = page.html(part)

    override fun extract(index: Int, target: File) {
        val data = files.getOrNull(index)?.child("Attachment")?.text ?: throw UnreadableException(tr(R.string.common_attachment_unavailable))
        try {
            target.writeBytes(Base64.getMimeDecoder().decode(data))
        } catch (e: IllegalArgumentException) {
            throw UnreadableException(tr(R.string.invoice_attachment_damaged), e)
        }
    }

    private fun XmlNode?.value(vararg path: String): String = this?.path(*path)?.text?.trim().orEmpty()

    // ---------------------------------------------------------------- numeri e date

    // solo numeri scritti per bene: «1e999999999» riempirebbe la memoria
    private fun decimal(s: String): BigDecimal? = if (NUMBER.matches(s)) BigDecimal(s) else null

    private fun money(s: String, currency: String): String = decimal(s)?.let { money(it, currency) } ?: s

    private fun money(n: BigDecimal, currency: String): String {
        // i prezzi unitari possono avere fino a otto decimali: se ne tolgono gli zeri in fondo, ma due restano
        val short = n.stripTrailingZeros()
        return Formats.number(if (short.scale() < 2) short.setScale(2) else short) + " " + if (currency.isEmpty() || currency == "EUR") "€" else currency
    }

    private fun plain(s: String): String = decimal(s)?.stripTrailingZeros()?.let { Formats.number(if (it.scale() < 0) it.setScale(0) else it) } ?: s

    private fun date(s: String): String = try {
        Formats.writtenDate(LocalDate.parse(s.take(10)))
    } catch (e: DateTimeException) {
        s
    }

    // ---------------------------------------------------------------- le parti

    private fun document(body: XmlNode): String {
        val d = body.path("DatiGenerali", "DatiGeneraliDocumento")
        val currency = d.value("Divisa")
        val type = d.value("TipoDocumento")
        val total = d.value("ImportoTotaleDocumento")
        val computed = if (total.isEmpty()) total(body, d) else null
        val references = body.child("DatiGenerali")?.children.orEmpty().filter { it.name in REFERENCES }.take(50).map { r ->
            tr(REFERENCES.getValue(r.name)) to Html.text(listOf(r.value("IdDocumento") + r.value("NumeroDDT") + r.value("NumeroFR"), date(r.value("Data") + r.value("DataDDT") + r.value("DataFR")).let { if (it.isEmpty()) "" else tr(R.string.invoice_reference_date, it) },
                r.value("CodiceCUP").let { if (it.isEmpty()) "" else "CUP $it" }, r.value("CodiceCIG").let { if (it.isEmpty()) "" else "CIG $it" }).filter { it.isNotEmpty() }.joinToString(" "))
        }
        val rows = listOf(
            tr(R.string.invoice_reason) to Html.text(d?.children("Causale").orEmpty().joinToString("\n") { it.text.trim() }),
            tr(R.string.invoice_stamp) to d.value("DatiBollo", "ImportoBollo").ifEmpty { d.value("BolloVirtuale") }.let { Html.text(if (it == "SI") tr(R.string.invoice_stamp_virtual) else if (it.isEmpty()) "" else money(it, currency)) },
            tr(R.string.invoice_rounding) to d.value("Arrotondamento").let { if (it.isEmpty()) "" else Html.text(money(it, currency)) },
        ) + d?.children("DatiRitenuta").orEmpty().take(10).map { tr(R.string.invoice_withholding) to Html.text("${money(it.value("ImportoRitenuta"), currency)} (${plain(it.value("AliquotaRitenuta"))}%)") } +
            d?.children("DatiCassaPrevidenziale").orEmpty().take(10).map { tr(R.string.invoice_pension) to Html.text("${money(it.value("ImportoContributoCassa"), currency)} (${plain(it.value("AlCassa"))}%)") } +
            d?.children("ScontoMaggiorazione").orEmpty().take(10).map { discount(it, currency).replaceFirstChar(Char::uppercase).let { s -> tr(R.string.invoice_on_everything) to Html.text(s) } }
        val amount = if (computed != null) "<p class=\"total\"><small>${tr(R.string.invoice_total_computed)}</small>${money(computed, currency)}</p>" else if (total.isEmpty()) "" else "<p class=\"total\"><small>${tr(R.string.invoice_total)}</small>${Html.text(money(total, currency))}</p>"
        return Cards.card(tr(R.string.invoice_document_number, InvoiceCodes.DOCUMENTS[type]?.let { tr(it) } ?: tr(R.string.invoice_document, type), d.value("Numero")), tr(R.string.invoice_reference_date, date(d.value("Data"))), amount + Cards.rows(rows + references))
    }

    // l'importo totale non è obbligatorio: allora si somma il riepilogo
    private fun total(body: XmlNode, d: XmlNode?): BigDecimal? {
        val goods = body.children("DatiBeniServizi")
        val parts = goods.flatMap { it.children("DatiRiepilogo") }.flatMap { listOf(it.value("ImponibileImporto"), it.value("Imposta"), it.value("Arrotondamento")) } + d.value("Arrotondamento") + goods.map { it.value("Importo") }
        return parts.mapNotNull(::decimal).takeIf { it.isNotEmpty() }?.reduce(BigDecimal::add)
    }

    private fun parties(header: XmlNode?): String {
        val to = header.value("DatiTrasmissione", "CodiceDestinatario").takeIf { it.any { c -> c != '0' } }
        return party(tr(R.string.invoice_supplier), header?.child("CedentePrestatore"), emptyList()) +
            party(tr(R.string.invoice_customer), header?.child("CessionarioCommittente"), listOf(tr(R.string.invoice_recipient_code) to to?.let(Html::text), "PEC" to header.value("DatiTrasmissione", "PECDestinatario").let { if (it.isEmpty()) "" else Cards.mail(it) }))
    }

    // le due versioni mettono gli stessi campi in contenitori diversi: si cercano per nome
    private fun party(role: String, node: XmlNode?, more: List<Pair<String, String?>>): String {
        if (node == null) return ""
        fun find(name: String) = node.descendants().firstOrNull { it.name == name }
        fun value(name: String) = find(name)?.text?.trim().orEmpty()
        val seat = find("Sede")
        val street = listOf(seat.value("Indirizzo"), seat.value("NumeroCivico")).filter { it.isNotEmpty() }.joinToString(" ")
        val town = listOf(seat.value("CAP"), seat.value("Comune"), seat.value("Provincia").let { if (it.isEmpty()) "" else "($it)" }, seat.value("Nazione").let { if (it == "IT") "" else it }).filter { it.isNotEmpty() }.joinToString(" ")
        val address = listOf(street, town).filter { it.isNotEmpty() }.joinToString("\n")
        val vat = find("IdFiscaleIVA")
        val rows = listOf(
            tr(R.string.invoice_vat_number) to Html.text(vat.value("IdPaese").let { if (it == "IT") "" else it } + vat.value("IdCodice")),
            tr(R.string.card_tax_code) to Html.text(value("CodiceFiscale")),
            tr(R.string.common_address) to if (address.isEmpty()) "" else Cards.map(address.replace('\n', ' '), address),
            tr(R.string.card_phone) to value("Telefono").let { if (it.isEmpty()) "" else Cards.phone(it) },
            tr(R.string.card_email) to value("Email").let { if (it.isEmpty()) "" else Cards.mail(it) },
            tr(R.string.invoice_tax_regime) to InvoiceCodes.REGIMES[value("RegimeFiscale")]?.let { Html.text(tr(it)) },
        )
        return Cards.heading(role) + Cards.card(value("Denominazione").ifEmpty { "${value("Nome")} ${value("Cognome")}".trim() }.ifEmpty { tr(R.string.common_unnamed) }, "", Cards.rows(rows + more))
    }

    private fun lines(body: XmlNode): String {
        val currency = body.path("DatiGenerali", "DatiGeneraliDocumento").value("Divisa")
        val goods = body.children("DatiBeniServizi")
        val lines = goods.flatMap { it.children("DettaglioLinee") }.ifEmpty { goods.filter { it.child("Importo") != null } }
        if (lines.isEmpty()) return ""
        if (lines.size > MAX_LINES) cut = true
        val rows = lines.take(MAX_LINES).joinToString("") { l ->
            val simple = l.child("Importo") != null
            val quantity = l.value("Quantita")
            val rate = l.value("AliquotaIVA").ifEmpty { l.value("DatiIVA", "Aliquota") }
            val nature = l.value("Natura")
            val from = l.value("DataInizioPeriodo")
            val to = l.value("DataFinePeriodo")
            val details = listOf(
                if (simple) l.value("DatiIVA", "Imposta").let { if (it.isEmpty()) "" else tr(R.string.invoice_vat_included, money(it, currency)) }
                else if (quantity.isEmpty()) "" else "${plain(quantity)} ${l.value("UnitaMisura")} × ${money(l.value("PrezzoUnitario"), currency)}".replace("  ", " "),
                l.children("ScontoMaggiorazione").take(5).joinToString(", ") { discount(it, currency) },
                if (nature.isNotEmpty()) InvoiceCodes.nature(nature) else if (rate.isEmpty()) "" else tr(R.string.invoice_vat_rate, plain(rate)),
                if (from.isEmpty() && to.isEmpty()) "" else if (to.isEmpty()) tr(R.string.invoice_from, date(from)) else if (from.isEmpty()) tr(R.string.invoice_to, date(to)) else tr(R.string.card_from_to, date(from), date(to)),
                l.children("CodiceArticolo").take(5).joinToString(", ") { tr(R.string.invoice_item_code, it.value("CodiceValore")) },
            ).filter { it.isNotBlank() }
            "<tr><td>${Html.text(l.value("Descrizione").take(3000))}<small>${Html.text(details.joinToString(" · "))}</small></td><td class=\"n\">${Html.text(money(l.value("PrezzoTotale").ifEmpty { l.value("Importo") }, currency))}</td></tr>"
        }
        return Cards.heading(tr(R.string.invoice_lines)) + Cards.card("", "", "<table class=\"lines\">$rows</table>")
    }

    private fun discount(x: XmlNode, currency: String): String {
        val percent = x.value("Percentuale")
        return tr(if (x.value("Tipo") == "MG") R.string.invoice_surcharge else R.string.invoice_discount, if (percent.isNotEmpty()) "${plain(percent)}%" else money(x.value("Importo"), currency))
    }

    private fun summary(body: XmlNode): String {
        val currency = body.path("DatiGenerali", "DatiGeneraliDocumento").value("Divisa")
        val some = body.children("DatiBeniServizi").flatMap { it.children("DatiRiepilogo") }.take(100)
        if (some.isEmpty()) return ""
        val rows = some.joinToString("") { r ->
            val nature = r.value("Natura")
            val notes = listOf(if (nature.isEmpty()) "" else InvoiceCodes.nature(nature), InvoiceCodes.DUE[r.value("EsigibilitaIVA")]?.let { tr(it) }.orEmpty(), r.value("RiferimentoNormativo")).filter { it.isNotEmpty() }
            "<tr><td>${Html.text(plain(r.value("AliquotaIVA")))}%<small>${Html.text(notes.joinToString(" · "))}</small></td><td class=\"n\">${Html.text(money(r.value("ImponibileImporto"), currency))}</td><td class=\"n\">${Html.text(money(r.value("Imposta"), currency))}</td></tr>"
        }
        return Cards.heading(tr(R.string.invoice_vat_summary)) + Cards.card("", "", "<table><tr><th>${tr(R.string.invoice_rate)}</th><th class=\"n\">${tr(R.string.invoice_taxable)}</th><th class=\"n\">${tr(R.string.invoice_tax)}</th></tr>$rows</table>")
    }

    private fun payment(body: XmlNode): String {
        val currency = body.path("DatiGenerali", "DatiGeneraliDocumento").value("Divisa")
        val cards = body.children("DatiPagamento").flatMap { p -> p.children("DettaglioPagamento").map { p.value("CondizioniPagamento") to it } }.take(100).joinToString("") { (terms, x) ->
            val how = x.value("ModalitaPagamento")
            Cards.card(money(x.value("ImportoPagamento"), currency), listOfNotNull(InvoiceCodes.payment(how), InvoiceCodes.TERMS[terms]?.let { tr(it) }).joinToString(", "), Cards.rows(
                tr(R.string.card_due) to Html.text(date(x.value("DataScadenzaPagamento"))),
                "IBAN" to Html.text(x.value("IBAN").replace(" ", "").chunked(4).joinToString(" ")),
                "BIC" to Html.text(x.value("BIC")),
                tr(R.string.invoice_bank) to Html.text(x.value("IstitutoFinanziario")),
                tr(R.string.invoice_beneficiary) to Html.text(x.value("Beneficiario")),
                tr(R.string.invoice_payment_code) to Html.text(x.value("CodicePagamento")),
            ))
        }
        return if (cards.isEmpty()) "" else Cards.heading(tr(R.string.invoice_payment)) + cards
    }

    private fun attachments(body: XmlNode): String {
        val some = body.children("Allegati").take(50)
        if (some.isEmpty()) return ""
        return Cards.heading(tr(R.string.common_attachments)) + some.joinToString("") { a ->
            files += a
            Cards.card("", "", Html.text(a.value("DescrizioneAttachment")).let { if (it.isEmpty()) "" else "<p>$it</p>" } + Cards.open(files.size - 1, fileName(a)))
        }
    }

    // il formato spesso sta solo nel suo campo, o il file è compresso a parte
    private fun fileName(a: XmlNode): String {
        val name = a.value("NomeAttachment").ifEmpty { tr(R.string.common_attachment) }
        val kind = a.value("AlgoritmoCompressione").ifEmpty { a.value("FormatoAttachment") }.lowercase()
        return if (kind.isEmpty() || kind.any { !it.isLetterOrDigit() } || name.endsWith(".$kind", true) || a.value("AlgoritmoCompressione").isEmpty() && EXTENSION.containsMatchIn(name)) name else "$name.$kind"
    }

    private companion object {
        const val MAX_BODIES = 50
        const val MAX_LINES = 1000
        val NUMBER = Regex("""[+-]?\d{1,18}(\.\d{1,12})?""")
        val EXTENSION = Regex("""\.[A-Za-z][A-Za-z0-9]{1,4}$""")
        val REFERENCES = mapOf("DatiOrdineAcquisto" to R.string.invoice_order, "DatiContratto" to R.string.invoice_contract, "DatiConvenzione" to R.string.invoice_agreement, "DatiRicezione" to R.string.invoice_receipt, "DatiFattureCollegate" to R.string.invoice_linked, "DatiDDT" to R.string.invoice_delivery_note, "DatiFatturaRettificata" to R.string.invoice_corrected)
    }
}
