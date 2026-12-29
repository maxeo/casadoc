package net.maxeo.casadoc.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

/** Su quale indirizzo si ascolta, e da dove ci si può collegare. */
class LocalNetworkTest {
    private fun of(text: String) = InetAddress.getByName(text)

    @Test fun onlyHomeAddresses() {
        for ((link, address) in listOf("wlan0" to "192.168.1.5", "eth0" to "10.0.2.2", "ap0" to "192.168.1.20", "swlan0" to "192.168.1.2")) assertTrue(link, LocalAddress.usable(link, of(address)))
        for (address in listOf("8.8.8.8", "100.64.0.9", "169.254.3.3", "127.0.0.1", "172.32.0.1", "0.0.0.0", "fe80::1", "fd00::1")) assertFalse(address, LocalAddress.usable("wlan0", of(address)))
        for (link in listOf("rmnet_data0", "ccmni1", "tun0", "ppp0", "wg0", "v4-rmnet_data2", "p2p-wlan0-0", "lo")) assertFalse(link, LocalAddress.usable(link, of("10.0.2.2")))
    }

    @Test fun onlyTheSameNetworkConnects() {
        val here = LocalAddress(of("192.168.1.5") as Inet4Address, 24, "wlan0")
        for (near in listOf("192.168.1.2", "192.168.1.20")) assertTrue(near, here.near(of(near)))
        for (far in listOf("10.0.2.2", "203.0.113.5", "8.8.8.8", "127.0.0.1", "fe80::1")) assertFalse(far, here.near(of(far)))
        // i confini li dice la rete, anche quando non cadono su un punto
        val small = LocalAddress(of("192.168.1.5") as Inet4Address, 29, "wlan0")
        assertTrue(small.near(of("192.168.1.2")))
        assertFalse(small.near(of("192.168.1.20")))
        assertTrue(LocalAddress(of("203.0.113.5") as Inet4Address, 16, "wlan0").near(of("203.0.200.1")))
        assertFalse("una rete senza confini non è una rete di casa", LocalAddress(of("10.0.2.2") as Inet4Address, 0, "wlan0").near(of("8.8.8.8")))
    }
}
