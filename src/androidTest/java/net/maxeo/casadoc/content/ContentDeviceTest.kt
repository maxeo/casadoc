package net.maxeo.casadoc.content

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.archive.NativeArchiveTest
import net.maxeo.casadoc.audio.SpeechFile
import net.maxeo.casadoc.media.LocalPlayer
import net.maxeo.casadoc.media.Waveform
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.Thumbnails
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.JUnitCore
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Android e le librerie leggono un contenuto che un file non è come leggono il file: stessa immagine, stesso suono, stesse voci. */
@RunWith(AndroidJUnit4::class)
class ContentDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val folder = File(context.cacheDir, "content-test").also {
        it.deleteRecursively()
        it.mkdirs()
    }

    @After fun clean() {
        folder.deleteRecursively()
    }

    private fun waitFor(what: String, seconds: Int = 10, ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!ready()) {
            assertTrue(what, SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(20)
        }
    }

    /** I descrittori li chiude Android quando vuole, ma li chiude. */
    private fun closed(c: HiddenContent) = waitFor("restano aperti ${c.open.get()} canali") { c.open.get() == 0 }

    private fun pdf(pages: Int = 3) = File(folder, "a.pdf").also { f ->
        val pdf = PdfDocument()
        for (i in 1..pages) pdf.finishPage(pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, i).create()).also { it.canvas.drawText("Pagina $i di castagne", 60f, 100f * i, Paint().apply { textSize = 30f }) })
        f.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    private fun photo() = File(folder, "a.jpg").also { f ->
        val b = Bitmap.createBitmap(4400, 3300, Bitmap.Config.ARGB_8888)
        Canvas(b).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 4400f, 3300f, Color.RED, Color.BLUE, Shader.TileMode.CLAMP) })
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(f).run { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
    }

    /** Venti secondi di suono. */
    private fun sound() = File(folder, "a.m4a").also { f ->
        val rate = 44_100
        val pcm = ByteArray(rate * 2)
        for (i in 0 until rate) (sin(2 * PI * 440 * i / rate) * 20_000).toInt().let { pcm[i * 2] = it.toByte(); pcm[i * 2 + 1] = (it shr 8).toByte() }
        SpeechFile(f, 128_000).use { s ->
            repeat(20) { s.add(pcm, pcm.size, rate) }
            s.finish()
        }
    }

    @Test fun pdfPagesAndText() {
        val file = pdf()
        val c = HiddenContent(file)
        PdfPages(file).use { a ->
            PdfPages(c, context).use { b ->
                assertEquals(a.count, b.count)
                for (i in 0 until a.count) assertTrue("pagina $i", a.render(i, 1200)!!.sameAs(b.render(i, 1200)))
            }
        }
        closed(c)
        PDFBoxResourceLoader.init(context)
        val before = folder.list()!!.toSet()
        assertEquals(PdfText.read(file, folder).pages.map { it.text }, PdfText.read(c, folder).pages.map { it.text })
        assertEquals("niente appoggi sul disco", before, folder.list()!!.toSet())
        closed(c)
    }

    @Test fun photosAndRegions() {
        val file = photo()
        val c = HiddenContent(file)
        assertEquals(6, c.exif(context).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1))
        Photos.open(file).use { a ->
            Photos.open(c, context).use { b ->
                assertEquals(3300 to 4400, b.width to b.height)
                assertTrue(a.bitmap.sameAs(b.bitmap))
                val area = Rect(1000, 2000, 1500, 2400)
                assertTrue("zona", a.region!!.read(area, 1)!!.sameAs(b.region!!.read(area, 1)))
            }
        }
        assertTrue(Photos.small(file, 300).sameAs(Photos.small(c, context, 300)))
        closed(c)
    }

    @Test fun thumbnailsLeaveNothing() {
        val cache = File(context.cacheDir, "thumbnails").list().orEmpty().toSet()
        for (file in listOf(pdf(), photo())) {
            val c = HiddenContent(file)
            assertTrue(file.name, Thumbnails.make(context, file, 200)!!.sameAs(Thumbnails.make(context, c, 200)))
            closed(c)
        }
        assertEquals(cache, File(context.cacheDir, "thumbnails").list().orEmpty().toSet())
    }

    @Test fun media3PlaysAndSeeks() {
        val file = sound()
        val c = HiddenContent(file)
        // prima il file: se non suona nemmeno lui è il telefono di prova a non avere audio
        val plays = playsAndSeeks(FileContent(file))
        assertEquals(plays, playsAndSeeks(c))
        closed(c)
        assumeTrue("qui non suona nemmeno un file", plays)
    }

    /** Se dopo un salto va avanti a suonare; che sia pronto e arrivi al punto giusto si controlla sempre. */
    private fun playsAndSeeks(c: Content): Boolean {
        lateinit var player: ExoPlayer
        fun <T> onMain(f: () -> T): T {
            var out: Result<T>? = null
            instrumentation.runOnMainSync { out = runCatching(f) }
            return out!!.getOrThrow()
        }
        onMain {
            player = LocalPlayer.create(context, video = false)
            player.volume = 0f
            player.setMediaItem(LocalPlayer.item(c).build())
            player.prepare()
        }
        try {
            fun ready() = onMain { player.playerError?.let { throw AssertionError(it) }; player.playbackState == Player.STATE_READY }
            waitFor("pronto") { ready() }
            assertTrue(abs(onMain { player.duration } - 20_000) < 200)
            assertTrue(onMain { player.isCurrentMediaItemSeekable })
            onMain { player.seekTo(15_000) }
            waitFor("pronto dopo il salto") { ready() && onMain { player.currentPosition } == 15_000L && onMain { player.bufferedPosition } > 15_500 }
            onMain { player.play() }
            return runCatching { waitFor("suona dopo il salto", 15) { ready() && onMain { player.currentPosition } > 15_300 } }.isSuccess
        } finally {
            onMain { player.release() }
        }
    }

    @Test fun retrieverExtractorAndPlayer() {
        val file = sound()
        val c = HiddenContent(file)
        fun length(content: Content): String? {
            val r = MediaMetadataRetriever()
            val source = r.setContent(content)
            return r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION).also { r.release(); source.close() }
        }
        assertNotNull(length(c))
        assertEquals(length(FileContent(file)), length(c))
        MediaExtractor().run {
            val source = setContent(c)
            assertEquals(1, trackCount)
            release()
            source.close()
        }
        MediaPlayer().run {
            val source = setContent(c)
            prepare()
            assertTrue(abs(duration - 20_000) < 200)
            release()
            source.close()
        }
        LocalPlayer.extractor(context, c).run {
            assertEquals(1, trackCount)
            release()
        }
        assertArrayEquals(runBlocking { Waveform.of(file, 30) }, runBlocking { Waveform.of(c, 30) }, 0.001f)
        closed(c)
    }

    /** Tutte le prove di libarchive, rifatte da un contenuto senza file. */
    @Test fun libarchive() {
        val before = FileContents.make
        val made = ArrayList<HiddenContent>()
        FileContents.make = { f -> HiddenContent(f).also(made::add) }
        val result = try {
            JUnitCore.runClasses(NativeArchiveTest::class.java)
        } finally {
            FileContents.make = before
        }
        assertEquals("", result.failures.joinToString("\n\n") { "${it.testHeader}: ${it.trace.take(1500)}" })
        assertTrue(made.isNotEmpty())
        made.forEach(::closed)
    }

    @Test fun lockedWithDescriptorOpen() {
        // più grande di quello che Android legge in anticipo: quei byte li ha già, e li dà anche dopo
        val file = pdf(2600)
        assertTrue("${file.length()}", file.length() > 600_000)
        val c = HiddenContent(file)
        val d = c.descriptor(context)
        assertEquals(file.length(), d.statSize)
        FileInputStream(d.fileDescriptor).run { assertEquals('%'.code, read()) }
        val pages = PdfPages(c, context)
        c.lock()
        assertThrows(ErrnoException::class.java) { Os.pread(d.fileDescriptor, ByteArray(100), 0, 100, file.length() - 100) }
        // la pagina può venire bianca o mancare, ma l'app resta in piedi
        pages.render(1300, 800)
        pages.close()
        d.close()
        assertNull(Thumbnails.make(context, c, 100))
        closed(c)
    }
}
