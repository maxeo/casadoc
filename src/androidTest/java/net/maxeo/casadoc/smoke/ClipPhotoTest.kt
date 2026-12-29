package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorSpace
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.developer.DeveloperTool
import net.maxeo.casadoc.developer.DeveloperTools
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.createVideo
import net.maxeo.casadoc.library.video
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.ClipPlace
import net.maxeo.casadoc.photoedit.DraftInfo
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.ReadyPhoto
import net.maxeo.casadoc.photoedit.Words
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.VideoProject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Una foto del montaggio che va nell'editor avanzato e torna: cambia solo il suo pezzo, si riapre dai livelli, e chiudendo l'app a metà non si perde niente. */
@RunWith(AndroidJUnit4::class)
class ClipPhotoTest : SmokeBase() {
    private val made = ArrayList<File>()
    private val projects = ArrayList<String>()
    private val shots = File(app.filesDir, "shots/made")
    private val drafts = Drafts(File(app.filesDir, Drafts.FOLDER))

    private lateinit var model: AppViewModel
    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    private fun launch() {
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
    }

    @Suppress("DEPRECATION")
    private fun photo(name: String = "mare", width: Int = 800, height: Int = 600, space: ColorSpace.Named = ColorSpace.Named.SRGB, color: Int = Samples.GREEN): File {
        val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, false, ColorSpace.get(space))
        // con P3 un rosso che in sRGB non esiste
        if (space == ColorSpace.Named.DISPLAY_P3) bitmap.eraseColor(Color.pack(1f, 0f, 0f, 1f, ColorSpace.get(space))) else bitmap.eraseColor(color)
        return File(folder, "$tag-$name.jpg").also { f -> f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) } }.also(made::add)
    }

    private fun project(vararg clips: Clip): VideoProject = model.studio.projects.create(tag, clips.toList()).also { projects += it.id }
    private fun still(id: String, file: File) = Clip(id, file, 0, 3_000_000, still = true)

    /** Apre il progetto, come dall'elenco che gli resta sotto, e sceglie il pezzo [index]. */
    private fun open(p: VideoProject, index: Int) = main { model.videoEditor.listOpen = true; model.studio.open = p.id }.let {
        screen.wait("l'editor video") { model.videoEditor.session?.takeIf { it.project.id == p.id } }.also { s -> main { s.clear(); s.selected = index } }
    }

    private fun editor(): PhotoSession {
        screen.press(R.string.video_clip_edit)
        screen.press(R.string.video_photo_open)
        return shown()
    }

    private fun shown() = screen.wait("l'editor di foto") { model.photoEditor.session }.also { screen.find(R.string.photoedit_layers) }

    /** Una scritta blu su un fondo blu: occupa abbastanza da trovarne il colore. */
    private fun write(s: PhotoSession, text: String = "Ciao mare") {
        val steps = s.project.layers.size
        main { model.photoEditor.place(Words(text, s.project.height / 4f, back = Samples.BLUE and 0xffffff), Affine.move(s.project.width / 2.0, s.project.height / 2.0), text, 1f) }
        screen.wait("la scritta") { true.takeIf { s.project.layers.size > steps && s.waiting.isEmpty() } }
    }

    private fun finish() {
        screen.press(R.string.video_photo_done)
        screen.wait("il ritorno al montaggio", 90) { true.takeIf { model.photoEditor.session == null } }
        screen.find(R.string.studio_split)
    }

    private fun picked(f: File): Bitmap = BitmapFactory.decodeFile(f.path)
    private fun blue(c: Int) = Color.blue(c) > 150 && Color.red(c) < 90 && Color.green(c) < 100

    /** Quanta parte dell'immagine è del fondo blu della scritta. */
    private fun share(b: Bitmap): Float {
        var hit = 0
        var all = 0
        for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) {
            if (blue(b.getPixel(x, y))) hit++
            all++
        }
        return hit.toFloat() / all
    }

    private fun drafts() = drafts.root.listFiles().orEmpty().filter { File(it, "project.json").isFile }
    private fun saved(id: String) = model.studio.projects.load(id)!!

    @After fun clean() {
        if (::model.isInitialized) {
            main { model.photoEditor.later(); model.photoEditor.close(); model.videoEditor.close(); model.videoEditor.listOpen = false }
            screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
            projects.forEach(model.studio.projects::delete)
        }
        made.forEach { it.delete() }
        app.made.tidy()
    }

    /** Il giro intero dai pulsanti: la scritta si vede nell'anteprima e nel video, e riaprendo è ancora una scritta. */
    @Test fun unaScrittaSullaFoto() {
        launch()
        val photo = photo()
        val p = project(still("uno", photo), still("due", photo))
        val s = open(p, 1)
        screen.wait("l'anteprima", 60) { true.takeIf { screen.share(Samples.GREEN) > 0.05f } }
        main { s.position = 4_000_000 }
        val e = editor()
        assertFalse(model.photoEditor.unsaved)
        write(e)
        finish()
        val clip = s.project.clips[1]
        assertEquals(p.clips[0], s.project.clips[0])
        assertEquals(photo, clip.made!!.original)
        assertEquals(setOf("jpg", "ora"), setOf(clip.file.extension, clip.made!!.layers.extension))
        assertTrue(clip.file.parentFile == shots && clip.made!!.layers.parentFile == shots)
        assertTrue("${share(picked(clip.file))}", share(picked(clip.file)) > 0.1f)
        assertEquals("si torna nello stesso punto", 4_000_000L, s.position)
        screen.wait("la scritta nell'anteprima", 60) { true.takeIf { screen.share(Samples.BLUE) > 0.02f } }
        screen.wait("il montaggio salvato") { true.takeIf { s.saved } }
        assertEquals(s.project.clips, saved(p.id).clips)
        screen.wait("la bozza buttata") { true.takeIf { drafts().isEmpty() } }

        // un passo solo, avanti e indietro
        screen.press(R.string.document_undo)
        screen.wait("com'era") { true.takeIf { s.project.clips == p.clips } }
        app.made.tidy()
        screen.press(R.string.document_redo)
        screen.wait("di nuovo cambiata") { true.takeIf { s.project.clips[1] == clip } }
        assertTrue(clip.files.all { it.isFile })

        // il video fatto
        val out = File(app.filesDir, "studio-out").apply { mkdirs() }
        val video = MontageExport(app, Sources(app), s.project.copy(name = "foto-modificata"), false, out).run(Progress())
        MediaMetadataRetriever().run {
            setDataSource(video.path)
            fun at(us: Long) = share(getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)!!)
            assertTrue("prima della foto cambiata ${at(1_000_000)}", at(1_000_000) < 0.01f)
            assertTrue("sulla foto cambiata ${at(4_500_000)}", at(4_500_000) > 0.05f)
            release()
        }

        // riaperta è ancora una scritta, si riscrive, e la foto di partenza resta quella
        main { s.clear(); s.selected = 1 }
        val again = editor()
        assertEquals(2, again.project.layers.size)
        val words = again.artOf(again.project.layers[1]) as Words
        assertEquals("Ciao mare", words.text)
        main { again.selected = again.project.layers[1].id; model.photoEditor.redraw(again.selected!!, words.copy(text = "Buongiorno"), 1f) }
        screen.wait("la scritta nuova") { true.takeIf { again.waiting.isEmpty() && again.sketch == null && (again.artOf(again.layer) as Words).text == "Buongiorno" } }
        finish()
        assertEquals(photo, s.project.clips[1].made!!.original)
        assertTrue(s.project.clips[1].file != clip.file)

        // e si torna all'originale
        main { s.clear(); s.selected = 1 }
        screen.press(R.string.video_clip_edit)
        screen.press(R.string.video_photo_original)
        screen.wait("l'originale") { true.takeIf { s.project.clips == p.clips } }
        screen.wait("il montaggio salvato") { true.takeIf { s.saved } }
        // chiuso il montaggio, di quello che non serve più non resta niente
        main { model.videoEditor.close() }
        screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
        app.made.tidy()
        assertEquals(emptyList<File>(), clip.files.filter { it != photo && it.exists() })
    }

    /** L'app chiusa mentre si modifica: riaprendola la foto è lì, e finendo torna nel suo montaggio, che non è aperto. */
    @Test fun lAppChiusaMentreSiModifica() {
        launch()
        val p = project(still("uno", photo()))
        open(p, 0)
        write(editor())
        kotlinx.coroutines.runBlocking { model.photoEditor.flush() }
        screen.close()
        launch()
        val s = shown()
        assertEquals(ClipPlace(p.id, "uno"), s.info.origin.clip)
        assertEquals("Ciao mare", (s.artOf(s.project.layers[1]) as Words).text)
        finish()
        assertNotNull(model.videoEditor.session!!.project.clips[0].made)
        screen.wait("il montaggio salvato") { true.takeIf { saved(p.id).clips[0].made != null } }
        screen.wait("la bozza buttata") { true.takeIf { drafts().isEmpty() } }
    }

    /** L'app chiusa dopo «Fine» ma prima che il montaggio lo sapesse: i file restano, e ci arrivano la volta dopo. */
    @Test fun finitaMaMaiArrivata() {
        launch()
        val p = project(still("uno", photo()))
        val (photo, layers) = app.made.make("jpg") { photo("fatta", color = Samples.BLUE).copyTo(it, overwrite = true) } to app.made.make("ora") { it.writeText("livelli") }
        drafts.save("prova", PhotoProject(4, 4, listOf(Layer("a", "", Adjust(Invert)))), DraftInfo("Mare", PhotoPlace(null, clip = ClipPlace(p.id, "uno")), changed = true, ready = ReadyPhoto(photo.path, layers.path)))
        app.getSharedPreferences("photo-editor", 0).edit().putString("open", "prova").commit()
        app.made.tidy()
        assertTrue(photo.isFile && layers.isFile)
        screen.close()
        launch()
        screen.wait("la foto nel montaggio") { true.takeIf { saved(p.id).clips[0].file == photo } }
        assertEquals(layers, saved(p.id).clips[0].made!!.layers)
        assertNull(model.photoEditor.session)
        screen.wait("la bozza buttata") { true.takeIf { drafts().isEmpty() } }
    }

    /** Il pezzo eliminato mentre lo si modificava: la foto resta aperta, e se ne può salvare una copia. */
    @Test fun ilPezzoNonCePiu() {
        launch()
        val before = shots.list().orEmpty().toSet()
        val p = project(still("uno", photo()), still("due", photo("altra")))
        val montage = open(p, 0)
        val s = editor()
        write(s)
        main { montage.step(montage.project.copy(clips = montage.project.clips.drop(1))) }
        screen.press(R.string.video_photo_done)
        screen.find(R.string.video_photo_gone)
        assertTrue(model.photoEditor.session === s && model.photoEditor.unsaved && s.info.origin.clip == null)
        screen.find(R.string.common_save)
        assertEquals(listOf("due"), montage.project.clips.map { it.id })
        app.made.tidy()
        assertEquals(before, shots.list().orEmpty().toSet())
    }

    /** Con un'altra immagine lasciata a metà si chiede che farne, e quella resta finché non si sceglie. */
    @Test fun unAltraImmagineAMeta() {
        launch()
        val p = project(still("uno", photo()))
        drafts.save("prova", PhotoProject(4, 4, listOf(Layer("a", "", Adjust(Invert)))), DraftInfo("Altra", PhotoPlace(null), changed = true))
        app.getSharedPreferences("photo-editor", 0).edit().putString("open", "prova").commit()
        open(p, 0)
        screen.press(R.string.video_clip_edit)
        screen.press(R.string.video_photo_open)
        screen.wait("la domanda") { model.photoEditor.unfinished }
        assertTrue(File(drafts.folder("prova"), "project.json").isFile)
        assertNull(model.photoEditor.session)
        main { model.photoEditor.discard() }
        assertEquals(ClipPlace(p.id, "uno"), shown().info.origin.clip)
    }

    /** Un progetto che dice di usare un file della Cassaforte, o un altro posto dell'app, non lo apre. */
    @Test fun unFileDellAppNonEntra() {
        launch()
        val hidden = File(app.filesDir, "vault").let { v -> File(v.takeIf { it.isDirectory } ?: app.noBackupFilesDir, "$tag.jpg") }.also { photo("x").copyTo(it) }.also(made::add)
        val p = project(still("uno", hidden))
        open(p, 0)
        screen.press(R.string.video_clip_edit)
        screen.press(R.string.video_photo_open)
        screen.find(R.string.common_file_gone)
        assertNull(model.photoEditor.session)
        assertEquals(emptyList<File>(), drafts())
    }

    /** I colori larghi del telefono restano quelli, e una foto grande esce al più in 4K coi livelli interi. */
    @Test fun coloriEGrandezza() {
        launch()
        val large = photo("grande", 6000, 4000, ColorSpace.Named.DISPLAY_P3)
        val p = project(still("uno", large))
        val montage = open(p, 0)
        val s = editor()
        assertTrue(s.project.wide)
        write(s)
        val start = System.nanoTime()
        finish()
        val clip = montage.project.clips[0]
        Log.i("ClipPhoto", "24 MP: ${(System.nanoTime() - start) / 1_000_000} ms, foto ${clip.file.length()}, livelli ${clip.made!!.layers.length()}")
        val out = picked(clip.file)
        assertEquals(3240 to 2160, out.width to out.height)
        // il risultato è in sRGB, come il video, ma convertito: lo stesso rosso, non uno più spento
        fun reds(c: Color) = c.convert(ColorSpace.get(ColorSpace.Named.SRGB)).components.take(3).map { it.coerceIn(0f, 1f) }
        val was = reds(BitmapFactory.decodeFile(large.path, BitmapFactory.Options().apply { inSampleSize = 8 }).getColor(10, 10))
        val now = reds(out.getColor(10, 10))
        for (i in 0..2) assertTrue("$was $now", abs(was[i] - now[i]) < 0.03f)
        val video = MontageExport(app, Sources(app), montage.project.copy(name = "colori", clips = listOf(clip, p.clips[0].copy(id = "prima"))), false, File(app.filesDir, "studio-out").apply { mkdirs() }).run(Progress())
        MediaMetadataRetriever().run {
            setDataSource(video.path)
            val (edited, plain) = listOf(1_500_000L, 4_500_000L).map { reds(getFrameAtTime(it, MediaMetadataRetriever.OPTION_CLOSEST)!!.getColor(10, 10)) }
            Log.i("ClipPhoto", "nel file $was $now, nel video cambiata $edited, com'era $plain")
            for (i in 0..2) assertTrue("$was $edited", abs(was[i] - edited[i]) < 0.08f)
            release()
        }
        main { montage.clear(); montage.selected = 0 }
        val again = editor()
        assertEquals(6000 to 4000, again.project.width to again.project.height)
        assertTrue(again.project.wide)
    }

    /** Annullando, o tornando indietro senza salvare, il montaggio resta com'era. */
    @Test fun lasciandoStare() {
        launch()
        val p = project(still("uno", photo()))
        val montage = open(p, 0)
        val s = editor()
        // niente di cambiato: si torna e basta
        finish()
        assertEquals(p.clips, montage.project.clips)
        assertFalse(montage.history.canUndo)
        main { montage.clear(); montage.selected = 0 }
        write(editor())
        main { model.photoEditor.done(); model.photoEditor.stop() }
        screen.wait("fermato") { true.takeIf { !model.photoEditor.saving } }
        if (model.photoEditor.session != null) {
            assertEquals(p.clips, montage.project.clips)
            assertTrue(model.photoEditor.unsaved)
        }
        assertNotNull(s)
    }

    /** Finito lo spazio lo si dice, e non si perde niente: liberato, «Fine» funziona. */
    @Test fun loSpazioFinito() {
        launch()
        val before = shots.list().orEmpty().toSet()
        val p = project(still("uno", photo()))
        val montage = open(p, 0)
        val s = editor()
        write(s)
        main { app.settings.showDeveloper(true); DeveloperTools.set(DeveloperTool.FULL_STORAGE, true) }
        try {
            screen.press(R.string.video_photo_done)
            screen.wait("l'avviso") { true.takeIf { screen.contains(screen.text(R.string.files_no_space)) } }
            assertTrue(model.photoEditor.session === s && model.photoEditor.unsaved)
            assertEquals(p.clips, montage.project.clips)
            assertEquals(before, shots.list().orEmpty().toSet())
        } finally {
            main { DeveloperTools.set(DeveloperTool.FULL_STORAGE, false) }
        }
        finish()
        assertNotNull(montage.project.clips[0].made)
    }

    /** In un Video CasaDoc i file nuovi entrano fra gli allegati, e chiudendo restano solo quelli che servono. */
    @Test fun inUnDocumento() {
        launch()
        val id = app.library.createVideo(VideoProject("p", tag, listOf(still("uno", photo()))), tag, null, false, Progress()) { _, f -> f.writeBytes(photo("x").readBytes()) }
        app.changed()
        fun attachments() = app.library.open(id).manifest.attachments.size
        assertEquals(1, attachments())
        val montage = open(app.library.video(id)!!, 0)
        repeat(2) { n ->
            write(editor(), "Scritta $n")
            finish()
            screen.wait("il documento salvato") { true.takeIf { montage.saved && app.library.video(id)!!.clips[0].made != null && drafts().isEmpty() } }
            main { montage.clear(); montage.selected = 0 }
        }
        main { model.videoEditor.close() }
        screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
        val clip = screen.wait("gli allegati riordinati") { app.library.video(id)!!.clips[0].takeIf { attachments() == 3 } }
        assertTrue(clip.files.all { it.isFile && it.startsWith(app.library.open(id).folder) })
        assertEquals(emptyList<String>(), shots.list().orEmpty().filter { it == clip.file.name })
    }
}
