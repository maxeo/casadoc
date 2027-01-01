package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairMove
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.lookAt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** L'aspetto di un pezzo di un'altra traccia, dai pulsanti dell'app vera: vale per tutto il pezzo, o da qui in poi. Le schermate restano in `files/studio-out`. */
@RunWith(AndroidJUnit4::class)
class PieceLookTest : SmokeBase() {
    private val out = File(app.filesDir, "studio-out").apply { mkdirs() }
    private val projects = ArrayList<String>()
    private lateinit var model: AppViewModel

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    private fun picture(name: String, color: Int) = File(out, "$name.png").also { f ->
        f.outputStream().use { Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Sei secondi di [color], come video. */
    private fun film(name: String, color: Int) = File(out, "$name.mp4").also { file ->
        if (!file.isFile) MontageExport(app, Sources(app), VideoProject("x", name, listOf(Clip("a", picture(name, color), 0, 6_000_000, still = true))), false, out).run(Progress())
    }
    private val take = film("aspetto-sotto", Samples.GREEN)

    /** Sotto sei secondi di verde, sopra da 0,8 a 5 secondi un riquadro rosa; con [paired] il rosa è la seconda camera della ripresa. */
    private fun open(moves: List<PairMove> = emptyList(), film: Boolean = true, paired: Boolean = false): EditorSession {
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
        val over = Overlay("sopra", picture("aspetto-sopra", Samples.PINK), 800_000, 0, 4_200_000, still = true, look = PairLook(shape = PairShape.TALL), moves = moves)
        val made = model.studio.projects.create(tag, listOf(Clip("uno", if (film) take else picture("aspetto-sotto", Samples.GREEN), 0, 6_000_000, still = !film))).also { projects += it.id }
        model.studio.projects.save(if (!paired) made.copy(overlays = listOf(over))
            else made.copy(clips = made.clips.map { it.copy(second = SecondView(film("aspetto-seconda", Samples.PINK), 0, PairLook(shape = PairShape.TALL))) }))
        main { model.videoEditor.listOpen = true; model.studio.open = made.id }
        val s = screen.wait("l'editor video") { model.videoEditor.session?.takeIf { it.project.id == made.id } }
        main { s.clear(); if (paired) s.selected = 0 else s.selectedOver = "sopra" }
        go(s, 1_700_000)
        return s
    }

    /** Porta l'indicatore ad [at] dalla striscia, come fa chi la usa: scrivendo solo la posizione l'anteprima resterebbe dov'era. */
    private fun go(s: EditorSession, at: Long) {
        screen.find(R.string.studio_timeline).performAction(AccessibilityAction.ACTION_SET_PROGRESS.id, Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, at.toFloat()) })
        screen.wait("l'indicatore") { true.takeIf { s.position == at } }
    }

    @After fun clean() {
        if (::model.isInitialized) {
            main { model.videoEditor.close(); model.videoEditor.listOpen = false }
            screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
            projects.forEach(model.studio.projects::delete)
        }
    }

    private fun shot(name: String) = File(out, "schermata-$name.png").outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun shapeAt(s: EditorSession, at: Long) = s.project.overlays.single { at >= it.at && at < it.until }.let { it.lookAt(it.fileAt(at - it.at)).shape }

    @Test fun ilCerchioValePerTuttoIlPezzo() = circle(film = true)

    /** Anche quando non c'è nessun video che va. */
    @Test fun ilCerchioFraDueFoto() = circle(film = false)

    /** Il rosa dell’anteprima, senza quello della striscia. */
    private fun pink() = screen.share(Samples.PINK, down = .45f)

    private fun circle(film: Boolean) {
        val s = open(film = film)
        // ci si va come dall'app, dall'inizio del montaggio all'inizio del pezzo
        go(s, 0)
        screen.press(R.string.studio_next_edit)
        screen.wait("l'inizio del pezzo") { true.takeIf { s.position == 800_000L } }
        runCatching { screen.wait("il riquadro", 60) { true.takeIf { pink() > 0 } } }.onFailure { shot("aspetto-manca-$film") }.getOrThrow()
        shot("aspetto-scelto-$film")
        screen.press(R.string.studio_two_views)
        screen.find(R.string.pair_circle)
        val before = screen.wait("il riquadro nel pannello") { pink().takeIf { it > 0 } }
        screen.press(R.string.pair_circle)
        screen.wait("il cerchio") { true.takeIf { s.project.overlays.single().look.shape == PairShape.CIRCLE } }
        for (at in listOf(810_000L, 1_700_000, 4_900_000)) assertEquals(PairShape.CIRCLE, shapeAt(s, at))
        // il cerchio copre meno del rettangolo: si vede anche sull'immagine
        val from = SystemClock.uptimeMillis()
        screen.wait("il cerchio sull'immagine") { true.takeIf { pink() in before * .2f..before * .8f } }
        Log.i("ZonesTest", "video $film: cerchio dopo ${SystemClock.uptimeMillis() - from} ms")
        shot("aspetto-tutto-$film")
    }

    /**
     * Dopo aver scelto il cerchio, guarda il contorno e l'immagine in [frame] finché non cambiano e un po' dopo: il contorno non deve cambiare prima, e il rosa
     * non deve mai sparire.
     */
    private fun together(frame: Rect, name: String) {
        var early = 0L
        var late = 0L
        var empty = 0L
        val start = SystemClock.uptimeMillis()
        var last = start
        var quiet = 0
        val seen = StringBuilder()
        while (quiet < 8 && last - start < 20_000) {
            val now = screen.picture()
            fun at(x: Float, y: Float) = now.getPixel((frame.left + x * frame.width()).toInt(), (frame.top + y * frame.height()).toInt())
            fun pink(x: Float) = at(x, .28f).let { Color.red(it) > 150 && Color.green(it) < 80 }
            val image = if (pink(.64f)) 'R' else if (pink(.78f)) 'C' else '-'
            val mark = if (at(.62f, .12f).let { Color.red(it) > 200 && Color.green(it) in 130..210 && Color.blue(it) < 130 }) 'R' else 'C'
            val time = SystemClock.uptimeMillis()
            if (image == '-') empty += time - last else if (image == 'R' && mark == 'C') early += time - last else if (image == 'C' && mark == 'R') late += time - last
            if (image != mark) File(out, "schermata-contorno-$name-$image$mark.png").outputStream().use { now.compress(Bitmap.CompressFormat.PNG, 100, it) }
            quiet = if (image == 'C' && mark == 'C') quiet + 1 else 0
            seen.append(' ').append(time - start).append(image).append(mark)
            last = time
        }
        Log.i("ZonesTest", "$name: contorno in anticipo di $early ms, in ritardo di $late, senza il pezzo per $empty:$seen")
        assertEquals("$seen", 8, quiet)
        // prima dell'immagine mai, a parte qualche fotogramma; dopo sì, se il lettore si sta ancora chiudendo e tiene occupata la schermata
        assertTrue("$early, $late e $empty ms:$seen", early < 250 && late < 1_500 && empty < 250)
    }

    @Test fun daQuiInPoiDivideEUnAnnullaRimette() {
        val s = open()
        val before = s.project
        screen.press(R.string.studio_two_views)
        screen.press(R.string.pair_onward)
        val frame = still(screen.text(R.string.webedit_video_preview))
        screen.press(R.string.pair_circle)
        screen.wait("i due pezzi") { true.takeIf { s.project.overlays.size == 2 } }
        assertEquals(listOf(PairShape.TALL, PairShape.CIRCLE), listOf(1_600_000L, 1_700_000).map { shapeAt(s, it) })
        together(frame, "da-qui")
        shot("aspetto-da-qui")
        screen.press(R.string.document_undo)
        screen.wait("com'era") { true.takeIf { s.project.overlays == before.overlays } }
    }

    /** Il contorno cambia con l'immagine anche in una ripresa a due camere, che non ha pezzi sopra. */
    @Test fun ancheConDueCamere() {
        val s = open(paired = true)
        val frame = still(screen.text(R.string.webedit_video_preview))
        screen.press(R.string.studio_two_views)
        screen.press(R.string.pair_circle)
        screen.wait("il cerchio") { true.takeIf { s.project.clips.single().second?.look?.shape == PairShape.CIRCLE } }
        together(frame, "due-camere")
        shot("due-camere-cerchio")
    }

    @Test fun unMontaggioDiPrimaLoDiceESiDivide() {
        val s = open(listOf(PairMove(899_999, PairLook(shape = PairShape.TALL)), PairMove(900_000, PairLook(shape = PairShape.CIRCLE))))
        assertEquals(listOf(PairShape.TALL, PairShape.CIRCLE), listOf(1_600_000L, 1_800_000).map { shapeAt(s, it) })
        screen.press(R.string.studio_two_views)
        screen.find(R.string.pair_changes)
        screen.press(R.string.pair_changes_split)
        screen.wait("i due pezzi") { true.takeIf { s.project.overlays.size == 2 } }
        assertTrue(s.project.overlays.all { it.moves.isEmpty() })
        assertEquals(listOf(PairShape.TALL, PairShape.CIRCLE), listOf(1_600_000L, 1_800_000).map { shapeAt(s, it) })
    }

    /** Dov'è [text], quando la schermata ha finito di sistemarsi: scegliendo e lasciando un pezzo i pulsanti cambiano e il resto si sposta. */
    private fun still(text: String): Rect {
        var last = Rect()
        return screen.wait("fermo: $text") {
            SystemClock.sleep(400)
            val now = Rect().also(screen.find(text)::getBoundsInScreen)
            now.takeIf { it == last }.also { last = now }
        }
    }

    /** La riga della B, all'indicatore: lì sotto c'è il pezzo sopra. */
    private fun above() = still(screen.text(R.string.studio_timeline)).centerX() to still(screen.text(R.string.over_track, "B")).centerY()

    /** Scorrendo col dito la striscia non si sposta mai niente; tenendo premuto, o su un pezzo già scelto, sì, ed è un passo solo. */
    @Test fun scorrereNonSpostaNienteTenerePremutoSi() {
        val s = open()
        main { s.clear() }
        val before = s.project
        val (x, y) = above()
        repeat(50) { n ->
            val way = if (n % 2 == 0) -1 else 1
            screen.shell("input swipe $x $y ${x + way * (60 + n * 4)} ${y + n % 7 - 3} ${60 + n * 5}")
        }
        SystemClock.sleep(800)
        assertEquals(before, s.project)
        // sopra e sotto si torna a dov'era il pezzo
        main { s.clear() }
        go(s, 1_700_000)
        fun moved(what: String, go: (Int, Int) -> Unit) {
            val (a, b) = above()
            Log.i("ZonesTest", "$what: la riga è a $a, $b")
            go(a, b)
            val now = screen.wait(what) { s.project.overlays.single().takeIf { it.at != before.overlays.single().at } }
            assertEquals(before.copy(overlays = listOf(now), changed = s.project.changed), s.project)
            shot("striscia-$what")
            screen.press(R.string.document_undo)
            screen.wait("rimesso") { true.takeIf { s.project.overlays == before.overlays } }
        }
        moved("tenendo-premuto") { a, b -> screen.shell("input draganddrop $a $b ${a + 150} $b 1200") }
        main { s.clear(); s.selectedOver = "sopra" }
        go(s, 1_700_000)
        moved("gia-scelto") { a, b -> screen.shell("input swipe $a $b ${a + 150} $b 900") }
        // lontano dalla striscia il gesto si lascia perdere
        main { s.clear(); s.selectedOver = "sopra" }
        go(s, 1_700_000)
        above().let { (a, b) -> screen.shell("input swipe $a $b ${a + 150} ${b - 900} 900") }
        SystemClock.sleep(600)
        assertEquals(before.overlays, s.project.overlays)
    }

    /** Sull'immagine: si trascina senza aprire niente, e vicino al centro ci si ferma proprio lì. */
    @Test fun ilRiquadroSiTrascinaESiFermaAlCentro() {
        val s = open()
        val seen = still(screen.text(R.string.webedit_video_preview))
        Log.i("ZonesTest", "l'immagine è a $seen")
        val before = s.project
        // un movimento per volta: con «swipe» su un telefono lento il dito si alza più avanti di dove si è visto
        fun finger(what: String, x: Float, y: Float) = screen.shell("input motionevent $what ${(seen.left + x * seen.width()).toInt()} ${(seen.top + y * seen.height()).toInt()}")
        finger("DOWN", .78f, .28f)
        for (i in 1..8) finger("MOVE", .78f - .273f * i / 8, .28f + .213f * i / 8)
        finger("UP", .507f, .493f)
        val look = screen.wait("spostato") { s.project.overlays.single().look.takeIf { it.x != before.overlays.single().look.x } }
        assertEquals(.5f to .5f, look.x to look.y)
        shot("immagine-al-centro")
        screen.press(R.string.document_undo)
        screen.wait("rimesso") { true.takeIf { s.project.overlays == before.overlays } }
    }
}
