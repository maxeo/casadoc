package net.maxeo.casadoc.web

import java.util.Random

/** Le porte su cui l'app può ascoltare. Quella a caso ha quattro cifre: l'indirizzo si scrive a mano. */
object Ports {
    private val RANGE = 1024..65535

    // quelle che i browser non aprono: l'elenco è nello standard Fetch («bad ports»)
    private val REFUSED = setOf(1719, 1720, 1723, 2049, 3659, 4045, 4190, 5060, 5061, 6000, 6566, 6665, 6666, 6667, 6668, 6669, 6679, 6697, 10080)

    fun valid(port: Int) = port in RANGE && port !in REFUSED

    fun random(random: Random, except: Int? = null): Int = generateSequence { 1024 + random.nextInt(10_000 - 1024) }.first { valid(it) && it != except }
}
