package net.maxeo.casadoc.convert.media

import net.maxeo.casadoc.format.WebmOpus
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException

/** Da un MP4 a un Matroska, con file piccoli fatti qui: i campioni sono numeri riconoscibili, non video veri. */
class MatroskaTest {
    @get:Rule val folder = TemporaryFolder()

    // ------------------------------------------------ un MP4 minimo

    private fun ints(vararg n: Int) = ByteBuffer.allocate(n.size * 4).apply { n.forEach(::putInt) }.array()
    private fun box(type: String, vararg parts: ByteArray) = parts.fold(ByteArray(0)) { a, b -> a + b }.let { ints(it.size + 8) + type.toByteArray(Charsets.ISO_8859_1) + it }

    private val avcC = byteArrayOf(1, 100, 0, 31, -1, -31)
    private val aac = byteArrayOf(0x11, 0x90.toByte())
    private fun picture(i: Int) = ByteArray(200 + i) { (i + it).toByte() }
    private fun sound(i: Int) = ByteArray(20) { (100 + i).toByte() }

    /**
     * [n] fotogrammi a 25 al secondo, uno intero ogni 25, coi B fuori ordine di tempo, e l'audio a 48 kHz. [start] è quello che la lista dei tratti toglie al video,
     * in fotogrammi; [turned] lo dichiara girato.
     */
    private fun mp4(n: Int, start: Int = 2, turned: Boolean = false, codec: String = "avc1"): File {
        val sounds = n * 40 * 48 / 1024
        val pictures = (0 until n).map(::picture)
        val audio = (0 until sounds).map(::sound)
        val head = box("ftyp", "isom".toByteArray(), ints(0))
        val first = head.size + 8
        val offsets = pictures.runningFold(first) { a, b -> a + b.size }
        // dopo ogni fotogramma intero, terne in cui il primo si vede per ultimo; i due d'attesa li toglie la lista dei tratti
        val shifts = (0 until n).flatMap { i -> listOf(1, if (i % 25 == 0) 2 else if (i % 25 % 3 == 1) 4 else 1) }
        fun trak(handler: String, scale: Int, edit: Int, entry: ByteArray, vararg table: ByteArray) = box("trak",
            box("tkhd", ints(0, 0, 0, 1, 0, 0, 0, 0, 0, 0), if (turned && handler == "vide") ints(0, 0x10000, 0, -0x10000, 0, 0, 0, 0, 0x40000000) else ints(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000), ints(0, 0)),
            box("edts", box("elst", ints(0, 1, n * 40, edit, 0x10000))),
            box("mdia", box("mdhd", ints(0, 0, 0, scale, 0, 0)), box("hdlr", ints(0, 0), handler.toByteArray(), ints(0, 0, 0)), box("minf", box("stbl", box("stsd", ints(0, 1), entry), *table))))
        val video = trak("vide", 25, start, box(codec, ByteArray(24), byteArrayOf(2, 0x80.toByte(), 1, 0x68), ByteArray(50), box("avcC", avcC)),
            box("stts", ints(0, 1, n, 1)), box("ctts", ints(0, n, *shifts.toIntArray())), box("stss", ints(0, (n + 24) / 25, *(0 until n step 25).map { it + 1 }.toIntArray())),
            box("stsz", ints(0, 0, n, *pictures.map { it.size }.toIntArray())), box("stsc", ints(0, 1, 1, 1, 1)), box("stco", ints(0, n, *offsets.dropLast(1).toIntArray())))
        val esds = box("esds", ints(0), byteArrayOf(3, 24, 0, 2, 0, 4, 16, 0x40) + ByteArray(12) + byteArrayOf(5, 2) + aac + byteArrayOf(6, 1, 2))
        val audioTrack = trak("soun", 48_000, 1024, box("mp4a", ByteArray(16), byteArrayOf(0, 2, 0, 16, 0, 0, 0, 0, 0xBB.toByte(), 0x80.toByte(), 0, 0), esds),
            box("stts", ints(0, 1, sounds, 1024)), box("stsz", ints(0, 20, sounds)), box("stsc", ints(0, 1, 1, sounds, 1)), box("co64", ints(0, 1, 0, offsets.last())))
        val data = pictures.fold(ByteArray(0)) { a, b -> a + b } + audio.fold(ByteArray(0)) { a, b -> a + b }
        return folder.newFile().apply { writeBytes(head + box("mdat", data) + box("moov", box("mvhd", ints(0, 0, 0, 1000, n * 40)), video, audioTrack)) }
    }

    // ------------------------------------------------ un lettore di EBML

    private class Node(val id: Int, val at: Int, val data: ByteArray) {
        val number get() = data.fold(0L) { a, b -> a shl 8 or (b.toLong() and 255) }
        val real get() = Double.fromBits(number)
        val text get() = String(data)
        val nodes by lazy { read(data) }
        fun all(id: Int) = nodes.filter { it.id == id }
        fun one(id: Int) = all(id).single()
    }

    private companion object {
        fun read(b: ByteArray): List<Node> {
            val out = ArrayList<Node>()
            var at = 0
            while (at < b.size) {
                val start = at
                val wide = Integer.numberOfLeadingZeros(b[at].toInt() and 255) - 23
                val id = (0 until wide).fold(0) { a, i -> a shl 8 or (b[at + i].toInt() and 255) }
                at += wide
                val long = Integer.numberOfLeadingZeros(b[at].toInt() and 255) - 23
                val size = (1 until long).fold((b[at].toInt() and (0xff shr long)).toLong()) { a, i -> a shl 8 or (b[at + i].toLong() and 255) }.toInt()
                at += long
                out += Node(id, start, b.copyOfRange(at, at + size))
                at += size
            }
            return out
        }
    }

    private class Block(val track: Int, val time: Long, val key: Boolean, val data: ByteArray)

    private fun Node.blocks() = all(0x1F43B675).flatMap { c ->
        val base = c.one(0xE7).number
        c.all(0xA3).map { Block(it.data[0].toInt() and 127, base + ByteBuffer.wrap(it.data, 1, 2).short, it.data[3].toInt() and 0x80 != 0, it.data.copyOfRange(4, it.data.size)) }
    }

    private fun mkv(from: File) = folder.newFile().also { Mp4ToMkv.copy(from, it) { _, _ -> } }

    @Test fun iCampioniSonoQuelliDellMp4() {
        val n = 260
        val (head, segment) = read(mkv(mp4(n)).readBytes())
        assertEquals("matroska", head.one(0x4282).text)
        val tracks = segment.one(0x1654AE6B).all(0xAE)
        assertEquals(listOf("V_MPEG4/ISO/AVC", "A_AAC"), tracks.map { it.one(0x86).text })
        assertArrayEquals(avcC, tracks[0].one(0x63A2).data)
        assertArrayEquals(aac, tracks[1].one(0x63A2).data)
        assertEquals(640L to 360L, tracks[0].one(0xE0).let { it.one(0xB0).number to it.one(0xBA).number })
        assertEquals(48_000.0 to 2L, tracks[1].one(0xE1).let { it.one(0xB5).real to it.one(0x9F).number })
        assertEquals(n * 40.0, segment.one(0x1549A966).one(0x4489).real, 45.0)

        val (pictures, sounds) = segment.blocks().partition { it.track == 1 }
        // nell'ordine di decodifica, byte per byte
        assertEquals(n, pictures.size)
        pictures.forEachIndexed { i, b -> assertArrayEquals(picture(i), b.data) }
        assertEquals((0 until n step 25).toList(), pictures.indices.filter { pictures[it].key })
        // e coi tempi di visione: tutti, una volta sola
        assertEquals((0 until n).map { it * 40L }, pictures.map { it.time }.sorted())
        assertNotEquals(pictures.map { it.time }, pictures.map { it.time }.sorted())
        // il primo pezzo di audio è la rincorsa, e non c'è
        assertArrayEquals(sound(1), sounds.first().data)
        assertEquals(0L, sounds.first().time)
        assertEquals(1024 * 1000L / 48_000, sounds[1].time)
    }

    @Test fun lIndicePortaAiFotogrammiInteri() {
        val segment = read(mkv(mp4(260)).readBytes())[1]
        val at = segment.nodes.associateBy { it.at.toLong() }
        for (s in segment.one(0x114D9B74).all(0x4DBB)) assertEquals(s.one(0x53AB).number, at.getValue(s.one(0x53AC).number).id.toLong())
        val cues = segment.one(0x1C53BB6B).all(0xBB)
        assertEquals((0 until 260 step 25).map { it * 40L }, cues.map { it.one(0xB3).number })
        for (c in cues) {
            val cluster = at.getValue(c.one(0xB7).one(0xF1).number)
            assertEquals(0x1F43B675, cluster.id)
            assertTrue(cluster.all(0xA3).any { it.data[0].toInt() and 127 == 1 && it.data[3].toInt() and 0x80 != 0 && cluster.one(0xE7).number + ByteBuffer.wrap(it.data, 1, 2).short == c.one(0xB3).number })
        }
    }

    @Test fun quelloCheUnMatroskaNonSaDireSiRifiuta() {
        fun refused(file: File) = assertThrows(Mp4Samples.Unsupported::class.java) { mkv(file) }
        // fotogrammi nascosti prima dell'inizio, video girato, un codec che non c'entra
        refused(mp4(60, start = 10))
        refused(mp4(60, turned = true))
        refused(mp4(60, codec = "mp4v"))
        refused(folder.newFile().apply { writeBytes(box("ftyp", ints(0))) })
        // un file tagliato a metà non fa niente di peggio
        val whole = mp4(60).readBytes()
        for (cut in whole.size - 3000 until whole.size step 97) assertThrows(java.io.IOException::class.java) { mkv(folder.newFile().apply { writeBytes(whole.copyOf(cut)) }) }
    }

    @Test fun siAnnullaAMeta() {
        var steps = 0
        assertThrows(CancellationException::class.java) { Mp4ToMkv.copy(mp4(260), folder.newFile()) { _, _ -> if (++steps == 3) throw CancellationException() } }
        assertEquals(3, steps)
    }

    @Test fun unWebmSiRileggeColLettoreDellApp() {
        val file = folder.newFile()
        val head = "OpusHead".toByteArray() + byteArrayOf(1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0)
        MatroskaWriter(file, true, listOf(MatroskaWriter.Track("V_VP9", null, 320, 180), MatroskaWriter.Track("A_OPUS", head, rate = 48_000, channels = 2, delay = 6_500_000))).use { w ->
            // un gruppo pesante si spezza anche senza fotogrammi interi
            for (i in 0 until 500) {
                if (i % 2 == 0) w.write(0, ByteArray(30_000), 30_000, i * 20_000L, i == 0)
                w.write(1, byteArrayOf(-4, i.toByte()), 2, i * 20_000L, true)
            }
            w.finish(10_000_000)
        }
        val (top, segment) = read(file.readBytes())
        assertEquals("webm", top.one(0x4282).text)
        assertEquals(6_500_000L, segment.one(0x1654AE6B).all(0xAE)[1].one(0x56AA).number)
        assertTrue(segment.all(0x1F43B675).all { it.data.size < 5 shl 20 })
        assertEquals(750, segment.blocks().size)
        val ogg = ByteArrayOutputStream()
        WebmOpus.toOgg(file.inputStream().buffered(), ogg)
        assertEquals("OggS", String(ogg.toByteArray(), 0, 4))
    }
}
