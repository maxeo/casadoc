package net.maxeo.casadoc.files.index

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import net.maxeo.casadoc.format.isWide
import java.io.Closeable
import java.io.File

/**
 * L'indice sul disco, in [file]: una riga per file, e le parole in una tabella FTS4, l'unica che SQLite di Android ha di sicuro dal 10 (FTS5
 * non è promesso). Maiuscole e accenti li toglie lei (`unicode61`). Il testo sta una volta sola, in `files`; per questo di un testo che cambia
 * si toglie prima la voce in `words`, che per farlo lo rilegge da lì. Mentre si scrive si può cercare. Tutto bloccante.
 */
class TextIndex(private val file: File) : Closeable {
    private val db = SQLiteDatabase.openDatabase(file.also { it.parentFile?.mkdirs() }, SQLiteDatabase.OpenParams.Builder()
        .addOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).setSynchronousMode("NORMAL").build())

    init {
        // un indice di un'altra versione si rifà: è solo una copia
        if (db.version != VERSION) db.change {
            execSQL("DROP TABLE IF EXISTS words")
            execSQL("DROP TABLE IF EXISTS files")
            execSQL("CREATE TABLE files (id INTEGER PRIMARY KEY, path TEXT NOT NULL UNIQUE, size INTEGER NOT NULL, modified INTEGER NOT NULL, state INTEGER NOT NULL, recognized INTEGER NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0, text TEXT)")
            execSQL("CREATE VIRTUAL TABLE words USING fts4(content=\"files\", text, tokenize=unicode61, matchinfo=fts3)")
            version = VERSION
        }
    }

    private inline fun SQLiteDatabase.change(block: SQLiteDatabase.() -> Unit) {
        beginTransactionNonExclusive()
        try {
            block()
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    fun known(): Map<String, Known> = db.rawQuery("SELECT path, id, size, modified, state, recognized FROM files", null).use { c ->
        HashMap<String, Known>(c.count * 2).apply { while (c.moveToNext()) put(c.getString(0), Known(c.getLong(1), c.getLong(2), c.getLong(3), Known.State.entries[c.getInt(4)], c.getInt(5) != 0)) }
    }

    /** Quanti file ci sono, letti o no. */
    fun count(): Int = db.compileStatement("SELECT count(*) FROM files").use { it.simpleQueryForLong().toInt() }

    /** Segna che si comincia a leggere [f], e butta il testo di prima. */
    fun start(f: Found): Long {
        var id = 0L
        db.change {
            val (old, state, attempts) = rawQuery("SELECT id, state, attempts FROM files WHERE path = ?", arrayOf(f.path)).use { c ->
                if (c.moveToFirst()) Triple(c.getLong(0), c.getInt(1), c.getInt(2)) else Triple(0L, 0, 0)
            }
            if (old != 0L) execSQL("DELETE FROM words WHERE docid = $old")
            val values = ContentValues().apply {
                put("path", f.path)
                put("size", f.size)
                put("modified", f.modified)
                put("state", STARTED)
                put("recognized", false)
                // chi era rimasto a metà conta i tentativi, gli altri ricominciano
                put("attempts", if (state == STARTED) attempts + 1 else 1)
                putNull("text")
            }
            if (old != 0L) update("files", values, "id = $old", null)
            id = if (old != 0L) old else insertOrThrow("files", null, values)
        }
        return id
    }

    /** Il testo di un file cominciato; con [found] null non si è potuto leggere. */
    fun finish(id: Long, found: FoundText?) = db.change {
        val state = if (found == null) Known.State.FAILED else if (found.scanned) Known.State.SCANNED else Known.State.READ
        val text = found?.text?.ifEmpty { null }?.let(IndexQuery::apart)
        update("files", ContentValues().apply {
            put("state", state.ordinal)
            put("recognized", found?.recognized == true)
            put("text", text)
        }, "id = $id", null)
        if (text != null) execSQL("INSERT INTO words (docid, text) VALUES (?, ?)", arrayOf(id, text))
    }

    fun remove(ids: Collection<Long>) {
        for (some in ids.chunked(500)) db.change {
            val list = some.joinToString(",")
            execSQL("DELETE FROM words WHERE docid IN ($list)")
            execSQL("DELETE FROM files WHERE id IN ($list)")
        }
    }

    fun move(paths: Map<Long, String>) = db.change { for ((id, path) in paths) execSQL("UPDATE files SET path = ? WHERE id = ?", arrayOf(path, id)) }

    /**
     * L'app è caduta leggendo questi file: non ci si riprova. Se invece l'ha chiusa qualcuno ([harmless]) il file non c'entra, e gli si dà
     * un'altra possibilità, ma una sola: potrebbe essere lui che non finisce mai.
     */
    fun recover(harmless: Boolean) = db.execSQL("UPDATE files SET state = ${Known.State.FAILED.ordinal} WHERE state = $STARTED" + if (harmless) " AND attempts > 1" else "")

    /** I file sotto [root] che contengono [match] (vedi [IndexQuery.match]), dai più recenti; al più [limit] fra quelli che vanno bene a [wanted]. */
    fun find(match: String, root: File, limit: Int, wanted: (String) -> Boolean): List<Pair<Long, String>> {
        val top = root.path.trimEnd('/') + "/"
        // «0» viene subito dopo «/»: così si prende tutto quello che comincia con la cartella, senza LIKE
        return db.rawQuery("SELECT f.id, f.path FROM words w JOIN files f ON f.id = w.docid WHERE words MATCH ? AND f.path >= ? AND f.path < ? ORDER BY f.modified DESC", arrayOf(match, top, top.dropLast(1) + "0")).use { c ->
            val out = ArrayList<Pair<Long, String>>()
            while (out.size < limit && c.moveToNext()) c.getString(1).let { if (wanted(it)) out += c.getLong(0) to it }
            out
        }
    }

    /** Una riga di testo intorno a quello che si è trovato nel file [id]. */
    fun snippet(id: Long, match: String): Snippet? =
        db.rawQuery("SELECT snippet(words, '${IndexQuery.OPEN}', '${IndexQuery.CLOSE}', '…', 0, ${if (match.any { it.isWide }) 40 else 14}) FROM words WHERE docid = $id AND words MATCH ?", arrayOf(match)).use { c ->
            if (c.moveToFirst()) IndexQuery.snippet(c.getString(0)) else null
        }

    override fun close() = db.close()

    companion object {
        private const val VERSION = 2
        private const val STARTED = 3

        /** I file del disco che compongono l'indice in [file]. */
        fun size(file: File): Long = listOf("", "-wal", "-shm", "-journal").sumOf { File(file.path + it).length() }

        fun delete(file: File) = SQLiteDatabase.deleteDatabase(file)
    }
}
