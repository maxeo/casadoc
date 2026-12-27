package net.maxeo.casadoc.photoedit.gl

import android.opengl.GLES30
import net.maxeo.casadoc.photoedit.PixelFile
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.zoom
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.IntBuffer
import kotlin.math.ceil
import kotlin.math.floor

/** Come si leggono i punti dal disco. */
interface Fetch {
    /** Fa [read] e poi, sul thread GL, [then]; vero se è già tutto fatto. */
    fun run(read: () -> IntArray, then: (IntArray) -> Unit): Boolean

    /** Subito, aspettando: per scrivere un file. */
    object Now : Fetch {
        override fun run(read: () -> IntArray, then: (IntArray) -> Unit): Boolean {
            then(read())
            return true
        }
    }
}

/** Le immagini dei livelli in memoria video: solo la zona e la riduzione che servono. */
internal class Textures(private val store: PixelStore, private val fetch: Fetch) : Closeable {
    /** Il pezzo in ([left], [top]) di un'immagine ridotta di [width] × [height] punti; [way] porta quei punti a quelli del disegno. */
    class Piece(val texture: Int, val left: Int, val top: Int, val width: Int, val height: Int, val way: Affine)

    private class Held(val texture: Int, val level: Int, val left: Int, val top: Int, val w: Int, val h: Int) {
        var used = 0L
        fun covers(l: Int, t: Int, r: Int, b: Int) = l >= left && t >= top && r <= left + w && b <= top + h
    }

    /** [layer]: chi usa il pezzo; quella intera serve a tutti, e ha quante volte è ridotta. */
    private data class Key(val name: String, val layer: String)

    private val held = HashMap<Key, Held>()
    private var turn = 0L
    private var pending = HashSet<Key>()
    private val now get() = fetch === Fetch.Now
    val waiting get() = pending.isNotEmpty()

    /** Dall'ultimo disegno è arrivato qualche pezzo: quello che si era tenuto da parte non vale più. */
    var changed = false
        private set
    private var arrived = false

    fun next() {
        turn++
        changed = arrived
        arrived = false
        // quello che non si usa da un po' si butta
        for ((k, h) in held.toList()) if (turn - h.used > if (now) 2 else 90) drop(k)
    }

    private fun drop(k: Key) {
        held.remove(k)?.let { GLES30.glDeleteTextures(1, intArrayOf(it.texture), 0) }
    }

    /** L'immagine [ref] messa da [way], per quello che se ne vede in [view]; null se non se ne vede niente. */
    fun get(ref: PixelRef, way: Affine, view: View, channels: Int, layer: String): Piece? {
        val seen = way.inverse().around(Box(0.0, 0.0, view.width.toDouble(), view.height.toDouble()))
        val box = Box(maxOf(0.0, seen.left), maxOf(0.0, seen.top), minOf(ref.width.toDouble(), seen.right), minOf(ref.height.toDouble(), seen.bottom))
        if (box.width <= 0 || box.height <= 0) return null
        val file = store.file(ref.name)
        var level = 0
        while (level + 1 < file.levelCount && way.zoom * (2 shl level) <= 1.0001) level++
        val base = (0 until file.levelCount).first { maxOf(file.widthAt(it), file.heightAt(it)) <= BASE || it == file.levelCount - 1 }
        val whole = !now && level >= base
        val (w, h) = file.widthAt(level) to file.heightAt(level)
        val s = 1.0 / (1 shl level)
        fun bounds(margin: Int) = intArrayOf((floor(box.left * s).toInt() - margin).coerceAtLeast(0), (floor(box.top * s).toInt() - margin).coerceAtLeast(0), (ceil(box.right * s).toInt() + margin).coerceAtMost(w), (ceil(box.bottom * s).toInt() + margin).coerceAtMost(h))
        val need = bounds(2)
        val key = Key(ref.name, if (whole) "#$level" else layer)
        val found = held[key]?.takeIf { (it.level == level || !now && it.level < level) && it.covers(need[0], need[1], need[2], need[3]).or(it.level != level && coversFiner(it, box)) }
        if (found != null) return piece(found, file, way)
        val area = if (whole) intArrayOf(0, 0, w, h) else if (now) need else bounds(192)
        if (now || whole) {
            load(key, ref, level, area, channels)
            return piece(held.getValue(key), file, way)
        }
        if (pending.add(key)) fetch.run({ read(ref, level, area) }) {
            pending -= key
            put(key, level, area, channels, it)
            arrived = true
        }
        // intanto si vede quella intera, meno nitida
        val rough = Key(ref.name, "#$base")
        if (rough !in held) load(rough, ref, base, intArrayOf(0, 0, file.widthAt(base), file.heightAt(base)), channels)
        return piece(held.getValue(rough), file, way)
    }

    private fun coversFiner(h: Held, box: Box): Boolean {
        val s = 1.0 / (1 shl h.level)
        return h.covers(floor(box.left * s).toInt(), floor(box.top * s).toInt(), ceil(box.right * s).toInt(), ceil(box.bottom * s).toInt())
    }

    private fun read(ref: PixelRef, level: Int, a: IntArray) = store.read(ref, level, a[0], a[1], a[2] - a[0], a[3] - a[1])

    private fun load(key: Key, ref: PixelRef, level: Int, area: IntArray, channels: Int) = put(key, level, area, channels, read(ref, level, area))

    private fun put(key: Key, level: Int, a: IntArray, channels: Int, pixels: IntArray) {
        drop(key)
        val (w, h) = a[2] - a[0] to a[3] - a[1]
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
        Compositor.smooth(GLES30.GL_TEXTURE_2D, false)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        if (channels == 1) GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, w, h, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(ByteArray(w * h) { pixels[it].toByte() }))
        else GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, IntBuffer.wrap(pixels))
        if (GLES30.glGetError() == GLES30.GL_OUT_OF_MEMORY) throw OutOfMemoryError("GL")
        held[key] = Held(id[0], level, a[0], a[1], w, h).also { it.used = turn }
    }

    private fun piece(h: Held, file: PixelFile, way: Affine): Piece {
        h.used = turn
        val grow = (1 shl h.level).toDouble()
        return Piece(h.texture, h.left, h.top, file.widthAt(h.level), file.heightAt(h.level), Affine(grow, 0.0, 0.0, 0.0, grow, 0.0).then(way))
    }

    override fun close() {
        held.keys.toList().forEach(::drop)
    }

    private companion object {
        /** Fino a questo lato un'immagine si tiene intera. */
        const val BASE = 2048
    }
}
