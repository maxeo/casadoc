package net.maxeo.casadoc.view.mail

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset

/** I nomi delle codifiche come si trovano davvero nelle email, anche sbagliati. */
object MailCharsets {
    private val WINDOWS: Charset = Charset.forName("windows-1252")

    /** Chi scrive questi nomi di solito usa una codifica più ricca, come sanno i browser. */
    private val ALIASES = mapOf(
        "utf8" to "UTF-8", "unicode-1-1-utf-8" to "UTF-8", "utf-8mb4" to "UTF-8", "cp65001" to "UTF-8",
        "iso-8859-1" to "windows-1252", "iso8859-1" to "windows-1252", "iso-88591" to "windows-1252", "latin1" to "windows-1252", "latin-1" to "windows-1252", "ansi" to "windows-1252",
        "iso-8859-9" to "windows-1254", "iso-8859-8-i" to "ISO-8859-8", "iso-8859-8-e" to "ISO-8859-8", "macintosh" to "x-MacRoman", "x-mac-roman" to "x-MacRoman",
        "gb2312" to "GB18030", "gbk" to "GB18030", "x-gbk" to "GB18030", "ks_c_5601-1987" to "EUC-KR", "euc-kr" to "EUC-KR", "shift-jis" to "Shift_JIS", "x-sjis" to "Shift_JIS",
    )

    /** Nomi che non dicono niente: decidono i byte. */
    private val UNKNOWN = setOf("", "us-ascii", "ascii", "x-unknown", "unknown", "unknown-8bit", "x-user-defined", "default", "default_charset", "binary")

    fun find(name: String): Charset? {
        val clean = name.trim().trim('"', '\'', ';').lowercase()
        if (clean in UNKNOWN) return null
        val candidates = listOf(ALIASES[clean] ?: clean, Regex("^(?:cp|win|windows|ms|x-cp)[-_ ]?(\\d{3,5})$").find(clean)?.let { "windows-" + it.groupValues[1] }, clean.replace('_', '-'))
        return candidates.firstNotNullOfOrNull { if (it == null) null else runCatching { Charset.forName(it) }.getOrNull() }
    }

    /** La codifica dal numero che le dà Windows. */
    fun ofCodePage(page: Int): Charset? = when (page) {
        0 -> null
        65001 -> Charsets.UTF_8
        1200 -> Charsets.UTF_16LE
        1201 -> Charsets.UTF_16BE
        20127 -> null
        932 -> find("windows-31j") ?: find("shift_jis")
        936, 54936, 20936 -> find("gb18030")
        949, 51949 -> find("euc-kr")
        950 -> find("big5")
        10000 -> find("macintosh")
        20866 -> find("koi8-r")
        21866 -> find("koi8-u")
        50220, 50221, 50222 -> find("iso-2022-jp")
        51932 -> find("euc-jp")
        in 28591..28605 -> find("iso-8859-${page - 28590}")
        in 1250..1258, 874 -> find("windows-$page")
        else -> find("cp$page") ?: find("ibm$page")
    }

    /** Il testo di [bytes]: con [charset] se c'è, altrimenti UTF-8 e, se non lo è, la codifica dei vecchi Windows. */
    fun decode(bytes: ByteArray, charset: Charset? = null): String = String(bytes, charset ?: if (isUtf8(bytes)) Charsets.UTF_8 else WINDOWS).removePrefix("\uFEFF")

    private fun isUtf8(bytes: ByteArray): Boolean {
        val input = ByteBuffer.wrap(bytes)
        if (Charsets.UTF_8.newDecoder().decode(input, CharBuffer.allocate(bytes.size), false).isError) return false
        // un testo tagliato può finire a metà di una lettera; uno intero no
        return !input.hasRemaining() || bytes.size >= Mail.MAX_BODY
    }
}
