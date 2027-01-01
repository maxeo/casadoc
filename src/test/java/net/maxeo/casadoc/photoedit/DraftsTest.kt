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

    /** L'impronta è del contenuto: con la stessa misura e la stessa data un altro file ne ha un'altra, e la bozza la ritrova com'era. */
    @Test fun theOriginalIsKnownByItsContent() {
        val f = temp.newFile("mare.jpg").apply { writeBytes(ByteArray(100) { 1 }); setLastModified(1_000_000) }
        val (stamp, mark) = Drafts.stamp(f) to Drafts.mark(f)
        val info = DraftInfo("Mare", origin.copy(clip = null), changed = true, mark = mark, added = listOf(Added(f, mark)), unknown = true)
        drafts.save("x", project, info)
        assertEquals(info, drafts.load("x")!!.second)
        f.writeBytes(ByteArray(100) { 2 })
        f.setLastModified(1_000_000)
        assertEquals(stamp, Drafts.stamp(f))
        assertTrue(mark != Drafts.mark(f))
        // di uno grande si guardano il principio e la fine
        val large = temp.newFile("grande.psb")
        java.io.RandomAccessFile(large, "rw").use { it.setLength(40L shl 20) }
        val was = Drafts.mark(large)
        for (at in listOf(0L, (40L shl 20) - 1)) {
            java.io.RandomAccessFile(large, "rw").use { it.seek(at); it.write(7) }
            assertTrue("$at", was != Drafts.mark(large))
            java.io.RandomAccessFile(large, "rw").use { it.seek(at); it.write(0) }
        }
        assertEquals(was, Drafts.mark(large))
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
