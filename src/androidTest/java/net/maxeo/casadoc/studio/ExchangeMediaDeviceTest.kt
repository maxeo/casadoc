package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaCodec.BufferInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.audio.SpeechFile
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.exchange.ExchangeFormat
import net.maxeo.casadoc.video.exchange.MediaKind
import net.maxeo.casadoc.video.exchange.ProjectArrival
import net.maxeo.casadoc.video.exchange.ProjectExport
import net.maxeo.casadoc.video.exchange.ProjectImport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

/** Le misure dei file veri e il giro completo con i lettori di XML e ZIP di Android. I file si fanno qui: una foto, un tono e un video esportato dall'app. */
@RunWith(AndroidJUnit4::class)
class ExchangeMediaDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.filesDir, "exchange-test").also { it.deleteRecursively(); it.mkdirs() }
    private val media = ExchangeMedia(context)
    private val s = 1_000_000L

    @After fun clean() {
        folder.deleteRecursively()
    }

    private val photo by lazy {
        File(folder, "foto.jpg").also { f ->
            val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 120, 200)) }
            f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
    }
    private val video by lazy { MontageExport(context, Sources(context), VideoProject("v", "video", listOf(Clip("a", photo, 0, 4 * s, still = true))), false, File(folder, "out")).run(Progress()) }
    private val tone by lazy {
        File(folder, "tono.m4a").also { f -> SpeechFile(f, 64_000).use { it.add(ByteArray(44_100 * 2 * 3), 44_100 * 2 * 3, 44_100); it.finish() } }
    }

    /** Il video coi tempi dati da [time] e girato di [turn] gradi, senza ricomprimerlo. */
    private fun again(name: String, turn: Int, time: (Int, Long) -> Long) = File(folder, name).also { f ->
        val x = MediaExtractor().apply { setDataSource(video.path) }
        val track = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        x.selectTrack(track)
        val muxer = MediaMuxer(f.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply { setOrientationHint(turn) }
        val out = muxer.addTrack(x.getTrackFormat(track))
        muxer.start()
        val buffer = ByteBuffer.allocate(4 shl 20)
        var n = 0
        while (true) {
            val size = x.readSampleData(buffer, 0)
            if (size < 0) break
            muxer.writeSampleData(out, buffer, BufferInfo().apply { set(0, size, time(n++, x.sampleTime), if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) 1 else 0) })
            x.advance()
        }
        muxer.stop()
        muxer.release()
        x.release()
    }

    @Test fun misureDeiFileVeri() {
        val p = media.info(photo)!!
        assertEquals(listOf(MediaKind.PHOTO, 640, 360, 0, 0L), listOf(p.kind, p.width, p.height, p.rotation, p.length))
        assertFalse(p.audio)
        val v = media.info(video)!!
        assertEquals(MediaKind.VIDEO, v.kind)
        assertTrue("dura ${v.length}", abs(v.length - 4 * s) < 200_000)
        assertTrue("${v.fps} al secondo", v.fps in 10.0..61.0)
        assertFalse(v.variable)
        assertEquals(video.length(), v.bytes)
        val a = media.info(tone)!!
        assertEquals(listOf(MediaKind.AUDIO, 44_100), listOf(a.kind, a.sampleRate))
        assertTrue(a.channels in 1..2 && abs(a.length - 3 * s) < 200_000)
    }

    @Test fun giratiEAFrequenzaVariabile() {
        ExifInterface(photo.path).run { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        assertEquals(90, media.info(photo)!!.rotation)
        val turned = media.info(again("girato.mp4", 90) { _, t -> t })!!
        assertEquals(90, turned.rotation)
        assertEquals(turned.height to turned.width, turned.shown)
        assertFalse(turned.variable || turned.audio)
        val slowing = media.info(again("variabile.mp4", 0) { n, _ -> n * 33_333L + maxOf(0, n - 30) * 20_000L })!!
        assertTrue(slowing.variable)
        assertTrue(slowing.fps > 0)
    }

    @Test fun quelloCheNonSiLeggeENull() {
        assertNull(media.info(File(folder, "nonce.mp4")))
        for (name in listOf("finto.mp4", "finto.jpg", "finto.m4a", "finto.mxf")) assertNull(name, media.info(File(folder, name).apply { writeText("ciao") }))
    }

    @Test fun andataERitornoSuAndroid() {
        val p = VideoProject("p", "Giro", listOf(Clip("a", video, 0, 2 * s), Clip("b", photo, 0, 3 * s, still = true), Clip("c", video, s, 3 * s)), sounds = listOf(Sound("m", tone, s, 0, 2 * s, 0f, false)))
        val projects = VideoProjects(File(folder, "progetti"))
        for (format in ExchangeFormat.entries) {
            val zip = File(folder, "giro-${format.extension}.zip")
            zip.outputStream().use { ProjectExport.prepare(p, format, "Giro", media::info).writeTo(it) }
            assertTrue(format.name, ProjectImport.recognizes(zip))
            val phone = File(folder, "telefono")
            val made = ProjectArrival(File(phone, "CasaDoc"), FileOperations({ phone }), media::info, File(folder, "nessuno")).bring(ProjectImport.open(zip), "Giro", Progress(), projects::save)
            assertTrue("$format: ${made.missing} ${made.unreadable}", made.missing.isEmpty() && made.unreadable.isEmpty())
            assertEquals(format.name, p.clips.map { it.file.name }, made.project.clips.map { it.file.name })
            for ((x, y) in p.clips zip made.project.clips) assertTrue("$format: ${y.length} invece di ${x.length}", abs(x.length - y.length) < 70_000)
            assertEquals(listOf("tono.m4a"), made.project.sounds.map { it.file.name })
            assertNotNull(projects.load(made.project.id))
        }
    }
}
