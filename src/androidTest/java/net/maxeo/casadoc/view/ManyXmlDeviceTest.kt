package net.maxeo.casadoc.view

import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.view.ooxml.Xml
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Il lettore XML di Android finisce i riferimenti nativi, e l'app si chiude, se se ne fanno migliaia prima che passi il garbage collector. */
@RunWith(AndroidJUnit4::class)
class ManyXmlDeviceTest {
    @Test fun thousandsInARow() {
        val names = (0 until 60).joinToString("") { "<name$it/>" }
        repeat(3_000) { assertEquals(60, Xml.parse("<root>$names</root>").children.size) }
    }
}
