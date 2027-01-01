package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.studio.Pieces
import net.maxeo.casadoc.video.VideoProjects
import java.io.ByteArrayOutputStream

/** [Pieces] come li legge la pagina. */
internal object PieceWriter {
    private const val QUALITY = 92

    fun write(p: Pieces, revision: Long, at: Long): ByteArray {
        val shots = ArrayList<Bitmap>()
        fun shot(b: Bitmap?) = b?.let { shots += it; JsonNumber(shots.size - 1L) }
        fun color(c: Int) = JsonText("#%06x".format(c and 0xFFFFFF))
        fun number(f: Float) = JsonNumber(f.toBigDecimal().toPlainString())
        val about = JsonObject(
            "revision" to JsonNumber(revision), "at" to JsonNumber(at), "width" to JsonNumber(p.width.toLong()), "height" to JsonNumber(p.height.toLong()), "fill" to JsonBool(p.fill), "dark" to number(p.dark),
            "layers" to JsonArray(p.layers.map { l ->
                JsonObject("id" to JsonText(l.id), "over" to JsonBool(l.over), "look" to l.look?.let(VideoProjects::look), "first" to shot(l.first), "other" to shot(l.other), "shape" to l.shape?.let(::number),
                    "otherShape" to l.otherShape?.let(::number), "clear" to JsonBool(l.clear), "framing" to l.framing?.let { f -> JsonObject("x" to number(f.x), "y" to number(f.y), "zoom" to number(f.zoom)) },
                    "white" to color(l.white), "accent" to color(l.accent), "ground" to color(l.ground))
            }),
            "titles" to JsonArray(p.titles.map { (id, b) -> JsonObject("id" to JsonText(id), "shot" to shot(b)) }),
        )
        val out = ByteArrayOutputStream(1 shl 20)
        out.write(Channel.message(Channel.NEWS, about, null))
        for (b in shots) {
            val clear = transparent(b)
            val bytes = ByteArrayOutputStream(1 shl 18).also { b.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
            out.write(Channel.message(Channel.PICTURE, JsonObject("type" to JsonText(if (clear) "image/png" else "image/jpeg")), bytes))
        }
        return out.toByteArray()
    }

    private fun transparent(b: Bitmap): Boolean {
        if (!b.hasAlpha()) return false
        val line = IntArray(b.width)
        return (0 until b.height).any { y ->
            b.getPixels(line, 0, b.width, 0, y, b.width, 1)
            line.any { it ushr 24 < 255 }
        }
    }
}
