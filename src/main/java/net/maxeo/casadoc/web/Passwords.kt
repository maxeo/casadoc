package net.maxeo.casadoc.web

import java.util.Random

/** La password per entrare dalla rete locale: quella che crea l'app, e se una scritta a mano è troppo facile. */
object Passwords {
    const val MAX = 100

    // senza lettere e cifre che si confondono: si legge sul telefono e si scrive sul computer
    private const val SIGNS = "abcdefghjkmnpqrstuvwxyz23456789"

    fun create(random: Random): String = (1..3).joinToString("-") { (1..4).map { SIGNS[random.nextInt(SIGNS.length)] }.joinToString("") }

    // con un tentativo ogni cinque secondi se ne provano 17.280 al giorno: cadono presto solo quelle corte, e quelle che si provano per prime
    fun weak(password: String): Boolean {
        val p = password.lowercase()
        return p.length < 8 || p.toSet().size < 5 || p.all { it in '0'..'9' } && p.length < 10 || COMMON.any { it in p && p.length - it.length < 5 } || run(p) >= p.length - 2
    }

    /** Quanti segni di fila seguono il precedente: «abcdefgh», «87654321». */
    private fun run(p: String): Int = maxOf(p.zipWithNext().count { (a, b) -> b - a == 1 }, p.zipWithNext().count { (a, b) -> a - b == 1 }) + 1

    private val COMMON = listOf("password", "passwort", "contraseña", "senha", "motdepasse", "casadoc", "qwerty", "qwertz", "azerty", "asdfgh", "zxcvbn", "123456", "654321", "111111", "000000", "123123",
        "admin", "letmein", "iloveyou", "welcome", "benvenut", "juventus", "monkey", "dragon", "football", "sunshine", "princess", "1q2w3e", "abc123")
}
