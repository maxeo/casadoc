package net.maxeo.casadoc.web

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Come si entra, oltre al codice da inquadrare, che vale sempre. */
enum class Entry { CODE, PASSWORD, OPEN }

/** Chi è entrato. [name] è il browser, scelto da un elenco nostro: quello che scrive lui non si mostra. */
class Guest internal constructor(val id: Int, val name: String, val address: String, internal val token: String, /** Da mandare con ogni modifica. */ val sign: String, val since: Long) {
    /** Falso appena lo si scollega: chi gli sta mandando qualcosa smette. */
    @Volatile var inside = true
        internal set
}

/** Un dispositivo che chiede di entrare senza password; [number] si vede anche nel suo browser, per non confonderlo con un altro. */
class Asking internal constructor(val id: Int, val name: String, val address: String, val number: Int, internal val page: String)

/**
 * Chi può entrare dalla rete locale: codice inquadrato dal telefono, password, richiesta approvata con un tocco. Non sa niente di pagine né di
 * file, così serve a qualunque server dell'app. Tutto sta in memoria: spegnendo non resta dentro nessuno. Da qualunque thread.
 *
 * Una [Page] è un browser che aspetta fuori. Il suo segreto lo conosce solo lui; il codice che mostra è un altro numero, e da solo non fa entrare:
 * dice al telefono quale pagina aprire.
 */
class Access(
    private val entry: () -> Entry,
    private val password: () -> String?,
    /** Millisecondi che non tornano mai indietro. */
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    /** Qualcosa è cambiato in [guests], [asking] o [shut]. */
    private val changed: () -> Unit = {},
) {
    private class Page(val secret: String, val code: String, val name: String, val address: String, var expires: Long) {
        var used = false
        var guest: Guest? = null
        var entered = 0L
        var asked: Asking? = null
        var refused = false
    }

    sealed interface Claim {
        class In(val guest: Guest) : Claim

        /** Ancora fuori; il codice vale per altri [left] millisecondi. */
        class Wait(val left: Long) : Claim
        data object Refused : Claim

        /** Scaduta, o mai esistita: se ne chiede un'altra. */
        data object Gone : Claim
    }

    sealed interface Login {
        class In(val guest: Guest) : Login

        /** Un altro tentativo si può fare fra [left] millisecondi. Questo non è stato guardato. */
        class Slow(val left: Long) : Login
        data object Wrong : Login

        /** La password non fa più entrare, finché dal telefono non si riapre. */
        data object Shut : Login

        /** La password non c'è, o non si usa. */
        data object Off : Login
    }

    private val lock = Any()
    private val pages = LinkedHashMap<String, Page>()
    private val inside = LinkedHashMap<String, Guest>()
    private val refusals = HashMap<String, Long>()
    private var last: Long? = null
    private var errors = 0
    private var count = 0

    @Volatile private var closed = false

    /**
     * Dopo [MAX_ERRORS] password sbagliate di fila con la password non si entra più, finché dal telefono non si riapre. Chi c'è resta, e un codice
     * vale ancora: per inquadrarlo serve il telefono in mano.
     */
    val shut: Boolean get() = closed && entry() == Entry.PASSWORD

    val guests: List<Guest> get() = synchronized(lock) { inside.values.toList() }
    val asking: List<Asking> get() = synchronized(lock) { tidy(); pages.values.mapNotNull { it.asked } }

    private fun secret(bytes: Int) = ByteArray(bytes).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    private fun tidy() {
        val now = clock()
        pages.values.removeAll { p ->
            val gone = if (p.guest != null) now - p.entered > CLAIM else now >= p.expires
            // approvata ma mai ritirata: nessuno ne ha il segreto, e non deve sembrare collegato
            if (gone) p.guest?.let { inside.remove(it.token)?.inside = false }
            gone
        }
        refusals.values.removeAll { now >= it }
    }

    /** Una pagina nuova per un browser che aspetta fuori: il suo segreto e il testo del codice da mostrare. Null se ce ne sono già troppe. */
    fun page(name: String, address: String): Pair<String, String>? = synchronized(lock) {
        tidy()
        // chi ricarica la pagina non deve restare fuori: se ne va la sua più vecchia
        val own = pages.values.filter { it.address == address && it.guest == null && it.asked == null }
        if (own.size >= PAGES_EACH) pages.remove(own.first().secret)
        if (pages.size >= PAGES || pages.values.count { it.address == address } >= PAGES_EACH + 1) return null
        val p = Page(secret(32), secret(20), name, address, clock() + CODE_LIFE)
        pages[p.secret] = p
        p.secret to PREFIX + p.code
    }

    /** Il telefono ha inquadrato [text]: se è il codice di una pagina che aspetta adesso, quella entra. Una volta sola. */
    fun scanned(text: String): Guest? {
        val guest = synchronized(lock) {
            tidy()
            if (!isCode(text)) return null
            val p = pages.values.firstOrNull { same(it.code, text.removePrefix(PREFIX)) } ?: return null
            if (p.used || p.guest != null) return null
            enter(p) ?: return null
        }
        changed()
        return guest
    }

    private fun enter(p: Page): Guest? {
        val guest = admit(p.name, p.address) ?: return null
        p.used = true
        p.asked = null
        p.guest = guest
        p.entered = clock()
        return guest
    }

    private fun admit(name: String, address: String): Guest? {
        if (inside.size >= GUESTS) return null
        return Guest(++count, name, address, secret(32), secret(32), clock()).also { inside[it.token] = it }
    }

    /** La pagina di [secret] chiede se intanto è entrata. La risposta buona si dà una volta sola, e solo all'indirizzo che l'ha aperta. */
    fun claim(secret: String?, address: String): Claim = synchronized(lock) {
        tidy()
        val p = pages[secret]?.takeIf { it.address == address } ?: return Claim.Gone
        p.guest?.let {
            pages.remove(p.secret)
            return Claim.In(it)
        }
        if (p.refused) {
            pages.remove(p.secret)
            return Claim.Refused
        }
        Claim.Wait(p.expires - clock())
    }

    fun login(given: String, name: String, address: String): Login {
        val answer = synchronized(lock) {
            if (entry() != Entry.PASSWORD) return Login.Off
            val right = password()?.takeIf { it.isNotEmpty() } ?: return Login.Off
            if (closed) return Login.Shut
            val now = clock()
            // vale per tutti insieme: se no basterebbe cambiare indirizzo. Chi arriva prima non sa se era giusta
            last?.let { if (now - it < PAUSE) return Login.Slow(PAUSE - (now - it)) }
            last = now
            if (same(right, given)) {
                errors = 0
                admit(name, address)?.let(Login::In) ?: Login.Shut
            } else {
                if (++errors >= MAX_ERRORS) closed = true
                if (closed) Login.Shut else Login.Wrong
            }
        }
        if (answer !is Login.Wrong) changed()
        return answer
    }

    /** La pagina di [secret] chiede di entrare senza password; dà il numero da confrontare, o null se adesso non si può. */
    fun ask(secret: String?, address: String): Int? {
        val number = synchronized(lock) {
            tidy()
            if (entry() != Entry.OPEN || address in refusals) return null
            val p = pages[secret]?.takeIf { it.address == address && !it.used } ?: return null
            p.asked?.let { return it.number }
            // una per dispositivo, e poche in tutto: il telefono non deve riempirsi di domande
            if (pages.values.any { it.asked != null && it.address == address } || pages.values.count { it.asked != null } >= ASKING) return null
            Asking(++count, p.name, address, 10 + random.nextInt(90), p.secret).also {
                p.asked = it
                // il telefono può essere in un'altra stanza
                p.expires = clock() + ASK_LIFE
            }.number
        }
        changed()
        return number
    }

    /** La risposta data sul telefono. Falso se intanto la richiesta è scaduta. */
    fun answer(id: Int, allow: Boolean): Boolean {
        val done = synchronized(lock) {
            tidy()
            val p = pages.values.firstOrNull { it.asked?.id == id } ?: return false
            if (allow) enter(p) != null else {
                p.asked = null
                p.used = true
                p.refused = true
                // chi si è visto dire di no non può insistere subito
                refusals[p.address] = clock() + REFUSED
                true
            }
        }
        changed()
        return done
    }

    /** Chi ha [token], solo dall'indirizzo da cui è entrato. */
    fun guest(token: String?, address: String): Guest? = synchronized(lock) { inside[token]?.takeIf { it.address == address && it.inside } }

    fun signed(guest: Guest, sign: String?) = sign != null && same(guest.sign, sign)

    fun disconnect(guest: Guest) {
        synchronized(lock) {
            guest.inside = false
            inside.remove(guest.token)
        }
        changed()
    }

    /** Fuori tutti, e niente resta in attesa. */
    fun clear() {
        synchronized(lock) {
            inside.values.forEach { it.inside = false }
            inside.clear()
            pages.clear()
        }
        changed()
    }

    /** Dal telefono si torna a far valere la password, dopo troppe sbagliate. */
    fun reopen() {
        synchronized(lock) {
            closed = false
            errors = 0
        }
        changed()
    }

    companion object {
        const val PREFIX = "casadoc-web:"
        const val CODE_LIFE = 60_000L
        const val ASK_LIFE = 120_000L
        const val PAUSE = 5_000L
        const val MAX_ERRORS = 10
        const val REFUSED = 5 * 60_000L
        // la pagina chiede ogni secondo: se entro questo tempo non ritira, non c'è più
        private const val CLAIM = 30_000L
        private const val PAGES = 60
        private const val PAGES_EACH = 5
        private const val ASKING = 3
        private const val GUESTS = 12

        // 20 byte a caso, scritti come li scrive [secret]
        private val CODE = Regex(Regex.escape(PREFIX) + "[A-Za-z0-9_-]{27}")

        /** [text] ha la forma esatta di un codice della pagina; se vale ancora lo dice [scanned]. */
        fun isCode(text: String) = CODE.matches(text)

        private fun digest(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

        // il tempo che ci mette non dice quanto si è indovinato
        internal fun same(a: String, b: String) = MessageDigest.isEqual(digest(a), digest(b))

        private val SYSTEMS = listOf("iPhone" to "iPhone", "iPad" to "iPad", "Android" to "Android", "Windows" to "Windows", "Mac OS X" to "Mac", "CrOS" to "ChromeOS", "Linux" to "Linux")
        private val BROWSERS = listOf("Edg" to "Edge", "OPR/" to "Opera", "SamsungBrowser" to "Samsung Internet", "Firefox/" to "Firefox", "FxiOS" to "Firefox", "CriOS" to "Chrome", "Chrome/" to "Chrome", "Safari/" to "Safari")

        /** «Chrome, Windows» da come si presenta un browser: solo parole di qui. */
        fun nameOf(agent: String?): String {
            fun of(list: List<Pair<String, String>>) = list.firstOrNull { it.first in agent.orEmpty() }?.second
            return listOfNotNull(of(BROWSERS) ?: "Browser", of(SYSTEMS)).joinToString(", ")
        }
    }
}
