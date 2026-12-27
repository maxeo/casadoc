package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.card.barcode.Barcode
import net.maxeo.casadoc.view.ooxml.OfficePackage
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** Biglietti e tessere (pkpass): si vede com'è nel portafoglio del telefono, col codice da far leggere. */
object PassReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = open(file, name, ZoneId.systemDefault(), LocalDateTime.now())

    internal fun open(file: File, name: String, home: ZoneId, now: LocalDateTime): PageSource = open(file.content(), name, home, now)

    internal fun open(file: Content, name: String, home: ZoneId, now: LocalDateTime): PageSource {
        val pack = OfficePackage.open(file)
        try {
            return PassPage(pack, name, home, now)
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }
}

private class PassPage(private val pack: OfficePackage, name: String, home: ZoneId, now: LocalDateTime) : PageSource() {
    private val json: JsonObject
    private val strings = PassStrings(pack)
    private val fields = PassFields(strings, home)
    private val page: CardPage

    init {
        if (pack.size("pass.json") > MAX_JSON) throw UnreadableException(tr(R.string.common_file_too_large_here))
        val text = Cards.decode(pack.bytes("pass.json") ?: throw UnreadableException(tr(R.string.card_ticket_missing)))
        json = try {
            Json.parse(text) as? JsonObject
        } catch (e: JsonException) {
            null
        } ?: throw UnreadableException(tr(R.string.card_ticket_damaged))
        val title = word("logoText").ifBlank { word("organizationName") }.ifBlank { Cards.title(name) }
        page = CardPage(title, status(now) + front(title) + back())
    }

    override val info get() = page.info

    override fun html(part: Int) = page.html(part)

    override fun resource(name: String): PageResource? {
        val entry = name.removePrefix("pass/").takeIf { it in IMAGES }?.let(::image) ?: return null
        if (pack.size(entry) > MAX_IMAGE) return null
        val bytes = pack.bytes(entry) ?: return null
        val type = when (CasadocFormat.sniffImage(bytes)) {
            "png" -> "image/png"
            "jpg" -> "image/jpeg"
            else -> return null
        }
        return PageResource(type, bytes)
    }

    override fun close() = pack.close()

    private fun word(name: String) = strings[json[name].text.orEmpty()]

    // la più nitida, prima fra quelle nella lingua scelta
    private fun image(name: String): String? = strings.folders.firstNotNullOfOrNull { folder -> listOf("@3x", "@2x", "").map { "${if (folder.isEmpty()) "" else "$folder/"}$name$it.png" }.firstOrNull(pack::has) }

    private fun picture(name: String) = if (image(name) == null) "" else "<img class=\"$name\" alt=\"\" src=\"res/pass/$name\">"

    private fun status(now: LocalDateTime): String {
        val end = json["expirationDate"].text?.let { fields.moment(it) }
        return when {
            (json["voided"] as? JsonBool)?.value == true -> Cards.badge(tr(R.string.card_ticket_void), "bad")
            end != null && end < now -> Cards.badge(tr(R.string.card_ticket_expired, Formats.writtenMoment(end)), "bad")
            else -> ""
        }
    }

    private fun front(title: String): String {
        val kind = KINDS.firstOrNull { json[it] is JsonObject } ?: "generic"
        val body = json[kind] as? JsonObject
        val background = PassFields.color(json["backgroundColor"]) ?: 0xffffff
        val ink = PassFields.color(json["foregroundColor"]) ?: if (light(background)) 0x202124 else 0xffffff
        val label = PassFields.color(json["labelColor"]) ?: ink
        val primary = fields.read(body, "primaryFields")
        val secondary = fields.read(body, "secondaryFields")
        val auxiliary = fields.read(body, "auxiliaryFields")
        val strip = if (kind == "boardingPass" || kind == "generic") "" else picture("strip")
        val main = when {
            kind == "boardingPass" -> "<div class=\"trip\">${primary.take(2).joinToString("<span class=\"way\">${way(body)}</span>", transform = ::field)}</div>${row(primary.drop(2))}"
            strip.isNotEmpty() -> "<div class=\"band\">$strip${row(primary, "primary")}</div>"
            else -> "<div class=\"main\">${row(primary, "primary")}${picture("thumbnail")}</div>"
        }
        // l'ordine è quello del portafoglio: nelle carte d'imbarco i campi ausiliari (posto, gate) vengono prima del nome
        val rest = when (kind) {
            "boardingPass" -> row(auxiliary) + row(secondary)
            "coupon", "storeCard" -> row(secondary + auxiliary)
            else -> row(secondary) + row(auxiliary)
        }
        val logo = picture("logo")
        val name = word("logoText").ifBlank { if (logo.isEmpty()) title else "" }
        return "<article class=\"pass $kind\" style=\"background:${hex(background)};color:${hex(ink)};--label:${hex(label)}\"><header>$logo<b>${Html.text(name)}</b>${row(fields.read(body, "headerFields"))}</header>" +
            main + rest + picture("footer") + codes() + "</article>"
    }

    private fun row(some: List<PassField>, kind: String = "") = if (some.isEmpty()) "" else "<div class=\"fields $kind\">${some.joinToString("", transform = ::field)}</div>"

    private fun field(f: PassField) = "<div><small>${Html.text(f.label)}</small><span>${Html.text(f.value)}</span></div>"

    private fun way(body: JsonObject?) = when (body?.get("transitType").text) {
        "PKTransitTypeAir" -> "✈\uFE0E"
        else -> "→"
    }

    private fun codes(): String {
        val all = (json["barcodes"] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>() + listOfNotNull(json["barcode"] as? JsonObject)
        val code = all.firstOrNull { it["format"].text in FORMATS } ?: return ""
        val message = code["message"].text.orEmpty()
        val svg = FORMATS.getValue(code["format"].text!!).svg(message.toByteArray(Cards.charset(code["messageEncoding"].text) ?: Charsets.ISO_8859_1))
        val below = code["altText"].text?.let { strings[it] } ?: ""
        return "<div class=\"code\">${svg ?: "<p>${tr(R.string.card_code_failed)}</p><p>${Html.text(message.take(3000))}</p>"}${if (below.isBlank()) "" else "<p>${Html.text(below)}</p>"}</div>"
    }

    private fun back(): String {
        val body = json[KINDS.firstOrNull { json[it] is JsonObject } ?: "generic"] as? JsonObject
        val rows = fields.read(body, "backFields").map { it.label to Cards.prose(it.value) } + listOf(
            tr(R.string.common_description) to Html.text(word("description")),
            tr(R.string.card_issued_by) to Html.text(word("organizationName")),
            tr(R.string.card_date) to json["relevantDate"].text?.let { fields.moment(it) }?.let { Html.text(Formats.writtenMoment(it)) },
            tr(R.string.card_valid_until) to json["expirationDate"].text?.let { fields.moment(it) }?.let { Html.text(Formats.writtenMoment(it)) },
            tr(R.string.common_serial_number) to Html.text(json["serialNumber"].text.orEmpty()),
        )
        return Cards.card(tr(R.string.card_back), "", Cards.rows(rows))
    }

    private fun light(c: Int) = (c shr 16) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114 > 150_000

    private fun hex(c: Int) = "#" + c.toString(16).padStart(6, '0')

    private companion object {
        const val MAX_JSON = 4 shl 20
        const val MAX_IMAGE = 10 shl 20
        val KINDS = listOf("boardingPass", "eventTicket", "coupon", "storeCard", "generic")
        val IMAGES = setOf("logo", "strip", "thumbnail", "footer")
        val FORMATS = mapOf("PKBarcodeFormatQR" to Barcode.QR, "PKBarcodeFormatAztec" to Barcode.AZTEC, "PKBarcodeFormatPDF417" to Barcode.PDF417, "PKBarcodeFormatCode128" to Barcode.CODE128)
    }
}
