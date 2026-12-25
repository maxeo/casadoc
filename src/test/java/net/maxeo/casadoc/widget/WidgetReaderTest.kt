package net.maxeo.casadoc.widget

import net.maxeo.casadoc.R
import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.format.Markdown
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.lock.LockScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.OffsetDateTime

class WidgetReaderTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = OffsetDateTime.parse("2026-12-21T10:00:00+01:00")
    private val library by lazy { Library(temp.newFolder("library"), { time.also { time = time.plusSeconds(1) } }) }
    private var granted = true
    private var lock = WidgetLock()
    private val reader by lazy { WidgetReader(library, { granted }) { lock } }

    private fun rows(c: WidgetContent) = c as WidgetContent.Rows
    private fun why(c: WidgetContent) = (c as WidgetContent.Problem).why
    private fun note(text: String) = library.create("Spesa").also { library.saveText(it, text) }

    @Test fun nothingIsShownUntilChosen() {
        note("- [ ] Pane")
        for (c in listOf(reader.recent(null), reader.note(null), reader.todo(null), reader.folder(null))) assertEquals(WidgetProblem.CHOOSE, why(c))
    }

    @Test fun showsNothingLocked() {
        val open = note("- [ ] Pane")
        val secret = library.createFolder("Salute", null)
        val under = library.createFolder("Esami", secret)
        val hidden = note("- [ ] Visita").also { library.moveTo(under, listOf(it), emptyList()) }
        val phone = temp.newFolder("phone")
        lock = WidgetLock(LockScope.FOLDERS, setOf(secret))
        assertEquals(listOf(WidgetTarget.OfLibrary(open).key), rows(reader.recent(WidgetChoice.Documents(null))).rows.map { it.key })
        assertEquals(listOf(WidgetTarget.OfLibrary(open).key), rows(reader.folder(WidgetChoice.Documents(null))).rows.map { it.key })
        for (f in listOf(secret, under)) {
            assertEquals(WidgetProblem.PROTECTED, why(reader.recent(WidgetChoice.Documents(f))))
            assertEquals(WidgetProblem.PROTECTED, why(reader.folder(WidgetChoice.Documents(f))))
        }
        assertEquals(WidgetProblem.PROTECTED, why(reader.note(WidgetChoice.One(hidden))))
        assertEquals(WidgetProblem.PROTECTED, why(reader.todo(WidgetChoice.One(hidden))))
        assertEquals(1, rows(reader.todo(WidgetChoice.One(open))).rows.size)
        assertEquals(WidgetProblem.GONE_DOCUMENT, why(reader.note(WidgetChoice.One("sparito"))))
        assertTrue(reader.protects(hidden))
        assertFalse(reader.protects(open))
        rows(reader.folder(WidgetChoice.Phone(phone)))
        lock = WidgetLock(LockScope.DOCUMENTS)
        assertEquals(WidgetProblem.PROTECTED, why(reader.recent(WidgetChoice.Documents(null))))
        assertEquals(WidgetProblem.PROTECTED, why(reader.todo(WidgetChoice.One(open))))
        assertEquals(emptyList<String>(), reader.visible().map { it.id })
        rows(reader.folder(WidgetChoice.Phone(phone)))
        lock = WidgetLock(LockScope.APP)
        assertEquals(WidgetProblem.PROTECTED, why(reader.folder(WidgetChoice.Phone(phone))))
    }

    @Test fun choicesAndTargetsSurviveWriting() {
        for (c in listOf(WidgetChoice.One("a-b"), WidgetChoice.Documents(null), WidgetChoice.Documents("x"), WidgetChoice.Phone(File("/storage/emulated/0/Una: strana")))) assertEquals(c, WidgetChoice.decode(c.encoded()))
        for (t in listOf(WidgetTarget.OfLibrary("a"), WidgetTarget.LibraryPlace(null), WidgetTarget.LibraryPlace("f"), WidgetTarget.OnPhone(File("/a/b:c")))) assertEquals(t, WidgetTarget.of(t.key))
        assertNull(WidgetChoice.decode(null))
        assertNull(WidgetChoice.decode("altro:x"))
        assertNull(WidgetTarget.of("x:1"))
    }

    @Test fun ticksOnlyTheRightBox() {
        val id = note("# Spesa\r\n- [ ] **Pane** fresco\r\n- [x] Latte\r\n\r\n> - [ ] Mele")
        val before = rows(reader.todo(WidgetChoice.One(id)))
        assertEquals(listOf("Pane fresco" to false, "Latte" to true, "Mele" to false), before.rows.map { it.text to it.done })
        assertEquals("2 da fare", before.count)
        assertTrue(before.ticks)
        assertTrue(reader.tick(id, before.rows[0].key, true))
        // due tocchi di fila non si annullano
        assertTrue(reader.tick(id, before.rows[0].key, true))
        assertEquals("# Spesa\r\n- [x] **Pane** fresco\r\n- [x] Latte\r\n\r\n> - [ ] Mele", library.open(id).text)
    }

    @Test fun aChangedDocumentIsNotTouched() {
        val id = note("- [ ] Pane\n- [ ] Latte")
        val old = rows(reader.todo(WidgetChoice.One(id))).rows
        library.saveText(id, "- [ ] Uova\n- [ ] Pane\n- [ ] Latte")
        assertFalse(reader.tick(id, old[0].key, true))
        assertFalse(reader.tick(id, "c9:Pane", true))
        assertFalse(reader.tick(id, "x", true))
        assertEquals("- [ ] Uova\n- [ ] Pane\n- [ ] Latte", library.open(id).text)
    }

    @Test fun visitTasksAreTicked() {
        val id = (library.import(Samples.full().inputStream()) as ImportResult.Added).id
        if (library.open(id).visit?.todos.isNullOrEmpty()) return
        val row = rows(reader.todo(WidgetChoice.One(id))).rows.first()
        assertTrue(reader.tick(id, row.key, !row.done!!))
        assertEquals(!row.done!!, rows(reader.todo(WidgetChoice.One(id))).rows.first().done)
        assertFalse(reader.tick(id, "vmanca", true))
    }

    @Test fun goneDocumentsAndFolders() {
        val id = note("- [ ] Pane")
        library.trash(id)
        assertEquals(WidgetProblem.GONE_DOCUMENT, why(reader.todo(WidgetChoice.One(id))))
        assertEquals(WidgetProblem.GONE_DOCUMENT, why(reader.note(WidgetChoice.One(id))))
        val folder = library.createFolder("Casa", null)
        library.deleteFolder(folder)
        assertEquals(WidgetProblem.GONE_FOLDER, why(reader.recent(WidgetChoice.Documents(folder))))
        assertEquals(WidgetProblem.GONE_FOLDER, why(reader.folder(WidgetChoice.Documents(folder))))
        assertEquals(WidgetProblem.GONE_FOLDER, why(reader.folder(WidgetChoice.Phone(File(temp.root, "manca")))))
    }

    @Test fun recentsFollowTheFolderAndTheLimit() {
        val home = library.createFolder("Casa", null)
        val inside = library.createFolder("Lavori", home)
        val deep = library.create("Tetto", inside)
        repeat(WidgetReader.MAX) { library.create("Altro $it") }
        assertEquals(listOf("Tetto"), rows(reader.recent(WidgetChoice.Documents(home))).rows.map { it.text })
        val all = rows(reader.recent(WidgetChoice.Documents(null)))
        assertTrue(all.more && all.rows.size == WidgetReader.MAX && all.rows[0].text == "Altro ${WidgetReader.MAX - 1}")
        assertEquals(listOf("Lavori"), rows(reader.folder(WidgetChoice.Documents(home))).rows.map { it.text })
        assertTrue(reader.allows(WidgetChoice.Documents(home), "d:$deep"))
    }

    @Test fun phoneFolder() {
        val folder = temp.newFolder("Download")
        File(folder, "vecchio.pdf").apply { writeText("a") }.setLastModified(1_000_000_000_000)
        File(folder, "nuovo.jpg").writeText("b")
        File(folder, ".nascosto").writeText("c")
        File(folder, "Dentro").mkdir()
        val content = rows(reader.folder(WidgetChoice.Phone(folder)))
        assertEquals(listOf("Dentro", "nuovo.jpg", "vecchio.pdf"), content.rows.map { it.text })
        granted = false
        assertEquals(WidgetProblem.ACCESS, why(reader.folder(WidgetChoice.Phone(folder))))
    }

    @Test fun onlyWhatTheWidgetShowsCanBeOpened() {
        val mine = note("Mio")
        val other = note("Altro")
        assertTrue(reader.allows(WidgetChoice.One(mine), "d:$mine"))
        assertFalse(reader.allows(WidgetChoice.One(mine), "d:$other"))
        assertFalse(reader.allows(null, "d:$mine"))
        assertFalse(reader.allows(WidgetChoice.One(mine), null))
        val folder = File(temp.root, "Download")
        val phone = WidgetChoice.Phone(folder)
        assertTrue(reader.allows(phone, "p:${File(folder, "a.pdf").path}"))
        for (bad in listOf("p:${File(folder, "../b.pdf").path}", "p:${File(folder, "..").path}", "p:${File(folder, "sotto/b.pdf").path}", "p:/data/data/x", "d:$mine")) assertFalse(bad, reader.allows(phone, bad))
        val home = library.createFolder("Casa", null)
        assertFalse(reader.allows(WidgetChoice.Documents(home), "d:$mine"))
        assertFalse(reader.allows(WidgetChoice.Documents(home), "l:"))
        assertFalse(reader.allows(WidgetChoice.Documents(null), "d:../../x"))
    }

    @Test fun notesOfEveryKind() {
        val id = note("# Spesa\n\nPrima **riga**\n- voce\n---\n- [x] fatta")
        // il titolo ripetuto non c'è
        assertEquals(listOf(Markdown.Block.Paragraph::class, Markdown.Block.Bullet::class, Markdown.Block.Rule::class, Markdown.Block.Checkbox::class), rows(reader.note(WidgetChoice.One(id))).rows.map { it.block!!::class })
        val plain = library.createFile("uno *due*\n\n- tre".byteInputStream(), "appunti.txt", null)
        val shown = rows(reader.note(WidgetChoice.One(plain)))
        assertEquals("appunti", shown.title)
        // di un testo semplice i segni restano
        assertEquals(listOf("uno *due*", "- tre"), shown.rows.map { WidgetReader.inline(it.text) })
        val empty = rows(reader.note(WidgetChoice.One(library.create("Vuoto"))))
        assertTrue(empty.rows.isEmpty() && empty.empty == R.string.widget_empty_note)
        assertEquals(setOf("Spesa", "appunti.txt", "Vuoto"), library.list().filter(reader::hasText).map { it.title }.toSet())
    }

    @Test fun ownerOfAFile() {
        val id = library.createFile("x".byteInputStream(), "a.ogg", null)
        assertEquals(id, library.ownerOf(library.file(id)!!))
        assertEquals("abc", library.ownerOf(library.fileIn("abc", "audio/x.ogg")))
        assertNull(library.ownerOf(File(temp.root, "fuori.ogg")))
    }
}
