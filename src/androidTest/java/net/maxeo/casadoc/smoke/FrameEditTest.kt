package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.createVideo
import net.maxeo.casadoc.library.video
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Words
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** «Modifica questo fotogramma» dai pulsanti, sull'app vera. Le schermate restano in `files/studio-out`. */
@RunWith(AndroidJUnit4::class)
class FrameEditTest : SmokeBase() {
    private val out = File(app.filesDir, "studio-out").apply { mkdirs() }
    private val shots = File(app.filesDir, "shots/made")
    private val drafts = File(app.filesDir, Drafts.FOLDER)
    private val prefs = app.getSharedPreferences("video-editor", 0)
    private val projects = ArrayList<String>()
    private lateinit var model: AppViewModel

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    /** Un disco rosa in mezzo a un fondo verde, fermo: una ripresa di quattro secondi. */
    @Suppress("DEPRECATION")
    // fuori dall'app, come una ripresa vera: da uno spazio suo che non è dei progetti l'editor di foto non apre niente
    private val take = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES).apply { mkdirs() }, "fotogramma-schermo.mp4").also { file ->
        if (file.isFile) return@also
        val b = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(Samples.GREEN) }
        Canvas(b).drawCircle(640f, 360f, 70f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Samples.PINK })
        val picture = File(out, "fotogramma-schermo.png").also { p -> p.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        MontageExport(app, Sources(app), VideoProject("x", "fotogramma-schermo", listOf(Clip("a", picture, 0, 4_000_000, still = true))), false, out).run(Progress()).copyTo(file, overwrite = true)
    }

    private fun launch() {
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
    }

    private fun open(vararg zones: HiddenZone): EditorSession {
        launch()
        return show(model.studio.projects.create(tag, listOf(Clip("uno", take, 310_000, 3_900_000, zones = zones.toList()))).also { projects += it.id })
    }

    private fun show(p: VideoProject): EditorSession {
        main { model.videoEditor.listOpen = true; model.studio.open = p.id }
        val s = screen.wait("l'editor video") { model.videoEditor.session?.takeIf { it.project.id == p.id } }
        main { s.clear(); s.selected = 0; s.position = 500_000 }
        return s
    }

    private fun frame(): PhotoSession {
        screen.press(R.string.video_clip_edit)
        screen.press(R.string.video_frame_edit)
        return shown()
    }

    /** L'editor di foto, quando il fotogramma si vede. */
    private fun shown() = screen.wait("l'editor di foto", 60) { model.photoEditor.session }.also { screen.find(R.string.photoedit_layers); picture() }

    private fun picture() = screen.wait("il fotogramma sullo schermo", 60) { true.takeIf { screen.share(Samples.GREEN) > .03f } }

    /** Una scritta blu in alto a sinistra. */
    private fun write(s: PhotoSession) {
        val steps = s.project.layers.size
        main { model.photoEditor.place(Words("Ciao", s.project.height / 5f, back = Samples.BLUE and 0xffffff), Affine.move(s.project.width * .25, s.project.height * .25), "Ciao", 1f) }
        screen.wait("la scritta") { true.takeIf { s.project.layers.size > steps && s.waiting.isEmpty() } }
    }

    private fun finish() {
        screen.press(R.string.video_photo_done)
        screen.wait("il ritorno al montaggio", 90) { true.takeIf { model.photoEditor.session == null } }
    }

    private fun select(s: EditorSession) = main { model.videoEditor.retouched = null; s.clear(); s.selected = 0; s.position = 500_000 }

    private fun shot(name: String) = File(out, "fotogramma-$name.png").outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun blue(c: Int) = Color.blue(c) > 150 && Color.red(c) < 90 && Color.green(c) < 100
    private fun pink(b: Bitmap) = (0 until b.width * b.height step 7).count { val c = b.getPixel(it % b.width, it / b.width); Color.alpha(c) > 20 && Color.red(c) - Color.green(c) > 60 }

    @After fun clean() {
        if (::model.isInitialized) {
            main { model.photoEditor.later(); model.photoEditor.close(); model.videoEditor.close(); model.videoEditor.listOpen = false }
            screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
            projects.forEach(model.studio.projects::delete)
        }
        take.delete()
        app.made.tidy()
    }

    /** Il giro intero: si scrive, si torna, si cambia il tratto, si riapre, si annulla e si toglie. */
    @Test fun siScriveESiTorna() {
        prefs.edit().remove("retouched").commit()
        val s = open()
        val before = s.project
        screen.press(R.string.video_clip_edit)
        screen.reach(screen.text(R.string.video_frame_edit))
        shot("menu")
        screen.press(R.string.video_frame_edit)
        val e = shown()
        // la misura non si cambia: tornerebbe storto
        assertFalse(screen.contains(screen.text(R.string.photoedit_size)) || screen.contains(screen.text(R.string.retouch_crop)))
        write(e)
        screen.wait("la scritta sullo schermo") { true.takeIf { screen.share(Samples.BLUE) > .002f } }
        shot("editor")
        finish()
        // la prima volta si dice che resta fermo
        screen.find(R.string.video_frame_still)
        picture()
        shot("avviso")
        val patch = s.project.clips[0].patches.single()
        assertEquals(shots, patch.file.parentFile)
        assertEquals("png", patch.file.extension)
        assertTrue("$patch", patch.at in 700_000..810_000 && patch.start == patch.at && patch.end == patch.at + 2_000_000)
        val image = BitmapFactory.decodeFile(patch.file.path)
        assertEquals(1280 to 720, image.width to image.height)
        assertTrue(blue(image.getPixel(320, 120)) || blue(image.getPixel(320, 180)))
        assertEquals("fuori dalla scritta è trasparente", 0, Color.alpha(image.getPixel(640, 360)) + Color.alpha(image.getPixel(1200, 650)))
        screen.wait("la bozza buttata") { true.takeIf { s.saved && drafts.listFiles().orEmpty().none { File(it, "project.json").isFile } } }
        assertEquals("dei file del ritocco resta solo l'immagine", 1, shots.list().orEmpty().count { it.endsWith(".png") && File(shots, it).lastModified() >= before.changed })

        // un passo solo, avanti e indietro
        main { s.undo() }
        assertEquals(before.clips, s.project.clips)
        app.made.tidy()
        assertTrue("annullando può servire ancora", patch.file.isFile)
        main { s.redo() }
        assertEquals(listOf(patch), s.project.clips[0].patches)

        // il tratto si cambia coi pulsanti
        select(s)
        screen.press(R.string.video_clip_edit)
        screen.press(screen.text(R.string.video_frame_number, 1))
        screen.find(R.string.video_frame_again)
        shot("tratto")
        main { s.position = 1_500_000 }
        screen.press(R.string.zones_to)
        screen.wait("la fine nuova") { true.takeIf { s.project.clips[0].patches[0].end in 1_750_000..1_830_000 } }
        assertEquals(patch.start, s.project.clips[0].patches[0].start)

        // si riapre, senza cambiare niente si torna e basta
        main { s.position = 500_000 }
        screen.press(R.string.video_frame_again)
        val again = shown()
        assertEquals(1, again.project.layers.size)
        val now = s.project
        finish()
        assertEquals(now, s.project)

        // e si toglie
        select(s)
        screen.press(R.string.video_clip_edit)
        screen.press(screen.text(R.string.video_frame_number, 1))
        screen.press(R.string.video_frame_remove)
        screen.wait("tolto") { true.takeIf { s.project.clips == before.clips } }
        screen.wait("il montaggio salvato") { true.takeIf { s.saved } }
        main { model.videoEditor.close() }
        screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
        app.made.tidy()
        assertFalse("il file che non serve più se ne va", patch.file.exists())
    }

    /** Un filtro cambia tutto: si propone il colore, che annulla il ritocco e apre gli effetti del pezzo; o si tiene. */
    @Test fun conUnFiltroSiProponeIlColore() {
        val s = open()
        val before = s.project.clips
        fun invert() {
            val e = frame()
            main { e.step(e.project.copy(layers = e.project.layers + Layer("filtro", "", Adjust(Invert)))) }
            screen.wait("il filtro") { true.takeIf { e.project.layers.size == 2 && e.waiting.isEmpty() } }
            finish()
            screen.find(R.string.video_frame_whole_title)
        }
        invert()
        shot("tutto")
        screen.press(R.string.video_frame_use_color)
        screen.wait("com'era") { true.takeIf { s.project.clips == before } }
        screen.find(R.string.studio_fx_colors)
        shot("colore")
        main { model.videoEditor.close() }
        screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
        // chiuso e riaperto prima che lo schermo si ridisegni, lo stesso montaggio non si riapre: a mano non si può
        screen.find(tag)
        val t = show(model.studio.projects.load(projects[0])!!)
        invert()
        screen.press(R.string.video_frame_keep)
        assertEquals(1, t.project.clips[0].patches.size)
    }

    /** La zona nascosta sta sul disco rosa: l'editor di foto non lo vede, e nella bozza e fra i file fatti non c'è. */
    @Test fun laZonaCopreGiaNellEditor() {
        val z = HiddenZone("z", 0, 4_000_000, ZoneKind.COVER, ZoneShape.OVAL, listOf(PairPoint(.1f, .18f)), listOf(ZoneKey(0, .5f, .5f)))
        assertTrue("la prova deve saper cadere", pink(Sources.frame(take, 800_000, 1280, 720)!!) > 100)
        val s = open(z)
        val e = frame()
        shot("coperto")
        write(e)
        val draft = File(drafts, e.id)
        assertEquals(0, pink(BitmapFactory.decodeFile(File(draft, "before.png").path)))
        assertEquals(listOf("before.png"), draft.list().orEmpty().filter { it.endsWith(".png") })
        finish()
        assertEquals(0, pink(BitmapFactory.decodeFile(s.project.clips[0].patches.single().file.path)))
        val video = MontageExport(app, Sources(app), s.project.copy(name = "fotogramma-coperto"), false, out).run(Progress())
        for (t in 0L..3_400_000 step 400_000) assertEquals("$t", 0, pink(Sources.frame(video, t, 1280, 720)!!))
    }

    /** La foto di un fermo immagine è intera e ha le zone della ripresa: ritagliandola nell'editor quello che c'è sotto si sposta, e non si deve scoprire. */
    @Test fun ilFermoCopertoNonSiScopreRitagliandolo() {
        val z = HiddenZone("z", 0, 60_000_000, ZoneKind.COVER, ZoneShape.OVAL, listOf(PairPoint(.1f, .18f)), listOf(ZoneKey(0, .5f, .5f)))
        launch()
        val photo = File(out, "fotogramma-schermo.png")
        val inside = app.made.make("png") { photo.copyTo(it, overwrite = true) }
        val s = show(model.studio.projects.create(tag, listOf(Clip("uno", inside, 0, 2_000_000, still = true, zones = listOf(z)))).also { projects += it.id })
        repeat(2) {
            screen.press(R.string.video_clip_edit)
            screen.press(R.string.video_photo_open)
            val e = shown()
            // via la parte sinistra: il disco esce dalla zona
            main { e.step(Edits.canvas(e.project, e.project.width * 3 / 4, e.project.height, Affine.move(-e.project.width / 4.0, 0.0))) }
            finish()
            val clip = s.project.clips[0]
            assertEquals(listOf(z), clip.zones)
            assertEquals(0, pink(BitmapFactory.decodeFile(clip.file.path)))
            val video = MontageExport(app, Sources(app), s.project.copy(name = "fermo-ritagliato"), false, out).run(Progress())
            for (t in 0L..1_800_000 step 600_000) assertEquals("$t", 0, pink(Sources.frame(video, t, 1280, 720)!!))
            main { s.clear(); s.selected = 0 }
        }
    }

    /** L'app chiusa mentre si ritocca: riaprendola si finisce, e il ritocco arriva nel suo montaggio. */
    @Test fun lAppChiusaMentreSiRitocca() {
        val s = open()
        val id = s.project.id
        write(frame())
        kotlinx.coroutines.runBlocking { model.photoEditor.flush() }
        screen.close()
        launch()
        shown()
        finish()
        screen.wait("il ritocco nel montaggio") { true.takeIf { model.studio.projects.load(id)!!.clips[0].patches.size == 1 } }
    }

    /** In un Video CasaDoc l'immagine entra fra gli allegati, e quella tolta se ne va. */
    @Test fun inUnDocumento() {
        launch()
        val id = app.library.createVideo(VideoProject("p", tag, listOf(Clip("uno", take, 310_000, 3_900_000))), tag, null, false, Progress()) { _, f -> f.writeBytes(File(out, "fotogramma-schermo.png").readBytes()) }
        app.changed()
        fun attachments() = app.library.open(id).manifest.attachments.size
        val s = show(app.library.video(id)!!)
        write(frame())
        finish()
        screen.wait("il documento salvato") { true.takeIf { s.saved && app.library.video(id)!!.clips[0].patches.size == 1 } }
        assertEquals(2, attachments())
        assertTrue(app.library.video(id)!!.clips[0].patches[0].file.startsWith(app.library.open(id).folder))
        main { model.videoEditor.retouched = null; s.step(s.project.copy(clips = s.project.clips.map { it.copy(patches = emptyList()) })) }
        screen.wait("salvato") { true.takeIf { s.saved } }
        main { model.videoEditor.close() }
        screen.wait("gli allegati riordinati") { true.takeIf { attachments() == 1 } }
    }

    /** Uno schermo stretto coi caratteri grandi, e un tablet: tutto si legge e si raggiunge. */
    @Test fun strettoCoiCaratteriGrandiESulTablet() {
        fun override(what: String) = screen.shell("wm $what").lines().firstOrNull { it.startsWith("Override") }?.substringAfter(": ")
        val (size, density) = override("size") to override("density")
        val font = screen.shell("settings get system font_scale").trim()
        try {
            for ((name, wm) in listOf("stretto" to Triple("720x1280", "360", "2.0"), "tablet" to Triple("1600x2560", "320", "1.0"))) {
                screen.shell("wm size ${wm.first}"); screen.shell("wm density ${wm.second}"); screen.shell("settings put system font_scale ${wm.third}")
                val s = open()
                // la proposta degli strumenti rapidi, qui, coprirebbe tutto il fotogramma
                main { model.photoEditor.dot(false) }
                write(frame())
                shot("$name-editor")
                finish()
                select(s)
                screen.press(R.string.video_clip_edit)
                screen.reach(screen.text(R.string.video_frame_number, 1))
                shot("$name-menu")
                screen.press(screen.text(R.string.video_frame_number, 1))
                screen.find(R.string.zones_from)
                shot("$name-tratto")
                screen.press(R.string.video_frame_remove)
                screen.wait("tolto") { true.takeIf { s.project.clips[0].patches.isEmpty() } }
                main { model.videoEditor.close() }
                screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
                screen.close()
            }
        } finally {
            screen.shell("wm size ${size ?: "reset"}"); screen.shell("wm density ${density ?: "reset"}"); screen.shell("settings put system font_scale ${if (font == "null") "1.0" else font}")
        }
    }
}
