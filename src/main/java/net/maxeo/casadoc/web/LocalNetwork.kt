package net.maxeo.casadoc.web

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Un indirizzo del telefono su una rete locale; [prefix] sono i bit che dicono quale rete. */
class LocalAddress(val address: Inet4Address, val prefix: Int, val link: String) {
    /** Vero se [other] sta sulla stessa rete: chi arriva passando da un router non è in casa. */
    fun near(other: InetAddress): Boolean {
        if (other !is Inet4Address || prefix !in 8..32) return false
        val mask = -1 shl (32 - prefix)
        return bits(address) and mask == bits(other) and mask
    }

    private fun bits(a: Inet4Address) = a.address.fold(0) { n, b -> n shl 8 or (b.toInt() and 0xff) }

    /** L'indirizzo c'è ancora, sulla stessa interfaccia e con la stessa rete. */
    fun alive() = all().any { it.address == address && it.prefix == prefix && it.link == link }

    companion object {
        // la rete del telefono, le VPN e i collegamenti finti: lì non c'è nessun computer di casa
        private val AWAY = listOf("rmnet", "ccmni", "pdp", "wwan", "v4-rmnet", "tun", "tap", "ppp", "wg", "ipsec", "clat", "dummy", "p2p", "lo")

        /** Il Wi-Fi prima, poi il cavo, poi l'hotspot. */
        private fun rank(link: String) = when {
            link.startsWith("wlan") -> 0
            link.startsWith("eth") -> 1
            else -> 2
        }

        fun usable(link: String, address: InetAddress) = address is Inet4Address && address.isSiteLocalAddress && AWAY.none { link.startsWith(it) }

        private fun all(): List<LocalAddress> = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }.flatMap { link ->
                link.interfaceAddresses.filter { usable(link.name, it.address) }.map { LocalAddress(it.address as Inet4Address, it.networkPrefixLength.toInt(), link.name) }
            }
        } catch (e: java.io.IOException) {
            emptyList()
        }

        /** Dove ascoltare adesso, o null se il telefono non è su nessuna rete locale. [away] sono le interfacce che Android dice essere della rete cellulare o di una VPN. */
        fun now(away: Set<String>): LocalAddress? = all().filter { it.link !in away }.minByOrNull { rank(it.link) }
    }
}
