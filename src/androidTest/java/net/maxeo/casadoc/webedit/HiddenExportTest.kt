package net.maxeo.casadoc.webedit

import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Una zona nascosta che non si riesce a disegnare ferma l'esportazione anche dal browser: la risposta è un errore, e sul telefono non resta nessun file. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class HiddenExportTest : BrowserTest() {
    private fun films() = File(Environment.getExternalStorageDirectory(), "Movies/CasaDoc").walk().filter { it.isFile }.toSet()

    @Test fun aZoneThatCannotBeDrawnStopsTheExport() {
        val f = photo("prova volto.jpg", 1280, 720)
        val good = HiddenZone("z", 0, 2_000_000, ZoneKind.COVER, ZoneShape.RECTANGLE, listOf(PairPoint(.6f, .6f)), listOf(ZoneKey(0, .5f, .5f)))
        val p = page()
        fun save(zone: HiddenZone, format: String): JsonObject {
            val project = app.montageDesk.projects.create("prova volto", listOf(Clip("a", f, 0, 2_000_000, still = true, zones = listOf(good))))
            val id = p.post("open", """{"project":"${project.id}"}""")["id"].text!!
            // una zona così non si riesce nemmeno ad aprirla: la si guasta a montaggio aperto
            main { (app.browserEditing.seat(id) as VideoSeat).work.run { step(project.copy(clips = project.clips.map { it.copy(zones = listOf(zone)) })) } }
            val (_, lines) = p.send("/api/edit/save", """{"id":"$id","format":"$format"}""")
            p.post("close", """{"id":"$id"}""")
            return Json.parse(String(lines).trim().lines().last()) as JsonObject
        }
        for (format in listOf("MP4", "GIF")) {
            val before = films()
            // se non uscisse mai niente, l'errore di dopo non direbbe niente
            assertNull(format, save(good, format)["error"])
            val whole = films()
            assertEquals(format, 1, (whole - before).size)
            for (broken in listOf(good.copy(shape = ZoneShape.FREE, points = emptyList()), good.copy(keys = emptyList()))) {
                val said = save(broken, format)
                assertNotNull("$format: ${Json.compact(said)}", said["error"])
                assertEquals(format, whole, films())
            }
            (whole - before).forEach(File::delete)
        }
    }
}
