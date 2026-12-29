package net.maxeo.casadoc.photoedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** La bozza di una foto del montaggio si ricorda da dove viene, e se era già finita. */
class DraftsTest {
    @get:Rule val temp = TemporaryFolder()
    private val drafts by lazy { Drafts(temp.newFolder("photo-edit")) }
    private val project = PhotoProject(4, 4, listOf(Layer("a", "Luce", Adjust(Light(.2f)))))
    private val origin = PhotoPlace("/storage/emulated/0/DCIM/mare.jpg", "/storage/emulated/0", clip = ClipPlace("0a-1", "c2"))

    @Test fun thePieceIsRemembered() {
        for (place in listOf(origin, PhotoPlace(null, clip = origin.clip), PhotoPlace(null, item = "doc", clip = origin.clip), origin.copy(clip = null))) {
            drafts.save("x", project, DraftInfo("Mare", place, changed = true))
            assertEquals(DraftInfo("Mare", place, changed = true), drafts.load("x")!!.second)
        }
        // senza un posto suo le copie vanno in Documenti, che venga da un montaggio o no
        assertTrue(PhotoPlace(null, clip = origin.clip).nowhere && PhotoPlace(null).nowhere)
        assertTrue(!origin.nowhere && !PhotoPlace(null, item = "doc").nowhere)
    }

    /** Una bozza di prima non ha le voci nuove, e una normale non le scrive. */
    @Test fun anOrdinaryDraftIsAsBefore() {
        drafts.save("x", project, DraftInfo("Mare", PhotoPlace("/a.jpg")))
        val text = File(drafts.folder("x"), "project.json").readText()
        assertTrue(text, "\"clip\"" !in text && "\"ready\"" !in text)
    }

    @Test fun aFinishedOneWithoutItsFilesGoesBackToBefore() {
        val photo = temp.newFile("a.jpg")
        val layers = temp.newFile("a.ora")
        val info = DraftInfo("Mare", origin, changed = true, ready = ReadyPhoto(photo.path, layers.path))
        drafts.save("x", project, info)
        assertEquals(info, drafts.load("x")!!.second)
        layers.delete()
        assertNull(drafts.load("x")!!.second.ready)
        assertEquals(project, drafts.load("x")!!.first)
    }
}
