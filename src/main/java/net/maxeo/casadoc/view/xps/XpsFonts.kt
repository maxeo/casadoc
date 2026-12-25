package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException

/** I caratteri incorporati, chiamati per numero: l'ultimo usato resta pronto, gli altri si rileggono. */
internal class XpsFonts(private val parts: XpsParts) {
    private val loaded = object : LinkedHashMap<String, XpsFont?>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, XpsFont?>) = size > MAX_LOADED
    }

    /** Il numero del carattere scritto in [name]; -1 se manca. */
    fun number(name: String) = parts.names.indexOfFirst { it.equals(name, true) }

    fun font(name: String): XpsFont? = loaded.getOrPut(name.lowercase()) {
        if (!parts.has(name) || parts.size(name) > MAX_FONT) return@getOrPut null
        try {
            parts.bytes(name)?.let { XpsFont(readable(it, name)) }
        } catch (e: UnreadableException) {
            null
        } catch (e: IndexOutOfBoundsException) {
            null
        }
    }

    fun resource(number: String): PageResource? = number.toIntOrNull()?.let(parts.names::getOrNull)?.let(::font)?.let { PageResource("font/ttf", it.web()) }

    companion object {
        private const val MAX_FONT = 40L shl 20
        private const val MAX_LOADED = 6

        /** Toglie l'offuscamento: i primi 32 byte sono mescolati col GUID che dà il nome al file, letto dalla fine. */
        fun readable(b: ByteArray, name: String): ByteArray {
            if (XpsFont.isFont(b)) return b
            val guid = name.substringAfterLast('/').substringBeforeLast('.').filter { Character.digit(it, 16) >= 0 }
            if (guid.length != 32 || b.size < 32) return b
            val key = ByteArray(16) { guid.substring(30 - it * 2, 32 - it * 2).toInt(16).toByte() }
            val out = b.copyOf()
            for (i in 0 until 32) out[i] = (out[i].toInt() xor key[i % 16].toInt()).toByte()
            return out
        }
    }
}
