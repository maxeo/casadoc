package net.maxeo.casadoc.ui.code

import org.junit.Assert.assertEquals
import org.junit.Test

/** Le reti vicine come si mostrano in «Scegli la rete». */
class PickNetworkTest {
    private fun shown(vararg seen: Triple<String, String, Int>, current: String? = null) = networks(seen.toList(), current).map { it.name to it.open }

    @Test fun quellaDiAdessoEPoiLePiuForti() = assertEquals(listOf("Casa" to false, "Bar" to true, "Vicino" to false),
        shown(Triple("Vicino", "[WPA2-PSK-CCMP][ESS]", -80), Triple("Bar", "[ESS]", -40), Triple("Casa", "[RSN-SAE-CCMP][ESS]", -70), current = "Casa"))

    /** Una rete con più ripetitori si vede una volta sola, col segnale migliore; quelle senza nome non servono. */
    @Test fun unaVoltaSola() {
        val found = networks(listOf(Triple("Casa", "[WPA2-PSK-CCMP]", -80), Triple("Casa", "[WPA2-PSK-CCMP]", -50), Triple("", "[ESS]", -30)), null)
        assertEquals(listOf(NearbyNetwork("Casa", open = false, current = false, level = -50)), found)
    }

    /** Con nome utente e password il codice non basta. */
    @Test fun leAziendaliNo() = assertEquals(listOf("Mista" to false), shown(Triple("Ufficio", "[WPA2-EAP-CCMP]", -40), Triple("Mista", "[WPA2-PSK+EAP-CCMP]", -50)))
}
