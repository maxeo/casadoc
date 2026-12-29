package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Formato del video, pezzi girati e specchiati. */
class VideoShapeTest {
    private val s = 1_000_000L
    private val file = File("a.mp4")
    private val plain = VideoProject("0a", "Mare", listOf(Clip("c", file, 0, 2 * s)))

    /** Una ripresa del telefono in piedi: coricata nel file, col giro dichiarato. */
    private val phone = SourceInfo(1920, 1080, 90, 8_000_000, false, true)
    private val wide = SourceInfo(1920, 1080, 0, 8_000_000, false, true)

    private fun size(p: VideoProject, info: SourceInfo = wide, light: Boolean = false, format: SaveFormat = SaveFormat.MP4) =
        checkNotNull(ExportPlan.of(p, { info }, light, format)).let { it.width to it.height }

    private fun posed(pose: Pose) = plain.posed("c") { pose }

    @Test fun eachShapeKeepsTheShortSide() {
        assertEquals(1920 to 1080, size(plain))
        assertEquals(1080 to 1920, size(plain.copy(shape = VideoShape.VERTICAL)))
        assertEquals(1080 to 1080, size(plain.copy(shape = VideoShape.SQUARE)))
        assertEquals(1080 to 1350, size(plain.copy(shape = VideoShape.PORTRAIT)))
        assertEquals(1920 to 1080, size(plain.copy(shape = VideoShape.HORIZONTAL)))
        assertEquals(1920 to 1080, size(plain.copy(shape = VideoShape.HORIZONTAL), phone))
        assertEquals(1080 to 1920, size(plain.copy(shape = VideoShape.VERTICAL), phone))
        // il leggero scende al solito lato corto, e la GIF al solito lato lungo
        val big = SourceInfo(3840, 2160, 0, 30_000_000, false, true)
        assertEquals(1080 to 1920, size(plain.copy(shape = VideoShape.VERTICAL), big, light = true))
        assertEquals(2160 to 3840, size(plain.copy(shape = VideoShape.VERTICAL), big))
        val (w, h) = size(plain.copy(shape = VideoShape.VERTICAL), format = SaveFormat.GIF)
        assertEquals(SaveFormat.GIF_SIDE, h)
        assertTrue(w < h)
        // oltre il 4K non si va: da un 4:3 grande l'orizzontale si restringe
        assertEquals(3840 to 2160, size(plain.copy(shape = VideoShape.HORIZONTAL), SourceInfo(4000, 3000, 0, 30_000_000, false, true)))
    }

    /** Il giro del telefono si conta una volta sola, e quello scelto si aggiunge. */
    @Test fun turningSwapsTheSides() {
        assertEquals(1080 to 1920, size(plain, phone))
        assertEquals(1920 to 1080, size(posed(Pose(90)), phone))
        assertEquals(1080 to 1920, size(posed(Pose(90))))
        assertEquals(1920 to 1080, size(posed(Pose(180))))
        assertEquals(1920 to 1080, size(posed(Pose(mirror = true))))
        assertEquals(9f / 16, Pose(270).aspect(16f / 9))
        assertEquals(16f / 9, Pose(180).aspect(16f / 9))
        assertNull(Pose(90).aspect(null))
    }

    @Test fun anyNewsNeedsEncodingAndIsDeclared() {
        assertTrue(ExportPlan.plainCut(plain))
        assertEquals(emptyList<String>(), ProjectNeeds.of(plain))
        val news = listOf(plain.copy(shape = VideoShape.SQUARE), plain.copy(fill = true), posed(Pose(90)), posed(Pose(mirror = true)),
            plain.copy(overlays = listOf(Overlay("o", file, 0, 0, s, pose = Pose(180)))))
        for (p in news) {
            assertFalse(p.toString(), ExportPlan.plainCut(p))
            assertNull(p.asRecorded)
            assertEquals(listOf("montaggio-2"), ProjectNeeds.of(p))
        }
        // nemmeno in MKV si copia la ripresa girata
        assertFalse(checkNotNull(ExportPlan.of(posed(Pose(90)), { wide }, false, SaveFormat.MKV)).plainCut)
    }

    @Test fun writtenOnlyWhenUsedAndReadBack() {
        val o = Json.write(VideoProjects.write(plain))
        for (name in listOf("shape", "fill", "turn", "mirror")) assertFalse(name, "\"$name\"" in o)
        val full = plain.copy(shape = VideoShape.PORTRAIT, fill = true, clips = listOf(Clip("c", file, 0, s, pose = Pose(270, true))),
            overlays = listOf(Overlay("o", file, 0, 0, s, pose = Pose(90))))
        assertEquals(full, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(full)))))
        val document = VideoDocument.write(full, mapOf(file to "file-0"), emptyList())
        assertEquals(JsonText("portrait"), document["shape"])
        val back = VideoDocument.read(Json.write(document).toByteArray(), full.id, full.name, File("x"), emptyList())
        assertEquals(VideoShape.PORTRAIT, back?.shape)
        assertEquals(Pose(270, true), back?.clips?.single()?.pose)
        assertEquals(Pose(90), back?.overlays?.single()?.pose)
        // un giro che non è di quarti non si fa
        val odd = (Json.parse(Json.write(VideoProjects.write(plain))) as JsonObject).with("shape", JsonText("tondo")).with("fill", JsonNumber(1L))
        assertEquals(plain, VideoProjects.read(odd))
        assertEquals(Pose(), Pose.of(45, false))
        assertEquals(Pose(270), Pose.of(-90, false))
    }

    /** I due pulsanti lavorano su quello che si vede: prima il giro, poi lo specchio. */
    @Test fun buttonsActOnWhatIsSeen() {
        // il punto in alto a sinistra del file, e dove va a finire
        fun corner(pose: Pose) = listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f).first { (x, y) -> pose.source(x, y) == 0f to 0f }
        assertEquals(0f to 0f, corner(Pose()))
        assertEquals(1f to 0f, corner(Pose().turned()))
        assertEquals(1f to 0f, corner(Pose().mirrored()))
        assertEquals(0f to 0f, corner(Pose().turned().mirrored()))
        for (pose in listOf(0, 90, 180, 270).flatMap { listOf(Pose(it), Pose(it, true)) }) {
            val (x, y) = corner(pose)
            // girando a destra il punto (x, y) va in (1 - y, x); specchiando in (1 - x, y)
            assertEquals("$pose", 1 - y to x, corner(pose.turned()))
            assertEquals("$pose", 1 - x to y, corner(pose.mirrored()))
        }
    }

    /** Il pezzo che passa fra A e le altre tracce, o si divide, resta messo com'era. */
    @Test fun thePoseFollowsThePiece() {
        val p = VideoProject("0a", "Mare", listOf(Clip("c", file, 0, 4 * s, pose = Pose(90, true)), Clip("d", file, 0, 4 * s)))
        assertEquals(listOf(Pose(90, true), Pose(90, true), Pose()), checkNotNull(Edits.split(p, s) { "n" }).clips.map { it.pose })
        val up = checkNotNull(OverlayEdits.toSecond(p, 0))
        assertEquals(Pose(90, true), up.overlays.single().pose)
        assertEquals(Pose(90, true), OverlayEdits.toFirst(up, "c").clips.first { it.id == "c" }.pose)
        assertEquals(Pose(90, true), up.flattened().first { it.overs.isNotEmpty() }.clip.second?.pose)
        val pair = plain.copy(clips = listOf(Clip("c", file, 0, 2 * s, second = SecondView(File("b.mp4"), 0), pose = Pose(180))))
        assertEquals(listOf(Pose(180), Pose(180)), Edits.separate(pair, 0) { "n" }.clips.map { it.pose })
    }
}
