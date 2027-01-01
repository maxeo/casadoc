package net.maxeo.casadoc.webedit

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Un posto solo per volta, fra il telefono, lo schermo lontano e i browser. */
class EditorsTest {
    private val keys = setOf("draft:a", "file:/mare.jpg")

    private class Place(override val browser: String?, var work: Any?, val says: Boolean = true) : Holder {
        val written = CompletableDeferred<Unit>()
        val askedBy = ArrayList<String>()
        override fun holds(keys: Set<String>) = work != null && "draft:a" in keys
        override suspend fun asked(by: String): Boolean { askedBy += by; return says }
        override suspend fun release(to: String?): Any? = work.also { work = null; written.await() }
    }

    @Test fun eachPlaceSeesTheOthers() {
        val editors = Editors()
        val phone = Place(null, "lavoro").also(editors::enter)
        val far = Place("Tablet", null).also(editors::enter)
        assertNull("il telefono non è un browser", editors.browser("draft:a"))
        assertSame(phone, editors.holder(keys) { it !== far })
        assertNull("e non si chiede niente a sé stessi", editors.holder(keys) { it !== phone })
        far.work = phone.work
        phone.work = null
        assertSame(far, editors.browser("draft:a"))
    }

    @Test fun whoRefusesKeepsIt() = runBlocking {
        val editors = Editors()
        val far = Place("Tablet", "lavoro", says = false).also(editors::enter)
        assertSame(Editors.Claim.Refused, editors.claim(keys, "Portatile"))
        assertEquals(listOf("Portatile") to "lavoro", far.askedBy to far.work)
    }

    /** Mentre chi lascia finisce di scrivere è già di chi l'ha chiesto, e se lui smette di aspettare il lavoro gli arriva lo stesso. */
    @Test fun nothingFallsInBetween() = runBlocking {
        val editors = Editors()
        val far = Place("Tablet", "lavoro").also(editors::enter)
        var got: Editors.Claim? = null
        val asking = launch { got = editors.claim(keys, "Portatile") }
        while (far.work != null) yield()
        assertEquals("Portatile", editors.holder(keys)?.browser)
        assertSame(Editors.Claim.Refused, editors.claim(keys, "Un altro"))
        asking.cancel()
        far.written.complete(Unit)
        asking.join()
        assertEquals("lavoro", (got as Editors.Claim.Given).work)
        assertNull(editors.holder(keys))
    }
}
