package net.maxeo.casadoc.studio

import android.media.MediaFormat
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.SaveChoice
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoCodec
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.exchange.ProjectImport
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile
import kotlin.math.abs

/** «Salva come…» in ogni formato, coi campioni di [MontageDeviceTest]; i file fatti restano in `files/save-out`, da controllare sul PC con ffprobe. */
@RunWith(AndroidJUnit4::class)
class SaveAsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "save-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L
    private var n = 0

    private fun f(name: String) = File(File(context.filesDir, "studio-samples"), name).also { assumeTrue("manca $name", it.canRead()) }
    private fun clip(name: String, from: Long, to: Long, vararg effects: Effect, still: Boolean = false, sound: ClipSound = ClipSound()) = Clip("c${n++}", f(name), from, to, still, effects = effects.toList(), sound = sound)

    /** In piedi, col primo pezzo che decide la forma, un effetto, una foto e audio diversi. */
    private fun mixed() = VideoProject("m", "", listOf(clip("portrait.mp4", 0, 2 * s, Effect(EffectKind.SEPIA, 0, s)), clip("mono44.mp4", 0, 2 * s), clip("photo.jpg", 0, Edits.PHOTO, still = true)))

    private fun save(name: String, p: VideoProject, choice: SaveChoice, progress: Progress = Progress()): File {
        val codec = abilities.codec(choice)
        out.listFiles().orEmpty().filter { it.nameWithoutExtension == name }.forEach { it.delete() }
        val started = System.currentTimeMillis()
        val made = MontageExport(context, sources, p.copy(name = name), choice.light, out, choice.format, codec).run(progress)
        val guess = SaveEstimate.of(context, p, choice, sources).bytes
        Log.i("SaveAsTest", "${made.name}: ${made.length()} byte (previsti $guess) in ${System.currentTimeMillis() - started} ms")
        assertEquals(name + "." + choice.format.extension, made.name)
        assertFalse(WorkFiles.folder("save-as").exists())
        return made
    }

    private fun formats(file: File) = VideoSource.read(context, file) { x -> (0 until x.trackCount).map(x::getTrackFormat) }
    private fun List<MediaFormat>.mimes() = map { it.getString(MediaFormat.KEY_MIME) }.toSet()

    private fun video(name: String, choice: SaveChoice, audio: String) {
        assumeTrue(choice.format in abilities.formats(choice.format.group, heard = true, document = false))
        val p = mixed()
        val made = save(name, p, choice)
        val tracks = formats(made)
        assertEquals(setOf(abilities.codec(choice).mime, audio), tracks.mimes())
        assertTrue("${sources.length(made)}", abs(sources.length(made) - p.length) < 300_000)
        val (w, h) = sources.info(made)!!.shown
        assertTrue("$w × $h", h > w)
        // se il codificatore non arriva alla misura voluta, il foglio lo aveva detto
        val e = SaveEstimate.of(context, p, choice, sources)
        val (ew, eh) = e.shrunk ?: e.plan!!.let { it.width to it.height }
        assertTrue("$w × $h invece di $ew × $eh", abs(w - ew) <= 16 && abs(h - eh) <= 16)
        // a metà si vede qualcosa, anche saltandoci
        assertNotNull(Sources.frame(made, p.length / 2, 320, 320))
    }

    @Test fun mp4() = video("mp4", SaveChoice(SaveFormat.MP4), "audio/mp4a-latm")
    @Test fun mp4Compatto() = video("compatto", SaveChoice(SaveFormat.MP4_SMALL), "audio/mp4a-latm")
    @Test fun mkv() = video("mkv", SaveChoice(SaveFormat.MKV), "audio/mp4a-latm")
    @Test fun mkvCompatto() = video("mkv-compatto", SaveChoice(SaveFormat.MKV, compact = true), "audio/mp4a-latm")
    @Test fun webm() = video("webm", SaveChoice(SaveFormat.WEBM, light = true), "audio/opus")

    @Test fun mkvCopiato() {
        // da un fotogramma intero (ce n'è uno al secondo) si copia tutto: sul PC i fotogrammi si confrontano con quelli di partenza
        val p = VideoProject("k", "", listOf(clip("land.mp4", s, 5 * s)))
        assertTrue(SaveEstimate.of(context, p, SaveChoice(SaveFormat.MKV), sources).plan!!.plainCut)
        val made = save("mkv-taglio", p, SaveChoice(SaveFormat.MKV))
        assertEquals(setOf(VideoCodec.H264.mime, "audio/mp4a-latm"), formats(made).mimes())
        assertTrue(abs(sources.length(made) - p.length) < 300_000)
    }

    @Test fun gif() {
        val made = save("gif", mixed(), SaveChoice(SaveFormat.GIF))
        val head = made.inputStream().use { i -> ByteArray(10).also { i.read(it) } }
        assertEquals("GIF89a", String(head, 0, 6))
        assertEquals(480, (head[8].toInt() and 255) or (head[9].toInt() and 255 shl 8))
    }

    @Test fun soloAudio() {
        val p = mixed().copy(sounds = listOf(Sound("m", f("music.m4a"), s, 0, 4 * s, -6f, true)))
        for ((format, mime) in listOf(SaveFormat.M4A to "audio/mp4a-latm", SaveFormat.MP3 to "audio/mpeg", SaveFormat.OPUS to "audio/opus", SaveFormat.FLAC to "audio/flac", SaveFormat.WAV to "audio/raw")) {
            val made = save("suono-${format.extension}", p, SaveChoice(format))
            assertEquals(setOf(mime), formats(made).mimes())
            assertTrue("$format ${sources.length(made)}", abs(sources.length(made) - p.length) < 150_000)
        }
    }

    @Test fun ilSilenzioInFondoResta() {
        // l'audio finisce dopo due secondi, il montaggio dopo cinque
        val p = VideoProject("z", "", listOf(clip("land.mp4", 0, 2 * s), clip("noaudio.mp4", 0, 2 * s), clip("photo.jpg", 0, s, still = true)))
        val made = save("silenzio", p, SaveChoice(SaveFormat.WAV))
        fun whole(f: File) = formats(f).single().let { 44 + 5L * it.getInteger(MediaFormat.KEY_SAMPLE_RATE) * it.getInteger(MediaFormat.KEY_CHANNEL_COUNT) * 2 }
        assertEquals(whole(made), made.length())
        // e comincia da silenzio anche un montaggio che si sente solo dopo; la frequenza può essere un'altra, la decide il primo pezzo
        val late = save("silenzio-prima", p.copy(clips = p.clips.reversed()), SaveChoice(SaveFormat.WAV))
        assertEquals(whole(late), late.length())
    }

    @Test fun annullandoNonRestaNiente() {
        for (format in listOf(SaveFormat.MP4, SaveFormat.MKV, SaveFormat.WEBM, SaveFormat.GIF, SaveFormat.MP3)) for (at in listOf(20, 70)) {
            var cancel: Progress? = null
            val progress = Progress { done, total, _ -> if (total > 0 && done * 100 / total >= at) cancel?.cancel() }
            cancel = progress
            // il solo suono è così veloce che un montaggio corto finisce prima di arrivarci
            val p = if (format.group == SaveGroup.SOUND) VideoProject("l", "", List(60) { clip("land.mp4", 0, 10 * s) }) else mixed()
            assertThrows("$format $at", CancellationException::class.java) { save("annullato", p, SaveChoice(format), progress) }
            assertEquals(emptyList<File>(), out.listFiles().orEmpty().filter { it.name.startsWith("annullato") })
            assertFalse(WorkFiles.folder("save-as").exists())
        }
    }

    @Test fun ilProgettoSiRiapre() {
        val p = mixed().copy(name = "Prova di scambio")
        for (format in listOf(SaveFormat.XMEML, SaveFormat.FCPXML, SaveFormat.OTIO)) {
            val made = SaveEstimate.writeProject(context, p, format, Progress(), File(out, format.name))
            Log.i("SaveAsTest", "$format ${made.name}: ${made.length()} byte (previsti ${SaveEstimate.of(context, p, SaveChoice(format), sources).bytes})")
            ZipFile(made).use { zip -> assertEquals(p.files.size + 1, zip.size()) }
            val i = ProjectImport.open(made)
            val folder = File(out, "aperto-$format").also { it.mkdirs() }
            for (f in i.files) File(folder, f.name).outputStream().use { to -> i.extract(f, to) {} }
            val again = i.build("x", File(folder, "blank.png"), at = { File(folder, it.name) }, info = ExchangeMedia(context, sources)::info)
            assertEquals(emptyList<File>(), again.missing)
            assertEquals(p.clips.size, again.project.clips.size)
            assertTrue(abs(again.project.length - p.length) < 100_000)
            made.delete()
        }
    }

    /** Quanto pesa davvero una GIF, per la stima del foglio: con riprese diverse. */
    @Test fun ilPesoDelleGif() {
        for (name in listOf("land", "portrait", "room", "talk", "A", "B")) {
            val p = VideoProject("g", "", listOf(clip("$name.mp4", 0, 3 * s)))
            val made = save("gif-$name", p, SaveChoice(SaveFormat.GIF))
            val plan = SaveEstimate.of(context, p, SaveChoice(SaveFormat.GIF), sources).plan!!
            Log.i("SaveAsTest", "gif-$name: ${made.length() / (plan.width.toDouble() * plan.height * 36)} byte per punto")
        }
    }
}
