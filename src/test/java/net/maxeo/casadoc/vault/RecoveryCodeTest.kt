package net.maxeo.casadoc.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryCodeTest {
    @Test fun backAndForth() {
        repeat(500) {
            val c = RecoveryCode.create()
            assertTrue(c.text, Regex("([0-9A-HJKMNP-TV-Z]{4}-){6}[0-9A-HJKMNP-TV-Z]{4}").matches(c.text))
            assertArrayEquals(c.secret, RecoveryCode.parse(c.text)!!.secret)
        }
        assertEquals(100, List(100) { RecoveryCode.create().text }.toSet().size)
    }

    /** Il codice di sempre: se cambia come si scrive, i codici già sulla carta non aprono più. */
    @Test fun fixed() {
        val c = RecoveryCode.parse(FIXED)!!
        assertArrayEquals(ByteArray(16) { (it * 17).toByte() }, c.secret)
        assertEquals(FIXED, c.text)
    }

    @Test fun asPeopleWriteIt() {
        val c = RecoveryCode.parse(FIXED)!!
        for (typed in listOf(FIXED.lowercase(), FIXED.replace("-", ""), FIXED.replace('-', ' '), "  $FIXED\n", FIXED.replace('0', 'O').replace('1', 'l'), FIXED.replace('0', 'o').replace('1', 'I'), FIXED.replace("-", " – ")))
            assertArrayEquals(typed, c.secret, RecoveryCode.parse(typed)?.secret)
        for (typed in listOf("", "0", FIXED.dropLast(1), FIXED + "0", FIXED.replaceRange(0, 1, "U"), FIXED.replaceRange(0, 1, "€"), "Z".repeat(28))) assertNull(typed, RecoveryCode.parse(typed))
    }

    /** Due caratteri di controllo lasciano passare uno sbaglio su mille: quasi tutti si riconoscono scrivendo. */
    @Test fun slips() {
        var missed = 0
        var all = 0
        val s = RecoveryCode.clean(FIXED)
        for (i in s.indices) for (c in "0123456789ABCDEFGHJKMNPQRSTVWXYZ") if (c != s[i]) {
            all++
            if (RecoveryCode.parse(s.replaceRange(i, i + 1, "$c")) != null) missed++
        }
        for (i in 0 until s.length - 1) if (s[i] != s[i + 1]) {
            all++
            if (RecoveryCode.parse(s.substring(0, i) + s[i + 1] + s[i] + s.substring(i + 2)) != null) missed++
        }
        assertTrue("$missed su $all", missed <= 4)
        assertNotNull(RecoveryCode.parse(s))
    }

    private companion object {
        const val FIXED = "0024-H36H-2NCS-VRH6-DAQF-6DVV-QZN3"
    }
}
