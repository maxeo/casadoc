package net.maxeo.casadoc.files

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.index.FoundText
import net.maxeo.casadoc.files.index.Found
import net.maxeo.casadoc.files.index.IndexQuery
import net.maxeo.casadoc.files.index.Known.State
import net.maxeo.casadoc.files.index.TextIndex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** L'indice vero: l'SQLite è quello del telefono, sul PC non c'è. */
@RunWith(AndroidJUnit4::class)
class TextIndexDeviceTest {
    private val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "index-test/files.db")
    private var index = TextIndex(file)
    private val root = File("/telefono")

    @After fun clean() {
        index.close()
        file.parentFile!!.deleteRecursively()
    }

    private fun put(path: String, text: String, modified: Long = 1) = index.start(Found("/telefono/$path", text.length.toLong(), modified)).also { index.finish(it, FoundText(text)) }
    private fun find(query: String, folder: File = root) = index.find(IndexQuery.match(query)!!, folder, 100) { true }.map { it.second.removePrefix("/telefono/") }

    /** Dopo ogni modifica le parole e i testi devono andare d'accordo: lo controlla SQLite. */
    private fun check() = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("INSERT INTO words(words) VALUES('integrity-check')") }

    @Test fun accentsCapitalsAndBeginnings() {
        put("a.txt", "Perché la città è GRANDE")
        put("b.txt", "Il signor Mario Rossi abita in via Garibaldi 12, tel. 055 123456")
        for (q in listOf("perche", "PERCHÉ", "perché", "perche\u0301", "cit", "grande citta")) assertEquals(q, listOf("a.txt"), find(q))
        for (q in listOf("rossi mario", "gariba", "mario.rossi", "055 123", "12")) assertEquals(q, listOf("b.txt"), find(q))
        for (q in listOf("rossi perche", "ardi", "rossi.mario")) assertEquals(q, emptyList<String>(), find(q))
    }

    /** Scritture senza spazi, o con le particelle attaccate: si trova anche quello che sta in mezzo. */
    @Test fun wideLettersAreFoundInTheMiddle() {
        val ja = put("ja.txt", "来週の月曜日に会議はPDF資料と議事録を確認します")
        put("zh.txt", "请在下周一之前提交会议记录和预算表")
        put("ko.txt", "휴대전화에서 회의록을 확인하세요")
        for (q in listOf("月曜", "会議", "pdf資料", "議事録 月曜", "曜")) assertEquals(q, listOf("ja.txt"), find(q))
        for (q in listOf("会议", "预算", "下周一")) assertEquals(q, listOf("zh.txt"), find(q))
        for (q in listOf("전화", "회의록", "회의록을 확인")) assertEquals(q, listOf("ko.txt"), find(q))
        for (q in listOf("曜月", "会录", "의회")) assertEquals(q, emptyList<String>(), find(q))
        val s = index.snippet(ja, IndexQuery.match("会議")!!)!!
        assertEquals(listOf("会議"), s.marks.map { s.text.substring(it) })
        assertTrue(s.text, "月曜日に会議はPDF資料" in s.text)
        check()
    }

    @Test fun nothingWrittenCanBreakTheSearch() {
        put("a.txt", "uno due or near")
        val all = (32..0x250).map { it.toChar().toString() } + listOf("\"", "\"\"", "uno\" OR \"x", "uno OR due", "NEAR/3", "-due", "text:uno", "(((", "*", "uno*", "'; DROP TABLE files; --", "a\u0000b", "\ud83d", "😀uno", "ŀa", "ß ẞ", "日本語", "\u0301\u0301")
        for (q in all + all.map { "uno $it" } + all.map { "uno${it}due" }) IndexQuery.match(q)?.let { index.find(it, root, 10) { true } }
        assertEquals(listOf("a.txt"), find("uno\" OR \"due"))
        assertEquals(listOf("a.txt"), find("uno AND due").ifEmpty { find("uno due") })
    }

    @Test fun changesMovesAndRemovals() {
        val a = put("a.txt", "parola vecchia")
        put("a.txt", "parola nuova", 2)
        assertEquals(emptyList<String>(), find("vecchia"))
        assertEquals(listOf("a.txt"), find("nuova"))
        put("dentro/b.txt", "parola", 3)
        put("dentro2/c.txt", "parola", 4)
        assertEquals(listOf("dentro2/c.txt", "dentro/b.txt", "a.txt"), find("parola"))
        assertEquals(listOf("dentro/b.txt"), find("parola", File(root, "dentro")))
        index.move(mapOf(a to "/telefono/dentro/a.txt"))
        assertEquals(listOf("dentro/b.txt", "dentro/a.txt"), find("parola", File(root, "dentro")))
        index.remove(listOf(a))
        assertEquals(emptyList<String>(), find("nuova"))
        assertEquals(2, index.count())
        check()
    }

    @Test fun snippetAroundTheWord() {
        val id = put("a.txt", "prima ".repeat(3000) + "il signor Mario abita qui " + "dopo ".repeat(3000))
        val s = index.snippet(id, IndexQuery.match("mari")!!)!!
        assertTrue(s.text, "signor Mario abita" in s.text && s.text.length < 200)
        assertEquals(listOf("Mario"), s.marks.map { s.text.substring(it) })
    }

    @Test fun aFileThatCrashesTheAppIsNotTriedAgain() {
        fun state() = index.known().getValue("/telefono/a.pdf").state
        fun again(harmless: Boolean) {
            index.close()
            index = TextIndex(file)
            index.recover(harmless)
        }
        val f = Found("/telefono/a.pdf", 1, 1)
        index.start(f)
        again(harmless = false)
        assertEquals(State.FAILED, state())
        // chiusa da chi la usa: un'altra possibilità, e una sola
        index.start(f)
        again(harmless = true)
        assertEquals(State.STARTED, state())
        index.start(f)
        again(harmless = true)
        assertEquals(State.FAILED, state())
        check()
    }

    @Test fun searchesWhileWriting() {
        put("a.txt", "parola")
        val writer = Thread { for (i in 1..300) put("tanti/$i.txt", "parola $i ".repeat(200)) }.apply { start() }
        while (writer.isAlive) assertTrue("a.txt" in index.find("\"parola*\"", root, 1000) { true }.map { it.second.removePrefix("/telefono/") })
        assertEquals(301, find("parola").size.let { index.find("\"parola*\"", root, 1000) { true }.size })
        check()
    }

    @Test fun deletedForReal() {
        put("a.txt", "parola")
        index.close()
        TextIndex.delete(file)
        assertEquals(0L, TextIndex.size(file))
        assertFalse(file.exists())
        index = TextIndex(file)
        assertEquals(0, index.count())
    }
}
