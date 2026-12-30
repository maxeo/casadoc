package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.video.ready.Alike
import net.maxeo.casadoc.video.ready.Choices
import net.maxeo.casadoc.video.ready.Material
import net.maxeo.casadoc.video.ready.ReadyVideo
import net.maxeo.casadoc.video.ready.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * «Crea un video» dal principio alla fine sul dispositivo: foto e musica inventate, lette, montate ed esportate davvero. I video, i mosaici dei loro
 * fotogrammi e le misure restano in `files/ready-out`; nel registro le righe `Ready`.
 */
@RunWith(AndroidJUnit4::class)
class ReadyDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "ready-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private fun log(text: String) {
        Log.i("Ready", text)
        File(out, "misure.txt").appendText(text + "\n")
    }

    /** Un paesaggio inventato, diverso per ogni [n]. */
    private fun scene(name: String, n: Int, w: Int, h: Int): File {
        val random = Random(n * 31 + 7)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val hue = (n * 47f) % 360
        p.shader = LinearGradient(0f, 0f, 0f, h * .75f, Color.HSVToColor(floatArrayOf(hue, .55f, .55f)), Color.HSVToColor(floatArrayOf((hue + 40) % 360, .25f, .97f)), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        val unit = minOf(w, h).toFloat()
        p.color = 0xfffff3b0.toInt()
        c.drawCircle(w * (.2f + random.nextFloat() * .6f), h * (.14f + random.nextFloat() * .18f), unit * .07f, p)
        for (layer in 0..2) {
            p.color = Color.HSVToColor(floatArrayOf((hue + 120 + layer * 18) % 360, .55f, .62f - layer * .14f))
            val base = h * (.55f + layer * .13f)
            c.drawPath(Path().apply {
                moveTo(0f, h.toFloat())
                lineTo(0f, base)
                var x = 0f
                while (x < w) {
                    val next = x + unit * (.25f + random.nextFloat() * .35f)
                    quadTo((x + next) / 2, base - unit * random.nextFloat() * .22f, next, base + unit * (random.nextFloat() * .06f - .03f))
                    x = next
                }
                lineTo(x, h.toFloat())
                close()
            }, p)
        }
        // una casa e qualche albero: danno particolari netti
        val hx = w * (.15f + random.nextFloat() * .55f)
        val hy = h * .74f
        p.color = 0xfff4ead8.toInt()
        c.drawRect(hx, hy, hx + unit * .2f, hy + unit * .14f, p)
        p.color = 0xffb23a2a.toInt()
        c.drawPath(Path().apply { moveTo(hx - unit * .03f, hy); lineTo(hx + unit * .1f, hy - unit * .1f); lineTo(hx + unit * .23f, hy); close() }, p)
        p.color = 0xff2d3a4a.toInt()
        c.drawRect(hx + unit * .03f, hy + unit * .03f, hx + unit * .07f, hy + unit * .08f, p)
        c.drawRect(hx + unit * .12f, hy + unit * .05f, hx + unit * .17f, hy + unit * .14f, p)
        repeat(6) {
            val x = w * random.nextFloat()
            val y = h * (.78f + random.nextFloat() * .15f)
            p.color = 0xff4b3522.toInt()
            c.drawRect(x - unit * .008f, y, x + unit * .008f, y + unit * .06f, p)
            p.color = 0xff1f5c35.toInt()
            c.drawCircle(x, y - unit * .01f, unit * .035f, p)
        }
        p.color = Color.WHITE
        p.textSize = unit * .09f
        p.setShadowLayer(unit * .01f, 0f, 0f, Color.BLACK)
        c.drawText("$n", w * .05f, h * .11f, p)
        val file = File(out, name)
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
        return file
    }

    /** Musica inventata a [perMinute] colpi al minuto, lunga [seconds]: grancassa e un accordo che cambia ogni quattro. */
    private fun music(name: String, perMinute: Int, seconds: Int): File {
        val rate = 44_100
        val random = Random(perMinute)
        val file = File(out, name)
        val beat = 60.0 / perMinute
        DataOutputStream(file.outputStream().buffered()).use { d ->
            fun le(v: Int, n: Int) = repeat(n) { d.write(v ushr 8 * it) }
            d.writeBytes("RIFF"); le(36 + rate * seconds * 2, 4); d.writeBytes("WAVEfmt "); le(16, 4); le(1, 2); le(1, 2); le(rate, 4); le(rate * 2, 4); le(2, 2); le(16, 2)
            d.writeBytes("data"); le(rate * seconds * 2, 4)
            val chords = listOf(listOf(262.0, 330.0, 392.0), listOf(220.0, 262.0, 330.0), listOf(175.0, 220.0, 262.0), listOf(196.0, 247.0, 294.0))
            for (i in 0 until rate * seconds) {
                val t = i.toDouble() / rate
                val n = (t / beat).toInt()
                val since = t - n * beat
                val kick = sin(2 * PI * (50 + 60 * exp(-since * 30)) * since) * exp(-since * 14) * .65
                val click = if (since < .02) (random.nextDouble() * 2 - 1) * .25 * (1 - since / .02) else 0.0
                val chord = chords[n / 4 % 4].sumOf { sin(2 * PI * it * t) } * .045 * (.6 + .4 * exp(-since * 3))
                le(((kick + click + chord).coerceIn(-1.0, 1.0) * 30000).toInt(), 2)
            }
        }
        return file
    }

    private fun photos(count: Int, tag: String, upright: (Int) -> Boolean = { it % 4 == 1 }) = List(count) {
        if (upright(it)) scene("$tag-$it.jpg", it + 1, 1200, 1600) else scene("$tag-$it.jpg", it + 1, 1600, 1200)
    }

    private fun read(files: List<File>): List<Material> {
        val reader = ReadyReader(sources) { }
        val items = files.map { assertNotNullItem(reader.read(it), it) }
        val extra = Alike.extra(items.mapNotNull { i -> i.print?.let { i.material.file to it } }.toMap())
        return items.map { it.material }.filter { it.file !in extra }
    }

    private fun assertNotNullItem(item: ReadyItem?, file: File): ReadyItem {
        assertNotNull("non si apre ${file.name}", item)
        return item!!
    }

    /** Come fa l'app: il montaggio, con gli sfondi delle foto che li chiedono. */
    private fun make(materials: List<Material>, song: Song?, choices: Choices): VideoProject {
        val ready = ReadyVideo.make(materials, song, choices, "0000", "Prova")!!
        val backed = materials.filter { m -> ReadyVideo.needsBackdrop(m, choices.shape) && ready.project.clips.any { it.file == m.file } }.associate { m ->
            m.file to File(out, "sfondo-${choices.shape}-${m.file.name}").also { ReadyReader.backdrop(m.file, choices.shape, it) }
        }
        return ready.project.withFiles { backed[it] ?: it }
    }

    private fun export(p: VideoProject, name: String): File {
        val folder = File(out, "lavoro-$name").apply { deleteRecursively(); mkdirs() }
        val begin = SystemClock.elapsedRealtime()
        val made = MontageExport(context, sources, p, false, folder).run(Progress { _, _, _ -> })
        log("$name: esportato in ${SystemClock.elapsedRealtime() - begin} ms, ${made.length() / 1024} KB")
        return File(out, "$name.mp4").also { made.copyTo(it, true); folder.deleteRecursively() }
    }

    private fun <T> looking(file: File, block: (MediaMetadataRetriever) -> T): T = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(file.path)
            block(r)
        } finally {
            r.release()
        }
    }

    private fun duration(file: File) = looking(file) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() * 1000 }

    private fun light(b: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(b, 32, 32, true)
        val pixels = IntArray(32 * 32).also { small.getPixels(it, 0, 32, 0, 0, 32, 32) }
        return pixels.sumOf { Color.red(it) + Color.green(it) + Color.blue(it) } / (pixels.size * 3)
    }

    /** Il mosaico di quello che si vede a metà di ogni tratto, e prima e dopo i primi tagli; nessun fotogramma nero prima che il video sfumi in fondo. */
    private fun mosaic(video: File, p: VideoProject, name: String) = looking(video) { r ->
        val times = ArrayList<Long>()
        times += 100_000L
        var at = 0L
        while (at < p.length) {
            times += at + 1 * s
            at += 1_250_000
        }
        val fading = p.length - p.fadeOut
        val shown = times.filter { it < fading }.take(48) + fading
        val (w, h) = p.shape!!.let { if (it.w >= it.h) 320 to 320 * it.h / it.w else 180 * it.w / it.h * 1 to 180 }
        val columns = 6
        val sheet = Bitmap.createBitmap(columns * w, (shown.size + columns - 1) / columns * h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.MAGENTA)
        val label = Paint().apply { color = Color.WHITE; textSize = 16f; setShadowLayer(3f, 0f, 0f, Color.BLACK) }
        shown.forEachIndexed { i, t ->
            val frame = r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST)!!
            assertTrue("fotogramma nero a $t in $name", light(frame) > 12)
            val x = i % columns * w
            val y = i / columns * h
            canvas.drawBitmap(Bitmap.createScaledBitmap(frame, w, h, true), x.toFloat(), y.toFloat(), null)
            canvas.drawText("%.2f".format(t / 1e6), x + 6f, y + h - 6f, label)
        }
        File(out, "$name-mosaico.jpg").outputStream().use { sheet.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    private fun memory(field: String): Long = File("/proc/self/status").readLines().first { it.startsWith(field) }.filter(Char::isDigit).toLong() / 1024

    private fun peak() = memory("VmHWM")

    /** Il picco riparte da quello che il processo occupa adesso. */
    private fun forgetPeak(): Long {
        Runtime.getRuntime().gc()
        runCatching { File("/proc/self/clear_refs").writeText("5") }
        return memory("VmRSS")
    }

    private fun check(video: File, p: VideoProject) {
        assertEquals("durata", p.length.toDouble(), duration(video).toDouble(), 250_000.0)
        assertTrue(p.clips.all { it.length >= ReadyVideo.LEAST })
    }

    @Test fun thirtyPhotosAndAMusic() {
        val files = photos(30, "trenta")
        val song = music("musica-120.wav", 120, 70)
        val before = forgetPeak()
        var begin = SystemClock.elapsedRealtime()
        val materials = read(files)
        log("30 foto lette in ${SystemClock.elapsedRealtime() - begin} ms; picco ${peak()} MB (in uso prima $before MB)")
        begin = SystemClock.elapsedRealtime()
        val heard = ReadyReader(sources) { }.song(song)!!
        log("70 s di musica ascoltati in ${SystemClock.elapsedRealtime() - begin} ms, ${heard.beats}")
        assertNotNull("il ritmo", heard.beats)
        assertEquals("120 al minuto", 500_000.0, heard.beats!!.period, 5_000.0)
        for (k in 1..60) assertTrue("colpo $k", abs(heard.beats!!.near(k * 500_000L, 0, 100 * s)!! - k * 500_000L) <= 50_000)
        begin = SystemClock.elapsedRealtime()
        val p = make(materials, heard, Choices(60 * s, VideoShape.HORIZONTAL, "Una giornata in campagna"))
        log("montaggio fatto in ${SystemClock.elapsedRealtime() - begin} ms: ${p.clips.size} pezzi, ${p.clips.count { it.transition != null }} dissolvenze")
        assertEquals(60 * s, p.length)
        val video = export(p, "foto-e-musica")
        check(video, p)
        mosaic(video, p, "foto-e-musica")
        log("picco, esportazione compresa: ${peak()} MB")
    }

    @Test fun photosAndVideosMixedUpright() {
        // le clip si fanno qui: un paesaggio che scorre, girato come lo farebbe un telefono
        val clips = listOf(0 to VideoShape.VERTICAL, 1 to VideoShape.HORIZONTAL).map { (n, shape) ->
            val seed = 40 + n
            val still = if (shape == VideoShape.VERTICAL) scene("clip$n.jpg", seed, 1200, 1600) else scene("clip$n.jpg", seed, 1600, 1200)
            val materials = read(listOf(still))
            val made = make(materials, null, Choices(15 * s, shape, variant = 1))
            export(made, "clip-$n")
        }
        val files = photos(6, "misto") { it % 2 == 0 } + clips
        val materials = read(files)
        assertEquals(2, materials.count { !it.still })
        val song = ReadyReader(sources) { }.song(music("musica-70.wav", 70, 9))!!
        log("musica di 9 s a 70: ${song.beats}")
        assertNotNull(song.beats)
        val p = make(materials, song, Choices(30 * s, VideoShape.VERTICAL, "Gita"))
        assertTrue("la musica si ripete", p.sounds.size > 1)
        assertTrue(p.clips.any { !it.still })
        val video = export(p, "misto-verticale")
        check(video, p)
        mosaic(video, p, "misto-verticale")
    }

    @Test fun uprightPhotosInAWideVideoWithoutMusic() {
        val materials = read(photos(5, "dritte") { true })
        val p = make(materials, null, Choices(15 * s, VideoShape.HORIZONTAL))
        assertTrue(p.sounds.isEmpty())
        val video = export(p, "verticali-in-orizzontale")
        check(video, p)
        mosaic(video, p, "verticali-in-orizzontale")
    }

    /** Una riga nera su bianco che scorre: fotogramma per fotogramma va sempre dalla stessa parte, a passi uguali. */
    @Test fun thePhotoMovesSmoothly() {
        val file = File(out, "riga.png")
        val b = Bitmap.createBitmap(2400, 1080, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.WHITE)
            drawRect(1190f, 0f, 1210f, 1080f, Paint().apply { color = Color.BLACK })
        }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val materials = listOf(Material(file, true, 2400f / 1080))
        for (variant in 0..3) {
            // la dissolvenza in fondo cambierebbe il colore, e qui si misura solo il movimento
            val whole = make(materials, null, Choices(15 * s, VideoShape.HORIZONTAL, variant = variant)).copy(fadeOut = 0)
            val piece = whole.clips.first()
            val p = whole.copy(clips = listOf(piece), sounds = emptyList())
            val video = export(p, "riga-$variant")
            val places = looking(video) { r ->
                val frames = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toInt()
                (0 until frames).map { i ->
                    val f = r.getFrameAtIndex(i)!!
                    // il centro della riga, pesato: si vede anche il mezzo punto
                    var sum = 0.0
                    var weight = 0.0
                    for (x in 0 until f.width) {
                        val dark = 255 - Color.green(f.getPixel(x, f.height / 2))
                        if (dark > 40) {
                            sum += x.toDouble() * dark
                            weight += dark
                        }
                    }
                    sum / weight
                }
            }
            val steps = places.zipWithNext { a, c -> c - a }
            val total = places.last() - places.first()
            val worst = steps.maxOf { abs(it - steps.average()) }
            log("riga $variant: ${piece.framing?.moves?.map { it.framing }}, ${places.size} fotogrammi, spostamento $total, passo medio ${steps.average()}, scarto massimo $worst")
            assertTrue("torna indietro", steps.all { it * total >= 0 || abs(it) < .35 })
            assertTrue("scatti di $worst punti", worst < 1.5)
        }
    }

    @Test fun twoHundredBigPhotosAreReadSmallOneByOne() {
        val one = scene("grande.jpg", 77, 8160, 6144)
        val many = List(200) { i -> File(out, "grande-$i.jpg").also { one.copyTo(it, true) } }
        val before = forgetPeak()
        val begin = SystemClock.elapsedRealtime()
        val materials = read(many)
        log("200 foto da 50 MP lette in ${SystemClock.elapsedRealtime() - begin} ms; picco ${peak()} MB (in uso prima $before MB); restano ${materials.size}")
        assertEquals("copie della stessa", 1, materials.size)
        assertTrue("memoria", peak() - before < 300)
        many.forEach { it.delete() }
        one.delete()
    }

    @Test fun whatCannotBeOpenedIsNamedAndTheRestStays() {
        val reader = ReadyReader(sources) { }
        val bad = File(out, "rotta.jpg").apply { writeText("non è una foto") }
        val badVideo = File(out, "rotto.mp4").apply { writeText("non è un video") }
        assertNull(reader.read(bad))
        assertNull(reader.read(badVideo))
        assertNull(reader.read(File(out, "non-c-e.jpg")))
        assertNull(reader.song(bad))
        assertNotNull(reader.read(photos(1, "buona").single()))
    }
}
