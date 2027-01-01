package net.maxeo.casadoc.webedit

import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.video.Clip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.concurrent.thread

/** Dagli editor del browser esce solo quello che il browser può raggiungere: non un file entrato in Cassaforte, tolto o nascosto, né quello che una zona copre. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class BrowserReachTest : BrowserTest() {
    private fun quote(s: String) = Json.compact(JsonText(s))
    private fun montage(vararg clips: Clip) = app.montageDesk.projects.create("prova file", clips.toList()).id
    private fun Page.montage(project: String) = post("open", """{"project":"$project"}""")
    private fun last(b: ByteArray) = Json.parse(String(b).trim().lines().last()) as JsonObject

    // ---------------------------------------------------------------- i nomi

    /** Un nome che dal browser poi non si vedrebbe si rifiuta prima di scrivere. */
    @Test fun aNameThatHidesIsRefused() {
        val f = photo("prova nome.jpg", 300, 200)
        val p = page()
        val id = p.open(f.name)["id"].text!!
        val names = folder.list()!!.toSet()
        for (name in listOf("\u200B.prova", ".prova", "\u2060", "prova.casadocbackup")) {
            val r = last(p.send("/api/edit/save", """{"id":"$id","format":"PNG","name":${quote(name)}}""").second)
            assertNotNull("${name.map { it.code }}: ${Json.compact(r)}", r["error"])
        }
        assertEquals(names, folder.list()!!.toSet())
        p.post("close", """{"id":"$id","discard":true}""")
        // un montaggio dà il suo nome al file
        val m = p.montage(montage(Clip("a", f, 0, 1_000_000, still = true)))["id"].text!!
        p.act(m, """{"do":"rename","name":"\u200B.prova"}""")
        assertNotNull(last(p.send("/api/edit/save", """{"id":"$m","format":"MP4"}""").second)["error"])
        p.post("close", """{"id":"$m"}""")
    }
}
