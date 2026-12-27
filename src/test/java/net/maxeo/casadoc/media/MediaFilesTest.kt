package net.maxeo.casadoc.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.Charset

class MediaFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray = ByteArray(0)) = File(folder.root, name).apply { writeBytes(bytes) }

    // ---------------------------------------------------------------- testi

    @Test
    fun decodesOldAndNewText() {
        val text = "Perché no? «Città» – €5"
        assertEquals(text, TextFiles.decode(text.toByteArray()))
        assertEquals(text, TextFiles.decode(text.toByteArray(Charset.forName("windows-1252"))))
        assertEquals(text, TextFiles.decode(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + text.toByteArray()))
        assertEquals(text, TextFiles.decode(byteArrayOf(0xff.toByte(), 0xfe.toByte()) + text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, TextFiles.decode(text.toByteArray(Charsets.UTF_16BE)))
        assertEquals("", TextFiles.decode(ByteArray(0)))
    }

    // ---------------------------------------------------------------- sottotitoli

    @Test
    fun findsSubtitlesBesideTheVideo() {
        val video = file("Film.2020.mkv")
        listOf("Film.2020.en.srt", "Film.2020.ita.srt", "film.2020.ASS", "Film.2020.txt", "Film.srt", "Film.2020bis.srt").forEach { file(it) }
        assertEquals(listOf("film.2020.ASS", "Film.2020.ita.srt", "Film.2020.en.srt"), Subtitles.beside(video).map { it.name })
        assertEquals("it", Subtitles.languageOf("Film.2020.ita.srt", "Film.2020"))
        assertEquals("en", Subtitles.languageOf("Film.2020.english.srt", "Film.2020"))
        assertNull(Subtitles.languageOf("Film.2020.srt", "Film.2020"))
    }

    @Test
    fun recognizesSubtitlesByContent() {
        fun kind(t: String) = Subtitles.parse("x.txt", null, t)?.kind
        assertEquals(SubtitleKind.SRT, kind("1\r\n00:00:01,000 --> 00:00:02,000\r\nCiao\r\n"))
        assertEquals(SubtitleKind.VTT, kind("WEBVTT\n\n00:01.000 --> 00:02.000\nCiao"))
        assertEquals(SubtitleKind.ASS, kind("[Script Info]\nScriptType: v4.00+\n"))
        assertNull(kind("una lettera qualunque"))
    }

    @Test
    fun convertsFrameSubtitles() {
        val s = Subtitles.parse("x.sub", null, "{1}{1}25\r\n{25}{50}{y:i}Uno|due\r\n{100}{}Tre\r\n")!!
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nUno\ndue\n\n2\n00:00:04,000 --> 00:00:08,000\nTre\n\n", s.text)
        Subtitles.parse("x.sub", null, "{99999999999999999999999}{1}ciao\n{25}{50}Uno\n")
        assertTrue(Subtitles.parse("x.sub", null, "{50}{100}Ciao", 50.0)!!.text.startsWith("1\n00:00:01,000 --> 00:00:02,000\nCiao"))
    }

    @Test
    fun convertsSubViewer() {
        val s = Subtitles.parse("x.sub", null, "[INFORMATION]\n[SUBTITLE]\n01:00:01.50,01:00:03.00\nUno[br]due\n\n")!!
        assertEquals("1\n01:00:01,500 --> 01:00:03,000\nUno\ndue\n\n", s.text)
    }

    // ---------------------------------------------------------------- parole

    @Test
    fun readsLyrics() {
        val l = Lyrics.parse("[ar:Tizio]\n[offset:500]\n[00:10.50][01:00.5]Ritornello\n[00:05]<00:05.10>Pri<00:05.40>ma\nsenza tempo\n")
        assertEquals(listOf(4.5 to "Prima", 10.0 to "Ritornello", 60.0 to "Ritornello"), l.map { it.start to it.text })
        assertEquals(-1, Lyrics.current(l, 1.0))
        assertEquals(1, Lyrics.current(l, 30.0))
        file("Canzone.LRC", "[00:01.00]Sì".toByteArray(Charset.forName("windows-1252")))
        assertEquals("Sì", Lyrics.beside(file("canzone.mp3")).single().text)
    }

    // ---------------------------------------------------------------- posizioni

    @Test
    fun remembersPositions() {
        val store = File(folder.root, "a/positions.txt")
        val film = file("film.mp4", ByteArray(100))
        Positions(store).put(film, 61.5, 600.0)
        assertEquals(61.5, Positions(store).get(film), 0.0)
        // lo stesso file da un'altra parte, e un altro con lo stesso nome
        assertEquals(61.5, Positions(store).get(File(folder.newFolder(), "film.mp4").apply { writeBytes(ByteArray(100)) }), 0.0)
        assertEquals(0.0, Positions(store).get(File(folder.newFolder(), "film.mp4").apply { writeBytes(ByteArray(99)) }), 0.0)
        Positions(store).put(film, 595.0, 600.0)
        assertEquals(0.0, Positions(store).get(film), 0.0)
        Positions(store).put(film, 1.0, 600.0)
        assertEquals(0.0, Positions(store).get(film), 0.0)
        store.writeText("rovinato\nx y\n\n")
        assertEquals(0.0, Positions(store).get(film), 0.0)
    }

    @Test
    fun forgetsTheOldestPositions() {
        val store = File(folder.root, "p.txt")
        val p = Positions(store)
        val files = List(Positions.MAX + 5) { File(folder.root, "$it.mp4") }
        for (f in files) p.put(f, 10.0, 100.0)
        assertEquals(0.0, p.get(files[4]), 0.0)
        assertEquals(10.0, Positions(store).get(files[5]), 0.0)
        assertEquals(Positions.MAX, store.readLines().size)
    }

    // ---------------------------------------------------------------- MP4

    private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()
    private fun box(type: String, vararg parts: ByteArray) = bytes { writeInt(8 + parts.sumOf { it.size }); writeBytes(type); parts.forEach(::write) }
    private fun ints(vararg x: Int) = bytes { x.forEach(::writeInt) }

    private fun track(id: Int, handler: String, codec: String, table: List<ByteArray> = emptyList(), refs: ByteArray = ByteArray(0)) = box("trak",
        box("tkhd", ints(0, 0, 0, id, 0)), refs,
        box("mdia", box("mdhd", ints(0, 0, 0, 1000, 0)), box("hdlr", ints(0, 0), handler.toByteArray(), ints(0, 0, 0)),
            box("minf", box("stbl", box("stsd", ints(0, 1), box(codec, ByteArray(8))), *table.toTypedArray()))))

    private fun nero(vararg c: Pair<Int, String>) = box("udta", box("chpl", ints(0x01000000, 0), bytes {
        writeByte(c.size)
        for ((s, t) in c) { writeLong(s * 10_000_000L); t.toByteArray().let { writeByte(it.size); write(it) } }
    }))

    @Test
    fun readsNeroChapters() {
        val f = file("libro.m4b", box("ftyp", "M4B ".toByteArray()) + box("moov", track(1, "soun", "mp4a"), nero(0 to "Città", 90 to "")))
        assertEquals(listOf(0.0 to "Città", 90.0 to "Capitolo 2"), Mp4.chapters(f).map { it.start to it.title })
        assertEquals(null to "mp4a", Mp4.codecs(f))
    }

    @Test
    fun readsQuickTimeChapters() {
        val titles = listOf("Uno", "Due", "Tre").map { t -> bytes { writeShort(t.length); writeBytes(t); writeInt(0) } }
        val head = box("ftyp", "M4B ".toByteArray())
        val at = head.size + 8
        val text = track(2, "text", "text", listOf(box("stts", ints(0, 2, 1, 5000, 2, 7000)), box("stsz", ints(0, 0, 3), ints(*titles.map { it.size }.toIntArray())),
            box("stsc", ints(0, 2, 1, 2, 1, 2, 1, 1)), box("stco", ints(0, 2, at, at + titles[0].size * 2))))
        val f = file("libro.m4b", head + box("mdat", *titles.toTypedArray()) + box("moov", track(1, "soun", "mp4a", refs = box("tref", box("chap", ints(2)))), text))
        assertEquals(listOf(0.0 to "Uno", 5.0 to "Due", 12.0 to "Tre"), Mp4.chapters(f).map { it.start to it.title })
    }

    @Test
    fun survivesBrokenMp4() {
        val good = box("ftyp", "M4B ".toByteArray()) + box("moov", track(1, "soun", "mp4a"), nero(0 to "Uno", 9 to "Due"))
        for (n in good.indices step 3) Mp4.chapters(file("taglio.m4b", good.copyOf(n)))
        val random = java.util.Random(7)
        repeat(300) {
            val b = good.copyOf()
            repeat(4) { b[random.nextInt(b.size)] = random.nextInt().toByte() }
            val f = file("rotto.m4b", b)
            Mp4.chapters(f)
            Probe.of(f)
        }
    }

    // ---------------------------------------------------------------- formati

    @Test
    fun namesForeignFormats() {
        val wmv = Probe.of(file("a.wmv", ints(0x3026b275, 0x8e66cf11.toInt()) + ByteArray(40) + ints(0xc0ef19bc.toInt(), 0x4d5bcf11)))
        assertTrue(wmv.foreign)
        assertEquals("Questo telefono non sa leggere il video «Gita»: il formato è Windows Media (WMV).", MediaProblem.of("Gita", true, wmv, null).toString())
        assertTrue(Probe.of(file("a.mpg", ints(0x1ba, 0x21000100) + ByteArray(20))).foreign)
        assertEquals("RealMedia", Probe.of(file("a.rm", ".RMF".toByteArray() + ByteArray(20))).container)
        assertEquals("Apple ProRes", Probe.of(file("a.mov", box("ftyp", "qt  ".toByteArray()) + box("moov", track(1, "vide", "apcn")))).video)
        val broken = Probe.of(file("a.mp4", ByteArray(50)))
        assertEquals("Il video «Gita» è rovinato o incompleto, e non si riesce a leggere.", MediaProblem.of("Gita", true, broken, null).toString())
        assertEquals("Questo telefono non sa leggere l'audio «Voce»: il formato è DTS.", MediaProblem.of("Voce", false, broken, "audio/vnd.dts").toString())
    }

    @Test
    fun takesTheSoundOutOfOgv() {
        fun page(serial: Int, first: Boolean, body: ByteArray) = "OggS".toByteArray() + byteArrayOf(0, if (first) 2 else 0) + ByteArray(8) + byteArrayOf(serial.toByte(), 0, 0, 0) + ByteArray(8) + byteArrayOf(1, body.size.toByte()) + body
        val theora = byteArrayOf(0x80.toByte()) + "theora1".toByteArray()
        val vorbis = byteArrayOf(1) + "vorbis1".toByteArray()
        val f = file("a.ogv", page(1, true, theora) + page(2, true, vorbis) + page(1, false, ByteArray(200)) + page(2, false, ByteArray(9) { 7 }))
        val p = Probe.of(f)
        assertEquals(listOf("Ogg Theora", "Vorbis", true), listOf(p.video, p.audio, p.foreign))
        val out = File(folder.root, "a.ogg")
        Ogg.extract(f, Ogg.tracks(f).first { it.codec == "Vorbis" }.serial, out) { }
        assertTrue(out.readBytes().contentEquals(page(2, true, vorbis) + page(2, false, ByteArray(9) { 7 })))
    }

    @Test
    fun readsAiffShape() {
        // 44100 Hz scritto come numero a 80 bit
        val comm = bytes { writeShort(2); writeInt(1000); writeShort(24); writeShort(0x400e); writeLong(0xac44L shl 48) }
        val s = AiffExtractor.shapeOf(comm)!!
        assertEquals(listOf(2, 44100, 24, 6), listOf(s.channels, s.rate, s.bits, s.frame))
        assertNull(AiffExtractor.shapeOf(comm + "ima4".toByteArray()))
    }

    @Test
    fun writesHoursOnlyWhenNeeded() {
        assertEquals(listOf("04:05", "1:04:05"), listOf(longClock(245.0), longClock(3845.0)))
    }
}
