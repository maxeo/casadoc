package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Le foto del montaggio cambiate nell'editor avanzato. */
class PhotoEditsTest {
    private val s = 1_000_000L
    private val photo = File("mare.jpg")
    private val film = File("a.mp4")
    private val result = File("fatta.jpg")
    private val layers = File("fatta.ora")
    private val made = MadePhoto(photo, layers)

    /** La stessa foto due volte sulla striscia A e una sopra. */
    private val project = VideoProject("p", "x", listOf(Clip("a", film, 0, 4 * s), Clip("b", photo, 0, 3 * s, still = true), Clip("c", photo, 0, 3 * s, still = true)),
        overlays = listOf(Overlay("o", photo, s, 0, 2 * s, still = true)))

    private fun again(p: VideoProject) = VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p))))

    @Test fun onlyTheChosenPieceChanges() {
        val p = PhotoEdits.edited(project, "c", result, layers)!!
        assertEquals(listOf(film, photo, result), p.clips.map { it.file })
        assertEquals(listOf(null, null, made), p.clips.map { it.made })
        assertEquals(project.overlays, p.overlays)
        assertEquals(project, PhotoEdits.original(p, "c"))
        val over = PhotoEdits.edited(project, "o", result, layers)!!
        assertEquals(project.clips, over.clips)
        assertEquals(project, PhotoEdits.original(over, "o"))
        assertEquals(p, again(p))
        assertEquals(over, again(over))
    }

    /** Cambiata due volte, la foto di partenza resta la prima. */
    @Test fun theFirstPhotoIsNeverLost() {
        val once = PhotoEdits.edited(project, "b", result, layers)!!
        val twice = PhotoEdits.edited(once, "b", File("due.png"), File("due.ora"))!!
        assertEquals(MadePhoto(photo, File("due.ora")), twice.clips[1].made)
        assertEquals(project, PhotoEdits.original(twice, "b"))
        assertNull(PhotoEdits.original(project, "b"))
    }

    @Test fun aVideoOrAMissingPieceIsNotAPhoto() {
        assertNull(PhotoEdits.find(project, "a"))
        assertNull(PhotoEdits.edited(project, "a", result, layers))
        assertNull(PhotoEdits.edited(project, "sparito", result, layers))
        assertNull(PhotoEdits.find(project, null))
    }

    /** Quello che serve a cambiarla ancora è del progetto, ma nel video non c'è. */
    @Test fun itsFilesBelongToTheProject() {
        val p = PhotoEdits.edited(PhotoEdits.edited(project, "c", result, layers)!!, "o", File("sopra.png"), File("sopra.ora"))!!
        assertEquals(setOf(film, photo, result, layers, File("sopra.png"), File("sopra.ora")), p.files.toSet())
        assertEquals(setOf(film, photo, result, File("sopra.png")), p.media.toSet())
        val moved = p.withFiles { File("nuovo", it.name) }
        assertEquals(p.files.map { File("nuovo", it.name) }, moved.files)
        assertEquals(p, moved.withFiles { File(it.name) })
        assertEquals(project.media, project.files)
    }

    @Test fun itFollowsThePieceAndNotTheFile() {
        val p = PhotoEdits.edited(project, "c", result, layers)!!
        val both = Edits.split(p, 8 * s, VideoProjects::newId)!!
        assertEquals(2, both.clips.count { it.made == made })
        // da una traccia all'altra e ritorno
        val over = OverlayEdits.toSecond(p.copy(overlays = emptyList()), 2)!!
        assertEquals(made, over.overlays.single().made)
        assertEquals(made, OverlayEdits.toFirst(over, "c").clips.single { it.id == "c" }.made)
        // un altro file al suo posto non è più quella foto cambiata
        assertNull(Edits.relink(p, result, File("altra.jpg")).clips[2].made)
        assertEquals(made, Edits.relink(p, photo, File("altra.jpg")).clips[2].made)
    }

    @Test fun aProjectSaysSoOnlyWhileItUsesIt() {
        val p = PhotoEdits.edited(project, "c", result, layers)!!
        assertEquals(listOf("montaggio-2"), ProjectNeeds.of(p))
        assertEquals(listOf("montaggio-2"), ProjectNeeds.of(PhotoEdits.edited(project, "o", result, layers)!!))
        assertEquals(emptyList<String>(), ProjectNeeds.of(project))
        val text = Json.write(VideoProjects.write(project))
        assertFalse("made" in text)
        assertEquals(text, Json.write(VideoProjects.write(PhotoEdits.original(p, "c")!!)))
    }

    /** Un `made` che non si capisce, o su un video, non fa perdere il montaggio. */
    @Test fun aBrokenOneIsLeftOut() {
        val text = Json.write(VideoProjects.write(PhotoEdits.edited(project, "c", result, layers)!!))
        assertNotNull(VideoProjects.read(Json.parse(text)).clips[2].made)
        val broken = VideoProjects.read(Json.parse(text.replace("\"layers\"", "\"altro\"")))
        assertNull(broken.clips[2].made)
        assertEquals(result, broken.clips[2].file)
    }

    @Test fun whatCannotBeRedoneLeavesTheResult() {
        val p = PhotoEdits.edited(PhotoEdits.edited(project, "c", result, layers)!!, "o", result, File("sopra.ora"))!!
        assertTrue(p === PhotoEdits.whole(p) { true })
        val w = PhotoEdits.whole(p) { it != layers }
        assertNull(w.clips[2].made)
        assertEquals(result, w.clips[2].file)
        assertNotNull(w.overlays[0].made)
        assertTrue(PhotoEdits.whole(p) { it != photo }.let { x -> x.clips.none { it.made != null } && x.overlays.none { it.made != null } })
    }

    @Test fun theResultIsNeverOver4K() {
        assertNull(PhotoEdits.side(3840, 2160))
        assertNull(PhotoEdits.side(2160, 3840))
        assertNull(PhotoEdits.side(800, 600))
        for ((w, h) in listOf(8000 to 6000, 6000 to 8000, 4000 to 4000, 12000 to 500, 3841 to 2160, 9248 to 6936)) {
            val side = PhotoEdits.side(w, h)!!
            val short = side.toLong() * minOf(w, h) / maxOf(w, h)
            assertTrue("$w×$h: $side×$short", side <= 3840 && short <= 2160 && (side >= 3838 || short >= 2158))
        }
    }
}
