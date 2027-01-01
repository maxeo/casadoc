package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.studio.MontageCover
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.FramingTrack
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Le riprese separate e l'immagine intera dello stesso istante, per tutte le forme: restano in `files/pieces-out`, e sul computer la pagina compone le prime e le confronta con la
 * seconda (`web/pages/pieces.mjs`). Le riprese sono quelle di un aspetto di partenza, come durante un gesto.
 */
@RunWith(AndroidJUnit4::class)
class PiecesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "pieces-out").apply { mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L
    private val inset = PairLook(x = .6f, y = .45f, size = .5f)

    /** Colori che sfumano, righe nette e un disco: uno spostamento di un punto si vede. */
    private fun photo(name: String, w: Int, h: Int, a: Int, b: Int) = File(out, "$name.png").also { f ->
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP) })
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 6f }
        for (i in 1 until 8) canvas.drawLine(w * i / 8f, 0f, w * i / 8f, h.toFloat(), line)
        for (i in 1 until 8) canvas.drawLine(0f, h * i / 8f, w.toFloat(), h * i / 8f, line)
        canvas.drawCircle(w * .5f, h * .5f, minOf(w, h) * .12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PINK })
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val wide by lazy { photo("larga", 1280, 720, Color.rgb(20, 60, 160), Color.rgb(240, 200, 40)) }
    private val high by lazy { photo("alta", 720, 1280, Color.rgb(20, 140, 60), Color.rgb(200, 220, 250)) }
    private val square by lazy { photo("quadrata", 900, 900, Color.rgb(120, 20, 120), Color.rgb(120, 240, 240)) }
    private val cases = ArrayList<JsonObject>()
    private val packs = HashMap<VideoProject, String>()

    private fun clip(file: File, second: SecondView? = null, effects: List<Effect> = emptyList(), framing: FramingTrack? = null, zones: List<HiddenZone> = emptyList()) =
        Clip("a", file, 0, 4 * s, still = true, second = second, effects = effects, framing = framing, zones = zones)

    /** L'immagine di [now] e le riprese di [from], che ne è la partenza. */
    private fun case(name: String, from: VideoProject, now: VideoProject) {
        val pack = packs.getOrPut(from) {
            "pezzi-${packs.size}.bin".also { File(out, it).writeBytes(PieceWriter.write(MontageCover.pieces(sources, from, s, SIDE), 1, s)) }
        }
        File(out, "${cases.size}.png").outputStream().use { MontageCover.picture(sources, now, s, SIDE).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val looks = now.overlays.associate { it.id to VideoProjects.look(it.look) } + now.clips.mapNotNull { c -> c.second?.let { c.id to VideoProjects.look(it.look) } }
        cases += JsonObject("name" to JsonText(name), "pieces" to JsonText(pack), "picture" to JsonText("${cases.size}.png"), "looks" to JsonObject(looks),
            "titles" to JsonObject(now.titles.associate { it.id to JsonObject("x" to JsonNumber(it.x.toString()), "y" to JsonNumber(it.y.toString())) }))
    }

    private fun over(look: PairLook, file: File = high, id: String = "o", track: Int = 1, effects: List<Effect> = emptyList()) = Overlay(id, file, 0, 0, 4 * s, still = true, look = look, track = track, effects = effects)

    private val looks = listOf(
        "rettangolo" to inset.copy(x = .4f), "rettangolo fuori dal bordo" to inset.copy(x = .9f, y = .1f), "angoli" to inset.copy(corner = .4f, x = .35f), "senza bordo" to inset.copy(border = PairBorder.NONE, size = .7f),
        "bordo colorato" to inset.copy(border = PairBorder.ACCENT, corner = 1f), "quadrato" to inset.copy(shape = PairShape.SQUARE), "cerchio" to inset.copy(shape = PairShape.CIRCLE, size = .4f),
        "cerchio grande" to inset.copy(shape = PairShape.CIRCLE, size = 1.3f), "opaco a metà" to inset.copy(opacity = .5f, x = .3f), "opacità con angoli" to inset.copy(opacity = .7f, corner = .5f),
        "sfumato" to inset.copy(feather = .5f), "sfumato tutto" to inset.copy(feather = 1f, shape = PairShape.CIRCLE), "sfumato e opaco" to inset.copy(feather = .2f, opacity = .6f, corner = .3f),
        "ingrandito" to inset.copy(other = Framing(.3f, .7f, 2f)), "inquadrato senza ingrandire" to inset.copy(other = Framing(.5f, .2f, 1f)), "sotto ingrandita" to inset.copy(first = Framing(.3f, .3f, 1.7f)),
    )
    private val swapped = listOf("scambiate" to inset.copy(swapped = true, x = .3f), "scambiate, cerchio" to inset.copy(swapped = true, shape = PairShape.CIRCLE, other = Framing(.4f, .6f, 1.5f)), "scambiate, sfumato" to inset.copy(swapped = true, feather = .4f))
    private val half = PairLook(layout = PairLayout.HALVES)
    private val halves = listOf("metà" to half, "metà spostata" to half.copy(split = .3f), "metà oblique" to half.copy(tilt = 30f, split = .6f), "metà a rovescio" to half.copy(tilt = 200f), "metà sfumate" to half.copy(feather = .5f),
        "metà oblique sfumate" to half.copy(feather = .3f, tilt = 60f), "metà ingrandite" to half.copy(first = Framing(.3f, .5f, 2f), other = Framing(.5f, .7f, 1.5f)))
    private val halvesSwapped = listOf("metà scambiate" to half.copy(swapped = true, tilt = 20f), "metà scambiate sfumate" to half.copy(swapped = true, feather = .6f))

    @Test fun tutteLeForme() {
        for ((kind, base) in listOf("sopra" to VideoProject("p", "", listOf(clip(wide)), overlays = listOf(over(inset))), "due camere" to VideoProject("p", "", listOf(clip(wide, SecondView(high, 0, inset)))))) {
            fun with(look: PairLook) = base.copy(overlays = base.overlays.map { it.copy(look = look) }, clips = base.clips.map { c -> c.copy(second = c.second?.copy(look = look)) })
            for (group in listOf(looks, swapped, halves, halvesSwapped)) {
                val from = with(group[0].second.copy(x = .5f, y = .5f))
                for ((name, look) in group) case("$kind: $name", from, with(look))
            }
            for (layout in listOf(PairLayout.FIRST, PairLayout.SECOND)) with(inset.copy(layout = layout)).let { case("$kind: $layout", it, it) }
        }
        // una ripresa alta sotto, e una quadrata sopra
        val tall = VideoProject("p", "", listOf(clip(high)), overlays = listOf(over(inset, square)))
        for ((name, look) in listOf(looks[0], looks[6], looks[13], halves[2])) tall.copy(overlays = listOf(over(look, square))).let { case("forme diverse: $name", if (look.layout == PairLayout.HALVES) it else tall, it) }
        // tre tracce, quella in cima inquadra tutto quello che ha sotto
        val three = VideoProject("p", "", listOf(clip(wide)), overlays = listOf(over(inset.copy(x = .3f, y = .3f)), over(inset.copy(shape = PairShape.CIRCLE), square, "c", 2)))
        case("tre tracce", three, three.copy(overlays = listOf(over(inset.copy(x = .2f, y = .6f, feather = .2f)), over(inset.copy(shape = PairShape.CIRCLE, first = Framing(.4f, .4f, 1.5f)), square, "c", 2))))
        val both = VideoProject("p", "", listOf(clip(wide, SecondView(high, 0, inset.copy(x = .2f)))), overlays = listOf(over(inset, square, "c", 2)))
        case("due camere e una traccia", both, both.copy(overlays = listOf(over(inset.copy(x = .8f, opacity = .6f), square, "c", 2))))
        // riempire, inquadrare, le dissolvenze dei capi e i testi
        val filled = VideoProject("p", "", listOf(clip(high)), overlays = listOf(over(inset)), fill = true, fadeIn = 2 * s)
        case("riempito e in dissolvenza", filled, filled.copy(overlays = listOf(over(inset.copy(x = .3f)))))
        val framed = VideoProject("p", "", listOf(clip(wide, framing = FramingTrack(Framing(.3f, .6f, 2f), emptyList()))), listOf(Title("t", "Il faro\ndi sera", 0, 4 * s, .5f, .8f)), overlays = listOf(over(inset)))
        case("inquadrato, con un testo", framed, framed.copy(overlays = listOf(over(inset.copy(y = .3f))), titles = framed.titles.map { it.copy(x = .3f, y = .25f) }))
        // gli effetti
        for ((name, effects) in listOf("colori" to listOf(Effect(EffectKind.SEPIA, 0, 4 * s)), "grana" to listOf(Effect(EffectKind.VIGNETTE, 0, 4 * s)))) {
            val a = VideoProject("p", "", listOf(clip(wide, SecondView(high, 0, inset), effects)))
            case("due camere, $name", a, a.copy(clips = listOf(clip(wide, SecondView(high, 0, inset.copy(x = .35f, border = PairBorder.ACCENT)), effects))))
            val b = VideoProject("p", "", listOf(clip(wide, effects = effects)), overlays = listOf(over(inset, effects = effects.takeIf { name == "grana" }.orEmpty())))
            case("sopra, $name", b, b.copy(overlays = b.overlays.map { it.copy(look = inset.copy(x = .35f)) }))
        }
        File(out, "casi.json").writeText(Json.write(JsonArray(cases)))
        Log.i("ZonesTest", "${cases.size} confronti, ${packs.size} pacchi")
    }

    /** Una zona nascosta è coperta in ogni ripresa che parte, anche in quella che il riquadro taglierebbe fuori. */
    @Test fun leZoneNascosteNonPartono() {
        val zone = listOf(HiddenZone("z", 0, 4 * s, ZoneKind.COVER, ZoneShape.RECTANGLE, listOf(PairPoint(.2f, .2f)), listOf(ZoneKey(0, .5f, .5f))))
        val small = inset.copy(other = Framing(.9f, .9f, 3f))
        for (p in listOf(VideoProject("p", "", listOf(clip(wide, SecondView(high, 0, small, zones = zone), zones = zone))), VideoProject("p", "", listOf(clip(wide, zones = zone)), overlays = listOf(over(small).copy(zones = zone))))) {
            val made = MontageCover.pieces(sources, p, s, SIDE)
            val shots = made.layers.flatMap { listOfNotNull(it.first, it.other) }
            assertTrue(shots.size == 2)
            for (b in shots) assertTrue((0 until b.height step 2).none { y -> (0 until b.width step 2).any { x -> b.getPixel(x, y).let { c -> Color.red(c) > 180 && Color.green(c) < 90 && Color.blue(c) in 80..180 } } })
        }
    }

    private companion object {
        const val SIDE = 960
        val PINK = Color.rgb(233, 30, 120)
    }
}
