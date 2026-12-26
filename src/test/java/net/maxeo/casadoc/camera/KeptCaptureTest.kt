package net.maxeo.casadoc.camera

import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairMove
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeptCaptureTest {
    @get:Rule val temp = TemporaryFolder()
    private val folder get() = temp.root

    private fun film(name: String) = File(folder, name).apply { writeText("film") }

    private fun kept(name: String, moves: Int = 0): KeptCapture {
        val second = SecondView(film("$name-second.mp4"), 0, PairLook(), List(moves) { PairMove(it * 100_000L, PairLook(tilt = it.toFloat())) })
        val project = VideoProject(VideoProjects.newId(), name, listOf(Clip("c", film("$name.mp4"), 0, 60_000_000, second = second)))
        return KeptCapture(CameraRequest(CameraOwner.NEW_VIDEO, File("/shots/$name.mp4"), step = CameraStep.REVIEW), "$name.mp4", listOf(""), project)
    }

    private fun KeptCapture.write() = write(KeptCapture.file(project.files.first()))

    @Test fun tornaUgualeAncheConTantiMovimenti() {
        val made = kept("mare", moves = 2000).also { it.write() }
        val found = KeptCapture.find(folder)!!
        assertEquals(made.request, found.request)
        assertEquals(made.name, found.name)
        assertEquals(made.place, found.place)
        assertEquals(made.project, found.project)
    }

    @Test fun senzaFilmatiNonTorna() {
        val made = kept("mare").also { it.write() }
        made.project.files.last().delete()
        assertNull(KeptCapture.find(folder))
        assertEquals(listOf("mare.mp4"), folder.list()!!.toList())
    }

    @Test fun rottaOAssente() {
        assertNull(KeptCapture.find(File(folder, "manca")))
        File(folder, "a.json").writeText("{")
        assertNull(KeptCapture.find(folder))
    }

    @Test fun nonSiConfondeCoiFilmati() {
        kept("mare").write()
        assertEquals(setOf("mare.mp4", "mare-second.mp4"), recordingFiles(File(folder, "mare.mp4")).map { it.name }.toSet())
    }
}
