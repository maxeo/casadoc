package net.maxeo.casadoc.hide

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Che cosa è nuovo riguardando una foto con le zone già trovate coperte. */
class FindingsTest {
    private val hidden = listOf(Zone.of(100f, 100f, 300f, 140f), Zone.of(400f, 100f, 500f, 220f))
    private fun fresh(l: Float, t: Float, r: Float, b: Float) = Findings.fresh(Found(DataKind.FACE, listOf(Zone.of(l, t, r, b))), hidden)

    @Test fun onlyWhatIsOutsideIsNew() {
        assertTrue("lontano", fresh(100f, 400f, 300f, 440f))
        assertTrue("sotto, col margine che tocca appena", fresh(100f, 136f, 300f, 176f))
        assertTrue("accanto a un volto", fresh(490f, 100f, 590f, 220f))
        assertFalse("la stessa", fresh(100f, 100f, 300f, 140f))
        assertFalse("dentro", fresh(420f, 130f, 460f, 180f))
        assertFalse("a cavallo", fresh(450f, 100f, 550f, 220f))
        assertFalse("a metà fra due", fresh(280f, 100f, 420f, 140f) && fresh(200f, 100f, 450f, 140f))
    }

    @Test fun oneStraddlingRowIsEnoughToSayItIsTheSame() =
        assertFalse(Findings.fresh(Found(DataKind.IBAN, listOf(Zone.of(100f, 300f, 300f, 340f), Zone.of(110f, 100f, 290f, 140f))), hidden))
}
