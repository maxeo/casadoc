package net.maxeo.casadoc.soundedit

import android.os.Build
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.audio.ChapterWriter
import net.maxeo.casadoc.audio.SpeechFile
import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.convert.media.Mp4Samples
import net.maxeo.casadoc.convert.media.SoundSink
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.media.Mp4
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.soundedit.SoundCommands.AT
import net.maxeo.casadoc.soundedit.SoundCommands.FADE_IN
import net.maxeo.casadoc.soundedit.SoundCommands.FADE_OUT
import net.maxeo.casadoc.soundedit.SoundCommands.FILES
import net.maxeo.casadoc.soundedit.SoundCommands.FROM
import net.maxeo.casadoc.soundedit.SoundCommands.GAIN
import net.maxeo.casadoc.soundedit.SoundCommands.INDEX
import net.maxeo.casadoc.soundedit.SoundCommands.PIECE
import net.maxeo.casadoc.soundedit.SoundCommands.TO
import net.maxeo.casadoc.video.SaveFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** Il taglio di un audio sui codificatori veri: si misura sempre il file che ne esce, riletto come lo legge l'app. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class SoundCutDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CasadocApp
    private val desk = app.soundDesk
    private val folder = File(app.cacheDir, "prova suoni")
    private val quiet = Progress { _, _, _ -> }

    @Before fun start() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow").let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { i -> i.readBytes() } }
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun clean() {
        folder.deleteRecursively()
        app.library.list().filter { it.title.startsWith("prova") }.forEach { app.library.delete(it.id) }
    }

    // ---------------------------------------------------------------- suoni di prova

    private class Sound(val rate: Int, val channels: Int, val all: ShortArray) {
        val frames get() = all.size / channels
        fun left() = ShortArray(frames) { all[it * channels] }
    }

    /** Un fruscio grave, diverso in ogni punto: si riconosce da dove viene anche dopo un codificatore. */
    private fun rustle(rate: Int, channels: Int, seconds: Int, seed: Long = 7): Sound {
        val r = Random(seed)
        val low = DoubleArray(channels * 2)
        return Sound(rate, channels, ShortArray(rate * seconds * channels) { i ->
            val c = i % channels
            low[c * 2] += .2 * (r.nextDouble() * 2 - 1 - low[c * 2])
            low[c * 2 + 1] += .2 * (low[c * 2] - low[c * 2 + 1])
            (low[c * 2 + 1] * 60_000).toInt().coerceIn(-32_000, 32_000).toShort()
        })
    }

    private fun tone(rate: Int, seconds: Int, hertz: Double) = Sound(rate, 1, ShortArray(rate * seconds) { (sin(2 * PI * hertz * it / rate) * 16_000).toInt().toShort() })

    private fun write(name: String, s: Sound) = File(folder, name).also { f ->
        SoundSink.open(f, Target.valueOf(f.extension.uppercase()), s.rate, s.channels, 192).use { to ->
            for (at in s.all.indices step 8_192) s.all.copyOfRange(at, minOf(at + 8_192, s.all.size)).let { to.write(it, it.size) }
            to.finish()
        }
    }

    private fun read(f: File): Sound {
        val all = ArrayList<ShortArray>()
        var (rate, channels) = 0 to 0
        FileSource(app, f, null, exact = true).let { src ->
            rate = src.rate
            channels = src.channels
            src.read(0) { b, n -> all.add(b.copyOf(n)) }
        }
        val whole = ShortArray(all.sumOf { it.size })
        all.fold(0) { at, b -> b.copyInto(whole, at); at + b.size }
        return Sound(rate, channels, whole)
    }

    // ---------------------------------------------------------------- una sessione

    private inner class Quiet : SoundHost {
        override val media: SoundMedia get() = desk
        override fun keep(w: SoundWork) {}
        override fun say(text: UiText) {}
        override fun task(block: suspend () -> Unit): Job = app.scope.launch(Dispatchers.Main) { block() }
        override fun file(name: String) = File(name)
        override fun measure(w: SoundWork) {}
    }

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }
    private fun open(f: File, origin: PhotoPlace = PhotoPlace(f.path, folder.path), title: String = f.nameWithoutExtension): SoundWork = desk.maps.of(f) {}.let { desk.fresh(f, title, origin) }.let { make -> main { make(Quiet()) } }

    /** Scrive [p] senza passare dalle cartelle dell'app. */
    private fun export(w: SoundWork, format: SaveFormat, name: String = "esce", p: SoundProject = w.project): File = File(folder, "$name.${format.extension}").also { out ->
        val measured = p.files.fold(p) { q, f -> SoundEdits.measured(q, f, desk.maps.of(f) {}.length) }
        val own = SoundTags.of(w.file)
        SoundExport.write(app, out, measured, format, SoundTags(own.title, own.artist, own.album, own.cover, SoundChapters.of(measured, w.chapters)), { FileSource(app, it, desk.maps.known(it), exact = true) }, "", quiet)
    }

    /** Di quanti campioni [want] è spostato in [got] intorno a [at], e quanto si somigliano: 1 è uguale. */
    private fun shift(want: ShortArray, got: ShortArray, at: Int, reach: Int = 4_000, size: Int = 12_000): Pair<Int, Double> {
        var best = 0 to -1.0
        for (by in -reach..reach) {
            if (at + by < 0 || at + by + size > got.size) continue
            var (xy, xx, yy) = Triple(0.0, 0.0, 0.0)
            for (i in 0 until size step 3) {
                val (x, y) = want[at + i].toDouble() to got[at + by + i].toDouble()
                xy += x * y
                xx += x * x
                yy += y * y
            }
            val like = xy / sqrt(xx * yy + 1)
            if (like > best.second) best = by to like
        }
        return best
    }

    private fun log(text: String) = Log.i("SoundProbe", text).let {}

    // ---------------------------------------------------------------- i tagli

    /** Tre pezzi presi qua e là, da ogni tipo di file in ogni formato: nel file che esce ogni pezzo è al suo posto. */
    @Test fun cutsAreWhereTheyWerePut() {
        val sound = rustle(44_100, 2, 50)
        val sources = listOf("wav", "m4a", "mp3", "flac", "opus").map { write("da.$it", sound) }
        val spans = listOf(3_210_000L to 5_987_000L, 27_654_321L to 31_000_001L, 41_111_111L to 46_222_222L)
        for (f in sources) {
            val whole = read(f)
            val w = open(f)
            val total = w.project.length
            main {
                // si tiene solo quello che serve, dal fondo
                w.run(SoundCommands.cut(FROM of spans[2].second, TO of total))
                w.run(SoundCommands.cut(FROM of spans[1].second, TO of spans[2].first))
                w.run(SoundCommands.cut(FROM of spans[0].second, TO of spans[1].first))
                w.run(SoundCommands.cut(FROM of 0L, TO of spans[0].first))
            }
            assertEquals(3, w.project.pieces.size)
            assertEquals(spans.sumOf { it.second - it.first }, w.project.length)
            // un pezzo comincia dal campione del suo istante, e finisce dove comincia quello dopo
            val edges = spans.runningFold(0L) { at, (a, b) -> at + b - a }.map { (it * whole.rate / 1_000_000).toInt() }
            val starts = edges.dropLast(1)
            val want = spans.flatMapIndexed { i, (a, _) -> (a * whole.rate / 1_000_000).let { from -> List(edges[i + 1] - edges[i]) { whole.all[((from + it) * whole.channels).toInt()] } } }.toShortArray()
            val said = ArrayList<String>()
            for (format in if (f.extension == "wav") SoundExport.formats() else listOf(SaveFormat.WAV)) {
                val out = read(export(w, format))
                val got = out.left()
                if (format == SaveFormat.OPUS) {
                    // a 48000 i campioni sono altri: si confronta quanto dura
                    val off = got.size - w.project.length * 48 / 1000
                    said += "$format durata ${off * 1000f / 48_000} ms"
                    assertTrue("$format da ${f.extension}: $off", abs(off) < 48_000 / 25)
                    continue
                }
                val offs = starts.map { shift(want, got, it + 1_500) }
                said += "$format spostati di ${offs.map { it.first }} campioni (somiglianza ${offs.map { "%.4f".format(it.second) }}), durata ${got.size - want.size} campioni in più"
                log("da ${f.extension} in $format: ${said.last()}")
                val exact = format == SaveFormat.WAV || format == SaveFormat.FLAC
                assertTrue("da ${f.extension} in $format: $said", offs.all { it.second > if (exact) .9999 else .95 })
                assertEquals("da ${f.extension} in $format: $said", 1, offs.map { it.first }.distinct().size)
                if (exact) {
                    assertEquals("$said", 0, offs[0].first)
                    assertTrue("$said", abs(got.size - want.size) <= 2)
                    // fuori dalle giunte, e dai due estremi che sfumano, è proprio lo stesso campione, o quello che ridà il decodificatore partendo da un altro punto
                    val join = out.rate * 6 / 1000
                    val worst = want.indices.filter { i -> i < got.size && i in join until want.size - join && starts.drop(1).none { i in it - 3 until it + join } }.maxOf { abs(want[it] - got[it]) }
                    log("da ${f.extension} in $format: il campione più lontano dista $worst")
                    assertTrue("$worst", worst <= if (f.extension in setOf("wav", "flac")) 0 else 40)
                } else {
                    assertTrue("$format: $said", abs(offs[0].first) <= 2)
                    assertTrue("$format: $said", abs(got.size - want.size) <= 2)
                }
            }
            log("da ${f.extension}: $said")
        }
    }

    /** Una nota tagliata dove capita: nel file che esce, alla giunta, non c'è niente che salti. */
    @Test fun joinsDoNotClick() {
        val f = write("nota.wav", tone(44_100, 30, 210.0))
        val w = open(f)
        val cuts = listOf(2_001_234L to 3_004_321L, 6_000_777L to 9_123_456L, 12_345_678L to 20_000_003L)
        main { for ((a, b) in cuts.asReversed()) w.run(SoundCommands.cut(FROM of a, TO of b)) }
        for (format in SoundExport.formats()) {
            val out = read(export(w, format))
            val x = out.left()
            fun bend(at: Int) = (at - 600..at + 600).filter { it in 2 until x.size }.maxOf { abs(x[it] - 2 * x[it - 1] + x[it - 2]) }
            val joins = w.project.pieces.runningFold(0L) { at, p -> at + p.length }.drop(1).dropLast(1).map { bend((it * out.rate / 1_000_000).toInt()) }
            val still = listOf(.5, 1.5).map { bend((it * out.rate).toInt()) }
            log("giunte in $format: curva $joins, altrove $still; un taglio secco farebbe fino a 32000")
            assertTrue("$format $joins $still", joins.max() < 400)
        }
    }

    /** Una voce finta: note di 200 Hz con una pausa di tre secondi a metà, prima piano e poi forte. Col fiato, che come in una voce vera non si ripete mai uguale. */
    private fun speech(rate: Int) = Sound(rate, 1, Random(5).let { r -> ShortArray(rate * 50) { i ->
        val t = i.toDouble() / rate
        if (t % 1 > .8 || t in 24.0..27.0) 0 else ((((1..4).sumOf { sin(2 * PI * 200 * it * t) / it } + r.nextGaussian() * .1) * sin(PI * (t % 1) / .8)) * if (t < 24) 900 else 12_000).toInt().toShort()
    } })

    /** Velocità, volume uniforme e pause, da un MP3 a ogni formato: quanto dura il file che esce, a che altezza sta la voce e quanto si sente. */
    @Test fun speedLevelAndPauses() {
        val f = write("voce.mp3", speech(44_100))
        val w = open(f)
        main { w.measured(f, desk.maps.known(f)!!.length) }
        fun level(x: ShortArray, rate: Int, from: Double, to: Double) = (from * rate).toInt().let { a -> (to * rate).toInt().let { b -> 10 * kotlin.math.log10((a until b).sumOf { x[it].toDouble() * x[it] } / (b - a) / 32768 / 32768) } }
        fun height(x: ShortArray, rate: Int, at: Double): Double {
            val from = (at * rate).toInt()
            val n = rate / 10
            return rate / (rate / 300..rate / 120).maxBy { lag -> (from until from + n).sumOf { x[it].toDouble() * x[it + lag] } / sqrt((from until from + n).sumOf { x[it + lag].toDouble() * x[it + lag] } + 1) }.toDouble()
        }
        main {
            w.run(SoundCommands.pauses(SoundCommands.FLOOR of -50f, SoundCommands.LEAST of 1_000_000L))
            w.run(SoundCommands.filters(SoundCommands.LEVEL of true))
            w.run(SoundCommands.speed(SoundCommands.SPEED of 1.5f))
        }
        // dei tre secondi, e dell'ultimo respiro prima, ne restano tre decimi
        log("pause: ${w.project.pieces.map { it.start to it.end }}")
        assertEquals(2, w.project.pieces.size)
        assertTrue("${w.project.pieces}", abs(w.project.pieces[0].end - 23_950_000) < 80_000 && abs(w.project.pieces[1].start - 26_850_000) < 80_000)
        for (format in SoundExport.formats()) {
            val out = read(export(w, format))
            val x = out.left()
            val off = x.size * 1000.0 / out.rate - w.project.length / 1000.0
            val (low, high) = level(x, out.rate, 2.0, 14.0) to level(x, out.rate, 18.0, 29.0)
            val heights = listOf(2.2, 14.2, 20.9, 28.2).map { height(x, out.rate, it) }
            val top = x.maxOf { abs(it.toInt()) } / 32768f
            log("velocità e volume in $format: durata $off ms in più, altezza $heights, piano $low dB e forte $high dB (erano 22 dB di distanza), massimo $top")
            assertTrue("$format $off", abs(off) < if (format == SaveFormat.OPUS) 40.0 else 1.0)
            assertTrue("$format $heights", heights.all { abs(it - 200) < 4 })
            assertTrue("$format $low $high", abs(low - high) < 3)
            assertTrue("$format $top", top < if (format == SaveFormat.WAV || format == SaveFormat.FLAC) .892f else 1f)
        }
        // e quello che si ascolta è quello che si salva
        val saved = export(w, SaveFormat.WAV).readBytes()
        val heard = SoundStream(desk.mix(w.project, exact = false)).let { s -> ByteArrayOutputStream().also { s.write(0, s.size, it) }.toByteArray() }
        assertEquals(saved.size, heard.size)
        fun sample(b: ByteArray, i: Int) = (b[i].toInt() and 255) or (b[i + 1].toInt() shl 8)
        val far = (44 until saved.size step 2).map { abs(sample(saved, it) - sample(heard, it)) }
        log("ascoltato e salvato: diversi ${far.count { it > 0 }} campioni su ${far.size}, al massimo di ${far.max()}, il primo a ${far.indexOfFirst { it > 0 }}, l'ultimo a ${far.indexOfLast { it > 0 }}")
        assertTrue("${far.max()}", far.max() <= 40)
    }

    /** Quello che si ascolta è, byte per byte, il WAV che si salva: da qualunque punto lo si chieda. */
    @Test fun whatIsHeardIsWhatIsSaved() {
        val w = open(write("da.mp3", rustle(44_100, 2, 40)))
        main {
            w.run(SoundCommands.cut(FROM of 5_000_000L, TO of 21_000_000L))
            val p = w.project.pieces
            w.run(SoundCommands.volume(PIECE of p[1].id, GAIN of -5f))
            w.run(SoundCommands.fades(PIECE of p[1].id, FADE_IN of 800_000L, FADE_OUT of 1_500_000L))
            w.run(SoundCommands.move(PIECE of p[1].id, INDEX of 0))
        }
        val saved = export(w, SaveFormat.WAV).readBytes()
        val stream = SoundStream(desk.mix(w.project, exact = false))
        assertEquals(saved.size.toLong(), stream.size)
        for ((from, length) in listOf(0L to 200_000L, 44L to 1L, 1_000_001L to 77_777L, 3_300_003L to 400_000L, saved.size - 1_001L to 1_001L)) {
            val b = ByteArrayOutputStream().also { stream.write(from, length, it) }.toByteArray()
            assertEquals(length, b.size.toLong())
            val off = b.indices.step(2).filter { it + 1 < b.size && from + it + 1 < saved.size && from % 2 == 0L }.maxOfOrNull { i -> abs((b[i].toInt() and 255 or (b[i + 1].toInt() shl 8)) - (saved[from.toInt() + i].toInt() and 255 or (saved[from.toInt() + i + 1].toInt() shl 8))) } ?: 0
            assertTrue("da $from: $off", off <= 40)
        }
    }

    /** Un audio per canale e uno stereo, a frequenze diverse e di formati diversi: ne esce uno solo, lungo giusto, con tutti i pezzi. */
    @Test fun differentFilesTogether() {
        val (a, b, c) = Triple(write("voce.wav", tone(16_000, 6, 300.0)), write("musica.mp3", rustle(48_000, 2, 8)), write("altro.m4a", tone(44_100, 5, 600.0)))
        val w = open(a)
        main {
            w.run(SoundCommands.add(FILES of listOf(b.path, c.path)))
        }
        val end = System.currentTimeMillis() + 20_000
        while (main { w.project.pieces.size } < 3 && System.currentTimeMillis() < end) Thread.sleep(50)
        assertEquals(3, w.project.pieces.size)
        for (format in SoundExport.formats()) {
            val out = read(export(w, format))
            assertEquals("$format", 48_000 to 2, out.rate to out.channels)
            val want = desk.maps.known(a)!!.length + desk.maps.of(b) {}.length + desk.maps.of(c) {}.length
            val off = out.frames * 1000L / 48 - want
            log("misti in $format: durata ${off / 1000f} ms in più")
            assertTrue("$format $off", abs(off) < 60_000)
            fun level(at: Double, channel: Int) = (0 until 4_800).sumOf { abs(out.all[((at * 48_000).toInt() + it) * 2 + channel].toInt()) } / 4_800
            // una nota in un canale solo si sente da tutte e due le parti
            for (at in listOf(2.0, 17.0)) assertTrue("$format a $at: ${level(at, 0)} ${level(at, 1)}", level(at, 0) > 5_000 && abs(level(at, 0) - level(at, 1)) < 500)
            assertTrue(level(10.0, 0) > 500)
        }
    }

    // ---------------------------------------------------------------- quello che ci sta intorno

    /** Titolo, autore, copertina e capitoli: restano dove ci possono stare, i capitoli spostati. */
    @Test fun titleCoverAndChapters() {
        val cover = Samples.photo(File(folder, "copertina.jpg")).readBytes()
        val f = write("libro.m4a", rustle(44_100, 1, 40))
        SoundTags("Il faro", "Anna Prova", "Racconti", cover, listOf(SoundChapter(0, "Uno"), SoundChapter(12_000_000, "Due"), SoundChapter(25_000_000, "Tre"))).put(f, SaveFormat.M4A, 40_000_000)
        val w = open(f)
        assertEquals(listOf("Uno", "Due", "Tre"), w.chapters.getValue(f).map { it.title })
        main { w.run(SoundCommands.cut(FROM of 5_000_000L, TO of 15_000_000L)) }
        for (format in SoundExport.formats()) {
            val out = export(w, format)
            val t = SoundTags.of(out)
            if (format == SaveFormat.WAV) {
                assertNull(t.cover)
                continue
            }
            log("$format: ${t.title}, ${t.artist}, ${t.album}, copertina ${t.cover?.size}")
            assertEquals("$format", listOf("Il faro", "Anna Prova", "Racconti"), listOf(t.title, t.artist, t.album))
            assertTrue("$format ${t.cover?.size}", t.cover != null && t.cover!!.contentEquals(cover))
            if (format == SaveFormat.M4A) assertEquals(listOf(0L to "Uno", 15_000_000L to "Tre"), desk.chapters(out).filter { it.title != "Due" }.map { it.at to it.title })
            assertTrue("$format", abs(desk.maps.of(out) {}.length - w.project.length) < 100_000)
        }
    }

    /** I capitoli della lettura ad alta voce: in un file corto, che Android scrive con l'indice in testa, e in uno lungo; il suono resta com'era. */
    @Test fun spokenChaptersStay() {
        for (seconds in listOf(4, 400)) {
            val f = File(folder, "lettura $seconds.m4a")
            val second = ByteArray(24_000 * 2) { n -> if (n % 2 == 0) 0 else ((n / 80 % 2) * 40 - 20).toByte() }
            SpeechFile(f).use { out ->
                repeat(seconds) { out.add(second, second.size, 24_000) }
                out.finish()
            }
            fun samples() = Mp4Samples(f).use { it.tracks.single().sizes.toList() }
            fun index() = f.readBytes().let { b -> String(b, Charsets.ISO_8859_1) }.let { it.indexOf("moov") < it.indexOf("mdat") }
            val was = desk.maps.of(f) {}.length to samples()
            log("lettura di $seconds s: indice in testa ${index()}")
            ChapterWriter.write(f, listOf(0.0 to "Pagina 1", seconds / 2.0 to "Pagina 2"))
            assertEquals(listOf(0.0 to "Pagina 1", seconds / 2.0 to "Pagina 2"), Mp4.chapters(f).map { it.start to it.title })
            val copy = f.copyTo(File(folder, "lettura $seconds copia.m4a"), true)
            assertEquals(was, desk.maps.of(copy) {}.length to samples())
        }
    }

    /** Di un documento si taglia una registrazione: il file nuovo va fra le registrazioni, e quella di prima resta com'era. */
    @Test fun aRecordingStaysInItsDocument() = runBlocking {
        val id = app.library.create("prova riunione")
        app.library.addAudio(id, write("voce.m4a", rustle(44_100, 1, 20)), "voce", "Registrazione 1", "2026-05-04T10:00:00Z", 20.0)
        val origin = PhotoPlace(null, document = id, item = "voce")
        val f = desk.fileOf(origin)!!
        val was = f.readBytes()
        val w = open(f, origin, "Registrazione 1")
        main { w.run(SoundCommands.keep(FROM of 3_000_000L, TO of 9_000_000L)) }
        val made = desk.save(w, w.project, SaveFormat.M4A, null, quiet)
        val m = app.library.open(id).manifest
        assertEquals(2, m.audio.size)
        val new = m.audio.single { it.id == made.item }
        assertTrue(new.title, new.title.startsWith("Registrazione 1 ") && new.start == "2026-05-04T10:00:00Z")
        assertTrue(abs(desk.maps.of(desk.fileOf(made)!!) {}.length - 6_000_000) < 100_000)
        // un FLAC fra le registrazioni non ci può stare: va fra gli allegati
        if (SaveFormat.FLAC in SoundExport.formats()) {
            desk.save(w, w.project, SaveFormat.FLAC, null, quiet)
            assertEquals(2 to 1, app.library.open(id).manifest.run { audio.size to attachments.size })
        }
        assertTrue(was.contentEquals(f.readBytes()))
    }

    /** Accanto all'originale, con un nome libero; l'originale non cambia, e la bozza si riprende. */
    @Test fun theOriginalIsNeverTouched() = runBlocking {
        val sdcard = File(android.os.Environment.getExternalStorageDirectory(), "Prova suoni").also { it.mkdirs() }
        try {
            val f = write("nota.wav", tone(44_100, 10, 300.0)).copyTo(File(sdcard, "prova nota.wav"), overwrite = true)
            val (was, date) = f.readBytes() to f.lastModified()
            val w = open(f, PhotoPlace(f.path, android.os.Environment.getExternalStorageDirectory().path))
            main { w.run(SoundCommands.cut(FROM of 1_000_000L, TO of 4_000_000L)); desk.keep(w) }
            desk.flush()
            val draft = desk.unfinished().keys.single { it.origin.path == f.path }
            assertEquals(w.project.pieces, desk.resume(draft.id).let { make -> main { make(Quiet()) } }.project.pieces)
            val names = List(2) { desk.save(w, w.project, SaveFormat.MP3, null, quiet).path!! }
            assertEquals(2, names.toSet().size)
            assertTrue("$names", names.all { File(it).parentFile == sdcard && File(it).length() > 10_000 })
            assertTrue(was.contentEquals(f.readBytes()) && date == f.lastModified())
            // in Cassaforte: di quell'audio non resta niente
            desk.forget(listOf(f))
            assertNull(desk.drafts.load(draft.id))
            assertNull(desk.maps.known(f))
        } finally {
            sdcard.deleteRecursively()
            Unit
        }
    }

    // ---------------------------------------------------------------- un'ora con due tracce

    /** Un'ora di voce a velocità e volume cambiati, con sotto tre minuti di musica che si ripetono: si salva, e la memoria resta ferma. */
    @Test fun anHourWithTwoTracks() {
        val rate = 44_100
        val (f, music) = File(folder, "un'ora.m4a") to write("musica.mp3", rustle(rate, 2, 180))
        SoundSink.open(f, Target.M4A, rate, 1, 96).use { to ->
            val b = speech(rate).all
            repeat(72) { to.write(b, b.size) }
            to.finish()
        }
        val w = open(f)
        main {
            w.measured(f, desk.maps.known(f)!!.length)
            w.run(SoundCommands.filters(SoundCommands.LEVEL of true))
            w.run(SoundCommands.speed(SoundCommands.SPEED of 1.1f))
        }
        val p = w.project.copy(bed = SoundBed(music, desk.maps.of(music) {}.length, repeat = true))
        fun memory(): Pair<Long, Long> {
            Runtime.getRuntime().gc()
            return (Debug.getNativeHeapAllocatedSize() shr 20) to (Runtime.getRuntime().run { totalMemory() - freeMemory() } shr 20)
        }
        val seen = ArrayList<Pair<Long, Long>>()
        var last = 0L
        val since = System.nanoTime()
        val out = File(folder, "un'ora esce.m4a")
        SoundExport.write(app, out, p, SaveFormat.M4A, SoundTags(), { FileSource(app, it, desk.maps.known(it), exact = true) }, "", Progress { done, _, _ -> if (done >= last + 100) { last = done; seen += memory() } })
        log("un'ora con due tracce: salvata in ${(System.nanoTime() - since) / 1_000_000_000} s, ${out.length() shr 20} MB; memoria nativa e Java ogni decimo: $seen MB")
        assertEquals(p.length / 1e6, desk.maps.of(out) {}.length / 1e6, .1)
        assertTrue("$seen", seen.size >= 8 && seen.drop(1).run { maxOf { it.first } - minOf { it.first } < 40 && maxOf { it.second } - minOf { it.second } < 40 })
        // da metà in poi si comincia ad ascoltare subito
        val stream = SoundStream(desk.mix(p, exact = false))
        val from = System.nanoTime()
        ByteArrayOutputStream().also { stream.write(44 + 1_500L * rate * 4, rate * 4L, it) }
        log("un'ora con due tracce: un secondo d'ascolto da 25:00 in ${(System.nanoTime() - from) / 1_000_000} ms")
    }

    // ---------------------------------------------------------------- due ore

    /** Due ore di parlato: si legge, si ascolta vicino alla fine, si taglia e si salva. */
    @Test fun twoHours() {
        val rate = 44_100
        val f = File(folder, "due ore.m4a")
        val minute = rustle(rate, 1, 60)
        fun <T> timed(what: String, work: () -> T): T {
            val since = System.nanoTime()
            return work().also { log("due ore, $what: ${(System.nanoTime() - since) / 1_000_000} ms; memoria nativa ${Debug.getNativeHeapAllocatedSize() shr 20} MB, Java ${Runtime.getRuntime().run { totalMemory() - freeMemory() } shr 20} MB") }
        }
        timed("preparate") {
            SoundSink.open(f, Target.M4A, rate, 1, 96).use { to ->
                // ogni minuto è più forte o più piano, per non essere tutto uguale
                repeat(120) { m -> ShortArray(minute.all.size) { (minute.all[(it + m * 977) % minute.all.size] * (1 + m % 3) / 3).toShort() }.let { to.write(it, it.size) } }
                to.finish()
            }
        }
        val title = timed("aperte") { desk.fresh(f, "due ore", PhotoPlace(f.path, folder.path)) }
        val map = timed("onda letta") { desk.maps.of(f) {} }
        assertEquals(7_200.0, map.length / 1e6, .2)
        val w = main { title(Quiet()) }
        main {
            w.measured(f, map.length)
            w.run(SoundCommands.cut(FROM of 600_000_000L, TO of 6_000_000_000L))
            w.run(SoundCommands.split(AT of 1_200_000_000L))
        }
        val p = w.project
        assertEquals(1_800.0, p.length / 1e6, .2)
        val stream = SoundStream(desk.mix(p, exact = false))
        val at = 44 + 1_700L * rate * 2
        timed("un secondo d'ascolto a 1 ora e 48 dell'originale") { assertEquals(rate * 2, ByteArrayOutputStream().also { stream.write(at, rate * 2L, it) }.size()) }
        val out = timed("mezz'ora salvata") { export(w, SaveFormat.M4A) }
        assertEquals(1_800.0, desk.maps.of(out) {}.length / 1e6, .2)
        // il pezzo in fondo è proprio quello: lo si cerca nell'originale
        val want = ArrayList<Short>()
        FileSource(app, f, map, exact = true).read((7_000L * rate)) { b, n -> repeat(n) { want += b[it] }; want.size < rate }
        val got = ArrayList<Short>()
        FileSource(app, out, desk.maps.known(out), exact = true).read(1_600L * rate - 4_000) { b, n -> repeat(n) { got += b[it] }; got.size < rate + 8_000 }
        val padded = ShortArray(4_000) + want.take(rate).toShortArray()
        val off = shift(padded, got.toShortArray(), 6_000, 3_900)
        log("due ore: a 26:40 del file salvato si sente 1:56:40 dell'originale, spostato di ${off.first} campioni (${off.second})")
        assertTrue("$off", off.second > .95 && abs(off.first) < rate / 20)
    }
}
