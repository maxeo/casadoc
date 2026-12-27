package net.maxeo.casadoc.pages

import org.junit.Assert.assertEquals
import org.junit.Test

class PageOrderTest {
    private val all = "abcdef".toList()
    private fun gather(before: Int, chosen: String) = PageOrder.gather(all, before) { it in chosen }.joinToString("")
    private fun drop(held: Char, target: Char, chosen: String = "$held") = PageOrder.drop(all, all.indexOf(held), all.indexOf(target)) { it in chosen }.joinToString("")

    @Test fun chosenPagesGoTogetherAndKeepTheirOrder() {
        assertEquals("bdface", gather(0, "dbf"))
        assertEquals("acebdf", gather(6, "bdf"))
        assertEquals("abdcef", gather(2, "bd"))
        // davanti a una di loro: si raccolgono dov'è lei
        assertEquals("acbdfe", gather(3, "bdf"))
        assertEquals("abcdef", gather(3, "abcdef"))
        assertEquals("abcdef", gather(2, ""))
        assertEquals("bcdefa", gather(99, "a"))
    }

    @Test fun draggingGoesPastTheTarget() {
        assertEquals("bcadef", drop('a', 'c'))
        assertEquals("afbcde", drop('f', 'b'))
        assertEquals("bcdefa", drop('a', 'f'))
        // se ne trascina una e la seguono tutte
        assertEquals("bdeacf", drop('a', 'e', "ac"))
        assertEquals("cfabde", drop('f', 'a', "cf"))
    }

    @Test fun copiesFollowTheLastChosen() {
        assertEquals("abcdBDef", PageOrder.duplicate(all, { it in "bd" }, Char::uppercaseChar).joinToString(""))
        assertEquals("abcdefF", PageOrder.duplicate(all, { it == 'f' }, Char::uppercaseChar).joinToString(""))
    }

    @Test fun undoKeepsWhatCameLater() {
        fun back(before: String, now: String, vararg made: String) = PageOrder.back(before.toList(), now.toList(), made.toSet()) { "$it" }.joinToString("")
        // tolte e spostate tornano; quella arrivata dopo resta in fondo, la copia no
        assertEquals("abcz", back("abc", "cza"))
        assertEquals("abcz", back("abc", "aXbcz", "X"))
        // ognuna tiene come è adesso
        assertEquals(listOf("a" to 2, "b" to 1), PageOrder.back(listOf("a" to 1, "b" to 1), listOf("a" to 2), emptySet()) { it.first })
    }
}
