package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.archive.Names
import java.text.Normalizer
import java.util.Locale

/** I nomi dei file dentro lo ZIP: validi dappertutto, mai due uguali, e del percorso del telefono non resta niente. */
internal class MediaNames {
    private val taken = HashSet<String>()

    fun name(of: String): String {
        val clean = clean(of)
        val extension = clean.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 10 && it.length < clean.length - 1 }?.let { ".$it" }.orEmpty()
        val base = clean.removeSuffix(extension)
        // Windows e Mac non distinguono le maiuscole
        return generateSequence(1) { it + 1 }.map { if (it == 1) clean else "$base ($it)$extension" }.first { taken.add(it.lowercase(Locale.ROOT)) }
    }

    companion object {
        private val RESERVED = Regex("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?")

        fun clean(name: String): String {
            val plain = Normalizer.normalize(SafeXml.clean(name), Normalizer.Form.NFC).filter { Character.getType(it).toByte() != Character.FORMAT }
            val short = Names.forDisk(plain.trim().trimEnd('.', ' ')).trimStart('.', ' ').ifEmpty { "media" }
            return if (RESERVED.matches(short)) "_$short" else short
        }

        /** Come indirizzo, un pezzo alla volta: solo lettere e cifre senza accenti restano com'erano. */
        fun encode(part: String) = buildString {
            for (b in part.toByteArray()) {
                val c = (b.toInt() and 255).toChar()
                if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-_.~") append(c) else append('%').append("%02X".format(Locale.ROOT, b.toInt() and 255))
            }
        }

        /** Le sequenze `%xx` tornano caratteri; quelle sbagliate restano com'erano. */
        fun decode(text: String): String {
            if ('%' !in text) return text
            val out = java.io.ByteArrayOutputStream(text.length)
            var i = 0
            while (i < text.length) {
                val byte = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).takeIf { h -> h.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }?.toInt(16) else null
                if (byte != null) {
                    out.write(byte)
                    i += 3
                } else {
                    val n = Character.charCount(text.codePointAt(i))
                    out.write(text.substring(i, i + n).toByteArray())
                    i += n
                }
            }
            return Names.decode(out.toByteArray())
        }
    }
}
