package net.maxeo.casadoc.photoedit

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.photoedit.gl.Screen
import net.maxeo.casadoc.photoedit.gl.Sight
import net.maxeo.casadoc.photoedit.psd.PsdOpener
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.ExifBlock
import net.maxeo.casadoc.retouch.JpegFile
import net.maxeo.casadoc.retouch.JpegWriter
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.RetouchPhoto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** L'editor a livelli col vero motore grafico: gli stessi colori degli altri programmi, giunte che non si vedono, anteprima e file uguali, foto grandi. */
@RunWith(AndroidJUnit4::class)
class PhotoDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val folder = File(context.cacheDir, "photo-test")
    private lateinit var store: PixelStore

    @Before fun start() {
        folder.deleteRecursively()
        folder.mkdirs()
        store = PixelStore(File(folder, "points"))
    }

    @After fun end() {
        store.close()
        folder.deleteRecursively()
    }

    private fun points(r: PixelRef) = store.read(r, 0, 0, 0, r.width, r.height)
    private fun painted(p: PhotoProject) = IntArray(p.width * p.height).also { all -> Painter(store).use { it.strips(p) { pixels, count, top -> System.arraycopy(pixels, 0, all, top * p.width, count * p.width) } } }

    // dove non si vede quasi niente il colore non conta
    private fun apart(a: Int, b: Int): Int {
        val (x, y) = (a ushr 24) to (b ushr 24)
        return maxOf(abs(x - y), (0..2).maxOf { abs((a ushr it * 8 and 255) * x - (b ushr it * 8 and 255) * y) / 255 })
    }

    private fun report(what: String) = Log.i("PhotoDevice", what)

    @Test fun samplesLookLikeInTheOtherProgram() {
        // quanto al massimo si allontana un punto: le regolazioni a cubo e gli altri modi di colore arrotondano di più
        val most = mapOf("bands" to 10, "hue" to 10, "colorize" to 10, "bw" to 10, "bwtint" to 10)
        val wrong = ArrayList<String>()
        for (name in instrumentation.context.assets.list("")!!.filter { it.endsWith(".psd") && it !in listOf("extras.psd", "cmyk.psd", "smalllab.psd", "vibrance.psd", "small16.psd") }) {
            val file = File(folder, name).also { f -> instrumentation.context.assets.open(name).use { i -> f.outputStream().use(i::copyTo) } }
            val o = PsdOpener(file, store).open()
            val (a, b) = painted(o.project) to points(o.whole!!)
            val d = a.indices.map { apart(a[it], b[it]) }
            report("$name ${d.max()} ${d.average()}")
            // Luce vivida e Miscela dura saltano da un colore all'altro: lì un arrotondamento cambia qualche punto
            if (d.count { it > (most[name.substringBefore('.')] ?: 4) } > (if (name == "fills.psd") 8 else 0) || d.average() > (if (name == "bright.psd") 2.2 else 1.0)) wrong += "$name ${d.max()} ${d.average()}"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private fun color(r: Int, g: Int, b: Int, a: Int = 255) = r or (g shl 8) or (b shl 16) or (a shl 24)

    /** Sfumature, righe sottili e un po' di rumore, che cambia sempre allo stesso modo. */
    private fun scene(w: Int, h: Int, clear: Boolean = false) = store.create(w, h).use { out ->
        val rows = IntArray(w * 64)
        for (top in 0 until h step 64) {
            val n = minOf(64, h - top)
            for (i in 0 until w * n) {
                val (x, y) = i % w to top + i / w
                val noise = (x * 7919 xor y * 104729) and 31
                rows[i] = color((x * 200 / w + noise).coerceIn(0, 255), ((sin(x / 9.0) + sin(y / 13.0)) * 50 + 120).toInt(), (y * 220 / h + noise / 2).coerceIn(0, 255), if (clear) (x + y) * 255 / (w + h) else 255)
            }
            out.rows(rows, n)
        }
        out.finish()
    }

    private fun layered(w: Int, h: Int): PhotoProject {
        val ground = scene(w, h)
        val spot = scene(w / 2, h / 2, clear = true)
        return PhotoProject(w, h, listOf(
            Layer("a", "a", Picture(ground)), Layer("b", "b", Picture(spot, Affine.turn(17.0, w / 4.0, h / 4.0).then(Affine.move(w / 5.0, h / 6.0))), 0.7f, Blend.OVERLAY),
            Layer("c", "c", Adjust(Light(0.2f, 0.3f, 0.2f, -0.2f, 0.4f, 0.2f))), Layer("d", "d", Adjust(Sharpen(0.6f, 0.4f))), Layer("e", "e", Adjust(Vignette(0.5f))),
        ))
    }

    @Test fun tilesHaveNoSeams() {
        for (extra in listOf(Sharpen(1f, 1f), Blur(0.25f))) {
            val p = layered(2700, 1900).let { it.copy(layers = it.layers.dropLast(1) + Layer("x", "x", Adjust(extra))) }
            val all = painted(p)
            // dove cade una giunta si guarda se il salto fra una colonna (o una riga) e l'altra è più grande che nei posti vicini
            fun jump(x: Int, across: Boolean): Double {
                var sum = 0.0
                val n = if (across) p.height else p.width
                for (i in 0 until n) sum += if (across) apart(all[i * p.width + x], all[i * p.width + x - 1]) else apart(all[x * p.width + i], all[(x - 1) * p.width + i])
                return sum / n
            }
            for (at in 64 until p.width - 64 step 64) jump(at, true).let { j -> val near = (jump(at - 3, true) + jump(at + 3, true) + jump(at - 5, true) + jump(at + 5, true)) / 4; assertTrue("$extra colonna $at: $j $near", j < near * 1.35 + 0.6) }
            for (at in 64 until p.height - 64 step 64) jump(at, false).let { j -> val near = (jump(at - 3, false) + jump(at + 3, false) + jump(at - 5, false) + jump(at + 5, false)) / 4; assertTrue("$extra riga $at: $j $near", j < near * 1.35 + 0.6) }
        }
    }

    /** Salvando si disegnano di seguito immagini che cominciano uguali: la seconda deve venire come da sola. */
    @Test fun oneAfterTheOtherAreTheSame() {
        val p = layered(1500, 1100)
        val more = p.copy(layers = p.layers + Layer("x", "x", Adjust(Grain(0.5f, 0.5f))))
        val alone = painted(more)
        Painter(store).use { painter ->
            painter.strips(p) { _, _, _ -> }
            painter.strips(more) { pixels, count, top -> for (i in 0 until count * more.width) assertEquals("punto $i da $top", alone[top * more.width + i], pixels[i]) }
        }
    }

    /** Quello che si vede sullo schermo, letto da una superficie finta. */
    private fun seen(p: PhotoProject, w: Int, h: Int, sight: Sight): Bitmap {
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        var problem: Throwable? = null
        val screen = Screen(store) { problem = it }
        try {
            screen.show(p, sight)
            screen.surface(reader.surface, w, h)
            // i punti arrivano un poco per volta: conta l'ultima immagine, quando non ne arrivano più
            var last: Bitmap? = null
            var quiet = 0
            val end = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < end && (last == null || quiet < 15)) {
                assertNull(problem)
                val image = reader.acquireNextImage()
                if (image == null) {
                    quiet++
                    Thread.sleep(100)
                } else image.use { i ->
                    quiet = 0
                    val plane = i.planes[0]
                    last = Bitmap.createBitmap(plane.rowStride / 4, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(plane.buffer) }
                }
            }
            // un cursore che si muove: quanto ci vuole a rifare l'immagine con tutto già in memoria
            val top = p.layers.last()
            val times = (1..12).map { i ->
                screen.show(p.copy(layers = p.layers.dropLast(1) + top.copy(opacity = 1f - i / 40f)), sight)
                Thread.sleep(250)
                reader.acquireLatestImage()?.close()
                screen.spent
            }
            report("schermo ${times.drop(2).sorted()[5]} ms")
            return last!!
        } finally {
            screen.surface(null, 0, 0)
            screen.close()
            reader.close()
        }
    }

    /** Aspetta che [ok] sia vero. */
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    /** Un errore non ferma l'anteprima per sempre: lo si dice una volta, e all'immagine dopo, o a uno schermo nuovo, si disegna di nuovo. */
    @Test fun afterAProblemItDrawsAgain() {
        val reader = ImageReader.newInstance(400, 300, PixelFormat.RGBA_8888, 3)
        val problems = java.util.concurrent.atomic.AtomicInteger()
        val screen = Screen(store) { problems.incrementAndGet() }
        fun drawn() = reader.acquireLatestImage()?.use { true } ?: false
        try {
            val good = PhotoProject(400, 300, listOf(Layer("a", "a", Picture(scene(400, 300)))))
            val bad = PhotoProject(400, 300, listOf(Layer("b", "b", Picture(PixelRef("missing.px", 400, 300)))))
            val sight = Sight(1f, 0f, 0f)
            screen.show(good, sight)
            screen.surface(reader.surface, 400, 300)
            until("prima") { drawn() }
            screen.show(bad, sight)
            until("avviso") { problems.get() == 1 }
            Thread.sleep(500)
            while (drawn()) Unit
            screen.show(good, sight)
            until("dopo") { drawn() }
            assertEquals(1, problems.get())
        } finally {
            screen.surface(null, 0, 0)
            screen.close()
            reader.close()
        }
    }

    /** Tante pennellate come le fa l'editor, con la memoria che si libera in mezzo: l'anteprima non deve sbagliare mai. */
    @Test fun manyStrokesOnTheScreen() {
        val (w, h) = 4000 to 2250
        val reader = ImageReader.newInstance(1080, 1000, PixelFormat.RGBA_8888, 3)
        val problems = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        val screen = Screen(store) { problems += it }
        try {
            val sight = Sight(1040f / w, 20f, 200f)
            var p = PhotoProject(w, h, listOf(Layer("a", "a", Picture(scene(w, h))), Layer("s", "s", Picture(store.blank(w, h), STILL, Made(Ink, STILL)))))
            screen.show(p, sight)
            screen.surface(reader.surface, 1080, 1000)
            val seen = Box(-77.0, -770.0, 4077.0, 3077.0)
            repeat(12) { n ->
                val job = Job("s", if (n % 4 == 3) Brush.ERASE else Brush.PAINT, 1f, color = 0xff0000ff.toInt())
                val painting = Painting(store, p, job, seen, 60.0, 1.0)
                repeat(40) { i ->
                    painting.add(Spot(500.0 + i * 70, 300.0 + n * 120 + (i % 7) * 20))
                    screen.show(painting.show(p), sight)
                    if (i % 5 == 0) Runtime.getRuntime().gc()
                    Thread.sleep(8)
                    reader.acquireLatestImage()?.close()
                }
                p = Painting.done(store, p, job, painting.stroke)
                screen.show(p, sight)
                if (n % 5 == 4) {
                    screen.leave(reader.surface)
                    screen.surface(reader.surface, 1080, 1000)
                }
            }
            Thread.sleep(1500)
            assertTrue(problems.joinToString(), problems.isEmpty())
        } finally {
            screen.surface(null, 0, 0)
            screen.close()
            reader.close()
        }
    }

    @Test fun previewAndFileAreTheSame() {
        val p = layered(1600, 1200)
        val shown = seen(p, 800, 700, Sight(0.5f, 0f, 50f))
        val made = Painter(store).use { it.small(p, 800) }
        var sum = 0L
        var most = 0
        for (y in 0 until 600) for (x in 0 until 800) {
            val (a, b) = shown.getPixel(x, y + 50) to made.getPixel(x, y)
            val d = maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))
            sum += d
            most = maxOf(most, d)
        }
        report("anteprima e file: $most ${sum / 480_000.0}")
        assertTrue("$most ${sum / 480_000.0}", most <= 12 && sum / 480_000.0 < 1.5)
        // a grandezza vera i punti sono quelli del file
        val close = seen(p, 400, 400, Sight(1f, -600f, -400f))
        val all = painted(p)
        for (y in 0 until 400 step 3) for (x in 0 until 400 step 3) {
            val (a, b) = close.getPixel(x, y) to all[(y + 400) * 1600 + x + 600]
            assertTrue("$x $y", maxOf(abs(Color.red(a) - (b and 255)), abs(Color.green(a) - (b ushr 8 and 255)), abs(Color.blue(a) - (b ushr 16 and 255))) <= 3)
        }
    }

    /** Il PSD senza i nostri dati in fondo, cioè come lo vedono gli altri programmi. */
    @Test fun vignetteAndGrainLookTheSameElsewhere() {
        val ground = Layer("a", "a", Picture(scene(1600, 1200)))
        for (a in listOf(Vignette(0.7f, 0.3f), Vignette(-0.7f, 0.6f), Grain(0.5f, 0.3f), Grain(1f, 1f))) {
            val p = PhotoProject(1600, 1200, listOf(ground, Layer("e", "e", Adjust(a), 0.9f)))
            val f = File(folder, "other.psd")
            timed("$a psd") { PhotoFiles.write(p, store, SaveChoice(SaveFormat.PSD), f, folder, null, Progress()) }
            java.io.RandomAccessFile(f, "rw").use { it.setLength(it.length() - 1) }
            val o = PsdOpener(f, store).open().project
            assertTrue(o.layers.all { it.visible } && o.layers.size == 2)
            val (now, was) = painted(o) to painted(p)
            val d = IntArray(now.size) { apart(now[it], was[it]) }
            report("$a: al massimo ${d.max()}, in media ${d.average()}, ${f.length()} byte")
            assertTrue("$a ${d.max()}", d.max() <= 2)
        }
    }

    /** La foto rimpicciolita salvando non ha un bordo mezzo trasparente. */
    @Test fun aSmallerCopyIsSolidToTheEdge() {
        for ((w, h) in listOf(1601 to 1200, 1333 to 777)) {
            val p = PhotoProject(w, h, listOf(Layer("a", "a", Picture(scene(w, h)))))
            for (side in listOf(1000, 641)) {
                val f = File(folder, "small.png")
                PhotoFiles.write(p, store, SaveChoice(SaveFormat.PNG, side = side), f, folder, null, Progress())
                val b = decoded(f)
                assertEquals(side, maxOf(b.width, b.height))
                for (x in 0 until b.width) assertEquals("$w $side $x", 255, Color.alpha(b.getPixel(x, b.height - 1)))
                for (y in 0 until b.height) assertEquals("$w $side $y", 255, Color.alpha(b.getPixel(b.width - 1, y)))
            }
        }
    }

    private fun decoded(f: File) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }

    @Test fun turnedPhotosAndClearPicturesComeInRight() {
        val plain = File(folder, "plain.jpg").also { it.parentFile!!.mkdirs() }
        val corners = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888).also { b -> for (y in 0 until 120) for (x in 0 until 200) b.setPixel(x, y, listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)[(if (x < 100) 0 else 1) + (if (y < 60) 0 else 2)]) }
        plain.outputStream().use { corners.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        for (o in listOf(3, 5, 6, 8)) {
            val turned = File(folder, "turned.jpg")
            val bytes = plain.readBytes()
            turned.outputStream().use {
                it.write(bytes, 0, 2)
                JpegFile.writeExif(it, ExifBlock.empty().also { e -> e.orient(o) })
                it.write(bytes, 2, bytes.size - 2)
            }
            check(turned)
        }
        val clear = File(folder, "clear.png")
        Bitmap.createBitmap(90, 60, Bitmap.Config.ARGB_8888).also { b -> for (y in 0 until 60) for (x in 0 until 90) b.setPixel(x, y, Color.argb(x * 255 / 89, 200, y * 4, 30)) }.let { b -> clear.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        check(clear)
    }

    private fun check(file: File) {
        val right = decoded(file)
        val photo = RetouchPhoto.open(context, file)
        val ref = PhotoFiles.bring(context, photo, store, false, Progress())
        assertEquals(right.width to right.height, ref.width to ref.height)
        val out = File(folder, "out.png")
        PhotoFiles.write(PhotoFiles.project(ref, Retouch(), false, "a", "b"), store, SaveChoice(SaveFormat.PNG), out, folder, null, Progress())
        val b = decoded(out)
        for (y in 2 until right.height step 7) for (x in 2 until right.width step 7) {
            val (p, q) = right.getPixel(x, y) to b.getPixel(x, y)
            assertTrue("$x $y ${Integer.toHexString(p)} ${Integer.toHexString(q)}", abs(Color.alpha(p) - Color.alpha(q)) <= 1 && (Color.alpha(p) < 40 || listOf(0, 8, 16).all { abs((p ushr it and 255) - (q ushr it and 255)) <= 6 }))
        }
    }

    /** Una foto grande, scritta a strisce: non passa mai tutta dalla memoria. */
    private fun big(w: Int, h: Int) = File(folder, "big.jpg").also { f ->
        folder.mkdirs()
        f.outputStream().buffered().use { out ->
            val writer = JpegWriter(out, w, h, null, null, 92)
            val rows = IntArray(w * 64)
            for (top in 0 until h step 64) {
                for (i in rows.indices) rows[i] = color((i % w) * 255 / w, ((top + i / w) / 3) and 255, (i % w / 5) and 255)
                writer.rows(rows, minOf(64, h - top))
            }
            writer.finish()
        }
    }

    private fun timed(what: String, block: () -> Unit) {
        val start = System.nanoTime()
        block()
        val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        report("$what: ${(System.nanoTime() - start) / 1_000_000} ms, memoria ${info.totalPss / 1024} MB, Java ${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) shr 20} MB")
    }

    private fun large(w: Int, h: Int) {
        val file = big(w, h)
        lateinit var p: PhotoProject
        timed("$w × $h apertura") {
            val ref = PhotoFiles.bring(context, RetouchPhoto.open(context, file), store, false, Progress())
            val small = scene(w / 4, h / 4, clear = true)
            p = PhotoProject(w, h, listOf(Layer("a", "a", Picture(ref)), Layer("b", "b", Picture(small, Affine.scale(2.0).then(Affine.move(300.0, 200.0))), 0.8f, Blend.SCREEN), Layer("c", "c", Picture(small, Affine.turn(30.0, 0.0, 0.0).then(Affine.move(w / 2.0, h / 3.0)))),
                Layer("d", "d", Adjust(Light(0.2f, 0.1f, 0.3f, -0.1f, 0.2f, 0.1f))), Layer("e", "e", Adjust(Curves(all = listOf(Knot(0, 0), Knot(120, 140), Knot(255, 255)))))))
        }
        timed("$w × $h schermo") { seen(p, 1080, 1600, Sight(1080f / w, 0f, 100f)) }
        val jpg = File(folder, "out.jpg")
        timed("$w × $h jpg") { PhotoFiles.write(p, store, SaveChoice(SaveFormat.JPG), jpg, folder, null, Progress()) }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeFile(jpg.path, it) }
        assertEquals(w to h, bounds.outWidth to bounds.outHeight)
        val psd = File(folder, "out.psd")
        timed("$w × $h psd") { PhotoFiles.write(p, store, SaveChoice(SaveFormat.PSD), psd, folder, null, Progress()) }
        report("jpg ${jpg.length()} psd ${psd.length()}")
        timed("$w × $h psd riaperto") { assertEquals(5, PsdOpener(psd, store).open().project.layers.size) }
    }

    /** Quanto si aspetta ogni strumento su una foto da 12 megapixel; i tempi finiscono nel registro. */
    @Test fun toolsOnTwelveMegapixels() {
        val (w, h) = 4000 to 3000
        val photo = scene(w, h)
        val bare = PhotoProject(w, h, listOf(Layer("a", "a", Picture(photo)), Layer("b", "b", Adjust(Light(0.2f, 0.1f, 0.3f, -0.1f, 0.2f, 0.1f)))))
        val all = Selections(store)
        fun masked(what: String, work: () -> Mask?): PhotoProject {
            var m: Mask? = null
            timed(what) { m = work() }
            assertTrue(what, m != null)
            return bare.copy(selection = m)
        }
        val round = masked("ellisse") { all.ellipse(bare, Box(500.0, 500.0, 2500.0, 2000.0), Joining.NEW) }
        masked("bacchetta") { Painter(store).use { all.wand(bare, bare, it, listOf(Spot(2000.0, 1500.0)), 0.35f, true, Joining.NEW) } }
        masked("inverti") { all.inverted(round) }
        masked("sfuma") { all.feathered(round, 40) }
        masked("cancella") { all.masked(round, null, false) }
        val line = Stroke(List(20) { Spot(900.0 + it * 40, 1200.0 + it * 15) }, 70.0, 0.6)
        val brushes = Brushes(store)
        for (b in listOf(Brush.HEAL, Brush.CLONE, Brush.DODGE, Brush.BLUR, Brush.ERASE)) timed("pennello $b") { assertTrue("$b", brushes.paint(Picture(photo), line, b, 0.8f, null, Spot(300.0, 200.0).takeIf { _ -> b == Brush.CLONE }) != null) }
        timed("pennello maschera") { brushes.mask(null, line, 0, 1f, null, w to h) }
        timed("toppa") { assertTrue(brushes.paint(Picture(photo), Region(listOf(Spot(900.0, 900.0), Spot(1300.0, 900.0), Spot(1200.0, 1300.0))), Brush.PATCH, 1f, null, Spot(600.0, 200.0)) != null) }
    }

    /** Tutti i formati a livelli, scritti e riaperti: peso, tempi e memoria finiscono nel registro. */
    @Test fun everyLayeredFormat() {
        val (w, h) = 4000 to 3000
        val p = PhotoProject(w, h, listOf(
            Layer("a", "a", Picture(scene(w, h))), Layer("b", "b", Picture(scene(w / 2, h / 2, clear = true), Affine.turn(12.0, 0.0, 0.0).then(Affine.move(900.0, 300.0))), 0.8f, Blend.SCREEN), Layer("c", "c", Adjust(Light(0.2f, 0.1f, 0.3f, -0.1f, 0.2f, 0.1f))),
        ))
        val was = Painter(store).use { it.small(p, 500) }
        for (f in SaveFormat.entries.filter { it.layers }) {
            val file = File(folder, "out.${f.extension}")
            timed("$f scritto") { PhotoFiles.write(p, store, SaveChoice(f), file, folder, null, Progress()) }
            report("$f pesa ${file.length() shr 10} KB")
            assertEquals(f, SaveFormat.ofLayers(file))
            lateinit var o: Opened
            timed("$f riaperto") { o = LayerFiles.open(file, store) }
            assertEquals("$f", p.layers.map { it.name }, o.project.layers.map { it.name })
            assertTrue("$f", o.lost.isEmpty())
            val now = Painter(store).use { it.small(o.project, 500) }
            assertTrue("$f", now.sameAs(was))
            file.delete()
        }
    }

    @Test fun twelveMegapixels() = large(4000, 3000)
    @Test fun fiftyMegapixels() = large(8160, 6120)
}
