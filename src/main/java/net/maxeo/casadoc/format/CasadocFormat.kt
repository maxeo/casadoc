package net.maxeo.casadoc.format

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

/** Un casadoc rifiutato: [text] dice il motivo e si mostra così com'è. */
class CasadocException(override val text: UiText) : Exception(), ShownProblem {
    override val message get() = text.toString()
}

/** Costanti e regole sui nomi del formato casadoc (docs/casadoc-format.md). */
object CasadocFormat {
    const val MIME = "application/vnd.casa.casadoc"
    const val EXTENSION = ".casadoc"
    const val VERSION = 1
    const val CONTAINER_VERSION = 1
    const val MANIFEST = "casadoc.json"
    const val TEXT = "testo.md"
    const val VISIT = "visit.json"
    const val VIDEO = "video.json"
    const val KIND_NOTES = "appunti"
    const val KIND_VISIT = "visita"
    const val KIND_VIDEO = "video"

    /** «CASADOC» e uno zero. */
    val MAGIC: ByteArray = "CASADOC".toByteArray(Charsets.US_ASCII) + 0

    /** Le funzioni che l'app sa trattare: un «richiede» con altre lascia il documento in sola lettura. */
    val KNOWN_FEATURES = setOf("caselle", "audio", "allegati", TRACKS, EDITING)

    /** Un video con più tracce della B e di un audio: chi non le conosce non lo deve riscrivere. */
    const val TRACKS = "tracce"

    /** Un video che usa le novità del montaggio della 0.4.14; quali sono lo dice `video/ProjectNeeds.kt`. */
    const val EDITING = "montaggio-2"

    /** Testo, JSON e immagini insieme (si tengono in memoria o si mostrano nel testo). */
    const val MAX_SMALL_BYTES = 20L * 1024 * 1024
    const val MAX_TEXT_BYTES = 1024L * 1024
    const val MAX_JSON_BYTES = 1024L * 1024

    /** Quanto si legge di un testo o di un json già nella libreria: più larga dei tetti sopra, per non perdere un documento appena oltre. */
    const val MAX_STORED_BYTES = 4L * 1024 * 1024
    const val MAX_TITLE = 200
    const val MAX_FOLDER = 1000
    const val MAX_FOLDER_LEVELS = 32

    private val IMAGE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}\\.(jpg|png|webp)", RegexOption.IGNORE_CASE)
    private val AUDIO_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}\\.(webm|ogg|m4a|mp3|wav)", RegexOption.IGNORE_CASE)
    private val PLAIN_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}")
    private val EXTRA_JSON = Regex("[a-z0-9][a-z0-9-]{0,60}\\.json")
    private val DRIVE = Regex("[A-Za-z]:")
    private val KIND = Regex("[a-z][a-z0-9-]{0,39}")
    private val FEATURE = Regex("[a-z0-9][a-z0-9-]{0,39}")
    private val ITEM_ID = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,63}")
    private val MIME_TYPE = Regex("[a-z]+/[A-Za-z0-9][A-Za-z0-9.+_-]{0,100}")
    private val DATE = Regex("([0-9]{4}-[0-9]{2}-[0-9]{2})(T([01][0-9]|2[0-3]):[0-5][0-9](:[0-5][0-9](\\.[0-9]{1,7})?)?)?")

    fun validImageName(name: String) = IMAGE_NAME.matches(name) && ".." !in name
    fun validAudioName(name: String) = AUDIO_NAME.matches(name) && ".." !in name
    fun validAttachmentName(name: String) = PLAIN_NAME.matches(name) && ".." !in name
    fun validExtraJson(name: String) = EXTRA_JSON.matches(name)
    fun validKind(kind: String) = KIND.matches(kind)
    fun validFeature(name: String) = FEATURE.matches(name)
    fun validItemId(id: String) = ITEM_ID.matches(id)
    fun validMime(type: String) = MIME_TYPE.matches(type)

    /** «extensions/<nome>/…»: pezzi semplici, al più 8 livelli. */
    fun validExtensionPath(path: String): Boolean {
        val parts = path.trimEnd('/').split('/')
        return parts.size in 2..8 && parts[0] == "extensions" && validFeature(parts[1]) && parts.drop(2).all(::validAttachmentName)
    }

    /** La cartella di un allegato, «Bollette/2026»: relativa, senza risalite né pezzi vuoti. */
    fun validFolder(path: String): Boolean {
        val parts = path.split('/')
        return path.length <= MAX_FOLDER && parts.size <= MAX_FOLDER_LEVELS && !DRIVE.matches(parts[0]) &&
            parts.all { p -> p.isNotBlank() && p != "." && p != ".." && p.none { it == '\\' || it.isISOControl() } }
    }

    /** Un giorno che esiste, con o senza l'ora (ora locale, senza fuso). */
    fun validDate(text: String): Boolean {
        val day = DATE.matchEntire(text)?.groupValues?.get(1) ?: return false
        return runCatching { LocalDate.parse(day) }.isSuccess
    }

    /** Una data e ora ISO 8601, con o senza fuso. */
    fun validInstant(text: String): Boolean =
        runCatching { OffsetDateTime.parse(text) }.isSuccess || runCatching { LocalDateTime.parse(text) }.isSuccess

    fun utf8(data: ByteArray, name: String): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data)).toString().removePrefix("\uFEFF")
    } catch (e: CharacterCodingException) {
        throw CasadocException(UiText(R.string.format_not_utf8, name))
    }

    fun short(name: String) = if (name.length > 60) name.take(60) + "…" else name

    // ---------------------------------------------------------------- tipi dai primi byte

    private fun ByteArray.has(at: Int, vararg bytes: Int) =
        size >= at + bytes.size && bytes.indices.all { this[at + it] == bytes[it].toByte() }

    private fun ByteArray.has(at: Int, text: String) =
        size >= at + text.length && text.indices.all { this[at + it] == text[it].code.toByte() }

    fun sniffImage(b: ByteArray): String? = when {
        b.has(0, 0xff, 0xd8, 0xff) -> "jpg"
        b.has(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) -> "png"
        b.has(0, "RIFF") && b.has(8, "WEBP") -> "webp"
        else -> null
    }

    fun sniffAudio(b: ByteArray): String? = when {
        b.has(0, 0x1a, 0x45, 0xdf, 0xa3) -> "webm"
        b.has(0, "OggS") -> "ogg"
        b.has(4, "ftyp") -> "m4a"
        b.has(0, "RIFF") && b.has(8, "WAVE") -> "wav"
        b.has(0, "ID3") || b.size >= 2 && b[0] == 0xff.toByte() && b[1].toInt() and 0xe0 == 0xe0 -> "mp3"
        else -> null
    }

    fun isPdf(b: ByteArray) = b.has(0, "%PDF-")

    /** Una busta con firma digitale (p7m), non in base64: una sequenza che comincia col suo identificatore. */
    fun isSigned(b: ByteArray) = b.has(0, 0x30) && (2..12).any { b.has(it, 6, 9, 0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 1, 7, 2) }

    /** Un PDF dentro la busta della sua firma: capita con un p7m rinominato. */
    fun isSignedPdf(b: ByteArray) = isSigned(b) && "%PDF-" in String(b, Charsets.ISO_8859_1)

    fun isCasadoc(b: ByteArray) = b.size >= MAGIC.size && MAGIC.indices.all { b[it] == MAGIC[it] }
}
